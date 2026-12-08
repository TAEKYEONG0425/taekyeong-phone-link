package com.taekyeong.phonelink

import android.content.Context
import android.content.SharedPreferences

/**
 * All local settings. The Gemini API key never leaves the device except in
 * requests to the Gemini endpoint the owner configured.
 */
object Prefs {
    private const val FILE = "phone_link_prefs"

    /**
     * The model the API serves to new callers right now. Older builds shipped
     * "gemini-2.5-flash", which the API answers with a 404 for new users.
     */
    const val DEFAULT_MODEL = "gemini-3.5-flash-lite"

    /** Models the API has retired for new callers; a saved value is moved on. */
    private val retiredModels = setOf("gemini-2.5-flash")

    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun apiKey(c: Context): String = sp(c).getString("api_key", "") ?: ""
    fun setApiKey(c: Context, v: String) = sp(c).edit().putString("api_key", v.trim()).apply()

    /**
     * Moves a saved model name that the API no longer serves to the current
     * default. Runs once per install; after that the owner's own choice stands.
     */
    fun migrate(c: Context) {
        val s = sp(c)
        if (s.getBoolean("model_migrated_v2", false)) return
        val saved = s.getString("model", null)?.trim().orEmpty()
        val target = if (saved.isEmpty() || saved.lowercase() in retiredModels) {
            DEFAULT_MODEL
        } else {
            saved
        }
        s.edit().putString("model", target).putBoolean("model_migrated_v2", true).apply()
    }

    fun model(c: Context): String {
        val v = sp(c).getString("model", DEFAULT_MODEL)?.trim().orEmpty()
        return if (v.isEmpty()) DEFAULT_MODEL else v
    }

    fun setModel(c: Context, v: String) =
        sp(c).edit().putString("model", v.trim()).putBoolean("model_migrated_v2", true).apply()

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
