package com.taekyeong.phonelink

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BudgetWebTest {

    @Test
    fun `기본 주소는 오라클 가계부 서버다`() {
        assertEquals("https://budget.168-110-12-217.sslip.io", BudgetWeb.DEFAULT_BASE)
    }

    @Test
    fun `origin 은 기본 포트를 줄이고 호스트를 소문자로 맞춘다`() {
        assertEquals("https://budget.168-110-12-217.sslip.io", BudgetWeb.originOf("https://budget.168-110-12-217.sslip.io/api/meta"))
        assertEquals("https://budget.168-110-12-217.sslip.io", BudgetWeb.originOf("https://Budget.168-110-12-217.sslip.io:443/"))
        assertEquals("http://192.168.0.10:3000", BudgetWeb.originOf("http://192.168.0.10:3000/api/health"))
        assertNull(BudgetWeb.originOf("javascript:alert(1)"))
        assertNull(BudgetWeb.originOf("file:///etc/passwd"))
        assertNull(BudgetWeb.originOf(""))
    }

    @Test
    fun `가계부 WebView 는 같은 origin 만 머문다`() {
        val base = BudgetWeb.DEFAULT_BASE
        assertTrue(BudgetWeb.sameSite("https://budget.168-110-12-217.sslip.io/#/transactions", base))
        assertTrue(BudgetWeb.sameSite("https://budget.168-110-12-217.sslip.io/api/meta", base))
        assertFalse(BudgetWeb.sameSite("https://budget.168-110-12-217.sslip.io.evil.example/", base))
        assertFalse(BudgetWeb.sameSite("http://budget.168-110-12-217.sslip.io/", base))
        assertFalse(BudgetWeb.sameSite("https://home.168-110-12-217.sslip.io/", base))
        assertFalse(BudgetWeb.sameSite("https://example.com/", base))
    }

    @Test
    fun `위험한 스킴은 열지 않는다`() {
        assertTrue(BudgetWeb.blockedScheme("javascript:alert(1)"))
        assertTrue(BudgetWeb.blockedScheme("file:///sdcard/a.html"))
        assertTrue(BudgetWeb.blockedScheme("data:text/html,hi"))
        assertTrue(BudgetWeb.blockedScheme("content://x"))
        assertTrue(BudgetWeb.blockedScheme("intent://x"))
        assertTrue(BudgetWeb.blockedScheme("about:blank"))
        assertFalse(BudgetWeb.blockedScheme("https://budget.168-110-12-217.sslip.io/"))
        assertFalse(BudgetWeb.blockedScheme("http://192.168.0.10:3000/"))
    }

    @Test
    fun `토큰이 없으면 문서 시작 스크립트를 심지 않는다`() {
        assertEquals("", BudgetWeb.authScript(""))
        assertEquals("", BudgetWeb.authScript("   "))
    }

    @Test
    fun `토큰 스크립트는 같은 origin 의 api 요청에만 Bearer 헤더를 붙인다`() {
        val token = "tok_taeri_2026"
        val script = BudgetWeb.authScript(token)
        assertTrue(script.contains(JSONObject.quote(token)))
        assertTrue(script.contains("Authorization"))
        assertTrue(script.contains("Bearer "))
        assertTrue(script.contains("u.origin !== O"))
        assertTrue(script.contains("'/api/'"))
        assertTrue(script.contains("window.fetch"))
        assertTrue(script.contains("XMLHttpRequest.prototype"))
        // 토큰 값이 그대로 코드에 들어가되, 특수문자는 JSON 문자열로 이스케이프된다.
        val tricky = "a\"b\\c</script>"
        val escaped = BudgetWeb.authScript(tricky)
        assertTrue(escaped.contains(JSONObject.quote(tricky)))
        assertFalse(escaped.contains("\n" + tricky + "\n"))
    }

    @Test
    fun `상태 한 줄은 알림 권한과 전송 대기를 보여 준다`() {
        assertTrue(BudgetWeb.statusText(granted = true, pending = 0).contains("알림 ✓"))
        assertFalse(BudgetWeb.statusText(granted = true, pending = 0).contains("대기"))
        assertTrue(BudgetWeb.statusText(granted = false, pending = 3).contains("알림 꺼짐"))
        assertTrue(BudgetWeb.statusText(granted = false, pending = 3).contains("대기 3건"))
    }
}
