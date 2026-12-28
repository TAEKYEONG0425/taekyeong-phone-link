package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 금콩 내장 **쿠팡 빈 리뷰 채우기** 보조 레시피의 순수 부분 시험 (v5.1.0).
 *
 * 문구 생성(한 줄 요약 30자 이하·쉼표 사용·가운뎃점 금지, 담백한 구매·배송 문구),
 * `작성한 리뷰` 목록 판정, 별점만 있는 빈 리뷰 후보 탐지(본문·사진 있으면 건너뜀),
 * 편집 화면 입력칸·저장 버튼 찾기.
 */
class CoupangReviewRecipeTest {

    private fun item(
        text: String,
        cls: String = "",
        clickable: Boolean = false,
        editable: Boolean = false,
        w: Int = 0,
        h: Int = 0,
        y: Int = 0
    ) = CoupangReviewRecipe.Item(
        text = text, cls = cls, clickable = clickable, editable = editable,
        w = w, h = h, y = y
    )

    // --------------------------------------------------------------- 문구 생성

    @Test
    fun `한 줄 요약은 30자 이하이고 쉼표를 쓰며 가운뎃점을 쓰지 않는다`() {
        val titles = listOf(
            "곰곰 만능두부 300g",
            "베리밸리 칠레산 냉동 블루베리 1kg",
            "삼성전자 더 플레이트 인덕션 2구 화이트 NZ62DG300CFW (체험단)",
            "신지모루 아이폰 8핀 고속충전 라이트닝 케이블 1m 화이트",
            "이름·가운뎃점·포함된 상품 [특가] 정말 긴 상품명을 가진 물건입니다 정말로",
            "",
            "   "
        )
        for (title in titles) {
            val p = CoupangReviewRecipe.phrase(title)
            assertTrue("요약 길이: ${p.summary}", p.summary.length <= CoupangReviewRecipe.SUMMARY_MAX)
            assertTrue("쉼표: '${p.summary}'", p.summary.contains(","))
            assertFalse("가운뎃점 금지: '${p.summary}'", p.summary.contains('·'))
            assertFalse("가운뎃점 금지(본문): '${p.body}'", p.body.contains('·'))
            assertFalse(p.summary.contains('\n'))
            assertTrue("본문 길이", p.body.length >= 40)
            assertTrue("본문에 배송·포장", p.body.contains("배송") || p.body.contains("포장"))
            assertEquals(p.summary + "\n" + p.body, p.text)
            assertEquals(p.body, CoupangReviewRecipe.bodyOf(title))
        }
    }

    @Test
    fun `요약은 상품명을 기반으로 만들고 빈 이름은 주문 상품으로 쓴다`() {
        assertTrue(CoupangReviewRecipe.summaryOf("곰곰 만능두부 300g").startsWith("곰곰 만능두부 300g,"))
        assertTrue(CoupangReviewRecipe.summaryOf("").startsWith("주문 상품,"))
        assertTrue(CoupangReviewRecipe.summaryOf("   ").startsWith("주문 상품,"))
        // 괄호·가운뎃점은 걷어 낸다.
        val cleaned = CoupangReviewRecipe.shortName("아이템·특가 (체험단)")
        assertEquals("아이템 특가", cleaned)
    }

    @Test
    fun `본문은 실사용을 지어내지 않고 구매·배송 만족만 담백하게 말한다`() {
        val body = CoupangReviewRecipe.bodyOf("곰곰 만능두부 300g")
        assertTrue(body.contains("곰곰 만능두부 300g"))
        assertFalse(body.contains("먹어보니"))
        assertFalse(body.contains("써보니"))
        assertFalse(body.contains("제가 사용"))
    }

    // --------------------------------------------------------------- 화면 판정

    @Test
    fun `작성한 리뷰 목록 화면은 탭 이름이 있을 때만 참이다`() {
        assertTrue(CoupangReviewRecipe.isWrittenReviewList(listOf(item("리뷰 관리"), item("작성한 리뷰 (162)"))))
        assertTrue(CoupangReviewRecipe.isWrittenReviewList(listOf(item("작성한리뷰"))))
        assertFalse(CoupangReviewRecipe.isWrittenReviewList(listOf(item("리뷰 작성 (16)"), item("전체"))))
        assertFalse(CoupangReviewRecipe.isWrittenReviewList(emptyList()))
    }

    @Test
    fun `본문이 비어 있는 별점만 리뷰 카드만 후보로 잡는다`() {
        val list = listOf(
            // 카드 1 — 빈 리뷰 (별점·날짜·판매자 표시만)
            item("곰곰 만능두부 300g"),
            item("판매자 곰곰"),
            item("2026.12.27"),
            item("별점 5점"),
            item("편집하기", clickable = true, y = 600),
            // 카드 2 — 본문이 있는 리뷰
            item("베리밸리 냉동 블루베리 1kg"),
            item("2026.12.27"),
            item("알이 굵고 단단해서 요거트에 넣어 먹기 좋아요"),
            item("편집하기", clickable = true, y = 1200),
            // 카드 3 — 사진이 붙은 리뷰
            item("신지모루 라이트닝 케이블 1m"),
            item("2026.12.27"),
            item("", cls = "ImageView", w = 240, h = 240),
            item("편집하기", clickable = true, y = 1600),
            // 카드 4 — 빈 리뷰
            item("울샴푸 오리지널 리필 2.3L"),
            item("2026.12.27"),
            item("편집하기", clickable = true, y = 800)
        )
        val found = CoupangReviewRecipe.candidates(list)
        val titles = found.map { it.title }
        assertTrue(titles.contains("곰곰 만능두부 300g"))
        assertFalse(titles.any { it.contains("블루베리") })
        assertFalse(titles.any { it.contains("신지모루") })
        assertEquals(1, found.count { it.title == "곰곰 만능두부 300g" })
        // 카드 4 — 날짜 바로 위의 상품명을 제목으로 잡는다.
        assertTrue(titles.contains("울샴푸 오리지널 리필 2.3L"))
    }

    @Test
    fun `날짜가 없거나 화면 맨 아래에 걸린 편집하기는 후보로 잡지 않는다`() {
        val noDate = listOf(item("무언가 상품명"), item("편집하기", clickable = true, y = 500))
        assertTrue(CoupangReviewRecipe.candidates(noDate).isEmpty())
        val bottom = listOf(
            item("곰곰 만능두부 300g"),
            item("2026.12.27"),
            item("편집하기", clickable = true, y = 2200)
        )
        assertTrue(CoupangReviewRecipe.candidates(bottom, screenH = 2379).isEmpty())
        // 같은 카드라도 화면 안(y=1000)이면 잡는다.
        val visible = listOf(
            item("곰곰 만능두부 300g"),
            item("2026.12.27"),
            item("편집하기", clickable = true, y = 1000)
        )
        assertEquals(1, CoupangReviewRecipe.candidates(visible, screenH = 2379).size)
    }

    @Test
    fun `편집 화면 입력칸은 가장 큰 editable 이고 저장 버튼과 위쪽 확인 체크를 찾는다`() {
        val form = listOf(
            item("", clickable = true, y = 120), // 작은 확인 체크 (✓)
            item("확인", clickable = true, y = 120),
            item("상품평 편집완료", clickable = true, y = 2100),
            item("", editable = true, w = 900, h = 500),
            item("", editable = true, w = 100, h = 40)
        )
        assertTrue(CoupangReviewRecipe.isEditForm(form))
        assertEquals(3, CoupangReviewRecipe.editFieldIndex(form))
        assertEquals(2, CoupangReviewRecipe.saveIndex(form))
        // 화면 위(위 20% = 475) 안의 확인 체크만 고른다 — 아래쪽 확인 버튼은 안 누른다.
        assertEquals(1, CoupangReviewRecipe.confirmIndex(form, screenH = 2379))
        val bottomCheck = listOf(item("확인", clickable = true, y = 2000))
        assertNull(CoupangReviewRecipe.confirmIndex(bottomCheck, screenH = 2379))

        val listScreen = listOf(item("작성한 리뷰 (162)"), item("편집하기", clickable = true))
        assertFalse(CoupangReviewRecipe.isEditForm(listScreen))
        assertNull(CoupangReviewRecipe.editFieldIndex(listScreen))
        assertNull(CoupangReviewRecipe.saveIndex(listScreen))
        assertNotNull(CoupangReviewRecipe.candidates(listScreen))
    }

    @Test
    fun `입력 뒤 편집 화면의 다음단계 버튼을 찾는다`() {
        val edit = listOf(
            item("곰곰 무항생제 대란 30구", clickable = true, y = 300),
            item("", editable = true, w = 900, h = 500, y = 700),
            item("다음단계", clickable = true, y = 2100)
        )
        assertEquals(2, CoupangReviewRecipe.nextStepIndex(edit))
        // `상품평 편집완료`는 다음단계가 아니다.
        assertNull(CoupangReviewRecipe.nextStepIndex(listOf(item("상품평 편집완료", clickable = true, y = 2100))))
        assertNull(CoupangReviewRecipe.nextStepIndex(listOf(item("작성한 리뷰 (162)"))))
    }

    // --------------------------------------------- `맨위로` 플로팅 버튼 겹침 회피 (v5.1.1)

    private fun placed(
        text: String,
        x: Int,
        y: Int,
        w: Int = 0,
        h: Int = 0,
        clickable: Boolean = false,
        cls: String = ""
    ) = CoupangReviewRecipe.Item(
        text = text, cls = cls, clickable = clickable, w = w, h = h, x = x, y = y
    )

    /** 카드 하나(`상품명 → 날짜 → 편집하기`) + 우하단 `맨위로` 노드(선택)인 커버 화면 목록. */
    private fun coverList(
        top: CoupangReviewRecipe.Item?,
        editX: Int,
        editY: Int,
        editW: Int = 240,
        editH: Int = 120
    ): List<CoupangReviewRecipe.Item> {
        val out = ArrayList<CoupangReviewRecipe.Item>()
        out.add(placed("곰곰 무항생제 대란 30구", 540, 1200))
        out.add(placed("2026.12.27", 540, 1300))
        out.add(placed("편집하기", editX, editY, editW, editH, clickable = true))
        if (top != null) out.add(top)
        return out
    }

    @Test
    fun `커버 화면 우하단 맨위로와 겹치는 편집하기는 후보에서 빼고 스크롤 대상으로 남긴다`() {
        val top = placed("맨위로", 1000, 2220, w = 140, h = 140, clickable = true)
        // 편집하기 중심(980,2180)이 맨위로 사각형(±48 여백: 882..1118 × 2102..2338)과 겹친다.
        val overlapped = coverList(top, editX = 980, editY = 2180)
        assertTrue(CoupangReviewRecipe.overlapsFloating(overlapped[2], overlapped, 1080, 2379))
        assertTrue(CoupangReviewRecipe.candidates(overlapped, screenH = 2379, screenW = 1080).isEmpty())
        val blocked = CoupangReviewRecipe.blockedCandidates(overlapped, screenH = 2379, screenW = 1080)
        assertEquals(1, blocked.size)
        assertEquals("곰곰 무항생제 대란 30구", blocked[0].title)

        // 스크롤로 화면 위쪽(y=1300)에 올라온 편집하기는 그대로 후보.
        val safe = coverList(top, editX = 980, editY = 1300)
        assertFalse(CoupangReviewRecipe.overlapsFloating(safe[2], safe, 1080, 2379))
        assertEquals(1, CoupangReviewRecipe.candidates(safe, screenH = 2379, screenW = 1080).size)
        assertTrue(CoupangReviewRecipe.blockedCandidates(safe, screenH = 2379, screenW = 1080).isEmpty())
    }

    @Test
    fun `맨위로 노드 크기가 없어도 기본 크기로 넓혀 겹침을 판정한다`() {
        val top = placed("맨위로", 1000, 2200) // w·h 0 → 기본 지름 140 + 여백 48
        // 중심 y=1970 은 화면 아래 400px 밖(1979 이하)이고 모서리 구역(2119 이상)도 아니지만
        // 맨위로 사각형(882..1118 × 2082..2318)과는 겹친다.
        val near = coverList(top, editX = 860, editY = 1970, editW = 160, editH = 240)
        assertTrue(CoupangReviewRecipe.overlapsFloating(near[2], near, 1080, 2379))
        assertTrue(CoupangReviewRecipe.candidates(near, screenH = 2379, screenW = 1080).isEmpty())
        assertEquals(1, CoupangReviewRecipe.blockedCandidates(near, screenH = 2379, screenW = 1080).size)

        val far = coverList(top, editX = 500, editY = 1500, editW = 200, editH = 100)
        assertFalse(CoupangReviewRecipe.overlapsFloating(far[2], far, 1080, 2379))
        assertEquals(1, CoupangReviewRecipe.candidates(far, screenH = 2379, screenW = 1080).size)
    }

    @Test
    fun `맨위로 노드가 없어도 화면 아래 가장자리와 우하단 모서리는 피한다`() {
        assertNotNull(CoupangReviewRecipe.topButton(listOf(placed("맨위로", 1000, 2200)), 2379))
        assertNull(CoupangReviewRecipe.topButton(emptyList(), 2379))
        assertNull(CoupangReviewRecipe.topButton(listOf(placed("편집하기", 540, 1000)), 2379))

        // 화면 아래 가장자리: 중심 y 가 2379-400=1979 안쪽이면 탭하지 않는다.
        val bottom = coverList(null, editX = 540, editY = 2200, editW = 600, editH = 120)
        assertTrue(CoupangReviewRecipe.overlapsFloating(bottom[2], bottom, 1080, 2379))
        assertTrue(CoupangReviewRecipe.candidates(bottom, screenH = 2379, screenW = 1080).isEmpty())
        assertEquals(1, CoupangReviewRecipe.blockedCandidates(bottom, screenH = 2379, screenW = 1080).size)

        // 맨위로 노드가 없어도 우하단 모서리(가로 240 × 세로 260: 840..1080 × 2119..2379) 안쪽은 피한다.
        val corner = coverList(null, editX = 980, editY = 1975, editW = 200, editH = 320)
        assertFalse("아래 가장자리 규칙 밖", corner[2].y > 2379 - CoupangReviewRecipe.BOTTOM_SAFE_PX)
        assertTrue(CoupangReviewRecipe.overlapsFloating(corner[2], corner, 1080, 2379))
        assertEquals(1, CoupangReviewRecipe.blockedCandidates(corner, screenH = 2379, screenW = 1080).size)

        // 같은 높이라도 왼쪽(화면 가운데)은 안전하다.
        val left = coverList(null, editX = 500, editY = 1900, editW = 160, editH = 100)
        assertFalse(CoupangReviewRecipe.overlapsFloating(left[2], left, 1080, 2379))
        assertEquals(1, CoupangReviewRecipe.candidates(left, screenH = 2379, screenW = 1080).size)
    }

    // ------------------------------------------------- 맞춤 문구 배치 (v5.1.1)

    @Test
    fun `맞춤 문구는 상품명에 들어 있는 가장 긴 키워드로 고르고 기본 문구 대신 쓴다`() {
        val drafts = mapOf(
            "곰곰" to CoupangReviewRecipe.Phrase("곰곰 제품, 만족해요", "곰곰 기본 문구 본문입니다."),
            "무항생제" to CoupangReviewRecipe.Phrase("곰곰 무항생제 대란, 푸짐해요", "대란 맞춤 본문입니다. 신선하게 잘 받았습니다."),
            "플레인 요거트" to CoupangReviewRecipe.Phrase("플레인 요거트 1.8L, 넉넉해요", "요거트 맞춤 본문입니다. 한 통이 넉넉합니다.")
        )
        val picked = CoupangReviewRecipe.phraseFor("곰곰 무항생제 신선한 대란, 30구, 1개", drafts)
        assertEquals("곰곰 무항생제 대란, 푸짐해요", picked.summary)
        assertEquals("대란 맞춤 본문입니다. 신선하게 잘 받았습니다.", picked.body)
        assertEquals(picked.summary + "\n" + picked.body, picked.text)

        val yo = CoupangReviewRecipe.phraseFor("서울우유 더 진한 순수 플레인 요거트 1.8L, 1개입", drafts)
        assertEquals("플레인 요거트 1.8L, 넉넉해요", yo.summary)

        // 띄어쓰기가 달라도 키워드가 들어 있으면 맞춤 문구.
        val spacing = mapOf("라이트닝 케이블" to CoupangReviewRecipe.Phrase("아이폰 8핀 케이블, 1m", "케이블이 깔끔하게 도착했습니다."))
        val cable = CoupangReviewRecipe.phraseFor("신지모루 아이폰 8핀 고속충전 라이트닝케이블, 1m, 화이트", spacing)
        assertEquals("아이폰 8핀 케이블, 1m", cable.summary)
    }

    @Test
    fun `맞춤 문구가 없거나 상품명이 안 맞으면 기본 정형 문구로 돌아간다`() {
        val drafts = mapOf("대란" to CoupangReviewRecipe.Phrase("곰곰 대란, 푸짐해요", "대란 맞춤 본문입니다."))
        val title = "울샴푸 오리지널 리필, 2.3L, 1개"
        val fb = CoupangReviewRecipe.phraseFor(title, drafts)
        assertEquals(CoupangReviewRecipe.phrase(title), fb)
        assertEquals(fb, CoupangReviewRecipe.phraseFor(title))
        assertEquals(fb, CoupangReviewRecipe.phraseFor(title, emptyMap()))
        assertNull(CoupangReviewRecipe.matchDraft("", drafts))
        assertNull(CoupangReviewRecipe.matchDraft("   ", drafts))
    }

    @Test
    fun `규칙을 어긴 맞춤 문구는 버리고 기본 문구로 채운다`() {
        val tooLong = CoupangReviewRecipe.Phrase(
            "곰곰 무항생제 대란을 주문해 보니 정말 푸짐하고 좋아요, 아주 만족", "본문입니다."
        )
        assertTrue(tooLong.summary.length > CoupangReviewRecipe.SUMMARY_MAX)
        assertFalse(CoupangReviewRecipe.validPhrase(tooLong))
        val noComma = CoupangReviewRecipe.Phrase("곰곰 대란 푸짐해요", "본문입니다.")
        assertFalse(CoupangReviewRecipe.validPhrase(noComma))
        val midDot = CoupangReviewRecipe.Phrase("곰곰 대란, 푸짐·신선해요", "본문입니다.")
        assertFalse(CoupangReviewRecipe.validPhrase(midDot))
        val midDotBody = CoupangReviewRecipe.Phrase("곰곰 대란, 푸짐해요", "품질·포장 모두 좋습니다.")
        assertFalse(CoupangReviewRecipe.validPhrase(midDotBody))
        val multiline = CoupangReviewRecipe.Phrase("곰곰 대란,\n푸짐해요", "본문입니다.")
        assertFalse(CoupangReviewRecipe.validPhrase(multiline))
        val emptyBody = CoupangReviewRecipe.Phrase("곰곰 대란, 푸짐해요", "   ")
        assertFalse(CoupangReviewRecipe.validPhrase(emptyBody))
        assertTrue(CoupangReviewRecipe.validPhrase(CoupangReviewRecipe.Phrase("곰곰 대란, 푸짐해요", "신선하게 도착했습니다.")))

        val drafts = mapOf(
            "대란" to tooLong,
            "울샴푸" to noComma,
            "베이컨" to midDot,
            "요거트" to midDotBody
        )
        for (t in listOf("곰곰 대란 30구", "울샴푸 리필 2.3L", "존쿡 베이컨 200g", "플레인 요거트 1.8L")) {
            assertEquals(CoupangReviewRecipe.phrase(t), CoupangReviewRecipe.phraseFor(t, drafts))
        }
    }

    @Test
    fun `맞춤 문구 JSON 맵과 배열을 읽고 규칙을 어긴 항목은 버린다`() {
        val mapJson = """
            {
              "customDrafts": {
                "무항생제 대란": {"summary": "곰곰 무항생제 대란, 푸짐해요", "body": "신선한 대란이 도착했습니다. 포장도 꼼꼼합니다."},
                "울샴푸": {"summary": "쉼표 없는 요약은 버린다", "body": "본문입니다."},
                "시크릿데이": {"summary": "오버나이트 생리대, 10개입 3세트", "body": "가운뎃점·이 있으면 버립니다."}
              }
            }
        """.trimIndent()
        val parsed = CoupangReviewRecipe.parseDrafts(mapJson)
        assertEquals(1, parsed.size)
        assertTrue(parsed.containsKey("무항생제 대란"))
        assertEquals("곰곰 무항생제 대란, 푸짐해요", parsed["무항생제 대란"]?.summary)

        val arrayJson = """
            [
              {"keyword": "라이트닝 케이블", "summary": "아이폰 8핀 케이블, 1m", "body": "케이블이 깔끔하게 포장되어 도착했습니다."},
              {"keyword": "", "summary": "키워드 없음, 버림", "body": "본문입니다."},
              {"keyword": "바디에 가운뎃점", "summary": "요약, 쉼표 있음", "body": "본문에 가운뎃점·이 있습니다."}
            ]
        """.trimIndent()
        val fromArray = CoupangReviewRecipe.parseDrafts(arrayJson)
        assertEquals(1, fromArray.size)
        assertTrue(fromArray.containsKey("라이트닝 케이블"))

        // 값이 "요약\n본문" 글 하나인 꼴도 읽는다.
        val simple = CoupangReviewRecipe.parseDrafts(
            "{\"대란\": \"곰곰 대란, 푸짐해요\\n신선한 대란이 도착했습니다.\"}"
        )
        assertEquals("곰곰 대란, 푸짐해요", simple["대란"]?.summary)
        assertEquals("신선한 대란이 도착했습니다.", simple["대란"]?.body)

        // 깨진 JSON·빈 입력은 빈 맵 → 기본 정형 문구로 폴백.
        assertTrue(CoupangReviewRecipe.parseDrafts("not json").isEmpty())
        assertTrue(CoupangReviewRecipe.parseDrafts("").isEmpty())
        assertTrue(CoupangReviewRecipe.parseDrafts("{}").isEmpty())
    }

    @Test
    fun `JSON 맞춤 문구로 채운 문구도 요약 30자 이하 쉼표 가운뎃점 금지를 지킨다`() {
        val parsed = CoupangReviewRecipe.parseDrafts(
            "{\"대란\": {\"summary\": \"곰곰 무항생제 대란, 푸짐해요\", \"body\": \"신선한 대란이 도착했습니다. 포장도 꼼꼼합니다.\"}}"
        )
        val p = CoupangReviewRecipe.phraseFor("곰곰 무항생제 신선한 대란, 30구, 1개", parsed)
        assertEquals("곰곰 무항생제 대란, 푸짐해요", p.summary)
        assertTrue(p.summary.length <= CoupangReviewRecipe.SUMMARY_MAX)
        assertTrue(p.summary.contains(','))
        assertFalse(p.summary.contains('·'))
        assertFalse(p.body.contains('·'))
        // 맞지 않는 상품은 기본 문구 — 기본 문구도 같은 규칙이다.
        val d = CoupangReviewRecipe.phraseFor("울샴푸 오리지널 리필, 2.3L", parsed)
        assertEquals(CoupangReviewRecipe.phrase("울샴푸 오리지널 리필, 2.3L"), d)
        assertTrue(d.summary.length <= CoupangReviewRecipe.SUMMARY_MAX)
        assertTrue(d.summary.contains(','))
        assertFalse(d.summary.contains('·'))
    }
}
