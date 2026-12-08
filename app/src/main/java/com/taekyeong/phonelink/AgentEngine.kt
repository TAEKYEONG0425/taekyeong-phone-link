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
 */
object AgentEngine {
    private const val MAX_STEPS = 30
    private const val MAX_TURNS = 16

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

    /** Drops a half-finished exchange so the next request stays valid. */
    private fun sanitize(conv: MutableList<JSONObject>) {
        while (conv.isNotEmpty()) {
            val last = conv[conv.size - 1]
            val role = last.optString("role", "")
            val parts = last.optJSONArray("parts") ?: JSONArray()
            var hasCall = false
            var hasResponse = false
            for (i in 0 until parts.length()) {
                val p = parts.optJSONObject(i) ?: continue
                if (p.has("functionCall")) hasCall = true
                if (p.has("functionResponse")) hasResponse = true
            }
            if ((role == "model" && hasCall) || (role == "user" && hasResponse)) {
                conv.removeAt(conv.size - 1)
            } else {
                break
            }
        }
        while (conv.isNotEmpty() && conv[0].optString("role", "") != "user") {
            conv.removeAt(0)
        }
    }

    private fun commit(conv: MutableList<JSONObject>) {
        sanitize(conv)
        committed.clear()
        committed.addAll(conv)
        while (committed.size > MAX_TURNS) {
            committed.removeAt(0)
        }
        sanitize(committed)
    }

    private suspend fun runLoop(
        ctx: Context,
        command: String,
        svc: PhoneLinkAccessibilityService
    ) {
        val conv = ArrayList<JSONObject>(committed)
        try {
            val guide = loadGuide(ctx)
            conv.add(content("user", JSONArray().put(JSONObject().put("text", command))))

            var steps = 0

            while (steps < MAX_STEPS) {
                if (!stepAllowed(ctx)) {
                    ui("⏹ 잠금·정지로 멈췄습니다.")
                    break
                }
                if (!waitWhileOwnerTyping(ctx)) {
                    ui("⏹ 주인 입력 중이라 잠시 멈췄습니다.")
                    break
                }

                val resp = GeminiClient.generate(ctx, guide, conv)
                if (resp.notice != null) ui("ℹ️ ${resp.notice}")
                if (resp.error != null) {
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

                if (calls.isEmpty()) {
                    break
                }

                val responses = JSONArray()
                for (call in calls) {
                    if (!stepAllowed(ctx)) break
                    if (!waitWhileOwnerTyping(ctx)) break
                    val name = call.optString("name", "")
                    val args = call.optJSONObject("args") ?: JSONObject()
                    ui("▶ " + describe(name, args))
                    val out = ToolExecutor.execute(svc, name, args)
                    ui("   ↳ " + out.short)
                    responses.put(
                        JSONObject().put(
                            "functionResponse",
                            JSONObject()
                                .put("name", name)
                                .put("response", JSONObject().put("result", out.json))
                        )
                    )
                    if (out.fatal) {
                        halt = true
                        break
                    }
                }
                if (responses.length() == 0) {
                    halt = true
                } else {
                    conv.add(content("user", responses))
                }
                if (halt) {
                    ui("⏹ 멈췄습니다. 필요한 것이 있으면 말씀해 주세요.")
                    break
                }
                steps++
            }

            if (steps >= MAX_STEPS) {
                ui("…단계가 길어져 여기서 멈췄습니다. 이어서 말씀해 주세요.")
            }
            commit(conv)
        } catch (e: CancellationException) {
            commit(conv)
            throw e
        } catch (e: Throwable) {
            commit(conv)
            ui("⚠️ 오류: ${e.message}")
        } finally {
            running = false
        }
    }
}
