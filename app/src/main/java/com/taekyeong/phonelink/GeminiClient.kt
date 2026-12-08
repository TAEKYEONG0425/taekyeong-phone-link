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
     * Sends the conversation with the saved model. When the API says the model
     * is gone (404), the call is replayed once with [Prefs.DEFAULT_MODEL] and
     * that model is saved, so an old saved name never blocks the owner.
     */
    fun generate(ctx: Context, systemText: String, history: List<JSONObject>): Response {
        val key = Prefs.apiKey(ctx)
        if (key.isBlank()) return Response(null, "API 키가 없습니다. 설정에서 입력해 주세요.")
        val model = Prefs.model(ctx)

        val first = callModel(key, model, systemText, history)
        if (first.error == null) return Response(first.parts, null, null, first.code)

        if (first.code == 404 && !model.equals(Prefs.DEFAULT_MODEL, ignoreCase = true)) {
            val second = callModel(key, Prefs.DEFAULT_MODEL, systemText, history)
            if (second.error == null) {
                Prefs.setModel(ctx, Prefs.DEFAULT_MODEL)
                return Response(
                    second.parts,
                    null,
                    "$model 은(는) 지금 쓸 수 없어 ${Prefs.DEFAULT_MODEL} 로 바꿔 진행했습니다.",
                    second.code
                )
            }
        }
        return Response(null, first.error, null, first.code)
    }

    private fun callModel(
        key: String,
        model: String,
        systemText: String,
        history: List<JSONObject>
    ): Call {
        val url = "$BASE/models/" + Uri.encode(model) + ":generateContent?key=" + Uri.encode(key)

        val body = JSONObject()
        body.put("contents", JSONArray(history))
        body.put(
            "systemInstruction",
            JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText)))
        )
        body.put("tools", JSONArray().put(JSONObject().put("functionDeclarations", Tools.declarations())))
        body.put(
            "generationConfig",
            JSONObject().put("temperature", 0.2).put("maxOutputTokens", 4096)
        )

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

            // Newest families first, then the current default at the very top.
            names.sortWith(compareByDescending<String> { it })
            names.remove(Prefs.DEFAULT_MODEL)
            names.add(0, Prefs.DEFAULT_MODEL)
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
