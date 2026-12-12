package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 키보드·대화 높이 셈 테스트 (v4.4.10).
 *
 * 기기가 필요 없다 — [ChatKeyboard]는 안드로이드 클래스를 쓰지 않는다.
 *
 *     gradle test
 *
 * 지켜야 할 것: 키보드가 올라와 창이 줄면 **최근 글이 보이는 자리(맨 아래)를
 * 따라갈 것**, 지난 글을 읽는 중이면 읽던 자리를 지킬 것, 작은 높이 변화로
 * 머리가 접히거나 대화가 깜빡이지 않을 것.
 */
class ChatKeyboardTest {

    /** 폴드7 접힘 기준 — 화면 900px, 키보드 780px 같은 실제 값에 맞춘 dp→px. */
    private val density = 2.75f
    private fun px(dp: Int) = (dp * density).toInt()

    // ------------------------------------------------------------ 맨 아래 판정

    @Test
    fun `맨 아래에 있으면 참`() {
        assertTrue(ChatKeyboard.atBottom(scrollY = 700, viewport = 300, content = 1000, slop = 0))
    }

    @Test
    fun `손가락 오차 안이면 맨 아래로 본다`() {
        // 24dp 남짓 남기고 서 있어도 맨 아래다 — 새 글을 따라가야 한다.
        assertTrue(ChatKeyboard.atBottom(680, 300, 1000, px(ChatKeyboard.BOTTOM_SLOP_DP)))
    }

    @Test
    fun `한참 위면 맨 아래가 아니다`() {
        assertFalse(ChatKeyboard.atBottom(0, 300, 1000, px(ChatKeyboard.BOTTOM_SLOP_DP)))
        assertFalse(ChatKeyboard.atBottom(300, 300, 1000, px(ChatKeyboard.BOTTOM_SLOP_DP)))
    }

    @Test
    fun `내용이 화면보다 짧으면 참`() {
        assertTrue(ChatKeyboard.atBottom(0, 500, 240, 0))
        assertTrue(ChatKeyboard.atBottom(0, 500, 500, 0))
    }

    @Test
    fun `높이를 아직 모르면 참`() {
        // 처음 그릴 때는 높이가 0이다 — 새 글을 따라가는 쪽이 안전하다.
        assertTrue(ChatKeyboard.atBottom(0, 0, 0, 0))
        assertTrue(ChatKeyboard.atBottom(0, 300, 0, 0))
    }

    // ------------------------------------------------------------ 키보드 판정

    @Test
    fun `높이가 크게 줄면 키보드가 올라온 것`() {
        assertTrue(
            ChatKeyboard.keyboardUp(
                previous = false,
                oldHeight = px(700),
                newHeight = px(300),
                minDelta = px(ChatKeyboard.IME_MIN_DP)
            )
        )
    }

    @Test
    fun `키보드가 내려가면 다시 펴진다`() {
        assertFalse(
            ChatKeyboard.keyboardUp(
                previous = true,
                oldHeight = px(300),
                newHeight = px(700),
                minDelta = px(ChatKeyboard.IME_MIN_DP)
            )
        )
    }

    @Test
    fun `작은 높이 변화는 키보드가 아니다`() {
        val min = px(ChatKeyboard.IME_MIN_DP)
        // 회전·여백 변화·머리 한 줄 접기(20dp 남짓)는 키보드가 아니다.
        assertFalse(ChatKeyboard.keyboardUp(previous = false, oldHeight = 1000, newHeight = 940, minDelta = min))
        assertTrue(ChatKeyboard.keyboardUp(previous = true, oldHeight = 1000, newHeight = 960, minDelta = min))
    }

    @Test
    fun `문턱 바로 위아래`() {
        val min = px(ChatKeyboard.IME_MIN_DP)
        assertFalse(ChatKeyboard.keyboardUp(false, 1000, 1000 - (min - 1), min))
        assertTrue(ChatKeyboard.keyboardUp(false, 1000, 1000 - min, min))
    }

    @Test
    fun `높이를 아직 모르면 이전 상태 그대로`() {
        assertFalse(ChatKeyboard.keyboardUp(false, 0, 1000, 300))
        assertTrue(ChatKeyboard.keyboardUp(true, 1000, 0, 300))
        assertFalse(ChatKeyboard.keyboardUp(false, 1000, 1000, 0))
    }

    // -------------------------------------------------------------- 따라가기

    @Test
    fun `맨 아래를 보고 있었다면 키보드가 올라와도 따라간다`() {
        assertTrue(ChatKeyboard.follow(atBottom = true, draftFocused = false))
    }

    @Test
    fun `지난 글을 읽는 중이면 읽던 자리를 지킨다`() {
        assertFalse(ChatKeyboard.follow(atBottom = false, draftFocused = false))
    }

    @Test
    fun `입력창에 커서를 두고 키보드를 올렸으면 따라간다`() {
        assertTrue(ChatKeyboard.follow(atBottom = false, draftFocused = true))
    }

    // ------------------------------------------------- 실제 시나리오 한 번

    @Test
    fun `키보드가 올라와도 맨 아래 판정이 이어진다`() {
        // 화면 900dp짜리 창에 2000px 대화, 줄어들기 전 맨 아래에 서 있었다.
        val content = 2000
        val before = px(900)
        val after = before - px(320)      // 키보드가 320dp를 가져갔다
        assertTrue(ChatKeyboard.atBottom(content - before, before, content, 0))
        assertTrue(ChatKeyboard.keyboardUp(false, before, after, px(ChatKeyboard.IME_MIN_DP)))
        // 줄어든 화면에서 다시 맨 아래로 붙이면 그 자리에서도 맨 아래다 — 새 글도 따라온다.
        assertTrue(ChatKeyboard.atBottom(content - after, after, content, 0))
    }

    // ------------------------------------------------- 하단 탭 숨기기 (v4.5.0)

    @Test
    fun `워크스페이스에서 키보드가 올라오면 하단 탭을 숨긴다`() {
        assertTrue(ChatKeyboard.hideTabBar(workspace = true, imeUp = true))
    }

    @Test
    fun `키보드가 내려가면 하단 탭을 다시 보인다`() {
        assertFalse(ChatKeyboard.hideTabBar(workspace = true, imeUp = false))
    }

    @Test
    fun `홈허브와 설정에서는 키보드가 올라와도 탭을 둔다`() {
        // 주소·값을 적는 중에도 화면을 옮길 수 있어야 한다.
        assertFalse(ChatKeyboard.hideTabBar(workspace = false, imeUp = true))
        assertFalse(ChatKeyboard.hideTabBar(workspace = false, imeUp = false))
    }

    @Test
    fun `탭 바 높이는 58dp`() {
        // 레이아웃(activity_main.xml의 @id/tabBar)과 같은 값 — 다르면 숨길 때
        // 대화가 그만큼 넓어지지 않는다.
        assertEquals(58, ChatKeyboard.TAB_BAR_DP)
    }
}
