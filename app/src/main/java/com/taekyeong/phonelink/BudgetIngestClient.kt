package com.taekyeong.phonelink

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class BudgetIngestResult(
    val ok: Boolean,
    val code: Int,
    val message: String,
    val duplicate: Boolean = false,
    val preview: String = "",
    val transactionId: String = "",
)

/**
 * 가계부 서버 `/api/ingest/notification` 으로 알림 한 건을 보낸다.
 * 안드로이드 클래스 없이 java.net만 써서 JVM 단위 테스트에서 실제 HTTP 서버로 검증한다.
 * 인증은 `Authorization: Bearer <BUDGET_TOKEN>` 헤더 — 서버(lib/auth.js)가 받는 방식 그대로다.
 */
class BudgetIngestClient(private val timeoutMs: Int = 10_000) {

    fun post(endpoint: String, token: String, payload: String): BudgetIngestResult {
        if (endpoint.isBlank()) return BudgetIngestResult(false, 0, "서버 주소가 설정되지 않았습니다.")
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
            }
            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            read(connection)
        } catch (e: Exception) {
            BudgetIngestResult(false, 0, "전송 실패: ${e.javaClass.simpleName} ${e.message ?: ""}".trim())
        } finally {
            connection?.disconnect()
        }
    }

    /** 서버가 살아 있는지, 인증이 필요한지 확인한다(가계부 설정의 "서버 연결 확인"). */
    fun health(endpoint: String, token: String = ""): BudgetIngestResult {
        if (endpoint.isBlank()) return BudgetIngestResult(false, 0, "서버 주소가 설정되지 않았습니다.")
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Accept", "application/json")
                if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
            }
            read(connection)
        } catch (e: Exception) {
            BudgetIngestResult(false, 0, "서버에 닿지 않았습니다: ${e.javaClass.simpleName}")
        } finally {
            connection?.disconnect()
        }
    }

    /** 테스트 알림이 실제로 저장된 경우(옛 서버) 되돌리기 위한 삭제 요청. */
    fun delete(url: String, token: String = ""): BudgetIngestResult {
        if (url.isBlank()) return BudgetIngestResult(false, 0, "서버 주소가 설정되지 않았습니다.")
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "DELETE"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Accept", "application/json")
                if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
            }
            read(connection)
        } catch (e: Exception) {
            BudgetIngestResult(false, 0, "삭제 실패: ${e.javaClass.simpleName}")
        } finally {
            connection?.disconnect()
        }
    }

    private fun read(connection: HttpURLConnection): BudgetIngestResult {
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        val json = try {
            if (body.isBlank()) null else JSONObject(body)
        } catch (e: Exception) {
            null
        }

        if (code in 200..299) {
            val ok = json?.optBoolean("ok", true) ?: true
            val duplicate = json?.optBoolean("duplicate", false) ?: false
            val parsed = json?.optJSONObject("parsed")
            val amount = parsed?.optLong("amount", 0L) ?: 0L
            val merchant = parsed?.optString("memo", "").orEmpty()
            val preview = if (amount > 0) {
                buildString {
                    append(merchant.ifBlank { "알림 결제" })
                    append(" ")
                    append(String.format(java.util.Locale.KOREA, "%,d", amount))
                    append("원")
                }
            } else {
                json?.optString("version", "")?.let { if (it.isNotBlank()) "v$it" else "" } ?: ""
            }
            return BudgetIngestResult(
                ok = ok,
                code = code,
                message = if (duplicate) "이미 저장된 알림" else "저장됨",
                duplicate = duplicate,
                preview = preview,
                transactionId = json?.optJSONObject("transaction")?.optString("id").orEmpty(),
            )
        }

        val jsonMessage = json?.optJSONObject("error")?.optString("message").orEmpty()
        val message = when {
            jsonMessage.isNotBlank() -> jsonMessage
            code == 401 -> "인증 토큰이 필요하거나 값이 다릅니다."
            code == 422 -> "알림에서 금액을 찾지 못했습니다."
            else -> "HTTP $code"
        }
        return BudgetIngestResult(false, code, message, preview = body.take(120))
    }
}
