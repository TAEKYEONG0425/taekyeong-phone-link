package com.taekyeong.phonelink

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * GEMS 운용본(`pc/ops-20261217`) 계약 해석 테스트 (v4.9.0).
 *
 * 실제 중계가 보내는 모양(`operator_console/relay.py`)을 그대로 넣고, 앱이
 *  - 없는 값을 0·추정으로 채우지 않는지(`--`),
 *  - `capital_limit`(초기 운용 상한)을 계좌 잔액처럼 쓰지 않는지,
 *  - `display_only`(참고용)를 매매 반영으로 읽지 않는지,
 *  - 부분 전송에서 지난 섹션을 지우지 않는지([GemsMerge])
 * 를 기기 없이 확인한다.
 */
class GemsOpsTest {

    private fun json(text: String): JSONObject = JSONObject(text.trimIndent())

    private val system = json(
        """
        {
          "capital": {
            "buying_power": 700000, "capital_limit": 1000000, "cost": "0원",
            "currency": "KRW", "funded_krw": 1000000, "loss_limit": "AI 결정 (승인 자본 이내)",
            "observed_at": "2026-12-16T17:53:41+09:00", "reserved": 30000,
            "total_equity": 1035000, "unrealized_pnl": 35000
          },
          "system": {
            "api_estimate_usd": 5.39887575,
            "blockers": "",
            "emergency_stop": false,
            "end": "2026-12-30T20:00:00+09:00",
            "hours": "08:00~20:00 KST",
            "live": false,
            "runner": "OFF",
            "scope": "KRX 매수·매도·취소 · NXT 매수 포함",
            "session": "장외",
            "stage": "안전 종료",
            "pc_time": "2026-12-17T03:13:29+09:00",
            "funnel": {
              "analysis_limit": 10, "closing_day": "2026-12-16", "daily_hits": 0,
              "dispatched": 4, "errors": 144, "matched": 266, "qualified": 3,
              "allowed": 0, "fills": 0, "orders": 0, "paired": 3, "shortlist": 3,
              "recent": 0, "scanned": 2879, "status": "일부 종가 대조 대기",
              "updated": "2026-12-17T03:13:19+09:00",
              "rejected": [{"count": 2569, "label": "중복 포착 또는 단독 뉴스 없음"}]
            },
            "usage": {
              "calls": 126, "days_elapsed": 17, "missing": 0,
              "items": [
                {"count": 60, "provider": "GEMINI", "source": "close", "usd": 0.35139},
                {"count": 60, "provider": "GPT", "source": "close", "usd": 0.2601555},
                {"count": 3, "provider": "GEMINI", "source": "news", "usd": 0.0192495},
                {"count": 3, "provider": "GPT", "source": "news", "usd": 0.012696}
              ]
            },
            "alerts": [
              {"event": "정상 장 종료", "time": "2026-12-16T20:01:43+09:00"},
              {"event": "체결 완료", "time": "2026-12-16T09:12:00+09:00"}
            ]
          },
          "units": [{"no": 1, "name": "256", "enabled": true, "runner": "OFF", "holdings": 0}]
        }
        """
    )

    private val account = json("""{"account": {"alias": "GEMS", "reconciled": null}, "orders": [], "fills": [], "positions": []}""")

    private val performance = json(
        """
        {
          "summary": {"days": 3, "net_realized": 12500},
          "by_day": [
            {"day": "2026-12-14", "pnl": 5000, "basis": 200000},
            {"day": "2026-12-15", "pnl": -1500, "basis": 150000},
            {"day": "2026-12-16", "pnl": 9000, "basis": 250000}
          ],
          "reviews": [
            {"symbol": "004540", "phase": "PRE", "next_close_change": 1.2,
             "models": {"GPT": {"score": 56, "verdict": "보류"}, "GEMINI": {"score": 74, "verdict": "매수 검토"},
                        "TAEKONG": {"score": 67, "verdict": "HOLD"}}},
            {"symbol": "035720", "phase": "PRE", "next_close_change": -0.4,
             "models": {"GPT": {"score": 61, "verdict": "BUY"}, "GEMINI": {"score": 58, "verdict": "보류"}}}
          ]
        }
        """
    )

    private val candidate = json(
        """
        {
          "symbol": "004540", "name": "깨끗한나라", "price": 1799, "change_pct": 0.39,
          "day": "2026-12-16", "phase": "PRE", "mode": "THREE", "score": 65.67,
          "consensus_status": "3인 합의 완료", "display_only": true,
          "execution_state": "매수 보류", "execution_mode": "DUAL_TIMEOUT",
          "plan_status": "태콩 보류·제외 의견 · 공동 진입 계획 없음",
          "participant_ids": ["taekong"], "searchers": ["dante_256", "dante_gonguri"],
          "trade_plan": null,
          "plan_rules": {"add_once_net_winner": true, "first_percent": 50,
                         "first_profit_percent": 50, "phase": "PRE", "valid_until": null},
          "hit_reasons": [{"label": "1호", "reason": "support_held"}],
          "models": {
            "GEMINI": {"score": 74, "verdict": "매수 검토", "entry": "BUY_WATCH", "holding": "HOLD",
              "reason": "1538원 지지 확인", "risk": "지지선 이탈 위험",
              "plan_reason": "눌림 매수", "trade_plan": {"buy_low": 1650, "buy_high": 1780, "stop": 1530, "target": 2050}},
            "GPT": {"score": 56, "verdict": "보류", "entry": "WAIT", "holding": "UNKNOWN",
              "reason": "추세 안정성 제한", "trade_plan": null},
            "TAEKONG": {"score": 67, "verdict": "HOLD", "receivedAt": "2026-12-16T21:38:55+09:00",
              "basis": "PLAN=1680,1790,1580,1960 관망",
              "trade_plan": {"buy_low": 1680, "buy_high": 1790, "stop": 1580, "target": 1960}}
          }
        }
        """
    )

    // ------------------------------------------------------------ 자금

    @Test
    fun `자금은 실제 운용자금과 초기 상한을 섞지 않는다`() {
        val capital = GemsOps.capital(system.optJSONObject("capital"), account, performance)
        assertEquals(1_000_000L, capital.fundedKrw)
        assertEquals(1_000_000L, capital.capitalLimitKrw)
        assertEquals(700_000L, capital.buyingPower)
        assertEquals(30_000L, capital.reservedKrw)
        assertEquals(1_035_000L, capital.totalEquity)
        assertEquals(35_000L, capital.unrealizedPnl)
        assertEquals(12_500L, capital.realizedNet)
        assertEquals("2026-12-16T17:53:41+09:00", capital.observedAt)
        // `reconciled: null` 은 '대조 미확인'이다 — 참으로 읽지 않는다.
        assertNull(capital.reconciled)
        assertFalse(capital.verified)
    }

    @Test
    fun `자금이 비면 null 이지 0 이 아니다`() {
        val capital = GemsOps.capital(json("""{"currency": "KRW"}"""), json("""{"account": {}}"""), null)
        assertNull(capital.fundedKrw)
        assertNull(capital.buyingPower)
        assertNull(capital.capitalLimitKrw)
        assertNull(capital.totalEquity)
        assertNull(capital.realizedNet)
        assertNull(capital.reconciled)
    }

    @Test
    fun `보유 원가는 평단과 수량이 둘 다 있을 때만 더한다`() {
        val rows = listOf(
            json("""{"symbol": "A", "quantity": 10, "average_price": 1000}"""),
            json("""{"symbol": "B", "quantity": 5}""")
        )
        assertEquals(10_000L, GemsOps.investedFromPositions(rows))
        assertNull(GemsOps.investedFromPositions(emptyList()))
    }

    // ------------------------------------------------------------ 매수 진행

    @Test
    fun `매수 진행 7단계는 없는 값을 -- 로 남긴다`() {
        val funnel = GemsOps.funnel(system.optJSONObject("system"))!!
        assertEquals(2879L, funnel.scanned)
        assertEquals(266L, funnel.matched)
        assertEquals(3L, funnel.shortlist)
        assertEquals(3L, funnel.paired)
        assertEquals(0L, funnel.allowed)
        assertEquals(0L, funnel.orders)
        assertEquals(0L, funnel.fills)
        assertEquals("2026-12-16", funnel.closingDay)
        assertEquals(7, funnel.stages().size)
        assertEquals(2569L, funnel.rejected.first().second)
        assertFalse(funnel.limitReached)
    }

    @Test
    fun `매수 진행이 없으면 null 이다`() {
        assertNull(GemsOps.funnel(json("""{"capital": {}}""")))
    }

    @Test
    fun `단계별 종목은 한 단계에만 들어가고 참고용을 구분한다`() {
        val rows = GemsOps.stageRows(listOf(candidate), emptyList())
        assertEquals(1, rows.size)
        assertEquals("매수 보류", rows.first().stage)
        assertTrue(rows.first().referenceOnly)
        assertEquals("태콩 보류·제외 의견 · 공동 진입 계획 없음", rows.first().note)
        val ordered = GemsOps.stageRows(
            listOf(candidate, json("""{"symbol": "004540", "state": "매수 검토"}""")),
            listOf(json("""{"symbol": "004540", "state": "체결 완료"}"""))
        )
        assertEquals(2, ordered.size)
        assertEquals("주문", ordered.first().stage)
    }

    // ------------------------------------------------------------ 사용료

    @Test
    fun `API 사용료는 확정과 예상을 나눈다`() {
        val usage = GemsOps.usage(system.optJSONObject("system"), 31)!!
        assertEquals(126L, usage.calls)
        assertEquals(0L, usage.missing)
        assertEquals(17, usage.daysElapsed)
        assertTrue(usage.allConfirmed)
        assertEquals(0.643491, usage.confirmedUsd!!, 0.000001)
        assertEquals(1.173425, usage.monthEstimateUsd!!, 0.000001)
        assertEquals(5.39887575, usage.estimateUsd!!, 0.000001)
        assertEquals(2, usage.byProvider.size)
        assertEquals(63L, usage.byProvider.first { it.provider == "GPT" }.calls)
    }

    @Test
    fun `비용이 하나라도 미확인이면 월 예상을 만들지 않는다`() {
        val system = json(
            """
            {"usage": {"calls": 4, "days_elapsed": 10, "missing": 1,
              "items": [{"count": 3, "provider": "GPT", "source": "close", "usd": 0.5},
                        {"count": 1, "provider": "GEMINI", "source": "close", "usd": null}]}}
            """
        )
        val usage = GemsOps.usage(system, 31)!!
        assertFalse(usage.allConfirmed)
        assertNull(usage.confirmedUsd)
        assertNull(usage.monthEstimateUsd)
    }

    // ------------------------------------------------------------ 알림

    @Test
    fun `운영 알림은 종류별로 묶인다`() {
        val alerts = GemsOps.alerts(system.optJSONObject("system"))
        assertEquals(2, alerts.size)
        assertEquals(2, alerts.first { it.event == "정상 장 종료" }.group)
        assertEquals(0, alerts.first { it.event == "체결 완료" }.group)
        assertEquals(2, GemsOps.alertGroup("긴급정지"))
        assertEquals(2, GemsOps.alertGroup("시세 연결 확인 필요"))
        assertEquals(0, GemsOps.alertGroup("주문 거절"))
        assertEquals(1, GemsOps.alertGroup("모르는 이벤트"))
    }

    // ------------------------------------------------------------ AI 판단

    @Test
    fun `합의는 3인과 참고용을 구분한다`() {
        val consensus = GemsOps.consensus(candidate)
        assertEquals("3인 합의 완료", consensus.label)
        assertTrue(consensus.taekongJoined)
        assertFalse(consensus.taekongPending)
        assertTrue(consensus.displayOnly)
        assertEquals("참고용 · 매매 반영 안 함", consensus.reflection)
        assertEquals("매수 보류", consensus.executionState)
    }

    @Test
    fun `태콩이 없으면 미수신으로 남는다`() {
        val two = json("""{"symbol": "035720", "mode": "THREE", "display_only": false,
            "models": {"GPT": {"score": 61}, "GEMINI": {"score": 58}}}""")
        val consensus = GemsOps.consensus(two)
        assertFalse(consensus.taekongJoined)
        assertTrue(consensus.taekongPending)
        assertFalse(consensus.displayOnly)
        assertEquals("매매 판단에 반영된 기록", consensus.reflection)
    }

    @Test
    fun `모델별 점수와 근거 위험 계획을 모두 읽는다`() {
        val votes = GemsOps.votes(candidate)
        assertEquals(3, votes.size)
        val gemini = votes.first { it.id == "GEMINI" }
        assertEquals(74L, gemini.score)
        assertEquals("매수 검토", gemini.verdict)
        assertEquals("BUY_WATCH", gemini.entry)
        assertEquals("지지선 이탈 위험", gemini.risk)
        assertEquals(1650L, gemini.plan!!.buyLow)
        assertEquals(2050L, gemini.plan!!.target)
        val taekong = votes.first { it.id == "TAEKONG" }
        assertEquals("2026-12-16T21:38:55+09:00", taekong.at)
        assertEquals(1580L, taekong.plan!!.stop)
    }

    @Test
    fun `계획 규칙과 포착 근거를 읽고 없는 유효기간은 null 이다`() {
        val rules = GemsOps.rules(candidate)!!
        assertEquals(50L, rules.firstPercent)
        assertEquals(50L, rules.firstProfitPercent)
        assertEquals(true, rules.addOnceNetWinner)
        assertNull(rules.validUntil)
        assertEquals("1호" to "support_held", GemsOps.hitReasons(candidate).first())
        assertNull(GemsOps.plan(candidate))
        assertEquals("장전·종가 기준", GemsOps.phaseLabel("PRE"))
        assertEquals("장중 기준", GemsOps.phaseLabel("INTRADAY"))
    }

    // ------------------------------------------------------------ 성과

    @Test
    fun `일주월 전체 실현손익과 누적 수익률을 정산된 날만으로 낸다`() {
        val returns = GemsOps.returns(performance)
        assertEquals("2026-12-16", returns.dayLabel)
        assertEquals(9_000L, returns.dayPnl)
        assertEquals(12_500L, returns.weekPnl)
        assertEquals(12_500L, returns.monthPnl)
        assertEquals(12_500L, returns.totalPnl)
        assertEquals(600_000L, returns.basisTotal)
        assertEquals(3, returns.settledDays)
        assertEquals(12_500.0 * 100 / 600_000.0, returns.cumulativePct!!, 0.0001)
    }

    @Test
    fun `모델별 다음 종가 변화는 매수 가정이 아니라 기록으로 센다`() {
        val stats = GemsOps.modelStats(performance)
        val gpt = stats.first { it.id == "GPT" }
        assertEquals(2, gpt.votes)
        assertEquals(2, gpt.known)
        assertEquals(1, gpt.up)
        assertEquals(1, gpt.buyVotes)
        val taekong = stats.first { it.id == "TAEKONG" }
        assertEquals(1, taekong.votes)
        assertEquals(0, taekong.buyVotes)
    }

    @Test
    fun `검색기 통계는 종가 결과가 없으면 0 으로 지어내지 않는다`() {
        val stats = GemsOps.searcherStats(null, emptyList())
        assertEquals(6, stats.size)
        assertTrue(stats.all { it.captured == 0 })
        assertNull(stats.first().avgChange)
    }

    @Test
    fun `검색기 이름을 호기로 읽는다`() {
        assertEquals("1호", GemsOps.unitLabel("dante_256"))
        assertEquals("5호", GemsOps.unitLabel("dante_gonguri"))
        assertEquals("6호", GemsOps.unitLabel("NEWS_ONLY"))
        assertNull(GemsOps.unitLabel(null))
    }
}
