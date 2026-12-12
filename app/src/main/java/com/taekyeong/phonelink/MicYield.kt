package com.taekyeong.phonelink

import java.util.concurrent.CopyOnWriteArrayList

/**
 * 마이크는 하나 — 홈허브 웹과 「링콩아」 대기가 마이크를 서로 뺏지 않게 하는 양보
 * 장치 (v4.5.0).
 *
 * 대표님 상황: 홈허브 탭에서 웹의 🎤(음성으로 집 제어·대화)를 쓰는 동안, 뒤에서
 * 돌던 호출어 대기가 같은 `AudioRecord`를 잡으려 해 `ERROR_RECOGNIZER_BUSY`가
 * 오가고 **둘 다** 말을 못 알아듣는다.
 *
 * 규칙은 하나다: **웹이 마이크를 잡으면 호출어 대기가 먼저 비켜 주고, 웹이 끝나면
 * 다시 듣는다.**
 *
 * - 웹이 `getUserMedia` 권한을 받는 순간([acquire]) 호출어 서비스는 인식기를 닫고
 *   물러난다 — 마이크를 놓고 기다리므로 웹의 인식이 깨지지 않는다.
 * - 웹 페이지가 다리(`LinkongVoice.micStart()` / `micStop()`)를 부르면 그 말이
 *   정확한 신호다. 페이지가 부르지 않아도 **임차 시간**([LEASE_MS])이 지나면
 *   스스로 풀려 호출어가 다시 듣는다 — 한 번 잡은 채로 영영 귀머거리가 되지 않는다.
 * - 페이지가 명시로 잡아 둔 경우에도 [MAX_HOLD_MS]를 넘기지 않는다.
 *
 * 이 파일에는 안드로이드 클래스가 없다. 점유표([Ledger])는 시계를 인자로 받는
 * 순수한 셈이라 기기 없이 `gradle test`로 검증한다([MicYieldTest]).
 */
object MicYield {

    /** 홈허브 탭의 WebView(와 그 안의 NORR·홈허브 페이지)가 마이크를 쓰는 동안의 점유자. */
    const val OWNER_HOMEHUB = "homehub"

    /** 한 번 잡으면 스스로 놓을 때까지 이만큼 — 페이지가 micStop을 부르지 않아도 풀린다. */
    const val LEASE_MS = 90_000L

    /** 명시로 잡아 둔 점유의 상한 — 영영 귀머거리가 되지 않게. */
    const val MAX_HOLD_MS = 10 * 60_000L

    /**
     * 누가 언제까지 마이크를 쓰는지 적어 두는 표.
     *
     * [now]를 인자로 받으므로 테스트가 시간을 마음대로 옮길 수 있다.
     */
    class Ledger(
        private val leaseMs: Long = LEASE_MS,
        private val maxHoldMs: Long = MAX_HOLD_MS
    ) {
        /** 점유자 → 놓는 시각. */
        private val until = HashMap<String, Long>()

        /** 점유자 → 처음 잡은 시각(상한 계산용). */
        private val from = HashMap<String, Long>()

        /** 마이크를 잡는다. 이미 잡혀 있으면 놓는 시각만 늘린다. 잡은 뒤 "쓰는 중인가". */
        fun acquire(owner: String, now: Long, ms: Long = leaseMs): Boolean {
            val key = owner.trim()
            if (key.isNotEmpty()) {
                val start = from[key] ?: now
                val wanted = now + ms.coerceAtLeast(1L)
                val capped = minOf(wanted, start + maxHoldMs.coerceAtLeast(1L))
                if (capped > (until[key] ?: 0L)) until[key] = capped
                from[key] = start
            }
            prune(now)
            return until.isNotEmpty()
        }

        /** 마이크를 놓는다. 놓은 뒤에도 다른 점유가 남아 있으면 참. */
        fun release(owner: String): Boolean {
            val key = owner.trim()
            until.remove(key)
            from.remove(key)
            return until.isNotEmpty()
        }

        fun releaseAll() {
            until.clear()
            from.clear()
        }

        /** 지금 마이크를 쓰는 중인가 — 만료된 점유는 여기서 지운다. */
        fun held(now: Long): Boolean {
            prune(now)
            return until.isNotEmpty()
        }

        /** 지금 점유자들(만료된 것은 빠진다). */
        fun owners(now: Long): List<String> {
            prune(now)
            return until.keys.sorted()
        }

        /** 만료된 점유를 지운다. 지운 것이 있으면 참(그래서 마이크가 풀렸다는 뜻). */
        fun prune(now: Long): Boolean {
            var dropped = false
            val it = until.entries.iterator()
            while (it.hasNext()) {
                if (it.next().value <= now) {
                    it.remove()
                    dropped = true
                }
            }
            if (dropped) from.keys.retainAll(until.keys)
            return dropped
        }
    }

    /** 점유가 바뀔 때 알림을 받는 쪽(호출어 서비스). */
    interface Listener {
        /** [held]가 참이면 마이크를 비켜 줄 때, 거짓이면 다시 들어도 될 때. */
        fun onMicYield(held: Boolean)
    }

    private val ledger = Ledger()
    private val listeners = CopyOnWriteArrayList<Listener>()

    @Volatile
    private var heldNow = false

    /** 마이크를 잡는다. 돌려주는 값은 "지금 마이크를 쓰는 중인가". */
    fun acquire(owner: String, now: Long = System.currentTimeMillis(), ms: Long = LEASE_MS): Boolean {
        val held = synchronized(ledger) { ledger.acquire(owner, now, ms) }
        announce(held)
        return held
    }

    /** 마이크를 놓는다. 돌려주는 값은 "아직 누군가 쓰고 있는가". */
    fun release(owner: String): Boolean {
        val held = synchronized(ledger) { ledger.release(owner) }
        announce(held)
        return held
    }

    /** 지금 마이크를 쓰는 중인가(만료된 점유는 이 호출에서 정리된다). */
    fun isHeld(): Boolean {
        val held = synchronized(ledger) { ledger.held(System.currentTimeMillis()) }
        // 만료로 풀린 것을 여기에도 반영한다 — 다음에 웹이 다시 잡을 때 '새 점유'로
        // 보여 리스너(호출어 서비스)가 즉시 비켜 줄 수 있게.
        if (!held) heldNow = false
        return held
    }

    /** 지금 점유자들 — 알림 문구에 쓴다. */
    fun holders(): List<String> = synchronized(ledger) { ledger.owners(System.currentTimeMillis()) }

    fun addListener(listener: Listener) {
        if (listeners.none { it === listener }) listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    /** 테스트·정리용 — 점유와 리스너를 모두 비운다. */
    fun reset() {
        synchronized(ledger) { ledger.releaseAll() }
        heldNow = false
        listeners.clear()
    }

    private fun announce(held: Boolean) {
        if (held == heldNow) return
        heldNow = held
        for (listener in listeners) {
            try {
                listener.onMicYield(held)
            } catch (t: Throwable) {
                // 리스너 하나가 죽어도 나머지와 서비스 루프는 계속 간다.
                CrashCatcher.noteGlobal("마이크 양보 알림", t)
            }
        }
    }
}
