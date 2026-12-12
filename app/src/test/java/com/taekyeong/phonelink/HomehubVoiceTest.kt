package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 웹 음성 다리(`window.LinkongVoice`)의 순수한 부분 테스트 (v4.5.0).
 *
 * 기기가 필요 없다 — [HomehubVoice]는 안드로이드 클래스를 쓰지 않는다.
 *
 *     gradle test
 *
 * 지켜야 할 것: 웹이 보낸 글을 다듬어 말할 것(빈 말·긴 말·줄바꿈), **홈허브와 같은
 * 사이트의 페이지만** 다리를 쓸 수 있을 것.
 */
class HomehubVoiceTest {

    // ------------------------------------------------------------ 말 다듬기

    @Test
    fun `줄바꿈과 연속 공백은 한 칸으로`() {
        assertEquals("거실 불 껐어요", HomehubVoice.speech("  거실 불\n\n  껐어요  "))
        assertEquals("a b", HomehubVoice.speech("a\tb"))
    }

    @Test
    fun `빈 말은 빈 문자열`() {
        assertEquals("", HomehubVoice.speech(null))
        assertEquals("", HomehubVoice.speech(""))
        assertEquals("", HomehubVoice.speech("   \n  "))
    }

    @Test
    fun `너무 긴 말은 자른다`() {
        val long = "가".repeat(HomehubVoice.MAX_TEXT + 40)
        val said = HomehubVoice.speech(long)
        assertTrue(said.length <= HomehubVoice.MAX_TEXT)
        assertTrue(said.endsWith("…"))
    }

    @Test
    fun `명령은 빈 말이면 null`() {
        assertEquals("불 꺼", HomehubVoice.command(" 불 꺼 "))
        assertNull(HomehubVoice.command(null))
        assertNull(HomehubVoice.command("  "))
    }

    // ------------------------------------------------------------ 사이트 경계

    private val base = "https://home.168-110-12-217.sslip.io"

    @Test
    fun `홈허브와 같은 사이트만 다리를 쓴다`() {
        assertTrue(HomehubVoice.trusted("$base/", base))
        assertTrue(HomehubVoice.trusted("$base/app/frame?room=1", base))
        assertTrue(HomehubVoice.trusted("https://nor.home.168-110-12-217.sslip.io/x", base))
    }

    @Test
    fun `다른 사이트와 빈 주소는 다리를 못 쓴다`() {
        assertFalse(HomehubVoice.trusted("https://evil.example.com/", base))
        assertFalse(HomehubVoice.trusted("https://home.168-110-12-217.sslip.io.evil.com/", base))
        assertFalse(HomehubVoice.trusted("http://home.168-110-12-217.sslip.io/", base))
        assertFalse(HomehubVoice.trusted("file:///sdcard/x.html", base))
        assertFalse(HomehubVoice.trusted("javascript:alert(1)", base))
        assertFalse(HomehubVoice.trusted(null, base))
        assertFalse(HomehubVoice.trusted("  ", base))
    }

    // ------------------------------------------------------------ 페이지에 남기는 이름표

    @Test
    fun `이름표는 다리 이름과 버전을 알린다`() {
        val js = HomehubVoice.announceScript()
        assertTrue(js.contains("window.LinkongVoiceInfo"))
        assertTrue(js.contains("'${HomehubVoice.NAME}'"))
        assertTrue(js.contains("'${HomehubVoice.VERSION}'"))
        assertTrue(js.contains("linkongvoice"))
    }

    @Test
    fun `이름표에 넣는 버전은 글자만 남긴다`() {
        // 스크립트에 그대로 꽂히는 값이라 따옴표·세미콜론·괄호가 들어오면 안 된다.
        val js = HomehubVoice.announceScript("4.5.0';alert(1);//")
        assertFalse(js.contains("';"))
        assertFalse(js.contains("alert("))
        assertTrue(js.contains("'4.5.0alert1'"))
    }

    @Test
    fun `다리 이름과 버전이 이 빌드와 같다`() {
        assertEquals("LinkongVoice", HomehubVoice.NAME)
        assertEquals("4.5.0", HomehubVoice.VERSION)
    }
}
