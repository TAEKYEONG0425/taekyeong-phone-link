package com.taekyeong.phonelink

import org.junit.Assert.*
import org.junit.Test

class GemsClosingReviewTest {
    @Test fun manualIsNotConsensusOrShortlist() {
        val scan=GemsScan.closingScan("""{"day":"2026-12-15","manual_reviews":[
        {"symbol":"000001","day":"2026-12-15","phase":"manual","authority":"NONE",
         "models":{"GPT":{"score":0,"reason":"관망"},"TAEKONG":{"score":65,"reason":"거래량"}}},
        {"symbol":"000002","day":"2026-12-14","phase":"manual","authority":"NONE"},
        {"symbol":"000003","day":"2026-12-15","phase":"manual","authority":"ORDER"}]}""")
        assertEquals(setOf("000001"),scan.manual.keys)
        assertEquals(setOf(0L,65L),scan.manual.getValue("000001").models.map { it.score }.toSet())
        assertTrue(scan.reviews.isEmpty() && scan.shortlist.isEmpty())
    }

    @Test fun sameCloseAfterMidnightKeepsAllReasons() {
        val scan=GemsScan.closingScan("""{"day":"2026-12-15","close":[],"reviews":[
          {"symbol":"000001","day":"2026-12-15","phase":"closing_candidates","state":"매수 보류",
           "score":61.33,"updated":"2026-12-16T00:01:03+09:00","models":{
            "GPT":{"score":48,"verdict":"관망","reason":"저항"},
            "GEMINI":{"score":64,"reason":"추세"},"TAEKONG":{"score":72,"reason":"거래량"}}},
          {"symbol":"000001","day":"2026-12-15","phase":"close_opinion","models":{"GPT":{"score":11}}},
          {"symbol":"000001","day":"2026-12-16","phase":"closing_candidates","models":{"TAEKONG":{"score":99}}},
          {"symbol":"000002","day":"2026-12-15","phase":"intraday_candidates","models":{"GPT":{"score":1}}}
        ]}""")
        val view=scan.reviews.getValue("000001")
        assertEquals(setOf("000001"),scan.reviews.keys)
        assertEquals(61.33,view.consensus!!,0.001)
        assertEquals("매수 보류",view.state)
        assertEquals("관망",view.models.first { it.id=="GPT" }.verdict)
        assertEquals(setOf(48L,64L,72L),view.models.map { it.score }.toSet())
        assertEquals(setOf("저항","추세","거래량"),view.models.map { it.reason }.toSet())
    }

    @Test fun missingOrPartialIsNotConsensus() {
        assertTrue(GemsScan.closingScan("""{"day":"2026-12-15","close":[]}""").reviews.isEmpty())
        val review=GemsScan.closingScan("""{"day":"2026-12-15","reviews":[
        {"day":"2026-12-15","symbol":"000001","phase":"close_opinion","analysis_status":"한 모델만 유효",
        "models":{"GPT":{"score":0,"reason":"대기"}}}]}""").reviews.getValue("000001")
        assertNull(review.consensus)
        assertEquals(0L,review.models.single().score)
        assertTrue(review.opinionOnly)
    }
}
