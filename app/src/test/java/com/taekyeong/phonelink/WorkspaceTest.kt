package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 멀티 AI 워크스페이스의 순수 부분 테스트 (v4.4.0).
 *
 * 기기가 필요 없다 — [WorkspaceLayout]·[RoomDrafts]·[RoomGate]·[WorkspaceText]는
 * 안드로이드 클래스를 쓰지 않는다.
 *
 *     gradle test
 *
 * 지켜야 할 것: **방마다 따로** — 초안·커서·쿨다운이 다른 방으로 새지 않을 것.
 * 그리고 너비에 따라 1열/2열/3열이 정확히 바뀔 것.
 */
class WorkspaceTest {

    // ------------------------------------------------------------ 반응형 열

    @Test
    fun `접힌 폰은 1열`() {
        assertEquals(1, WorkspaceLayout.columnsFor(360))
        assertEquals(1, WorkspaceLayout.columnsFor(411))
        assertEquals(1, WorkspaceLayout.columnsFor(599))
    }

    @Test
    fun `펼친 폴드는 2열`() {
        assertEquals(2, WorkspaceLayout.columnsFor(600))
        assertEquals(2, WorkspaceLayout.columnsFor(674))
        assertEquals(2, WorkspaceLayout.columnsFor(700))
        assertEquals(2, WorkspaceLayout.columnsFor(999))
    }

    @Test
    fun `태블릿은 3열`() {
        assertEquals(3, WorkspaceLayout.columnsFor(1000))
        assertEquals(3, WorkspaceLayout.columnsFor(1080))
        assertEquals(3, WorkspaceLayout.columnsFor(1280))
    }

    @Test
    fun `방이 하나면 넓어도 1열`() {
        assertEquals(1, WorkspaceLayout.columnsFor(360, 1))
        assertEquals(1, WorkspaceLayout.columnsFor(700, 1))
        assertEquals(1, WorkspaceLayout.columnsFor(1280, 1))
    }

    @Test
    fun `방이 둘 이상이면 너비 규칙 그대로`() {
        assertEquals(1, WorkspaceLayout.columnsFor(360, 2))
        assertEquals(2, WorkspaceLayout.columnsFor(700, 2))
        assertEquals(2, WorkspaceLayout.columnsFor(999, 3))
        assertEquals(3, WorkspaceLayout.columnsFor(1280, 3))
        assertEquals(2, WorkspaceLayout.columnsFor(700, 0))
    }

    @Test
    fun `방 하나는 1열에 담겨 화면 폭을 다 쓴다`() {
        val columns = WorkspaceLayout.columnsFor(1280, 1)
        assertEquals(listOf(listOf("only")), WorkspaceLayout.distribute(listOf("only"), columns))
    }

    @Test
    fun `1열이면 모든 방이 한 열에`() {
        val ids = listOf("a", "b", "c")
        assertEquals(listOf(ids), WorkspaceLayout.distribute(ids, 1))
    }

    @Test
    fun `2열이면 위에서 아래로 채운다`() {
        val ids = listOf("a", "b", "c", "d", "e")
        assertEquals(listOf(listOf("a", "b", "c"), listOf("d", "e")), WorkspaceLayout.distribute(ids, 2))
    }

    @Test
    fun `3열이면 방 하나씩 나란히`() {
        assertEquals(
            listOf(listOf("a"), listOf("b"), listOf("c")),
            WorkspaceLayout.distribute(listOf("a", "b", "c"), 3)
        )
    }

    @Test
    fun `방이 없으면 열만 남는다`() {
        assertEquals(listOf(emptyList<String>(), emptyList<String>()), WorkspaceLayout.distribute(emptyList(), 2))
    }

    // ---------------------------------------------------------- 방별 초안

    @Test
    fun `초안은 방마다 따로 남는다`() {
        val drafts = RoomDrafts()
        drafts.put("roomA", "A에 보낼 글")
        drafts.put("roomB", "B에 보낼 글")
        assertEquals("A에 보낼 글", drafts.get("roomA"))
        assertEquals("B에 보낼 글", drafts.get("roomB"))
        assertEquals("", drafts.get("roomC"))
    }

    @Test
    fun `한 방의 초안을 지워도 다른 방은 그대로`() {
        val drafts = RoomDrafts()
        drafts.put("roomA", "A")
        drafts.put("roomB", "B")
        drafts.clear("roomA")
        assertEquals("", drafts.get("roomA"))
        assertEquals("B", drafts.get("roomB"))
    }

    @Test
    fun `빈 글은 항목을 지운다`() {
        val drafts = RoomDrafts()
        drafts.put("roomA", "쓰다가")
        drafts.put("roomA", "")
        assertFalse(drafts.ids().contains("roomA"))
        assertTrue(drafts.isEmpty())
    }

    @Test
    fun `저장했다 다시 읽어도 방별로 그대로`() {
        val drafts = RoomDrafts()
        drafts.put("a1b2", "첫 방 초안")
        drafts.put("c3d4", "둘째 방 초안")
        val restored = RoomDrafts.decode(drafts.encode())
        assertEquals("첫 방 초안", restored.get("a1b2"))
        assertEquals("둘째 방 초안", restored.get("c3d4"))
        assertEquals("", restored.get("nope"))
    }

    @Test
    fun `깨진 저장값은 빈 벌로`() {
        assertTrue(RoomDrafts.decode("{not json").isEmpty())
        assertTrue(RoomDrafts.decode("").isEmpty())
        assertTrue(RoomDrafts.decode(null).isEmpty())
    }

    @Test
    fun `방 코드의 특수문자는 키에서 빠진다`() {
        assertEquals("a1b2c3", WorkspaceText.safeKey(" a1b2c3 "))
        assertEquals("abc", WorkspaceText.safeKey("../a/b c"))
        assertEquals("", WorkspaceText.safeKey("   "))
    }

    @Test
    fun `같은 글자를 다르게 쓴 방 코드는 같은 키로 모인다`() {
        val drafts = RoomDrafts()
        drafts.put("room-1", "글")
        assertEquals("글", drafts.get(" room-1 "))
    }

    @Test
    fun `목록과 대화방이 같은 초안을 본다`() {
        // 카드와 대화방은 같은 RoomDrafts 자리를 쓴다 — 어디서 쓰다 들어가거나
        // 나가도 글이 유실되거나 다른 방과 섞이지 않는다.
        val drafts = RoomDrafts()
        drafts.put("roomA", "카드에서 쓴 글")
        assertEquals("카드에서 쓴 글", drafts.get("roomA"))
        drafts.put("roomA", "대화방에서 고친 글")
        assertEquals("대화방에서 고친 글", drafts.get("roomA"))
        drafts.clear("roomA")
        assertEquals("", drafts.get("roomA"))
        assertEquals("", drafts.get("roomB"))
    }

    // -------------------------------------------------------- 방별 쿨다운

    private class FakeClock(var now: Long = 1_000_000L) : () -> Long {
        override fun invoke(): Long = now
    }

    @Test
    fun `한 방의 4초 간격이 다른 방을 막지 않는다`() {
        val clock = FakeClock()
        val gate = RoomGate(clock = clock)
        gate.markRead("roomA")
        assertEquals(4_000L, gate.waitMs("roomA"))
        assertEquals(0L, gate.waitMs("roomB"))
        clock.now += 1_000L
        assertEquals(3_000L, gate.waitMs("roomA"))
        assertEquals(0L, gate.waitMs("roomB"))
        clock.now += 3_000L
        assertEquals(0L, gate.waitMs("roomA"))
    }

    @Test
    fun `한 방의 429가 다른 방을 막지 않는다`() {
        val clock = FakeClock()
        val gate = RoomGate(clock = clock)
        gate.noteThrottled("roomA", 0L)
        assertTrue(gate.isThrottled("roomA"))
        assertFalse(gate.isThrottled("roomB"))
        assertEquals(0L, gate.waitMs("roomB"))
        assertEquals(45_000L, gate.waitMs("roomA"))
        clock.now += 45_000L
        assertFalse(gate.isThrottled("roomA"))
    }

    @Test
    fun `Retry-After를 따르고 5초에서 120초로 자른다`() {
        val clock = FakeClock()
        val gate = RoomGate(clock = clock)
        gate.noteThrottled("a", 3L)
        assertEquals(5_000L, gate.waitMs("a")) // 3초 → 최소 5초
        gate.noteThrottled("b", 30L)
        assertEquals(30_000L, gate.waitMs("b"))
        gate.noteThrottled("c", 600L)
        assertEquals(120_000L, gate.waitMs("c"))
    }

    @Test
    fun `방을 잊으면 그 방만 풀린다`() {
        val clock = FakeClock()
        val gate = RoomGate(clock = clock)
        gate.markRead("a")
        gate.markRead("b")
        gate.forget("a")
        assertEquals(0L, gate.waitMs("a"))
        assertEquals(4_000L, gate.waitMs("b"))
    }

    @Test
    fun `여러 스레드가 같은 방을 읽어도 간격이 겹치지 않는다`() {
        val clock = FakeClock()
        val gate = RoomGate(clock = clock)
        val threads = (1..8).map {
            Thread {
                gate.markRead("same")
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertTrue(gate.waitMs("same") > 0L)
    }

    // ---------------------------------------------------------- 화면 문구

    @Test
    fun `사용량은 링콩이 센 Gemini 값만 보여 준다`() {
        val line = WorkspaceText.usageLine(1_200L, 300L, 100_000L) // $0.10
        assertTrue(line.startsWith("Gemini 오늘"))
        assertTrue(line.contains("1,500"))
        assertTrue(line.contains("140원"))
        assertFalse(line.contains("%"))
    }

    @Test
    fun `사용량이 0이어도 그대로`() {
        assertEquals("Gemini 오늘 0토큰 · 0원", WorkspaceText.usageLine(0L, 0L, 0L))
    }

    @Test
    fun `최근 대화는 이름과 앞부분만`() {
        assertEquals("금콩 · 확인했어", WorkspaceText.preview("금콩", "확인했어"))
        val long = "가".repeat(200)
        val line = WorkspaceText.preview("태콩", long)
        assertTrue(line.endsWith("…"))
        assertEquals("태콩 · " + "가".repeat(70) + "…", line)
    }

    @Test
    fun `참여자 배지는 이름 몇 개와 남은 수`() {
        assertEquals(listOf("claude", "pickle", "+3"), WorkspaceText.badges(listOf("claude", "pickle"), 5))
    }

    @Test
    fun `참여자 이름이 없으면 수만`() {
        assertEquals(listOf("3명"), WorkspaceText.badges(emptyList(), 3))
        assertEquals(emptyList<String>(), WorkspaceText.badges(emptyList(), 0))
    }

    @Test
    fun `담당 업무가 비면 안내를 보여 준다`() {
        assertEquals("담당 업무를 눌러 적어 두세요", WorkspaceText.taskText(" "))
        assertEquals("담당 · APK 빌드 확인", WorkspaceText.taskText(" APK 빌드 확인 "))
    }

    @Test
    fun `열쇠 문제는 무엇을 하면 되는지 알려 준다`() {
        val text = WorkspaceText.roomsProblem("이 열쇠로는 방 목록을 볼 수 없습니다(403).")
        assertTrue(text.contains("방 주인 열쇠"))
    }
}
