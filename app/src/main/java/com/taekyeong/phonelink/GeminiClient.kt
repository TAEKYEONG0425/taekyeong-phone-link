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

    private class Call(val parts: JSONArray?, val error: String?, val code: Int)

    /**
     * Sends the conversation. The saved model goes first; when the API says
     * that name is gone or not allowed for this key (404 or 403), each name in
     * [Prefs.FALLBACK_MODELS] is tried in turn and the first one that answers is
     * saved, so an old name or a restricted key never blocks the owner.
     *
     * Only a 404/403 moves to the next name: a 400 or a network error is about
     * this request, and replaying it under another model would not fix it.
     */
    fun generate(ctx: Context, systemText: String, history: List<JSONObject>): Response {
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
            var withThinking = Prefs.thinkingOk(ctx) && fastThinkingModel(model)
            var call = callModel(key, model, systemText, history, withThinking)
            // A model that refuses thinkingConfig answers 400; the same request
            // without it is retried once and the refusal is remembered.
            if (call.code == 400 && withThinking) {
                val plain = callModel(key, model, systemText, history, false)
                if (plain.error == null) {
                    Prefs.setThinkingOk(ctx, false)
                    withThinking = false
                    call = plain
                }
            }
            if (call.error == null) {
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

    /**
     * The thinking budget is what makes a several-step 신청 flow land, but the
     * top of it costs seconds on every turn. Low thinking keeps the planning and
     * gives the owner an answer in a fraction of the time.
     */
    private fun fastThinkingModel(model: String): Boolean {
        val m = model.lowercase()
        return m.startsWith("gemini-4-") || m.startsWith("gemini-3")
    }

    private fun callModel(
        key: String,
        model: String,
        systemText: String,
        history: List<JSONObject>,
        withThinking: Boolean
    ): Call {
        val url = "$BASE/models/" + Uri.encode(model) + ":generateContent?key=" + Uri.encode(key)

        val body = JSONObject()
        body.put("contents", JSONArray(history))
        body.put(
            "systemInstruction",
            JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText)))
        )
        body.put("tools", JSONArray().put(JSONObject().put("functionDeclarations", Tools.declarations())))
        val generation = JSONObject().put("temperature", 0.2).put("maxOutputTokens", 4096)
        if (withThinking) {
            generation.put("thinkingConfig", JSONObject().put("thinkingLevel", "low"))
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
            return Call(parts, null, code)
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
