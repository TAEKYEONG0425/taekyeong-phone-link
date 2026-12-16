package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 긴 목록 카드의 접기/펼치기 시험 (v4.8.4).
 *
 * 2,879행짜리 전체 목록이 화면을 다 차지해 유료 AI 분석 후보가 밀리던 자리를, 카드는 그대로
 * 두고 **기본 접힘 + `목록 펼치기 ▼ / 목록 접기 ▲`** 로 바꿨다. 종가 검색·장중 실시간·장중
 * 누적 세 카드가 같은 [GemsListFold] 규칙을 쓴다 — 화면 없이 규칙을 잡아 두는 시험이다.
 */
class GemsScanListFoldTest {

    @Test
    fun `처음 종가 검색에 들어오면 목록은 접혀 있다`() {
        val state = GemsScanState()
        assertFalse(state.closingFold.open)
        assertTrue(state.closingFold.collapsed)
        assertEquals("목록 펼치기 ▼   ·   " + GemsJson.group(2879) + "종목", GemsScanList.toggleLabel(state.closingFold.open, 2879))
    }

    @Test
    fun `단추를 누르면 펼쳐지고 다시 누르면 접힌다`() {
        val fold = GemsListFold()
        fold.toggle()
        assertTrue(fold.open)
        assertEquals("목록 접기 ▲   ·   " + GemsJson.group(3) + "종목", GemsScanList.toggleLabel(fold.open, 3))
        fold.toggle()
        assertFalse(fold.open)
        fold.expand()
        assertTrue(fold.open)
        fold.collapse()
        assertFalse(fold.open)
    }

    @Test
    fun `접을 때는 미포착 목록도 함께 접는다`() {
        val state = GemsScanState()
        state.closingFold.expand()
        state.closingShowMissed = true
        state.closingMissedShowing = 120
        state.toggleClosingList()
        assertFalse(state.closingFold.open)
        assertFalse(state.closingShowMissed)
    }

    @Test
    fun `필터나 검색어를 바꾸면 펼치고 처음 40종목부터 다시 보여 준다`() {
        val state = GemsScanState()
        state.showing = 280
        state.closingShowMissed = true
        state.closingMissedShowing = 200
        state.expandClosingList()
        assertTrue(state.closingFold.open)
        assertEquals(40, state.showing)
        assertEquals(40, state.closingMissedShowing)
        assertFalse(state.closingShowMissed)
    }

    @Test
    fun `장중 실시간·누적 목록도 처음은 접힘이고 단추로 펼친다`() {
        val state = GemsScanState()
        assertTrue(state.liveFold.collapsed)
        assertTrue(state.hitsFold.collapsed)
        state.toggle(state.liveFold)
        assertTrue(state.liveFold.open)
        assertEquals(40, state.showing)
        state.toggle(state.hitsFold)
        assertTrue(state.hitsFold.open)
        state.hitsFold.collapse()
        assertTrue(state.hitsFold.collapsed)
        // 접기는 다른 목록을 건드리지 않는다
        assertTrue(state.liveFold.open)
        assertFalse(state.closingFold.open)
    }

    @Test
    fun `종목이 없으면 단추 글자에 숫자를 붙이지 않는다`() {
        assertEquals("목록 펼치기 ▼", GemsScanList.toggleLabel(false, 0))
        assertEquals("목록 접기 ▲", GemsScanList.toggleLabel(true, 0))
        assertEquals("누적 목록 펼치기 ▼", GemsScanList.toggleLabel(false, 0, "누적 목록"))
        assertEquals("실시간 목록 접기 ▲", GemsScanList.toggleLabel(true, 0, "실시간 목록"))
    }
}
