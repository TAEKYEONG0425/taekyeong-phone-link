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
}
