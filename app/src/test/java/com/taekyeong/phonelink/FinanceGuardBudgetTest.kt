package com.taekyeong.phonelink

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FinanceGuard(접근성 화면 조작 차단)와 가계부 결제 알림 읽기(NotificationListener)의 분리 (v5.0.0).
 *
 * - 금융 앱 화면을 읽고 누르는 접근성 조작은 예전 그대로 [FinanceGuard] 가 막는다.
 * - 결제 '알림'은 [BudgetFilter] 가 카드·페이·은행 앱 패키지에서 골라 가계부로 보낸다
 *   — 접근성 서비스가 아니므로 FinanceGuard 와 충돌하지 않는다.
 */
class FinanceGuardBudgetTest {

    @Test
    fun `금융 앱 화면 조작 차단은 그대로 유지된다`() {
        assertTrue(FinanceGuard.isBlocked("com.kakaopay.app"))
        assertTrue(FinanceGuard.isBlocked("com.kakaopay.app.payment"))
        assertTrue(FinanceGuard.isBlocked("viva.republica.toss"))
        assertTrue(FinanceGuard.isBlocked("com.kbcard.cxh.appcard"))
        assertTrue(FinanceGuard.isBlocked("com.hyundaicard.appcard"))
        assertTrue(FinanceGuard.isBlocked("com.shinhancard.smartshinhan"))
        assertTrue(FinanceGuard.isBlocked("com.kakaobank.channel"))
        assertTrue(FinanceGuard.isBlocked("com.nhn.android.pay"))
        assertEqualsMessage("금융 앱이라 열 수 없습니다")
    }

    @Test
    fun `자기 앱과 메신저·쇼핑은 막지 않는다`() {
        assertFalse(FinanceGuard.isBlocked("com.taekyeong.phonelink"))
        assertFalse(FinanceGuard.isBlocked("com.kakao.talk"))
        assertFalse(FinanceGuard.isBlocked("com.nhn.android.search"))
        assertFalse(FinanceGuard.isBlocked("com.coupang.mobile"))
        assertFalse(FinanceGuard.isBlocked(null))
    }

    @Test
    fun `같은 금융 앱의 결제 알림은 가계부로 읽는다`() {
        // 접근성 화면 조작은 막히지만(위 테스트), 결제 알림 수집은 따로 동작한다.
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.hyundaicard.appcard",
                "현대카드",
                "12/21 09:10 스타벅스 5,600원 승인",
            ),
        )
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.kakaopay.app",
                "카카오페이",
                "스타벅스 5,600원 결제",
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
    fun `메신저 알림은 가계부로 읽지 않는다`() {
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.kakao.talk",
                "김규리",
                "스타벅스 5,600원 승인했어",
            ),
        )
        assertFalse(BudgetFilter.shouldCapture("com.taekyeong.phonelink", "금콩", "결제 5,600원 승인"))
    }

    private fun assertEqualsMessage(expected: String) {
        org.junit.Assert.assertEquals(expected, FinanceGuard.message())
    }
}
