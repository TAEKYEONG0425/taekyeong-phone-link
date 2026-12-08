package com.taekyeong.phonelink

import android.content.Context
import android.content.SharedPreferences

/**
 * All local settings. The Gemini API key never leaves the device except in
 * requests to the Gemini endpoint the owner configured.
 */
object Prefs {
    private const val FILE = "phone_link_prefs"

    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun apiKey(c: Context): String = sp(c).getString("api_key", "") ?: ""
    fun setApiKey(c: Context, v: String) = sp(c).edit().putString("api_key", v.trim()).apply()

    fun model(c: Context): String = sp(c).getString("model", "gemini-2.5-flash") ?: "gemini-2.5-flash"
    fun setModel(c: Context, v: String) = sp(c).edit().putString("model", v).apply()

    fun unlockMinutes(c: Context): Int = sp(c).getInt("unlock_minutes", 5)
    fun setUnlockMinutes(c: Context, v: Int) = sp(c).edit().putInt("unlock_minutes", v).apply()

    fun unlockUntil(c: Context): Long = sp(c).getLong("unlock_until", 0L)
    fun setUnlockUntil(c: Context, v: Long) = sp(c).edit().putLong("unlock_until", v).apply()

    fun eyeOn(c: Context): Boolean = sp(c).getBoolean("eye_on", false)
    fun setEyeOn(c: Context, v: Boolean) = sp(c).edit().putBoolean("eye_on", v).apply()

    fun controlOn(c: Context): Boolean = sp(c).getBoolean("control_on", false)
    fun setControlOn(c: Context, v: Boolean) = sp(c).edit().putBoolean("control_on", v).apply()

    fun stopped(c: Context): Boolean = sp(c).getBoolean("stopped", false)
    fun setStopped(c: Context, v: Boolean) = sp(c).edit().putBoolean("stopped", v).apply()

    fun bubbleOn(c: Context): Boolean = sp(c).getBoolean("bubble_on", true)
    fun setBubbleOn(c: Context, v: Boolean) = sp(c).edit().putBoolean("bubble_on", v).apply()
}
