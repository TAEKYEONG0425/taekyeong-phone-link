package com.taekyeong.phonelink

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 매수 진행·가격 보류·사후 변화 해석 테스트 (v4.9.2).
 *
 * `gems-quant` `pc/entry-repair-20261217` 의 `operator_console/relay.py` `entry_fields()` 가
 * 보내는 모양을 그대로 넣고, 앱이
 *  - `null`(미수신·로딩)과 `[]`(정상 0건)을 구분하는지,
 *  - 같은 종목의 `PRE`·`INTRADAY` 판단을 덮어쓰지 않는지,
 *  - `ESTIMATE` 의 0주를 숨기지 않고, `UNKNOWN`·`NOT_APPLICABLE` 은 수량 null + 사유로 두는지,
 *  - `max_low`·`min_high` 를 정렬해 매수 구간으로 만들지 않는지,
 *  - 미확정 사후 값을 0 이 아니라 `—` 로 두는지
 * 를 기기 없이 확인한다.
 */
class GemsEntryTest {

    private fun json(text: String): JSONObject = JSONObject(text.trimIndent())

    private val reviewA = "a".repeat(64)
    private val reviewB = "b".repeat(64)

    private val system = json(
        """
        {
          "buy_progress_at": "2026-12-18T01:12:30+09:00",
          "buy_progress": [
            {
              "review_id": "$reviewA", "day": "2026-12-17", "phase": "PRE", "symbol": "005930",
              "name": "삼성전자", "score": 67.0,
              "scores": {"GPT": 72, "GEMINI": 68, "taekong": 61},
              "state": "매수 검토", "entry_allowed": true, "status": "공통 구간 확인",
              "buy_low": 71000, "buy_high": 72400,
              "qty_status": "ESTIMATE", "qty_reason": "30초 내 대조 계좌 기준",
              "first_qty": 0, "total_qty": 7,
              "reference_price": 72400, "price_basis": "PLAN_HIGH"
            },
            {
              "review_id": "$reviewB", "day": "2026-12-18", "phase": "INTRADAY", "symbol": "005930",
              "name": "삼성전자", "score": null,
              "scores": {"GPT": 55, "GEMINI": null, "taekong": null},
              "state": "매수 보류", "entry_allowed": false, "status": "태콩 응답 대기",
              "buy_low": null, "buy_high": null,
              "qty_status": "UNKNOWN", "qty_reason": "계좌 대조 전",
              "first_qty": null, "total_qty": null,
              "reference_price": null, "price_basis": null
            },
            {
              "review_id": null, "day": "2026-12-17", "phase": "PRE", "symbol": "000660",
              "name": "SK하이닉스", "score": 71.5,
              "scores": {"GPT": 74, "GEMINI": 70, "taekong": 71},
              "state": "매수 보류", "entry_allowed": false, "status": "진입 목록 밖",
              "buy_low": 180000, "buy_high": 184000,
              "qty_status": "NOT_APPLICABLE", "qty_reason": "진입 대상 밖",
              "first_qty": 0, "total_qty": 0,
              "reference_price": 184000, "price_basis": "TRADE"
            }
          ]
        }
        """
    )

    private val performance = json(
        """
        {
          "price_watch": [
            {
              "review_id": "$reviewA", "day": "2026-12-16", "phase": "PRE", "symbol": "035720",
              "name": "카카오", "score": 64.0, "max_low": 52000, "min_high": 51000,
              "price": 51500, "later_day": null, "later_price": null,
              "change_krw": null, "change_pct": null
            },
            {
              "review_id": "$reviewB", "day": "2026-12-17", "phase": "INTRADAY", "symbol": "035720",
              "name": "카카오", "score": 61.0, "max_low": 49800, "min_high": 50100,
              "price": 50000, "later_day": "2026-12-18", "later_price": 50600,
              "change_krw": 600, "change_pct": 1.2
            }
          ],
          "price_followup": [
            {
              "review_id": "$reviewA", "day": "2026-12-16", "phase": "PRE", "symbol": "035720",
              "outcome": "가격 때문에 보류",
              "price": 51500, "later_day": "2026-12-17", "later_price": 52200,
              "change_krw": 700, "change_pct": 1.36
            },
            {
              "review_id": "$reviewB", "day": "2026-12-17", "phase": "INTRADAY", "symbol": "035720",
              "outcome": "가격 재검토 통과",
              "price": 50000, "later_day": null, "later_price": null,
              "change_krw": null, "change_pct": null
            }
          ]
        }
        """
    )

    @Test
    fun `진입 목록은 갱신 시각과 함께 읽고 0주도 숨기지 않는다`() {
        val feed = GemsOps.progress(system)
        assertTrue(feed.received)
        assertEquals("2026-12-18T01:12:30+09:00", feed.at)
        assertEquals(3, feed.rows!!.size)
        val first = feed.rows!!.first()
        assertEquals("삼성전자", first.name)
        assertEquals("005930", first.review.symbol)
        assertEquals("PRE", first.review.phase)
        assertEquals(72L, first.scores["GPT"])
        assertEquals(61L, first.scores["TAEKONG"])
        assertEquals(67.0, first.score!!, 0.001)
        assertEquals(true, first.entryAllowed)
        assertEquals(71000L, first.buyLow)
        assertEquals("ESTIMATE", first.qty.status)
        assertEquals(0L, first.qty.first)
        assertEquals(7L, first.qty.total)
        assertEquals(72400L, first.qty.referencePrice)
        assertEquals("PLAN_HIGH", first.qty.basis)
    }

    @Test
    fun `ESTIMATE 0주는 0주로 적고 UNKNOWN 은 수량 대신 사유를 적는다`() {
        val rows = GemsOps.progress(system).rows!!
        assertEquals("예상 1차 0주 / 총 7주 · 30초 내 대조 계좌 기준", GemsOps.qtyText(rows[0].qty))
        assertEquals("구간 상단 기준", GemsOps.basisText(rows[0].qty.basis))
        assertNull(rows[1].qty.first)
        assertNull(rows[1].qty.total)
        assertEquals("수량 미확인 · 계좌 대조 전", GemsOps.qtyText(rows[1].qty))
    }

    @Test
    fun `진입 대상 밖은 서버가 0 을 보내도 수량을 만들지 않는다`() {
        val third = GemsOps.progress(system).rows!![2]
        assertEquals("NOT_APPLICABLE", third.qty.status)
        assertNull(third.qty.first)
        assertNull(third.qty.total)
        assertEquals("진입 대상 밖", GemsOps.qtyText(third.qty))
    }

    @Test
    fun `같은 종목의 장전과 장중 판단은 키가 다르다`() {
        val rows = GemsOps.progress(system).rows!!
        val pre = rows.first { it.review.phase == "PRE" && it.review.symbol == "005930" }
        val live = rows.first { it.review.phase == "INTRADAY" && it.review.symbol == "005930" }
        assertNotEquals(pre.review.key, live.review.key)
        assertEquals(reviewA, pre.review.reviewId)
        // review_id 가 없으면 날짜·시간대·종목으로만 구분한다(임의 병합 금지).
        assertEquals("2026-12-17|PRE|000660", rows[2].review.key)
    }

    @Test
    fun `null 은 미수신이고 빈 배열만 0건이다`() {
        val missing = GemsOps.progress(json("""{"buy_progress_at": null}"""))
        assertFalse(missing.received)
        assertNull(missing.rows)

        val nulled = GemsOps.progress(json("""{"buy_progress": null}"""))
        assertFalse(nulled.received)

        val empty = GemsOps.progress(json("""{"buy_progress": [], "buy_progress_at": "2026-12-18T01:00:00+09:00"}"""))
        assertTrue(empty.received)
        assertTrue(empty.empty)
        assertEquals(0, empty.rows!!.size)
    }

    @Test
    fun `가격 보류는 두 값을 뒤집어 구간으로 만들지 않는다`() {
        val rows = GemsOps.watch(performance)!!
        assertEquals(2, rows.size)
        val inverted = rows.first()
        assertEquals(52000L, inverted.maxLow)
        assertEquals(51000L, inverted.minHigh)
        assertTrue(inverted.inverted)
        // 공통 구간이 있는 줄(하단 최댓값 < 상단 최솟값)은 뒤집힘이 아니다.
        assertFalse(rows[1].inverted)
        assertNull(GemsOps.watch(json("""{"price_watch": null}""")))
    }

    @Test
    fun `판단별 사후 변화는 미확정을 0 이 아니라 비워 둔다`() {
        val rows = GemsOps.followup(performance)!!
        assertEquals(2, rows.size)
        val decided = rows.first()
        assertTrue(decided.mark.decided)
        assertEquals("가격 때문에 보류", decided.outcome)
        assertEquals(51500L, decided.mark.price)
        assertEquals(52200L, decided.mark.laterPrice)
        assertEquals("2026-12-17", decided.mark.laterDay)
        assertEquals(700L, decided.mark.changeKrw)
        assertEquals(1.36, decided.mark.changePct!!, 0.0001)

        val pending = rows[1]
        assertFalse(pending.mark.decided)
        assertNull(pending.mark.laterDay)
        assertNull(pending.mark.laterPrice)
        assertNull(pending.mark.changeKrw)
        assertNull(pending.mark.changePct)
    }

    @Test
    fun `모델별 절대상한 chase_cap 을 선호 구간과 따로 읽는다`() {
        val candidate = json(
            """
            {"symbol": "005930", "trade_plan": {"buy_low": 71000, "buy_high": 72400, "stop": 69000, "target": 77000},
             "models": {
               "GPT": {"score": 72, "chase_cap": 73800},
               "GEMINI": {"score": 68, "chase_cap": 74100},
               "TAEKONG": {"score": 61}
             }}
            """
        )
        val caps = GemsOps.chaseCaps(candidate).toMap()
        assertEquals(73800L, caps["GPT"])
        assertEquals(74100L, caps["GEMINI"])
        assertFalse(caps.containsKey("TAEKONG"))
        val votes = GemsOps.votes(candidate)
        assertEquals(73800L, votes.first { it.id == "GPT" }.chaseCap)
        assertNull(votes.first { it.id == "TAEKONG" }.chaseCap)
    }

    @Test
    fun `읽지 못한 줄은 버리되 개수를 남긴다`() {
        val feed = GemsOps.progress(
            json("""{"buy_progress": [{"symbol": null}, {"symbol": "005930", "phase": "PRE"}]}""")
        )
        assertEquals(1, feed.skipped)
        assertEquals(1, feed.rows!!.size)
    }
}
