package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 말할 글 다듬기·나누기 시험 (v4.7.4).
 *
 * 화면용 글의 장식(별표·백틱·목록 기호·이모지·URL)이 소리로 나오지 않고, 긴 글이
 * 한 호흡 크기로 나뉘는지 — 안드로이드 없이 돈다.
 */
class KoreanSpeechTest {

    @Test
    fun `별표와 백틱과 목록 기호는 지운다`() {
        assertEquals("거실 불을 껐어요", KoreanSpeech.prepare("**거실 불을** 껐어요"))
        assertEquals("코드", KoreanSpeech.prepare("`코드`"))
        assertEquals("첫째\n둘째", KoreanSpeech.prepare("- 첫째\n- 둘째"))
        assertEquals("제목", KoreanSpeech.prepare("## 제목"))
    }

    @Test
    fun `이모지와 주소는 읽지 않는다`() {
        val said = KoreanSpeech.prepare("완료했어요 ✅ https://example.com/very/long/path")
        assertEquals("완료했어요", said)
        assertFalse(said.contains("http"))
    }

    @Test
    fun `링크는 글자만 남긴다`() {
        assertEquals("여기 참고 하세요", KoreanSpeech.prepare("여기 [참고](https://example.com) 하세요"))
    }

    @Test
    fun `공백과 줄바꿈을 정리한다`() {
        assertEquals("가 나", KoreanSpeech.prepare("  가\t\t나  "))
        assertEquals("", KoreanSpeech.prepare(null))
        assertEquals("", KoreanSpeech.prepare("   \n  "))
    }

    @Test
    fun `너무 긴 글은 자른다`() {
        val said = KoreanSpeech.prepare("가".repeat(KoreanSpeech.MAX_TEXT + 50))
        assertTrue(said.length <= KoreanSpeech.MAX_TEXT)
        assertTrue(said.endsWith("…"))
    }

    @Test
    fun `문장 단위로 나누고 조각은 한도 이하`() {
        val text = "첫 번째 문장이에요. 두 번째 문장이고요! 세 번째 문장입니다?"
        val pieces = KoreanSpeech.chunks(text, maxLen = 20)
        assertTrue(pieces.isNotEmpty())
        assertTrue(pieces.all { it.length <= 20 })
        assertEquals(text, pieces.joinToString(" "))
    }

    @Test
    fun `소수점과 줄임표는 문장 끝이 아니다`() {
        val pieces = KoreanSpeech.chunks("온도가 3.5도예요. 좋아요", maxLen = 40)
        assertEquals(listOf("온도가 3.5도예요. 좋아요"), pieces)
    }

    @Test
    fun `빈 글은 조각이 없다`() {
        assertEquals(emptyList<String>(), KoreanSpeech.chunks(null))
        assertEquals(emptyList<String>(), KoreanSpeech.chunks("   "))
    }

    @Test
    fun `한도보다 긴 문장 하나도 한도 이하로 쪼갠다`() {
        val long = "가".repeat(95) + " " + "나".repeat(95)
        val pieces = KoreanSpeech.chunks(long, maxLen = 60)
        assertTrue(pieces.all { it.length <= 60 })
        assertEquals(long.replace(" ", ""), pieces.joinToString("") { it.replace(" ", "") })
    }
}
