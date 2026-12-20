package com.taekyeong.phonelink

import java.time.Instant
import java.time.format.DateTimeFormatter
import org.json.JSONObject

/**
 * GEMS 원격 연결 상태 (v4.9.4).
 *
 * **자료 조회 연결**과 **실거래 제어 연결**은 서로 다른 길이다.
 *  - 자료 조회: 폰 ─▶ 오라클 중계(연결 상태) ─▶ 집 PC가 올린 스냅샷(마지막 수신 시각·신선도)
 *  - 실거래 제어: 폰 ─▶ 오라클 중계 ─▶ 집 PC 원격 제어 게이트웨이(`GEMS_UPSTREAM_URL`)
 *
 * 연결이 끊겼다고 실거래를 `꺼짐`으로 지어내지 않는다 — 상태를 모르면 `상태 확인 필요`다.
 * 확인되지 않은 값(중계가 게이트웨이 상태를 보내지 않은 경우 등)은 `미확인`으로 둔다.
 */
object GemsLink {

    enum class Conn(val label: String) {
        CONNECTED("연결됨"),
        DISCONNECTED("연결 끊김"),
        UNKNOWN("미확인")
    }

    /**
     * 연결 하나의 상태.
     * [cause] 는 사람 말 실패 사유, [checkedAt]·[lastOkAt] 은 ISO 시각, [authOk] 는 중계→PC 인증 결과.
     */
    class Endpoint(
        val conn: Conn,
        val cause: String? = null,
        val checkedAt: String? = null,
        val lastOkAt: String? = null,
        val authOk: Boolean? = null
    ) {
        val label: String get() = conn.label
    }

    /** 이 폰의 원격 제어 인증 상태 — 제어 전용 토큰 설정과 마지막 실제 제어 응답을 함께 본다. */
    enum class Auth(val label: String) {
        READY("준비됨"),
        MISSING("제어 토큰 없음"),
        MISCONFIGURED("조회·분석 토큰과 같음"),
        INVALID("토큰 형식 오류"),
        REJECTED("인증 거절됨")
    }

    /** 마지막 실제 제어 요청 결과 — 토큰 값은 담지 않는다. */
    class ControlLog(
        val at: Long,
        val ok: Boolean,
        val http: Int,
        val code: String?,
        val message: String
    ) {
        val authFailure: Boolean
            get() = http == 401 || http == 403 || code in setOf(
                "CONTROL_TOKEN_INVALID", "gems_control_auth", "gems_upstream_auth",
                "gems_control_misconfigured", "gems_control_off"
            )
    }

    class Info(
        val source: String = GemsJson.SOURCE_RELAY,
        /** 오라클 서버 연결 상태 — 이 폰이 중계를 읽은 결과 */
        val oracle: Endpoint = Endpoint(Conn.UNKNOWN),
        /** 집 PC 자료 연결 — 집 PC가 스냅샷을 올리는 길(자료 조회) */
        val data: Endpoint = Endpoint(Conn.UNKNOWN),
        /** 집 PC 원격 제어 게이트웨이 연결 — 실거래 켜기·끄기가 지나는 길(제어) */
        val gateway: Endpoint = Endpoint(Conn.UNKNOWN),
        /** 이 폰의 원격 제어 인증 상태 */
        val auth: Auth = Auth.MISSING,
        val authCause: String? = null,
        /** 마지막 자료 시각들 */
        val lastPcAt: String? = null,
        val lastRelayAt: String? = null,
        val lastReadOkAt: String? = null,
        val lastControl: ControlLog? = null
    ) {
        val gatewayDown: Boolean get() = gateway.conn == Conn.DISCONNECTED
        val oracleDown: Boolean get() = oracle.conn == Conn.DISCONNECTED

        companion object {
            val UNKNOWN = Info()
        }
    }

    // ------------------------------------------------------------ 연결 상태 계산

    /** 오라클 서버 연결 — `GET /api/gems/snapshot` 한 번의 결과. */
    fun oracle(ok: Boolean?, error: String?, checkedAt: String?, lastOkAt: String?): Endpoint = when (ok) {
        null -> Endpoint(Conn.UNKNOWN, null, checkedAt, lastOkAt)
        true -> Endpoint(Conn.CONNECTED, null, checkedAt, lastOkAt)
        false -> Endpoint(Conn.DISCONNECTED, error?.trim()?.ifEmpty { null } ?: "오라클 중계에 닿지 않습니다", checkedAt, lastOkAt)
    }

    /** 집 PC 자료 연결 — `pc_time` 이 90초 안이면 정상, 오래됐으면 끊김(마지막 정상 = pc_time). */
    fun data(fresh: Boolean, pcAt: String?, ageSeconds: Long?): Endpoint {
        if (pcAt.isNullOrBlank()) return Endpoint(Conn.UNKNOWN, "PC 자료 시각 미수신", null, null)
        return if (fresh) Endpoint(Conn.CONNECTED, null, pcAt, pcAt)
        else Endpoint(Conn.DISCONNECTED, "PC 자료 갱신 중단 · " + ageText(ageSeconds), pcAt, pcAt)
    }

    fun ageText(seconds: Long?): String = when {
        seconds == null -> "경과 시각 미상"
        seconds < 0 -> "시각 오차"
        seconds < 60 -> "${seconds}초 전"
        seconds < 3600 -> "${seconds / 60}분 전"
        seconds < 86_400 -> "${seconds / 3600}시간 전"
        else -> "${seconds / 86_400}일 전"
    }

    /**
     * 집 PC 원격 제어 게이트웨이 연결.
     * [reachable] 은 이번에 오라클 중계를 정상으로 읽었는지 — 직전 캐시의 연결 상태를 현재 상태처럼
     * 보여 주지 않기 위해서다. 중계가 상태를 보내지 않으면 `미확인`.
     */
    fun gateway(relay: GemsJson.Relay?, reachable: Boolean): Endpoint {
        if (!reachable) return Endpoint(Conn.UNKNOWN, "오라클 연결 끊김 · 게이트웨이 상태 미확인")
        val info = relay?.gateway ?: return Endpoint(Conn.UNKNOWN, "중계가 게이트웨이 연결 상태를 보내지 않음")
        return when (info.reachable) {
            true -> Endpoint(
                Conn.CONNECTED,
                if (info.authOk == false) "게이트웨이 인증 거절됨" else null,
                info.checkedAt,
                info.lastOkAt,
                info.authOk
            )
            false -> Endpoint(
                Conn.DISCONNECTED,
                info.error ?: info.code ?: "집 PC 게이트웨이에 닿지 않습니다",
                info.checkedAt,
                info.lastOkAt,
                info.authOk
            )
            null -> Endpoint(
                Conn.UNKNOWN,
                info.error ?: info.code,
                info.checkedAt,
                info.lastOkAt,
                info.authOk
            )
        }
    }

    /**
     * 이 폰의 원격 제어 인증 상태. 전용 토큰(`GEMS_CONTROL_TOKEN`)이 조회·분석 토큰과
     * 다를 때만 준비됨이다. 마지막 실제 요청이 인증 거절이었으면 거절됨으로 보여 준다.
     */
    fun auth(
        controlToken: String,
        relayToken: String,
        reviewToken: String,
        gatewayToken: String,
        last: ControlLog?
    ): Pair<Auth, String?> {
        val token = controlToken.trim()
        if (token.isEmpty()) return Auth.MISSING to null
        if (!GemsPrivate.validToken(token)) return Auth.INVALID to "공백 없는 토큰 값을 넣어 주세요"
        val others = listOf(relayToken, reviewToken, gatewayToken).map { it.trim() }.filter { it.isNotEmpty() }
        if (others.any { it == token }) {
            return Auth.MISCONFIGURED to "GEMS_RELAY_TOKEN·GEMS_SINGLE_REVIEW_TOKEN과 다른 전용 토큰이 필요합니다"
        }
        if (last != null && last.authFailure) {
            val whenText = Instant.ofEpochMilli(last.at).atZone(seoul).format(DateTimeFormatter.ofPattern("MM.dd HH:mm"))
            return Auth.REJECTED to "$whenText · ${last.message}"
        }
        return Auth.READY to null
    }

    // ------------------------------------------------------------ 마지막 제어 결과 저장(토큰 없음)

    fun encodeLog(outcome: GemsControl.Outcome, at: Long): String = JSONObject()
        .put("at", at)
        .put("ok", outcome.ok)
        .put("http", outcome.http)
        .put("code", outcome.serverCode ?: "")
        .put("message", outcome.message)
        .toString()

    fun logOf(raw: String?): ControlLog? = runCatching {
        if (raw.isNullOrBlank()) return@runCatching null
        val node = JSONObject(raw)
        ControlLog(
            at = node.optLong("at"),
            ok = node.optBoolean("ok"),
            http = node.optInt("http"),
            code = node.optString("code").takeIf { it.isNotBlank() && it != "null" },
            message = node.optString("message")
        )
    }.getOrNull()
}
