package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class BudgetIngestLogTest {

    private val seoul = TimeZone.getTimeZone("Asia/Seoul")

    @Test
    fun `최근 기록은 새것이 위로 오고 10건까지만 남는다`() {
        val store = BudgetMemoryStore()
        var now = 1_000L
        val log = BudgetIngestLog(store, limit = 10, clock = { now })

        repeat(12) { index ->
            now += 60_000L
            log.add(BudgetIngestLog.STATUS_SENT, "알림 $index", "저장됨")
        }

        val entries = log.entries()
        assertEquals(10, entries.size)
        assertEquals("알림 11", entries.first().summary)
        assertEquals("알림 2", entries.last().summary)
    }

    @Test
    fun `기록은 상태 아이콘과 시각으로 보인다`() {
        val store = BudgetMemoryStore()
        val log = BudgetIngestLog(store, clock = { 1_797_120_720_000L }) // 2026-12-13 09:12 KST

        log.add(BudgetIngestLog.STATUS_SENT, "삼성카드 스타벅스 5,600원 승인", "스타벅스 5,600원")
        log.add(BudgetIngestLog.STATUS_FAILED, "삼성페이 결제 12,000원", "서버에 닿지 않았습니다")

        val text = log.displayText(seoul)
        assertTrue(text.startsWith("⚠ 09:12"))
        assertTrue(text.contains("✔ 09:12"))
        assertTrue(text.contains("서버에 닿지 않았습니다"))
    }

    @Test
    fun `기록이 없으면 안내 문구를 보여 준다`() {
        val log = BudgetIngestLog(BudgetMemoryStore())
        assertEquals("아직 기록이 없습니다.", log.displayText(seoul))
    }
}
