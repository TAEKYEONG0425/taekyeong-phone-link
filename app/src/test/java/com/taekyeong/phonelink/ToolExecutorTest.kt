package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 링콩 자신의 창이 앞에 있을 때의 경계 시험 (v4.4.5).
 *
 * 홈허브 탭에서 버튼을 눌러 릴레이 명령이 들어오면, 명령을 실행하는 순간 앞에 떠 있는
 * 화면이 링콩 자신이다. 예전에는 모든 도구가 여기서 막혀 릴레이가 첫 단계에서 멈췄다.
 * 이제는 **나가는 일**(open_app·go_home·wait_seconds)은 늘 열려 있고, **자기 창을
 * 누르거나 고치는 일**은 릴레이여도 막는다 — 패널의 `보내기`는 주인 손가락만 누른다.
 */
class ToolExecutorTest {

    @Test
    fun `자기 창에서도 나가는 도구는 막지 않는다`() {
        for (name in listOf("open_app", "go_home", "wait_seconds")) {
            assertNull(name, ToolExecutor.ownWindowBlock(name, fromRelay = false))
            assertNull(name, ToolExecutor.ownWindowBlock(name, fromRelay = true))
        }
    }

    @Test
    fun `자기 창을 누르거나 고치는 도구는 릴레이여도 막는다`() {
        val presses = listOf(
            "click_node", "click_by_text", "tap_xy", "swipe", "drag", "scroll", "edit_text"
        )
        for (name in presses) {
            assertNotNull(name, ToolExecutor.ownWindowBlock(name, fromRelay = false))
            assertNotNull(name, ToolExecutor.ownWindowBlock(name, fromRelay = true))
        }
    }

    @Test
    fun `읽기는 릴레이에서만 자기 창이어도 된다`() {
        // 주인의 채팅 중에 자기 창(패널)을 읽어 채팅 내용을 모델에 보내지 않는다.
        assertNotNull(ToolExecutor.ownWindowBlock("get_screen_state", fromRelay = false))
        assertNull(ToolExecutor.ownWindowBlock("get_screen_state", fromRelay = true))
        assertNotNull(ToolExecutor.ownWindowBlock("fetch_office_messages", fromRelay = false))
        assertNull(ToolExecutor.ownWindowBlock("fetch_office_messages", fromRelay = true))
    }

    @Test
    fun `막을 때는 왜 막는지 한 줄로 말한다`() {
        val why = ToolExecutor.ownWindowBlock("click_node", fromRelay = false)!!
        assertEquals("지금 앞에 링콩 창이 있습니다. 다른 앱으로 돌아간 뒤 다시 시도하세요.", why)
    }
}
