package com.taekyeong.phonelink

import android.content.Context
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLException

/**
 * 홈허브 릴레이 **수신기** (v4.3.0).
 *
 * 공기계 링콩이 홈허브의 명령을 3~5초마다 가져가, 접근성 서비스로 실행하고, 결과를
 * 돌려준다. 홈허브(`Taekyeong_Homehub`) 쪽 계약은 `docs/API.md` 8절 B와 같다.
 *
 * - `GET {주소}/api/relay/pending` (`X-Homehub-Key`) — 링콩이 가져갈 명령
 * - `POST {주소}/api/relay/result` (`Content-Type: application/json`) — 실행 결과
 *
 * 도는 자리: [PhoneLinkAccessibilityService]가 켜져 있는 동안([start]) — 명령을
 * 실행하는 손이 접근성 서비스이므로, 그 서비스가 없으면 릴레이도 의미가 없다.
 * 끄는 조건: 설정의 스위치가 꺼졌거나, 주소·키가 없거나, ⏸ 일시정지 중이거나,
 * 이미 다른 일(주인의 명령)을 하고 있을 때. 그때는 `GET` 자체를 보내지 않는다 —
 * 홈허브는 한 번 건네준 명령을 2분간 다시 보여 주므로, 실행할 수 없을 때 가져가면
 * 그 명령이 헛되이 전달된 것으로 표시된다.
 *
 * 실행은 새 코드가 아니라 기존 흐름에 맡긴다: [HomeHubRelay.instruction]이 명령을
 * 링콩의 말로 옮기고, [AgentEngine]이 화면을 읽고 눌러 확인한다. 접근성이 꺼져
 * 있으면 시작 자체가 없고, 서비스가 사라지면 [stop]이 부른다.
 *
 * 안전 (4.3.0):
 * - **차량·도어락 제어는 기본으로 거절한다** — [HomeHubRelay.refusal]이 `ok:false`와
 *   [HomeHubRelay.SENSITIVE_MESSAGE]를 돌려주고, 폰에서는 아무것도 누르지 않는다.
 *   큐에 들어온 한 줄이 곰 폰의 손이 되므로, 화면으로 되돌릴 수 없는 일(문·시동)은
 *   주인이 그 자리에 있을 때만 해야 한다.
 * - **같은 명령 id는 한 번만 실행한다** — 결과 POST가 늦어 홈허브가 같은 명령을
 *   다시 보내도 [HomeHubRelay.recent]의 기억으로 실행을 건너뛰고 결과만 다시 보낸다.
 *
 * 순수한 부분(주소·파싱·결과·지시문·상태)은 [HomeHubRelay]에 있고 기기 없이
 * `gradle test`로 검증한다. 여기에는 안드로이드·네트워크·스레드만 둔다.
 */
object HomeHubRelayClient {

    /** 명령이 없을 때의 확인 간격. 홈허브가 권한 명령을 3~5초 안에 받게 한다. */
    private const val POLL_MS = 4_000L

    /** 꺼져 있거나 설정이 덜 된 동안의 잠자기. 스위치를 켜면 다음 차례에 바로 붙는다. */
    private const val IDLE_MS = 15_000L

    private const val CONNECT_MS = 5_000
    private const val READ_MS = 8_000

    /** 명령 하나가 끝나기를 기다리는 시간. 넘으면 실패로 보고한다(큐에 남겨 두지 않는다). */
    private const val EXECUTE_WAIT_MS = 120_000L

    /** 명령을 넘긴 뒤 "루프가 시작되긴 했는지"를 보는 유예 시간. */
    private const val START_GRACE_MS = 3_000L

    /** 주인의 명령이 끝나기를 기다리는 시간. 그 사이에는 `GET`을 보내지 않는다. */
    private const val IDLE_WAIT_MS = 20_000L

    private const val MAX_BYTES = 64 * 1024

    private data class Reply(val code: Int, val body: String, val failure: String?) {
        val ok: Boolean get() = failure == null && code in 200..299
    }

    @Volatile
    private var started = false

    /** 이 스레드는 접근성 서비스보다 오래 산다 — 서비스가 다시 붙으면 그대로 이어 쓴다. */
    @Volatile
    private var service: PhoneLinkAccessibilityService? = null

    private var worker: Thread? = null

    /** 마지막으로 적은 상태의 앞부분(시각 제외). 같은 내용이면 다시 쓰지 않는다. */
    private var lastCore = ""
    private var lastMinute = -1L

    // ------------------------------------------------------------- 수명

    /**
     * 접근성 서비스가 붙을 때 부른다.
     *
     * 폴링 스레드는 **서비스보다 오래 산다**: 서비스가 꺼졌다 다시 붙는 일(설정에서
     * 껐다 켜기·프로세스 유지)에 스레드를 새로 만들면, 예전 스레드가 잠자기에서
     * 깨어 두 개가 같이 돌 수 있다 — 같은 명령을 두 번 가져가려는 경쟁이 생긴다.
     * 그래서 살아 있는 스레드가 있으면 서비스 참조만 갈아 끼우고 그대로 쓴다.
     */
    fun start(svc: PhoneLinkAccessibilityService) {
        service = svc
        started = true
        if (worker?.isAlive == true) return
        worker = Bg.start("homehub-relay") { loop() }
    }

    /**
     * 서비스가 사라질 때. 스레드는 남겨 둔다(다음 [start]가 이어 쓴다) — 다만
     * 실행·수신은 [alive]가 거짓이므로 곧바로 멈춘다.
     */
    fun stop() {
        service = null
    }

    /** 지금 명령을 가져가도 되는 상태인가 — 스레드·서비스·설정 모두. */
    fun isRunning(): Boolean = alive()

    // ------------------------------------------------------------- 루프

    /** 접근성 서비스가 살아 있는가 — 이 스레드는 그 서비스가 만든 것이다. */
    private fun alive(): Boolean =
        started && service != null && PhoneLinkAccessibilityService.instance != null

    private fun loop() {
        while (true) {
            var wait = IDLE_MS
            try {
                val svc = service
                val ctx = svc?.applicationContext
                if (svc != null && ctx != null && ready(ctx)) {
                    tick(ctx, svc)
                    wait = POLL_MS
                }
            } catch (t: Throwable) {
                CrashCatcher.noteGlobal("홈허브 릴레이", t)
            }
            try {
                Thread.sleep(wait)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }

    /** 지금 가져가도 되는가 — 설정·접근성·일시정지·다른 작업. */
    private fun ready(ctx: Context): Boolean {
        if (!Prefs.homehubRelayOn(ctx)) return false
        if (Prefs.homehubRelayKey(ctx).isEmpty()) return false
        if (HomeHubRelay.urlProblem(HomeHubRelay.normalizeUrl(Prefs.homehubUrl(ctx))) != null) return false
        if (Prefs.isPaused(ctx)) return false
        if (AgentEngine.isRunning()) return false
        // 이 스레드는 접근성 서비스가 만들었고, 그 서비스가 사라지면 [alive]가
        // 거짓이 되어 여기서 멈춘다.
        if (PhoneLinkAccessibilityService.instance == null) return false
        return true
    }

    /** 한 번: 명령을 가져와 차례로 실행하고 결과를 돌려준다. */
    private fun tick(ctx: Context, svc: PhoneLinkAccessibilityService) {
        val base = HomeHubRelay.normalizeUrl(Prefs.homehubUrl(ctx))
        val key = Prefs.homehubRelayKey(ctx)
        val pendingReply = http("GET", HomeHubRelay.pendingUrl(base, peek = false), key, null)
        if (!pendingReply.ok) {
            publish(ctx, failureLine(pendingReply))
            return
        }
        val pending = HomeHubRelay.parsePending(pendingReply.body)
        if (pending.error != null) {
            publish(ctx, "⚠️ " + pending.error)
            return
        }
        if (pending.commands.isEmpty()) {
            publish(ctx, "● 연결됨 · 대기 0건")
            return
        }

        var done = 0
        var failed = 0
        var repeated = 0
        for (command in pending.commands.take(HomeHubRelay.MAX_PER_TICK)) {
            if (!alive()) break
            // 같은 id가 다시 왔다면 이미 실행한 명령이다 — 다시 실행하지 않고, 그때
            // 남긴 결과만 다시 보고한다(홈허브 큐에서도 그때 빠진다).
            val already = HomeHubRelay.recent.get(command.id)
            val (ok, message) = when {
                already != null -> {
                    repeated++
                    already.ok to already.message
                }
                else -> {
                    val refusal = HomeHubRelay.refusal(command)
                    if (refusal != null) {
                        note(svc, "⛔ 홈허브 · " + refusal)
                        false to refusal
                    } else {
                        // LG TV 는 앱을 누르지 않고 집 LAN 에서 직접 처리한다(v4.7.4).
                        // 설정이 없거나 TV 명령이 아니면 null — 예전 길로 넘어간다.
                        val lan = try {
                            LgTvControl.handle(ctx, command)
                        } catch (t: Throwable) {
                            CrashCatcher.noteGlobal("LG TV 제어", t)
                            null
                        }
                        if (lan != null) {
                            note(svc, (if (lan.first) "\uD83D\uDCFA " else "⚠️ ") + oneLine(lan.second, 70))
                            lan
                        } else {
                            execute(ctx, svc, command)
                        }
                    }
                }
            }
            if (already == null) HomeHubRelay.recent.remember(command.id, ok, message)
            if (ok) done++ else failed++
            val state = if (ok) HomeHubRelay.stateFor(command, HomeHubRelay.iso(System.currentTimeMillis())) else null
            val body = HomeHubRelay.resultBody(command.id, ok, message, state)
            val posted = http("POST", HomeHubRelay.resultUrl(base), key, body)
            if (!posted.ok) {
                // 결과가 홈허브에 닿지 않았다 — 다음 확인에서 같은 명령이 또 오면
                // 위의 기억이 실행은 건너뛰고 이 결과를 다시 보낸다.
                publish(ctx, "⚠️ 결과를 홈허브에 보내지 못했습니다: " + failureLine(posted))
                break
            }
        }
        val line = StringBuilder("● 연결됨 · 명령 ${done + failed}건")
        if (done > 0) line.append(" · 성공 $done")
        if (failed > 0) line.append(" · 실패 $failed")
        if (repeated > 0) line.append(" · 중복 $repeated 건너뜀")
        // 한 번에 다 못 가져간 명령은 다음 확인(4초 뒤)이 이어서 가져간다.
        publish(ctx, line.toString())
    }

    // ------------------------------------------------------------- 실행

    /**
     * 명령 하나를 기존 흐름으로 넘기고 결과를 기다린다.
     *
     * [AgentEngine]은 원래 채팅·호명과 같은 루프라, 주인이 도중에 말을 걸면 그 자리에서
     * 멈춘다. 그때는 멈춘 이유가 결과로 돌아간다 — 조용히 성공으로 보고하지 않는다.
     *
     * v4.4.5: 명령을 넘기기 전에 대상 앱을 먼저 띄운다. 명령이 들어온 순간 앞에 떠 있는
     * 화면이 링콩의 홈허브 탭 그 자체일 수 있어, 그 상태로는 첫 화면 읽기부터 자기 창에
     * 막혔다("지금 링콩 앱 화면에 있어서…"). 패키지를 알면([HomeHubRelay.targetPackage])
     * 바로 열고, 모르면 루프가 go_home으로 나가 화면에서 찾는다 — 어느 쪽이든 릴레이는
     * 자기 창에 갖히지 않는다.
     */
    private fun execute(
        ctx: Context,
        svc: PhoneLinkAccessibilityService,
        command: HomeHubRelay.Command
    ): Pair<Boolean, String> {
        if (!alive()) return false to "접근성 서비스가 꺼져 실행하지 못했어요."
        if (!waitUntilIdle()) return false to "폰이 다른 일을 하고 있어 실행하지 못했어요."
        if (Prefs.isPaused(ctx)) return false to "일시정지 중이라 실행하지 않았어요."
        if (Prefs.apiKey(ctx).isBlank()) return false to "Gemini API 키가 없어 실행하지 못했어요."

        val text = HomeHubRelay.instruction(command)
        note(svc, "🏠 홈허브 · " + oneLine(text, 70))

        val pkg = HomeHubRelay.targetPackage(command)
        if (pkg != null) {
            if (!AppLauncher.canOpen(ctx, pkg)) {
                // 설치돼 있지 않거나 실행 화면이 없는 앱이다. 60단계를 써 가며 화면에서
                // 찾아 해맬 이유가 없다 — 바로 실패로 돌려준다(친절한 실패 메시지).
                val name = FinanceGuard.appName(ctx, pkg)
                val why = "「$name」 앱을 열 수 없어요. 설치돼 있지 않거나 실행 화면이 없어요(패키지 $pkg)."
                note(svc, "⚠️ " + why)
                return false to why
            }
            val opened = AppLauncher.openForRelay(ctx, svc, pkg)
            note(svc, (if (opened.ok) "📱 " else "⚠️ ") + opened.short)
        }

        val latch = CountDownLatch(1)
        val okRef = AtomicBoolean(false)
        val msgRef = AtomicReference("")
        AgentEngine.submit(text, fromRelay = true) { ok, message ->
            okRef.set(ok)
            msgRef.set(message)
            latch.countDown()
        }

        val finished = try {
            // 명령이 시작조차 못하는 경우(접근성·키·일시정지)가 있다. 그때는 두 분을
            // 기다리지 않고 바로 실패로 돌려준다 — 홈허브 기록에 "실패"가 남아야 한다.
            var waited = 0L
            while (waited < EXECUTE_WAIT_MS) {
                if (latch.await(500, TimeUnit.MILLISECONDS)) break
                waited += 500
                if (waited >= START_GRACE_MS && !AgentEngine.isRunning()) {
                    note(svc, "⚠️ 홈허브 명령이 시작되지 못했어요")
                    return false to "명령이 시작되지 못했어요. 접근성 서비스·Gemini API 키·일시정지를 확인해 주세요."
                }
            }
            latch.count == 0L
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (!finished) {
            note(svc, "⚠️ 홈허브 명령이 오래 걸려 결과를 확인하지 못했어요")
            return false to "실행이 오래 걸려 결과를 확인하지 못했어요."
        }
        val ok = okRef.get()
        val message = msgRef.get().trim().ifEmpty {
            if (ok) "홈허브 명령을 실행했어요." else "홈허브 명령을 실행하지 못했어요."
        }
        note(svc, (if (ok) "✅ " else "⚠️ ") + oneLine(message, 70))
        return ok to message
    }

    /** 주인의 명령이 끝날 때까지 잠깐 기다린다. 기다리는 동안 릴레이는 멈춰 있지 않다. */
    private fun waitUntilIdle(): Boolean {
        val deadline = System.currentTimeMillis() + IDLE_WAIT_MS
        while (System.currentTimeMillis() < deadline) {
            if (!alive()) return false
            if (!AgentEngine.isRunning()) return true
            try {
                Thread.sleep(500L)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
        return !AgentEngine.isRunning()
    }

    // ------------------------------------------------------------- 표시

    private fun publish(ctx: Context, core: String) {
        val minute = System.currentTimeMillis() / 60_000L
        if (core == lastCore && minute == lastMinute) return
        lastCore = core
        lastMinute = minute
        try {
            Prefs.setHomehubRelayStatus(
                ctx,
                core + " · " + HomeHubRelay.clock(System.currentTimeMillis())
            )
        } catch (t: Throwable) {
            CrashCatcher.noteGlobal("홈허브 상태 저장", t)
        }
    }

    private fun failureLine(reply: Reply): String = "⚠️ " + (reply.failure ?: httpProblem(reply.code, reply.body))

    private fun httpProblem(code: Int, body: String): String {
        val said = try {
            JSONObject(body).optString("message", "").trim()
        } catch (e: Exception) {
            ""
        }
        val why = when (code) {
            0 -> "홈허브에 연결하지 못했습니다."
            401, 403 -> "릴레이 키가 맞지 않습니다($code). 홈허브의 HOMEHUB_RELAY_KEY와 같은지 확인해 주세요."
            404 -> "릴레이 주소를 찾지 못했습니다(404). 주소에 /api/relay가 있는 서버인지 확인해 주세요."
            413 -> "요청이 너무 큽니다(413)."
            415 -> "홈허브가 JSON 요청을 받지 않았습니다(415)."
            429 -> "홈허브가 잠시 쉬라고 합니다(429). 잠시 뒤 다시 확인합니다."
            else -> "홈허브가 $code 로 답했습니다."
        }
        return if (said.isEmpty()) why else "$why · $said"
    }

    private fun note(svc: PhoneLinkAccessibilityService, line: String) {
        try {
            svc.overlayController()?.addLine(line)
        } catch (t: Throwable) {
            // 채팅이 닫혀 있을 수 있다 — 결과 보고에는 영향이 없다.
        }
    }

    private fun oneLine(text: String, limit: Int): String {
        val flat = text.replace('\n', ' ').trim()
        return if (flat.length > limit) flat.take(limit) + "…" else flat
    }

    // ------------------------------------------------------------- 연결 확인

    /**
     * 설정의 「연결 확인」 — `?peek=1`로 명령을 가져가지 않고 물어보기만 한다.
     * 주소·키가 맞는지, 대기 중인 명령이 몇 건인지 한 줄로 돌려준다.
     */
    fun probe(ctx: Context): String {
        val base = HomeHubRelay.normalizeUrl(Prefs.homehubUrl(ctx))
        val key = Prefs.homehubRelayKey(ctx)
        HomeHubRelay.urlProblem(base)?.let { return it }
        if (key.isEmpty()) return "릴레이 키를 먼저 넣고 저장해 주세요."
        val reply = http("GET", HomeHubRelay.pendingUrl(base, peek = true), key, null)
        if (!reply.ok) return failureLine(reply).removePrefix("⚠️ ")
        val pending = HomeHubRelay.parsePending(reply.body)
        pending.error?.let { return it }
        val n = pending.commands.size
        return "연결됨 · " + (if (n == 0) "대기 중인 명령 없음" else "대기 ${n}건") +
            " · " + HomeHubRelay.clock(System.currentTimeMillis())
    }

    // ------------------------------------------------------------- HTTP

    private fun http(method: String, url: String, key: String, body: String?): Reply {
        var conn: HttpURLConnection? = null
        return try {
            val connection = URL(url).openConnection() as HttpURLConnection
            conn = connection
            connection.requestMethod = method
            connection.connectTimeout = CONNECT_MS
            connection.readTimeout = READ_MS
            connection.useCaches = false
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            // 릴레이 키는 HomeHubRelay.headers 한 곳에서 만든다 — 모든 요청이 같은
            // 헤더로 나가고, 줄바꿈이 섞인 값도 헤더를 쪼개지 못한다(v4.7.4).
            for ((name, value) in HomeHubRelay.headers(key)) {
                connection.setRequestProperty(name, value)
            }
            connection.setRequestProperty("User-Agent", "Linkong-HomeHubRelay")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { out ->
                    out.write(body.toByteArray(Charsets.UTF_8))
                    out.flush()
                }
            }
            val code = connection.responseCode
            val stream: InputStream? = if (code in 200..299) {
                try {
                    connection.inputStream
                } catch (e: Exception) {
                    null
                }
            } else {
                connection.errorStream
            }
            val text = stream?.let { readCapped(it) } ?: ""
            if (code in 200..299) Reply(code, text, null) else Reply(code, text, httpProblem(code, text))
        } catch (t: Throwable) {
            Reply(0, "", networkProblem(t))
        } finally {
            try {
                conn?.disconnect()
            } catch (e: Throwable) {
                // already gone
            }
        }
    }

    private fun readCapped(input: InputStream): String {
        val buf = ByteArrayOutputStream()
        val chunk = ByteArray(8 * 1024)
        var total = 0
        input.use { stream ->
            while (total < MAX_BYTES) {
                val n = stream.read(chunk)
                if (n <= 0) break
                val take = minOf(n, MAX_BYTES - total)
                buf.write(chunk, 0, take)
                total += take
            }
        }
        return buf.toString("UTF-8")
    }

    /** 연결이 안 될 때: 무엇을 확인하면 되는지 한 줄로. */
    private fun networkProblem(t: Throwable): String = when (t) {
        is UnknownHostException ->
            "홈허브 주소를 찾지 못했습니다. 설정의 주소와 네트워크를 확인해 주세요."
        is SocketTimeoutException ->
            "홈허브가 제때 답하지 않았습니다. 잠시 뒤 다시 확인합니다."
        is ConnectException ->
            "홈허브에 연결하지 못했습니다. 집 안 주소라면 같은 Wi-Fi인지 확인해 주세요."
        is SSLException ->
            "보안 연결(https)을 맺지 못했습니다. 주소가 https://로 시작하는지 확인해 주세요."
        else ->
            "홈허브에 연결하지 못했습니다(${t.javaClass.simpleName})."
    }
}
