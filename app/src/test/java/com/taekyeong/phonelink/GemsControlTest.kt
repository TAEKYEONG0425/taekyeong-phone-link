package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * GEMS 제어 어댑터 자리 테스트 (v4.6.0).
 *
 * 게이트웨이는 지금 읽기 전용이고 읽기 토큰으로는 STOP 도 승인되지 않는다. 그래서
 * 설정을 어떻게 만져도 앱은 **제어 요청을 보낼 수 없다**는 것이 이 테스트의 핵심이다.
 */
class GemsControlTest {

    @Test
    fun `설정이 꺼져 있으면 읽기 전용이다`() {
        val status = GemsControl.status(enabled = false, hasControlToken = false)
        assertFalse(status.canControl)
        assertTrue(status.reason.contains("DISABLED"))
        assertTrue(status.label.contains("읽기 전용"))
    }

    @Test
    fun `제어 토큰이 없으면 여전히 읽기 전용이다`() {
        val status = GemsControl.status(enabled = true, hasControlToken = false)
        assertFalse(status.canControl)
        assertEquals("CONTROL_TOKEN_NOT_SET", status.reason)
    }

    @Test
    fun `스위치와 토큰이 있어도 서버 제어 API 가 없으면 보내지 않는다`() {
        val status = GemsControl.status(enabled = true, hasControlToken = true)
        assertFalse(status.canControl)
        assertEquals("GATEWAY_CONTROL_API_NOT_OPEN", status.reason)
        assertTrue(status.label.contains("아직 열리지 않음"))
    }

    @Test
    fun `안내 문구는 보내지 않았다는 사실과 막는 사유를 말한다`() {
        val text = GemsControl.explain(GemsControl.status(false, false))
        assertTrue(text.contains("읽기 전용"))
        assertTrue(text.contains("보내지 않았습니다"))
        assertTrue(text.contains(GemsControl.ORDER_PATH))
        assertTrue(text.contains(GemsControl.STOP_PATH))
        assertTrue(text.contains("READ_TOKEN_CANNOT_AUTHORIZE_STOP"))
    }

    @Test
    fun `나중에 보낼 본문 모양은 받은 값만 담는다`() {
        val stop = GemsControl.stopIntent("수동 정지", "태경")
        assertTrue(stop.contains("\"action\":\"FULL_STOP\""))
        assertTrue(stop.contains("\"reason\":\"수동 정지\""))
        assertTrue(stop.contains("\"authority\":\"CONTROL_TOKEN_REQUIRED\""))

        val order = GemsControl.orderIntent("005930", "BUY", 3, 70_000)
        assertTrue(order.contains("\"symbol\":\"005930\""))
        assertTrue(order.contains("\"quantity\":3"))
        assertTrue(order.contains("\"price\":70000"))
        assertFalse(order.contains("CONTROL_TOKEN_REQUIRED\"}}"))
    }

    @Test
    fun `따옴표가 든 사유도 본문을 깨뜨리지 않는다`() {
        val text = GemsControl.stopIntent("그만 \"멈춰\"", null)
        assertTrue(text.contains("\\\"멈춰\\\""))
        assertFalse(text.contains("requested_by"))
    }
}
