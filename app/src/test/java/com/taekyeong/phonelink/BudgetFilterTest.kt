package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BudgetFilterTest {

    @Test
    fun `삼성카드 승인 알림은 감지한다`() {
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.samsungcard.mpocket",
                "삼성카드",
                "12/13 09:12 스타벅스 5,600원 승인",
            ),
        )
    }

    @Test
    fun `삼성페이 결제 알림은 감지한다`() {
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.samsung.android.spay",
                "삼성페이",
                "스타벅스 5,600원 결제",
            ),
        )
    }

    @Test
    fun `간편결제 알림은 감지한다`() {
        assertTrue(BudgetFilter.shouldCapture("com.kakaopay.app", "카카오페이", "결제 12,000원"))
        assertTrue(BudgetFilter.shouldCapture("viva.republica.toss", "토스", "이마트 32,500원 승인"))
    }

    @Test
    fun `은행 출금·입금 알림은 감지한다`() {
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.kbstar.kbbank",
                "KB국민은행",
                "12/13 09:10 출금 50,000원 김철수",
            ),
        )
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.kakaobank.channel",
                "카카오뱅크",
                "입금 300,000원 이영희",
            ),
        )
    }

    @Test
    fun `패키지 이름이 낯설어도 card pay bank 가 들어가면 감지한다`() {
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.unknown.cardapp",
                "카드",
                "스타벅스 5,600원 승인",
            ),
        )
    }

    @Test
    fun `카카오톡 같은 메신저는 읽지 않는다`() {
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.kakao.talk",
                "김규리",
                "스타벅스 5,600원 승인했어",
            ),
        )
    }

    @Test
    fun `카드사가 아닌 앱의 주문 알림은 감지하지 않는다`() {
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.baemin.order",
                "배달의민족",
                "주문하신 메뉴 12,000원 결제 완료",
            ),
        )
    }

    @Test
    fun `광고 이벤트 한도 안내는 버린다`() {
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.hyundaicard.appcard",
                "현대카드",
                "이벤트 참여하고 5,000원 할인 받으세요",
            ),
        )
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.shinhancard.smartshinhan",
                "신한카드",
                "이번 달 이용한도 3,000,000원 안내",
            ),
        )
    }

    @Test
    fun `금액이 없는 알림은 버린다`() {
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.samsungcard.mpocket",
                "삼성카드",
                "결제가 승인되었습니다",
            ),
        )
    }

    @Test
    fun `승인취소·환불 알림은 버린다`() {
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.samsungcard.mpocket",
                "삼성카드",
                "스타벅스 5,600원 승인취소",
            ),
        )
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.samsungcard.mpocket",
                "삼성카드",
                "스타벅스 5,600원 환불",
            ),
        )
    }

    @Test
    fun `금액을 숫자로 뽑아낸다`() {
        assertEquals(5600L, BudgetFilter.amountHint("12/13 09:12 스타벅스 5,600원 승인"))
        assertEquals(12000L, BudgetFilter.amountHint("₩12,000 결제"))
        assertEquals(null, BudgetFilter.amountHint("결제 알림"))
    }

    @Test
    fun `기록 문장은 길면 줄인다`() {
        val long = "가".repeat(200)
        val summary = BudgetFilter.summary("삼성카드", long, maxLength = 20)
        assertEquals(20, summary.length)
        assertTrue(summary.endsWith("…"))
    }

    @Test
    fun `같은 알림은 짧은 시간 안에 한 번만 통과한다`() {
        val guard = BudgetRecentGuard(windowMs = 60_000L)
        val key = BudgetFilter.dedupeKey("com.samsungcard.mpocket", "삼성카드", "5,600원 승인")
        assertTrue(guard.accept(key, now = 1_000L))
        assertFalse(guard.accept(key, now = 2_000L))
        assertTrue(guard.accept(key, now = 62_000L))
        assertNotNull(guard)
    }
}
