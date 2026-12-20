package com.taekyeong.phonelink

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONObject

/**
 * GEMS 실거래 상태 문구·사유·원격 제어 가능 여부 (v4.9.4).
 *
 * 표시와 클릭이 같은 판정을 쓰도록 순수 함수만 둔다 — 요청은 여기서 보내지 않는다.
 * 값이 없으면 지어내지 않고 `--`·`미수신`·`미확인`으로 둔다.
 */
internal object GemsStatus {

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

    /** 8상태 중 연결이 끊겨 상태를 모를 때를 포함한 사람 말 이름. */
    fun stateLabel(run: GemsRun, link: GemsLink.Info): String =
        if (run == GemsRun.UNKNOWN && (link.oracleDown || link.data.conn == GemsLink.Conn.DISCONNECTED))
            "연결 끊김 · 상태 확인 필요"
        else run.label

    /** 상단 상태줄용 — 연결 끊김은 `실거래 ...`로 쓰지 않는다. */
    fun statusLine(run: GemsRun, link: GemsLink.Info): String =
        if (run == GemsRun.UNKNOWN) stateLabel(run, link) else "실거래 " + run.label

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
            GemsRun.STARTING -> "시작 점검 중 · 아직 가동 전"
            GemsRun.ACTIVE -> {
                val note = st.str("ai_note")
                if (note.isNotBlank()) "PC 차단 사유 없음 · $note" else "PC 가 보낸 차단 사유 없음"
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
            GemsRun.STARTING -> "시작 중 · PC 점검 중"
            GemsRun.FAILED -> "시작 실패 · " + (failureReason(st, alerts) ?: "운영 상태 확인")
            GemsRun.ACTIVE -> "실거래 가동 중"
            GemsRun.STOPPING -> "정지 중 · PC 종료 확인 중"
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
                        "상태 확인 필요 · 연결 확인 중"
                    link.oracleDown || link.data.conn == GemsLink.Conn.DISCONNECTED ->
                        "연결 끊김 · 상태 확인 필요" + (why?.let { " · $it" } ?: "")
                    else -> "상태 확인 필요"
                }
            }
        }
        return if (state != GemsRun.UNKNOWN && link.gatewayDown) base + " · 원격 제어 연결 끊김" else base
    }

    /**
     * 지금 누를 수 있는 제어 동작 — 요청은 사용자가 확인 다이얼로그를 거칠 때만 보낸다.
     * 연결이 끊겼거나 상태를 모르면 **아무 동작도 내지 않는다**(상태 조회만 자동 재시도).
     */
    fun action(state: GemsRun, link: GemsLink.Info): GemsControl.Action? {
        if (link.oracleDown || link.gatewayDown) return null
        return state.action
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
            GemsRun.OFF, GemsRun.FAILED -> "가능 · 실거래 켜기"
            GemsRun.RESERVED -> "대기 · 예약 중복 시작 방지"
            GemsRun.STARTING -> "대기 · 시작 중 (중복 켜기 방지)"
            GemsRun.STOPPING -> "대기 · 정지 중"
            GemsRun.HALTED -> "불가 · 긴급정지 (PC에서 확인)"
            GemsRun.UNKNOWN -> "불가 · 연결 끊김 · 상태 확인 필요"
        }
    }
}
