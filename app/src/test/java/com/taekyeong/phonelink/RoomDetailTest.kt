package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 방 상세(대화방) 화면의 순수 부분 테스트 (v4.4.2).
 *
 * 기기가 필요 없다 — [RoomDetail]은 안드로이드 클래스를 쓰지 않는다.
 *
 *     gradle test
 *
 * 지켜야 할 것: 방에 들어가면 **최근 30~50줄**(최대 [RoomDetail.MAX_LINES])이
 * 보일 것, 한 글에 발신자·시간 머리가 붙고 **줄바꿈이 유지**될 것, 마크다운
 * 기호가 대화를 가리지 않을 것.
 */
class RoomDetailTest {

    private fun line(who: String, time: String, text: String, mine: Boolean = false) =
        RoomLineView(who, time, text, mine)

    // -------------------------------------------------------------- 시각·머리

    @Test
    fun `시각은 시분만 남는다`() {
        assertEquals("02:46", RoomDetail.clock("2026-12-10T02:46:02"))
        assertEquals("02:46", RoomDetail.clock("2026-12-10 02:46:02"))
        assertEquals("02:46", RoomDetail.clock("12-10 02:46"))
        assertEquals("09:05", RoomDetail.clock("9:05"))
    }

    @Test
    fun `시각을 알아볼 수 없으면 빈 값`() {
        assertEquals("", RoomDetail.clock(""))
        assertEquals("", RoomDetail.clock("   "))
        assertEquals("", RoomDetail.clock("어제"))
    }

    @Test
    fun `머리는 이름과 시각`() {
        assertEquals("금콩 · 02:46", RoomDetail.head("금콩", "2026-12-10T02:46:02", false))
        assertEquals("금콩", RoomDetail.head(" 금콩 ", "", false))
        assertEquals("02:46", RoomDetail.head("", "2026-12-10T02:46:02", false))
        assertEquals("", RoomDetail.head("  ", "", false))
    }

    @Test
    fun `내 글은 이름 대신 나`() {
        assertEquals("나 · 02:46", RoomDetail.head("김태경", "2026-12-10T02:46:02", true))
    }

    // ------------------------------------------------------------ 본문 다듬기

    @Test
    fun `줄바꿈은 그대로 둔다`() {
        assertEquals("첫 줄\n둘째 줄", RoomDetail.clean("첫 줄\n둘째 줄"))
        assertEquals("가\n\n나", RoomDetail.clean("가\r\n\r\n나"))
    }

    @Test
    fun `마크다운 기호를 지운다`() {
        assertEquals("굵게 기울임", RoomDetail.clean("**굵게** __기울임__"))
        assertEquals("취소선", RoomDetail.clean("~~취소선~~"))
        assertEquals("제목", RoomDetail.clean("## 제목"))
        assertEquals("인용", RoomDetail.clean("> 인용"))
        assertEquals("· 항목", RoomDetail.clean("- 항목"))
        assertEquals("· 항목", RoomDetail.clean("* 항목"))
        assertEquals("값 x", RoomDetail.clean("값 ``x``"))
    }

    @Test
    fun `코드펜스 줄만 지우고 안의 글은 남긴다`() {
        assertEquals("fun main() {\n}", RoomDetail.clean("```kotlin\nfun main() {\n}\n```"))
    }

    @Test
    fun `빈 줄이 겹치면 하나로`() {
        assertEquals("가\n\n나", RoomDetail.clean("가\n\n\n\n나"))
    }

    @Test
    fun `아주 긴 글은 잘라 낸다`() {
        val clean = RoomDetail.clean("가".repeat(RoomDetail.MAX_TEXT + 100))
        assertTrue(clean.endsWith("…"))
        assertTrue(clean.length <= RoomDetail.MAX_TEXT + 2)
    }

    // ---------------------------------------------------------------- 그리기

    @Test
    fun `글이 없으면 빈 글`() {
        assertEquals("", RoomDetail.render(emptyList()))
    }

    @Test
    fun `한 글은 머리 아래에 본문`() {
        assertEquals(
            "금콩 · 02:46\n확인했어",
            RoomDetail.render(listOf(line("금콩", "2026-12-10T02:46:02", "확인했어")))
        )
    }

    @Test
    fun `여러 글은 빈 줄 하나로 나눈다`() {
        val text = RoomDetail.render(
            listOf(
                line("금콩", "2026-12-10T02:46:02", "첫 글"),
                line("태콩", "2026-12-10T02:47:00", "둘째 글")
            )
        )
        assertEquals("금콩 · 02:46\n첫 글\n\n태콩 · 02:47\n둘째 글", text)
    }

    @Test
    fun `본문이 빈 입장 글은 머리만`() {
        assertEquals(
            "금콩 · 02:46",
            RoomDetail.render(listOf(line("금콩", "2026-12-10T02:46:02", "")))
        )
    }

    @Test
    fun `본문의 줄바꿈은 그리기에서도 남는다`() {
        val text = RoomDetail.render(listOf(line("금콩", "", "첫 줄\n둘째 줄")))
        assertEquals("금콩\n첫 줄\n둘째 줄", text)
    }

    // ------------------------------------------------------------ 줄 수 상한

    @Test
    fun `최대 50줄만 남기고 최근 것부터`() {
        val rows = (1..80).map { line("금콩", "", "글 $it") }
        val kept = RoomDetail.tail(rows)
        assertEquals(RoomDetail.MAX_LINES, kept.size)
        assertEquals("글 31", kept.first().text)
        assertEquals("글 80", kept.last().text)
    }

    @Test
    fun `50줄이하면 그대로 다 그린다`() {
        val rows = (1..31).map { line("금콩", "2026-12-10T02:46:02", "글 $it") }
        val blocks = RoomDetail.render(rows).split("\n\n")
        assertEquals(31, blocks.size)
        assertEquals("금콩 · 02:46\n글 1", blocks.first())
        assertTrue(blocks.last().endsWith("글 31"))
    }

    @Test
    fun `렌더도 50줄까지만 그린다`() {
        val rows = (1..60).map { line("금콩", "2026-12-10T02:46:02", "글 $it") }
        val blocks = RoomDetail.render(rows).split("\n\n")
        assertEquals(RoomDetail.MAX_LINES, blocks.size)
        assertEquals("금콩 · 02:46\n글 11", blocks.first())
        assertTrue(blocks.last().endsWith("글 60"))
        assertFalse(blocks.any { it.endsWith("글 10") })
    }

    @Test
    fun `30줄 이상은 남겨 30~50줄을 보여 준다`() {
        val rows = (1..40).map { line("금콩", "", "글 $it") }
        assertTrue(RoomDetail.tail(rows).size >= 30)
    }
}
