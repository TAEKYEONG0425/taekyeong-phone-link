package com.taekyeong.phonelink

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 원격 폰유즈 순수 로직 시험 (v5.0.14) — 기준 계약은 `aigit` `docs/PHONE_USE_API.md`·
 * `phone-use.mjs` (12-27 PR #48).
 *
 * 단계 → 도구 화이트리스트, 허용 밖 action 거절, `tap_text` 항상 승인 필수,
 * 토큰 분리, `GET /api/phone-use/next`(task·steps) 파싱, `POST /api/phone-use/result`
 * 본문(step/awaiting_approval/done/failed/denied · data·image 상한), 보호된 입력칸
 * 거절, 상태 한 줄. 기기·네트워크 없이 `gradle test`로 돈다.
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
    fun `type_text 는 서버가 보내는 숫자 문자열 node_id 도 읽는다`() {
        // aigit phone-use.mjs normalizeStep 은 node_id 를 1~120자 문자열로만 받는다.
        val m = PhoneUseRelay.stepToTool(step("""{"action":"type_text","node_id":"7","text":"엄마 나 도착했어"}"""))!!
        assertEquals("edit_text", m.first)
        assertEquals(7, m.second.getInt("node_id"))
        assertEquals("엄마 나 도착했어", m.second.getString("text"))
    }

    @Test
    fun `type_text 는 2000자까지 받고 그보다 길면 거절한다`() {
        val ok = step(JSONObject().put("action", "type_text").put("node_id", "1").put("text", "가".repeat(2000)).toString())
        assertNotNull(PhoneUseRelay.stepToTool(ok))
        val tooLong = step(JSONObject().put("action", "type_text").put("node_id", "1").put("text", "가".repeat(2001)).toString())
        assertNull(PhoneUseRelay.stepToTool(tooLong))
    }

    @Test
    fun `type_text 는 node_id 나 text 가 없으면 거절한다`() {
        assertNull(PhoneUseRelay.stepToTool(step("""{"action":"type_text","text":"a"}""")))
        assertNull(PhoneUseRelay.stepToTool(step("""{"action":"type_text","node_id":"0","text":"a"}""")))
        assertNull(PhoneUseRelay.stepToTool(step("""{"action":"type_text","node_id":"3"}""")))
    }

    @Test
    fun `type_text 의 node_id 가 숫자가 아니면 거절하고 이유를 남긴다`() {
        val named = step("""{"action":"type_text","node_id":"msg_input","text":"안녕"}""")
        assertNull(PhoneUseRelay.stepToTool(named))
        val why = PhoneUseRelay.rejectReason(named)
        assertTrue(why.contains("node_id"))
        assertTrue(why.contains("숫자"))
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
    fun `tap_xy 는 x 와 y 를 tap_xy 도구로 옮긴다`() {
        val m = PhoneUseRelay.stepToTool(step("""{"action":"tap_xy","x":540,"y":1200}"""))!!
        assertEquals("tap_xy", m.first)
        assertEquals(540, m.second.getInt("x"))
        assertEquals(1200, m.second.getInt("y"))
        // 서버가 숫자 문자열로 보내도 읽는다.
        val s = PhoneUseRelay.stepToTool(step("""{"action":"tap_xy","x":"0","y":"5000"}"""))!!
        assertEquals("tap_xy", s.first)
        assertEquals(0, s.second.getInt("x"))
        assertEquals(5000, s.second.getInt("y"))
        // params 안에 넣어 보내는 꼴도 읽는다.
        val p = PhoneUseRelay.stepToTool(step("""{"action":"tap_xy","params":{"x":100,"y":200}}"""))!!
        assertEquals(100, p.second.getInt("x"))
        assertEquals(200, p.second.getInt("y"))
    }

    @Test
    fun `tap_xy 좌표는 0 부터 5000 까지의 정수만 받는다`() {
        val okMin = PhoneUseRelay.stepToTool(step("""{"action":"tap_xy","x":0,"y":0}"""))
        val okMax = PhoneUseRelay.stepToTool(step("""{"action":"tap_xy","x":5000,"y":5000}"""))
        assertNotNull(okMin)
        assertNotNull(okMax)
        val out = listOf(
            """{"action":"tap_xy","x":-1,"y":10}""",
            """{"action":"tap_xy","x":10,"y":-1}""",
            """{"action":"tap_xy","x":5001,"y":10}""",
            """{"action":"tap_xy","x":10,"y":5001}""",
            """{"action":"tap_xy","x":10}""",
            """{"action":"tap_xy","y":10}""",
            """{"action":"tap_xy"}""",
            """{"action":"tap_xy","x":"abc","y":10}""",
            """{"action":"tap_xy","x":10.5,"y":10}""",
            """{"action":"tap_xy","x":10,"y":20.7}"""
        )
        for (raw in out) {
            val s = step(raw)
            assertNull(raw, PhoneUseRelay.stepToTool(s))
            assertTrue(raw, PhoneUseRelay.rejectReason(s).contains("tap_xy"))
        }
        assertTrue(PhoneUseRelay.rejectReason(step("""{"action":"tap_xy","x":5001,"y":0}""")).contains("5000"))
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
        val m = PhoneUseRelay.stepToTool(step("""{"action":"open_app","package_name":"com.kakao.talk"}"""))!!
        assertEquals("open_app", m.first)
        assertEquals("com.kakao.talk", m.second.getString("package_name"))
        assertNull(PhoneUseRelay.stepToTool(step("""{"action":"open_app","package_name":"not a package!"}""")))
        assertNull(PhoneUseRelay.stepToTool(step("""{"action":"open_app"}""")))
    }

    @Test
    fun `허용 밖 action 은 거절하고 이유를 남긴다`() {
        val rejected = listOf(
            """{"action":"swipe","x1":0,"y1":0,"x2":10,"y2":10}""",
            """{"action":"drag","x1":0,"y1":0,"x2":10,"y2":10}""",
            """{"action":"click_node","node_id":1}""",
            """{"action":"fetch_office_messages","limit":20}""",
            """{"action":"launch_rocket"}""",
            """{}"""
        )
        for (raw in rejected) {
            val s = step(raw)
            assertNull(raw, PhoneUseRelay.stepToTool(s))
            assertTrue(raw, PhoneUseRelay.rejectReason(s).isNotEmpty())
        }
        assertTrue(PhoneUseRelay.rejectReason(step("""{"action":"tap_xy"}""")).contains("tap_xy"))
        assertTrue(PhoneUseRelay.rejectReason(step("""{"action":"wait","seconds":9}""")).contains("wait"))
        assertTrue(PhoneUseRelay.rejectReason(step("""{"action":"tap_text","text":""}""")).contains("tap_text"))
        assertTrue(PhoneUseRelay.rejectReason(step("""{"action":"open_app","package_name":"x"}""")).contains("package_name"))
    }

    // --------------------------------------------------------------- 승인

    @Test
    fun `tap_text 는 서버가 승인 없음이라고 보내도 항상 승인을 요구한다`() {
        assertTrue(PhoneUseRelay.requiresApproval(step("""{"action":"tap_text","text":"확인"}""")))
        assertTrue(PhoneUseRelay.requiresApproval(step("""{"action":"tap_text","text":"확인","requires_approval":false}""")))
        assertTrue(PhoneUseRelay.requiresApproval(step("""{"action":"tap_text","text":"확인","approval":false}""")))
    }

    @Test
    fun `tap_xy 는 서버가 승인 없음이라고 보내도 항상 승인을 요구한다`() {
        assertTrue(PhoneUseRelay.requiresApproval(step("""{"action":"tap_xy","x":540,"y":1200}""")))
        assertTrue(PhoneUseRelay.requiresApproval(step("""{"action":"tap_xy","x":540,"y":1200,"requires_approval":false}""")))
        assertTrue(PhoneUseRelay.requiresApproval(step("""{"action":"tap_xy","x":540,"y":1200,"approval":false}""")))
    }

    @Test
    fun `그 밖의 단계는 서버의 승인 필드를 따른다`() {
        assertFalse(PhoneUseRelay.requiresApproval(step("""{"action":"screen_read"}""")))
        assertFalse(PhoneUseRelay.requiresApproval(step("""{"action":"type_text","node_id":"1","requires_approval":false}""")))
        assertTrue(PhoneUseRelay.requiresApproval(step("""{"action":"type_text","node_id":"1","requires_approval":true}""")))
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
    fun `next 응답에서 작업 id 와 단계 목록을 읽는다`() {
        val n = PhoneUseRelay.parseNext(
            """{"ok":true,"task":{"id":"pu_a1b2c3d4e5f6","title":"카톡에 엄마한테 문자","status":"claimed","device":"z-fold7",""" +
                """"expiresAt":"2026-12-27T08:40:00.000Z","steps":[{"action":"open_app","package_name":"com.kakao.talk"},{"action":"screen_read"},{"action":"tap_text","text":"보내기"}]},""" +
                """"serverAt":"2026-12-27T08:30:04.120Z"}"""
        )
        assertNull(n.error)
        assertTrue(n.hasTask)
        assertEquals("pu_a1b2c3d4e5f6", n.taskId)
        assertEquals("카톡에 엄마한테 문자", n.title)
        assertEquals(3, n.steps.size)
        assertEquals("open_app", n.steps[0].getString("action"))
        assertEquals("screen_read", n.steps[1].getString("action"))
        assertEquals("보내기", n.steps[2].getString("text"))
        assertEquals(1798360800000L, n.expiresAtMs)
    }

    @Test
    fun `할 일이 없는 task null 응답은 오류가 아니다`() {
        val a = PhoneUseRelay.parseNext("""{"ok":true,"task":null,"serverAt":"2026-12-27T08:30:04.120Z"}""")
        assertNull(a.error)
        assertFalse(a.hasTask)
        assertNull(a.expiresAtMs)
    }

    @Test
    fun `단계 항목이 객체가 아니면 빈 객체로 두어 번호가 밀리지 않게 한다`() {
        val n = PhoneUseRelay.parseNext(
            """{"ok":true,"task":{"id":"pu_1","steps":[{"action":"screen_read"},null,{"action":"home"}]}}"""
        )
        assertNull(n.error)
        assertEquals(3, n.steps.size)
        assertNull(PhoneUseRelay.stepToTool(n.steps[1]))
        assertEquals("go_home", PhoneUseRelay.stepToTool(n.steps[2])!!.first)
    }

    @Test
    fun `실패 응답과 JSON 이 아닌 응답과 id·단계 없는 작업은 이유를 남긴다`() {
        assertTrue(PhoneUseRelay.parseNext("").error!!.contains("빈 응답"))
        assertTrue(PhoneUseRelay.parseNext("<!doctype html>").error!!.contains("JSON"))
        assertEquals(
            "폰유즈 토큰이 맞지 않습니다",
            PhoneUseRelay.parseNext("""{"ok":false,"code":"phone_use_auth","error":"폰유즈 토큰이 맞지 않습니다"}""").error
        )
        assertEquals(
            "토큰이 틀립니다",
            PhoneUseRelay.parseNext("""{"ok":false,"message":"토큰이 틀립니다"}""").error
        )
        assertTrue(PhoneUseRelay.parseNext("""{"ok":true,"task":{"steps":[{"action":"home"}]}}""").error!!.contains("id"))
        assertTrue(PhoneUseRelay.parseNext("""{"ok":true,"task":{"id":"pu_1","steps":[]}}""").error!!.contains("단계"))
        assertTrue(PhoneUseRelay.parseNext("""{"ok":true,"task":{"id":"pu_1"}}""").error!!.contains("단계"))
    }

    @Test
    fun `승인 응답을 approved 와 denied 로 읽는다`() {
        assertEquals(
            PhoneUseRelay.APPROVAL_APPROVED,
            PhoneUseRelay.parseApproval("""{"ok":true,"id":"pu_1","status":"awaiting_approval","approval":"approved"}""")
        )
        assertEquals(
            PhoneUseRelay.APPROVAL_DENIED,
            PhoneUseRelay.parseApproval("""{"ok":true,"id":"pu_1","status":"awaiting_approval","approval":"denied"}""")
        )
        assertEquals(PhoneUseRelay.APPROVAL_DENIED, PhoneUseRelay.parseApproval("""{"ok":true,"approval":"rejected"}"""))
        assertEquals(
            "",
            PhoneUseRelay.parseApproval("""{"ok":true,"id":"pu_1","status":"awaiting_approval","approval":"pending"}""")
        )
        assertEquals("", PhoneUseRelay.parseApproval("""{"ok":true,"status":"awaiting_approval"}"""))
        assertEquals("", PhoneUseRelay.parseApproval("not json"))
        assertEquals(PhoneUseRelay.APPROVAL_DENIED, PhoneUseRelay.parseApproval("""{"ok":false,"error":"만료"}"""))
        assertEquals(PhoneUseRelay.APPROVAL_APPROVED, PhoneUseRelay.parseApproval("""{"ok":true,"status":"approved"}"""))
    }

    // --------------------------------------------------------------- 결과

    @Test
    fun `단계 결과 본문은 서버 계약대로 조립된다`() {
        val body = JSONObject(
            PhoneUseRelay.resultBody(
                "pu_a1b2c3d4e5f6",
                PhoneUseRelay.STATUS_STEP,
                stepIndex = 1,
                ok = true,
                tool = "get_screen_state",
                short = "화면 읽기 · 항목 3개",
                data = """{"ok":true,"package":"com.android.settings","nodes":[]}""",
                shot = ScreenShot("QUJD", 512, 256)
            )
        )
        assertEquals("pu_a1b2c3d4e5f6", body.getString("id"))
        assertEquals("step", body.getString("status"))
        assertEquals(1, body.getInt("stepIndex"))
        assertTrue(body.getBoolean("ok"))
        assertEquals("get_screen_state", body.getString("tool"))
        assertEquals("화면 읽기 · 항목 3개", body.getString("short"))
        assertEquals("com.android.settings", body.getJSONObject("data").getString("package"))
        assertFalse(body.has("message"))
        assertFalse(body.has("result"))
        val img = body.getJSONObject("image")
        assertEquals("image/jpeg", img.getString("mime"))
        assertEquals("QUJD", img.getString("b64"))
        assertEquals(512, img.getInt("w"))
        assertEquals(256, img.getInt("h"))
    }

    @Test
    fun `실패 본문은 error 를 싣고 성공 본문에는 error 가 없다`() {
        val failed = JSONObject(
            PhoneUseRelay.resultBody(
                "pu_1", PhoneUseRelay.STATUS_FAILED,
                stepIndex = 2, ok = false, tool = "click_by_text",
                short = "화면에서 찾지 못함", error = "화면에서 찾지 못함"
            )
        )
        assertEquals("failed", failed.getString("status"))
        assertEquals(2, failed.getInt("stepIndex"))
        assertFalse(failed.getBoolean("ok"))
        assertEquals("화면에서 찾지 못함", failed.getString("error"))
        assertFalse(failed.has("image"))
        val okStep = JSONObject(PhoneUseRelay.resultBody("pu_1", PhoneUseRelay.STATUS_STEP, stepIndex = 0, ok = true))
        assertFalse(okStep.has("error"))
        assertFalse(okStep.has("data"))
    }

    @Test
    fun `done 본문은 stepIndex 없이 summary 만 싣는다`() {
        val done = JSONObject(
            PhoneUseRelay.resultBody(
                "pu_1", PhoneUseRelay.STATUS_DONE, ok = true, summary = "5단계 완료 · 보내기 누름"
            )
        )
        assertEquals("done", done.getString("status"))
        assertEquals("5단계 완료 · 보내기 누름", done.getString("summary"))
        assertFalse(done.has("stepIndex"))
    }

    @Test
    fun `승인 대기 본문은 awaiting_approval 상태와 stepIndex 다`() {
        val body = JSONObject(
            PhoneUseRelay.resultBody(
                "pu_1", PhoneUseRelay.STATUS_AWAITING,
                stepIndex = 3, short = "주인 승인을 기다리는 중: 누르기"
            )
        )
        assertEquals("awaiting_approval", body.getString("status"))
        assertEquals(3, body.getInt("stepIndex"))
        assertEquals("주인 승인을 기다리는 중: 누르기", body.getString("short"))
    }

    @Test
    fun `거절 본문은 denied 와 error 를 싣는다`() {
        val body = JSONObject(
            PhoneUseRelay.resultBody(
                "pu_1", PhoneUseRelay.STATUS_DENIED,
                stepIndex = 0, ok = false, tool = "tap_xy", short = "거절 · tap_xy",
                error = "허용되지 않은 동작입니다: tap_xy"
            )
        )
        assertEquals("denied", body.getString("status"))
        assertEquals(0, body.getInt("stepIndex"))
        assertEquals("허용되지 않은 동작입니다: tap_xy", body.getString("error"))
    }

    @Test
    fun `결과 본문은 너무 긴 글을 서버 상한에 맞춰 자른다`() {
        val body = JSONObject(
            PhoneUseRelay.resultBody(
                "pu_1", PhoneUseRelay.STATUS_FAILED,
                tool = "가".repeat(100),
                short = "나".repeat(500),
                error = "다".repeat(500),
                summary = "라".repeat(900)
            )
        )
        assertEquals(PhoneUseRelay.TOOL_LIMIT, body.getString("tool").length)
        assertEquals(PhoneUseRelay.SHORT_LIMIT, body.getString("short").length)
        assertEquals(PhoneUseRelay.ERROR_LIMIT, body.getString("error").length)
        assertEquals(PhoneUseRelay.SUMMARY_LIMIT, body.getString("summary").length)
    }

    @Test
    fun `32KB 를 넘는 data 와 400KB 를 넘는 사진은 싣지 않는다`() {
        val bigData = JSONObject().put("blob", "x".repeat(PhoneUseRelay.DATA_LIMIT_BYTES)).toString()
        val body = JSONObject(
            PhoneUseRelay.resultBody(
                "pu_1", PhoneUseRelay.STATUS_STEP, stepIndex = 0, ok = true,
                data = bigData, shot = ScreenShot("A".repeat(PhoneUseRelay.IMAGE_B64_LIMIT + 4), 512, 512)
            )
        )
        assertFalse(body.has("data"))
        assertFalse(body.has("image"))
        val small = JSONObject(
            PhoneUseRelay.resultBody(
                "pu_1", PhoneUseRelay.STATUS_STEP, stepIndex = 0, ok = true,
                data = """{"ok":true}""", shot = ScreenShot("QUJD", 512, 512)
            )
        )
        assertTrue(small.getJSONObject("data").getBoolean("ok"))
        assertTrue(small.has("image"))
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

    // --------------------------------------------------------------- 폴링

    @Test
    fun `유휴에는 1초 작업 뒤 15초 동안은 0점1초로 다음 동작을 확인한다`() {
        val pacer = PhoneUseRelay.PollPacer()
        assertEquals(PhoneUseRelay.POLL_IDLE_MS, pacer.delayMs(0L))
        assertEquals(PhoneUseRelay.POLL_IDLE_MS, pacer.delayMs(10_000L))
        // 작업을 받았거나 처리했다 — 지금부터 15초는 0.1초 폴링.
        pacer.onTask(10_000L)
        assertEquals(PhoneUseRelay.POLL_BURST_MS, pacer.delayMs(10_000L))
        assertEquals(PhoneUseRelay.POLL_BURST_MS, pacer.delayMs(24_999L))
        // 15초가 지나면 유휴 1초로 돌아간다.
        assertEquals(PhoneUseRelay.POLL_IDLE_MS, pacer.delayMs(25_000L))
        // 작업이 또 오면 15초가 다시 채워진다.
        pacer.onTask(25_000L)
        assertEquals(PhoneUseRelay.POLL_BURST_MS, pacer.delayMs(39_999L))
        assertEquals(PhoneUseRelay.POLL_IDLE_MS, pacer.delayMs(40_000L))
    }

    @Test
    fun `폴링 간격은 유휴 1초 버스트 0점1초 승인 0점2초 429 백오프 1초다`() {
        assertEquals(1_000L, PhoneUseRelay.POLL_IDLE_MS)
        assertEquals(100L, PhoneUseRelay.POLL_BURST_MS)
        assertEquals(15_000L, PhoneUseRelay.POLL_BURST_WINDOW_MS)
        assertEquals(200L, PhoneUseRelay.APPROVAL_POLL_MS)
        assertEquals(1_000L, PhoneUseRelay.RATE_LIMIT_BACKOFF_MS)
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
            "폴링 대기 · ● 연결됨 · 대기 0건 · 14:03",
            PhoneUseRelay.statusText(PhoneUseRelay.View(true, true, true, false, "● 연결됨 · 대기 0건 · 14:03"))
        )
        assertEquals(
            "WS 연결됨 · ● 연결됨 · 대기 0건 · 14:03",
            PhoneUseRelay.statusText(
                PhoneUseRelay.View(true, true, true, false, "● 연결됨 · 대기 0건 · 14:03", wsConnected = true)
            )
        )
        assertTrue(
            PhoneUseRelay.statusText(PhoneUseRelay.View(true, true, true, false, "", wsConnected = true))
                .contains("WS 연결됨")
        )
        assertTrue(
            PhoneUseRelay.statusText(PhoneUseRelay.View(true, true, true, false, ""))
                .contains("폴링 대기")
        )
    }

    // ------------------------------------------------- v5.1.0 — 경량 노드 전용

    @Test
    fun `screen_read 의 nodesOnly true 는 get_screen_state 인자로 넘긴다`() {
        val m = PhoneUseRelay.stepToTool(step("""{"action":"screen_read","nodesOnly":true}"""))!!
        assertEquals("get_screen_state", m.first)
        assertTrue(m.second.getBoolean("nodesOnly"))
        // nodesOnly 가 없거나 false 면 예전과 똑같이 빈 인자다(사진 포함 그대로).
        assertEquals(0, PhoneUseRelay.stepToTool(step("""{"action":"screen_read"}"""))!!.second.length())
        assertEquals(0, PhoneUseRelay.stepToTool(step("""{"action":"screen_read","nodesOnly":false}"""))!!.second.length())
        // params 안에 넣어 보내는 꼴도 읽는다.
        val p = PhoneUseRelay.stepToTool(step("""{"action":"screen_read","params":{"nodesOnly":true}}"""))!!
        assertTrue(p.second.getBoolean("nodesOnly"))
    }

    // ------------------------------------------------- v5.1.0 — WebSocket 실시간 Push

    @Test
    fun `ws 주소는 https 를 wss 로 http 를 ws 로 바꾼다`() {
        assertEquals(
            "wss://168-110-12-217.sslip.io/api/phone-use/ws",
            PhoneUseRelay.wsUrl("https://168-110-12-217.sslip.io/")
        )
        assertEquals(
            "ws://127.0.0.1:8080/api/phone-use/ws",
            PhoneUseRelay.wsUrl("http://127.0.0.1:8080")
        )
    }

    @Test
    fun `WS 메시지 한 줄을 task_ready approval_updated ping 으로 읽는다`() {
        val ready = PhoneUseRelay.parseWsEvent("""{"type":"task_ready","taskId":"pu_1"}""")
        assertTrue(ready is PhoneUseRelay.WsEvent.TaskReady)
        assertEquals("pu_1", (ready as PhoneUseRelay.WsEvent.TaskReady).taskId)

        val ok = PhoneUseRelay.parseWsEvent("""{"type":"approval_updated","taskId":"pu_2","decision":"approved"}""")
        assertTrue(ok is PhoneUseRelay.WsEvent.ApprovalUpdated)
        assertEquals("pu_2", (ok as PhoneUseRelay.WsEvent.ApprovalUpdated).taskId)
        assertEquals(PhoneUseRelay.APPROVAL_APPROVED, ok.decision)

        val no = PhoneUseRelay.parseWsEvent("""{"type":"approval_updated","taskId":"pu_2","decision":"DENIED"}""")
        assertEquals(
            PhoneUseRelay.APPROVAL_DENIED,
            (no as PhoneUseRelay.WsEvent.ApprovalUpdated).decision
        )

        assertEquals(PhoneUseRelay.WsEvent.Ping, PhoneUseRelay.parseWsEvent("""{"type":"ping"}"""))
        assertEquals(PhoneUseRelay.WsEvent.Unknown, PhoneUseRelay.parseWsEvent("""{"type":"pong"}"""))
        assertEquals(PhoneUseRelay.WsEvent.Unknown, PhoneUseRelay.parseWsEvent("""{"type":"approval_updated","taskId":"pu_2","decision":"maybe"}"""))
        assertEquals(PhoneUseRelay.WsEvent.Unknown, PhoneUseRelay.parseWsEvent("not json"))
        assertEquals(PhoneUseRelay.WsEvent.Unknown, PhoneUseRelay.parseWsEvent(""))
        // ping 에 답하는 pong 은 서버 계약 그대로다.
        assertEquals("pong", JSONObject(PhoneUseRelay.WS_PONG).getString("type"))
    }

    @Test
    fun `WS 재연결 간격은 2초 5초 15초 30초 이고 그 뒤 30초로 고정된다`() {
        assertEquals(2_000L, PhoneUseRelay.wsBackoffMs(0))
        assertEquals(5_000L, PhoneUseRelay.wsBackoffMs(1))
        assertEquals(15_000L, PhoneUseRelay.wsBackoffMs(2))
        assertEquals(30_000L, PhoneUseRelay.wsBackoffMs(3))
        assertEquals(30_000L, PhoneUseRelay.wsBackoffMs(9))
    }

    // ------------------------------------------------- v5.1.0 — paused_or_busy 보고

    @Test
    fun `일시정지·다른 작업 때는 failed 와 paused_or_busy 를 즉시 보고한다`() {
        val body = JSONObject(PhoneUseRelay.pausedBusyBody("pu_9", 2))
        assertEquals("pu_9", body.getString("id"))
        assertEquals("failed", body.getString("status"))
        assertEquals(2, body.getInt("stepIndex"))
        assertFalse(body.getBoolean("ok"))
        assertEquals("paused_or_busy", body.getString("error"))
        assertTrue(body.getString("short").isNotEmpty())
        // stepIndex 없이도 계약을 지킨다.
        val plain = JSONObject(PhoneUseRelay.pausedBusyBody("pu_9"))
        assertEquals("failed", plain.getString("status"))
        assertEquals("paused_or_busy", plain.getString("error"))
        assertFalse(plain.has("stepIndex"))
    }

    // ------------------------------------------------- v5.1.0 — 허용 앱 자동 통과

    private val coupangScreen =
        """{"ok":true,"package":"com.coupang.mobile","nodes":[{"id":1,"text":"편집하기","clickable":true}]}"""

    @Test
    fun `autoApprove 는 tap_text 와 tap_xy 만 자동 통과 대상이다`() {
        val tap = step("""{"action":"tap_text","text":"편집하기","autoApprove":true}""")
        assertTrue(PhoneUseRelay.canAutoApprove(tap, "com.coupang.mobile", coupangScreen))
        val xy = step("""{"action":"tap_xy","x":10,"y":20,"autoApprove":true}""")
        assertTrue(PhoneUseRelay.canAutoApprove(xy, "com.coupang.mobile", coupangScreen))
        // autoApprove 가 없으면 일반 승인 절차를 탄다.
        assertFalse(PhoneUseRelay.canAutoApprove(step("""{"action":"tap_text","text":"편집하기"}"""), "com.coupang.mobile", coupangScreen))
        assertFalse(PhoneUseRelay.canAutoApprove(step("""{"action":"tap_text","text":"확인","autoApprove":false}"""), "com.coupang.mobile", coupangScreen))
        // 누르기가 아닌 단계는 대상이 아니다.
        assertFalse(PhoneUseRelay.canAutoApprove(step("""{"action":"scroll","direction":"down","autoApprove":true}"""), "com.coupang.mobile", coupangScreen))
        assertFalse(PhoneUseRelay.canAutoApprove(step("""{"action":"type_text","node_id":"1","text":"a","autoApprove":true}"""), "com.coupang.mobile", coupangScreen))
        // auto_approve 꼴도 읽는다.
        assertTrue(PhoneUseRelay.autoApproveFlag(step("""{"action":"tap_text","auto_approve":true}""")))
    }

    @Test
    fun `금융·결제·송금·설정 패키지는 어떤 경우에도 자동 통과하지 않는다`() {
        val tap = step("""{"action":"tap_text","text":"확인","autoApprove":true}""")
        for (pkg in listOf(
            "com.kakaopay.app", "com.kakaobank.channel", "com.kbstar.kb", "viva.republica.toss",
            "com.nhn.android.pay", "com.android.settings", "com.samsung.android.settings",
            "com.taekyeong.phonelink", ""
        )) {
            assertTrue(pkg, PhoneUseRelay.autoApprovePackageBlocked(pkg))
            val screen = """{"ok":true,"package":"$pkg","nodes":[{"id":1,"text":"확인","clickable":true}]}"""
            assertFalse(pkg, PhoneUseRelay.canAutoApprove(tap, pkg, screen))
        }
        // 앞 앱은 쿠팡인데 화면 JSON 의 패키지가 금융이어도 막는다.
        val bankScreen = """{"ok":true,"package":"com.kbstar.kb","nodes":[]}"""
        assertFalse(PhoneUseRelay.canAutoApprove(tap, "com.coupang.mobile", bankScreen))
        // 화면을 읽지 못한(ok:false) JSON 도 막는다.
        assertFalse(PhoneUseRelay.canAutoApprove(tap, "com.coupang.mobile", """{"ok":false,"error":"금융 앱이라 열 수 없습니다"}"""))
        assertTrue(PhoneUseRelay.autoApprovePackageBlocked(null))
        assertFalse(PhoneUseRelay.autoApprovePackageBlocked("com.coupang.mobile"))
    }

    @Test
    fun `PROTECTED 비밀화면이나 보호 표시가 있으면 자동 통과하지 않는다`() {
        val tap = step("""{"action":"tap_text","text":"다음","autoApprove":true}""")
        val secret = """{"ok":true,"package":"com.coupang.mobile","protected":true,"nodes":[{"id":1,"text":"[PROTECTED]","protected":true}]}"""
        assertTrue(PhoneUseRelay.isProtectedScreen(secret))
        assertFalse(PhoneUseRelay.canAutoApprove(tap, "com.coupang.mobile", secret))
        val marked = """{"ok":true,"package":"com.coupang.mobile","nodes":[{"id":1,"text":"[PROTECTED]","editable":true,"protected":true},{"id":2,"text":"다음","clickable":true}]}"""
        assertTrue(PhoneUseRelay.isProtectedScreen(marked))
        assertFalse(PhoneUseRelay.canAutoApprove(tap, "com.coupang.mobile", marked))
        // 화면 JSON 은 보통이어도 ScreenReader.lastProtected 가 서 있으면 막는다.
        assertFalse(PhoneUseRelay.canAutoApprove(tap, "com.coupang.mobile", coupangScreen, lastProtected = true))
        assertTrue(PhoneUseRelay.isProtectedScreen("not json"))
    }

    @Test
    fun `동작 이름은 우리말로 보인다`() {
        assertEquals("화면 읽기", PhoneUseRelay.actionLabel("screen_read"))
        assertEquals("글자 입력", PhoneUseRelay.actionLabel("type_text"))
        assertEquals("누르기", PhoneUseRelay.actionLabel("tap_text"))
        assertEquals("앱 열기", PhoneUseRelay.actionLabel("open_app"))
        assertEquals("좌표 누르기", PhoneUseRelay.actionLabel("tap_xy"))
    }
}
