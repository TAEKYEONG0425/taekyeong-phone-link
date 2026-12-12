package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 마이크 양보 점유표 테스트 (v4.5.0).
 *
 * 기기가 필요 없다 — [MicYield.Ledger]는 시계를 인자로 받는 순수한 셈이다.
 *
 *     gradle test
 *
 * 지켜야 할 것: 웹이 마이크를 잡으면 호출어 대기가 **즉시** 비켜 줄 것, 웹이 놓으면
 * 다시 들을 것, 페이지가 micStop을 부르지 않아도 **임차 시간**이 지나면 풀릴 것,
 * 그리고 한 번 잡은 채로 영영 귀머거리가 되지 않을 것(상한).
 */
class MicYieldTest {

    private val t0 = 1_000_000L

    private lateinit var ledger: MicYield.Ledger

    @Before
    fun setUp() {
        ledger = MicYield.Ledger(leaseMs = 90_000L, maxHoldMs = 600_000L)
    }

    @Test
    fun `잡으면 쓰는 중이 된다`() {
        assertFalse(ledger.held(t0))
        assertTrue(ledger.acquire(MicYield.OWNER_HOMEHUB, t0))
        assertTrue(ledger.held(t0))
        assertEquals(listOf(MicYield.OWNER_HOMEHUB), ledger.owners(t0))
    }

    @Test
    fun `놓으면 다시 들을 수 있다`() {
        ledger.acquire(MicYield.OWNER_HOMEHUB, t0)
        assertFalse(ledger.release(MicYield.OWNER_HOMEHUB))
        assertFalse(ledger.held(t0))
        assertTrue(ledger.owners(t0).isEmpty())
    }

    @Test
    fun `임차 시간이 지나면 스스로 풀린다`() {
        // 페이지가 micStop을 부르지 않아도 호출어가 다시 들어야 한다.
        ledger.acquire(MicYield.OWNER_HOMEHUB, t0)
        assertTrue(ledger.held(t0 + 89_999L))
        assertFalse(ledger.held(t0 + 90_000L))
    }

    @Test
    fun `다시 잡으면 임차 시간이 늘어난다`() {
        ledger.acquire(MicYield.OWNER_HOMEHUB, t0)
        ledger.acquire(MicYield.OWNER_HOMEHUB, t0 + 60_000L)
        assertTrue(ledger.held(t0 + 120_000L))
        assertFalse(ledger.held(t0 + 150_000L))
    }

    @Test
    fun `계속 다시 잡아도 상한을 넘기지 않는다`() {
        // 페이지가 30초마다 "아직 쓴다"고 다시 잡아도 10분을 넘기지 못한다 — 영영 귀머거리가 되지 않게.
        var now = t0
        ledger.acquire(MicYield.OWNER_HOMEHUB, now, ms = 60_000L)
        repeat(19) {
            now += 30_000L
            assertTrue("상한 전에는 계속 쓰는 중", ledger.held(now))
            ledger.acquire(MicYield.OWNER_HOMEHUB, now, ms = 60_000L)
        }
        assertFalse(ledger.held(t0 + 600_000L))
    }

    @Test
    fun `다른 점유자가 남아 있으면 놓아도 아직 쓰는 중`() {
        ledger.acquire(MicYield.OWNER_HOMEHUB, t0)
        ledger.acquire("page", t0)
        assertTrue(ledger.release(MicYield.OWNER_HOMEHUB))
        assertTrue(ledger.held(t0))
        assertFalse(ledger.release("page"))
        assertFalse(ledger.held(t0))
    }

    @Test
    fun `빈 이름은 무시한다`() {
        assertFalse(ledger.acquire("", t0))
        ledger.acquire(MicYield.OWNER_HOMEHUB, t0)
        assertTrue(ledger.acquire("   ", t0))
        assertEquals(listOf(MicYield.OWNER_HOMEHUB), ledger.owners(t0))
    }

    @Test
    fun `만료 정리는 지운 것이 있을 때만 참`() {
        ledger.acquire(MicYield.OWNER_HOMEHUB, t0)
        assertFalse(ledger.prune(t0 + 10L))
        assertTrue(ledger.prune(t0 + 90_000L))
    }

    @Test
    fun `모두 놓으면 빈 표`() {
        ledger.acquire(MicYield.OWNER_HOMEHUB, t0)
        ledger.acquire("page", t0)
        ledger.releaseAll()
        assertFalse(ledger.held(t0))
    }

    // ------------------------------------------------------------ 서비스 쪽 신호

    @Test
    fun `잡고 놓을 때 리스너가 한 번씩 불린다`() {
        MicYield.reset()
        val heard = ArrayList<Boolean>()
        val listener = object : MicYield.Listener {
            override fun onMicYield(held: Boolean) {
                heard.add(held)
            }
        }
        MicYield.addListener(listener)
        try {
            MicYield.acquire(MicYield.OWNER_HOMEHUB)
            MicYield.acquire(MicYield.OWNER_HOMEHUB) // 같은 점유 — 두 번 부르지 않는다
            MicYield.release(MicYield.OWNER_HOMEHUB)
            MicYield.release(MicYield.OWNER_HOMEHUB) // 이미 풀림 — 두 번 부르지 않는다
            assertEquals(listOf(true, false), heard)
        } finally {
            MicYield.removeListener(listener)
            MicYield.reset()
        }
    }
}
