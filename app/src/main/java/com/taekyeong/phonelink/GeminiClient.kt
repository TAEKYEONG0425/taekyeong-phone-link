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

    class Response(val parts: JSONArray?, val error: String?)

    fun generate(ctx: Context, systemText: String, history: List<JSONObject>): Response {
        val key = Prefs.apiKey(ctx)
        if (key.isBlank()) return Response(null, "API 키가 없습니다. 설정에서 입력해 주세요.")
        val model = Prefs.model(ctx)
        val url = "https://generativelanguage.googleapis.com/v1beta/models/" +
            Uri.encode(model) + ":generateContent?key=" + Uri.encode(key)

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
                return Response(null, "Gemini $code: " + extractError(raw))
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
                return Response(null, why)
            }
            return Response(parts, null)
        } catch (e: Exception) {
            return Response(null, "연결 오류: ${e.message}")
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
