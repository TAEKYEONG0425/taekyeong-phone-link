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
import javax.net.ssl.SSLException

/**
 * 원격 폰유즈 **수신기** (v5.0.14).
 *
 * 금콩 채팅이 서버(`aigit` `/api/phone-use/…`)에 넣어 둔 작업(task)을 유휴에는 1초마다,
 * 작업을 받은 뒤 15초 동안은 0.1초마다 가져와(연속 동작 버스트, v5.0.18),
 * `task.steps`를 0번부터 차례로 기존 [ToolExecutor] 로 실행하고 단계마다 결과를
 * 돌려준다. 새 실행 도구는 없다 — 일시정지·금융가드·자기창 보호가
 * [ToolExecutor.execute] 안에서 그대로 걸린다.
 *
 * - `GET {주소}/api/phone-use/next?device=z-fold7` — 다음 작업
 *   (`{ok:true, task:{id, title, steps:[…]} | null, serverAt}`)
 * - `POST {주소}/api/phone-use/result` — 단계 결과(`step`) · 승인 대기(`awaiting_approval`) ·
 *   끝(`done`/`failed`/`denied`)
 *
 * 도는 자리: [PhoneLinkAccessibilityService]가 켜져 있는 동안([start]) — 지시를
 * 실행하는 손이 접근성 서비스다. 끄는 조건: 스위치가 꺼졌거나([Prefs.phoneUseOn],
 * 기본 꺼짐), 토큰이 없거나 다른 열쇠와 겹치거나, ⏸ 일시정지 중이거나, 이미 다른
 * 일(주인의 명령·홈허브 릴레이)을 하고 있을 때. 그때는 `GET` 자체를 보내지 않는다.
 *
 * 안전:
 * - 단계는 [PhoneUseRelay.stepToTool] 화이트리스트만 도구로 옮긴다(좌표·제스처·방
 *   메시지 읽기는 거절).
 * - `tap_text`는 서버 필드와 무관하게 승인을 거친다([PhoneUseRelay.requiresApproval]).
 *   실행 전 `{status:"awaiting_approval"}`을 0.2초 간격으로 다시 보내 작업의
 *   `expiresAt`까지(없으면 120초) `approval:"approved"`가 왔을 때만 누른다.
 *   `denied`는 서버가 이미 작업을 `denied`로 마쳤으므로 그대로 멈춘다.
 * - `type_text` 전에는 화면을 새로 읽어 `ScreenReader.lastProtected` 또는 대상 노드의
 *   `protected`를 확인하고, 보호된 칸이면 넣지 않는다.
 * - 승인 대기 — `tap_text`·`tap_xy`는 서버가 `autoApprove: true`를 내려도 [FinanceGuard]·
 *   `[PROTECTED]` 비밀화면·자기 창 보호를 모두 통과했을 때만 승인 왕복 없이 바로 누른다(v5.1.0).
 * - 실시간 Push — `wss://{host}/api/phone-use/ws`(Authorization: Bearer)에 붙어 `task_ready` 면
 *   잠자기를 깨워 `/next`를 바로 확인하고, `approval_updated` 면 승인 대기를 바로 깨운다.
 *   끊기면 2→5→15→30초로 다시 붙고, 붙지 못하면 1초/0.1초 HTTP 폴링이 그대로 돈다(v5.1.0).
 * - 일시정지·다른 작업으로 집어온 작업을 못 끝내면 조용히 버리지 않고 `failed`
 *   (`error: "paused_or_busy"`)로 바로 보고한다(v5.1.0).
 * - 토큰은 폰에만 있고 로그·상태 줄·결과 본문에 남기지 않는다.
 *
 * 순수한 부분(주소·매핑·승인·파싱·결과·상태)은 [PhoneUseRelay]에 있고 기기 없이
 * `gradle test`로 검증한다. 여기에는 안드로이드·네트워크·스레드만 둔다.
 */
object PhoneUseClient {

    /** 꺼져 있거나 설정이 덜 된 동안의 잠자기. 스위치를 켜면 다음 차례에 바로 붙는다. */
    private const val IDLE_MS = 15_000L

    private const val CONNECT_MS = 8_000
    private const val READ_MS = 20_000

    /** 작업 만료 시각이 없을 때 승인을 기다리는 한도. */
    private const val APPROVAL_WAIT_MS = 120_000L

    /** 폴링 리듬(v5.0.18) — 유휴 1초, 작업 직후 15초 동안 0.1초. */
    private val pacer = PhoneUseRelay.PollPacer()

    /** WS 연결 한도 (v5.1.0). */
    private const val WS_CONNECT_MS = 8_000

    private const val MAX_BYTES = 256 * 1024

    private data class Reply(val code: Int, val body: String, val failure: String?) {
        val ok: Boolean get() = failure == null && code in 200..299
    }

    private enum class Approval { APPROVED, DENIED, TIMED_OUT, CANCELLED }

    /** 한 번 확인한 결과 — 다음 잠자기를 정한다. */
    private enum class Tick { IDLE, TASK, FAILED, RATE_LIMITED }

    @Volatile
    private var started = false

    /** 이 스레드는 접근성 서비스보다 오래 산다 — 서비스가 다시 붙으면 그대로 이어 쓴다. */
    @Volatile
    private var service: PhoneLinkAccessibilityService? = null

    private var worker: Thread? = null

    /** v5.1.0 WebSocket 실시간 Push 가 붙어 있는가. 설정의 상태 줄에 보인다. */
    @Volatile
    private var wsConnected = false

    /** 서버 `task_ready` 가 왔음 — 잠자기를 깨우는 깃발. */
    @Volatile
    private var taskReady = false

    /** 서버 `approval_updated` 의 마지막 값. 승인 대기 루프가 읽고 지운다. */
    @Volatile
    private var wsApprovalTaskId = ""

    @Volatile
    private var wsApprovalDecision = ""

    /** WS 대기·승인 대기를 깨우는 잠금. */
    private val wakeLock = Object()

    private var wsThread: Thread? = null

    @Volatile
    private var currentWs: PhoneUseWs? = null

    /** 마지막으로 적은 상태의 앞부분(시각 제외). 같은 내용이면 다시 쓰지 않는다. */
    private var lastCore = ""
    private var lastMinute = -1L

    // ------------------------------------------------------------- 수명

    /** 접근성 서비스가 붙을 때 부른다. 살아 있는 스레드가 있으면 서비스 참조만 갈아 끼운다. */
    fun start(svc: PhoneLinkAccessibilityService) {
        service = svc
        started = true
        if (worker?.isAlive == true) return
        worker = Bg.start("phone-use") { loop() }
    }

    /** 서비스가 사라질 때. 스레드는 남겨 두고 [alive]가 거짓이 되어 곧바로 멈춘다. */
    fun stop() {
        service = null
    }

    // ------------------------------------------------------------- 루프

    /** 접근성 서비스가 살아 있는가. */
    private fun alive(): Boolean =
        started && service != null && PhoneLinkAccessibilityService.instance != null

    private fun loop() {
        while (true) {
            var wait = IDLE_MS
            try {
                val svc = service
                val ctx = svc?.applicationContext
                if (svc != null && ctx != null && ready(ctx)) {
                    ensureWs(ctx)
                    val now = System.currentTimeMillis()
                    val burst = pacer.delayMs(now) < PhoneUseRelay.POLL_IDLE_MS
                    if (wsConnected && !burst) {
                        // 실시간 Push 대기 (v5.1.0) — task_ready 가 오면 곧바로 깨워 /next 를 확인한다.
                        // 알림을 놓칠 수도 있어 일정 시간(WS_SAFETY_POLL_MS)마다 한 번은 HTTP 로도 확인한다.
                        if (!taskReady) awaitWake(PhoneUseRelay.WS_SAFETY_POLL_MS)
                        taskReady = false
                    }
                    val tickNow = System.currentTimeMillis()
                    wait = when (tick(ctx, svc)) {
                        Tick.TASK -> {
                            // 작업을 받았거나 처리했다 — 지금부터 15초 동안 0.1초 폴링.
                            pacer.onTask(tickNow)
                            pacer.delayMs(tickNow)
                        }
                        Tick.IDLE -> pacer.delayMs(tickNow)
                        Tick.FAILED -> PhoneUseRelay.POLL_IDLE_MS
                        Tick.RATE_LIMITED -> PhoneUseRelay.RATE_LIMIT_BACKOFF_MS
                    }
                } else {
                    closeWs()
                }
            } catch (t: Throwable) {
                CrashCatcher.noteGlobal("원격 폰유즈", t)
            }
            if (wait > 0L) {
                try {
                    Thread.sleep(wait)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                }
            }
        }
    }

    /** [wakeLock] 에서 잠시 잔다 — 신호가 오면 곧바로 돌아온다. */
    private fun awaitWake(timeoutMs: Long) {
        synchronized(wakeLock) {
            try {
                wakeLock.wait(timeoutMs)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    // ------------------------------------------------------------- WebSocket (v5.1.0)

    /** 설정의 상태 줄에 보일 만큼 — WS 실시간 연결 여부. */
    fun isWsConnected(): Boolean = wsConnected

    /** WS 스레드를 한 번만 띄운다 — 이미 살아 있으면 그대로 둔다. */
    private fun ensureWs(ctx: Context) {
        val base = GemsRelay.base(ctx)
        val token = tokenOf(ctx) ?: return
        val t = wsThread
        if (t != null && t.isAlive) return
        wsThread = Bg.start("phone-use-ws") { wsLoop(base, token) }
    }

    /** 스위치·토큰이 꺼지거나 일시정지·다른 작업 중일 때 WS 를 닫는다. */
    private fun closeWs() {
        val t = wsThread ?: return
        wsConnected = false
        wsThread = null
        try {
            currentWs?.close()
        } catch (e: Throwable) {
            // already closed
        }
        t.interrupt()
    }

    /**
     * `wss://{host}/api/phone-use/ws` 에 붙어 끊기면 2초→5초→15초→30초로 쉬며 다시 붙는다.
     * 붙어 있는 동안 받은 `task_ready`·`approval_updated` 로 /next 와 승인 대기 루프가 깨어나고,
     * `ping` 에는 `{"type":"pong"}` 으로 답한다. 붙지 못해도 아래 HTTP 폴링이 그대로 돈다.
     */
    private fun wsLoop(base: String, token: String) {
        val me = Thread.currentThread()
        wsThread = me
        var attempt = 0
        while (true) {
            val ctx = service?.applicationContext
            if (ctx == null || !ready(ctx)) {
                wsConnected = false
                return
            }
            val sock = PhoneUseWs()
            currentWs = sock
            try {
                if (sock.connect(PhoneUseRelay.wsUrl(base), token, WS_CONNECT_MS)) {
                    wsConnected = true
                    attempt = 0
                    // 다시 붙은 순간 끊긴 사이에 쌓인 작업이 있을 수 있다 — 잠자기를 깨워 바로 /next 를 확인한다.
                    taskReady = true
                    synchronized(wakeLock) { wakeLock.notifyAll() }
                    sock.readLoop(
                        onText = { text -> onWsMessage(sock, text) },
                        keepGoing = {
                            val c = service?.applicationContext
                            wsThread === me && c != null && ready(c)
                        }
                    )
                }
            } catch (t: Throwable) {
                CrashCatcher.noteGlobal("원격 폰유즈 WS", t)
            } finally {
                wsConnected = false
                try {
                    sock.close()
                } catch (t: Throwable) {
                    // already closed
                }
            }
            if (currentWs === sock) currentWs = null
            if (wsThread !== me) return
            val checkCtx = service?.applicationContext
            if (checkCtx == null || !ready(checkCtx)) return
            val backoff = PhoneUseRelay.wsBackoffMs(attempt)
            attempt++
            try {
                Thread.sleep(backoff)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }

    private fun onWsMessage(sock: PhoneUseWs, text: String) {
        when (val ev = PhoneUseRelay.parseWsEvent(text)) {
            is PhoneUseRelay.WsEvent.TaskReady -> {
                taskReady = true
                synchronized(wakeLock) { wakeLock.notifyAll() }
            }
            is PhoneUseRelay.WsEvent.ApprovalUpdated -> {
                wsApprovalTaskId = ev.taskId
                wsApprovalDecision = ev.decision
                synchronized(wakeLock) { wakeLock.notifyAll() }
            }
            PhoneUseRelay.WsEvent.Ping -> sock.send(PhoneUseRelay.WS_PONG)
            PhoneUseRelay.WsEvent.Unknown -> Unit
        }
    }

    /** 지금 작업을 가져가도 되는가 — 스위치·토큰·일시정지·다른 작업·접근성. */
    private fun ready(ctx: Context): Boolean {
        if (!Prefs.phoneUseOn(ctx)) return false
        if (tokenOf(ctx) == null) return false
        if (Prefs.isPaused(ctx)) return false
        if (AgentEngine.isRunning()) return false
        if (PhoneLinkAccessibilityService.instance == null) return false
        return true
    }

    /** 저장된 폰유즈 토큰 — 다른 열쇠와 겹치거나 형식이 틀리면 null. */
    private fun tokenOf(ctx: Context): String? = PhoneUseRelay.token(
        Prefs.phoneUseToken(ctx),
        listOf(
            Prefs.gemsRelayToken(ctx),
            Prefs.gemsControlToken(ctx),
            Prefs.gemsSingleReviewToken(ctx),
            Prefs.homehubRelayKey(ctx),
            Prefs.officeKey(ctx)
        )
    )

    /** 한 번: 다음 작업을 가져와 있으면 단계를 차례로 실행하고 결과를 돌려준다. */
    private fun tick(ctx: Context, svc: PhoneLinkAccessibilityService): Tick {
        val base = GemsRelay.base(ctx)
        val token = tokenOf(ctx) ?: return Tick.IDLE
        val reply = http("GET", PhoneUseRelay.nextUrl(base), token, null)
        if (!reply.ok) {
            publish(ctx, failureLine(reply))
            return if (reply.code == 429) Tick.RATE_LIMITED else Tick.FAILED
        }
        val next = PhoneUseRelay.parseNext(reply.body)
        if (next.error != null) {
            publish(ctx, "⚠️ " + next.error)
            return Tick.FAILED
        }
        if (!next.hasTask) {
            publish(ctx, "● 연결됨 · 대기 0건")
            return Tick.IDLE
        }
        runTask(ctx, svc, base, token, next)
        return Tick.TASK
    }

    /**
     * 집어온(`claimed`) 작업 하나 — `steps`를 0번부터 차례로 실행하고 단계마다 결과를
     * 보고한다. 도구가 실패하면 `failed`, 단계가 허용 밖·보호 입력칸이면 `denied`,
     * 마지막 단계까지 마치면 `done`(+`summary`)으로 끝낸다.
     */
    private fun runTask(
        ctx: Context,
        svc: PhoneLinkAccessibilityService,
        base: String,
        token: String,
        task: PhoneUseRelay.Next
    ) {
        val steps = task.steps
        val total = steps.size
        val title = task.title.ifEmpty { "작업" }
        note(svc, "📱 원격 폰유즈 · $title · ${total}단계")
        var last = ""
        for (i in 0 until total) {
            if (!alive()) return
            if (Prefs.isPaused(ctx) || AgentEngine.isRunning()) {
                // v5.1.0 — 조용히 버리지 않고 failed(paused_or_busy)로 바로 보고한다.
                // (예전에는 아무 보고 없이 return 해 서버가 120초 TTL 만료를 기다렸다)
                reportPausedOrBusy(ctx, base, token, task.taskId, i)
                note(svc, "⏸ 원격 폰유즈 · 일시정지·다른 작업 중이라 멈췄습니다.")
                publish(ctx, "⏸ 일시정지·다른 작업 · 작업 실패 보고")
                return
            }
            val step = steps[i]
            val action = step.optString("action", "").trim()
            val label = PhoneUseRelay.actionLabel(action)
            note(svc, "📱 원격 폰유즈 · $label (${i + 1}/$total)")
            svc.flashBadge()
            publish(ctx, "📱 $label 실행 중 (${i + 1}/$total)")

            val mapping = PhoneUseRelay.stepToTool(step)
            if (mapping == null) {
                val why = PhoneUseRelay.rejectReason(step)
                report(
                    ctx, base, token,
                    PhoneUseRelay.resultBody(
                        task.taskId, PhoneUseRelay.STATUS_DENIED,
                        stepIndex = i, ok = false,
                        tool = action.take(PhoneUseRelay.TOOL_LIMIT),
                        short = "거절 · $label", error = why
                    )
                )
                note(svc, "⛔ 원격 폰유즈 · $why")
                publish(ctx, "⛔ 거절 · $label")
                return
            }
            val (tool, args) = mapping

            if (PhoneUseRelay.requiresApproval(step)) {
                if (autoApproveNow(svc, step)) {
                    // v5.1.0 — FinanceGuard·[PROTECTED]·자기 창 보호를 모두 통과한 누르기만
                    // 주인 승인 왕복 없이 바로 실행한다.
                    note(svc, "⚡ 원격 폰유즈 · 자동 통과 · $label")
                    publish(ctx, "⚡ 자동 통과 · $label")
                } else when (awaitApproval(ctx, svc, base, token, task, i, label)) {
                    Approval.APPROVED -> {}
                    Approval.DENIED -> {
                        // 주인이 거부하면 서버가 이미 작업을 denied로 마쳤다(approval:"denied").
                        note(svc, "⛔ 원격 폰유즈 · 주인이 승인하지 않았습니다.")
                        publish(ctx, "⛔ 승인 거절 · $label")
                        return
                    }
                    Approval.TIMED_OUT -> {
                        // 승인이 pending인 동안 서버는 failed를 받지 않는다(409 phone_use_state).
                        // 더 묻지 않고 멈춘다 — 작업은 만료(expiresAt)될 때 서버가 내린다.
                        val why = "승인 시간이 초과되어 실행하지 않았습니다."
                        note(svc, "⚠️ 원격 폰유즈 · $why")
                        publish(ctx, "⚠️ 승인 시간 초과 · $label")
                        return
                    }
                    Approval.CANCELLED -> {
                        if (Prefs.isPaused(ctx) || AgentEngine.isRunning()) {
                            reportPausedOrBusy(ctx, base, token, task.taskId, i)
                            publish(ctx, "⏸ 일시정지·다른 작업 · 작업 실패 보고")
                        } else {
                            publish(ctx, "⚠️ 중단됨 · $label")
                        }
                        return
                    }
                }
            }

            // type_text 전 — 화면을 새로 읽어 보호된 칸인지 본다(비밀번호·OTP는 대신 넣지 않는다).
            if (tool == "edit_text") {
                val nodeId = args.optInt("node_id", -1)
                val screen = try {
                    svc.readScreen().first
                } catch (t: Throwable) {
                    ""
                }
                if (ScreenReader.lastProtected || PhoneUseRelay.isProtectedNode(screen, nodeId)) {
                    val why = "비밀번호·OTP 등 보호된 입력칸에는 대신 입력하지 않습니다."
                    report(
                        ctx, base, token,
                        PhoneUseRelay.resultBody(
                            task.taskId, PhoneUseRelay.STATUS_DENIED,
                            stepIndex = i, ok = false, tool = tool,
                            short = "거절 · $label", error = why
                        )
                    )
                    note(svc, "⛔ 원격 폰유즈 · $why")
                    publish(ctx, "⛔ 보호 입력칸 거절 · $label")
                    return
                }
            }

            val out = try {
                ToolExecutor.execute(svc, tool, args, fromRelay = true)
            } catch (t: Throwable) {
                CrashCatcher.noteGlobal("원격 폰유즈 실행", t)
                val why = "실행 중 오류: " + t.javaClass.simpleName
                report(
                    ctx, base, token,
                    PhoneUseRelay.resultBody(
                        task.taskId, PhoneUseRelay.STATUS_FAILED,
                        stepIndex = i, ok = false, tool = tool,
                        short = label, error = why
                    )
                )
                publish(ctx, "⚠️ $why")
                return
            }
            val ok = isOk(out)
            val short = out.short.trim().ifEmpty { if (ok) "실행했습니다." else "실행하지 못했습니다." }
            if (!ok) {
                report(
                    ctx, base, token,
                    PhoneUseRelay.resultBody(
                        task.taskId, PhoneUseRelay.STATUS_FAILED,
                        stepIndex = i, ok = false, tool = tool,
                        short = short, data = out.json, error = short, shot = out.shot
                    )
                )
                note(svc, "⚠️ 원격 폰유즈 · " + oneLine(short, 70))
                publish(ctx, "⚠️ " + oneLine(short, 50))
                return
            }
            val sent = report(
                ctx, base, token,
                PhoneUseRelay.resultBody(
                    task.taskId, PhoneUseRelay.STATUS_STEP,
                    stepIndex = i, ok = true, tool = tool,
                    short = short, data = out.json, shot = out.shot
                )
            )
            last = short
            note(svc, "✅ 원격 폰유즈 · " + oneLine(short, 70))
            publish(ctx, "✅ " + oneLine(short, 50))
            if (!sent) return
        }
        // 마지막 단계까지 마쳤다 — stepIndex는 넣지 않는다(마지막 단계 결과를 덮지 않게).
        val summary = if (last.isEmpty()) "${total}단계를 모두 마쳤습니다." else "${total}단계 완료 · $last"
        report(
            ctx, base, token,
            PhoneUseRelay.resultBody(
                task.taskId, PhoneUseRelay.STATUS_DONE,
                ok = true, summary = summary
            )
        )
        note(svc, "✅ 원격 폰유즈 · 작업 완료 · " + oneLine(summary, 60))
        publish(ctx, "✅ 작업 완료 · " + oneLine(summary, 40))
    }

    /**
     * v5.1.0 — 서버가 `autoApprove: true` 를 내린 누르기 단계를 주인 승인 왕복 없이
     * 실행해도 되는지 지금 화면으로 확인한다. 금융·설정·자기 창·[PROTECTED] 화면이면
     * 언제나 거짓 — 일반 승인 절차를 탄다.
     */
    private fun autoApproveNow(svc: PhoneLinkAccessibilityService, step: JSONObject): Boolean {
        if (!PhoneUseRelay.autoApproveFlag(step)) return false
        return try {
            val screen = svc.readScreen().first
            val pkg = PhoneLinkAccessibilityService.currentPackage()
            PhoneUseRelay.canAutoApprove(
                step = step,
                pkg = pkg,
                screenJson = screen,
                lastProtected = ScreenReader.lastProtected
            )
        } catch (t: Throwable) {
            false
        }
    }

    /** v5.1.0 — 일시정지·다른 작업으로 실행하지 못한 작업을 `failed(paused_or_busy)` 로 서버에 알린다. */
    private fun reportPausedOrBusy(
        ctx: Context,
        base: String,
        token: String,
        taskId: String,
        stepIndex: Int? = null
    ) {
        try {
            val body = PhoneUseRelay.pausedBusyBody(taskId, stepIndex)
            val reply = http("POST", PhoneUseRelay.resultUrl(base), token, body)
            if (!reply.ok) publish(ctx, "⚠️ 작업 실패 보고를 서버에 보내지 못했습니다: " + failureLine(reply))
        } catch (t: Throwable) {
            CrashCatcher.noteGlobal("원격 폰유즈 실패 보고", t)
        }
    }

    /**
     * 주인 승인을 기다린다 — `{id, stepIndex, status:"awaiting_approval"}`을 0.2초 간격으로
     * 다시 보내고 응답의 `approval`이 `"approved"`면 [Approval.APPROVED], `"denied"`면
     * 거절. 작업의 `expiresAt`까지 기다리고(없으면 120초), 넘기면 [Approval.TIMED_OUT].
     * v5.1.0 — WS `approval_updated` 가 오면 기다리지 않고 곧바로 확인한다.
     */
    private fun awaitApproval(
        ctx: Context,
        svc: PhoneLinkAccessibilityService,
        base: String,
        token: String,
        task: PhoneUseRelay.Next,
        stepIndex: Int,
        label: String
    ): Approval {
        val now = System.currentTimeMillis()
        val deadline = task.expiresAtMs?.takeIf { it > now } ?: (now + APPROVAL_WAIT_MS)
        if (wsApprovalTaskId != task.taskId) {
            wsApprovalTaskId = ""
            wsApprovalDecision = ""
        }
        note(svc, "⏳ 원격 폰유즈 · 주인 승인 대기 · $label")
        while (alive()) {
            if (System.currentTimeMillis() >= deadline) return Approval.TIMED_OUT
            if (Prefs.isPaused(ctx) || AgentEngine.isRunning()) return Approval.CANCELLED
            val body = PhoneUseRelay.resultBody(
                task.taskId, PhoneUseRelay.STATUS_AWAITING,
                stepIndex = stepIndex, short = "주인 승인을 기다리는 중: $label"
            )
            val reply = http("POST", PhoneUseRelay.resultUrl(base), token, body)
            if (reply.ok) {
                when (PhoneUseRelay.parseApproval(reply.body)) {
                    PhoneUseRelay.APPROVAL_APPROVED -> return Approval.APPROVED
                    PhoneUseRelay.APPROVAL_DENIED -> return Approval.DENIED
                }
            } else if (reply.code == 401 || reply.code == 403 || reply.code == 404 ||
                reply.code == 409 || reply.code == 410
            ) {
                // 토큰이 틀렸거나 작업이 만료·취소됐다 — 더 물어봐야 소용없다.
                publish(ctx, failureLine(reply))
                return Approval.CANCELLED
            }
            // WS approval_updated 로 먼저 온 결정이 있으면 HTTP 가 아직 pending 이어도 그 뜻을 따른다.
            if (wsApprovalTaskId == task.taskId) {
                val decision = wsApprovalDecision
                wsApprovalTaskId = ""
                wsApprovalDecision = ""
                if (decision == PhoneUseRelay.APPROVAL_APPROVED) return Approval.APPROVED
                if (decision == PhoneUseRelay.APPROVAL_DENIED) return Approval.DENIED
            }
            publish(ctx, "⏳ 승인 대기 중 · $label")
            // 0.2초 자다가 깬다 — WS approval_updated 가 오면 그 즉시 다시 확인한다.
            synchronized(wakeLock) {
                try {
                    wakeLock.wait(PhoneUseRelay.APPROVAL_POLL_MS)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return Approval.CANCELLED
                }
            }
        }
        return Approval.CANCELLED
    }

    /** 도구 결과가 성공인가 — JSON `ok` 값(해석하지 못하면 치명적 오류가 아닐 때만 성공). */
    private fun isOk(out: ToolExecutor.Out): Boolean = try {
        JSONObject(out.json).optBoolean("ok", false)
    } catch (e: Exception) {
        !out.fatal
    }

    /** 결과를 서버에 보낸다. 서버가 받았으면 true. */
    private fun report(ctx: Context, base: String, token: String, body: String): Boolean {
        val reply = http("POST", PhoneUseRelay.resultUrl(base), token, body)
        if (!reply.ok) publish(ctx, "⚠️ 결과를 서버에 보내지 못했습니다: " + failureLine(reply))
        return reply.ok
    }

    // ------------------------------------------------------------- 표시

    private fun publish(ctx: Context, core: String) {
        val minute = System.currentTimeMillis() / 60_000L
        if (core == lastCore && minute == lastMinute) return
        lastCore = core
        lastMinute = minute
        try {
            Prefs.setPhoneUseStatus(
                ctx,
                core + " · " + HomeHubRelay.clock(System.currentTimeMillis())
            )
        } catch (t: Throwable) {
            CrashCatcher.noteGlobal("폰유즈 상태 저장", t)
        }
    }

    private fun failureLine(reply: Reply): String = "⚠️ " + (reply.failure ?: httpProblem(reply.code, reply.body))

    private fun httpProblem(code: Int, body: String): String {
        val said = try {
            val o = JSONObject(body)
            o.optString("error", "").trim().ifEmpty { o.optString("message", "").trim() }
        } catch (e: Exception) {
            ""
        }
        val why = when (code) {
            0 -> "폰유즈 서버에 연결하지 못했습니다."
            401, 403 -> "폰유즈 토큰이 맞지 않습니다($code). 서버의 PHONE_USE_TOKEN과 같은지 확인해 주세요."
            404 -> "폰유즈 주소를 찾지 못했습니다(404)."
            413 -> "폰유즈 요청이 너무 큽니다(413)."
            429 -> "폰유즈 서버가 잠시 쉬라고 합니다(429). 잠시 뒤 다시 확인합니다."
            else -> "폰유즈 서버가 $code 로 답했습니다."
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

    // ------------------------------------------------------------- HTTP

    private fun http(method: String, url: String, token: String, body: String?): Reply {
        var conn: HttpURLConnection? = null
        return try {
            val connection = URL(url).openConnection() as HttpURLConnection
            conn = connection
            connection.requestMethod = method
            connection.connectTimeout = CONNECT_MS
            connection.readTimeout = READ_MS
            connection.useCaches = false
            connection.instanceFollowRedirects = false
            for ((name, value) in PhoneUseRelay.headers(token)) {
                connection.setRequestProperty(name, value)
            }
            connection.setRequestProperty("User-Agent", LinkongVersion.UA)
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
            "폰유즈 주소를 찾지 못했습니다. 인터넷 연결을 확인해 주세요."
        is SocketTimeoutException ->
            "폰유즈 서버가 제때 답하지 않았습니다. 잠시 뒤 다시 확인합니다."
        is ConnectException ->
            "폰유즈 서버에 연결하지 못했습니다. 잠시 뒤 다시 확인합니다."
        is SSLException ->
            "보안 연결(https)을 맺지 못했습니다. 주소를 확인해 주세요."
        else ->
            "폰유즈 서버에 연결하지 못했습니다(${t.javaClass.simpleName})."
    }
}
