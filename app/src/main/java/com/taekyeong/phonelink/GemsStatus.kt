package com.taekyeong.phonelink

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONObject

/**
 * GEMS 실거래 상태 문구·사유·원격 제어 가능 여부 (v4.9.4 → v5.0.5).
 *
 * 표시와 클릭이 같은 판정을 쓰도록 순수 함수만 둔다 — 요청은 여기서 보내지 않는다.
 * 값이 없으면 지어내지 않고 `--`·`미수신`·`미확인`으로 둔다.
 *
 * v5.0.5 — 운영본(`GEMS_R3_CANDIDATE_20261221`)의 9가지 실거래 상태를 이모지와 함께 구분한다.
 *  - ⚪ 실거래 꺼짐 / 🟡 자동 시작 예약 대기 / 🟠 시작 조건 확인 중 / 🟢 실거래 가동 중
 *  - 🟡 가동 중·신규 매수 제한 / 🟠 종료 처리 중 / 🔴 긴급정지 / 🔴 실행 상태 확인 불가
 *  - 🔴 시작 실패 · {구체적 원인}
 */
internal object GemsStatus {

    /** v5.0.5 — 화면에 보여 주는 9가지 실거래 상태. */
    enum class LiveState(val text: String) {
        OFF("⚪ 실거래 꺼짐"),
        RESERVED("🟡 자동 시작 예약 대기"),
        STARTING("🟠 시작 조건 확인 중"),
        ACTIVE("🟢 실거래 가동 중"),
        ACTIVE_LIMITED("🟡 가동 중·신규 매수 제한"),
        STOPPING("🟠 종료 처리 중"),
        HALTED("🔴 긴급정지"),
        UNKNOWN("🔴 실행 상태 확인 불가"),
        START_FAILED("🔴 시작 실패")
    }

    private val NEXT_KEYS = listOf("next_start_at", "next_start", "queued_start_at")

    /** PC 가 보낸 다음 자동 시작 시각 원문(ISO). 없으면 null. */
    fun nextStart(st: JSONObject?): String? =
        NEXT_KEYS.firstNotNullOfOrNull { key -> st.str(key).takeIf { it.isNotBlank() } }

    /** `2026-12-21T08:00:00+09:00` → `12월 21일 월요일 08시` (한국 시각). 해석 실패면 null. */
    fun nextStartClock(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val kst = text.kst() ?: return null
        return kst.format(DateTimeFormatter.ofPattern("M월 d일 EEEE HH시", Locale.KOREAN))
    }

    /** 예약 대기 문구 — `12월 21일 월요일 08시 자동 시작 예약 대기`. 시각을 모르면 null. */
    fun reservedLabel(st: JSONObject?): String? =
        nextStartClock(nextStart(st))?.let { it + " 자동 시작 예약 대기" }

    /** 다음 자동 시작 한 줄 값 — 시각이 없으면 `없음`, 키도 없으면 `미수신`(0 으로 채우지 않는다). */
    fun nextStartText(st: JSONObject?): String {
        if (st == null) return "미수신"
        val raw = nextStart(st)
        if (raw != null) return nextStartClock(raw) ?: raw
        return if (NEXT_KEYS.any { st.has(it) }) "없음" else "미수신"
    }

    private fun flagOf(st: JSONObject?, vararg keys: String): Boolean? {
        if (st == null) return null
        for (key in keys) {
            if (!st.has(key)) continue
            when (val value = st.opt(key)) {
                is Boolean -> return value
                is Number -> return value.toInt() != 0
                is String -> when (value.trim().lowercase(Locale.ROOT)) {
                    "true", "on", "yes", "1", "제한", "blocked" -> return true
                    "false", "off", "no", "0", "none", "" -> return false
                }
            }
        }
        return null
    }

    /**
     * v5.0.5 — 가동 중인데 신규 진입이 제한됐는가.
     *
     * PC 가 보내는 명시 플래그(`new_entry_blocked`·`new_entry_allowed` 등)를 먼저 보고,
     * 없으면 가동 중 `blockers` 가 비어 있지 않거나 `stage` 에 신규 진입 제한이 적힌 경우로 본다.
     */
    fun newEntryLimited(st: JSONObject?): Boolean {
        if (st == null) return false
        flagOf(st, "new_entry_blocked", "entry_blocked", "new_buy_blocked", "new_entry_restricted")?.let { return it }
        flagOf(st, "new_entry_allowed", "new_buy_allowed")?.let { return !it }
        if (st.str("blockers").isNotBlank()) return true
        val stage = st.str("stage")
        return stage.contains("신규 진입 제한") || stage.contains("신규 매수 제한")
    }

    /** JSON 상태를 9가지 표시 상태로 옮긴다. */
    fun liveState(run: GemsRun, st: JSONObject?): LiveState = when (run) {
        GemsRun.OFF -> LiveState.OFF
        GemsRun.RESERVED -> LiveState.RESERVED
        GemsRun.STARTING -> LiveState.STARTING
        GemsRun.ACTIVE -> if (newEntryLimited(st)) LiveState.ACTIVE_LIMITED else LiveState.ACTIVE
        GemsRun.STOPPING -> LiveState.STOPPING
        GemsRun.HALTED -> LiveState.HALTED
        GemsRun.FAILED -> LiveState.START_FAILED
        GemsRun.UNKNOWN -> LiveState.UNKNOWN
    }

    /**
     * v5.0.5 — 9상태 표시 문구. 시작 실패는 구체적 원인을, 연결 끊김은 연결 상태를 덧붙인다.
     * 운영 승인 기간 등록만으로 예약 대기·가동 중을 지어내지 않는다 — `run` 판정은 PC 스냅샷 값만 쓴다.
     */
    fun liveStateLabel(
        run: GemsRun,
        st: JSONObject?,
        link: GemsLink.Info,
        alerts: List<GemsOps.Alert> = GemsOps.alerts(st)
    ): String {
        val state = liveState(run, st)
        return when (state) {
            LiveState.START_FAILED ->
                state.text + " · " + (failureReason(st, alerts) ?: "원인 미수신")
            LiveState.ACTIVE_LIMITED -> {
                val why = st?.str("blockers")?.takeIf { it.isNotBlank() }
                    ?: st?.str("stage")?.takeIf { it.isNotBlank() }
                state.text + (why?.let { " · " + it } ?: "")
            }
            LiveState.UNKNOWN -> {
                val why = when {
                    link.oracleDown -> "오라클 연결 끊김" + (link.oracle.cause?.let { " · " + it } ?: "")
                    link.data.conn == GemsLink.Conn.DISCONNECTED ->
                        "PC 자료 연결 끊김" + (link.data.cause?.let { " · " + it } ?: "")
                    else -> null
                }
                state.text + (why?.let { " · " + it } ?: "")
            }
            else -> state.text
        }
    }

    /** 상단 배지용 (v5.0.4 이전 호출과 호환). */
    fun stateLabel(run: GemsRun, link: GemsLink.Info): String =
        liveStateLabel(run, null, link, emptyList())

    /** 상단 배지용 — PC 상태까지 반영한 9상태 문구. */
    fun stateLabel(run: GemsRun, st: JSONObject?, link: GemsLink.Info, alerts: List<GemsOps.Alert> = GemsOps.alerts(st)): String =
        liveStateLabel(run, st, link, alerts)

    /** 상단 상태줄용 — `실거래 ...` 표현을 포함한 9상태 문구. */
    fun statusLine(run: GemsRun, link: GemsLink.Info): String = stateLabel(run, link)

    fun statusLine(run: GemsRun, st: JSONObject?, link: GemsLink.Info, alerts: List<GemsOps.Alert> = GemsOps.alerts(st)): String =
        stateLabel(run, st, link, alerts)

    /**
     * 시작 실패의 구체 사유 — PC 가 보낸 `stage`·`alerts`·`blockers`·`report`에서 고른다.
     * 아무것도 없으면 null(화면은 일반 문구를 쓴다).
     */
    fun failureReason(st: JSONObject?, alerts: List<GemsOps.Alert> = GemsOps.alerts(st)): String? {
        if (st == null) return null
        val parts = ArrayList<String>()
        val stage = st.str("stage")
        if (stage.startsWith("시작 중단") || stage.startsWith("시작 실패")) parts.add(stage)
        val latest = alerts
            .filter { it.event in setOf("시작 실패", "시작 예약 중단", "실행기 상태 확인 필요") }
            .maxByOrNull { it.time?.kst() ?: LocalDateTime.MIN }
        if (latest != null) {
            val at = latest.time?.clockLabel()?.takeIf { it != "시각 미수신" }
            parts.add(latest.event + (at?.let { " · $it" } ?: ""))
        }
        val blockers = st.str("blockers")
        if (blockers.isNotBlank()) parts.add("차단 사유: $blockers")
        if (parts.isEmpty() && st.str("runner").uppercase() in setOf("START_FAILED", "ROLLED_BACK")) {
            val report = st.str("report")
            if (report.isNotBlank()) parts.add(report)
        }
        return parts.distinct().joinToString(" · ").ifBlank { null }
    }

    /** 매수 차단 사유 — PC 가 보낸 `blockers`가 우선, 없으면 확인된 상태에서 한 줄로 설명한다. */
    fun buyBlockReason(st: JSONObject?, run: GemsRun, fresh: Boolean, link: GemsLink.Info): String {
        val blockers = st.str("blockers")
        if (blockers.isNotBlank()) return blockers
        if (st == null || !fresh) {
            return if (link.oracleDown || link.data.conn == GemsLink.Conn.DISCONNECTED) "연결 끊김 · 매수 판단 보류"
            else "PC 상태 미수신 · 매수 판단 보류"
        }
        return when (run) {
            GemsRun.HALTED -> "긴급정지(FULL_STOP) · 신규 매수 차단"
            GemsRun.FAILED -> "시작 실패로 가동 전" + (failureReason(st)?.let { " · $it" } ?: "")
            GemsRun.STOPPING -> "실거래 정지 중 · 신규 매수 차단"
            GemsRun.OFF -> "실거래 꺼짐 · 신규 매수 없음"
            GemsRun.RESERVED -> "자동 시작 대기 중 · 아직 가동 전"
            GemsRun.STARTING -> "시작 조건 확인 중 · 아직 가동 전"
            GemsRun.ACTIVE -> {
                val note = st.str("ai_note")
                if (newEntryLimited(st)) "가동 중이나 신규 진입 제한이 확인됐어요"
                else if (note.isNotBlank()) "PC 차단 사유 없음 · $note" else "PC 가 보낸 차단 사유 없음"
            }
            GemsRun.UNKNOWN -> "상태 확인 필요 · 매수 판단 보류"
        }
    }

    /**
     * 실거래 스위치 옆 한 줄 안내.
     * 예약 대기면 **`12월 21일 월요일 08시 자동 시작 예약 대기`** 그대로, 실패면 구체 사유, 연결 끊김이면 원인.
     */
    fun liveHint(state: GemsRun, st: JSONObject?, link: GemsLink.Info, alerts: List<GemsOps.Alert> = GemsOps.alerts(st)): String {
        val base = when (state) {
            GemsRun.RESERVED -> reservedLabel(st) ?: "예약 대기"
            GemsRun.STARTING -> "시작 조건 확인 중 · PC 점검 중 · 끄기 가능"
            GemsRun.FAILED -> "시작 실패 · " + (failureReason(st, alerts) ?: "운영 상태 확인")
            GemsRun.ACTIVE -> if (newEntryLimited(st)) "가동 중·신규 매수 제한" else "실거래 가동 중"
            GemsRun.STOPPING -> "종료 처리 중 · PC 종료 확인 중"
            GemsRun.HALTED -> "긴급정지 · PC에서 해제 확인"
            GemsRun.OFF -> "실거래 꺼짐"
            GemsRun.UNKNOWN -> {
                val why = when {
                    link.oracleDown -> link.oracle.cause
                    link.data.conn == GemsLink.Conn.DISCONNECTED -> link.data.cause
                    else -> null
                }
                when {
                    link.oracle.conn == GemsLink.Conn.UNKNOWN && link.data.conn == GemsLink.Conn.UNKNOWN ->
                        "실행 상태 확인 불가 · 연결 확인 중"
                    link.oracleDown || link.data.conn == GemsLink.Conn.DISCONNECTED ->
                        "연결 끊김 · 상태 확인 필요" + (why?.let { " · $it" } ?: "") +
                            (link.lastPcAt?.clockLabel()?.let { " · 마지막 정상 PC 수신 " + it } ?: "")
                    else -> "실행 상태 확인 불가"
                }
            }
        }
        return if (state != GemsRun.UNKNOWN && link.gatewayDown) base + " · 원격 제어 연결 끊김" else base
    }

    /**
     * 지금 누를 수 있는 제어 동작 — 요청은 사용자가 확인 다이얼로그를 거칠 때만 보낸다.
     * 연결이 끊겼거나 상태를 모르면 **아무 동작도 내지 않는다**(상태 조회만 자동 재시도).
     *
     * v5.0.5 — `STARTING`(시작 조건 확인 중)에도 끄기는 가능하다. 켜기는 [GemsRun.STARTING] 이
     * STOP 을 돌려주므로 중복 시작이 막히고, 화면의 켜기 버튼은 비활성으로 남는다.
     */
    fun action(state: GemsRun, link: GemsLink.Info): GemsControl.Action? {
        if (link.oracleDown || link.gatewayDown) return null
        return when (state) {
            GemsRun.OFF, GemsRun.FAILED -> GemsControl.Action.START
            GemsRun.ACTIVE, GemsRun.STARTING -> GemsControl.Action.STOP
            GemsRun.RESERVED, GemsRun.STOPPING, GemsRun.HALTED, GemsRun.UNKNOWN -> null
        }
    }

    /** GEMS 탭 상단 요약의 `원격 제어 가능 여부` 한 줄. */
    fun controlAvailability(state: GemsRun, link: GemsLink.Info): String = when {
        link.auth == GemsLink.Auth.MISSING -> "불가 · 제어 토큰 없음"
        link.auth == GemsLink.Auth.MISCONFIGURED -> "불가 · 전용 제어 토큰 분리 필요"
        link.auth == GemsLink.Auth.INVALID -> "불가 · 제어 토큰 형식 오류"
        link.auth == GemsLink.Auth.REJECTED -> "불가 · 인증 거절됨" + (link.authCause?.let { " · $it" } ?: "")
        link.oracleDown -> "불가 · 오라클 연결 끊김"
        link.gatewayDown -> "불가 · 원격 제어 게이트웨이 연결 끊김"
        else -> when (state) {
            GemsRun.ACTIVE -> "가능 · 실거래 끄기"
            GemsRun.OFF, GemsRun.FAILED -> "가능 · 실거래 켜기(즉시 시작)"
            GemsRun.RESERVED -> "대기 · 자동 시작 예약 중 (즉시 시작 중복 방지)"
            GemsRun.STARTING -> "가능 · 실거래 끄기 (시작 처리 중 · 켜기 중복 방지)"
            GemsRun.STOPPING -> "대기 · 종료 처리 중"
            GemsRun.HALTED -> "불가 · 긴급정지 (PC에서 확인)"
            GemsRun.UNKNOWN -> "불가 · 연결 끊김 · 상태 확인 필요"
        }
    }
}
