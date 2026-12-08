package com.taekyeong.phonelink

import android.content.Context

/**
 * The single safety gate. Reading and acting are possible only inside a
 * biometric unlock window that the phone owner opened, and only while the
 * stop button has not been pressed. Nothing in the AI loop can widen this:
 * unlock() is called from the biometric prompt and the bubble's owner-only
 * gesture, stop() from the owner-facing stop control.
 */
object Gate {
    fun isUnlocked(c: Context): Boolean = Prefs.unlockUntil(c) > System.currentTimeMillis()

    fun remainMs(c: Context): Long =
        (Prefs.unlockUntil(c) - System.currentTimeMillis()).coerceAtLeast(0L)

    fun unlock(c: Context, minutes: Int) {
        Prefs.setUnlockUntil(c, System.currentTimeMillis() + minutes * 60_000L)
        Prefs.setStopped(c, false)
    }

    fun lock(c: Context) {
        Prefs.setUnlockUntil(c, 0L)
        Prefs.setControlOn(c, false)
    }

    /** Owner pressed stop: everything is refused until a new biometric unlock. */
    fun stop(c: Context) {
        Prefs.setStopped(c, true)
        Prefs.setControlOn(c, false)
    }

    fun canRead(c: Context): Boolean =
        Prefs.eyeOn(c) && !Prefs.stopped(c) && isUnlocked(c)

    fun canControl(c: Context): Boolean = canRead(c) && Prefs.controlOn(c)

    fun statusText(c: Context): String = when {
        Prefs.stopped(c) -> "정지됨 — 재개는 생체 해제로만"
        !Prefs.eyeOn(c) -> "눈(보기) 꺼짐 — 화면 읽기 불가"
        !isUnlocked(c) -> "잠김 — 생체 해제가 필요합니다"
        !Prefs.controlOn(c) -> "해제됨 · 보기 전용 (${remainMs(c) / 1000}초)"
        else -> "해제됨 · 보기+제어 (${remainMs(c) / 1000}초 남음)"
    }
}
