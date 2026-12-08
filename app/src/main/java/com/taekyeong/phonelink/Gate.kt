package com.taekyeong.phonelink

import android.content.Context

/**
 * The single gate. v4.0.0 has no timer and no fingerprint: while the
 * accessibility service is on and the owner has not pressed ⏸, reading and
 * acting are allowed as before. The only thing that closes the gate is the
 * owner's own pause, and only the owner's ▶ opens it again — nothing in the AI
 * loop can call [resume].
 */
object Gate {

    fun isPaused(c: Context): Boolean = Prefs.isPaused(c)

    /** The ⏸ / ▶ button: the one switch that rests the assistant. */
    fun pause(c: Context) {
        Prefs.setPaused(c, true)
        Prefs.setChatMode(c, Prefs.chatMode(c))
    }

    fun resume(c: Context) {
        Prefs.setPaused(c, false)
    }

    fun canRead(c: Context): Boolean = !isPaused(c)

    fun canControl(c: Context): Boolean = !isPaused(c)

    fun statusText(c: Context): String =
        if (isPaused(c)) "일시정지 — ▶ 재개를 누르면 바로 동작" else "활성 · 접근성이 켜져 있는 동안 계속 동작"
}
