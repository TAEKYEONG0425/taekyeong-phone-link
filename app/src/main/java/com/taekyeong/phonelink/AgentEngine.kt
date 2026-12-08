package com.taekyeong.phonelink

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * The Gemini loop: owner command in, tool calls out, progress lines back to the
 * overlay chat. It stops on the first guard refusal and cannot restart itself.
 *
 * Turn order matters to the API. Every request carries a history where a
 * `model` turn with `functionCall` parts is followed immediately by a `user`
 * turn with exactly one `functionResponse` per call, and nothing else. Any
 * turn that breaks that pairing (a call nobody answered, an answer to a call
 * that is no longer in the history) makes every later request fail with
 * "function response turn comes immediately after a function call turn".
 * [sanitize] enforces the shape before each request and after each run.
 */
object AgentEngine {
    private const val MAX_STEPS = 30

    /** Turns kept between commands. A step is 2 turns, so this is ~20 steps. */
    private const val MAX_TURNS = 40

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var service: PhoneLinkAccessibilityService? = null
    private val committed = ArrayList<JSONObject>()
    private var job: Job? = null

    @Volatile private var running = false
    @Volatile private var halt = false
    @Volatile var ownerTyping = false

    fun attach(s: PhoneLinkAccessibilityService) {
        service = s
    }

    fun detach() {
        service = null
        halt = true
        job?.cancel()
        job = null
        running = false
    }

    fun isRunning(): Boolean = running

    private fun ui(text: String) {
        service?.overlayController()?.addLine(text)
    }

    /** Owner pressed stop. Nothing inside the loop can undo this. */
    fun stop() {
        halt = true
        job?.cancel()
        job = null
        running = false
    }

    fun submit(command: String) {
        val svc = service
        if (svc == null) {
            ui("⚠️ 접근성 서비스가 꺼져 있습니다. 설정에서 '금콩 링크'를 켜 주세요.")
            return
        }
        val ctx = svc.applicationContext
        if (Prefs.apiKey(ctx).isBlank()) {
            ui("⚠️ Gemini API 키가 없습니다. 앱 설정에서 입력해 주세요.")
            return
        }
        if (Prefs.stopped(ctx)) {
            ui("⏹ 정지 상태입니다. 재개는 폰 주인(생체 해제)만 할 수 있어요.")
            return
        }
        if (!Gate.isUnlocked(ctx)) {
            ui("🔒 잠금 상태입니다. 생체 해제 후 다시 말해 주세요.")
            return
        }
        if (!Prefs.eyeOn(ctx)) {
            ui("👁 눈(보기)이 꺼져 있습니다. 설정에서 켜 주세요.")
            return
        }
        if (running) {
            ui("⏳ 아직 진행 중입니다. 끝나면 말씀드릴게요.")
            return
        }
        halt = false
        running = true
        job = scope.launch { runLoop(ctx, command, svc) }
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
        !halt && !Prefs.stopped(ctx) && Gate.isUnlocked(ctx) && Prefs.eyeOn(ctx)

    private fun describe(name: String, args: JSONObject): String = when (name) {
        "get_screen_state" -> "화면 읽기"
        "click_node" -> "항목 ${args.optInt("node_id", -1)} 누르기"
        "click_by_text" -> "'${args.optString("text", "")}' 누르기"
        "tap_xy" -> "(${args.optInt("x", 0)}, ${args.optInt("y", 0)}) 누르기"
        "scroll" -> "스크롤 ${args.optString("direction", "down")}"
        "swipe" -> "밀기"
        "drag" -> "끌기"
        "edit_text" -> "글자 입력"
        "go_back" -> "뒤로"
        "go_home" -> "홈"
        else -> name
    }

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

    /** One response per call, same count, no text mixed in. */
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

    // ------------------------------------------------------------------ loop

    private suspend fun runLoop(
        ctx: Context,
        command: String,
        svc: PhoneLinkAccessibilityService
    ) {
        val conv = ArrayList<JSONObject>(committed.size)
        for (t in committed) conv.add(clone(t))
        sanitizeAndTrim(conv)

        var repairs = 0
        var steps = 0
        try {
            val guide = loadGuide(ctx)
            conv.add(content("user", JSONArray().put(JSONObject().put("text", command))))

            while (steps < MAX_STEPS) {
                if (!stepAllowed(ctx)) {
                    ui("⏹ 잠금·정지로 멈췄습니다.")
                    break
                }
                if (!waitWhileOwnerTyping(ctx)) {
                    ui("⏹ 주인 입력 중이라 잠시 멈췄습니다.")
                    break
                }

                sanitizeAndTrim(conv)
                val resp = GeminiClient.generate(ctx, guide, conv)
                if (resp.notice != null) ui("ℹ️ ${resp.notice}")
                if (resp.error != null) {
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
                if (said.isNotEmpty()) ui("💬 $said")

                if (calls.isEmpty()) break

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
                            ToolExecutor.refused("중단되어 실행하지 않았습니다.")
                        }
                        !waitWhileOwnerTyping(ctx) -> {
                            stopped = true
                            ToolExecutor.refused("주인 입력 중이라 실행하지 않았습니다.")
                        }
                        else -> {
                            ui("▶ " + describe(name, args))
                            val result = try {
                                ToolExecutor.execute(svc, name, args)
                            } catch (e: Throwable) {
                                ToolExecutor.refused("도구 실행 오류: ${e.message}")
                            }
                            ui("   ↳ " + result.short)
                            if (result.fatal) stopped = true
                            result
                        }
                    }
                    responses.put(functionResponse(call, name, out))
                }
                conv.add(content("user", responses))

                if (stopped || halt) {
                    halt = true
                    ui("⏹ 멈췄습니다. 필요한 것이 있으면 말씀해 주세요.")
                    break
                }
                steps++
            }

            if (steps >= MAX_STEPS && !halt) {
                ui("…단계가 길어져 여기서 멈췄습니다. 이어서 말씀해 주세요.")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            ui("⚠️ 오류: ${e.message}")
        } finally {
            commit(conv)
            running = false
        }
    }

    private fun functionResponse(call: JSONObject, name: String, out: ToolExecutor.Out): JSONObject {
        val body = JSONObject()
            .put("name", name)
            .put("response", JSONObject().put("result", out.json))
        val id = call.optString("id", "")
        if (id.isNotEmpty()) body.put("id", id)
        return JSONObject().put("functionResponse", body)
    }
}
