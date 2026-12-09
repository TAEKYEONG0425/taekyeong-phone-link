package com.taekyeong.phonelink

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * The Gemini loop: owner command in, tool calls out, progress lines back to the
 * overlay chat. It stops on the first guard refusal and cannot restart itself.
 *
 * Turn order matters to the API. Every request carries a history where a
 * `model` turn with `functionCall` parts is followed immediately by a `user`
 * turn with exactly one `functionResponse` per call. Any turn that breaks that
 * pairing (a call nobody answered, an answer to a call that is no longer in the
 * history) makes every later request fail with "function response turn comes
 * immediately after a function call turn". [sanitize] enforces the shape before
 * each request and after each run.
 *
 * The model also sees pixels. A screen read carries a JPEG of the same screen,
 * placed where the API accepts it: inside `functionResponse.parts` first
 * (documented for Gemini 3 and later), then beside the response in the same
 * user turn, and only if the API rejects both, not at all. The first refused
 * shape is never tried again — the choice is saved in [Prefs.visionMode].
 */
object AgentEngine {
    /** One request/answer turn is a step; a 체험단 flow needs many. */
    private const val MAX_STEPS = 60

    /** Turns kept between commands. A step is 2 turns, so this is ~45 steps. */
    private const val MAX_TURNS = 90

    /**
     * How many of the newest screen reads keep their full node list. Older ones
     * are kept as the fact that the screen was read, without the 350 nodes.
     */
    private const val KEEP_SCREEN_READS = 2

    /** Where the screenshot rides in a request, best first. */
    private const val VISION_IN_RESPONSE = Prefs.VISION_IN_RESPONSE
    private const val VISION_SIBLING = Prefs.VISION_SIBLING
    private const val VISION_TEXT = Prefs.VISION_TEXT

    /**
     * An exception that escapes a coroutine reaches the thread's default
     * handler and takes the whole process with it, chat panel included. This
     * keeps such a slip inside the errand: it is written to the black box and
     * the app keeps running.
     */
    private val crashHandler = CoroutineExceptionHandler { _, t ->
        CrashCatcher.noteGlobal("AI 코루틴", t)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + crashHandler)
    private var service: PhoneLinkAccessibilityService? = null
    private val committed = ArrayList<JSONObject>()
    private var job: Job? = null

    /** Last action and how many times in a row it was asked for. */
    private var lastActionSig = ""
    private var lastActionCount = 0

    /**
     * Identifies the run that is current. A run the owner spoke over unwinds in
     * the background; when it does, it must not write the history or clear the
     * running flag of the run that replaced it.
     */
    @Volatile private var runId = 0

    @Volatile private var running = false
    @Volatile private var halt = false
    @Volatile var ownerTyping = false

    /**
     * Why the last errand, or the gate itself, stopped — "주인이 일시정지",
     * "금융 앱 차단: …", "정상 완료". It is written where the stop
     * happens and handed to the model only when the owner asks what happened,
     * so the answer is the real reason and not a guess.
     */
    @Volatile private var lastStopReason: String = "아직 멈춘 적 없음"

    fun noteStop(reason: String) {
        lastStopReason = reason
    }

    fun attach(s: PhoneLinkAccessibilityService) {
        service = s
    }

    fun detach() {
        service = null
        halt = true
        runId++
        job?.cancel()
        job = null
        running = false
    }

    fun isRunning(): Boolean = running

    private fun ui(text: String) {
        try {
            service?.overlayController()?.addLine(text)
        } catch (t: Throwable) {
            CrashCatcher.noteGlobal("채팅줄", t)
        }
        // 홈 위젯의 가운데 칸은 마지막 한 줄을 보여 준다 — 앱을 안 보고 있을 때
        // "요즘 무슨 일이 있었는지"가 그 한 줄이기 때문. 위젯이 없으면 아무 일도 없다.
        try {
            service?.let { WidgetState.noteLine(it, text) }
        } catch (t: Throwable) {
            CrashCatcher.noteGlobal("위젯 줄", t)
        }
    }

    /**
     * The one-line "what it is doing" note. It goes to the panel's status bar
     * only: the chat stays the owner's words and the assistant's own answers,
     * not a stream of `▶ 화면 읽기` debug lines.
     */
    private fun progress(text: String) {
        try {
            service?.overlayController()?.progress(text)
        } catch (t: Throwable) {
            CrashCatcher.noteGlobal("상태줄", t)
        }
    }

    /** Owner pressed stop. Nothing inside the loop can undo this. */
    fun stop(reason: String = "정지 버튼") {
        noteStop(reason)
        halt = true
        runId++
        job?.cancel()
        job = null
        running = false
    }

    /**
     * What to say to a status question while the gate is closed. No tool could
     * run anyway, and the owner asked about exactly this state.
     */
    private fun lockedAnswer(ctx: Context): String =
        "지금은 일시정지 상태예요(" + lastStopReason + "). 위의 ▶를 누르면 바로 이어서 할게요."

    /**
     * Starts one command. [onFinished] is told once, when this command's loop ends —
     * the 홈허브 릴레이 needs the outcome of a command it did not type, and the
     * owner's own chat keeps passing nothing. A run superseded by newer words
     * still reports its own outcome; the callback of a run is never shared.
     *
     * [fromRelay]는 명령이 홈허브 릴레이에서 왔다는 표시(v4.4.5). 그때만 `open_app`
     * 도구가 선언되고, 지금 앞이 링콩 자신의 창(홈허브 탭)이어도 나가는 길이 열린다.
     */
    fun submit(
        command: String,
        fromRelay: Boolean = false,
        onFinished: ((Boolean, String) -> Unit)? = null
    ) {
        val svc = service
        if (svc == null) {
            ui("⚠️ 접근성 서비스가 꺼져 있습니다. 설정에서 '링콩'을 켜 주세요.")
            return
        }
        val ctx = svc.applicationContext
        if (Prefs.apiKey(ctx).isBlank()) {
            ui("⚠️ Gemini API 키가 없습니다. 앱 설정에서 입력해 주세요.")
            return
        }
        // A status question asked by a phone that is locked, stopped or with its
        // eyes off is answered here, in words: it needs no screen and no model,
        // and the reason is already known.
        if (Prefs.isPaused(ctx)) {
            ui(if (isTalkOnly(command)) "💬 " + lockedAnswer(ctx)
            else "⏸ 지금은 일시정지 상태예요. 위의 ▶를 누르면 바로 할게요.")
            return
        }

        // The owner spoke while the assistant was working. Instead of bouncing
        // the line back ("아직 진행 중"), the old loop stops where it stands and
        // the new words are taken at once — that is what talking back and forth
        // needs: a mid-errand "잠깐", "그거 말고", or a plain question lands.
        val previous = job
        val interrupted = running && previous != null
        halt = true
        previous?.cancel()
        job = null
        running = false
        runId++
        val id = runId
        if (interrupted) {
            noteStop("주인이 새 말을 해서 하던 일을 그 자리에서 멈춤")
            ui("↩️ 하던 일은 잠깐 멈추고 새 말부터 들을게요.")
        }

        service?.overlayController()?.setPetState("work")
        scope.launch {
            // A step already in flight (a screen read or one HTTP call) is given
            // a moment to unwind, so two loops never write the same history.
            if (previous != null) withTimeoutOrNull(2_000L) { previous.join() }
            if (id != runId) return@launch
            if (Prefs.isPaused(ctx)) {
                running = false
                return@launch
            }
            halt = false
            running = true
            job = scope.launch { runLoop(ctx, command, svc, id, fromRelay, onFinished) }
        }
    }

    private fun loadGuide(ctx: Context): String = try {
        ctx.assets.open("ai_guide.txt").bufferedReader().use { it.readText() }
    } catch (e: Exception) {
        ""
    }

    private fun content(role: String, parts: JSONArray): JSONObject =
        JSONObject().put("role", role).put("parts", parts)

    private fun clone(part: JSONObject): JSONObject = JSONObject(part.toString())

    private fun stepAllowed(ctx: Context): Boolean =
        !halt && !Prefs.isPaused(ctx)

    private fun describe(name: String, args: JSONObject): String = when (name) {
        "get_screen_state" -> "화면 읽기"
        "wait_seconds" -> "${secsText(args.optDouble("seconds", 1.0))}초 기다리기"
        "click_node" -> "항목 ${args.optInt("node_id", -1)} 누르기"
        "click_by_text" -> "'${args.optString("text", "")}' 누르기"
        "tap_xy" -> "(${args.optInt("x", 0)}, ${args.optInt("y", 0)}) 누르기"
        "scroll" -> "스크롤 ${args.optString("direction", "down")}"
        "swipe" -> "밀기"
        "drag" -> "끌기"
        "edit_text" -> "글자 입력"
        "go_back" -> "뒤로"
        "go_home" -> "홈"
        "open_app" -> "앱 열기 · " + args.optString("package_name", "")
        "fetch_office_messages" ->
            "태경비서방 읽기" + (args.optString("keyword", "").takeIf { it.isNotBlank() }?.let { " · '$it'" } ?: "")
        else -> name
    }

    /** `0.5` for a half second, `2` for two — the way a person would say it. */
    private fun secsText(v: Double): String {
        val one = Math.round(v * 10.0) / 10.0
        return if (one == Math.floor(one)) one.toInt().toString()
        else String.format(Locale.US, "%.1f", one)
    }

    /**
     * The line the status bar shows while a tool runs, e.g. `"'체험단' 누르는
     * 중…"`. It is deliberately short and human: the owner can see what is
     * happening without the chat filling up with coordinates and node ids.
     */
    private fun progressLabel(
        svc: PhoneLinkAccessibilityService,
        name: String,
        args: JSONObject
    ): String = when (name) {
        "get_screen_state" -> "화면 보는 중…"
        "click_by_text" -> "'${args.optString("text", "").take(16)}' 누르는 중…"
        "click_node" -> svc.nodeById(args.optInt("node_id", -1))?.label
            ?.take(16)?.takeIf { it.isNotBlank() }
            ?.let { "'$it' 누르는 중…" } ?: "버튼 누르는 중…"
        "tap_xy" -> "그 자리 누르는 중…"
        "edit_text" -> "글자 넣는 중…"
        "scroll" -> "화면 넘기는 중…"
        "swipe" -> "화면 미는 중…"
        "drag" -> "끌어 옮기는 중…"
        "go_back" -> "뒤로 가는 중…"
        "go_home" -> "홈으로 가는 중…"
        "open_app" -> "앱 여는 중…"
        "wait_seconds" -> "잠깐 기다리는 중…"
        "fetch_office_messages" -> "태경비서방 읽는 중…"
        else -> describe(name, args) + " 중…"
    }

    // ------------------------------------------------- words, not commands

    /**
     * Ways the owner asks what is going on rather than ordering more work. A
     * turn like this is answered in words with the tools switched off, so
     * "왜 멈춘거야" can never turn into another press.
     */
    private val talkMarkers = listOf(
        "왜 멈", "왜멈", "왜 안", "왜안", "왜 그", "왜그", "왜 이", "왜요",
        "뭐해", "뭐 해", "뭐하", "뭐 하", "뭐하는", "무슨 일", "무슨일",
        "어떻게 됐", "어떻게됐", "어떻게 되", "멈춘 이유", "안 되는 이유",
        "잠깐", "고마워", "고맙", "수고", "안녕", "누구야", "괜찮아", "쉬어"
    )

    /** Words that make a turn an order even when a question mark is in it. */
    private val workVerbs = listOf(
        "신청", "눌러", "클릭", "찾아", "열어", "스크롤", "입력", "작성", "보내",
        "올려", "내려", "다시 해", "다시해", "진행", "시작", "계속", "해 줘", "해줘",
        "해라", "하자", "받아", "밀어", "골라", "넘어가", "이어"
    )

    /**
     * True when the words are a question about the state or a bit of talk, not
     * an errand: a status marker, or a short question about how something went,
     * and no order verb in either case. "이거 뭐야" and "무신사 뭐 있어?" are not
     * here — those need eyes, so they keep their screen read.
     */
    private fun isTalkOnly(command: String): Boolean {
        val c = command.trim().lowercase()
        if (c.isEmpty()) return true
        if (c.length > 60) return false
        if (workVerbs.any { c.contains(it) }) return false
        if (talkMarkers.any { c.contains(it) }) return true
        val question = c.endsWith("?") || c.endsWith("까")
        return question && c.length <= 24 && statusWords.any { c.contains(it) }
    }

    /** Words that make a short question one about how things went. */
    private val statusWords = listOf("됐", "돼", "했", "중이", "상태", "어디", "무슨", "몇 개", "몇개")

    /** What the owner's question is answered from: the gate and last stop. */
    private fun stateNote(ctx: Context): String =
        "[지금 상태] " + Gate.statusText(ctx) +
            " · 직전에 멈춘 이유: " + lastStopReason +
            " · 이번 턴은 대화로만 답하세요. 앱이 도구 호출을 막았습니다."

    private suspend fun waitWhileOwnerTyping(ctx: Context): Boolean {
        var waited = 0
        while (ownerTyping) {
            if (!stepAllowed(ctx)) return false
            if (waited > 150) return false // ~60s: give the turn back
            delay(400L)
            waited++
        }
        return true
    }

    // ------------------------------------------------------------ turn order

    private fun partsOf(turn: JSONObject?): JSONArray? = turn?.optJSONArray("parts")

    private fun countParts(parts: JSONArray?, key: String): Int {
        if (parts == null) return 0
        var n = 0
        for (i in 0 until parts.length()) {
            val p = parts.optJSONObject(i) ?: continue
            if (p.has(key)) n++
        }
        return n
    }

    private fun hasText(parts: JSONArray?): Boolean {
        if (parts == null) return false
        for (i in 0 until parts.length()) {
            val p = parts.optJSONObject(i) ?: continue
            if (p.has("text") && p.optString("text", "").isNotEmpty()) return true
        }
        return false
    }

    private fun roleOf(turn: JSONObject?): String = turn?.optString("role", "") ?: ""

    private fun isCallTurn(turn: JSONObject?): Boolean =
        roleOf(turn) == "model" && countParts(partsOf(turn), "functionCall") > 0

    private fun isResponseTurn(turn: JSONObject?): Boolean =
        countParts(partsOf(turn), "functionResponse") > 0

    /** The owner's plain text turn: the only valid place for a history to start. */
    private fun isPlainUserTurn(turn: JSONObject?): Boolean =
        roleOf(turn) == "user" &&
            countParts(partsOf(turn), "functionResponse") == 0 &&
            hasText(partsOf(turn))

    /** One response per call, same count, and no loose text beside it. */
    private fun pairOk(call: JSONObject, resp: JSONObject?): Boolean {
        if (resp == null) return false
        if (!isResponseTurn(resp) || hasText(partsOf(resp))) return false
        return countParts(partsOf(resp), "functionResponse") ==
            countParts(partsOf(call), "functionCall")
    }

    /** Keeps both lines instead of leaving two turns of the same role. */
    private fun mergeInto(last: JSONObject, turn: JSONObject) {
        val target = last.optJSONArray("parts") ?: JSONArray().also { last.put("parts", it) }
        val extra = turn.optJSONArray("parts") ?: return
        for (k in 0 until extra.length()) {
            val p = extra.optJSONObject(k) ?: continue
            target.put(clone(p))
        }
    }

    /**
     * Rebuilds the history into the exact shape the API accepts: a plain `user`
     * turn first, then strictly alternating turns, every call turn answered by
     * one response turn carrying the same number of responses. Anything that
     * does not fit is dropped or merged — a dropped pair costs one step of
     * context, a broken pair costs every later request.
     */
    private fun sanitize(conv: MutableList<JSONObject>) {
        conv.removeAll { t ->
            val p = t.optJSONArray("parts")
            p == null || p.length() == 0
        }

        val out = ArrayList<JSONObject>(conv.size)
        var i = 0
        while (i < conv.size) {
            val turn = conv[i]
            val last = out.lastOrNull()
            val lastRole = if (last == null) "" else roleOf(last)
            if (isCallTurn(turn)) {
                val next = if (i + 1 < conv.size) conv[i + 1] else null
                if (next != null && lastRole == "user" && pairOk(turn, next)) {
                    out.add(turn)
                    out.add(next)
                    i += 2
                } else {
                    i += 1 // unanswered call, or a model turn right after a model turn
                }
            } else if (isResponseTurn(turn)) {
                i += 1 // a response only enters the history together with its call
            } else if (roleOf(turn) == "model") {
                if (last == null) {
                    i += 1 // a history starts with the owner's turn
                } else {
                    if (lastRole == "model") mergeInto(last, turn) else out.add(turn)
                    i += 1
                }
            } else {
                if (last == null) {
                    out.add(turn)
                    i += 1
                } else if (lastRole == "user" && !isResponseTurn(last)) {
                    mergeInto(last, turn)
                    i += 1
                } else if (lastRole == "user" && isResponseTurn(last)) {
                    // A finished call/response pair sits right before this
                    // turn. Drop the pair rather than the owner's newest line.
                    out.removeAt(out.size - 1)
                    if (out.isNotEmpty() && isCallTurn(out.last())) out.removeAt(out.size - 1)
                    // the same turn is examined again against the new tail
                } else {
                    out.add(turn)
                    i += 1
                }
            }
        }

        while (out.isNotEmpty() && !isPlainUserTurn(out[0])) {
            out.removeAt(0)
        }

        conv.clear()
        conv.addAll(out)
    }

    /** Cuts old turns off at a step boundary so pairs never split. */
    private fun trim(conv: MutableList<JSONObject>) {
        while (conv.size > MAX_TURNS) {
            val nextUser = (1 until conv.size).firstOrNull { isPlainUserTurn(conv[it]) }
            if (nextUser == null) break
            repeat(nextUser) { conv.removeAt(0) }
        }
    }

    private fun sanitizeAndTrim(conv: MutableList<JSONObject>) {
        sanitize(conv)
        trim(conv)
        sanitize(conv)
    }

    private fun commit(conv: MutableList<JSONObject>) {
        val copy = ArrayList<JSONObject>(conv.size)
        for (t in conv) copy.add(clone(t))
        sanitizeAndTrim(copy)
        committed.clear()
        committed.addAll(copy)
    }

    /** Everything this run added except the owner's own command line. */
    private fun resetTo(conv: MutableList<JSONObject>, command: String) {
        conv.clear()
        conv.add(content("user", JSONArray().put(JSONObject().put("text", command))))
    }

    // ----------------------------------------------------------------- images

    private fun imagePart(shot: ScreenShot): JSONObject =
        JSONObject().put(
            "inlineData",
            JSONObject().put("mimeType", "image/jpeg").put("data", shot.base64)
        )

    private fun turnHasImage(turn: JSONObject?): Boolean {
        val parts = partsOf(turn) ?: return false
        for (i in 0 until parts.length()) {
            val p = parts.optJSONObject(i) ?: continue
            if (p.has("inlineData")) return true
            val fr = p.optJSONObject("functionResponse") ?: continue
            val inner = fr.optJSONArray("parts") ?: continue
            for (j in 0 until inner.length()) {
                if (inner.optJSONObject(j)?.has("inlineData") == true) return true
            }
        }
        return false
    }

    private fun hasImages(conv: List<JSONObject>): Boolean = conv.any { turnHasImage(it) }

    /** Removes every image from one turn, leaving its calls and responses intact. */
    private fun stripImagesFrom(turn: JSONObject) {
        val parts = turn.optJSONArray("parts") ?: return
        val kept = JSONArray()
        for (i in 0 until parts.length()) {
            val p = parts.optJSONObject(i) ?: continue
            if (p.has("inlineData")) continue
            val fr = p.optJSONObject("functionResponse")
            if (fr != null && fr.has("parts")) {
                val inner = fr.optJSONArray("parts") ?: JSONArray()
                val keptInner = JSONArray()
                for (j in 0 until inner.length()) {
                    val q = inner.optJSONObject(j) ?: continue
                    if (q.has("inlineData")) continue
                    keptInner.put(q)
                }
                if (keptInner.length() == 0) fr.remove("parts") else fr.put("parts", keptInner)
            }
            kept.put(p)
        }
        turn.put("parts", kept)
    }

    private fun stripImages(conv: MutableList<JSONObject>) {
        for (t in conv) stripImagesFrom(t)
        conv.removeAll { t -> (t.optJSONArray("parts")?.length() ?: 0) == 0 }
    }

    /**
     * Keeps pixels only in the newest turn that has them. Older frames are what
     * the step was about, and the node listing already carries their result;
     * holding them all would spend context and latency for nothing.
     */
    private fun pruneImages(conv: MutableList<JSONObject>) {
        var newest = -1
        for (i in conv.indices) if (turnHasImage(conv[i])) newest = i
        if (newest < 0) return
        for (i in 0 until newest) {
            if (turnHasImage(conv[i])) stripImagesFrom(conv[i])
        }
    }

    // ------------------------------------------------------- old screen reads

    private fun isScreenReadTurn(turn: JSONObject?): Boolean {
        val parts = partsOf(turn) ?: return false
        for (i in 0 until parts.length()) {
            val p = parts.optJSONObject(i) ?: continue
            val fr = p.optJSONObject("functionResponse") ?: continue
            if (fr.optString("name", "") == "get_screen_state") return true
        }
        return false
    }

    /**
     * Every `get_screen_state` answer carries up to 350 nodes with boxes and
     * coordinates. Ten steps in, that is ten screens of text sent again on
     * every request, and the model only ever acts on the newest one. So the
     * newest [KEEP_SCREEN_READS] reads keep their nodes and the older ones are
     * lightened to a stub that still answers for its call — the history keeps
     * its shape, the request keeps its meaning, and each turn costs a fraction
     * of what it did.
     *
     * Only the working copy of the conversation is touched; the committed
     * history is written from it at the end of the run, as usual.
     */
    private fun pruneOldScreenReads(conv: MutableList<JSONObject>) {
        val at = ArrayList<Int>()
        for (i in conv.indices) if (isScreenReadTurn(conv[i])) at.add(i)
        if (at.size <= KEEP_SCREEN_READS) return
        for (k in 0 until at.size - KEEP_SCREEN_READS) lightenScreenRead(conv[at[k]])
    }

    /** Replaces one old screen read's node list with a note, keeping its call answered. */
    private fun lightenScreenRead(turn: JSONObject) {
        val parts = turn.optJSONArray("parts") ?: return
        for (i in 0 until parts.length()) {
            val p = parts.optJSONObject(i) ?: continue
            val fr = p.optJSONObject("functionResponse") ?: continue
            if (fr.optString("name", "") != "get_screen_state") continue
            val resp = fr.optJSONObject("response") ?: continue
            val raw = resp.optString("result", "")
            if (raw.isEmpty()) continue
            val screen = try {
                JSONObject(raw)
            } catch (e: Exception) {
                continue
            }
            if (screen.optBoolean("nodes_omitted", false)) continue
            val nodes = screen.optJSONArray("nodes") ?: continue
            screen.remove("nodes")
            screen.put("nodes_omitted", true)
            screen.put("nodes_count", nodes.length())
            screen.put(
                "nodes_note",
                "지난 단계의 화면입니다. 항목 목록은 지워졌으니 지금 화면은 get_screen_state로 다시 읽으세요."
            )
            resp.put("result", screen.toString())
        }
    }

    /**
     * The first request of a command goes out with a picture of the screen the
     * owner is looking at, so the plan starts from what is actually there and
     * not from a guess about the app that happens to be open.
     */
    private fun openingParts(
        svc: PhoneLinkAccessibilityService,
        command: String,
        talkOnly: Boolean
    ): JSONArray {
        val parts = JSONArray().put(JSONObject().put("text", command))
        if (talkOnly) {
            // A question gets no photograph: there is nothing to press, and the
            // answer must be the few hundred milliseconds it takes to speak.
            parts.put(JSONObject().put("text", stateNote(svc)))
            return parts
        }
        val mode = Prefs.visionMode(svc)
        if (mode == VISION_TEXT) return parts
        val shot = svc.captureForVision() ?: return parts
        val dm = svc.resources.displayMetrics
        parts.put(imagePart(shot))
        parts.put(JSONObject().put("text", "[지금 화면 사진] " + ScreenShotter.mapNote(shot, dm.widthPixels, dm.heightPixels)))
        return parts
    }

    // ------------------------------------------------------------------ loop

    private suspend fun runLoop(
        ctx: Context,
        command: String,
        svc: PhoneLinkAccessibilityService,
        id: Int,
        fromRelay: Boolean = false,
        onFinished: ((Boolean, String) -> Unit)? = null
    ) {
        val conv = ArrayList<JSONObject>(committed.size)
        for (t in committed) conv.add(clone(t))
        sanitizeAndTrim(conv)

        var mode = Prefs.visionMode(ctx)
        if (mode == Prefs.VISION_UNSET) mode = VISION_IN_RESPONSE
        var repairs = 0
        var steps = 0
        // What this run actually ended with — the relay reports it, so it is read
        // from this run's own branches and not from the shared stop reason.
        var outcomeOk = false
        var outcomeWhy = ""
        var lastSaid = ""
        /**
         * 마지막으로 **무엇인가를 한** 도구의 결과 (v4.4.5).
         *
         * 릴레이는 이 값을 그대로 홈허브에 `ok`로 보내고, 홈허브는 그것으로 기기
         * 타일을 고친다. 그래서 "마지막 누름이 실패했는데 모델이 말로 마무리했다"를
         * 성공으로 보내면 안 된다 — 실패는 실패로 돌려야 한다.
         */
        var lastActionOk: Boolean? = null
        // A status question is answered in words with the tools switched off.
        val talkOnly = isTalkOnly(command)
        // A repeat is a repeat inside one command, not across commands.
        lastActionSig = ""
        lastActionCount = 0
        try {
            val guide = loadGuide(ctx)
            conv.add(content("user", openingParts(svc, command, talkOnly)))

            while (steps < MAX_STEPS) {
                if (!stepAllowed(ctx)) {
                    val why = if (Prefs.isPaused(ctx)) "주인이 일시정지" else "중단"
                    noteStop(why)
                    ui("⏹ $why — 이어서 하려면 ▶ 재개를 누르고 다시 말해 주세요.")
                    break
                }
                if (!waitWhileOwnerTyping(ctx)) {
                    noteStop("주인이 입력 중이라 잠시 멈춤")
                    ui("⏹ 주인 입력 중이라 잠시 멈췄습니다.")
                    break
                }

                sanitizeAndTrim(conv)
                pruneImages(conv)
                pruneOldScreenReads(conv)
                val resp = GeminiClient.generate(ctx, guide, conv, disableTools = talkOnly, forRelay = fromRelay)
                if (resp.notice != null) ui("ℹ️ ${resp.notice}")
                if (resp.error != null) {
                    // A 400 that comes with pictures is almost always the shape
                    // of the image part. Step down to the next shape once, learn
                    // it, and only then treat 400 as broken history.
                    if (resp.code == 400 && mode != VISION_TEXT && hasImages(conv)) {
                        mode = if (mode == VISION_IN_RESPONSE) VISION_SIBLING else VISION_TEXT
                        Prefs.setVisionMode(ctx, mode)
                        stripImages(conv)
                        ui(
                            if (mode == VISION_SIBLING) {
                                "ℹ️ 사진을 응답 안에 못 넣어 이번엔 글자만으로 보내고, 다음 화면 읽기부터 옆에 붙입니다."
                            } else {
                                "ℹ️ 이 모델이 사진을 받지 못해 화면 글자만으로 계속합니다."
                            }
                        )
                        continue
                    }
                    // 400 almost always means the history shape is broken. Fix it
                    // and replay; if that is not enough, start the conversation
                    // over with only the owner's current command.
                    if (resp.code == 400 && repairs < 2) {
                        repairs++
                        if (repairs == 1) {
                            sanitizeAndTrim(conv)
                            ui("ℹ️ 대화 순서를 정리하고 다시 시도합니다.")
                        } else {
                            resetTo(conv, command)
                            ui("ℹ️ 이전 대화 기록을 비우고 새로 시작합니다.")
                        }
                        continue
                    }
                    ui("⚠️ ${resp.error}")
                    service?.overlayController()?.setPetState("alert")
                    break
                }
                val parts = resp.parts
                if (parts == null || parts.length() == 0) {
                    ui("⚠️ 모델 응답이 비어 있습니다.")
                    break
                }

                val calls = ArrayList<JSONObject>()
                val textBuf = StringBuilder()
                val modelParts = JSONArray()
                for (i in 0 until parts.length()) {
                    val p = parts.optJSONObject(i) ?: continue
                    if (p.optBoolean("thought", false)) continue
                    modelParts.put(clone(p))
                    if (p.has("functionCall")) {
                        val call = p.optJSONObject("functionCall")
                        if (call != null) calls.add(call)
                    } else if (p.has("text")) {
                        val t = p.optString("text", "")
                        if (t.isNotEmpty()) textBuf.append(t)
                    }
                }
                if (modelParts.length() == 0) break
                conv.add(content("model", modelParts))

                val said = textBuf.toString().trim()
                if (said.isNotEmpty()) {
                    lastSaid = said
                    ui("💬 $said")
                }

                if (calls.isEmpty() || talkOnly) {
                    // A command answered in words is a success only when the last
                    // action it took actually worked (v4.4.5). The words alone are
                    // not proof: the relay reports this as `ok` to the HomeHub.
                    val actionFailed = !talkOnly && lastActionOk == false
                    outcomeOk = HomeHubRelay.commandOk(
                        talkOnly = talkOnly,
                        actionFailed = actionFailed,
                        saidSomething = said.isNotEmpty(),
                        actionTook = lastActionOk == true
                    )
                    if (!talkOnly) {
                        if (actionFailed) {
                            noteStop("마지막 동작이 실패해서 끝남")
                            outcomeWhy = "마지막 동작이 실패해서 끝남"
                        } else {
                            // A question answered in words leaves the last real stop
                            // reason where it was, for the next "왜 멈췄어?".
                            noteStop("정상 완료")
                        }
                    }
                    break
                }

                // Every call in this turn gets an answer, even when the run stops
                // halfway: a turn with fewer responses than calls poisons the
                // whole history.
                val responses = JSONArray()
                var stopped = false
                for (call in calls) {
                    val name = call.optString("name", "")
                    val args = call.optJSONObject("args") ?: JSONObject()
                    val out: ToolExecutor.Out = when {
                        stopped || halt || !stepAllowed(ctx) -> {
                            stopped = true
                            if (halt && stepAllowed(ctx)) noteStop("주인이 새 말을 해서 하던 일을 멈춤")
                            else if (!stepAllowed(ctx)) noteStop("일시정지")
                            ToolExecutor.refused("중단되어 실행하지 않았습니다.")
                        }
                        !waitWhileOwnerTyping(ctx) -> {
                            stopped = true
                            noteStop("주인이 입력 중이라 잠시 멈춤")
                            ToolExecutor.refused("주인 입력 중이라 실행하지 않았습니다.")
                        }
                        else -> {
                            val repeat = noticeRepeat(name, args)
                            if (repeat != null) {
                                progress("같은 자리라 다른 길을 찾는 중…")
                                ToolExecutor.hint(repeat)
                            } else {
                                progress(progressLabel(svc, name, args))
                                val result = try {
                                    ToolExecutor.execute(svc, name, args, fromRelay)
                                } catch (e: Throwable) {
                                    ToolExecutor.refused("도구 실행 오류: ${e.message}")
                                }
                                // 무엇인가를 한 도구의 마지막 결과를 기억한다 —
                                // 릴레이 결과의 ok가 여기서 갈린다.
                                if (isActionTool(name)) lastActionOk = okOf(result)
                                // The chat carries what the owner needs to know:
                                // a real failure or a stop, never the step log.
                                if (!okOf(result)) ui("⚠️ " + result.short)
                                if (result.fatal) {
                                    stopped = true
                                    noteStop(result.short)
                                }
                                result
                            }
                        }
                    }
                    responses.put(functionResponse(call, name, out, mode))
                    if (out.shot != null && !stopped) {
                        if (mode == VISION_SIBLING) responses.put(imagePart(out.shot))
                    }
                }
                conv.add(content("user", responses))

                if (stopped || halt) {
                    halt = true
                    ui("⏹ 멈췄어요 — " + lastStopReason + ". 이어서 하려면 말씀해 주세요.")
                    break
                }
                steps++
            }

            if (steps >= MAX_STEPS && !halt) {
                noteStop("단계 60개를 다 써서 멈춤")
                outcomeWhy = lastStopReason
                ui("…단계가 길어져 여기서 멈췄습니다. 이어서 말씀해 주세요.")
            }
        } catch (e: CancellationException) {
            outcomeWhy = "주인이 새 말을 해서 멈췄어요"
            throw e
        } catch (e: Throwable) {
            noteStop("오류: ${e.message}")
            outcomeWhy = lastStopReason
            ui("⚠️ 오류: ${e.message}")
        } finally {
            // A superseded run leaves the history and the running flag to the
            // run that replaced it.
            if (id == runId) {
                commit(conv)
                running = false
                service?.overlayController()?.progressDone()
                service?.overlayController()
                    ?.setPetState(if (Prefs.isPaused(ctx)) "paused" else "idle")
            }
            if (onFinished != null) {
                // A failure carries its reason, not just the model's last words:
                // 홈허브 오피스 기록과 기기 타일이 이 한 줄로 갈린다.
                val reason = outcomeWhy.ifEmpty { lastStopReason }
                val message = when {
                    outcomeOk -> lastSaid.ifEmpty { "완료했어요." }
                    lastSaid.isEmpty() -> reason
                    else -> lastSaid + " (" + reason + ")"
                }
                try {
                    onFinished(outcomeOk, message)
                } catch (t: Throwable) {
                    CrashCatcher.noteGlobal("명령 결과 전달", t)
                }
            }
        }
    }

    /** 화면을 실제로 바꾸는 도구 — 마지막 결과가 릴레이의 성패를 가른다. */
    private val ACTION_TOOLS = setOf(
        "click_node", "click_by_text", "tap_xy", "scroll", "swipe", "drag",
        "edit_text", "go_home", "go_back", "open_app"
    )

    private fun isActionTool(name: String): Boolean = name in ACTION_TOOLS

    /** Whether a tool call actually did what it was asked, read from its own answer. */
    private fun okOf(out: ToolExecutor.Out): Boolean = try {
        JSONObject(out.json).optBoolean("ok", false)
    } catch (e: Exception) {
        false
    }

    /**
     * A screen tap repeated for the third time in a row is not going to work
     * the third time either. The call is answered without being run, and the
     * model is told to change course instead of hammering the same button.
     */
    private fun noticeRepeat(name: String, args: JSONObject): String? {
        val guarded = name == "click_node" || name == "click_by_text" || name == "tap_xy"
        if (!guarded) return null
        val sig = name + "|" + args.toString()
        if (sig == lastActionSig) {
            lastActionCount++
        } else {
            lastActionSig = sig
            lastActionCount = 1
        }
        if (lastActionCount < 3) return null
        return "같은 동작을 이미 두 번 반복했는데 화면이 그대로입니다. 같은 버튼을 또 누르지 말고 " +
            "다른 버튼을 찾거나 scroll·go_back·wait_seconds로 경로를 바꾸세요."
    }

    private fun functionResponse(
        call: JSONObject,
        name: String,
        out: ToolExecutor.Out,
        mode: Int
    ): JSONObject {
        val body = JSONObject()
            .put("name", name)
            .put("response", JSONObject().put("result", out.json))
        val id = call.optString("id", "")
        if (id.isNotEmpty()) body.put("id", id)
        if (out.shot != null && mode == VISION_IN_RESPONSE) {
            body.put("parts", JSONArray().put(imagePart(out.shot)))
        }
        return JSONObject().put("functionResponse", body)
    }
}
