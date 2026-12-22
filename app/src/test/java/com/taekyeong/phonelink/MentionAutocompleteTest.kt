package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `@이름` 자동완성 시험 (v5.0.8).
 *
 * 기기가 필요 없다 — [MentionAutocomplete]는 안드로이드 클래스를 쓰지 않는다.
 * aigit PR #38의 `test/mention-autocomplete.test.mjs`가 확인하는 규칙을 안드로이드
 * 네이티브 입력창에도 그대로 옮겼는지 지킨다.
 */
class MentionAutocompleteTest {

    private val people = listOf("금콩", "태콩", "귤콩", "병석 - Dot 브라우저")

    private fun person(name: String, state: String = "joined") = RoomPerson(
        id = name,
        name = name,
        machine = "pickle",
        mux = "",
        harness = "pickle",
        pickleId = "",
        state = state,
        error = "",
        avatarUrl = "",
        quotaPct = null,
        exhausted = false,
        typing = false
    )

    private fun names(query: String, participants: List<String> = people, rest: String = " "): List<String> =
        MentionAutocomplete.candidates(query, participants, rest).map { it.handle }

    // ------------------------------------------------------------ 부르기 조건

    @Test
    fun `@는 문장 첫머리와 공백·여는 괄호 뒤에서만 뜬다`() {
        val first = MentionAutocomplete.detect("@", 1)
        assertEquals(0, first?.start)
        assertEquals(1, first?.end)
        assertEquals("", first?.query)

        assertEquals(3, MentionAutocomplete.detect("안녕 @", 4)?.start)
        assertEquals(3, MentionAutocomplete.detect("안녕 @태", 5)?.start)
        assertEquals("태", MentionAutocomplete.detect("안녕 @태", 5)?.query)
        assertEquals(1, MentionAutocomplete.detect("(@", 2)?.start)
        assertEquals(2, MentionAutocomplete.detect("앞\n@", 3)?.start)

        assertNull("낱말 가운데 @는 부르지 않는다", MentionAutocomplete.detect("abc@", 4))
        assertNull("@ 뒤에 공백이 오면 닫힌다", MentionAutocomplete.detect("@금 ", 4))
        assertNull("줄바꿈 뒤에도 닫힌다", MentionAutocomplete.detect("@금\n", 3))
        assertNull("@를 지우면 닫힌다", MentionAutocomplete.detect("금", 1))
        assertNull("질의 안의 @는 새로 부르지 않는다", MentionAutocomplete.detect("@금@", 3))
    }

    @Test
    fun `커서가 글 중간이어도 커서 앞의 @질의만 본다`() {
        val text = "@금 봐"
        val q = MentionAutocomplete.detect(text, 2)
        assertEquals(0, q?.start)
        assertEquals(2, q?.end)
        assertEquals("금", q?.query)
    }

    // ------------------------------------------------------------ 후보 목록

    @Test
    fun `@를 치면 참가자 + 전체·피클·all·모두 + 태경이 중복 없이 뜬다`() {
        assertEquals(
            listOf("금콩", "태콩", "귤콩", "병석", "전체", "피클", "all", "모두", "태경"),
            names("")
        )
        val items = MentionAutocomplete.candidates("", people, " ")
        assertFalse("참가자는 군집이 아니다", items.first().group)
        assertTrue("전체는 군집이다", items[4].group)
        assertEquals("모두 부르기", items[4].note)
        assertEquals("피클 모두", items[5].note)
        assertEquals("방 주인", items.last().note)
        assertEquals("이름은 겹치지 않는다", items.map { it.handle }.toSet().size, items.size)    }

    @Test
    fun `참가자에 태경이나 같은 짧은 이름이 있어도 한 번만 넣는다`() {
        val withDup = people + listOf("태경", "금콩 - 둘째")
        assertEquals(
            listOf("금콩", "태콩", "귤콩", "병석", "태경", "전체", "피클", "all", "모두"),
            names("", withDup)
        )
        assertEquals(listOf("태콩", "태경"), names("태", withDup))
    }

    @Test
    fun `참가자는 들어왔거나 초대된 사람만 - 나갔거나 응답 없는 사람은 뺀다`() {
        val roster = listOf(
            person("금콩", "joined"),
            person("태콩", "invited"),
            person("귤콩", "left"),
            person("병석 - Dot 브라우저", "absent"),
            person("  ", "joined")
        )
        assertEquals(listOf("금콩", "태콩"), MentionAutocomplete.participantNames(roster))
        assertEquals("병석", MentionAutocomplete.shortName("병석 - Dot 브라우저"))
        assertEquals("금콩", MentionAutocomplete.shortName(" 금콩 "))
    }

    // ------------------------------------------------------------ 거르기

    @Test
    fun `치는 대로 걸러진다 - 한글 조합 중간 초성과 부분 일치`() {
        assertEquals(listOf("태콩", "태경"), names("ㅌ"))
        assertEquals(listOf("금콩", "귤콩", "태경"), names("ㄱ"))
        assertEquals(listOf("피클"), names("ㅍ"))
        assertEquals(listOf("태콩", "태경"), names("태"))
        assertEquals(listOf("태경"), names("태경"))
        assertEquals(listOf("피클"), names("피"))
        assertEquals(listOf("전체"), names("전"))
        assertEquals(listOf("모두"), names("모"))
        assertEquals(listOf("all"), names("a"))
        assertEquals(listOf("금콩", "태콩", "귤콩"), names("콩"))
        assertEquals(listOf("병석"), names("병"))
    }

    @Test
    fun `대소문자를 가리지 않는다`() {
        assertEquals(listOf("all"), names("A"))
        assertEquals(listOf("all"), names("ALL"))
        assertEquals(emptyList<String>(), names("zz"))
    }

    // ------------------------------------------------- 이미 부른 이름 빼기

    @Test
    fun `이미 부른 이름은 빠지고 전체를 부른 뒤에도 다른 이름은 남는다`() {
        val afterTaekong = MentionAutocomplete.restOf("@태콩 @", 4, 5)
        val n1 = names("", rest = afterTaekong)
        assertFalse("이미 부른 태콩은 빠진다", n1.contains("태콩"))
        assertTrue(n1.contains("태경") && n1.contains("금콩") && n1.contains("전체"))

        val afterAll = MentionAutocomplete.restOf("@전체 @", 4, 5)
        val n2 = names("", rest = afterAll)
        assertFalse("이미 부른 전체는 빠진다", n2.contains("전체"))
        assertTrue("군집은 자기만 빠지고 다른 이름을 숨기지 않는다", n2.contains("금콩") && n2.contains("모두") && n2.contains("태경"))
    }

    @Test
    fun `조사가 붙은 부름도 같은 이름으로 본다`() {
        assertTrue(MentionAutocomplete.alreadyMentioned("태콩", "@태콩님 확인해 줘"))
        assertTrue(MentionAutocomplete.alreadyMentioned("태콩", "@태콩에게 물어봐"))
        assertTrue(MentionAutocomplete.alreadyMentioned("태콩", "@태콩한테"))
        assertTrue(MentionAutocomplete.alreadyMentioned("태콩", "앞 @태콩, 뒤"))
        assertTrue(MentionAutocomplete.alreadyMentioned("tae", "@TAE 봐"))
        assertFalse("@태콩아는 다른 이름", MentionAutocomplete.alreadyMentioned("태콩", "@태콩아 봐"))
        assertFalse("@tae2는 다른 이름", MentionAutocomplete.alreadyMentioned("tae", "@tae2 봐"))
        assertFalse("낱말 가운데는 이름이 아니다", MentionAutocomplete.alreadyMentioned("태콩", "x@태콩"))
    }

    @Test
    fun `초안 나머지는 지금 치는 질의 자리를 공백 하나로 바꾼 것과 같다`() {
        val text = "@태콩 @태"
        val q = MentionAutocomplete.detect(text, text.length)!!
        assertEquals("@태콩  ", MentionAutocomplete.restOf(text, q.start, q.end))
    }

    // ------------------------------------------------------------ 넣기·커서

    @Test
    fun `고르면 @이름 + 띄어쓰기 한 칸, 커서는 공백 바로 뒤`() {
        val r = MentionAutocomplete.insert("@금", 0, 2, "금콩")
        assertEquals("@금콩 ", r.text)
        assertEquals(4, r.cursor)
        assertEquals(r.text.length, r.cursor)
    }

    @Test
    fun `뒤에 공백이 이미 있으면 겹쳐 넣지 않고 커서는 그 뒤`() {
        val r = MentionAutocomplete.insert("@금 봐", 0, 2, "금콩")
        assertEquals("@금콩 봐", r.text)
        assertEquals("@금콩 ".length, r.cursor)
        assertEquals("봐", r.text[r.cursor].toString())

        val mid = MentionAutocomplete.insert("앞 @태 뒤", 2, 4, "태경")
        assertEquals("앞 @태경 뒤", mid.text)
        assertEquals("앞 @태경 ".length, mid.cursor)
    }

    @Test
    fun `공백이 두 칸이어도 넣는 공백은 한 칸만`() {
        val r = MentionAutocomplete.insert("@금  봐", 0, 2, "금콩")
        assertEquals("@금콩  봐", r.text)
        assertEquals("@금콩 ".length, r.cursor)
    }

    @Test
    fun `줄바꿈·문장 끝·빈 글에서도 같은 규칙`() {
        assertEquals("@모두 \n다음", MentionAutocomplete.insert("@모\n다음", 0, 2, "모두").text)
        assertEquals("@금콩 ", MentionAutocomplete.insert("", 0, 0, "금콩").text)
        assertEquals("안녕 @태경 ", MentionAutocomplete.insert("안녕 @태", 3, 6, "태경").text)
    }

    @Test
    fun `범위를 벗어난 자리는 글 안으로 다듬는다`() {
        val r = MentionAutocomplete.insert("@금", -3, 99, "금콩")
        assertEquals("@금콩 ", r.text)
        assertEquals(4, r.cursor)
    }

    @Test
    fun `입력칸에 바꿔 끼울 조각은 insert와 같은 글을 만든다`() {
        val cases = listOf(
            Triple("@금", 2, "금콩"),
            Triple("@금 봐", 2, "금콩"),
            Triple("앞 @태 뒤", 4, "태경"),
            Triple("@금  봐", 2, "금콩"),
            Triple("@모\n다음", 2, "모두")
        )
        for ((text, end, handle) in cases) {
            val start = MentionAutocomplete.detect(text, end)!!.start
            val (s, replaceEnd, replacement) = MentionAutocomplete.replacement(text, start, end, handle)
            val applied = text.substring(0, s) + replacement + text.substring(replaceEnd)
            val expected = MentionAutocomplete.insert(text, start, end, handle)
            assertEquals("바뀐 글이 같아야 한다", expected.text, applied)
            assertEquals("커서는 넣은 글자 바로 뒤", expected.cursor, s + replacement.length)
        }
    }

    @Test
    fun `정규식 특수문자가 든 이름도 글자 그대로 다룬다`() {
        val handle = "a+b(c)"
        val text = "@a+b(c) 확인"
        assertTrue(MentionAutocomplete.alreadyMentioned(handle, text))
        val q = MentionAutocomplete.detect("@", 1)!!
        val items = MentionAutocomplete.candidates("", listOf(handle), MentionAutocomplete.restOf("@", q.start, q.end))
        assertTrue(items.any { it.handle == handle })
    }
}
