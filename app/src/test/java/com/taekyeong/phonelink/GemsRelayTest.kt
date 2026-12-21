package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 오라클 중계 스냅샷 해석 테스트 (v4.7.0).
 *
 * 응답 모양은 실제 계약(`TAEKYEONG0425/aigit` PR #25 `feat/gems-relay`)을 그대로 쓴다.
 * 여기서 확인하는 것:
 *  - `sections` 중첩 JSON 과 예전 `mobile_gateway` 의 납작한 JSON 을 **둘 다** 읽는다
 *  - `sections.system.system`·`sections.account.*` 처럼 한 겹 더 들어간 값도 연다
 *  - 없는 섹션은 0 이나 빈 목록이 아니라 `missing` 으로 남는다
 *  - `ai_scores.consensus[]` 의 참가자별 점수를 읽는다
 *  - 앱이 모르는 섹션이 와도 버리지 않는다
 */
class GemsRelayTest {

    private val relay = """
        {
          "ok": true,
          "relayVersion": "gems-relay-1",
          "updatedAt": "2026-12-14T17:18:18.225Z",
          "source": {"gems": "GEMS", "pc_time": "2026-12-15T02:18:00+09:00", "mode": "READ_ONLY"},
          "sections": {
            "system": {
              "system": {
                "status": "OK", "live_trading": false, "reservation": "없음",
                "as_of": "2026-12-15T02:10:42+09:00",
                "windows": [
                  {"name": "NXT 오전", "open": "08:00", "close": "08:50"},
                  {"name": "KRX 정규", "open": "09:00", "close": "15:30"},
                  {"name": "NXT 야간", "open": "15:40", "close": "20:00"}
                ],
                "guards": ["고가 주문 차단 후 종료", "긴급정지 즉시 전송 차단"],
                "notes": ["1~6호는 매수 후보 검색기입니다"]
              },
              "units": [
                {"unit_id": "1호", "strategy_name": "256", "status": "OK", "open_orders_count": 0,
                 "filled_qty_today": 0, "realized_pnl_today": 0, "open_position_qty": 0,
                 "last_decision": "신호 없음", "last_decision_at": "2026-12-15T02:10:00+09:00"},
                {"unit_id": "2호", "strategy_name": "밥그릇 3단계", "status": "BLOCKED",
                 "block_reasons": ["MIN_TRADE_VALUE"], "open_orders_count": 1}
              ],
              "capital": {
                "status": "OK",
                "account_cap_krw": {"value": 1000000, "status": "SEMANTICS_UNVERIFIED"},
                "invested_krw": {"value": 0},
                "reserved_order_krw": {"value": 0},
                "available_krw": {"value": 1000000},
                "realized_pnl_today": {"value": -1500},
                "realized_pnl_cumulative": {"value": 23000},
                "broker_cash": {"value": 1000000},
                "broker_buying_power": {"value": 980000},
                "meta": {"status": "OK", "source_as_of": "2026-12-15T02:09:00+09:00"}
              }
            },
            "closing_candidates": {
              "status": "OK",
              "items": [
                {"symbol": "005930", "name": "삼성전자", "searchers": ["1호", "4호"],
                 "lane": "TECH", "signal_status": "OK", "observed_at": "2026-12-14T18:00:00+09:00"}
              ]
            },
            "search_history": {
              "status": "OK",
              "items": [
                {"at": "2026-12-15T02:00:00+09:00", "searcher": "1호", "symbol": "005930",
                 "name": "삼성전자", "result": "OK", "reason": "거래대금 충족"}
              ]
            },
            "journal": {
              "status": "OK",
              "items": [
                {"at": "2026-12-12T09:30:00+09:00", "symbol": "000660", "name": "SK하이닉스",
                 "side": "BUY", "quantity": 3, "price": 185000, "pnl": 4500, "note": "눌림목"}
              ]
            },
            "searchers": {
              "status": "OK",
              "items": [
                {"id": "1호", "name": "256", "enabled": true, "candidates_today": 4},
                {"id": "3호", "name": "눌림목", "enabled": false, "candidates_today": 0}
              ]
            },
            "account": {
              "account": {"status": "OK"},
              "positions": [{"symbol": "005930", "name": "삼성전자", "quantity": {"value": 5},
                             "average_price": {"value": 71000}, "current_price": {"value": 72000},
                             "market_value": {"value": 360000}, "unrealized_pnl": {"value": 5000}}],
              "orders": [{"symbol": "005930", "name": "삼성전자", "side": "BUY", "quantity": 5,
                          "price": 71000, "status": "FILLED", "created_at": "2026-12-14T09:05:00+09:00"}],
              "fills": [{"symbol": "005930", "name": "삼성전자", "side": "BUY", "quantity": 5,
                         "price": 71000, "filled_at": "2026-12-14T09:05:20+09:00"}]
            },
            "connections": {
              "status": "OK",
              "items": [
                {"name": "오라클 중계", "status": "OK", "at": "2026-12-14T17:18:00Z"},
                {"name": "키움", "status": "STALE", "note": "장 마감"}
              ]
            },
            "news": {
              "status": "OK",
              "items": [{"title": "삼성전자 신고가", "source_name": "연합뉴스",
                         "published_at": "2026-12-15T01:30:00+09:00", "symbol": "005930"}]
            },
            "unknown_section": {"anything": 1}
          },
          "meta": {
            "sections": {
              "system": {"updatedAt": "2026-12-14T17:18:00.000Z", "bytes": 283},
              "account": {"updatedAt": "2026-12-14T17:17:00.000Z", "bytes": 900}
            },
            "missing": ["performance"]
          },
          "ai_scores": {
            "updatedAt": "2026-12-14T17:18:00.000Z",
            "count": 3,
            "consensus": [
              {"symbol": "005930", "date": "2026-12-15", "count": 3, "avg": 82, "min": 74, "max": 90,
               "members": [
                 {"participant_id": "gemini", "score": 74, "verdict": null, "confidence": null,
                  "at": "2026-12-15T01:00:00Z"},
                 {"participant_id": "gpt", "score": 80, "verdict": "BUY", "at": "2026-12-15T01:01:00Z"},
                 {"participant_id": "taekong", "score": 90, "verdict": "BUY", "basis": ["한도 안"],
                  "at": "2026-12-15T01:02:00Z"}
               ]}
            ]
          }
        }
    """.trimIndent()

    // ------------------------------------------------------------ 스냅샷 그릇

    @Test
    fun `중계 응답의 머리와 섹션 목록을 읽는다`() {
        val snapshot = GemsJson.relay(relay)!!
        assertTrue(snapshot.ok)
        assertEquals("gems-relay-1", snapshot.version)
        assertEquals("2026-12-14T17:18:18.225Z", snapshot.updatedAt)
        assertEquals("GEMS", snapshot.source)
        // 계약 9개 중 performance 가 아직 없고, 모르는 섹션 하나는 버리지 않는다 → 8 + 1
        assertEquals(9, snapshot.sections.size)
        assertEquals(listOf("performance"), snapshot.missing)
        assertEquals("2026-12-14T17:18:00.000Z", snapshot.at("system"))
        assertTrue(snapshot.has("journal"))
        assertFalse(snapshot.has("performance"))
    }

    @Test
    fun `거절 응답은 ok false 와 서버 문구를 그대로 둔다`() {
        val refused = GemsJson.relay("""{"ok":false,"code":"gems_off","error":"GEMS 중계가 꺼져 있습니다"}""")!!
        assertFalse(refused.ok)
        assertEquals("gems_off", refused.code)
        assertEquals("GEMS 중계가 꺼져 있습니다", refused.error)
        assertTrue(refused.sections.isEmpty())
    }

    @Test
    fun `JSON 이 아니면 null 이다`() {
        assertNull(GemsJson.relay("<html>로그인이 필요합니다</html>"))
        assertNull(GemsJson.relay(""))
    }

    // ------------------------------------------------------------ 메뉴별 해석

    @Test
    fun `운용 현황 - 실거래 예약 장 시간대 숫자 카드 호기를 읽는다`() {
        val reading = GemsJson.read(GemsJson.relay(relay)!!)
        val overview = reading.overview!!
        assertEquals(false, overview.live)
        assertEquals("없음", overview.reservation)
        assertEquals(3, overview.windows.size)
        assertEquals("KRX 정규", overview.windows[1].name)
        assertEquals("09:00", overview.windows[1].open)
        assertEquals("15:30", overview.windows[1].close)
        assertTrue(overview.guards.contains("고가 주문 차단 후 종료"))
        assertTrue(overview.notes.contains("1~6호는 매수 후보 검색기입니다"))
        // 숫자 카드는 capital 에서 채운다(초기 운용 상향·매수 여력) — 없는 값은 만들지 않는다
        assertEquals("초기 운용 상향", overview.metrics[0].label)
        assertEquals(1000000L, overview.metrics[0].value)
        assertEquals("매수 여력", overview.metrics[1].label)
        assertEquals(980000L, overview.metrics[1].value)
        assertEquals(2, reading.units!!.items.size)
        assertEquals("1호", reading.units!!.items[0].unitId)
        assertEquals("밥그릇 3단계", reading.units!!.items[1].strategyName)
        assertTrue(reading.units!!.items[1].blockReasons.contains("MIN_TRADE_VALUE"))
    }

    @Test
    fun `자금·포지션·주문·체결을 account 와 system 안에서 읽는다`() {
        val reading = GemsJson.read(GemsJson.relay(relay)!!)
        val fund = reading.funding!!
        assertEquals(1000000L, fund.capKrw)
        assertTrue(fund.capUnverified)
        assertEquals(1000000L, fund.availableKrw)
        assertEquals(-1500L, fund.realizedToday)
        assertEquals(23000L, fund.realizedCumulative)
        assertEquals(980000L, fund.buyingPower)
        assertEquals(1, reading.positions!!.items.size)
        assertEquals(5L, reading.positions!!.items[0].quantity)
        assertEquals(5000L, reading.positions!!.items[0].unrealizedPnl)
        assertEquals(1, reading.orders.size)
        assertEquals("FILLED", reading.orders[0].status)
        assertEquals(1, reading.fills.size)
        assertEquals(71000L, reading.fills[0].price)
    }

    @Test
    fun `나머지 메뉴 - 종가 검색 검색 기록 매매일지 수익률 검색기 연결 뉴스`() {
        val reading = GemsJson.read(GemsJson.relay(relay)!!)
        assertEquals(1, reading.candidates!!.items.size)
        assertEquals("삼성전자", reading.candidates!!.items[0].name)
        assertEquals(listOf("1호", "4호"), reading.candidates!!.items[0].searchers)

        assertEquals(1, reading.searchHistory!!.items.size)
        assertEquals("1호", reading.searchHistory!!.items[0].searcher)
        assertEquals("거래대금 충족", reading.searchHistory!!.items[0].reason)

        assertEquals(1, reading.journal!!.items.size)
        assertEquals(3L, reading.journal!!.items[0].quantity)
        assertEquals(4500L, reading.journal!!.items[0].pnl)

        // performance 는 아직 오지 않은 섹션이다 — 0 이 아니라 null 로 남는다
        assertNull(reading.performance)

        assertEquals(2, reading.searchers!!.items.size)
        assertEquals(true, reading.searchers!!.items[0].enabled)
        assertEquals(false, reading.searchers!!.items[1].enabled)
        assertEquals(4L, reading.searchers!!.items[0].candidatesToday)

        assertEquals(2, reading.connections!!.items.size)
        assertEquals("OK", reading.connections!!.items[0].status)
        assertEquals("STALE", reading.connections!!.items[1].status)

        assertEquals(1, reading.news!!.items.size)
        assertEquals("삼성전자 신고가", reading.news!!.items[0].title)
    }

    @Test
    fun `수익률 분석 - 요약 표와 기간 줄을 읽는다`() {
        val performance = GemsJson.performance(
            """
            {"status":"OK",
             "metrics":{"win_rate":{"value":62},"total_return":{"text":"+3.2%"}},
             "items":[{"period":"12월 2주","pnl":12000},{"period":"12월 1주","pnl":-3000}]}
            """.trimIndent()
        )!!
        assertEquals(2, performance.metrics.size)
        assertEquals("승률", performance.metrics.first { it.label == "승률" }.label)
        assertEquals(62L, performance.metrics.first { it.label == "승률" }.value)
        assertEquals("+3.2%", performance.metrics.first { it.label == "누적 수익률" }.text)
        assertEquals(2, performance.items.size)
        assertEquals("12월 2주", performance.items[0].label)
        assertEquals(12000L, performance.items[0].value)
        assertEquals(-3000L, performance.items[1].value)
    }

    @Test
    fun `점수표는 종목으로 찾고 없는 종목은 null 이다`() {
        val reading = GemsJson.read(GemsJson.relay(relay)!!)
        val scores = reading.scores!!
        assertEquals(3, scores.count)
        val row = scores.forSymbol("005930")!!
        assertEquals(82L, row.avg)
        assertEquals(3, row.members.size)
        assertEquals("taekong", row.members[2].participant)
        assertEquals(90L, row.members[2].score)
        assertEquals(listOf("한도 안"), row.members[2].basis)
        assertNull(scores.forSymbol("000660"))
    }

    @Test
    fun `섹션이 없는 응답은 0 이 아니라 missing 으로 남는다`() {
        val onlySystem = """
            {"ok":true,"relayVersion":"gems-relay-1",
             "sections":{"system":{"units":[],"capital":{"status":"OK"}}},
             "meta":{"missing":["closing_candidates","search_history","journal","performance",
                                "searchers","account","connections","news"]},
             "ai_scores":{"count":0,"consensus":[]}}
        """.trimIndent()
        val reading = GemsJson.read(GemsJson.relay(onlySystem)!!)
        assertTrue(reading.missing.contains("journal"))
        assertTrue(reading.missing.contains("news"))
        assertNull(reading.journal)
        assertNull(reading.news)
        assertNull(reading.candidates)
        assertNull(reading.connections)
        assertEquals(0, reading.orders.size)
        // 긴급정지 상태가 스냅샷에 없으면 '없음'이 아니라 코드로 남긴다
        assertEquals("STOP_STATE_NOT_IN_SNAPSHOT", reading.stop.error)
    }

    @Test
    fun `배열만 온 섹션과 이름표 모양도 읽는다`() {
        val units = GemsJson.units("""[{"unit_id":"1호","strategy_name":"256","status":"OK"}]""")
        assertEquals(1, units.items.size)
        assertEquals("256", units.items[0].strategyName)

        val searchers = GemsJson.searchers("""{"1호":{"strategy_name":"256","enabled":"켜짐"}}""")
        assertEquals(1, searchers!!.items.size)
        assertEquals("1호", searchers.items[0].id)
        assertEquals("256", searchers.items[0].name)
        assertEquals(true, searchers.items[0].enabled)
    }

    // ------------------------------------------------------------ 예전 게이트웨이(납작한 JSON)

    @Test
    fun `예전 게이트웨이의 납작한 응답도 그대로 읽는다`() {
        val fund = GemsJson.funding(
            """{"account_cap_krw":{"value":1000000},"invested_krw":{"value":200000},
                "available_krw":{"value":800000},"meta":{"status":"OK"}}"""
        )!!
        assertEquals(1000000L, fund.capKrw)
        assertEquals(800000L, fund.availableKrw)
        assertEquals("OK", fund.status)

        val units = GemsJson.units("""{"status":"OK","units":[{"unit_id":"1호","strategy_name":"256","status":"OK"}]}""")
        assertEquals(1, units.items.size)

        val news = GemsJson.news("""{"items":[{"title":"한 줄"}],"meta":{"status":"OK"}}""")
        assertEquals("한 줄", news.items[0].title)

        val orders = GemsJson.orders("""{"internal_orders":[{"symbol":"005930","quantity":1,"status":"FILLED"}]}""")
        assertEquals(1, orders.size)
    }

    // ------------------------------------------------------------ 주소 설정

    @Test
    fun `기본 조회 경로는 오라클 중계이고 주소 기본값은 오라클 서버다`() {
        assertEquals(GemsJson.SOURCE_RELAY, GemsJson.sourceOf(null))
        assertEquals(GemsJson.SOURCE_RELAY, GemsJson.sourceOf(""))
        assertEquals(GemsJson.SOURCE_RELAY, GemsJson.sourceOf("relay"))
        assertEquals(GemsJson.SOURCE_GATEWAY, GemsJson.sourceOf("gateway"))
        assertEquals(GemsJson.SOURCE_GATEWAY, GemsJson.sourceOf(" GATEWAY "))
        assertEquals("오라클 중계", GemsJson.sourceLabel("relay"))
        assertEquals("PC 게이트웨이 직접", GemsJson.sourceLabel("gateway"))
        assertEquals("https://168-110-12-217.sslip.io", GemsJson.GEMS_RELAY_DEFAULT)
        assertEquals("https://168-110-12-217.sslip.io", GemsRelay.baseFrom(""))
        assertEquals("https://168-110-12-217.sslip.io", GemsRelay.baseFrom("  "))
        assertEquals("https://168-110-12-217.sslip.io", GemsRelay.baseFrom("https://168-110-12-217.sslip.io/"))
        assertEquals("https://norr.example.com", GemsRelay.baseFrom("https://norr.example.com/"))
        // 예전 방식(게이트웨이)은 주소를 비우면 Tailscale 기본값을 그대로 쓴다
        assertEquals("https://desktop-pe7idh0.taild4f623.ts.net", GemsJson.normalizeBase(""))
        assertNull(GemsJson.normalizeBase("http://168-110-12-217.sslip.io"))
        assertEquals("/api/gems/snapshot", GemsJson.RELAY_SNAPSHOT)
    }

    @Test
    fun `v5_0_5 GEMS 메뉴는 운영 8개 구성을 먼저 두고 관리 묶음에 기존 상세를 둔다`() {
        val labels = GemsPanel.ITEMS.map { it.label }
        assertEquals(
            listOf("운영 현황", "매수 진행", "자료 준비 현황", "종목 검색", "보유 종목", "매매일지", "수익률", "뉴스·공시",
                "장중 검색", "종가 검색", "검색 기록", "시장 차트", "검색기 관리", "연결 상태"),
            labels
        )
        assertEquals(
            List(8) { "운영" } + List(6) { "관리" },
            GemsPanel.ITEMS.map { it.group }
        )
        assertEquals(
            listOf("운영", "관리"),
            GemsPanel.GROUPS
        )
        assertEquals(
            listOf("운영 현황", "매수 진행", "자료 준비 현황", "종목 검색", "보유 종목", "매매일지", "수익률", "뉴스·공시"),
            GemsPanel.MAIN_MENU_KEYS.map { GemsPanel.labelOf(it) }
        )
        assertEquals("시장 차트", GemsPanel.labelOf(GemsPanel.MENU_MARKET))
        assertEquals("운용 설정", GemsPanel.labelOf(GemsPanel.MENU_SETTINGS))
        assertEquals("검색 기록", GemsPanel.labelOf(GemsPanel.MENU_HISTORY))
        assertEquals("장중 검색", GemsPanel.labelOf(GemsPanel.MENU_INTRADAY))
        assertEquals("매수 진행", GemsPanel.labelOf(GemsPanel.MENU_PROGRESS))
        assertEquals("자료 준비 현황", GemsPanel.labelOf(GemsPanel.MENU_READINESS))
        assertEquals("종목 검색", GemsPanel.labelOf(GemsPanel.MENU_SEARCH))
        assertEquals("보유 종목", GemsPanel.labelOf(GemsPanel.MENU_ACCOUNT))
        assertEquals("수익률", GemsPanel.labelOf(GemsPanel.MENU_PERFORMANCE))
    }

    // ------------------------------------------------------------ 장중 검색 (v4.7.0)

    @Test
    fun `장중 검색 - 전용 섹션이 있으면 그것으로 읽는다`() {
        val reading = GemsJson.read(
            GemsJson.relay(
                """
                {"ok":true,"sections":{
                  "intraday_candidates":{"status":"OK","items":[
                    {"symbol":"005930","name":"삼성전자","searchers":["1호","4호"],
                     "captured_at":"2026-12-15T10:12:00+09:00","current_price":72000,
                     "change_pct":"+2.13","trade_value":152000000000,"status":"OK"}
                  ]},
                  "closing_candidates":{"items":[]}},
                 "meta":{"missing":["system","search_history"]}}
                """.trimIndent()
            )!!
        )
        val intraday = reading.intraday!!
        assertFalse(intraday.waiting)
        assertEquals(1, intraday.items.size)
        val row = intraday.items[0]
        assertEquals("005930", row.symbol)
        assertEquals("삼성전자", row.name)
        assertEquals(listOf("1호", "4호"), row.searchers)
        assertEquals("2026-12-15T10:12:00+09:00", row.at)
        assertEquals(72000L, row.price)
        assertEquals("+2.13", row.changePct)
        assertEquals(152000000000L, row.tradeValue)
        assertEquals("OK", row.status)
    }

    @Test
    fun `장중 검색 - 종가 검색 안에 섞여 온 장중 줄도 골라낸다`() {
        val relay = GemsJson.relay(
            """
            {"ok":true,"sections":{"closing_candidates":{"status":"OK","items":[
              {"symbol":"005930","name":"삼성전자","session":"CLOSING","searchers":["1호"]},
              {"symbol":"000660","name":"SK하이닉스","session":"INTRADAY","searchers":["3호"],
               "at":"2026-12-15T10:30:00+09:00","price":185000,"change_rate":-1.2}
            ]}}}
            """.trimIndent()
        )!!
        val intraday = GemsJson.intraday(relay)
        assertEquals(1, intraday.items.size)
        assertEquals("000660", intraday.items[0].symbol)
        assertEquals(listOf("3호"), intraday.items[0].searchers)
        assertEquals(-1.2, intraday.items[0].changePct!!.toDouble(), 0.001)
    }

    @Test
    fun `장중 검색 - 종가 검색 안의 intraday 블록과 검색 기록의 장중 항목도 읽는다`() {
        val nested = GemsJson.relay(
            """{"ok":true,"sections":{"closing_candidates":{"intraday":{"items":[
               {"code":"035720","stock_name":"카카오","unit":"6호","found_at":"2026-12-15T11:02:00+09:00"}]}}}}"""
        )!!
        assertEquals(1, GemsJson.intraday(nested).items.size)
        assertEquals("카카오", GemsJson.intraday(nested).items[0].name)

        val fromHistory = GemsJson.relay(
            """{"ok":true,"sections":{"search_history":{"items":[
               {"at":"2026-12-15T09:40:00+09:00","searcher":"2호","symbol":"005930","name":"삼성전자","type":"intraday"},
               {"at":"2026-12-14T18:00:00+09:00","searcher":"1호","symbol":"000660","type":"closing"}]}}}"""
        )!!
        val intraday = GemsJson.intraday(fromHistory)
        assertEquals(1, intraday.items.size)
        assertEquals("2호", intraday.items[0].searchers.first())
    }

    @Test
    fun `장중 검색 - 납작한 스냅샷의 intraday_candidates 도 읽는다`() {
        val relay = GemsJson.relay(
            """{"ok":true,"relayVersion":"gems-relay-1",
                 "intraday_candidates":[{"symbol":"005930","name":"삼성전자","searcher":"1호"}]}"""
        )!!
        assertTrue(relay.has(GemsJson.INTRADAY_SECTION))
        val intraday = GemsJson.intraday(relay)
        assertEquals(1, intraday.items.size)
        assertEquals("삼성전자", intraday.items[0].name)
    }

    @Test
    fun `장중 검색 - 데이터가 없으면 대기이고 0건으로 지어내지 않는다`() {
        val relay = GemsJson.relay(
            """{"ok":true,"sections":{"closing_candidates":{"items":[]},
                 "search_history":{"items":[{"type":"closing","symbol":"005930"}]}},
                 "meta":{"missing":["intraday_candidates"]}}"""
        )!!
        val intraday = GemsJson.intraday(relay)
        assertTrue(intraday.waiting)
        assertEquals("WAITING", intraday.status)
        assertTrue(intraday.reasons.contains("INTRADAY_NOT_REPORTED"))
    }
}
