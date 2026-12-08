package com.taekyeong.phonelink

import android.content.ComponentName
import android.content.Context
import android.appwidget.AppWidgetManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 홈 화면 위젯이 보여 주는 것과, 그 값을 채우는 자리.
 *
 * 위젯은 화면이 아니라 **창 밖의 RemoteViews**라서, 앱이 살아 있는지와 상관없이
 * 마지막으로 저장된 값만 그린다. 그래서 값은 모두 `linkong_widget`이라는 작은
 * SharedPreferences 한 곳에 문자열로 남기고, 값이 바뀌면 [update]가 위젯을 다시
 * 그린다.
 *
 * 확장 지점은 [setSlot] 하나다. 지금 중앙 칸은 AI의 마지막 한 줄(최근 요약)이지만,
 * 대표님이 나중에 "오늘 남은 체험단 수", "방 새 글 수" 같은 다른 정보를 꽂고
 * 싶으면 [setSlot]을 부르는 곳만 바꾸면 된다 — 레이아웃과 갱신 규칙은 그대로다.
 */
object WidgetState {
    private const val FILE = "linkong_widget"
    private const val KEY_SLOT = "slot"
    private const val KEY_AT = "slot_at"
    private const val KEY_REFRESHED = "refreshed_at"

    /** 중앙 칸이 비어 있을 때의 한 줄. */
    const val EMPTY_LINE = "아직 요약이 없습니다 · AI에게 말을 걸어 보세요"

    private fun sp(c: Context) = c.applicationContext
        .getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** 중앙 커스텀 슬롯의 현재 글. */
    fun slot(c: Context): String = sp(c).getString(KEY_SLOT, "") ?: ""

    /** 중앙 슬롯에 넣을 글 — 나중에 다른 정보로 바꿀 때 쓰는 유일한 문. */
    fun setSlot(c: Context, text: String) {
        val one = WidgetText.oneLine(text, WidgetText.SLOT_MAX)
        sp(c).edit()
            .putString(KEY_SLOT, one)
            .putLong(KEY_AT, System.currentTimeMillis())
            .apply()
        update(c)
    }

    /** 슬롯이 마지막으로 바뀐 시각. */
    fun slotAt(c: Context): Long = sp(c).getLong(KEY_AT, 0L)

    /** 새로고침 버튼을 누른 시각. */
    fun refreshedAt(c: Context): Long = sp(c).getLong(KEY_REFRESHED, 0L)

    /**
     * AI가 한 줄 말할 때마다 중앙 칸을 그 줄로 바꾼다. [AgentEngine.ui]에서만
     * 불린다 — 위젯은 주인이 앱을 안 보고 있을 때 쓰는 화면이라, 마지막으로 한
     * 말이 곧 "요즘 무슨 일이 있었는지"다.
     */
    fun noteLine(c: Context, text: String) {
        try {
            val one = WidgetText.oneLine(text, WidgetText.SLOT_MAX)
            if (one.isEmpty()) return
            sp(c).edit()
                .putString(KEY_SLOT, one)
                .putLong(KEY_AT, System.currentTimeMillis())
                .apply()
            update(c)
        } catch (t: Throwable) {
            CrashCatcher.note(c, "위젯 줄", t)
        }
    }

    /** 새로고침: 시각을 남기고 다시 그린다(값 자체는 앱이 쓰는 것을 그대로 읽는다). */
    fun refresh(c: Context) {
        sp(c).edit().putLong(KEY_REFRESHED, System.currentTimeMillis()).apply()
        update(c)
    }

    /** 헤더에 붙는 상태 한 마디. */
    fun status(c: Context): String = WidgetText.status(
        paused = Prefs.isPaused(c),
        listening = WakeWordService.isRunning(),
        working = AgentEngine.isRunning()
    )

    /** 위젯 한 장을 그릴 때 필요한 모든 값. */
    fun snapshot(c: Context, now: Long = System.currentTimeMillis()): Snapshot {
        val at = maxOf(slotAt(c), refreshedAt(c))
        return Snapshot(
            status = status(c),
            line = slot(c).ifBlank { EMPTY_LINE },
            whenText = WidgetText.ago(now, at),
            voiceHint = if (WakeWordService.isRunning()) "「${WakeWord.DISPLAY}」 부르면 듣습니다"
            else "🎤를 누르면 바로 듣습니다"
        )
    }

    data class Snapshot(
        val status: String,
        val line: String,
        val whenText: String,
        val voiceHint: String
    )

    /** 배치된 모든 위젯을 지금 값으로 다시 그린다. 위젯이 없으면 아무 일도 없다. */
    fun update(c: Context) {
        try {
            LinkongWidgetProvider.updateAll(c.applicationContext)
        } catch (t: Throwable) {
            CrashCatcher.note(c, "위젯 갱신", t)
        }
    }

    /** 위젯이 하나라도 바탕화면에 있는지 — 설정 화면의 안내에 쓴다. */
    fun placed(c: Context): Boolean = try {
        val mgr = AppWidgetManager.getInstance(c)
        val ids = mgr.getAppWidgetIds(ComponentName(c, LinkongWidgetProvider::class.java))
        ids != null && ids.isNotEmpty()
    } catch (t: Throwable) {
        false
    }
}

/**
 * 위젯 글 다듬기 — 순수 Kotlin이라 기기 없이 테스트한다(`WidgetTextTest`).
 *
 * RemoteViews의 TextView는 줄바꿈을 예쁘게 못 자르고, 말풍선에 들어오는 AI의
 * 줄은 이모지·여러 줄·긴 목록이 섞여 있다. 위젯에는 **한 줄**만 들어가므로
 * 여기서 공백을 하나로 접고, 길면 말줄임표로 자른다.
 */
object WidgetText {
    /** 중앙 슬롯에 들어가는 최대 글자 수(4×2 카드 기준). */
    const val SLOT_MAX = 52

    /** 상태 줄에 들어가는 최대 글자 수. */
    const val STATUS_MAX = 18

    private val spaces = Regex("\\s+")

    /**
     * 여러 줄·이모지 접두를 한 줄로: "💬 안녕\n두 번째" → "안녕 두 번째".
     * AI의 줄 앞에 붙는 표시(💬 🗣 ⚠️ ✅ ↩️)는 위젯에서 뜻이 없으므로 뗀다.
     */
    fun oneLine(text: String, max: Int = SLOT_MAX): String {
        var s = text.replace("\r", " ").replace("\n", " ")
        s = s.trim()
        s = s.removePrefix("💬").removePrefix("🗣").removePrefix("⚠️").trim()
        s = spaces.replace(s, " ")
        if (s.length <= max) return s
        val cut = s.substring(0, max).trimEnd()
        return cut + "…"
    }

    /**
     * 마지막 갱신을 사람 말로: 1분 안이면 "방금", 1시간 안이면 "N분 전",
     * 그 뒤로는 시각("14:05"). 한 번도 갱신한 적이 없으면 빈 문자열.
     */
    fun ago(now: Long, at: Long): String {
        if (at <= 0L) return ""
        val diff = now - at
        if (diff < 60_000L) return "방금"
        if (diff < 3_600_000L) return "${diff / 60_000L}분 전"
        return try {
            SimpleDateFormat("HH:mm", Locale.KOREA).format(Date(at))
        } catch (t: Throwable) {
            ""
        }
    }

    /** 헤더 한 마디: 일시정지 > 호출어 대기 > 일하는 중 > 대기 중. */
    fun status(paused: Boolean, listening: Boolean, working: Boolean): String {
        val s = when {
            paused -> "일시정지"
            working -> "일하는 중…"
            listening -> "「${WakeWord.DISPLAY}」 대기"
            else -> "대기 중"
        }
        return if (s.length <= STATUS_MAX) s else s.substring(0, STATUS_MAX)
    }
}
