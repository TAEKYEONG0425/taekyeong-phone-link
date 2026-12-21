package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BudgetSettingsTest {

    @Test
    fun `주소는 스킴을 붙이고 끝 슬래시를 정리한다`() {
        assertEquals("http://192.168.0.10:3000", BudgetWeb.normalize("192.168.0.10:3000"))
        assertEquals("http://192.168.0.10:3000", BudgetWeb.normalize("  http://192.168.0.10:3000/  "))
        assertEquals("https://budget.example.com", BudgetWeb.normalize("https://budget.example.com/"))
    }

    @Test
    fun `전체 API 주소를 붙여 넣어도 서버 주소로 줄인다`() {
        assertEquals(
            "http://192.168.0.10:3000",
            BudgetWeb.normalize("http://192.168.0.10:3000/api/ingest/notification"),
        )
        assertEquals(
            "http://192.168.0.10:3000",
            BudgetWeb.normalize("http://192.168.0.10:3000/api/health"),
        )
    }

    @Test
    fun `빈 값과 잘못된 주소는 거른다`() {
        assertFalse(BudgetWeb.isValidUrl(""))
        assertFalse(BudgetWeb.isValidUrl("   "))
        assertFalse(BudgetWeb.isValidUrl("ftp://example.com"))
        assertTrue(BudgetWeb.isValidUrl("192.168.0.10:3000"))
        assertTrue(BudgetWeb.isValidUrl("http://taeri.local:3000"))
        assertTrue(BudgetWeb.isValidUrl(BudgetWeb.DEFAULT_BASE))
    }

    @Test
    fun `저장하면 그대로 다시 읽힌다`() {
        val store = BudgetMemoryStore()
        BudgetSettings(serverUrl = "192.168.0.10:3000/", token = " tok_taeri ", owner = "규리").save(store)

        val loaded = BudgetSettings.load(store)

        assertEquals("http://192.168.0.10:3000", loaded.serverUrl)
        assertEquals("tok_taeri", loaded.token)
        assertEquals("규리", loaded.owner)
    }

    @Test
    fun `저장값이 없으면 기본 서버 주소를 쓴다`() {
        val loaded = BudgetSettings.load(BudgetMemoryStore())
        assertEquals("https://budget.168-110-12-217.sslip.io", loaded.serverUrl)
        assertEquals(BudgetWeb.DEFAULT_BASE, loaded.baseUrl)
        assertEquals("", loaded.token)
        assertEquals("태경", loaded.owner)
        assertTrue(loaded.isConfigured)
    }

    @Test
    fun `소유자가 이상하면 태경으로 돌아온다`() {
        val store = BudgetMemoryStore()
        store.putString(BudgetSettings.KEY_OWNER, "손님")

        assertEquals("태경", BudgetSettings.load(store).owner)
    }

    @Test
    fun `전송 주소는 서버 주소에서 만든다`() {
        val settings = BudgetSettings(serverUrl = "http://192.168.0.10:3000")
        assertEquals("http://192.168.0.10:3000/api/ingest/notification", settings.ingestEndpoint())
        assertEquals("http://192.168.0.10:3000/api/health", settings.healthEndpoint())
    }

    @Test
    fun `토큰은 키 접두사 budget 아래 따로 저장된다`() {
        val store = BudgetMemoryStore()
        BudgetSettings(token = "tok_taeri_2026").save(store)
        assertEquals("tok_taeri_2026", store.getString("budget_token", ""))
        assertEquals("tok_taeri_2026", BudgetSettings.load(store).token)
    }
}
