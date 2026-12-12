package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「@태경님」 호출 알림의 셈 테스트 (v4.5.0).
 *
 * 기기가 필요 없다 — [MentionNotice]는 안드로이드 클래스를 쓰지 않는다.
 *
 *     gradle test
 *
 * 지켜야 할 것: `@태경님`을 알아볼 것, **내 글·안내 글은 알리지 않을 것**, 처음 보는
 * 방에서는 지난 글로 알림이 쏟아지지 않을 것, 같은 글은 두 번 알리지 않을 것.
 */
class MentionNoticeTest {

    private fun line(id: Long, who: String, text: String, mine: Boolean = false) =
        MentionNotice.Line(id, who, text, mine)

    // ------------------------------------------------------------ 부름 알아보기

    @Test
    fun `태경님은 나를 부르는 글`() {
        assertTrue(MentionNotice.calls(line(10, "금콩", "@태경님 키보드 PR 확인해 주세요"), ""))
        assertTrue(MentionNotice.calls(line(10, "태콩", "@태경님, 이거 봐주세요"), "태경"))
        assertTrue(MentionNotice.calls(line(10, "귤콩", "@태경님!"), ""))
    }

    @Test
    fun `방에서 정해진 내 이름도 부름이다`() {
        assertTrue(MentionNotice.calls(line(10, "병석", "@김태경 님 확인 부탁해요"), "김태경"))
        assertTrue(MentionNotice.calls(line(10, "금콩", "@taeky-42 지금 돼?"), "taeky-42"))
    }

    @Test
    fun `내 글은 알리지 않는다`() {
        assertFalse(MentionNotice.calls(line(10, "태경", "@태경님 이거 봐", mine = true), "태경"))
        assertFalse(MentionNotice.calls(line(10, "태경", "@태경 오늘 일정", mine = true), ""))
    }

    @Test
    fun `부르지 않은 글은 아니다`() {
        assertFalse(MentionNotice.calls(line(10, "금콩", "PR 올렸습니다"), ""))
        assertFalse(MentionNotice.calls(line(10, "금콩", ""), ""))
        assertFalse(MentionNotice.calls(line(10, "금콩", "@태콩아 봐줘"), "태경"))
        assertFalse(MentionNotice.calls(line(10, "금콩", "태경님께 전달했습니다"), ""))
    }

    @Test
    fun `비슷한 다른 이름은 부름이 아니다`() {
        // `@태경2`는 다른 이름이다 — 영문·숫자가 곧바로 붙으면 이름이 다르다.
        assertFalse(MentionNotice.calls(line(10, "금콩", "@태경2 이거 봐"), ""))
        assertFalse(MentionNotice.calls(line(10, "금콩", "@태경s 봐"), ""))
    }

    // ------------------------------------------------------------ 새 글 고르기

    @Test
    fun `처음 보는 방은 알리지 않고 경계만 배운다`() {
        val lines = listOf(
            line(5, "금콩", "@태경님 예전 글"),
            line(9, "태콩", "안녕하세요")
        )
        assertTrue(MentionNotice.fresh(lines, "태경", seen = 0L).isEmpty())
        assertEquals(9L, MentionNotice.highWater(lines, seen = 0L))
    }

    @Test
    fun `경계보다 큰 부름만 새 것이다`() {
        val lines = listOf(
            line(9, "금콩", "@태경님 예전 글"),
            line(11, "태콩", "@태경님 지금 봐주세요"),
            line(12, "귤콩", "저도 확인했습니다"),
            line(13, "병석", "@태경님 그리고 이것도")
        )
        val fresh = MentionNotice.fresh(lines, "태경", seen = 10L)
        assertEquals(listOf(11L, 13L), fresh.map { it.id })
        assertEquals(13L, MentionNotice.highWater(lines, seen = 10L))
    }

    @Test
    fun `경계가 이미 끝이면 아무것도 아니다`() {
        val lines = listOf(line(13, "병석", "@태경님 그리고 이것도"))
        assertTrue(MentionNotice.fresh(lines, "태경", seen = 13L).isEmpty())
        assertEquals(13L, MentionNotice.highWater(lines, seen = 13L))
    }

    @Test
    fun `번호가 없는 서버는 새 글로 보지 않는다`() {
        // id가 0이면 경계와 비교할 수 없다 — 같은 글을 다시 알릴 수 있으니 조용히 넘긴다.
        val lines = listOf(line(0, "금콩", "@태경님 봐줘"))
        assertTrue(MentionNotice.fresh(lines, "태경", seen = 7L).isEmpty())
        assertEquals(7L, MentionNotice.highWater(lines, seen = 7L))
    }

    // ------------------------------------------------------------ 알림 글

    @Test
    fun `제목은 방 이름을 쓴다`() {
        assertEquals("링콩 개발 · 나를 불렀어요", MentionNotice.title("링콩 개발"))
        assertEquals("링콩 · 나를 불렀어요", MentionNotice.title("   "))
    }

    @Test
    fun `본문은 보낸 사람과 한 줄`() {
        assertEquals("금콩: @태경님 키보드 확인해 주세요", MentionNotice.body(line(3, "금콩", "@태경님 키보드 확인해 주세요")))
        assertEquals("금콩: @태경님 둘째 줄", MentionNotice.body(line(3, "금콩", "@태경님\n둘째 줄")))
        assertEquals("@태경님 봐", MentionNotice.body(line(3, "", "@태경님 봐")))
    }

    @Test
    fun `본문은 길면 자른다`() {
        val long = "가".repeat(MentionNotice.PREVIEW_MAX + 50)
        val body = MentionNotice.body(line(3, "금콩", long))
        assertTrue(body.length <= "금콩: ".length + MentionNotice.PREVIEW_MAX)
        assertTrue(body.endsWith("…"))
    }

    @Test
    fun `clip은 공백을 한 칸으로 줄인다`() {
        assertEquals("a b c", MentionNotice.clip("  a\n\n b\t c  ", 20))
        assertEquals("가나…", MentionNotice.clip("가나다라", 3))
    }

    @Test
    fun `방마다 알림 id가 다르다`() {
        val a = MentionNotice.notiId("room-alpha")
        val b = MentionNotice.notiId("room-beta")
        assertTrue(a in MentionNotice.NOTI_BASE until MentionNotice.NOTI_BASE + 100)
        assertTrue(b in MentionNotice.NOTI_BASE until MentionNotice.NOTI_BASE + 100)
        assertEquals(a, MentionNotice.notiId("room-alpha"))
    }
}
