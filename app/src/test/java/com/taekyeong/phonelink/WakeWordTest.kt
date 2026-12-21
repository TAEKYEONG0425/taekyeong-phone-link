package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「금콩아」 호출어 판별 테스트 (v5.0.0).
 *
 * 기기가 필요 없다 — [WakeWord]는 안드로이드 클래스를 쓰지 않는다. 실행:
 *
 *     gradle test
 *
 * 음성 인식이 실제로 돌려주는 모양(띄어쓰기·조사·문장부호·잘못 받아 적은 발음)을
 * 그대로 넣어, 세 가지를 함께 지킨다: 부르면 반드시 깨울 것, 부르지 않았을 때
 * 깨우지 않을 것, 그리고 **옛 이름(「링콩아」)으로는 더 이상 깨우지 않을 것** —
 * v5.0.0에서 앱 이름과 호출어를 「금콩」·「금콩아」로 되돌렸다.
 */
class WakeWordTest {

    // ------------------------------------------------------------- 깨워야 하는 말

    @Test
    fun 호출어만_있으면_명령은_비어_있다() {
        val hit = WakeWord.match("금콩아")
        assertNotNull(hit)
        assertEquals("금콩아", hit!!.word)
        assertEquals("", hit.command)
        assertFalse(hit.hasCommand)
        assertTrue(WakeWord.isCallOnly("금콩아"))
    }

    @Test
    fun 화면에_보이는_이름도_금콩아다() {
        assertEquals("금콩아", WakeWord.DISPLAY)
    }

    @Test
    fun 호출어_뒤의_말이_명령이_된다() {
        val hit = WakeWord.match("금콩아 유튜브 틀어줘")
        assertNotNull(hit)
        assertEquals("유튜브 틀어줘", hit!!.command)
        assertTrue(hit.hasCommand)
    }

    @Test
    fun 쉼표와_느낌표는_명령에서_떨어진다() {
        assertEquals("날씨 알려줘", WakeWord.match("금콩아, 날씨 알려줘!")!!.command)
        assertEquals("", WakeWord.match("금콩아!")!!.command)
    }

    @Test
    fun 음절_사이_공백을_허용한다() {
        val hit = WakeWord.match("금 콩 아 불 꺼줘")
        assertNotNull(hit)
        assertEquals("불 꺼줘", hit!!.command)
    }

    @Test
    fun 앞에_군말이_있어도_찾는다() {
        val hit = WakeWord.match("어 저기 금콩아 카톡 열어")
        assertNotNull(hit)
        assertEquals("카톡 열어", hit!!.command)
    }

    @Test
    fun 애교_조사도_호출어로_본다() {
        assertEquals("오늘 일정", WakeWord.match("금콩이야 오늘 일정")!!.command)
        assertEquals("", WakeWord.match("금콩이")!!.command)
        assertEquals("", WakeWord.match("금콩야")!!.command)
        assertEquals("", WakeWord.match("금콩아야")!!.command)
    }

    @Test
    fun 받침_혼동도_받아_준다() {
        assertEquals("불 꺼", WakeWord.match("금공아 불 꺼")!!.command)
        assertEquals("카톡 열어", WakeWord.match("김콩아 카톡 열어")!!.command)
        assertEquals("", WakeWord.match("금공")!!.command)
    }

    @Test
    fun 실기기에서_자주_틀리는_발음도_받아_준다() {
        // v4.4.8 — 인식기가 "금콩"을 이렇게 적어 준다.
        assertEquals("불 꺼", WakeWord.match("김공아 불 꺼")!!.command)
        assertEquals("", WakeWord.match("김공이")!!.command)
        assertEquals("카톡 열어", WakeWord.match("김공 카톡 열어")!!.command)
        assertEquals("", WakeWord.match("금고아")!!.command)
        assertEquals("", WakeWord.match("금코아")!!.command)
        assertEquals("유튜브 틀어줘", WakeWord.match("긍콩아 유튜브 틀어줘")!!.command)
        assertEquals("", WakeWord.match("궁콩아")!!.command)
        assertEquals("", WakeWord.match("근콩아")!!.command)
        assertEquals("날씨 알려줘", WakeWord.match("금광아 날씨 알려줘")!!.command)
    }

    @Test
    fun 마침표_뒤에_이어_말해도_명령으로_남는다() {
        assertEquals("체험단 신청해", WakeWord.match("금콩아. 체험단 신청해")!!.command)
    }

    // ------------------------------------------------------------- 후보 목록

    @Test
    fun 후보_2번째에_호출어가_있으면_그_후보를_쓴다() {
        // 1순위는 틀린 호출어, 2순위에 진짜 호출어 + 명령.
        val hit = WakeWord.firstMatch(listOf("금강아 유튜브", "금콩아 유튜브 틀어줘"))
        assertNotNull(hit)
        assertEquals("금콩아", hit!!.word)
        assertEquals("유튜브 틀어줘", hit.command)
    }

    @Test
    fun 후보_3번째의_유사_발음도_찾는다() {
        val hit = WakeWord.firstMatch(listOf("금광산 가자", "금요일 회의", "김공아 불 꺼"))
        assertNotNull(hit)
        assertEquals("김공아", hit!!.word)
        assertEquals("불 꺼", hit.command)
    }

    @Test
    fun 후보_중_처음_걸리는_후보가_이긴다() {
        val hit = WakeWord.firstMatch(listOf("김공아 유튜브", "금콩아 카톡"))
        assertNotNull(hit)
        assertEquals("유튜브", hit!!.command)
        assertEquals("김공아", hit.word)
    }

    @Test
    fun 후보_어디에도_호출어가_없으면_null() {
        assertNull(WakeWord.firstMatch(listOf("유튜브 틀어줘", "오늘 날씨 알려줘")))
        assertNull(WakeWord.firstMatch(emptyList()))
        assertFalse(WakeWord.calledIn(listOf("콩나물 사야지", "금요일 회의")))
        assertTrue(WakeWord.calledIn(listOf("오늘 뭐 해", "금콩아")))
    }

    @Test
    fun called는_부분_결과에서도_같은_판정이다() {
        assertTrue(WakeWord.called("금콩"))
        assertTrue(WakeWord.called("금콩아 유튜"))
        assertFalse(WakeWord.called("유튜브 틀어줘"))
    }

    // ------------------------------------------------------------- 깨우면 안 되는 말

    @Test
    fun 옛_이름_링콩아로는_깨우지_않는다() {
        // v5.0.0 — 앱이 「금콩」이 되어 링콩 계열은 더 이상 호출어가 아니다.
        assertNull(WakeWord.match("링콩아"))
        assertNull(WakeWord.match("링콩아 유튜브 틀어줘"))
        assertNull(WakeWord.match("링공아 불 꺼"))
        assertNull(WakeWord.match("린콩아 카톡 열어"))
        assertNull(WakeWord.match("링고아"))
        assertNull(WakeWord.match("링광아 날씨"))
        assertFalse(WakeWord.calledIn(listOf("링콩")))
    }

    @Test
    fun 콩_하나로는_깨우지_않는다() {
        assertNull(WakeWord.match("콩나물 사야지"))
        assertNull(WakeWord.match("콩콩"))
        assertNull(WakeWord.match("콩"))
        assertFalse(WakeWord.called("콩"))
    }

    @Test
    fun 금_하나로도_깨우지_않는다() {
        assertNull(WakeWord.match("금융 앱 확인해"))
        assertNull(WakeWord.match("금요일 회의"))
        assertNull(WakeWord.match("카톡 금액"))
    }

    @Test
    fun 관계없는_문장은_깨우지_않는다() {
        assertNull(WakeWord.match("오늘 금융 앱 확인해"))
        assertNull(WakeWord.match(""))
        assertNull(WakeWord.match("   "))
        assertNull(WakeWord.match("유튜브 틀어줘"))
    }

    @Test
    fun 비슷하지만_다른_두_음절은_깨우지_않는다() {
        assertNull(WakeWord.match("금강산 갈래"))
        assertNull(WakeWord.match("금요일 회의"))
        assertNull(WakeWord.match("금딩동 신나는 노래"))
    }

    // ------------------------------------------------------------- 다듬기

    @Test
    fun clean은_공백과_문장부호를_정리한다() {
        assertEquals("유튜브 틀어줘", WakeWord.clean("  , 유튜브 틀어줘 …  "))
        assertEquals("", WakeWord.clean("  ...  "))
        assertEquals("불 꺼줘", WakeWord.clean("야 불 꺼줘"))
    }
}
