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

    // ---- v5.0.2: 공식 카카오톡 공과금·고지서 알림톡 예외 ----

    @Test
    fun `대성에너지 공식 알림톡 청구금액은 감지한다`() {
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.kakao.talk",
                "대성에너지",
                "이번 달 청구금액 45,200원",
            ),
        )
    }

    @Test
    fun `한국전력·건강보험 공식 알림톡도 감지한다`() {
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.kakao.talk",
                "한국전력",
                "전기요금 38,000원 자동이체 출금 안내",
            ),
        )
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.kakao.talk",
                "국민건강보험",
                "이번 달 보험료 135,000원 납부 안내",
            ),
        )
    }

    @Test
    fun `일반 카톡 친구 대화는 금액이 있어도 차단한다`() {
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.kakao.talk",
                "김규리",
                "오늘 점심 12,000원 입금해줘",
            ),
        )
        // 제목이 친구 이름이면 본문에 공과금 낱말·금액이 있어도 공식 알림톡이 아니다.
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.kakao.talk",
                "김규리",
                "대성에너지 요금 45,200원 납부했어",
            ),
        )
    }

    @Test
    fun `공식 채널이라도 광고·인증번호 같은 차단 낱말이 있으면 버린다`() {
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.kakao.talk",
                "대성에너지",
                "광고 이벤트 참여하고 요금 45,200원 할인 받으세요",
            ),
        )
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.kakao.talk",
                "한국전력",
                "인증번호 123456 요금 45,200원 결제 안내",
            ),
        )
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.kakao.talk",
                "아파트아이",
                "관리비 210,000원 쿠폰 혜택 안내",
            ),
        )
    }

    @Test
    fun `공식 채널이라도 금액이나 고지·납부 낱말이 없으면 버린다`() {
        assertFalse(BudgetFilter.shouldCapture("com.kakao.talk", "대성에너지", "요금 청구 안내"))
        assertFalse(BudgetFilter.shouldCapture("com.kakao.talk", "대성에너지", "45,200원"))
        assertFalse(BudgetFilter.shouldCapture("com.kakao.talk", "대성에너지", "이번 달 안내"))
    }

    @Test
    fun `카카오톡은 결제 앱 목록과 분리되어 있고 표시 이름은 카카오톡이다`() {
        assertEquals("카카오톡", BudgetFilter.appLabel("com.kakao.talk"))
        assertEquals("삼성카드", BudgetFilter.appLabel("com.samsungcard.mpocket"))
        // 개인 카톡 대화가 다른 경로(isPaymentApp)로는 절대 통과하지 않는다.
        assertFalse(BudgetFilter.isPaymentApp("com.kakao.talk"))
        assertTrue("com.kakao.talk" in BudgetFilter.IGNORED_PACKAGES)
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
