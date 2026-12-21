package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BudgetPendingQueueTest {

    private fun payload(index: Int) = """{"source":"android-notification","text":"알림 $index"}"""

    @Test
    fun `큐는 최대 100건까지만 남기고 오래된 것을 버린다`() {
        val store = BudgetMemoryStore()
        val queue = BudgetPendingQueue(store, limit = 100, clock = { 1_000L })

        repeat(105) { queue.add(payload(it)) }

        val items = queue.items()
        assertEquals(100, items.size)
        assertTrue(items.first().payload.contains("알림 5"))
        assertTrue(items.last().payload.contains("알림 104"))
    }

    @Test
    fun `보낸 건은 큐에서 빠진다`() {
        val store = BudgetMemoryStore()
        val queue = BudgetPendingQueue(store)
        val first = queue.add(payload(1))
        val second = queue.add(payload(2))

        queue.remove(first.id)

        val items = queue.items()
        assertEquals(1, items.size)
        assertEquals(second.id, items.first().id)
    }

    @Test
    fun `실패를 기록하면 시도 횟수가 올라간다`() {
        val store = BudgetMemoryStore()
        val queue = BudgetPendingQueue(store)
        val item = queue.add(payload(7))

        queue.markFailed(item.id, "서버에 닿지 않았습니다")
        queue.markFailed(item.id, "다시 실패")

        val saved = queue.items().first()
        assertEquals(2, saved.attempts)
        assertEquals("다시 실패", saved.lastError)
        assertEquals(item.payload, saved.payload)
    }

    @Test
    fun `큐는 순서를 지킨다`() {
        val store = BudgetMemoryStore()
        val queue = BudgetPendingQueue(store)
        queue.add(payload(1))
        queue.add(payload(2))
        queue.add(payload(3))

        val texts = queue.items().map { it.payload }
        assertTrue(texts[0].contains("알림 1"))
        assertTrue(texts[1].contains("알림 2"))
        assertTrue(texts[2].contains("알림 3"))
    }

    @Test
    fun `깨진 저장 값은 비우고 다시 시작한다`() {
        val store = BudgetMemoryStore()
        store.putString(BudgetPendingQueue.KEY, "{이건 JSON이 아니다")

        val queue = BudgetPendingQueue(store)

        assertEquals(0, queue.size())
        queue.add(payload(1))
        assertEquals(1, queue.size())
    }
}
