package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 오라클 `/api/gems/snapshot` **실제 JSON 키 규격** 테스트 (v4.7.1).
 *
 * v4.7.0 파서는 목록을 `items` 로만 기대해서, 집 PC 가 실제로 올리는 아래 열 개 섹션의
 * 값이 화면에 하나도 뜨지 않았다. 여기서는 실제 계약의 키 이름 그대로 픽스처를 만들어
 * 열 개 메뉴가 모두 값을 읽는지 확인한다.
 *
 *  - `news.articles[]` · `search_history.rows[]` · `journal.entries[]`
 *  - `searchers.list[]` · `connections.brokers[] + sources[]`
 *  - `performance.by_day[] + summary{}`
 *  - `closing_candidates.candidates[]` · `intraday_candidates.candidates[]` (+ 각 후보의 `models`)
 *  - `system.system{} + units[] + capital{}` · `account.account{} + positions/orders/fills`
 */
class GemsRealSnapshotTest {

    private val snapshot = """
        {
          "ok": true,
          "relayVersion": "gems-relay-2",
          "updatedAt": "2026-12-14T19:05:00.000Z",
          "source": {"gems": "GEMS", "pc_time": "2026-12-15T04:05:00+09:00", "mode": "READ_ONLY"},
          "meta": {
            "sections": {
              "system": {"updatedAt": "2026-12-14T19:04:00.000Z"},
              "account": {"updatedAt": "2026-12-14T19:03:00.000Z"}
            },
            "missing": []
          },
          "sections": {
            "system": {
              "system": {
                "api_estimate_usd": 0.42,
                "emergency_stop": false,
                "hours": [
                  {"name": "NXT 오전", "open": "08:00", "close": "08:50"},
                  {"name": "KRX 정규", "open": "09:00", "close": "15:30"},
                  {"name": "NXT 야간", "open": "15:40", "close": "20:00"}
                ],
                "live": false,
                "pc_time": "2026-12-15T04:05:00+09:00",
                "runner": "RUNNING",
                "session": "CLOSED"
              },
              "units": [
                {"no": 1, "name": "256", "enabled": true, "runner": "RUNNING",
                 "holdings": 3, "filled_shares": 5, "pending": 1, "last_decision": "신호 없음"},
                {"no": 4, "name": "이평선 타점", "enabled": false, "runner": "STOPPED",
                 "holdings": 0, "filled_shares": 0, "pending": 0, "last_decision": "꺼짐"}
              ],
              "capital": {
                "buying_power": 980000,
                "capital_limit": 1000000,
                "cost": 1200,
                "currency": "KRW",
                "loss_limit": -50000,
                "unrealized_pnl": 3200
              }
            },
            "intraday_candidates": {
              "candidates": [
                {"symbol": "005930", "name": "삼성전자", "price": 71200, "rank_score": 87,
                 "state": "BUY_REVIEW", "mode": "INTRADAY", "found_at": "2026-12-15T10:12:00+09:00",
                 "searchers": ["1호", "4호"],
                 "models": {
                   "GEMINI": {"score": 74, "reason": "거래대금 상위"},
                   "GPT": {"score": 80, "reason": "돌파 유지"},
                   "TAEKONG": {"score": 90, "reason": "한도 안", "basis": ["POSITION_ROOM_OK"]}
                 }}
              ]
            },
            "closing_candidates": {
              "candidates": [
                {"symbol": "000660", "name": "SK하이닉스", "price": 185000, "rank_score": 71,
                 "state": "HOLD", "mode": "CLOSING", "found_at": "2026-12-14T15:20:00+09:00",
                 "searchers": [3],
                 "models": {
                   "GEMINI": {"score": 66, "reason": "종가 약함"},
                   "GPT": {"score": 62, "reason": "거래량 부족"}
                 }}
              ]
            },
            "search_history": {
              "rows": [
                {"count": 12, "day": "2026-12-14", "qualified": "3", "searcher": "2호",
                 "time": "15:31", "kind": "CLOSING"},
                {"count": 5, "day": "2026-12-15", "qualified": "1", "searcher": "1호",
                 "time": "10:12", "kind": "INTRADAY"}
              ]
            },
            "journal": {
              "entries": [
                {"day": "2026-12-12", "symbol": "000660", "name": "SK하이닉스", "side": "BUY",
                 "quantity": 2, "price": 185000, "net_realized": 4500, "note": "눌림목"}
              ]
            },
            "performance": {
              "by_day": [
                {"day": "2026-12-12", "net_realized": 4500, "trades": 2},
                {"day": "2026-12-11", "net_realized": -1200, "trades": 1}
              ],
              "summary": {"days": 3, "net_realized": 12000}
            },
            "searchers": {
              "list": [
                {"enabled": true, "last_run": "2026-12-14T15:31:00+09:00", "name": "256", "no": 1},
                {"enabled": false, "last_run": null, "name": "눌림목", "no": 3}
              ]
            },
            "account": {
              "account": {"alias": "GEMS R3", "reconciled": true},
              "fills": [
                {"symbol": "005930", "name": "삼성전자", "side": "BUY", "quantity": 3,
                 "price": 70100, "filled_at": "2026-12-14T09:05:20+09:00"}
              ],
              "orders": [
                {"symbol": "005930", "name": "삼성전자", "side": "BUY", "quantity": 3,
                 "price": 70000, "status": "FILLED", "created_at": "2026-12-14T09:05:00+09:00"}
              ],
              "positions": [
                {"symbol": "005930", "name": "삼성전자", "quantity": 3, "average_price": 70000,
                 "current_price": 71200, "market_value": 213600, "unrealized_pnl": 3600}
              ]
            },
            "connections": {
              "brokers": [
                {"name": "키움", "status": "OK"},
                {"name": "한국투자", "status": "STALE"}
              ],
              "sources": [
                {"name": "DART", "status": "OK"},
                {"name": "NEWS", "status": "OK"}
              ]
            },
            "news": {
              "articles": [
                {"published_at": "2026-12-15T03:00:00+09:00", "source": "연합뉴스",
                 "status": "OK", "symbol": "005930", "title": "삼성전자 신고가"}
              ]
            }
          },
          "ai_scores": {
            "updatedAt": "2026-12-14T19:00:00.000Z",
            "count": 1,
            "consensus": [
              {"symbol": "005930", "date": "2026-12-15", "count": 1, "avg": 90, "min": 90, "max": 90,
               "members": [
                 {"participant_id": "taekong", "score": 90, "verdict": "BUY",
                  "basis": ["POSITION_ROOM_OK"], "at": "2026-12-15T01:02:00Z"}
               ]}
            ]
          }
        }
    """.trimIndent()

    private fun reading(): GemsJson.Reading = GemsJson.read(GemsJson.relay(snapshot)!!)

    @Test
    fun `열 개 섹션이 하나도 빠지지 않고 전부 읽힌다`() {
        val relay = GemsJson.relay(snapshot)!!
        assertTrue(relay.ok)
        for (name in GemsJson.RELAY_SECTIONS + GemsJson.INTRADAY_SECTION) {
            assertTrue("섹션 $name 이 없다", relay.has(name))
        }
        assertEquals(10, relay.sections.size)
        assertTrue(relay.missing.isEmpty())
        val reading = reading()
        assertTrue(reading.missing.isEmpty())
    }

    // ---------------------------------------------------------- system

    @Test
    fun `운용 현황 - system 안의 live·pc_time·hours·runner 를 읽는다`() {
        val overview = reading().overview!!
        assertEquals(false, overview.live)
        assertEquals("2026-12-15T04:05:00+09:00", overview.asOf)
        assertEquals(3, overview.windows.size)
        assertEquals("KRX 정규", overview.windows[1].name)
        assertEquals("09:00", overview.windows[1].open)
        assertEquals("15:30", overview.windows[1].close)
        assertTrue(overview.notes.any { it.contains("CLOSED") })
        assertTrue(overview.notes.any { it.contains("RUNNING") })
    }

    @Test
    fun `운용 현황 - 자금 요약 네 칸과 API 추정 비용을 읽는다`() {
        val metrics = reading().overview!!.metrics
        val labels = metrics.map { it.label }
        assertTrue(labels.contains("초기 운용 상향"))
        assertEquals(1_000_000L, metrics.first { it.label == "초기 운용 상향" }.value)
        assertEquals(980_000L, metrics.first { it.label == "매수 여력" }.value)
        assertEquals(-50_000L, metrics.first { it.label == "손실한도" }.value)
        assertEquals(1_200L, metrics.first { it.label == "누적 비용" }.value)
        assertEquals("0.42", metrics.first { it.label == "API 추정 비용" }.text)
    }

    @Test
    fun `운용 현황 - 숫자 no 로 온 호기를 1호 로 읽고 enabled 로 켜짐을 안다`() {
        val units = reading().units!!
        assertEquals(2, units.items.size)
        val first = units.items[0]
        assertEquals("1호", first.unitId)
        assertEquals("256", first.strategyName)
        assertEquals("ON", first.status)
        assertEquals(3L, first.openPositionQty)
        assertEquals(5L, first.filledQtyToday)
        assertEquals(1L, first.openOrders)
        assertEquals("신호 없음", first.lastDecision)
        assertEquals("RUNNING", first.runner)
        assertEquals("OFF", units.items[1].status)
        assertEquals("4호", units.items[1].unitId)
    }

    @Test
    fun `자금 - capital_limit·buying_power·loss_limit·cost·currency 를 읽는다`() {
        val fund = reading().funding!!
        assertEquals(1_000_000L, fund.capKrw)
        assertEquals(980_000L, fund.buyingPower)
        assertEquals(-50_000L, fund.lossLimitKrw)
        assertEquals(3_200L, fund.unrealizedPnl)
        assertEquals(1_200L, fund.costKrw)
        assertEquals("KRW", fund.currency)
        // 없는 값은 0 이 아니라 null 이다
        assertNull(fund.investedKrw)
        assertNull(fund.realizedToday)
        assertFalse(fund.capUnverified)
    }

    @Test
    fun `긴급정지 - system emergency_stop 참거짓을 걸림 없음으로 옮긴다`() {
        val stop = reading().stop
        assertEquals(false, stop.haltLatched)
        assertNull(stop.error)

        val on = GemsJson.read(
            GemsJson.relay(
                """{"ok":true,"sections":{"system":{"system":{"emergency_stop":true,"live":false}}}}"""
            )!!
        ).stop
        assertEquals(true, on.haltLatched)
        assertEquals("EMERGENCY_STOP_ON", on.reason)
    }

    // ---------------------------------------------------------- 후보

    @Test
    fun `장중 검색 - candidates 와 models 세 사람 점수를 읽는다`() {
        val intraday = reading().intraday!!
        assertEquals("OK", intraday.status)
        assertEquals(1, intraday.items.size)
        val row = intraday.items[0]
        assertEquals("005930", row.symbol)
        assertEquals("삼성전자", row.name)
        assertEquals(71_200L, row.price)
        assertEquals(87L, row.rankScore)
        assertEquals("BUY_REVIEW", row.status)
        assertEquals("INTRADAY", row.mode)
        assertEquals(listOf("1호", "4호"), row.searchers)
        assertEquals("2026-12-15T10:12:00+09:00", row.at)
        assertEquals(3, row.models.size)
        assertEquals(74L, row.models["GEMINI"]!!.score)
        assertEquals(80L, row.models["GPT"]!!.score)
        assertEquals(90L, row.models["TAEKONG"]!!.score)
        assertEquals(listOf("POSITION_ROOM_OK"), row.models["TAEKONG"]!!.basis)
    }

    @Test
    fun `종가 검색 - candidates 와 숫자 검색기 번호를 3호 로 읽는다`() {
        val candidates = reading().candidates!!
        assertEquals(1, candidates.items.size)
        val row = candidates.items[0]
        assertEquals("000660", row.symbol)
        assertEquals("SK하이닉스", row.name)
        assertEquals(185_000L, row.price)
        assertEquals(71L, row.rankScore)
        assertEquals("HOLD", row.state)
        assertEquals("CLOSING", row.mode)
        assertEquals(listOf("3호"), row.searchers)
        assertEquals(2, row.models.size)
        // 점수가 오지 않은 태콩은 만들지 않는다
        assertNull(row.models["TAEKONG"])
    }

    @Test
    fun `검색 기록 - rows 의 count·day·qualified·searcher·time·kind 를 읽는다`() {
        val history = reading().searchHistory!!
        assertEquals(2, history.items.size)
        val first = history.items[0]
        assertEquals("15:31", first.at)
        assertEquals("2026-12-14", first.day)
        assertEquals("2호", first.searcher)
        assertEquals(12L, first.count)
        assertEquals("3", first.qualified)
        assertEquals("3", first.result)
        assertEquals("CLOSING", first.kind)
    }

    @Test
    fun `매매일지 - entries 의 day·net_realized 를 읽는다`() {
        val journal = reading().journal!!
        assertEquals(1, journal.items.size)
        val row = journal.items[0]
        assertEquals("2026-12-12", row.at)
        assertEquals("000660", row.symbol)
        assertEquals("BUY", row.side)
        assertEquals(2L, row.quantity)
        assertEquals(4_500L, row.pnl)
    }

    @Test
    fun `수익률 분석 - by_day 와 summary 를 읽는다`() {
        val performance = reading().performance!!
        assertEquals(2, performance.items.size)
        assertEquals("2026-12-12", performance.items[0].label)
        assertEquals(4_500L, performance.items[0].value)
        assertEquals("2건", performance.items[0].note)
        val summary = performance.metrics
        assertEquals(3L, summary.first { it.label == "일수" }.value)
        assertEquals(12_000L, summary.first { it.label == "실현손익" }.value)
    }

    @Test
    fun `검색기 관리 - list 의 enabled·last_run·name·no 를 읽는다`() {
        val searchers = reading().searchers!!
        assertEquals(2, searchers.items.size)
        val first = searchers.items[0]
        assertEquals("1호", first.id)
        assertEquals("256", first.name)
        assertEquals(true, first.enabled)
        assertEquals("2026-12-14T15:31:00+09:00", first.lastRun)
        assertEquals(false, searchers.items[1].enabled)
        assertNull(searchers.items[1].lastRun)
    }

    @Test
    fun `계좌 - account alias·reconciled 와 positions·orders·fills 를 읽는다`() {
        val reading = reading()
        assertEquals("GEMS R3", reading.accountAlias)
        assertEquals("RECONCILED", reading.reconciled)
        assertEquals(1, reading.positions!!.items.size)
        assertEquals(3L, reading.positions!!.items[0].quantity)
        assertEquals(3_600L, reading.positions!!.items[0].unrealizedPnl)
        assertEquals(1, reading.orders.size)
        assertEquals("FILLED", reading.orders[0].status)
        assertEquals(1, reading.fills.size)
        assertEquals(70_100L, reading.fills[0].price)
    }

    @Test
    fun `연결 상태 - brokers 와 sources 를 둘 다 읽고 묶음을 남긴다`() {
        val connections = reading().connections!!
        assertEquals(4, connections.items.size)
        assertEquals(2, connections.items.count { it.group == "증권사" })
        assertEquals(2, connections.items.count { it.group == "자료원" })
        val kiwoom = connections.items.first { it.name == "키움" }
        assertEquals("OK", kiwoom.status)
        assertEquals("STALE", connections.items.first { it.name == "한국투자" }.status)
    }

    @Test
    fun `뉴스 - articles 의 source·status·published_at 을 읽는다`() {
        val news = reading().news!!
        assertEquals(1, news.items.size)
        val item = news.items[0]
        assertEquals("삼성전자 신고가", item.title)
        assertEquals("연합뉴스", item.sourceName)
        assertEquals("OK", item.status)
        assertEquals("005930", item.symbol)
        assertEquals("2026-12-15T03:00:00+09:00", item.publishedAt)
    }

    // ---------------------------------------------------------- 3인 합산

    @Test
    fun `3인 점수는 후보 models 와 ai_scores 를 합쳐 3대3 과 평균을 낸다`() {
        val reading = reading()
        val candidate = reading.intraday!!.items.first { it.symbol == "005930" }
        val row = reading.scores!!.forSymbol(candidate.symbol)
        val result = GemsConsensus.merge(candidate.symbol, candidate.models, row)
        assertEquals(3, result.decided)
        assertEquals("3/3 · 평균 81점", result.countText())
        assertEquals(81L, result.average)
        assertEquals(74L, result.vote(GemsConsensus.GEMINI)!!.score)
        assertEquals(80L, result.vote(GemsConsensus.GPT)!!.score)
        assertEquals(90L, result.taekong!!.score)
        // 판정 문구는 점수표(태콩 BUY)만 있고, 없는 사람은 지어내지 않는다
        assertEquals("BUY", result.taekong!!.verdict)
        assertNull(result.vote(GemsConsensus.GEMINI)!!.verdict)
        assertTrue(result.reasons.none { it == GemsConsensus.TAEKONG_NOT_REPORTED })
    }

    @Test
    fun `models 만 있고 점수표가 없어도 2대3 은 2로 남고 태콩은 대기다`() {
        val reading = reading()
        val candidate = reading.candidates!!.items.first()
        val result = GemsConsensus.merge(candidate.symbol, candidate.models, null)
        assertEquals(2, result.decided)
        assertEquals("2/3 · 평균 64점", result.countText())
        assertEquals("대기", GemsConsensus.scoreText(result.taekong!!))
        assertTrue(result.reasons.contains(GemsConsensus.TAEKONG_NOT_REPORTED))
    }

    @Test
    fun `같은 사람 점수가 양쪽에 있으면 후보 models 점수를 쓴다`() {
        val reading = reading()
        val row = reading.scores!!.forSymbol("005930")!!
        val models = mapOf("TAEKONG" to GemsJson.ModelScore("TAEKONG", 88L, listOf("후보 회차"), emptyList()))
        val result = GemsConsensus.merge("005930", models, row)
        assertEquals(88L, result.taekong!!.score)
        assertEquals("BUY", result.taekong!!.verdict)
        assertEquals(listOf("후보 회차"), result.taekong!!.reasons)
    }

    @Test
    fun `열 개 메뉴가 모두 화면에 그릴 값을 갖는다`() {
        val r = reading()
        // 운용 현황 · 장중 검색 · 종가 검색 · 검색 기록 · 매매일지 · 수익률 분석
        // · 검색기 관리 · 계좌·체결 · 연결 상태 · 뉴스·공시
        assertNotNull(r.overview)
        assertTrue(r.intraday!!.items.isNotEmpty())
        assertTrue(r.candidates!!.items.isNotEmpty())
        assertTrue(r.searchHistory!!.items.isNotEmpty())
        assertTrue(r.journal!!.items.isNotEmpty())
        assertTrue(r.performance!!.items.isNotEmpty() || r.performance!!.metrics.isNotEmpty())
        assertTrue(r.searchers!!.items.isNotEmpty())
        assertTrue(r.positions!!.items.isNotEmpty())
        assertTrue(r.connections!!.items.isNotEmpty())
        assertTrue(r.news!!.items.isNotEmpty())
        // 장중과 종가가 섞이지 않는다
        assertEquals(1, r.intraday!!.items.count { it.symbol == "005930" })
        assertEquals(1, r.candidates!!.items.count { it.symbol == "000660" })
    }

    // ---------------------------------------------------------- 예전 모양 유지

    @Test
    fun `예전 items 모양도 그대로 읽는다`() {
        val news = GemsJson.news(
            """{"items":[{"title":"예전 뉴스","source_name":"연합","published_at":"2026-12-14T09:00:00Z"}]}"""
        )
        assertEquals(1, news.items.size)
        assertEquals("연합", news.items[0].sourceName)

        val history = GemsJson.searchHistory(
            """{"items":[{"at":"2026-12-14T09:00:00Z","searcher":"1호","result":"OK"}]}"""
        )!!
        assertEquals(1, history.items.size)
        assertEquals("OK", history.items[0].result)

        val searchers = GemsJson.searchers("""{"items":[{"id":"1호","name":"256","enabled":true}]}""")!!
        assertEquals(1, searchers.items.size)
        assertEquals("1호", searchers.items[0].id)
    }

    @Test
    fun `빈 섹션은 0 이 아니라 빈 목록으로 남고 상태를 잃지 않는다`() {
        val news = GemsJson.news("""{"articles":[]}""")
        assertTrue(news.items.isEmpty())
        assertNotNull(GemsJson.news("""{"articles":[]}"""))

        val connections = GemsJson.connections("""{"brokers":[],"sources":[]}""")!!
        assertTrue(connections.items.isEmpty())

        val performance = GemsJson.performance("""{"by_day":[],"summary":{}}""")!!
        assertTrue(performance.items.isEmpty())
        assertTrue(performance.metrics.isEmpty())
    }
}
