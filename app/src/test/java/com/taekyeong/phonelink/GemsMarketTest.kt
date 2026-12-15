package com.taekyeong.phonelink

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class GemsMarketTest {
    @Test fun newestFirstQuotesBecomeAnAscendingSeries() {
        val rows = Market.KOSPI.parse("""[
            {"localTradedAt":"2026-12-14","closePrice":"2,000.45","fluctuationsRatio":"-1.10"},
            {"localTradedAt":"2026-12-11","closePrice":"2022.70"}
        ]""")
        assertEquals(listOf(2022.70, 2000.45), rows.map { it.price })
        assertNull(rows.first().change)
        assertEquals(-1.1, rows.last().change!!, 0.00001)
    }

    @Test fun correctLocalSessionAndCurrencyUnit() {
        val body = """[{"localTradedAt":"2026-12-15T06:53:31+09:00","closePrice":"810.00"}]"""
        assertEquals(LocalDate.of(2026, 12, 14), Market.SP500.parse(body).single().day)
        assertEquals(LocalDate.of(2026, 12, 15), Market.JPY.parse(body).single().day)
        assertEquals("100 JPY", Market.JPY.unit)
        assertEquals(810.0, Market.JPY.parse(body).single().price, 0.0)
    }

    @Test fun rejectBrokenOrAmbiguousPrices() {
        val sample = """{"localTradedAt":"2026-12-14","closePrice":"100"}"""
        for (body in listOf("[]", "error", "[$sample,$sample]", "[$sample]".replace("100", "NaN"),
            "[$sample]".replace("100", "0"), "[$sample]".replace("closePrice", "missing"))) {
            assertTrue(runCatching { Market.KOSDAQ.parse(body) }.isFailure)
        }
    }

    @Test fun bothCandidateViewsUseOnlyLatestRealCloses() {
        val body = """{"candidates":[
            {"symbol":"001234","last_closes":[500,560,570,580,590,"1,000"]},
            {"symbol":"002345","last_closes":[510,null,545]},
            {"symbol":"003456"}]}"""
        val expected = listOf(listOf(560L,570L,580L,590L,1000L), emptyList(), emptyList())
        assertEquals(expected, GemsJson.candidates(body).items.map { it.lastCloses })
        assertEquals(expected, GemsJson.intraday(body)!!.items.map { it.lastCloses })
    }

    @Test fun onlyExplicitRealizedAmountsFeedTheChart() {
        val body = """{"by_day":[
           {"day":"2026-12-11","pnl":-410},
           {"day":"2026-12-14","net_realized":0},
           {"day":"2026-12-15","value":25,"pct":"25%"}]}"""
        assertEquals(listOf(-410L, 0L, null), GemsJson.performance(body)!!.items.map { it.realizedWon })
    }
}
