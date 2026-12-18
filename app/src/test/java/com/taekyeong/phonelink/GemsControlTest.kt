package com.taekyeong.phonelink

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v4.9.1 — GEMS 실거래 켜기/끄기(`POST /api/gems/control`) 계약 시험.
 *
 * - 제어 토큰(`GEMS_CONTROL_TOKEN`)은 조회·분석·게이트웨이 토큰과 **분리**해서만 쓴다
 *   (같은 값·형식 오류·빈 값은 거절, 다른 토큰으로 fallback 하지 않는다).
 * - 요청은 `POST {base}/api/gems/control` + `Authorization: Bearer <제어 토큰>` +
 *   `Content-Type: application/json`, 본문은 `{"action":"start"|"stop"}` 하나뿐이다.
 * - 거절 응답(401/403/409/5xx)은 사람 말로 바꾸고 토큰 값을 넣지 않는다.
 */
class GemsControlTest {

    private val relay = "https://168-110-12-217.sslip.io"
    private val control = "control-token-1234567890"
    private val read = "relay-token-1234567890"
    private val review = "review-token-1234567890"
    private val gateway = "gateway-token-1234567890"

    @Test
    fun `제어 토큰은 조회 분석 게이트웨이 토큰과 다를 때만 쓴다`() {
        assertEquals(control, GemsControl.controlToken(control, read, review, gateway))
        // 조회 열쇠·분석 토큰·게이트웨이 토큰은 제어 토큰으로 대신 쓰지 않는다(fallback 금지).
        assertNull(GemsControl.controlToken(read, read, review, gateway))
        assertNull(GemsControl.controlToken(review, read, review, gateway))
        assertNull(GemsControl.controlToken(gateway, read, review, gateway))
        // 앞뒤 공백만 있는 값·빈 값·공백이 든 값도 거절.
        assertNull(GemsControl.controlToken("", read, review, gateway))
        assertNull(GemsControl.controlToken("   ", read, review, gateway))
        assertNull(GemsControl.controlToken("bad token", read, review, gateway))
        // 저장된 값에 공백이 붙어 있어도 다듬은 뒤 다른 토큰과 같으면 거절.
        assertNull(GemsControl.controlToken(" $read ", read, review, gateway))
    }

    @Test
    fun `요청 주소는 오라클 중계 주소의 api gems control 이다`() {
        assertEquals("$relay/api/gems/control", GemsControl.controlUrl(relay))
        assertEquals("$relay/api/gems/control", GemsControl.controlUrl(relay + "/"))
        assertEquals("https://168-110-12-217.sslip.io/api/gems/control", GemsControl.controlUrl(""))
        assertNull(GemsControl.controlUrl("http://example.org"))
        assertNull(GemsControl.controlUrl("ftp://example.org"))
    }

    @Test
    fun `요청 본문은 action 하나뿐이다`() {
        assertEquals("{\"action\":\"start\"}", GemsControl.body(GemsControl.Action.START))
        assertEquals("{\"action\":\"stop\"}", GemsControl.body(GemsControl.Action.STOP))
        for (action in GemsControl.Action.values()) {
            val json = JSONObject(GemsControl.body(action))
            assertEquals(1, json.length())
            assertEquals(action.wire, json.getString("action"))
        }
        assertEquals(listOf("start", "stop"), GemsControl.Action.values().map { it.wire })
    }

    @Test
    fun `요청 헤더는 Bearer 제어 토큰과 JSON content type 이다`() {
        val headers = GemsControl.headers(control)
        assertEquals("Bearer $control", headers["Authorization"])
        assertEquals("application/json", headers["Content-Type"])
        assertEquals("application/json", headers["Accept"])
        assertEquals(LinkongVersion.UA, headers["User-Agent"])
        assertTrue(LinkongVersion.UA.startsWith("Linkong/" + LinkongVersion.NAME))
        // 토큰은 Authorization 헤더에만 들어간다.
        assertEquals(1, headers.values.count { it.contains(control) })
        assertFalse(headers.toString().contains(read))
        assertFalse(headers.toString().contains(review))
    }

    @Test
    fun `오류 응답은 사람 말로 바꾸고 토큰을 싣지 않는다`() {
        assertEquals(
            "제어 토큰이 올바르지 않습니다 · 설정에서 GEMS_CONTROL_TOKEN(실거래 제어 전용)을 확인하세요",
            GemsControl.errorMessage(401, "gems_control_auth", null)
        )
        assertTrue(GemsControl.errorMessage(403, null, null).contains("전용 제어 토큰"))
        assertEquals(
            "지금은 실거래 상태를 바꿀 수 없습니다 · 장중이 아닙니다",
            GemsControl.errorMessage(409, null, "장중이 아닙니다")
        )
        assertTrue(GemsControl.errorMessage(409, null, null).contains("PC가 거부"))
        assertTrue(GemsControl.errorMessage(503, "gems_control_off", null).contains("GEMS_CONTROL_TOKEN"))
        assertTrue(GemsControl.errorMessage(503, "gems_control_misconfigured", null).contains("분리"))
        assertTrue(GemsControl.errorMessage(502, "gems_upstream_auth", null).contains("집 PC"))
        assertTrue(GemsControl.errorMessage(502, null, null).contains("집 PC"))
        assertTrue(GemsControl.errorMessage(504, null, null).contains("응답이 없습니다"))
        assertTrue(GemsControl.errorMessage(500, null, null).contains("HTTP 500"))
        assertTrue(GemsControl.errorMessage(400, "gems_action_invalid", null).contains("동작"))
        for (code in listOf(400, 401, 403, 405, 409, 413, 500, 502, 503, 504)) {
            val text = GemsControl.errorMessage(code, "gems_control_auth", "detail")
            assertFalse(text.contains(control))
            assertFalse(text.contains(read))
        }
    }

    @Test
    fun `성공 문구는 요청과 응답의 live 를 함께 본다`() {
        assertEquals("실거래 가동 중", GemsControl.successMessage(GemsControl.Action.START, true))
        assertTrue(GemsControl.successMessage(GemsControl.Action.START, null).contains("가동 확인 중"))
        assertTrue(GemsControl.successMessage(GemsControl.Action.START, false).contains("가동 확인 중"))
        assertEquals("실거래를 껐습니다", GemsControl.successMessage(GemsControl.Action.STOP, false))
        assertTrue(GemsControl.successMessage(GemsControl.Action.STOP, null).contains("종료 확인 중"))
        assertTrue(GemsControl.successMessage(GemsControl.Action.STOP, true).contains("아직 켜져"))
    }

    @Test
    fun `스냅샷의 system system live 를 읽는다`() {
        val on = GemsJson.relay("""{"ok":true,"sections":{"system":{"system":{"live":true}}}}""")
        val off = GemsJson.relay("""{"ok":true,"sections":{"system":{"system":{"live":false}}}}""")
        val missing = GemsJson.relay("""{"ok":true,"sections":{"system":{"system":{"runner":"OFF"}}}}""")
        val none = GemsJson.relay("""{"ok":true,"sections":{}}""")
        assertNotNull(on)
        assertEquals(true, GemsControl.liveOf(on))
        assertEquals(false, GemsControl.liveOf(off))
        assertNull(GemsControl.liveOf(missing))
        assertNull(GemsControl.liveOf(none))
        assertNull(GemsControl.liveOf(null))
    }

    @Test
    fun `토큰이 없으면 요청을 보내지 않고 거절한다`() {
        val result = GemsControl.send(relay, "", GemsControl.Action.START)
        assertFalse(result.ok)
        assertEquals("CONTROL_TOKEN_INVALID", result.serverCode)
        assertEquals(0, result.http)
        // 보내기 전에 막혔으므로 어떤 실거래 활성화 요청도 나가지 않았다.
        assertTrue(result.message.contains("GEMS_CONTROL_TOKEN"))
    }
}
