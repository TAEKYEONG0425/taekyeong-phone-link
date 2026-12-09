package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 설정 스위치 계산([MainSwitches]) 테스트 (v4.2.2).
 *
 * 기기가 필요 없다 — 안드로이드 클래스를 쓰지 않는 순수 Kotlin이다.
 *
 *     gradle test
 *
 * 지켜야 할 세 가지: **놓아 둔 펫은 스위치가 꺼져 있어 한 번 탭으로 산책이 돌아올 것**,
 * **거절한 마이크 권한이 나중에 호출어 대기를 몰래 켜지 않을 것**, **거절했거나 서비스가
 * 스스로 멈췄으면 호출어 스위치도 곧바로 꺼져 있을 것**.
 */
class MainSwitchesTest {

    // ------------------------------------------------------- 「펫 산책」 스위치

    @Test
    fun 산책을_켜_두고_놓아_두지_않았으면_스위치는_켜짐() {
        assertTrue(MainSwitches.petWalk(petWalk = true, petPinned = false))
    }

    @Test
    fun 꾹_눌러_놓아_두면_산책을_켜_두었어도_스위치는_꺼짐() {
        // 이 한 줄이 핵심: 켜진 스위치를 보며 걷지 않는 이유를 알 수 없던 증상.
        assertFalse(MainSwitches.petWalk(petWalk = true, petPinned = true))
    }

    @Test
    fun 주인이_산책을_껐으면_놓아_두었든_아니든_꺼짐() {
        assertFalse(MainSwitches.petWalk(petWalk = false, petPinned = false))
        assertFalse(MainSwitches.petWalk(petWalk = false, petPinned = true))
    }

    @Test
    fun 꺼진_스위치를_한_번_켜면_산책이_돌아온다() {
        // 리스너가 켜질 때 petWalk=true, petPinned=false로 쓰는 것을 그대로 흉내 낸다.
        val before = MainSwitches.petWalk(petWalk = true, petPinned = true)
        assertFalse(before)                       // 스위치는 꺼져 있고
        val after = MainSwitches.petWalk(petWalk = true, petPinned = false)
        assertTrue(after)                         // 한 번 탭하면 다시 켜진다
    }

    // ------------------------------------------------------- 마이크 권한 결과

    @Test
    fun 허용하면_기다리던_호출어를_바로_켠다() {
        val r = MainSwitches.afterMicPermission(granted = true, pending = true)
        assertTrue(r.startWake)
        assertFalse(r.pending)
    }

    @Test
    fun 거절하면_아무것도_켜지_않고_대기_요청도_지운다() {
        // 여기가 v4.2.1의 수정: 예전에는 pending이 그대로 남아, 나중에 채팅의 🎤로
        // 권한을 허용하면 호출어 대기가 저절로 켜졌다.
        val r = MainSwitches.afterMicPermission(granted = false, pending = true)
        assertFalse(r.startWake)
        assertFalse(r.pending)
    }

    @Test
    fun 채팅_마이크_권한_결과는_호출어를_건드리지_않는다() {
        // 호출어 스위치를 누른 적이 없으면(pending=false) 허용이어도 켜지 않는다.
        val r = MainSwitches.afterMicPermission(granted = true, pending = false)
        assertFalse(r.startWake)
        assertFalse(r.pending)
    }

    @Test
    fun 거절_뒤에_허용해도_호출어는_켜지지_않는다() {
        // 두 번째 결과를 기다리는 요청이 남지 않으므로, 뒤따르는 허용은 그냥 허용이다.
        val denied = MainSwitches.afterMicPermission(granted = false, pending = true)
        val later = MainSwitches.afterMicPermission(granted = true, pending = denied.pending)
        assertFalse(later.startWake)
        assertEquals(false, later.pending)
    }

    // ------------------------------------------------------- 호출어 스위치 표시

    @Test
    fun 켜_둔_호출어는_스위치가_켜짐() {
        assertTrue(MainSwitches.wake(wakeOn = true, pending = false))
    }

    @Test
    fun 꺼_둔_호출어는_스위치도_꺼짐() {
        assertFalse(MainSwitches.wake(wakeOn = false, pending = false))
    }

    @Test
    fun 권한_창을_기다리는_동안은_누른_스위치가_켜진_채로_보인다() {
        // 창이 뜨는 사이 스위치가 혼자 꺼지면 주인은 누른 것이 먹히지 않은 줄 안다.
        assertTrue(MainSwitches.wake(wakeOn = false, pending = true))
    }

    @Test
    fun 마이크_권한을_거절하면_호출어_스위치가_곧바로_꺼진다() {
        // v4.2.2의 수정: 콜백이 대기 요청을 지운 직후의 값으로 스위치를 맞추면
        // 설정 화면을 닫았다 열기 전에도 꺼진 스위치를 본다.
        val denied = MainSwitches.afterMicPermission(granted = false, pending = true)
        assertFalse(MainSwitches.wake(wakeOn = false, pending = denied.pending))
    }
}
