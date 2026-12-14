package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/**
 * GEMS 응답 해석 테스트 (v4.6.0).
 *
 * 서버 계약(`gems-quant` `mobile_gateway/`)의 모양을 그대로 넣고, 앱이 **값을 만들지
 * 않는지**(없으면 null/`--`), 사유를 잃지 않는지, 3인 합의에서 태콩 칸이 '대기'로
 * 남는지를 확인한다. 안드로이드 기기 없이 JVM 에서 돈다.
 */
class GemsJsonTest {

    private val capital = """
        {
          "broker_cash": {"value": 720000, "status": "OK", "source": "db#cash", "as_of": "2026-12-14T23:59:00Z", "reason": null},
          "broker_buying_power": {"value": 700000, "status": "OK"},
          "account_cap_krw": {"value": 1000000, "status": "SEMANTICS_UNVERIFIED",
             "reason": "ACTIVATION_PAYLOAD_NOT_SIGNATURE_VERIFIED_BY_GATEWAY"},
          "invested_krw": {"value": 210000, "status": "OK", "reason": null},
          "reserved_order_krw": {"value": 30000, "status": "OK", "reason": null},
          "available_krw": {"value": 760000, "status": "OK", "reason": null},
          "realized_pnl_today": {"value": -3500, "status": "OK", "reason": null},
          "realized_pnl_cumulative": {"value": 12500, "status": "OK", "reason": null},
          "cost_contract_status": "VERIFIED",
          "meta": {"status": "OK", "source_as_of": "2026-12-14T23:59:00Z",
                   "reasons": ["READ_ONLY"], "age_seconds": 95.0}
        }
    """.trimIndent()

    private val units = """
        {
          "status": "OK",
          "source_as_of": "2026-12-14T23:55:00Z",
          "units": [
            {"unit_id": "1호", "strategy_name": "256", "status": "ACTIVE",
             "last_decision": "SHADOW_READY", "last_decision_at": "2026-12-14T23:50:00Z",
             "block_reasons": [], "open_orders_count": 1, "filled_qty_today": 10,
             "realized_pnl_today": 0, "open_position_qty": 10},
            {"unit_id": "3호", "strategy_name": "눌림목", "status": "BLOCKED",
             "last_decision": "매수 가능 현금 없음", "block_reasons": ["R3_NO_AVAILABLE_CASH"],
             "open_orders_count": 0, "filled_qty_today": null, "realized_pnl_today": null,
             "open_position_qty": 0},
            {"unit_id": "공동", "strategy_name": "공동·미분류", "status": "IDLE"}
          ],
          "meta": {"status": "OK", "reasons": ["R3_STRATEGY_UNAVAILABLE"],
                   "semantics": {"status": "GATEWAY_DERIVED", "derived": true}}
        }
    """.trimIndent()

    private val positions = """
        {"items": [
          {"symbol": "005930", "name": "삼성전자", "quantity": {"value": 3, "status": "OK"},
           "average_price": {"value": 70000, "status": "OK"},
           "current_price": {"value": 71000, "status": "OK"},
           "market_value": {"value": 213000, "status": "OK"},
           "unrealized_pnl": {"value": 3000, "status": "OK"}},
          {"symbol": "000660", "quantity": {"value": 1, "status": "OK"}}
        ], "holdings_status": "REPORTED",
         "meta": {"status": "OK", "reasons": []}}
    """.trimIndent()

    @Test
    fun `기본 주소는 tailscale 이고 슬래시를 지운다`() {
        assertEquals(GemsJson.GEMS_BASE_DEFAULT, GemsJson.normalizeBase(""))
        assertEquals(GemsJson.GEMS_BASE_DEFAULT, GemsJson.normalizeBase(null))
        assertEquals(
            "https://desktop-pe7idh0.taild4f623.ts.net",
            GemsJson.normalizeBase("  https://desktop-pe7idh0.taild4f623.ts.net/  ")
        )
    }

    @Test
    fun `https 만 허용하고 loopback http 만 예외다`() {
        assertEquals("http://127.0.0.1:8787", GemsJson.normalizeBase("http://127.0.0.1:8787"))
        assertEquals("http://localhost:8787", GemsJson.normalizeBase("http://localhost:8787"))
        assertNull(GemsJson.normalizeBase("http://gems.example.com"))
        assertNull(GemsJson.normalizeBase("desktop-pe7idh0.taild4f623.ts.net"))
        assertNull(GemsJson.normalizeBase("https://"))
        assertNull(GemsJson.normalizeBase("ftp://127.0.0.1"))
    }

    @Test
    fun `자금은 서버 값을 그대로 읽고 한도 미검증 표시를 남긴다`() {
        val fund = GemsJson.funding(capital)!!
        assertEquals("OK", fund.status)
        assertEquals(1_000_000L, fund.capKrw)
        assertEquals(210_000L, fund.investedKrw)
        assertEquals(30_000L, fund.reservedKrw)
        assertEquals(760_000L, fund.availableKrw)
        assertEquals(-3_500L, fund.realizedToday)
        assertEquals(12_500L, fund.realizedCumulative)
        assertEquals(720_000L, fund.brokerCash)
        assertEquals("VERIFIED", fund.costContract)
        assertTrue(fund.capUnverified)
        assertEquals("2026-12-14T23:59:00Z", fund.asOf)
        assertEquals(95L, GemsJson.metaAge(capital))
    }

    @Test
    fun `자금 값이 없으면 0 이 아니라 null 이다`() {
        val fund = GemsJson.funding(
            """{"account_cap_krw": {"value": null, "status": "UNAVAILABLE",
                 "reason": "CAPITAL_CAP_UNAVAILABLE"},
                "realized_pnl_today": {"value": null, "status": "UNAVAILABLE",
                 "reason": "FILL_COST_UNVERIFIED"},
                "meta": {"status": "UNAVAILABLE", "reasons": ["R3_EXECUTION_LEDGER_UNAVAILABLE"]}}"""
        )!!
        assertNull(fund.capKrw)
        assertNull(fund.realizedToday)
        assertEquals("UNAVAILABLE", fund.status)
        assertTrue(fund.reasons.contains("R3_EXECUTION_LEDGER_UNAVAILABLE"))
        assertEquals("FILL_COST_UNVERIFIED", fund.availableReason)
        assertEquals("--", GemsJson.won(fund.capKrw))
    }

    @Test
    fun `금액·수량 표기는 음수와 null 을 구분한다`() {
        assertEquals("--", GemsJson.won(null))
        assertEquals("1,000,000원", GemsJson.won(1_000_000))
        assertEquals("-3,500원", GemsJson.won(-3_500))
        assertEquals("+12,500원", GemsJson.signedWon(12_500))
        assertEquals("-3,500원", GemsJson.signedWon(-3_500))
        assertEquals("0원", GemsJson.signedWon(0))
        assertEquals("--", GemsJson.signedWon(null))
        assertEquals("10주", GemsJson.qty(10))
        assertEquals("--", GemsJson.qty(null))
        assertEquals("0", GemsJson.group(0))
        assertEquals("123,456,789", GemsJson.group(123_456_789))
    }

    @Test
    fun `호기는 상태·판단·차단 사유·숫자를 함께 읽는다`() {
        val parsed = GemsJson.units(units)
        assertEquals("OK", parsed.status)
        assertEquals("GATEWAY_DERIVED", parsed.semantics)
        assertEquals(3, parsed.items.size)
        val first = parsed.items[0]
        assertEquals("1호", first.unitId)
        assertEquals("256", first.strategyName)
        assertEquals("ACTIVE", first.status)
        assertEquals(1L, first.openOrders)
        assertEquals(10L, first.filledQtyToday)
        val third = parsed.items[1]
        assertEquals("BLOCKED", third.status)
        assertEquals(listOf("R3_NO_AVAILABLE_CASH"), third.blockReasons)
        assertEquals("매수 가능 현금 없음", third.lastDecision)
        assertNull(third.filledQtyToday)
        assertEquals("공동·미분류", parsed.items[2].strategyName)
    }

    @Test
    fun `호기 응답이 비면 0 이나 IDLE 로 채우지 않는다`() {
        val parsed = GemsJson.units(
            """{"status": "UNAVAILABLE", "units": [], "meta": {"status": "UNAVAILABLE",
                 "reasons": ["R3_EXECUTION_UNAVAILABLE"]}}"""
        )
        assertTrue(parsed.items.isEmpty())
        assertEquals("UNAVAILABLE", parsed.status)
        assertTrue(parsed.reasons.contains("R3_EXECUTION_UNAVAILABLE"))
    }

    @Test
    fun `보유 포지션은 이름이 없어도 종목코드로 남는다`() {
        val parsed = GemsJson.positions(positions)
        assertEquals(2, parsed.items.size)
        assertEquals("삼성전자", parsed.items[0].name)
        assertEquals(3L, parsed.items[0].quantity)
        assertEquals(3_000L, parsed.items[0].unrealizedPnl)
        assertNull(parsed.items[1].name)
        assertEquals("000660", parsed.items[1].symbol)
        assertNull(parsed.items[1].averagePrice)
    }

    @Test
    fun `후보는 검색기 이름을 중복 없이 모은다`() {
        val parsed = GemsJson.candidates(
            """{"items": [
                 {"id": "life-1", "symbol": "005930", "name": "삼성전자", "lane": "TECH_ONLY",
                  "sources": ["TECH"], "matched_searchers": ["dante_pullback"],
                  "searcher": "dante_pullback", "signal_status": "TRUE",
                  "observed_at": "2026-12-14T23:40:00Z", "period": "CURRENT", "active": true},
                 {"symbol": "000660", "searcher": "dante_ma_strike"}
               ], "meta": {"status": "OK", "reasons": ["MODE_NOTE"]}}"""
        )
        assertEquals(2, parsed.items.size)
        assertEquals(listOf("dante_pullback"), parsed.items[0].searchers)
        assertEquals("TECH_ONLY", parsed.items[0].lane)
        assertEquals("TRUE", parsed.items[0].signalStatus)
        assertEquals(true, parsed.items[0].active)
        assertEquals(listOf("dante_ma_strike"), parsed.items[1].searchers)
        assertNull(parsed.items[1].id)
    }

    @Test
    fun `뉴스는 제한 개수만, 전체 건수는 따로 남긴다`() {
        val rows = (1..25).joinToString(",") {
            """{"id": "n$it", "title": "뉴스 $it", "source_name": "연합",
                "published_at": "2026-12-14T2${it % 10}:00:00Z", "category": "GENERAL"}"""
        }
        val parsed = GemsJson.news(
            """{"items": [$rows], "meta": {"status": "OK", "reasons": [], "total_items": 25}}""",
            limit = 12
        )
        assertEquals(12, parsed.items.size)
        assertEquals(25, parsed.total)
        assertEquals("뉴스 1", parsed.items[0].title)
    }

    @Test
    fun `주문과 체결은 원장 상태와 사유를 함께 남긴다`() {
        val orders = """
            {"internal_orders": [
               {"display_id": "R3:c-1", "symbol": "005930", "name": "삼성전자", "side": "BUY",
                "quantity": 3, "price": 70000, "filled_quantity": 0, "avg_fill_price": null,
                "status": "ACCEPTED", "created_at": "2026-12-14T01:00:00Z"}
             ],
             "internal_orders_meta": {"status": "OK", "total_orders": 1,
                "sources": ["R3_EXECUTION_LEDGER"], "reason": null}}
        """.trimIndent()
        val parsed = GemsJson.orders(orders)
        assertEquals(1, parsed.size)
        assertEquals("R3:c-1", parsed[0].id)
        assertEquals(3L, parsed[0].quantity)
        assertNull(parsed[0].avgFillPrice)
        assertEquals("OK", GemsJson.ledgerStatus(orders, "internal_orders_meta"))
        assertTrue(GemsJson.ledgerReasons(orders, "internal_orders_meta").isEmpty())

        val fills = """
            {"internal_fills": [
               {"symbol": "005930", "name": "삼성전자", "side": "BUY", "quantity": 3,
                "price": 70100, "filled_at": "2026-12-14T01:05:00Z"}
             ], "internal_fills_meta": {"status": "UNAVAILABLE",
                "reason": "NO_FILL_SOURCE_AVAILABLE"}}
        """.trimIndent()
        val parsedFills = GemsJson.fills(fills)
        assertEquals(1, parsedFills.size)
        assertEquals(70_100L, parsedFills[0].price)
        assertEquals("UNAVAILABLE", GemsJson.ledgerStatus(fills, "internal_fills_meta"))
        assertTrue(GemsJson.ledgerReasons(fills, "internal_fills_meta").contains("NO_FILL_SOURCE_AVAILABLE"))
    }

    @Test
    fun `긴급정지의 null 은 '안 걸림'이 아니라 '모른다'다`() {
        val unknown = GemsJson.stop(
            """{"registered": false, "mode": "UNREGISTERED", "halt_latched": null,
                "latched_at": null, "kill_state": "UNKNOWN",
                "full_stop": {"status": "UNAVAILABLE", "reason": "FULL_STOP_RECORD_UNAVAILABLE"}}"""
        )
        assertNull(unknown.haltLatched)
        assertEquals("FULL_STOP_RECORD_UNAVAILABLE", unknown.reason)

        val latched = GemsJson.stop(
            """{"halt_latched": true, "latched_at": "2026-12-14T20:00:00Z", "kill_state": "FULL_STOP",
                "mode": "ACTUAL_REGISTERED", "registered": true, "operational_enabled": true}"""
        )
        assertEquals(true, latched.haltLatched)
        assertEquals("FULL_STOP", latched.killState)
        assertEquals("2026-12-14T20:00:00Z", latched.latchedAt)

        val broken = GemsJson.stopError("인증 실패(HTTP 401)")
        assertNull(broken.haltLatched)
        assertEquals("인증 실패(HTTP 401)", broken.error)
    }

    @Test
    fun `근거와 AI 판단은 사유 코드를 잃지 않는다`() {
        val evidence = GemsJson.evidenceLines(
            """{"bundle": {"status": "OK", "lane": "TECH_ONLY",
                 "created_at": "2026-12-14T23:00:00Z", "deterministic_eligible": false,
                 "reasons": ["RVOL_MISSING"]},
               "linked_evidence": {"news": {"status": "OK", "items": [
                 {"title": "삼성전자 공시", "published_at": "2026-12-14T22:00:00Z"}]}},
               "meta": {"status": "OK", "reasons": []}}"""
        ).joinToString("\n")
        assertTrue(evidence.contains("근거 묶음: OK"))
        assertTrue(evidence.contains("TECH_ONLY"))
        assertTrue(evidence.contains("RVOL_MISSING"))
        assertTrue(evidence.contains("삼성전자 공시"))

        val ai = GemsJson.aiLines(
            """{"symbol": "005930",
                "gemini": {"status": "OK", "decision": {"verdict": "BUY", "confidence": 72,
                           "thesis_status": "INTACT", "reason_codes": ["T1_PASS"]}},
                "gpt": {"status": "NOT_RUN", "decision": null, "reason": "NO_PROVIDER_RESULT"},
                "meta": {"status": "OK", "reasons": []}}"""
        ).joinToString("\n")
        assertTrue(ai.contains("Gemini: BUY · 확신 72"))
        assertTrue(ai.contains("T1_PASS"))
        assertTrue(ai.contains("GPT: NOT_RUN · NO_PROVIDER_RESULT"))
    }

    @Test
    fun `링콩으로 넘기는 글에는 종목·검색기·호기·자금과 주문 금지가 들어간다`() {
        val candidate = GemsJson.candidates(
            """{"items": [{"id": "life-1", "symbol": "005930", "name": "삼성전자",
                "lane": "TECH_ONLY", "sources": ["TECH"], "matched_searchers": ["눌림목"],
                "signal_status": "TRUE", "observed_at": "2026-12-14T23:40:00Z"}],
                "meta": {"status": "OK"}}"""
        ).items[0]
        val parsedUnits = GemsJson.units(units)
        val fund = GemsJson.funding(capital)
        val brief = GemsJson.briefCandidate(candidate, parsedUnits, fund)
        assertTrue(brief.contains("삼성전자 (005930)"))
        assertTrue(brief.contains("검색기: 눌림목"))
        assertTrue(brief.contains("3호 눌림목"))
        assertTrue(brief.contains("한도 1,000,000원"))
        assertTrue(brief.contains("주문은 PC에서"))
        assertFalse(brief.contains("POST"))
    }

    @Test
    fun `뉴스를 넘기는 글에는 원문 링크와 판단 요청이 들어간다`() {
        val item = GemsJson.news(
            """{"items": [{"id": "n1", "title": "삼성전자 신제품", "source_name": "연합",
                "source_url": "https://example.com/a", "published_at": "2026-12-14T09:00:00Z",
                "symbol": "005930", "category": "PORTFOLIO", "summary": "요약"}],
                "meta": {"status": "OK"}}"""
        ).items[0]
        val brief = GemsJson.briefNews(item)
        assertTrue(brief.contains("삼성전자 신제품"))
        assertTrue(brief.contains("https://example.com/a"))
        assertTrue(brief.contains("검토해 줘"))
    }

    @Test
    fun `상태는 색 갈래로만 바뀌고 모르는 값은 회색이다`() {
        assertEquals("OK", GemsJson.tone("ACTIVE"))
        assertEquals("WARN", GemsJson.tone("BLOCKED"))
        assertEquals("WARN", GemsJson.tone("SEMANTICS_UNVERIFIED"))
        assertEquals("BAD", GemsJson.tone("UNAVAILABLE"))
        assertEquals("MUTED", GemsJson.tone(null))
        assertEquals("MUTED", GemsJson.tone("WHAT"))
    }

    @Test
    fun `시각은 폰 시간대로 보여 준다`() {
        val seoul = ZoneId.of("Asia/Seoul")
        assertEquals("12-15 08:59", GemsJson.clock("2026-12-14T23:59:00Z", seoul))
        assertEquals("12-15 08:59", GemsJson.clock("2026-12-14T23:59:00+00:00", seoul))
        assertEquals("2026-12-14", GemsJson.clock("2026-12-14", seoul))
        assertNull(GemsJson.clock(null, seoul))
        assertNull(GemsJson.age(null))
        assertEquals("1분 전", GemsJson.age(95))
        assertEquals("2시간 전", GemsJson.age(7_400))
    }

    @Test
    fun `읽지 못한 응답은 예외 대신 null 로 돌아온다`() {
        assertNull(GemsJson.funding("not json"))
        assertEquals("UNKNOWN", GemsJson.positions("").status)
        assertEquals("UNKNOWN", GemsJson.candidates(null).status)
        assertTrue(GemsJson.orders("{").isEmpty())
        assertTrue(GemsJson.fills("[]").isEmpty())
    }
}
