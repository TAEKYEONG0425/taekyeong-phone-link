package com.taekyeong.phonelink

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
 * GEMS 실거래 켜기/끄기 — 오라클 aigit 중계 `POST /api/gems/control` (v4.9.1).
 *
 *   POST {오라클 중계 주소}/api/gems/control
 *   Authorization: Bearer <GEMS_CONTROL_TOKEN>
 *   Content-Type: application/json
 *   { "action": "start" | "stop" }
 *
 * 지키는 것
 *  - 제어 토큰(`GEMS_CONTROL_TOKEN`)은 조회 열쇠(`GEMS_RELAY_TOKEN`)·분석 요청 토큰
 *    (`GEMS_SINGLE_REVIEW_TOKEN`)·게이트웨이 토큰과 **다르게** 저장한다. 같은 값이면 [controlToken]
 *    이 null 을 돌려주고 앱은 요청을 보내지 않는다(서버도 401·503 으로 막는다).
 *  - 요청 본문은 `{"action":"start"}` 또는 `{"action":"stop"}` 하나뿐이다 — 종목·수량·계좌 같은
 *    값을 섞지 않는다([body] 가 enum 만 받는다).
 *  - 토큰은 로그·크래시 기록에 남기지 않는다. 응답이 거절이면 서버가 준 코드·문구를 사람 말로
 *    바꿔 보여 준다([errorMessage]).
 *  - 성공해도 상태를 지어내지 않는다 — 응답의 `live` 값(있으면)으로 말하고, 화면은 곧바로
 *    스냅샷을 다시 읽어 실제 `system.system.live` 를 확인한다.
 */
object GemsControl {

    const val PATH = "/api/gems/control"
    const val ACTION_START = "start"
    const val ACTION_STOP = "stop"

    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 20_000
    private const val MAX_BYTES = 64 * 1024

    /** 허용된 동작 두 가지뿐 — 다른 값은 본문에 담을 수 없다. */
    enum class Action(val wire: String, val label: String) {
        START(ACTION_START, "실거래 켜기"),
        STOP(ACTION_STOP, "실거래 끄기")
    }

    /** 제어 요청 한 번의 결과. [message] 는 화면에 그대로 보여 줄 사람 말. */
    class Outcome(
        val ok: Boolean,
        val http: Int,
        val live: Boolean?,
        val serverCode: String?,
        val serverError: String?,
        val message: String,
        val pending: Boolean = false
    ) {
        val uncertain get() = serverCode in setOf("PC_RESULT_UNKNOWN", "TIMEOUT", "gems_upstream_timeout") ||
            http == 504 || (http == 502 && serverCode != "gems_upstream_auth")
    }

    /** 요청 주소 — 오라클 중계 주소 + `/api/gems/control`. 주소가 형식에 맞지 않으면 null. */
    fun controlUrl(base: String, fallback: String = GemsJson.GEMS_RELAY_DEFAULT): String? {
        val normalized = GemsJson.normalizeBase(base, fallback) ?: return null
        return normalized.trimEnd('/') + PATH
    }

    /**
     * 실거래 제어에 쓸 토큰을 고른다. 공백만 있거나 형식이 틀리면 null.
     * 조회·분석·게이트웨이 토큰과 **같은 값이면 null** — fallback 하지 않는다.
     */
    fun controlToken(
        control: String,
        relayToken: String,
        singleReviewToken: String,
        gatewayToken: String = ""
    ): String? {
        val token = control.trim()
        if (!GemsPrivate.validToken(token)) return null
        val others = listOf(relayToken, singleReviewToken, gatewayToken)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (others.any { it == token }) return null
        return token
    }

    /** 요청 본문 — `{"action":"start"}` 또는 `{"action":"stop"}` 하나뿐. */
    fun body(action: Action): String = "{\"action\":\"" + action.wire + "\"}"

    /** 요청 헤더 — 오라클 aigit 중계 규격 그대로. Authorization 외에는 토큰을 싣지 않는다. */
    fun headers(token: String): Map<String, String> = linkedMapOf(
        "Authorization" to "Bearer " + token.trim(),
        "Content-Type" to "application/json",
        "Accept" to "application/json",
        "User-Agent" to LinkongVersion.UA
    )

    /** 스냅샷(중계)에서 지금 `live` 상태 — 값이 없거나 해석하지 못하면 null(지어내지 않는다). */
    fun liveOf(relay: GemsJson.Relay?): Boolean? {
        val raw = relay?.sections?.get("system") ?: return null
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val st = root.optJSONObject("system") ?: return null
        if (!st.has("live")) return null
        return when (val value = st.opt("live")) {
            is Boolean -> value
            is String -> when (value.trim().lowercase()) {
                "true" -> true
                "false" -> false
                else -> null
            }
            else -> null
        }
    }

    /** 성공 응답을 사람 말로. 응답의 `live` 가 요청과 어긋나면 지어내지 않고 다시 확인하라고 말한다. */
    fun successMessage(action: Action, live: Boolean?): String = when (action) {
        Action.START -> when (live) {
            true -> "실거래 가동 중"
            else -> "시작 요청 접수 · PC 가동 확인 중"
        }
        Action.STOP -> when (live) {
            true -> "요청은 전달됐지만 실거래가 아직 켜져 있습니다 · 상태를 다시 확인합니다"
            false -> "실거래를 껐습니다"
            null -> "정지 요청 접수 · PC 종료 확인 중"
        }
    }

    /** 거절 응답을 사람 말로. 토큰 값은 절대 넣지 않는다. */
    fun errorMessage(code: Int, serverCode: String?, serverError: String?): String {
        val detail = serverError?.trim()?.takeIf { it.isNotEmpty() }
        val base = when (code) {
            400 -> when (serverCode) {
                "START_PENDING" -> "이미 시작 점검 중이거나 예약이 있습니다"
                "START_FAILED" -> "PC 실행기 시작 실패 · 운영 설정과 차단 사유를 확인하세요"
                // v5.0.5 — 운영 승인 기간 전에는 예약(자동 시작)은 있어도 즉시 시작은 거절된다.
                "APPROVAL_TIME", "APPROVAL_TIME_INVALID", "R3_PRODUCTION_APPROVAL_TIME_INVALID" ->
                    "운영 승인 기간 전입니다 · 지금은 즉시 시작할 수 없고 예약된 자동 시작 시각을 기다려야 합니다 (APPROVAL_TIME)"
                "gems_action_invalid" -> "요청한 동작이 올바르지 않습니다"
                else -> if (serverCode?.matches(Regex("[A-Z][A-Z0-9_]{1,50}")) == true)
                    "PC가 요청을 거절했습니다 · $serverCode" else "요청 형식이 올바르지 않습니다"
            }
            401 -> "제어 토큰이 올바르지 않습니다 · 설정에서 GEMS_CONTROL_TOKEN(실거래 제어 전용)을 확인하세요"
            403 -> "이 토큰으로는 실거래를 켜고 끌 수 없습니다 · 전용 제어 토큰을 확인하세요"
            405 -> "지원하지 않는 요청 방식입니다"
            409 -> "지금은 실거래 상태를 바꿀 수 없습니다 · " + (detail ?: "장중이 아니거나 PC가 거부했습니다")
            413 -> "요청이 너무 큽니다"
            502 -> when (serverCode) {
                "gems_upstream_auth" -> "집 PC가 제어 토큰을 거부했습니다 · PC 제어 토큰 설정을 확인하세요"
                "gems_upstream_timeout" -> "집 PC 응답 시간이 초과됐습니다 · 잠시 뒤 상태를 확인하세요"
                else -> "집 PC 게이트웨이에 연결하지 못했습니다 · " + (detail ?: "PC와 중계 연결을 확인하세요")
            }
            503 -> when (serverCode) {
                "gems_control_off" -> "오라클 중계의 실거래 제어가 꺼져 있습니다 · 서버에 GEMS_CONTROL_TOKEN 설정이 필요합니다"
                "gems_control_misconfigured" -> "서버의 제어 토큰이 조회·분석 토큰과 분리되지 않았습니다 · 전용 토큰을 따로 설정하세요"
                "gems_upstream_off" -> "오라클 중계에 집 PC 주소가 설정되지 않았습니다"
                else -> "지금은 실거래 제어를 쓸 수 없습니다"
            }
            504 -> "집 PC 응답이 없습니다 · 잠시 뒤 상태를 확인하세요"
            in 500..599 -> "서버 오류가 발생했습니다 (HTTP $code)"
            else -> "실거래 요청이 거부됐습니다 (HTTP $code)"
        }
        // v5.0.5 — HTTP 400 은 code·reason·error 를 구체적으로 붙인다(앱이 지어내지 않는다).
        if (code == 400) {
            val extras = ArrayList<String>()
            serverCode?.trim()?.takeIf { it.isNotEmpty() && !base.contains(it) }?.let { extras.add(it) }
            detail?.takeIf { it.isNotEmpty() && !base.contains(it) }?.let { extras.add(it) }
            return if (extras.isEmpty()) base else base + " · " + extras.joinToString(" · ")
        }
        if (code in setOf(401, 403, 405, 409, 413, 503, 504)) return base
        if (detail == null) return base
        return base + " (서버: " + detail + ")"
    }

    internal fun decode(action: Action, code: Int, json: JSONObject?): Outcome {
        val serverCode = json.str("code").ifBlank { null }
        // v5.0.5 — PC 거절 JSON 의 reason·error 를 모두 읽는다(있으면 reason 우선).
        val reason = json.str("reason").ifBlank { null }
        val error = json.str("error").ifBlank { null }
        val detail = reason ?: error
        val status = json.str("status")
        val ok = code in 200..299 && json?.opt("ok") != false
        val pending = action == Action.START && ((code == 400 || code == 409) && serverCode == "START_PENDING" ||
            ok && (json?.optBoolean("pending") == true || status == "STARTING"))
        val live = when {
            pending -> null
            ok && status == "ACTIVE" && json?.opt("active") == true -> true
            ok && status == "OFF" -> false
            else -> json.str("live").lowercase().toBooleanStrictOrNull()
        }
        val message = when {
            pending && !ok -> "이미 시작 점검 중이거나 예약이 있습니다 · PC 상태를 확인합니다"
            ok -> successMessage(action, live)
            code in 200..299 -> "PC가 요청을 거절했습니다"
            else -> errorMessage(code, serverCode, detail)
        }
        return Outcome(ok, code, live, serverCode, detail, message, pending)
    }

    /**
     * `POST /api/gems/control` 한 번. 절대 여기 밖에서 임의 동작을 넘기지 못한다([Action]).
     * 네트워크·서버 오류는 모두 사람 말 [Outcome.message] 로 돌려준다(예외를 밖으로 던지지 않는다).
     */
    fun send(base: String, token: String, action: Action): Outcome {
        val clean = token.trim()
        if (!GemsPrivate.validToken(clean)) {
            return Outcome(
                false, 0, null, "CONTROL_TOKEN_INVALID", null,
                "실거래 제어 토큰이 없거나 형식이 올바르지 않습니다 · 설정에서 GEMS_CONTROL_TOKEN을 넣어 주세요"
            )
        }
        val url = controlUrl(base)
            ?: return Outcome(false, 0, null, "CONTROL_URL_INVALID", null, "오라클 중계 주소가 올바르지 않습니다 · 설정에서 주소를 확인하세요")
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                useCaches = false
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                for ((name, value) in headers(clean)) setRequestProperty(name, value)
            }
            val bytes = body(action).toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.let { read(it) } ?: ""
            val json = runCatching { JSONObject(text) }.getOrNull()
            return decode(action, code, json)
        } catch (e: UnknownHostException) {
            return Outcome(false, 0, null, "UNKNOWN_HOST", null, "중계 주소를 찾지 못했습니다 · 주소와 인터넷 연결을 확인하세요")
        } catch (e: ConnectException) {
            return Outcome(false, 0, null, "CONNECT_FAILED", null, "중계 서버에 닿지 않습니다 · 주소와 연결을 확인하세요")
        } catch (e: SocketTimeoutException) {
            return Outcome(false, 0, null, "TIMEOUT", null, "응답이 없습니다 · 잠시 뒤 상태를 확인하세요")
        } catch (e: SSLException) {
            return Outcome(false, 0, null, "SSL_FAILED", null, "보안 연결(https)이 실패했습니다 · 주소를 확인하세요")
        } catch (e: Throwable) {
            return Outcome(false, 0, null, e.javaClass.simpleName, null, "실거래 요청을 보내지 못했습니다 · " + e.javaClass.simpleName)
        } finally {
            try {
                connection?.disconnect()
            } catch (ignored: Throwable) {
            }
        }
    }

    private fun read(input: InputStream): String {
        input.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val n = stream.read(buffer)
                if (n <= 0) break
                total += n
                if (total > MAX_BYTES) break
                out.write(buffer, 0, n)
            }
            return out.toString("UTF-8")
        }
    }
}
