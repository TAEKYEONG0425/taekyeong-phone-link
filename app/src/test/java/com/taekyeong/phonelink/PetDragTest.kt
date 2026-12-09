package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 펫 터치 상태 기계([PetDrag])와 자리 가두기([PetPlacement]) 테스트 (v4.2.0).
 *
 * 기기가 필요 없다 — 둘 다 안드로이드 클래스를 쓰지 않는 순수 Kotlin이다.
 *
 *     gradle test
 *
 * 지켜야 할 두 가지를 함께 넣었다: **짧게 톡 누르면 반드시 채팅이 열릴 것**,
 * **꾹 눌러 옮기다 뗀 손은 절대 채팅을 열지 않을 것**.
 */
class PetDragTest {

    private val slop = 24f
    private val hold = 400L

    private fun drag() = PetDrag(longPressMs = hold, slopPx = slop)

    // ------------------------------------------------------------- 짧게 톡 = 탭

    @Test
    fun 짧게_눌렀다_떼면_탭이다() {
        val d = drag()
        d.down(100f, 200f, 0L)
        assertEquals(PetDrag.Release.TAP, d.up())
    }

    @Test
    fun slop_안쪽_떨림은_탭을_깨지_않는다() {
        val d = drag()
        d.down(100f, 200f, 0L)
        val m = d.move(108f, 206f)
        assertFalse(m.moving)
        assertFalse(m.entered)
        assertEquals(PetDrag.Release.TAP, d.up())
    }

    @Test
    fun 누른_적이_없으면_UP은_아무것도_아니다() {
        assertEquals(PetDrag.Release.NONE, drag().up())
    }

    @Test
    fun 취소된_제스처는_탭도_이동도_아니다() {
        val d = drag()
        d.down(10f, 10f, 0L)
        d.cancel()
        assertEquals(PetDrag.Phase.IDLE, d.phase)
        assertEquals(PetDrag.Release.NONE, d.up())
    }

    // ------------------------------------------------------- 꾹 눌러 이동 모드

    @Test
    fun 꾹_누르면_이동_모드로_들어간다() {
        val d = drag()
        d.down(300f, 600f, 1_000L)
        assertTrue(d.longPress(1_000L + hold))
        assertTrue(d.isMoving)
        assertEquals(PetDrag.Release.DRAGGED, d.up())
    }

    @Test
    fun 타이머가_일찍_울면_아직_이동_모드가_아니다() {
        val d = drag()
        d.down(300f, 600f, 1_000L)
        assertFalse(d.longPress(1_000L + hold - 1L))
        assertEquals(PetDrag.Phase.PRESS, d.phase)
        assertEquals(PetDrag.Release.TAP, d.up())
    }

    @Test
    fun 이동_모드에서_움직인_거리는_잡은_지점부터_센다() {
        val d = drag()
        d.down(300f, 600f, 0L)
        assertTrue(d.longPress(hold))
        val m = d.move(260f, 540f)
        assertTrue(m.moving)
        assertFalse(m.entered)
        assertEquals(-40f, m.dx, 0.01f)
        assertEquals(-60f, m.dy, 0.01f)
        assertEquals(PetDrag.Release.DRAGGED, d.up())
    }

    @Test
    fun 꾹_누르기_전_떨림은_잡은_자리에서_버린다() {
        val d = drag()
        d.down(300f, 600f, 0L)
        d.move(306f, 608f)                 // slop 안쪽 떨림
        assertTrue(d.longPress(hold))
        val m = d.move(316f, 618f)
        // slop만큼 튀지 않는다: 꾹 누른 그 자리가 원점이다.
        assertEquals(10f, m.dx, 0.01f)
        assertEquals(10f, m.dy, 0.01f)
    }

    @Test
    fun 꾹_누른_뒤_손을_떼면_채팅이_열리지_않는다() {
        val d = drag()
        d.down(300f, 600f, 0L)
        d.longPress(hold)
        d.move(300f, 600f)                 // 제자리에서 뗐어도
        assertEquals(PetDrag.Release.DRAGGED, d.up())
    }

    // ------------------------------------------------------- 빠른 끌기(곧바로 이동)

    @Test
    fun slop을_넘겨_끌면_곧바로_이동_모드다() {
        val d = drag()
        d.down(100f, 100f, 0L)
        val m = d.move(140f, 100f)         // 40px, slop 24px 초과
        assertTrue(m.moving)
        assertTrue(m.entered)
        assertEquals(0f, m.dx, 0.01f)      // slop을 넘은 지점이 원점
        assertEquals(PetDrag.Release.DRAGGED, d.up())
    }

    @Test
    fun 이미_움직인_뒤의_롱프레스는_아무것도_하지_않는다() {
        val d = drag()
        d.down(100f, 100f, 0L)
        d.move(200f, 100f)
        assertFalse(d.longPress(hold * 2))
        assertTrue(d.isMoving)             // 이미 이동 모드, 그대로 둔다
    }

    // ------------------------------------------------------------- 다음 제스처

    @Test
    fun 옮긴_뒤에도_다음_탭은_채팅을_연다() {
        val d = drag()
        d.down(100f, 100f, 0L)
        d.longPress(hold)
        d.move(200f, 300f)
        assertEquals(PetDrag.Release.DRAGGED, d.up())

        d.down(500f, 500f, 5_000L)
        assertEquals(PetDrag.Release.TAP, d.up())
    }

    // ------------------------------------------------------ 자리 가두기 (clamp)

    @Test
    fun 화면_안의_자리는_그대로_둔다() {
        val s = PetPlacement.clamp(300, 900, 400, 1080, 2400, 120, 90)
        assertEquals(300, s.x)
        assertEquals(900, s.y)
    }

    @Test
    fun 왼쪽_위로_넘어가면_화면_가장자리로_붙는다() {
        val s = PetPlacement.clamp(-50, -50, 400, 1080, 2400, 120, 90)
        assertEquals(0, s.x)
        assertEquals(120, s.y)             // 상태줄 아래
    }

    @Test
    fun 오른쪽_아래로_넘어가면_펫_전체가_남는_자리로_붙는다() {
        val s = PetPlacement.clamp(2_000, 3_000, 400, 1080, 2400, 120, 90)
        assertEquals(680, s.x)             // 1080 - 400
        assertEquals(1_910, s.y)           // 2400 - 400 - 90
    }

    @Test
    fun 화면보다_큰_펫은_왼쪽_위에_붙는다() {
        val s = PetPlacement.clamp(-10, -10, 2_000, 1080, 2400, 120, 90)
        assertEquals(0, s.x)
        assertEquals(120, s.y)
    }

    @Test
    fun 아래_여백이_너무_커도_위_여백_아래로는_가지_않는다() {
        val s = PetPlacement.clamp(0, 9_999, 400, 1080, 2_000, 120, 1_600)
        assertEquals(120, s.y)
    }

    @Test
    fun 저장된_자리가_없으면_기본_자리를_쓴다() {
        assertNull(PetPlacement.restore(-1, -1, 400, 1080, 2400, 120, 90))
        assertNull(PetPlacement.restore(300, -1, 400, 1080, 2400, 120, 90))
    }

    @Test
    fun 저장된_자리는_지금_화면에_맞춰_되살린다() {
        val s = PetPlacement.restore(700, 2_300, 400, 1080, 2400, 120, 90)
        assertEquals(PetPlacement.Spot(680, 1_910), s)
    }
}
