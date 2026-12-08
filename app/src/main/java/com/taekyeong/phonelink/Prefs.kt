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
        migrateModels(c)
        migrateUnlock(c)
    }

    private fun migrateModels(c: Context) {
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

    /**
     * A window of 5, 10, 15 or 60 minutes was the old set. A session that ends
     * in the middle of an errand is the complaint this fixes, so every value
     * under half an hour is raised once. 0 already means "keep until I lock"
     * and is left alone.
     */
    private fun migrateUnlock(c: Context) {
        val s = sp(c)
        if (s.getBoolean("unlock_migrated_v4", false)) return
        val saved = s.getInt("unlock_minutes", DEFAULT_UNLOCK_MINUTES)
        val target = if (saved in 1 until DEFAULT_UNLOCK_MINUTES) DEFAULT_UNLOCK_MINUTES else saved
        s.edit()
            .putInt("unlock_minutes", target)
            .putBoolean("unlock_migrated_v4", true)
            .apply()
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

    /** Half an hour by default; 0 means "keep until the owner locks". */
    const val DEFAULT_UNLOCK_MINUTES = 30

    fun unlockMinutes(c: Context): Int = sp(c).getInt("unlock_minutes", DEFAULT_UNLOCK_MINUTES)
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

    // ------------------------------------------------------- 태경비서방 연동

    /**
     * The 태경비서 room this app can read. Address and room code are ordinary
     * coordinates and stay here as defaults; the room key is a credential and
     * never appears in the source of this public repository — the owner pastes
     * it into the settings screen, where it lands in SharedPreferences on this
     * phone only.
     */
    const val OFFICE_BASE_DEFAULT = "https://taekyeong-office.xorud8584000.workers.dev"
    const val OFFICE_ROOM_DEFAULT = "nzUwvAgFXRMC"

    fun officeBase(c: Context): String =
        sp(c).getString("office_base", OFFICE_BASE_DEFAULT)?.trim().orEmpty()
            .ifEmpty { OFFICE_BASE_DEFAULT }

    fun setOfficeBase(c: Context, v: String) = sp(c).edit()
        .putString("office_base", v.trim().ifEmpty { OFFICE_BASE_DEFAULT })
        .apply()

    fun officeRoom(c: Context): String =
        sp(c).getString("office_room", OFFICE_ROOM_DEFAULT)?.trim().orEmpty()
            .ifEmpty { OFFICE_ROOM_DEFAULT }

    fun setOfficeRoom(c: Context, v: String) = sp(c).edit()
        .putString("office_room", v.trim().ifEmpty { OFFICE_ROOM_DEFAULT })
        .apply()

    /** Only the parsed `amk_…` key is stored, never the pasted link around it. */
    fun officeKey(c: Context): String = sp(c).getString("office_key", "") ?: ""

    fun setOfficeKey(c: Context, v: String) =
        sp(c).edit().putString("office_key", OfficeKey.parse(v)).apply()

    fun clearOfficeKey(c: Context) = sp(c).edit().remove("office_key").apply()

    /** Where this phone stopped reading the room; 0 means it never read it. */
    fun officeSince(c: Context): Long = sp(c).getLong("office_since", 0L)
    fun setOfficeSince(c: Context, v: Long) = sp(c).edit().putLong("office_since", v).apply()

    /** This participant's own name in the room, so the panel can mark its lines. */
    fun officeMe(c: Context): String = sp(c).getString("office_me", "") ?: ""
    fun setOfficeMe(c: Context, v: String) = sp(c).edit().putString("office_me", v).apply()

    /** The last message list this phone read, so a repeated ask still has it. */
    fun officeCache(c: Context): String = sp(c).getString("office_cache", "") ?: ""
    fun setOfficeCache(c: Context, v: String) = sp(c).edit().putString("office_cache", v).apply()

    fun officeCacheAt(c: Context): Long = sp(c).getLong("office_cache_at", 0L)
    fun setOfficeCacheAt(c: Context, v: Long) = sp(c).edit().putLong("office_cache_at", v).apply()

    /**
     * Whether the model accepts `thinkingConfig.thinkingLevel`. Learned from the
     * API itself: a 400 on a request that carried it turns it off for good, so
     * a model that refuses it is never slowed down by the retry again.
     */
    fun thinkingOk(c: Context): Boolean = sp(c).getBoolean("thinking_ok", true)
    fun setThinkingOk(c: Context, v: Boolean) = sp(c).edit().putBoolean("thinking_ok", v).apply()

    // ------------------------------------------------------- 금융 가드 기록

    /**
     * The last 20 moments the finance guard stopped something, newest first, as
     * one JSON array. Each item is `{at, why, pkg, app}`; this is a log for the
     * owner to read, never an input to the model.
     */
    fun guardLog(c: Context): String = sp(c).getString("guard_log", "[]") ?: "[]"
    fun setGuardLog(c: Context, v: String) = sp(c).edit().putString("guard_log", v).apply()

    // --------------------------------------------------------- 패널 표시 설정

    /** Chat panel opacity, 0.30–1.00, applied live and kept between opens. */
    fun panelAlpha(c: Context): Float = sp(c).getFloat("panel_alpha", 1f).coerceIn(0.3f, 1f)
    fun setPanelAlpha(c: Context, v: Float) =
        sp(c).edit().putFloat("panel_alpha", v.coerceIn(0.3f, 1f)).apply()

    /** Height of the message area in dp; 0 means "use the screen-ratio default". */
    fun panelLogDp(c: Context): Int = sp(c).getInt("panel_log_dp", 0).coerceIn(0, 900)
    fun setPanelLogDp(c: Context, v: Int) =
        sp(c).edit().putInt("panel_log_dp", v.coerceIn(0, 900)).apply()

    /** Which side the panel is talking to: "gemini" or "office". */
    fun chatMode(c: Context): String = sp(c).getString("chat_mode", "gemini") ?: "gemini"
    fun setChatMode(c: Context, v: String) =
        sp(c).edit().putString("chat_mode", if (v == "office") "office" else "gemini").apply()

    // -------------------------------------------------- Gemini 사용량 (표시용)

    /** Local calendar day of the counters below, `YYYY-MM-DD`. */
    fun usageDay(c: Context): String = sp(c).getString("usage_day", "") ?: ""

    /** Input tokens spent today; 0 once the local date has moved on. */
    fun usageTodayIn(c: Context): Long =
        if (usageDay(c) == Usage.today()) sp(c).getLong("usage_today_in", 0L) else 0L

    /** Output tokens (answer + thoughts) spent today. */
    fun usageTodayOut(c: Context): Long =
        if (usageDay(c) == Usage.today()) sp(c).getLong("usage_today_out", 0L) else 0L

    fun usageTodayMicroUsd(c: Context): Long =
        if (usageDay(c) == Usage.today()) sp(c).getLong("usage_today_usd", 0L) else 0L

    fun usageTotalIn(c: Context): Long = sp(c).getLong("usage_total_in", 0L)
    fun usageTotalOut(c: Context): Long = sp(c).getLong("usage_total_out", 0L)
    fun usageTotalMicroUsd(c: Context): Long = sp(c).getLong("usage_total_usd", 0L)

    /**
     * Adds one answer's usage to today's and to the running total. The day is
     * rolled over here, so the first answer after midnight starts today at zero
     * while the total keeps growing.
     */
    fun addUsage(c: Context, inTokens: Long, outTokens: Long, microUsd: Long) {
        val s = sp(c)
        val today = Usage.today()
        val sameDay = s.getString("usage_day", "") == today
        val todayIn = (if (sameDay) s.getLong("usage_today_in", 0L) else 0L) + inTokens
        val todayOut = (if (sameDay) s.getLong("usage_today_out", 0L) else 0L) + outTokens
        val todayUsd = (if (sameDay) s.getLong("usage_today_usd", 0L) else 0L) + microUsd
        s.edit()
            .putString("usage_day", today)
            .putLong("usage_today_in", todayIn)
            .putLong("usage_today_out", todayOut)
            .putLong("usage_today_usd", todayUsd)
            .putLong("usage_total_in", s.getLong("usage_total_in", 0L) + inTokens)
            .putLong("usage_total_out", s.getLong("usage_total_out", 0L) + outTokens)
            .putLong("usage_total_usd", s.getLong("usage_total_usd", 0L) + microUsd)
            .apply()
    }

    /** The reset button: today and the running total both start again at zero. */
    fun resetUsage(c: Context) {
        sp(c).edit()
            .putString("usage_day", Usage.today())
            .putLong("usage_today_in", 0L)
            .putLong("usage_today_out", 0L)
            .putLong("usage_today_usd", 0L)
            .putLong("usage_total_in", 0L)
            .putLong("usage_total_out", 0L)
            .putLong("usage_total_usd", 0L)
            .apply()
    }
}
