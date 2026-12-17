package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 부분 전송 병합 테스트 (v4.9.0).
 *
 * 집 PC·오라클이 일부 섹션만 보내도 앱이 직전 값을 지우지 않는지, 그리고 **명시된 null** 은
 * '확인 불가'라서 지난 값으로 덮지 않는지 확인한다. 안드로이드 없이 JVM 에서 돈다.
 */
class GemsMergeTest {

    private fun relay(body: String): GemsJson.Relay =
        GemsJson.relay(body.trimIndent()) ?: error("relay 를 읽지 못했습니다")

    private fun sectionOf(relay: GemsJson.Relay, name: String): String? = relay.section(name)

    private val full = """
        {"ok": true, "relayVersion": "25", "updatedAt": "2026-12-17T03:13:00+09:00",
         "source": {"gems": "GEMS", "mode": "READ_ONLY"},
         "sections": {
           "system": {"system": {"runner": "OFF", "live": false, "usage": {"calls": 126},
                      "funnel": {"scanned": 2879, "shortlist": 3}},
                      "capital": {"funded_krw": 1000000, "buying_power": 700000},
                      "units": [{"no": 1, "name": "256"}]},
           "account": {"account": {"alias": "GEMS", "reconciled": true},
                       "orders": [{"symbol": "004540"}], "fills": [], "positions": []},
           "performance": {"summary": {"net_realized": 12500}, "by_day": []},
           "news": {"articles": [{"title": "기사"}]}
         },
         "meta": {"sections": {"system": {"updatedAt": "2026-12-17T03:13:00+09:00"},
                              "account": {"updatedAt": "2026-12-17T03:12:00+09:00"}}}}
    """

    @Test
    fun `보내지 않은 섹션은 직전 값을 그대로 쓴다`() {
        val previous = relay(full)
        // 집 PC 가 이번엔 performance·news 를 올리지 않았다.
        val next = relay(
            """
            {"ok": true, "sections": {"system": {"system": {"runner": "ACTIVE"}}}}
            """
        )
        val merged = GemsMerge.relay(previous, next)
        assertNotNull(sectionOf(merged, "performance"))
        assertNotNull(sectionOf(merged, "news"))
        assertTrue(merged.carriedSection("performance"))
        assertTrue(merged.carriedSection("news"))
        assertTrue(merged.carriedSection("account"))
        // system 은 이번 응답에 있으므로 carried 가 아니다.
        assertFalse(merged.carriedSection("system"))
        assertEquals(listOf("performance", "news", "account").sorted(), merged.carried.sorted())
    }

    @Test
    fun `system 안의 자금과 호기는 이번 응답에 없으면 남는다`() {
        val previous = relay(full)
        val next = relay(
            """
            {"ok": true, "sections": {"system": {"system": {"runner": "ACTIVE", "live": true}}}}}
            """
        )
        val merged = GemsMerge.relay(previous, next)
        val body = org.json.JSONObject(sectionOf(merged, "system")!!)
        assertEquals(1_000_000L, body.getJSONObject("capital").optLong("funded_krw"))
        assertTrue(body.has("units"))
        // 이번 응답의 system.system 은 그대로 우선한다.
        assertEquals("ACTIVE", body.getJSONObject("system").optString("runner"))
        // 직전 system.system 안의 usage·funnel 도 남는다(오라클 2단계 병합과 같은 결과).
        assertEquals(126L, body.getJSONObject("system").getJSONObject("usage").optLong("calls"))
        assertEquals(2879L, body.getJSONObject("system").getJSONObject("funnel").optLong("scanned"))
    }

    @Test
    fun `명시된 null 은 지난 값으로 덮지 않는다`() {
        val previous = relay(full)
        val next = relay(
            """
            {"ok": true, "sections": {"system": {"capital": {"funded_krw": null, "buying_power": 650000}}}}}
            """
        )
        val merged = GemsMerge.relay(previous, next)
        val body = sectionOf(merged, "system")!!
        // 대조 전에는 PC 가 null 을 보낸다 — 이걸 지난 1,000,000 으로 되살리면 거짓 금액이 된다.
        assertTrue(body.contains("\"funded_krw\":null"))
        assertTrue(body.contains("\"buying_power\":650000"))
    }

    @Test
    fun `account 의 빈 배열은 그대로 둔다`() {
        val previous = relay(full)
        val next = relay("""{"ok": true, "sections": {"account": {"account": {"alias": "GEMS"}, "fills": []}}}""")
        val merged = GemsMerge.relay(previous, next)
        val data = org.json.JSONObject(sectionOf(merged, "account")!!)
        // fills: [] 는 '체결 없음'이라는 뜻이다 — 지난 체결로 되살리지 않는다.
        assertEquals(0, data.getJSONArray("fills").length())
        // orders 키가 없으므로 직전 주문은 남는다.
        assertEquals("004540", data.getJSONArray("orders").getJSONObject(0).optString("symbol"))
    }

    @Test
    fun `판단별 가격 목록은 성과 섹션이 일부만 와도 남는다`() {
        val previous = relay(
            """
            {"ok": true, "sections": {
              "performance": {
                "summary": {"net_realized": 12500},
                "price_watch": [{"review_id": "${"a".repeat(64)}", "symbol": "035720", "phase": "PRE", "max_low": 52000, "min_high": 51000}],
                "price_followup": [{"review_id": "${"a".repeat(64)}", "symbol": "035720", "phase": "PRE", "outcome": "가격 때문에 보류"}]
              }}}
            """
        )
        // 이번 응답에는 summary 만 있고 판단별 목록은 없다.
        val next = relay(
            """
            {"ok": true, "sections": {"performance": {"summary": {"net_realized": 13000}}}}
            """
        )
        val merged = GemsMerge.relay(previous, next)
        val body = org.json.JSONObject(sectionOf(merged, "performance")!!)
        assertEquals(13000L, body.getJSONObject("summary").optLong("net_realized"))
        assertEquals(1, body.getJSONArray("price_watch").length())
        assertEquals(1, body.getJSONArray("price_followup").length())
        assertTrue(merged.carriedFields.contains("performance.price_watch"))
        assertTrue(merged.carriedFields.contains("performance.price_followup"))
        // 화면 해석기까지 이어진다.
        val data = GemsDeskData(merged)
        assertEquals(1, data.priceWatch!!.size)
        assertEquals("035720", data.priceWatch!!.first().review.symbol)
    }

    @Test
    fun `빈 판단 목록은 0건으로 둔다`() {
        val previous = relay(
            """
            {"ok": true, "sections": {"performance": {"price_watch": [{"symbol": "035720", "phase": "PRE"}]}}}
            """
        )
        val next = relay("""{"ok": true, "sections": {"performance": {"price_watch": []}}}""")
        val merged = GemsMerge.relay(previous, next)
        val body = org.json.JSONObject(sectionOf(merged, "performance")!!)
        // [] 는 '보류 없음'이라는 서버 결과다 — 지난 목록으로 되살리지 않는다.
        assertEquals(0, body.getJSONArray("price_watch").length())
        assertFalse(merged.carriedFields.contains("performance.price_watch"))
    }

    @Test
    fun `진입 목록이 null 로 와도 직전 값을 이전 수신으로 남긴다`() {
        val previous = relay(
            """
            {"ok": true, "sections": {"system": {"system": {
              "buy_progress_at": "2026-12-18T01:00:00+09:00",
              "buy_progress": [{"review_id": "${"b".repeat(64)}", "symbol": "005930", "phase": "PRE", "entry_allowed": true}]
            }}}}
            """
        )
        val next = relay(
            """
            {"ok": true, "sections": {"system": {"system": {"runner": "ACTIVE", "buy_progress": null, "buy_progress_at": null}}}}
            """
        )
        val merged = GemsMerge.relay(previous, next)
        val body = org.json.JSONObject(sectionOf(merged, "system")!!).getJSONObject("system")
        assertEquals(1, body.getJSONArray("buy_progress").length())
        assertEquals("2026-12-18T01:00:00+09:00", body.optString("buy_progress_at"))
        assertTrue(merged.carriedFields.contains("system.buy_progress"))
        assertTrue(merged.carriedFields.contains("system.buy_progress_at"))
        val data = GemsDeskData(merged)
        assertEquals(1, data.progress.rows!!.size)
        assertTrue(data.carriedField("system.buy_progress"))
    }

    @Test
    fun `처음 받는 스냅샷은 그대로 쓴다`() {
        val next = relay(full)
        val merged = GemsMerge.relay(null, next)
        assertEquals(next.sections.keys, merged.sections.keys)
        assertTrue(merged.carried.isEmpty())
    }

    @Test
    fun `캐시로 저장한 본문을 다시 읽어 같은 섹션을 얻는다`() {
        val merged = GemsMerge.relay(relay(full), relay("""{"ok": true, "sections": {"news": {"articles": []}}}"""))
        val encoded = GemsMerge.encode(merged)
        val again = GemsJson.relay(encoded)
        assertNotNull(again)
        assertEquals(merged.sections.keys.sorted(), again!!.sections.keys.sorted())
        assertTrue(org.json.JSONObject(again.section("system")!!).getJSONObject("capital").has("funded_krw"))
        assertEquals("2026-12-17T03:13:00+09:00", again.at("system"))
    }
}
