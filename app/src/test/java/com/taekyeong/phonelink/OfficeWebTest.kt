package com.taekyeong.phonelink

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 방 카드 AI 오피스 WebView 연동 시험 (v5.0.6).
 *
 * aigit PR #32 스펙의 주소 모양(`/office?room=<id>&embed=1&k=<ownerKey>`),
 * `/office/command` 본문·응답 해석·보내기 갈래(2xx면 `/messages` 미호출,
 * 404·405만 `/messages` 폴백), 같은 주소 재로드 방지, origin/차단 스킴 판정을
 * 기기 없이 확인한다.
 */
class OfficeWebTest {

    private val base = "https://168-110-12-217.sslip.io"
    private val key = "0123456789abcdef0123456789abcdef0123456789abcdef" // 48자 hex

    @Test
    fun `임베드 주소는 방·embed=1·열쇠를 순서대로 담는다`() {
        val url = OfficeWeb.embedUrl(base, "abcd1234", key)
        assertEquals(
            "https://168-110-12-217.sslip.io/office?room=abcd1234&embed=1&k=$key",
            url
        )
    }

    @Test
    fun `임베드 주소는 끝 슬래시를 정리하고 방·열쇠를 인코딩한다`() {
        val url = OfficeWeb.embedUrl("https://office.example.com///", "room/1", "amk_a-b_c")
        assertEquals("https://office.example.com/office?room=room%2F1&embed=1&k=amk_a-b_c", url)
    }

    // ---- v5.0.10: 열쇠 없는 오피스 주소 + WebView 세션 쿠키 ----

    @Test
    fun `오피스 주소는 방 주인 열쇠를 담지 않는다`() {
        assertEquals(
            "https://168-110-12-217.sslip.io/office?room=abcd1234&embed=1",
            OfficeWeb.officeUrl(base, "abcd1234")
        )
        assertEquals(
            "https://office.example.com/office?room=room%2F1&embed=1",
            OfficeWeb.officeUrl("https://office.example.com/", "room/1")
        )
        val url = OfficeWeb.officeUrl(base, "abcd1234")!!
        assertFalse("주소에 k=가 있으면 안 됩니다", url.contains("k="))
        assertNull(OfficeWeb.officeUrl("http://168-110-12-217.sslip.io", "abcd1234"))
        assertNull(OfficeWeb.officeUrl("https://", "abcd1234"))
        assertNull(OfficeWeb.officeUrl(base, ""))
        assertNull(OfficeWeb.officeUrl(base, "a b"))
    }

    @Test
    fun `WebView 세션 주소와 본문은 https 비서실 주소와 기기 표식을 쓴다`() {
        assertEquals("$base/api/auth/web-session", OfficeWeb.sessionUrl(base))
        assertEquals("https://office.example.com/api/auth/web-session", OfficeWeb.sessionUrl("https://office.example.com/"))
        assertNull(OfficeWeb.sessionUrl("http://office.example.com"))
        assertNull(OfficeWeb.sessionUrl("https://"))

        assertEquals("phone-a_1", JSONObject(OfficeWeb.sessionBody(" phone-a_1 ")).getString("client"))
        assertEquals("abc123", JSONObject(OfficeWeb.sessionBody("a;b\"c 123")).getString("client"))
        assertEquals("android", JSONObject(OfficeWeb.sessionBody("")).getString("client"))
        assertEquals(32, JSONObject(OfficeWeb.sessionBody("x".repeat(80))).getString("client").length)
    }

    @Test
    fun `세션 응답은 2xx이고 세션 값이 올바를 때만 받는다`() {
        val tok = "A".repeat(43)
        val s = OfficeWeb.sessionOutcome(200, """{"ok":true,"name":"ag_owner_s","token":"$tok","maxAge":2592000}""")
        assertNotNull(s)
        assertEquals(tok, s!!.token)
        assertEquals(2592000, s.maxAge)
        assertNotNull(OfficeWeb.sessionOutcome(200, """{"token":"$tok"}""").let { it?.maxAge })
        assertEquals(OfficeWeb.DEFAULT_SESSION_MAX_AGE, OfficeWeb.sessionOutcome(200, """{"token":"$tok"}""")!!.maxAge)
        assertEquals(OfficeWeb.MAX_SESSION_MAX_AGE, OfficeWeb.sessionOutcome(200, """{"token":"$tok","maxAge":999999999}""")!!.maxAge)
        assertNull(OfficeWeb.sessionOutcome(404, """{"error":"없는 주소"}"""))
        assertNull(OfficeWeb.sessionOutcome(401, """{"error":"권한 없음"}"""))
        assertNull(OfficeWeb.sessionOutcome(200, """{"ok":false}"""))
        assertNull(OfficeWeb.sessionOutcome(200, """{"token":"짧음"}"""))
        assertNull(OfficeWeb.sessionOutcome(200, """{"token":"a;b"}"""))
        assertNull(OfficeWeb.sessionOutcome(200, "<html>nope</html>"))
        for (code in listOf(0, 400, 403, 405, 500, 501, 503)) {
            assertNull(OfficeWeb.sessionOutcome(code, """{"ok":true,"token":"$tok"}"""))
        }
    }

    @Test
    fun `세션 쿠키는 ag_owner_s와 보안 속성으로 만들고 이상한 값은 거부한다`() {
        val tok = "B".repeat(43)
        val c = OfficeWeb.sessionCookie(tok, 2592000)!!
        assertEquals("ag_owner_s=$tok; Path=/; Max-Age=2592000; HttpOnly; Secure; SameSite=Lax", c)
        assertTrue(OfficeWeb.sessionCookie(tok, 999999999)!!.contains("Max-Age=${OfficeWeb.MAX_SESSION_MAX_AGE}"))
        assertTrue(OfficeWeb.sessionCookie(tok, 1)!!.contains("Max-Age=60"))
        assertNull(OfficeWeb.sessionCookie("", 100))
        assertNull(OfficeWeb.sessionCookie("bad token", 100))
        assertNull(OfficeWeb.sessionCookie("a;Path=/", 100))
        assertNull(OfficeWeb.sessionCookie("short", 100))
    }

    @Test
    fun `쿠키 주소는 origin과 끝 슬래시이고 기기 표식은 매번 다른 16자다`() {
        assertEquals("https://168-110-12-217.sslip.io/", OfficeWeb.cookieUrl(base))
        assertEquals("https://office.example.com:8443/", OfficeWeb.cookieUrl("https://office.example.com:8443/office"))
        assertNull(OfficeWeb.cookieUrl("not a url"))
        val a = OfficeWeb.newClientId()
        val b = OfficeWeb.newClientId()
        assertEquals(16, a.length)
        assertTrue(a.matches(Regex("^[0-9a-f]{16}$")))
        assertTrue(a != b)
    }

    @Test
    fun `임베드 주소는 https가 아니거나 빈 값이면 만들지 않는다`() {
        assertNull(OfficeWeb.embedUrl("http://168-110-12-217.sslip.io", "abcd1234", key))
        assertNull(OfficeWeb.embedUrl("https://", "abcd1234", key))
        assertNull(OfficeWeb.embedUrl(base, "", key))
        assertNull(OfficeWeb.embedUrl(base, "   ", key))
        assertNull(OfficeWeb.embedUrl(base, "abcd1234", ""))
        assertNull(OfficeWeb.embedUrl("", "abcd1234", key))
        assertNull(OfficeWeb.embedUrl(base, "a b", key))
        assertNull(OfficeWeb.embedUrl(base, "abcd1234", "k k"))
    }

    @Test
    fun `지시 명령 주소는 방별 office command 경로다`() {
        assertEquals(
            "https://168-110-12-217.sslip.io/api/rooms/abcd1234/office/command",
            OfficeWeb.commandUrl(base, "abcd1234")
        )
        assertEquals(
            "https://office.example.com/api/rooms/room%2F1/office/command",
            OfficeWeb.commandUrl("https://office.example.com/", "room/1")
        )
        assertNull(OfficeWeb.commandUrl("http://office.example.com", "abcd1234"))
        assertNull(OfficeWeb.commandUrl(base, " "))
    }

    @Test
    fun `지시 본문은 text 하나이고 앞뒤 공백을 지우며 2000자까지다`() {
        val body = OfficeWeb.commandBody("  신제품 소개 페이지 만들기  ")
        assertEquals("신제품 소개 페이지 만들기", JSONObject(body).getString("text"))

        val long = "가".repeat(2500)
        val cut = JSONObject(OfficeWeb.commandBody(long)).getString("text")
        assertEquals(OfficeWeb.COMMAND_LIMIT, cut.length)
        assertTrue(cut.length == OfficeWeb.COMMAND_LIMIT)
    }

    @Test
    fun `지시 성공 응답은 created와 projectId를 읽는다`() {
        val r = OfficeWeb.commandOutcome(
            200,
            """{"ok":true,"created":true,"projectId":"p0a1b2c3d","office":{}}"""
        )
        assertTrue(r.ok)
        assertTrue(r.created)
        assertEquals("p0a1b2c3d", r.projectId)
        assertNull(r.error)
    }

    @Test
    fun `지시 응답이 실패면 ok가 아니고 오류 코드를 남긴다`() {
        for (code in listOf(404, 400, 403, 405, 409, 500, 501, 0)) {
            val r = OfficeWeb.commandOutcome(code, """{"error":"없는 동작"}""")
            assertFalse("HTTP $code 는 성공이 아니어야 합니다", r.ok)
            assertFalse(r.created)
            assertEquals("", r.projectId)
            assertNotNull(r.error)
        }
    }

    @Test
    fun `지시 응답이 2xx면 본문이 JSON이 아니어도 성공으로 본다`() {
        val r = OfficeWeb.commandOutcome(200, "<html>ok</html>")
        assertTrue(r.ok)
        assertFalse(r.created)
        assertEquals("", r.projectId)
    }

    @Test
    fun `지시가 2xx면 messages를 다시 부르지 않고 카드 오피스만 새로 그린다`() {
        for (code in listOf(200, 201, 204)) {
            val plan = OfficeWeb.cardSendPlan(code)
            assertFalse("HTTP $code 는 /messages 를 부르면 안 됩니다", plan.callMessages)
            assertTrue("HTTP $code 는 카드 오피스 화면을 바로 갱신합니다", plan.refreshOffice)
            assertFalse("HTTP $code 는 실패가 아닙니다", plan.failed)
        }
    }

    @Test
    fun `지시가 404나 405면 구형 서버라 messages로 폴백한다`() {
        for (code in listOf(404, 405)) {
            val plan = OfficeWeb.cardSendPlan(code)
            assertTrue("HTTP $code 는 /messages 로 폴백해야 합니다", plan.callMessages)
            assertFalse("폴백에서는 오피스 화면을 갱신하지 않습니다", plan.refreshOffice)
            assertFalse("HTTP $code 는 실패가 아닙니다", plan.failed)
        }
    }

    @Test
    fun `지시가 400·401·403·429·5xx·네트워크 오류이면 전송 실패다`() {
        for (code in listOf(0, 400, 401, 403, 409, 429, 500, 501, 503)) {
            val plan = OfficeWeb.cardSendPlan(code)
            assertFalse("HTTP $code 는 /messages 로 폴백하지 않습니다", plan.callMessages)
            assertFalse("HTTP $code 는 성공이 아닙니다", plan.refreshOffice)
            assertTrue("HTTP $code 는 전송 실패여야 합니다", plan.failed)
        }
    }

    @Test
    fun `같은 주소면 다시 불러오지 않는다`() {
        val url = OfficeWeb.embedUrl(base, "abcd1234", key)!!
        assertFalse(OfficeWeb.shouldLoad(url, url))
        assertTrue(OfficeWeb.shouldLoad("", url))
        assertTrue(OfficeWeb.shouldLoad("https://old.example/office?room=abcd1234&embed=1", url))
        assertFalse(OfficeWeb.shouldLoad(url, ""))
    }

    @Test
    fun `카드 WebView는 같은 origin만 머물고 위험한 스킴은 열지 않는다`() {
        val b = OfficeWeb.embedUrl(base, "abcd1234", key)!!
        assertTrue(OfficeWeb.sameSite("https://168-110-12-217.sslip.io/office?room=abcd1234&embed=1", base))
        assertTrue(OfficeWeb.sameSite("https://168-110-12-217.sslip.io:443/api/rooms/abcd1234/office", base))
        assertFalse(OfficeWeb.sameSite("https://evil.example/", base))
        assertFalse(OfficeWeb.sameSite("https://168-110-12-217.sslip.io.evil.example/", base))
        assertFalse(OfficeWeb.sameSite("http://168-110-12-217.sslip.io/office", base))
        assertFalse(OfficeWeb.sameSite("https://sub.168-110-12-217.sslip.io/office", base))

        assertTrue(OfficeWeb.blockedScheme("javascript:alert(1)"))
        assertTrue(OfficeWeb.blockedScheme("file:///sdcard/a.html"))
        assertTrue(OfficeWeb.blockedScheme("data:text/html,hi"))
        assertTrue(OfficeWeb.blockedScheme("content://x"))
        assertTrue(OfficeWeb.blockedScheme("intent://x"))
        assertTrue(OfficeWeb.blockedScheme("about:blank"))
        assertFalse(OfficeWeb.blockedScheme(b))
    }

    @Test
    fun `origin은 기본 포트를 줄이고 호스트를 소문자로 맞춘다`() {
        assertEquals("https://office.example.com", OfficeWeb.originOf("https://OFFICE.example.com:443/office"))
        assertEquals("https://office.example.com:8443", OfficeWeb.originOf("https://office.example.com:8443/office"))
        assertNull(OfficeWeb.originOf("javascript:alert(1)"))
        assertNull(OfficeWeb.originOf(""))
    }

    // ---- v5.0.11: 펼친 화면에서 AI 오피스가 잘리지 않게 폭에 맞춰 높이를 정한다 ----

    /** 임베드 장면(1000:365) + 흐름도(최대 117.8dp) + 구분선 1dp 를 다 보여 줄 높이. */
    private fun neededDp(widthDp: Int): Double = widthDp * 365.0 / 1000.0 + 119.0

    @Test
    fun `임베드 장면 비율은 1000대 365다`() {
        assertEquals(0.365, OfficeWeb.SCENE_RATIO, 0.0001)
        assertEquals(120, OfficeWeb.PIPELINE_EXTRA_DP)
        assertEquals(220, OfficeWeb.MIN_HEIGHT_DP)
        assertEquals(420, OfficeWeb.MAX_HEIGHT_DP)
    }

    @Test
    fun `접힌 폰 좁은 카드에서는 220dp 안팎으로 짧고 장면과 흐름도가 다 들어간다`() {
        // 접힌 폴드7 1열 카드 폭 ~340dp
        val h = OfficeWeb.cardHeightDp(340)
        assertEquals(245, h)
        assertTrue("좁은 카드도 흐름도까지 다 보여야 합니다: $h", h >= neededDp(340))
    }

    @Test
    fun `펼친 폴드7 넓은 카드에서는 높이가 폭을 따라 커져 208dp 의 옛 잘림이 없다`() {
        // 펼침+사이드바 1열(제보 화면): 카드 폭 ~490dp — 옛 208dp 에서는 장면만 179dp 로 차 흐름도가 잘렸다
        val sidebar = OfficeWeb.cardHeightDp(490)
        assertEquals(299, sidebar)
        assertTrue("펼친 카드 높이는 208dp 보다 커야 합니다: $sidebar", sidebar > 208)
        assertTrue("펼친 카드에서 장면+흐름도가 다 들어가야 합니다: $sidebar >= ${neededDp(490)}", sidebar >= neededDp(490))

        // 펼침 1열(사이드바 없음): 카드 폭 ~690dp
        val full = OfficeWeb.cardHeightDp(690)
        assertEquals(372, full)
        assertTrue("펼침 1열 카드에서 장면+흐름도가 다 들어가야 합니다: $full >= ${neededDp(690)}", full >= neededDp(690))
    }

    @Test
    fun `2열과 3열 카드 폭에서도 장면과 흐름도가 다 들어간다`() {
        // 펼친 폴드7 2열: 한 카드 ~300dp
        val two = OfficeWeb.cardHeightDp(300)
        assertEquals(230, two)
        assertTrue(two >= neededDp(300))

        // 태블릿 3열: 한 카드 ~230dp — 장면은 작아 최소 높이 220dp
        val three = OfficeWeb.cardHeightDp(230)
        assertEquals(220, three)
        assertTrue(three >= neededDp(230))

        // 3열 넓은 태블릿 카드 ~360dp
        val wide3 = OfficeWeb.cardHeightDp(360)
        assertEquals(252, wide3)
        assertTrue(wide3 >= neededDp(360))
    }

    @Test
    fun `높이는 최소 220dp 와 최대 420dp 사이로 자른다`() {
        assertEquals(220, OfficeWeb.cardHeightDp(100))
        assertEquals(220, OfficeWeb.cardHeightDp(230))
        assertEquals(220, OfficeWeb.cardHeightDp(0))
        assertEquals(220, OfficeWeb.cardHeightDp(-50))
        assertEquals(420, OfficeWeb.cardHeightDp(830))
        assertEquals(420, OfficeWeb.cardHeightDp(2000))
    }

    @Test
    fun `폭 240dp 부터 820dp 까지 어느 폭에서도 잘리지 않는다`() {
        var w = 240
        while (w <= 820) {
            val h = OfficeWeb.cardHeightDp(w)
            assertTrue("폭 ${w}dp: 높이 $h 가 필요한 ${neededDp(w)} 보다 작습니다", h >= neededDp(w))
            assertTrue("폭 ${w}dp: 높이 $h 가 220~420 밖입니다", h in 220..420)
            w += 10
        }
    }
}
