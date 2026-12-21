package com.taekyeong.phonelink

import java.time.Instant
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v4.9.4 — GEMS 원격 연결·실거래 상태·원격 제어 버튼 판정 시험.
 *
 * 실제 실거래 켜기/끄기(POST /api/gems/control)는 절대 보내지 않는다 — 모든 검증은
 * 모의 JSON 과 순수 판정 함수로만 한다.
 */
class GemsRemoteStatusTest {

    private val pcTime = "2026-12-20T01:49:48+09:00"

    private fun status(
        runner: String = "OFF",
        live: Any = false,
        startPending: Boolean = false,
        nextStart: String? = null,
        stage: String = "",
        blockers: String = "",
        emergency: Boolean = false,
        pc: String? = pcTime
    ): JSONObject = JSONObject().apply {
        put("runner", runner)
        put("live", live)
        put("start_pending", startPending)
        put("stage", stage)
        put("blockers", blockers)
        put("emergency_stop", emergency)
        if (nextStart == null) put("next_start_at", JSONObject.NULL) else put("next_start_at", nextStart)
        if (pc == null) put("pc_time", JSONObject.NULL) else put("pc_time", pc)
    }

    private fun link(
        oracleOk: Boolean? = true,
        oracleError: String? = null,
        gateway: GemsLink.Endpoint = GemsLink.Endpoint(GemsLink.Conn.UNKNOWN, "중계가 게이트웨이 연결 상태를 보내지 않음"),
        auth: GemsLink.Auth = GemsLink.Auth.READY,
        authCause: String? = null,
        dataConn: GemsLink.Conn = GemsLink.Conn.CONNECTED
    ): GemsLink.Info = GemsLink.Info(
        oracle = GemsLink.oracle(oracleOk, oracleError, "2026-12-20T02:55:00Z", "2026-12-20T02:50:00Z"),
        data = GemsLink.Endpoint(dataConn),
        gateway = gateway,
        auth = auth,
        authCause = authCause
    )

    // ---------------------------------------------------------- 실제 PC 확인 상태

    @Test
    fun `실제 PC 상태는 예약 대기이며 12월 21일 월요일 08시 자동 시작 예약 대기로 표시한다`() {
        val st = status(nextStart = "2026-12-21T08:00:00+09:00")
        assertEquals(GemsRun.RESERVED, GemsRun.from(st, true))
        assertEquals("12월 21일 월요일 08시 자동 시작 예약 대기", GemsStatus.reservedLabel(st))
        assertEquals("12월 21일 월요일 08시", GemsStatus.nextStartClock("2026-12-21T08:00:00+09:00"))
        assertEquals("12월 21일 월요일 08시", GemsStatus.nextStartText(st))

        val inf = link()
        assertEquals("12월 21일 월요일 08시 자동 시작 예약 대기", GemsStatus.liveHint(GemsRun.RESERVED, st, inf))
        // 예약 대기 중에는 중복 켜기 요청을 막는다.
        assertNull(GemsStatus.action(GemsRun.RESERVED, inf))
        assertTrue(GemsStatus.controlAvailability(GemsRun.RESERVED, inf).contains("중복"))
        // 꺼짐이 아니라 예약 대기로 보여야 한다.
        assertFalse(GemsStatus.liveHint(GemsRun.RESERVED, st, inf).contains("꺼짐"))
        // 연결이 끊겨도 예약 대기 문구를 꺼짐으로 바꾸지 않는다.
        val down = link(oracleOk = false, oracleError = "중계 서버에 닿지 않습니다", dataConn = GemsLink.Conn.DISCONNECTED)
        assertFalse(GemsStatus.liveHint(GemsRun.RESERVED, st, down).contains("꺼짐"))
    }

    @Test
    fun `실제 PC 시각으로 상태를 계산하면 예약 대기이고 연결 복구 뒤에도 같다`() {
        val st = status(nextStart = "2026-12-21T08:00:00+09:00")
        val t = Instant.parse(pcTime).toEpochMilli()
        val launch = GemsLaunch()
        assertEquals(GemsRun.RESERVED, launch.state(st, true, t))
        // 연결이 잠시 끊겼다가(pc_time 90초 이상) 다시 최신 자료가 오면 PC 상태를 그대로 다시 읽는다.
        assertEquals(GemsRun.UNKNOWN, launch.state(st, false, t))
        assertEquals(GemsRun.RESERVED, launch.state(st, true, t + 5_000))
    }

    // ---------------------------------------------------------- 8가지 상태 구분

    @Test
    fun `여덟 상태를 정확히 구분한다`() {
        assertEquals(GemsRun.OFF, GemsRun.from(status(), true))
        assertEquals(GemsRun.RESERVED, GemsRun.from(status(nextStart = "2026-12-21T08:00:00+09:00"), true))
        assertEquals(GemsRun.STARTING, GemsRun.from(status(startPending = true), true))
        assertEquals(GemsRun.STARTING, GemsRun.from(status(runner = "STARTING", live = JSONObject.NULL), true))
        assertEquals(GemsRun.ACTIVE, GemsRun.from(status(runner = "ACTIVE", live = true), true))
        assertEquals(GemsRun.FAILED, GemsRun.from(status(runner = "START_FAILED"), true))
        assertEquals(GemsRun.FAILED, GemsRun.from(status(stage = "시작 중단 · 설정 복구"), true))
        assertEquals(GemsRun.STOPPING, GemsRun.from(status(runner = "STOPPING", live = JSONObject.NULL), true))
        assertEquals(GemsRun.HALTED, GemsRun.from(status(emergency = true), true))
        assertEquals(GemsRun.HALTED, GemsRun.from(status(runner = "FULL_STOP"), true))
        // 연결이 끊겨 최신이 아니면 꺼짐이 아니라 상태 확인 필요다.
        assertEquals(GemsRun.UNKNOWN, GemsRun.from(status(runner = "OFF"), false))
        assertEquals(GemsRun.UNKNOWN, GemsRun.from(null, true))
    }

    @Test
    fun `연결이 끊겼을 때는 실거래가 꺼짐이 아니라 연결 끊김 상태 확인 필요로 표시한다`() {
        val down = link(oracleOk = false, oracleError = "중계 서버에 닿지 않습니다", dataConn = GemsLink.Conn.DISCONNECTED)
        // v5.0.5 — 9상태 표시: 실행 상태 확인 불가(빨강 점) + 연결 끊김 사유
        assertTrue(GemsStatus.stateLabel(GemsRun.UNKNOWN, down).startsWith("🔴 실행 상태 확인 불가"))
        assertTrue(GemsStatus.stateLabel(GemsRun.UNKNOWN, down).contains("오라클 연결 끊김"))
        assertEquals(GemsStatus.stateLabel(GemsRun.UNKNOWN, down), GemsStatus.statusLine(GemsRun.UNKNOWN, down))
        val hint = GemsStatus.liveHint(GemsRun.UNKNOWN, status(), down)
        assertTrue(hint.startsWith("연결 끊김 · 상태 확인 필요"))
        assertTrue(hint.contains("중계 서버에 닿지 않습니다"))
        assertFalse(hint.contains("꺼짐"))
        // 상태를 모를 때는 켜기·끄기 어느 쪽도 내지 않는다(상태 조회만 자동 재시도).
        assertNull(GemsStatus.action(GemsRun.UNKNOWN, down))
        assertNull(GemsStatus.action(GemsRun.UNKNOWN, link()))
    }

    // ---------------------------------------------------------- 원격 제어 버튼

    @Test
    fun `버튼은 상태별로 켜기 끄기 중복 방지를 지킨다`() {
        val ok = link()
        assertEquals(GemsControl.Action.START, GemsStatus.action(GemsRun.OFF, ok))
        assertEquals(GemsControl.Action.START, GemsStatus.action(GemsRun.FAILED, ok))
        assertEquals(GemsControl.Action.STOP, GemsStatus.action(GemsRun.ACTIVE, ok))
        assertNull(GemsStatus.action(GemsRun.RESERVED, ok))
        // v5.0.5 — 시작 조건 확인 중에도 끄기는 가능하고 켜기 중복만 막는다.
        assertEquals(GemsControl.Action.STOP, GemsStatus.action(GemsRun.STARTING, ok))
        assertNull(GemsStatus.action(GemsRun.STOPPING, ok))
        assertNull(GemsStatus.action(GemsRun.HALTED, ok))
        assertNull(GemsStatus.action(GemsRun.UNKNOWN, ok))
        // 제어 토큰이 없거나 분리되지 않았으면 '원격 제어 가능 여부'는 불가로 보여 준다.
        // (버튼은 남겨 두어 누르면 토큰 안내를 띄운다 — 요청은 확인 다이얼로그 뒤에만 보낸다.)
        assertTrue(GemsStatus.controlAvailability(GemsRun.OFF, link(auth = GemsLink.Auth.MISSING)).contains("토큰 없음"))
        assertTrue(GemsStatus.controlAvailability(GemsRun.ACTIVE, link(auth = GemsLink.Auth.MISCONFIGURED)).contains("분리"))
        assertTrue(GemsStatus.controlAvailability(GemsRun.OFF, link(auth = GemsLink.Auth.REJECTED, authCause = "제어 토큰이 올바르지 않습니다")).contains("인증 거절"))
        // 연결 장애(오라클 또는 게이트웨이)면 동작하지 않는다.
        assertNull(GemsStatus.action(GemsRun.OFF, link(oracleOk = false, oracleError = "응답이 없습니다")))
        assertNull(GemsStatus.action(GemsRun.OFF, link(gateway = GemsLink.Endpoint(GemsLink.Conn.DISCONNECTED, "집 PC 게이트웨이에 닿지 않습니다"))))
        assertTrue(GemsStatus.controlAvailability(GemsRun.ACTIVE, ok).contains("끄기"))
        assertTrue(GemsStatus.controlAvailability(GemsRun.OFF, ok).contains("켜기"))
        assertTrue(GemsStatus.controlAvailability(GemsRun.STARTING, ok).contains("중복"))
    }

    @Test
    fun `시작 실패는 구체적인 사유를 표시한다`() {
        val st = status(runner = "START_FAILED", stage = "시작 중단 · 설정 복구", blockers = "계좌 대조 필요")
            .put("alerts", org.json.JSONArray().put(
                JSONObject().put("event", "시작 실패").put("time", "2026-12-20T01:36:29+09:00")
            ))
        val reason = GemsStatus.failureReason(st)
        assertNotNull(reason)
        assertTrue(reason!!.contains("시작 중단 · 설정 복구"))
        assertTrue(reason.contains("시작 실패"))
        assertTrue(reason.contains("12.20 01:36:29"))
        assertTrue(reason.contains("계좌 대조 필요"))
        val hint = GemsStatus.liveHint(GemsRun.FAILED, st, link())
        assertTrue(hint.startsWith("시작 실패 · "))
        assertTrue(hint.contains("시작 중단 · 설정 복구"))
        // 사유가 없으면 지어내지 않고 일반 문구로 남긴다.
        assertEquals("운영 상태 확인", GemsStatus.liveHint(GemsRun.FAILED, status(runner = "START_FAILED"), link()).substringAfter(" · "))
    }

    @Test
    fun `매수 차단 사유는 PC blockers 우선이고 없으면 상태에서 설명한다`() {
        assertEquals("계좌 대조 필요", GemsStatus.buyBlockReason(status(blockers = "계좌 대조 필요"), GemsRun.ACTIVE, true, link()))
        assertEquals("PC 상태 미수신 · 매수 판단 보류", GemsStatus.buyBlockReason(status(), GemsRun.UNKNOWN, false, link()))
        assertTrue(GemsStatus.buyBlockReason(status(), GemsRun.HALTED, true, link()).contains("긴급정지"))
        assertTrue(GemsStatus.buyBlockReason(status(), GemsRun.OFF, true, link()).contains("꺼짐"))
        assertTrue(GemsStatus.buyBlockReason(status(nextStart = "2026-12-21T08:00:00+09:00"), GemsRun.RESERVED, true, link()).contains("대기"))
        assertTrue(GemsStatus.buyBlockReason(status(runner = "ACTIVE", live = true), GemsRun.ACTIVE, true, link()).contains("차단 사유 없음"))
    }

    // ---------------------------------------------------------- 연결 상태 (자료 vs 제어)

    @Test
    fun `자료 조회 연결과 실거래 제어 연결을 따로 계산한다`() {
        val fresh = GemsLink.data(true, pcTime, 3)
        assertEquals(GemsLink.Conn.CONNECTED, fresh.conn)
        assertEquals(pcTime, fresh.lastOkAt)
        val stale = GemsLink.data(false, pcTime, 600)
        assertEquals(GemsLink.Conn.DISCONNECTED, stale.conn)
        assertTrue(stale.cause!!.contains("10분 전"))
        assertEquals(pcTime, stale.lastOkAt)
        assertEquals(GemsLink.Conn.UNKNOWN, GemsLink.data(false, null, null).conn)
        // 자료가 끊겨도 게이트웨이(제어)는 따로 연결됨일 수 있다.
        val gw = GemsLink.gateway(
            GemsJson.relay("""{"ok":true,"meta":{"gateway":{"reachable":true,"checked_at":"2026-12-20T02:50:00Z","last_ok_at":"2026-12-20T02:49:00Z"}}}"""),
            true
        )
        assertEquals(GemsLink.Conn.CONNECTED, gw.conn)
        assertEquals(GemsLink.Conn.DISCONNECTED, stale.conn)
    }

    @Test
    fun `오라클 연결이 끊기면 원인과 마지막 정상 시각을 남기고 게이트웨이는 미확인으로 둔다`() {
        val ep = GemsLink.oracle(false, "중계 서버에 닿지 않습니다", "2026-12-20T02:55:00Z", "2026-12-20T02:50:00Z")
        assertEquals(GemsLink.Conn.DISCONNECTED, ep.conn)
        assertEquals("중계 서버에 닿지 않습니다", ep.cause)
        assertEquals("2026-12-20T02:50:00Z", ep.lastOkAt)
        val relay = GemsJson.relay("""{"ok":true,"meta":{"gateway":{"reachable":true}}}""")
        val gw = GemsLink.gateway(relay, false)
        assertEquals(GemsLink.Conn.UNKNOWN, gw.conn)
        assertTrue(gw.cause!!.contains("오라클 연결 끊김"))
    }

    @Test
    fun `게이트웨이 연결 상태는 중계가 보내면 읽고 없으면 미확인으로 둔다`() {
        // 현재 aigit 중계 응답에는 전용 필드가 없다 → 미확인.
        val none = GemsJson.relay("""{"ok":true,"sections":{},"meta":{"missing":[]}}""")
        assertNull(none!!.gateway)
        val unknown = GemsLink.gateway(none, true)
        assertEquals(GemsLink.Conn.UNKNOWN, unknown.conn)
        assertEquals("미확인", unknown.label)
        assertTrue(unknown.cause!!.contains("보내지 않음"))

        // meta.gateway 가 있으면 읽는다 — 연결 끊김 · 원인 · 마지막 정상.
        val downRelay = GemsJson.relay(
            """{"ok":true,"meta":{"gateway":{"reachable":false,"error":"집 PC에 연결하지 못했습니다","code":"gems_upstream_unreachable","checked_at":"2026-12-20T02:55:00Z","last_ok_at":"2026-12-20T02:40:00Z"}}}"""
        )
        val down = GemsLink.gateway(downRelay, true)
        assertEquals(GemsLink.Conn.DISCONNECTED, down.conn)
        assertEquals("집 PC에 연결하지 못했습니다", down.cause)
        assertEquals("2026-12-20T02:55:00Z", down.checkedAt)
        assertEquals("2026-12-20T02:40:00Z", down.lastOkAt)

        // status 글자만 와도 읽고, 중계→PC 인증 거절을 구분한다.
        val authBad = GemsJson.relay(
            """{"ok":true,"sections":{},"meta":{"connections":{"pc_gateway":{"status":"UP","auth":"REJECTED","checkedAt":"2026-12-20T02:55:00Z"}}}}"""
        )
        val bad = GemsLink.gateway(authBad, true)
        assertEquals(GemsLink.Conn.CONNECTED, bad.conn)
        assertEquals(false, bad.authOk)
        assertTrue(bad.cause!!.contains("인증 거절"))

        // 모르는 글자는 연결됨으로 지어내지 않는다.
        val weird = GemsJson.relay("""{"ok":true,"gateway":{"status":"SOMETHING"}}""")
        assertEquals(GemsLink.Conn.UNKNOWN, GemsLink.gateway(weird, true).conn)

        // 이번 응답에 없으면 직전 게이트웨이 상태를 이어 붙이지 않는다(GemsMerge).
        val prev = GemsJson.relay("""{"ok":true,"meta":{"gateway":{"reachable":true}}}""")
        val next = GemsJson.relay("""{"ok":true,"sections":{"system":{"system":{"runner":"OFF"}}}}""")
        val merged = GemsMerge.relay(prev, next!!)
        assertNull(merged.gateway)
    }

    @Test
    fun `원격 제어 인증 상태는 토큰 분리와 마지막 제어 응답으로만 판정한다`() {
        val relay = "relay-token-1234567890"
        val review = "review-token-1234567890"
        val gateway = "gateway-token-1234567890"
        val control = "control-token-1234567890"
        assertEquals(GemsLink.Auth.MISSING, GemsLink.auth("", relay, review, gateway, null).first)
        assertEquals(GemsLink.Auth.INVALID, GemsLink.auth("bad token", relay, review, gateway, null).first)
        assertEquals(GemsLink.Auth.MISCONFIGURED, GemsLink.auth(relay, relay, review, gateway, null).first)
        assertEquals(GemsLink.Auth.MISCONFIGURED, GemsLink.auth(review, relay, review, gateway, null).first)
        assertEquals(GemsLink.Auth.MISCONFIGURED, GemsLink.auth(gateway, relay, review, gateway, null).first)
        assertEquals(GemsLink.Auth.READY, GemsLink.auth(control, relay, review, gateway, null).first)

        // 지어내지 않고 마지막 실제 제어 응답(401/502 auth)으로 거절을 표시한다.
        val rejected = GemsLink.ControlLog(
            at = Instant.parse("2026-12-20T02:00:00Z").toEpochMilli(),
            ok = false, http = 401, code = "gems_control_auth",
            message = "제어 토큰이 올바르지 않습니다 · 설정에서 GEMS_CONTROL_TOKEN(실거래 제어 전용)을 확인하세요"
        )
        val (state, cause) = GemsLink.auth(control, relay, review, gateway, rejected)
        assertEquals(GemsLink.Auth.REJECTED, state)
        assertTrue(cause!!.contains("제어 토큰이 올바르지 않습니다"))
        // 성공 응답이면 거절이 아니다.
        val ok = GemsLink.ControlLog(Instant.now().toEpochMilli(), true, 200, null, "실거래 가동 중")
        assertEquals(GemsLink.Auth.READY, GemsLink.auth(control, relay, review, gateway, ok).first)
        // 업스트림(PC) 인증 거절도 인증 실패로 본다.
        assertTrue(GemsLink.ControlLog(1L, false, 502, "gems_upstream_auth", "집 PC가 제어 토큰을 거부했습니다").authFailure)
        // 네트워크 오류는 인증 거절이 아니다.
        assertFalse(GemsLink.ControlLog(1L, false, 0, "CONNECT_FAILED", "중계 서버에 닿지 않습니다").authFailure)
    }

    @Test
    fun `제어 결과 기록은 토큰 없이 저장하고 다시 읽는다`() {
        val outcome = GemsControl.Outcome(
            ok = false, http = 401, live = null, serverCode = "gems_control_auth",
            serverError = null, message = "제어 토큰이 올바르지 않습니다"
        )
        val raw = GemsLink.encodeLog(outcome, 1234L)
        assertFalse(raw.contains("control-token"))
        assertFalse(raw.contains("Bearer"))
        val log = GemsLink.logOf(raw)
        assertNotNull(log)
        assertEquals(401, log!!.http)
        assertEquals("gems_control_auth", log.code)
        assertEquals(false, log.ok)
        assertTrue(log.authFailure)
        assertNull(GemsLink.logOf(""))
        assertNull(GemsLink.logOf("not json"))
    }

    @Test
    fun `다음 자동 시작 시각은 없음과 미수신을 구분한다`() {
        assertEquals("미수신", GemsStatus.nextStartText(null))
        assertEquals("미수신", GemsStatus.nextStartText(JSONObject().put("runner", "OFF")))
        assertEquals("없음", GemsStatus.nextStartText(JSONObject().put("next_start_at", JSONObject.NULL)))
        assertEquals("12월 21일 월요일 08시", GemsStatus.nextStartText(JSONObject().put("next_start_at", "2026-12-21T08:00:00+09:00")))
        // UTC 로 보내도 한국 시각으로 바꿔 표시한다.
        assertEquals("12월 21일 월요일 08시", GemsStatus.nextStartClock("2026-12-20T23:00:00Z"))
        assertNull(GemsStatus.reservedLabel(JSONObject().put("next_start_at", "not-a-time")))
    }
}
