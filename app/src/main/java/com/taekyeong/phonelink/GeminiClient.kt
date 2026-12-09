package com.taekyeong.phonelink

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Direct connection to the Gemini API with the owner's own key.
 * No server in between: requests go straight from the phone to
 * generativelanguage.googleapis.com.
 */
object GeminiClient {

    private const val BASE = "https://generativelanguage.googleapis.com/v1beta"

    /**
     * [notice] is a line the owner should see even though the call worked.
     * [code] is the HTTP status, so the caller can tell a broken history (400)
     * from a missing model (404) or a network problem (-1).
     */
    class Response(
        val parts: JSONArray?,
        val error: String?,
        val notice: String? = null,
        val code: Int = 0
    )

    class ModelList(val names: List<String>, val error: String?)

    private class Call(
        val parts: JSONArray?,
        val error: String?,
        val code: Int,
        val usage: JSONObject? = null
    )

    /**
     * Sends the conversation. The saved model goes first; when the API says
     * that name is gone or not allowed for this key (404 or 403), each name in
     * [Prefs.FALLBACK_MODELS] is tried in turn and the first one that answers is
     * saved, so an old name or a restricted key never blocks the owner.
     *
     * Only a 404/403 moves to the next name: a 400 or a network error is about
     * this request, and replaying it under another model would not fix it.
     *
     * [disableTools] is not a hint to the model but a lock on the request:
     * `functionCallingConfig.mode = "NONE"` is sent with it, so an answer to
     * "왜 멈췄어?" cannot turn into a press or a screen read even if the model
     * wanted one. The question is answered from the words already in the
     * history.
     */
    fun generate(
        ctx: Context,
        systemText: String,
        history: List<JSONObject>,
        disableTools: Boolean = false,
        forRelay: Boolean = false
    ): Response {
        val key = Prefs.apiKey(ctx)
        if (key.isBlank()) return Response(null, "API 키가 없습니다. 설정에서 입력해 주세요.")

        val saved = Prefs.model(ctx)
        val chain = ArrayList<String>(Prefs.FALLBACK_MODELS.size + 1)
        chain.add(saved)
        for (m in Prefs.FALLBACK_MODELS) {
            if (chain.none { it.equals(m, ignoreCase = true) }) chain.add(m)
        }

        var lastError: String? = null
        var lastCode = 0
        for (model in chain) {
            var thinking = if (Prefs.thinkingOk(ctx)) thinkingModeFor(model) else THINK_NONE
            var call = callModel(key, model, systemText, history, thinking, disableTools, forRelay = forRelay)
            // A model that refuses thinkingConfig answers 400; the same request
            // without it is retried once and the refusal is remembered.
            if (call.code == 400 && thinking != THINK_NONE) {
                val plain = callModel(key, model, systemText, history, THINK_NONE, disableTools, forRelay = forRelay)
                if (plain.error == null) {
                    Prefs.setThinkingOk(ctx, false)
                    thinking = THINK_NONE
                    call = plain
                }
            }
            // A model or key that refuses `toolConfig` is asked once more with
            // no tools at all: a status question must still get its words.
            if (call.code == 400 && disableTools) {
                val bare = callModel(
                    key, model, systemText, history, THINK_NONE,
                    disableTools = true, omitTools = true
                )
                if (bare.error == null) call = bare
            }
            if (call.error == null) {
                // The API's own count for this answer, added to today and the
                // running total for the settings card.
                call.usage?.let { Usage.record(ctx, model, it) }
                if (!model.equals(saved, ignoreCase = true)) {
                    Prefs.setModel(ctx, model)
                    return Response(
                        call.parts,
                        null,
                        "$saved 은(는) 지금 쓸 수 없어 $model 로 바꿔 진행했습니다.",
                        call.code
                    )
                }
                return Response(call.parts, null, null, call.code)
            }
            lastError = call.error
            lastCode = call.code
            if (call.code != 404 && call.code != 403) break
        }
        return Response(null, lastError, null, lastCode)
    }

    /** No `thinkingConfig` at all: the plainest, fastest request. */
    private const val THINK_NONE = 0

    /** `thinkingConfig.thinkingLevel = "low"` — the 3/4 line's own knob. */
    private const val THINK_LEVEL_LOW = 1

    /** `thinkingConfig.thinkingBudget = 128` — the 2.5 line's smallest budget. */
    private const val THINK_BUDGET_SMALL = 2

    /** The 2.5 line's own floor; anything smaller is refused with a 400. */
    private const val SMALL_BUDGET = 128

    /**
     * What to ask of this model's thinking, if anything.
     *
     * The thinking budget is what makes a several-step 신청 flow land, but the
     * top of it costs seconds on every turn. The 3/4 line takes
     * `thinkingLevel = "low"`; the 2.5 line has no level knob and thinks without
     * a budget until it decides to stop, so it is pinned to its own floor of
     * 128 — enough to plan, and an answer in a fraction of the time.
     */
    private fun thinkingModeFor(model: String): Int {
        val m = model.lowercase()
        return when {
            m.startsWith("gemini-4-") || m.startsWith("gemini-3") -> THINK_LEVEL_LOW
            m.startsWith("gemini-2.5") || m.startsWith("gemini-2.0") -> THINK_BUDGET_SMALL
            else -> THINK_NONE
        }
    }

    private fun callModel(
        key: String,
        model: String,
        systemText: String,
        history: List<JSONObject>,
        thinking: Int,
        disableTools: Boolean,
        forRelay: Boolean = false,
        omitTools: Boolean = false
    ): Call {
        val url = "$BASE/models/" + Uri.encode(model) + ":generateContent?key=" + Uri.encode(key)

        val body = JSONObject()
        body.put("contents", JSONArray(history))
        body.put(
            "systemInstruction",
            JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText)))
        )
        if (!omitTools) {
            body.put("tools", JSONArray().put(JSONObject().put("functionDeclarations", Tools.declarations(forRelay))))
        }
        if (disableTools && !omitTools) {
            // A plain question turn. The declarations stay so the request shape
            // does not change, but the mode makes any call an impossibility.
            body.put(
                "toolConfig",
                JSONObject().put(
                    "functionCallingConfig",
                    JSONObject().put("mode", "NONE")
                )
            )
        }
        val generation = JSONObject().put("temperature", 0.7).put("maxOutputTokens", 4096)
        when (thinking) {
            THINK_LEVEL_LOW ->
                generation.put("thinkingConfig", JSONObject().put("thinkingLevel", "low"))
            THINK_BUDGET_SMALL ->
                generation.put("thinkingConfig", JSONObject().put("thinkingBudget", SMALL_BUDGET))
        }
        body.put("generationConfig", generation)

        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20_000
                readTimeout = 120_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                return Call(null, "Gemini $code: " + extractError(raw), code)
            }
            val root = JSONObject(raw)
            val usage = root.optJSONObject("usageMetadata")
            val candidates = root.optJSONArray("candidates")
            val parts = candidates
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
            if (parts == null) {
                val block = root.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
                val finish = candidates?.optJSONObject(0)?.optString("finishReason").orEmpty()
                val why = when {
                    block.isNotBlank() -> "차단됨($block)"
                    finish.isNotBlank() -> "응답 없음($finish)"
                    else -> "응답 없음"
                }
                return Call(null, why, code)
            }
            return Call(parts, null, code, usage)
        } catch (e: Exception) {
            return Call(null, "연결 오류: ${e.message}", -1)
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Asks the API which models this key may call with generateContent, newest
     * names first, so the owner can pick a live one instead of guessing.
     */
    fun listModels(ctx: Context): ModelList {
        val key = Prefs.apiKey(ctx)
        if (key.isBlank()) return ModelList(emptyList(), "API 키를 먼저 입력해 주세요.")

        var conn: HttpURLConnection? = null
        try {
            val url = "$BASE/models?pageSize=200&key=" + Uri.encode(key)
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 20_000
                readTimeout = 30_000
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) return ModelList(emptyList(), "Gemini $code: " + extractError(raw))

            val arr = JSONObject(raw).optJSONArray("models")
                ?: return ModelList(emptyList(), "모델 목록이 비어 있습니다.")
            val names = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                val methods = m.optJSONArray("supportedGenerationMethods")
                var canGenerate = methods == null
                if (methods != null) {
                    for (j in 0 until methods.length()) {
                        if (methods.optString(j) == "generateContent") canGenerate = true
                    }
                }
                if (!canGenerate) continue
                val name = m.optString("name", "").removePrefix("models/").trim()
                if (name.isEmpty() || names.contains(name)) continue
                names.add(name)
            }
            if (names.isEmpty()) return ModelList(emptyList(), "쓸 수 있는 모델을 찾지 못했습니다.")

            // Newest families first, then the app's own best-first choices at the very top.
            names.sortWith(compareByDescending<String> { it })
            for (m in Prefs.MODEL_CHOICES.reversed()) {
                names.remove(m)
                names.add(0, m)
            }
            return ModelList(names, null)
        } catch (e: Exception) {
            return ModelList(emptyList(), "연결 오류: ${e.message}")
        } finally {
            conn?.disconnect()
        }
    }

    private fun extractError(raw: String): String {
        return try {
            JSONObject(raw).optJSONObject("error")?.optString("message") ?: raw.take(200)
        } catch (e: Exception) {
            raw.take(200)
        }
    }
}
