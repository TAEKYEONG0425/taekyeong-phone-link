package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 홈 위젯 글 다듬기 테스트 — [WidgetText]는 순수 Kotlin이라 기기 없이 돈다.
 *
 * 위젯의 TextView는 한 줄만 그릴 수 있어서, AI의 여러 줄 답·이모지 접두·긴 목록이
 * 그대로 들어가면 카드가 깨진다. 여기서 보는 것은 그 변환 규칙이다.
 */
class WidgetTextTest {

    @Test
    fun 여러_줄은_한_줄로_접힌다() {
        assertEquals("안녕 두 번째 줄", WidgetText.oneLine("안녕\n두 번째 줄"))
        assertEquals("가 나 다", WidgetText.oneLine("  가   나\t다  "))
    }

    @Test
    fun 말풍선_접두는_떨어진다() {
        assertEquals("유튜브를 열었습니다", WidgetText.oneLine("💬 유튜브를 열었습니다"))
        assertEquals("완료", WidgetText.oneLine("🗣 완료"))
        assertEquals("권한이 필요합니다", WidgetText.oneLine("⚠️ 권한이 필요합니다"))
    }

    @Test
    fun 길면_말줄임표로_자른다() {
        val long = "가".repeat(200)
        val cut = WidgetText.oneLine(long, 10)
        assertEquals(11, cut.length)
        assertTrue(cut.endsWith("…"))
        assertFalse(cut.contains("\n"))
    }

    @Test
    fun 짧은_글은_그대로_둔다() {
        assertEquals("대기 중", WidgetText.oneLine("대기 중", 52))
        assertEquals("", WidgetText.oneLine("   ", 52))
    }

    @Test
    fun 갱신_시각은_사람_말로() {
        val now = 1_767_000_000_000L
        assertEquals("", WidgetText.ago(now, 0L))
        assertEquals("방금", WidgetText.ago(now, now - 10_000L))
        assertEquals("3분 전", WidgetText.ago(now, now - 3 * 60_000L))
        assertEquals("59분 전", WidgetText.ago(now, now - 59 * 60_000L))
        // 한 시간이 넘으면 시각(HH:mm) — 날짜까지는 위젯에 넣지 않는다.
        val t = WidgetText.ago(now, now - 5 * 3_600_000L)
        assertTrue(t.matches(Regex("\\d{2}:\\d{2}")))
    }

    @Test
    fun 상태_한_마디() {
        assertEquals("일시정지", WidgetText.status(paused = true, listening = true, working = true))
        assertEquals("일하는 중…", WidgetText.status(paused = false, listening = true, working = true))
        assertEquals("「링콩아」 대기", WidgetText.status(paused = false, listening = true, working = false))
        assertEquals("대기 중", WidgetText.status(paused = false, listening = false, working = false))
    }
}
