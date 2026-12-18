package com.taekyeong.phonelink

import org.json.JSONObject
import java.time.Instant

/** 한 화면에서 표시와 클릭이 같은 판정을 사용한다. 요청은 여기서 보내지 않는다. */
internal enum class GemsRun(val label: String, val action: GemsControl.Action? = null) {
    OFF("꺼짐", GemsControl.Action.START),
    RESERVED("예약 대기"),
    STARTING("시작 중"),
    ACTIVE("가동 중", GemsControl.Action.STOP),
    FAILED("시작 실패", GemsControl.Action.START),
    STOPPING("정지 중"),
    HALTED("긴급정지"),
    UNKNOWN("상태 확인 필요");

    companion object {
        fun from(st: JSONObject?, fresh: Boolean): GemsRun {
            if (st == null || !fresh) return UNKNOWN
            val runner = st.str("runner").uppercase()
            val stage = st.str("stage")
            val live = st.str("live").toBooleanStrictOrNull()
            val next = listOf("next_start_at", "next_start", "queued_start_at")
                .firstNotNullOfOrNull { st.str(it).kst() }
            val now = st.str("pc_time").kst()
            return when {
                st.optBoolean("emergency_stop") || runner == "FULL_STOP" -> HALTED
                runner == "STOPPING" -> STOPPING
                runner == "ACTIVE" && live != false -> ACTIVE
                runner in setOf("STARTING", "STAGING", "ACTIVATING") -> STARTING
                runner.isBlank() && live == true -> ACTIVE
                live == true || runner == "ACTIVE" -> UNKNOWN
                runner in setOf("RESERVED", "SCHEDULED", "QUEUED") -> RESERVED
                runner in setOf("START_FAILED", "ROLLED_BACK") -> FAILED
                runner != "OFF" && !(runner.isBlank() && live == false) -> UNKNOWN
                next != null && now != null && next > now -> RESERVED
                st.optBoolean("start_pending") || stage in setOf("시작 점검 중", "시작 조건 확인 중", "전환 중") -> STARTING
                stage.startsWith("시작 중단") || stage.startsWith("시작 실패") -> FAILED
                else -> OFF
            }
        }
    }
}

/** PC 사전 점검 동안 직전 OFF가 반복 수신된다. 새 상태가 올 때까지 켜기 재요청을 막는다. */
internal class GemsLaunch {
    private var since: Long? = null
    private var rejected = false
    private var observedStarting = false
    private var lastPc = Long.MIN_VALUE

    fun sent(now: Long) {
        since = now
        rejected = false
        observedStarting = false
    }

    fun response(out: GemsControl.Outcome) {
        if (out.pending || out.ok || out.uncertain) return
        failed()
    }

    fun failed() {
        since = null
        rejected = true
    }

    fun state(st: JSONObject?, fresh: Boolean, now: Long, fallback: GemsRun = GemsRun.UNKNOWN): GemsRun {
        val pc = st.str("pc_time").let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
        val raw = if (st == null && fresh) fallback else GemsRun.from(st, fresh)
        if (pc != null && pc < lastPc && fresh) return GemsRun.UNKNOWN
        val start = since
        if (raw == GemsRun.UNKNOWN) return GemsRun.UNKNOWN
        if (start != null && pc != null && pc < start && raw in setOf(GemsRun.OFF, GemsRun.FAILED)) return GemsRun.STARTING
        if (pc != null) lastPc = pc
        val result = when (raw) {
            GemsRun.STARTING -> {
                observedStarting = true
                rejected = false
                raw
            }
            GemsRun.OFF, GemsRun.FAILED -> {
                val terminal = GemsOps.alerts(st).firstOrNull {
                    it.event in setOf("시작 실패", "시작 예약 중단", "실거래 가동", "실거래 종료", "정상 장 종료", "긴급정지")
                }
                val eventTime = runCatching { Instant.parse(terminal?.time).toEpochMilli() }.getOrNull()
                val recent = eventTime != null && (start == null || eventTime >= start) &&
                    (pc ?: now) - eventTime in 0..180_000
                when {
                    recent && terminal?.event in setOf("실거래 종료", "정상 장 종료") -> GemsRun.OFF
                    rejected || recent && terminal?.event in setOf("시작 실패", "시작 예약 중단") -> GemsRun.FAILED
                    observedStarting && raw == GemsRun.FAILED -> GemsRun.FAILED
                    start != null && !observedStarting && (pc ?: now) - start < 180_000 -> GemsRun.STARTING
                    else -> raw
                }
            }
            else -> raw
        }
        if (result != GemsRun.STARTING) {
            since = null
            observedStarting = false
            if (result != GemsRun.FAILED) rejected = false
        }
        return result
    }
}
