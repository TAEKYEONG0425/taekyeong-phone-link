package com.taekyeong.phonelink

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 원격 폰유즈 순수 로직 시험 (v5.0.14).
 *
 * 단계 → 도구 화이트리스트, 허용 밖 action 거절, `tap_text` 항상 승인 필수,
 * 토큰 분리, `GET /api/phone-use/next` 파싱, 결과 본문, 보호된 입력칸 거절, 상태 한 줄.
 * 기기·네트워크 없이 `gradle test`로 돈다.
 */
class PhoneUseRelayTest {

    private fun step(json: String): JSONObject = JSONObject(json)

    // --------------------------------------------------------------- 주소

    @Test
    fun `주소는 계약 그대로 붙는다`() {
        assertEquals(
            "https://168-110-12-217.sslip.io/api/phone-use/next?device=z-fold7",
            PhoneUseRelay.nextUrl("https://168-110-12-217.sslip.io/")
        )
        assertEquals(
            "https://168-110-12-217.sslip.io/api/phone-use/result",
            PhoneUseRelay.resultUrl("https://168-110-12-217.sslip.io")
        )
    }

    @Test
    fun `헤더는 X-Phone-Use-Token 과 Bearer 를 함께 보낸다`() {
        val h = PhoneUseRelay.headers("pu_token_123")
        assertEquals("pu_token_123", h[PhoneUseRelay.HEADER_TOKEN])
        assertEquals("Bearer pu_token_123", h["Authorization"])
        assertEquals(LinkongVersion.UA, h["User-Agent"])
    }

    @Test
    fun `토큰이 비면 헤더도 없다`() {
        assertTrue(PhoneUseRelay.headers("").isEmpty())
        assertTrue(PhoneUseRelay.headers("  \n ").isEmpty())
    }

    @Test
    fun `토큰에 섞인 줄바꿈은 헤더를 쪼개지 못한다`() {
        val h = PhoneUseRelay.headers("abc\r\nX-Evil: 1")
        assertEquals("abcX-Evil:1", h[PhoneUseRelay.HEADER_TOKEN])
    }

    // ----------------------------------------------------- 단계 → 도구 매핑

    @Test
    fun `screen_read 는 get_screen_state 로 옮긴다`() {
        val m = PhoneUseRelay.stepToTool(step("""{"action":"screen_read"}"""))!!
        assertEquals("get_screen_state", m.first)
        assertEquals(0, m.second.length())
    }

    @Test
    fun `type_text 는 node_id 와 text 를 edit_text 로 옮긴다`() {
        val m = PhoneUseRelay.stepToTool(step("""{"action":"type_text","node_id":7,"text":"안녕 하세요 "}"""))!!
        assertEquals("edit_text", m.first)
        assertEquals(7, m.second.getInt("node_id"))
        assertEquals("안녕 하세요 ", m.second.getString("text"))
    }

    @Test
    fun `type_text 는 2000자까지 받고 그보다 길면 거절한다`() {
        val ok = step(JSONObject().put("action", "type_text").put("node_id", 1).put("text", "가".repeat(2000)).toString())
        assertNotNull(PhoneUseRelay.stepToTool(ok))
        val tooLong = step(JSONObject().put("action", "type_text").put("node_id", 1).put("text", "가".repeat(2001)).toString())
        assertNull(PhoneUseRelay.stepToTool(tooLong))
    }

    @Test
    fun `type_text 는 node_id 나 text 가 없으면 거절한다`() {
        assertNull(PhoneUseRelay.stepToTool(step("""{"action":"type_text","text":"a"}""")))
        assertNull(PhoneUseRelay.stepToTool(step("""{"action":"type_text","node_id":0,"text":"a"}""")))
        assertNull(PhoneUseRelay.stepToTool(step("""{"action":"type_text","node_id":3}""")))
    }

    @Test
    fun `tap_text 는 text 와 exact 를 click_by_text 로 옮긴다`() {
        val m = PhoneUseRelay.stepToTool(step("""{"action":"tap_text","text":"확인","exact":true}"""))!!
        assertEquals("click_by_text", m.first)
        assertEquals("확인", m.second.getString("text"))
        assertTrue(m.second.getBoolean("exact"))
    }

    @Test
    fun `tap_text 는 exact 가 없으면 false 이고 60자 초과나 빈 이름은 거절한다`() {
        val m = PhoneUseRelay.stepToTool(step("""{"action":"tap_text","text":"전송"}"""))!!
        assertFalse(m.second.getBoolean("exact"))
        assertNull(PhoneUseRelay.stepToTool(step(JSONObject().put("action", "tap_text").put("text", "가".repeat(61)).toString())))
        assertNull(PhoneUseRelay.stepToTool(step("""{"action":"tap_text","text":"   "}""")))
        assertNotNull(PhoneUseRelay.stepToTool(step(JSONObject().put("action", "tap_text").put("text", "가".repeat(60)).toString())))
    }

    @Test
    fun `scroll 은 네 방향만 받는다`() {
        for (dir in listOf("up", "down", "left", "right")) {
            val m = PhoneUseRelay.stepToTool(step("""{"action":"scroll","direction":"$dir"}"""))!!
            assertEquals("scroll", m.first)
            assertEquals(dir, m.second.getString("direction"))
        }
        assertNull(PhoneUseRelay.stepToTool(step("""{"action":"scroll","direction":"diagonal"}""")))
        assertNull(PhoneUseRelay.stepToTool(step("""{"action":"scroll"}""")))
    }

    @Test
    fun `wait 는 0점3초에서 5초까지만 받는다`() {
        val ok = PhoneUseRelay.stepToTool(step("""{"action":"wait","seconds":0.3}"""))!!
        assertEquals("wait_seconds", ok.first)
        assertEquals(0.3, ok.second.getDouble("seconds"), 0.0001)
        assertNotNull(PhoneUseRelay.stepToTool(step("""{"action":"wait","seconds":5}""")))
        assertNull(PhoneUseRelay.stepToTool(step("""{"action":"wait","seconds":0.2}""")))
        assertNull(PhoneUseRelay.stepToTool(step("""{"action":"wait","seconds":5.1}""")))
        assertNull(PhoneUseRelay.stepToTool(step("""{"action":"wait","seconds":"abc"}""")))
        assertNull(PhoneUseRelay.stepToTool(step("""{"action":"wait"}""")))
    }

    @Test
    fun `back 과 home 은 go_back 과 go_home 이다`() {
        assertEquals("go_back", PhoneUseRelay.stepToTool(step("""{"action":"back"}"""))!!.first)
        assertEquals("go_home", PhoneUseRelay.stepToTool(step("""{"action":"home"}"""))!!.first)
    }

    @Test
    fun `open_app 은 패키지 이름을 검사하고 옮긴다`() {
        val m = PhoneUseRelay.stepToTool(step("""{"action":"open_app","package_name":"com.lgeha.nuts"}"""))!!
        assertEquals("open_app", m.first)
        assertEquals("com.lgeha.nuts", m.second.getString("package_name"))
        assertNull(PhoneUseRelay.stepToTool(step("""{"action":"open_app","package_name":"not a package!"}""")))
        assertNull(PhoneUseRelay.stepToTool(step("""{"action":"open_app"}""")))
    }

    @Test
    fun `params 안에 든 필드도 같은 이름으로 읽는다`() {
        val m = PhoneUseRelay.stepToTool(
            step("""{"action":"tap_text","params":{"text":"저장","exact":true}}""")
        )!!
        assertEquals("click_by_text", m.first)
        assertEquals("저장", m.second.getString("text"))
        assertTrue(m.second.getBoolean("exact"))
    }

    @Test
    fun `허용 밖 action 은 거절한다`() {
        val rejected = listOf(
            """{"action":"tap_xy","x":10,"y":20}""",
            """{"action":"swipe","x1":0,"y1":0,"x2":10,"y2":10}""",
            """{"action":"drag","x1":0,"y1":0,"x2":10,"y2":10}""",
            """{"action":"click_node","node_id":1}""",
            """{"action":"fetch_office_messages","limit":20}""",
            """{"action":"launch_rocket"}""",
            """{}"""
        )
        for (raw in rejected) assertNull(raw, PhoneUseRelay.stepToTool(step(raw)))
    }

    // --------------------------------------------------------------- 승인

    @Test
    fun `tap_text 는 서버가 승인 없음이라고 보내도 항상 승인을 요구한다`() {
        assertTrue(PhoneUseRelay.requiresApproval(step("""{"action":"tap_text","text":"확인"}""")))
        assertTrue(PhoneUseRelay.requiresApproval(step("""{"action":"tap_text","text":"확인","requires_approval":false}""")))
        assertTrue(PhoneUseRelay.requiresApproval(step("""{"action":"tap_text","text":"확인","approval":false}""")))
    }

    @Test
    fun `그 밖의 단계는 서버의 승인 필드를 따른다`() {
        assertFalse(PhoneUseRelay.requiresApproval(step("""{"action":"screen_read"}""")))
        assertFalse(PhoneUseRelay.requiresApproval(step("""{"action":"type_text","requires_approval":false}""")))
        assertTrue(PhoneUseRelay.requiresApproval(step("""{"action":"type_text","requires_approval":true}""")))
        assertTrue(PhoneUseRelay.requiresApproval(step("""{"action":"open_app","approval":true}""")))
        assertTrue(PhoneUseRelay.requiresApproval(step("""{"action":"scroll","params":{"requires_approval":true}}""")))
    }

    // --------------------------------------------------------------- 토큰

    @Test
    fun `토큰은 공백 없는 값을 그대로 돌려준다`() {
        assertEquals("pu_abc123", PhoneUseRelay.token("  pu_abc123  ", emptyList()))
    }

    @Test
    fun `토큰이 비었거나 형식이 틀리면 null 이다`() {
        assertNull(PhoneUseRelay.token("", emptyList()))
        assertNull(PhoneUseRelay.token("   ", emptyList()))
        assertNull(PhoneUseRelay.token("has space", emptyList()))
        assertNull(PhoneUseRelay.token("줄바꿈\n포함", emptyList()))
    }

    @Test
    fun `다른 열쇠와 같은 토큰은 쓰지 않는다`() {
        assertNull(PhoneUseRelay.token("same_token", listOf("", "same_token", "other")))
        assertEquals("pu_own_token", PhoneUseRelay.token("pu_own_token", listOf("", "  ", "other_token")))
    }

    // --------------------------------------------------------------- 파싱

    @Test
    fun `next 응답에서 단계와 id 를 읽는다`() {
        val n = PhoneUseRelay.parseNext(
            """{"ok":true,"step":{"id":"s_1","action":"tap_text","text":"확인"}}"""
        )
        assertNull(n.error)
        assertEquals("s_1", n.stepId)
        assertEquals("tap_text", n.step!!.getString("action"))
    }

    @Test
    fun `할 일이 없는 응답은 오류가 아니다`() {
        val a = PhoneUseRelay.parseNext("""{"ok":true,"step":null}""")
        assertNull(a.error)
        assertNull(a.step)
        val b = PhoneUseRelay.parseNext("""{"ok":true}""")
        assertNull(b.error)
        assertNull(b.step)
    }

    @Test
    fun `단계 객체가 그대로 온 경우와 step_id 도 읽는다`() {
        val direct = PhoneUseRelay.parseNext("""{"ok":true,"id":"s_2","action":"home"}""")
        assertEquals("s_2", direct.stepId)
        assertEquals("home", direct.step!!.getString("action"))
        val alias = PhoneUseRelay.parseNext("""{"ok":true,"step":{"step_id":"s_3","action":"back"}}""")
        assertEquals("s_3", alias.stepId)
    }

    @Test
    fun `실패 응답과 JSON 이 아닌 응답과 id 없는 단계는 이유를 남긴다`() {
        assertTrue(PhoneUseRelay.parseNext("").error!!.contains("빈 응답"))
        assertTrue(PhoneUseRelay.parseNext("<!doctype html>").error!!.contains("JSON"))
        assertEquals("토큰이 틀립니다", PhoneUseRelay.parseNext("""{"ok":false,"message":"토큰이 틀립니다"}""").error)
        assertTrue(PhoneUseRelay.parseNext("""{"ok":true,"step":{"action":"home"}}""").error!!.contains("id"))
    }

    @Test
    fun `승인 응답을 approved 와 denied 로 읽는다`() {
        assertEquals(PhoneUseRelay.APPROVAL_APPROVED, PhoneUseRelay.parseApproval("""{"ok":true,"approval":"approved"}"""))
        assertEquals(PhoneUseRelay.APPROVAL_DENIED, PhoneUseRelay.parseApproval("""{"ok":true,"approval":"denied"}"""))
        assertEquals(PhoneUseRelay.APPROVAL_DENIED, PhoneUseRelay.parseApproval("""{"ok":true,"approval":"rejected"}"""))
        assertEquals("", PhoneUseRelay.parseApproval("""{"ok":true,"approval":"pending"}"""))
        assertEquals("", PhoneUseRelay.parseApproval("""{"ok":true}"""))
        assertEquals("", PhoneUseRelay.parseApproval("not json"))
        assertEquals(PhoneUseRelay.APPROVAL_DENIED, PhoneUseRelay.parseApproval("""{"ok":false,"message":"만료"}"""))
        assertEquals(PhoneUseRelay.APPROVAL_APPROVED, PhoneUseRelay.parseApproval("""{"ok":true,"status":"approved"}"""))
    }

    // --------------------------------------------------------------- 결과

    @Test
    fun `결과 본문은 계약대로 조립된다`() {
        val body = JSONObject(
            PhoneUseRelay.resultBody(
                "s_1",
                PhoneUseRelay.STATUS_DONE,
                "화면 읽기 · 항목 3개",
                """{"ok":true,"package":"com.android.settings","nodes":[]}""",
                ScreenShot("QUJD", 512, 256)
            )
        )
        assertEquals("s_1", body.getString("id"))
        assertEquals("done", body.getString("status"))
        assertEquals("화면 읽기 · 항목 3개", body.getString("message"))
        assertEquals("com.android.settings", body.getJSONObject("result").getString("package"))
        val img = body.getJSONObject("image")
        assertEquals("image/jpeg", img.getString("mime"))
        assertEquals("QUJD", img.getString("b64"))
        assertEquals(512, img.getInt("w"))
        assertEquals(256, img.getInt("h"))
    }

    @Test
    fun `결과 본문은 사진과 결과가 없어도 되고 상태 글자만 싣는다`() {
        val body = JSONObject(
            PhoneUseRelay.resultBody("s_2", PhoneUseRelay.STATUS_FAILED, "화면에서 찾지 못함")
        )
        assertEquals("failed", body.getString("status"))
        assertFalse(body.has("image"))
        assertFalse(body.has("result"))
        assertEquals("화면에서 찾지 못함", body.getString("message"))
    }

    @Test
    fun `결과 본문은 너무 긴 말과 JSON 이 아닌 결과를 자른다`() {
        val long = "가".repeat(500)
        val body = JSONObject(
            PhoneUseRelay.resultBody("s_3", PhoneUseRelay.STATUS_DENIED, long, "<html>no</html>")
        )
        assertEquals(PhoneUseRelay.MESSAGE_LIMIT, body.getString("message").length)
        assertEquals("<html>no</html>", body.getString("result"))
    }

    @Test
    fun `승인 대기 본문은 awaiting_approval 상태다`() {
        val body = JSONObject(PhoneUseRelay.resultBody("s_4", PhoneUseRelay.STATUS_AWAITING, "주인 승인 대기"))
        assertEquals("awaiting_approval", body.getString("status"))
    }

    // ----------------------------------------------------------- 보호 입력칸

    @Test
    fun `보호된 노드나 보호된 화면에는 글자를 넣지 않는다`() {
        val screen = """{"ok":true,"protected":false,"nodes":[{"id":1,"text":"검색","editable":true},{"id":2,"text":"[PROTECTED]","editable":true,"protected":true}]}"""
        assertFalse(PhoneUseRelay.isProtectedNode(screen, 1))
        assertTrue(PhoneUseRelay.isProtectedNode(screen, 2))
        val secretScreen = """{"ok":true,"protected":true,"nodes":[{"id":1,"text":"[PROTECTED]","editable":true,"protected":true}]}"""
        assertTrue(PhoneUseRelay.isProtectedNode(secretScreen, 1))
    }

    @Test
    fun `노드가 목록에 없거나 화면을 읽지 못했으면 넣지 않는다`() {
        val screen = """{"ok":true,"nodes":[{"id":1,"text":"검색","editable":true}]}"""
        assertTrue(PhoneUseRelay.isProtectedNode(screen, 99))
        assertTrue(PhoneUseRelay.isProtectedNode("""{"ok":false,"error":"금융 앱이라 열 수 없습니다"}""", 1))
        assertTrue(PhoneUseRelay.isProtectedNode("not json", 1))
        assertTrue(PhoneUseRelay.isProtectedNode("", 1))
    }

    // --------------------------------------------------------------- 표시

    @Test
    fun `설정 상태 한 줄이 왜 안 도는지 말한다`() {
        assertTrue(PhoneUseRelay.statusText(PhoneUseRelay.View(false, false, false, false, "")).contains("꺼짐"))
        assertTrue(PhoneUseRelay.statusText(PhoneUseRelay.View(true, false, true, false, "")).contains("토큰"))
        assertTrue(PhoneUseRelay.statusText(PhoneUseRelay.View(true, true, false, false, "")).contains("접근성"))
        assertTrue(PhoneUseRelay.statusText(PhoneUseRelay.View(true, true, true, true, "")).contains("일시정지"))
        assertTrue(PhoneUseRelay.statusText(PhoneUseRelay.View(true, true, true, false, "")).contains("아직 확인 전"))
        assertEquals(
            "● 연결됨 · 대기 0건 · 14:03",
            PhoneUseRelay.statusText(PhoneUseRelay.View(true, true, true, false, "● 연결됨 · 대기 0건 · 14:03"))
        )
    }

    @Test
    fun `동작 이름은 우리말로 보인다`() {
        assertEquals("화면 읽기", PhoneUseRelay.actionLabel("screen_read"))
        assertEquals("글자 입력", PhoneUseRelay.actionLabel("type_text"))
        assertEquals("누르기", PhoneUseRelay.actionLabel("tap_text"))
        assertEquals("앱 열기", PhoneUseRelay.actionLabel("open_app"))
        assertEquals("tap_xy", PhoneUseRelay.actionLabel("tap_xy"))
    }
}
