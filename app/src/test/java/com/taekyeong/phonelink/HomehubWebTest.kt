package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 홈허브 WebView의 주소 가드 테스트 (v4.4.0).
 *
 * 이 WebView는 홈허브 로그인 쿠키를 들고 있다. 그래서 **https만**, **같은
 * 호스트(와 하위 도메인)만** 이 화면에 머물러야 하고, `javascript:`·`file:`·
 * `data:`는 열지 않아야 한다. 기기 없이 [HomehubWeb]만 부른다.
 */
class HomehubWebTest {

    private val base = "https://home.168-110-12-217.sslip.io"

    // ------------------------------------------------------------ 주소 다듬기

    @Test
    fun `스킴이 없으면 https를 붙인다`() {
        assertEquals(base, HomehubWeb.normalize(" home.168-110-12-217.sslip.io/ "))
    }

    @Test
    fun `끝의 슬래시는 지운다`() {
        assertEquals(base, HomehubWeb.normalize("https://home.168-110-12-217.sslip.io/"))
    }

    @Test
    fun `빈 값은 빈 값`() {
        assertEquals("", HomehubWeb.normalize("  "))
        assertNull(HomehubWeb.problem(""))
    }

    @Test
    fun `http 주소는 몰래 바꾸지 않고 이유를 알려 준다`() {
        val problem = HomehubWeb.problem("http://home.168-110-12-217.sslip.io")
        assertTrue(problem != null && problem.contains("https"))
    }

    @Test
    fun `호스트가 없는 주소는 거절`() {
        assertTrue(HomehubWeb.problem("https://") != null)
    }

    // --------------------------------------------------------------- 호스트

    @Test
    fun `https 호스트를 읽는다`() {
        assertEquals("home.168-110-12-217.sslip.io", HomehubWeb.hostOf("$base/rooms?x=1#top"))
        assertEquals("home.example.com", HomehubWeb.hostOf("https://user:pw@home.example.com:8443/path"))
    }

    @Test
    fun `http와 다른 스킴은 호스트가 없다`() {
        assertNull(HomehubWeb.hostOf("http://home.example.com"))
        assertNull(HomehubWeb.hostOf("javascript:alert(1)"))
        assertNull(HomehubWeb.hostOf("file:///sdcard/secret.txt"))
        assertNull(HomehubWeb.hostOf("data:text/html,<h1>x</h1>"))
    }

    // ---------------------------------------------------------------- 같은 곳

    @Test
    fun `같은 호스트는 WebView 안에`() {
        assertTrue(HomehubWeb.sameSite("$base/light/1", base))
        assertTrue(HomehubWeb.sameSite(base, base))
    }

    @Test
    fun `하위 도메인도 같은 곳`() {
        assertTrue(HomehubWeb.sameSite("https://living.home.168-110-12-217.sslip.io/", base))
    }

    @Test
    fun `다른 사이트는 같은 곳이 아니다`() {
        assertFalse(HomehubWeb.sameSite("https://example.com/", base))
        assertFalse(HomehubWeb.sameSite("https://168-110-12-217.sslip.io/", base))
        assertFalse(HomehubWeb.sameSite("https://evil-home.168-110-12-217.sslip.io.evil.com/", base))
    }

    @Test
    fun `http는 같은 곳일 수 없다`() {
        assertFalse(HomehubWeb.sameSite("http://home.168-110-12-217.sslip.io/", base))
    }

    // ------------------------------------------------------------ 위험한 스킴

    @Test
    fun `위험한 스킴은 열지 않는다`() {
        assertTrue(HomehubWeb.blockedScheme("javascript:alert(1)"))
        assertTrue(HomehubWeb.blockedScheme("JavaScript:alert(1)"))
        assertTrue(HomehubWeb.blockedScheme("file:///data/data/com.taekyeong.phonelink/x"))
        assertTrue(HomehubWeb.blockedScheme("data:text/html,<script>"))
        assertTrue(HomehubWeb.blockedScheme("intent://scan/#Intent;scheme=zxing;end"))
        assertTrue(HomehubWeb.blockedScheme("content://media/external/images/1"))
    }

    @Test
    fun `https는 위험한 스킴이 아니다`() {
        assertFalse(HomehubWeb.blockedScheme(base))
        assertTrue(HomehubWeb.safeToOpen(base))
    }
}
