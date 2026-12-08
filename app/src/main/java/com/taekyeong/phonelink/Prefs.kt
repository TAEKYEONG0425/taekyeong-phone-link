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
     * The model tried first. The Gemini 4 line is what this device's key serves
     * today, and hydrogen is the one that keeps high thinking on for free and
     * paid tiers alike — the quality that makes a several-step 신청 flow land.
     * A key that may not call it answers 404/403 and [FALLBACK_MODELS] takes
     * over automatically.
     */
    const val DEFAULT_MODEL = "gemini-4-hydrogen"

    /** Every model offered in the app's own picker, best first. */
    val MODEL_CHOICES = listOf(
        "gemini-4-neon",
        "gemini-4-hydrogen",
        "gemini-4-carbon",
        "gemini-3.5-flash-lite",
        "gemini-2.5-pro"
    )

    /**
     * Tried in order when the name before it answers 404 or 403 (a model this
     * key cannot call). The owner's own pick is never overwritten unless it
     * fails; then the safe pair below carries the work.
     */
    val FALLBACK_MODELS = listOf("gemini-4-hydrogen", "gemini-3.5-flash-lite")

    /** Models the API has retired for new callers; a saved value is moved on. */
    private val retiredModels = setOf("gemini-2.5-flash", "gemini-2.0-flash")

    /** Screenshot placement that last worked; -1 means it was never decided. */
    const val VISION_UNSET = -1

    /** Image inside `functionResponse.parts` — the documented shape. */
    const val VISION_IN_RESPONSE = 0

    /** Image beside `functionResponse`, in the same user turn. */
    const val VISION_SIBLING = 1

    /** No images at all: the API refused both shapes. */
    const val VISION_TEXT = 2

    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun apiKey(c: Context): String = sp(c).getString("api_key", "") ?: ""
    fun setApiKey(c: Context, v: String) = sp(c).edit().putString("api_key", v.trim()).apply()

    /**
     * Moves a saved model name that the API no longer serves, or the old
     * speed-first default, to the current default. Runs once per install;
     * after that the owner's own choice stands.
     */
    fun migrate(c: Context) {
        val s = sp(c)
        if (!s.getBoolean("model_migrated_v3", false)) {
            val saved = s.getString("model", null)?.trim().orEmpty()
            val legacyDefault = saved.equals("gemini-3.5-flash-lite", ignoreCase = true)
            val target = if (saved.isEmpty() || legacyDefault || saved.lowercase() in retiredModels) {
                DEFAULT_MODEL
            } else {
                saved
            }
            s.edit()
                .putString("model", target)
                .putBoolean("model_migrated_v2", true)
                .putBoolean("model_migrated_v3", true)
                .apply()
            return
        }
        if (!s.getBoolean("model_migrated_v2", false)) {
            val saved = s.getString("model", null)?.trim().orEmpty()
            val target = if (saved.isEmpty() || saved.lowercase() in retiredModels) {
                DEFAULT_MODEL
            } else {
                saved
            }
            s.edit().putString("model", target).putBoolean("model_migrated_v2", true).apply()
        }
    }

    fun model(c: Context): String {
        val v = sp(c).getString("model", DEFAULT_MODEL)?.trim().orEmpty()
        return if (v.isEmpty()) DEFAULT_MODEL else v
    }

    fun setModel(c: Context, v: String) =
        sp(c).edit().putString("model", v.trim()).putBoolean("model_migrated_v2", true).apply()

    /**
     * Where a screenshot rides in the request: 0 = inside
     * `functionResponse.parts`, 1 = beside `functionResponse`, 2 = no images.
     * Learned from the API's own answers, so a model that refuses one shape is
     * never asked for it again.
     */
    fun visionMode(c: Context): Int = sp(c).getInt("vision_mode", VISION_UNSET)

    fun setVisionMode(c: Context, v: Int) = sp(c).edit().putInt("vision_mode", v).apply()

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
