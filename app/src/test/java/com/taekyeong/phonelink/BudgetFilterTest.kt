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

    // ---- v5.0.3: 카톡 공식 금융 채널 확장 + 삼성·구글 메시지 공식 금융 SMS 예외 ----

    @Test
    fun `카카오톡 삼성카드 공식 알림톡 승인은 감지한다`() {
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.kakao.talk",
                "삼성카드",
                "12/21 12:30 스타벅스 24,500원 승인",
            ),
        )
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.kakao.talk",
                "삼성카드",
                "이번 달 결제금액 1,250,000원 안내",
            ),
        )
    }

    @Test
    fun `삼성 메시지 현대카드 승인 SMS 는 감지한다`() {
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.samsung.android.messaging",
                "현대카드",
                "[Web발신] 현대카드 승인 김*경 24,500원 일시불",
            ),
        )
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.google.android.apps.messaging",
                "1588-0000",
                "[Web발신] 현대카드 승인 김*경 24,500원 일시불",
            ),
        )
    }

    @Test
    fun `일반 문자는 카드사명이 없으면 차단한다`() {
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.samsung.android.messaging",
                "김규리",
                "내일 20,000원 보내줄게",
            ),
        )
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.google.android.apps.messaging",
                "010-1234-5678",
                "내일 20,000원 보내줄게",
            ),
        )
        // 카드사명은 있어도 결제 낱말·금액 조건을 못 채우면 버린다.
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.samsung.android.messaging",
                "현대카드",
                "내일 20,000원 보내줄게",
            ),
        )
    }

    @Test
    fun `일반 카톡 친구 대화는 v5_0_3 이후에도 차단한다`() {
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.kakao.talk",
                "김규리",
                "현대카드 24,500원 승인했어",
            ),
        )
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.kakao.talk",
                "가족방",
                "삼성카드 결제 5,600원 출금됐대",
            ),
        )
    }

    @Test
    fun `추가된 카드사·은행·간편결제 알림톡과 SMS 를 감지한다`() {
        // 카톡 공식 채널
        assertTrue(BudgetFilter.shouldCapture("com.kakao.talk", "BC카드", "12/21 09:00 스타벅스 6,500원 승인"))
        assertTrue(BudgetFilter.shouldCapture("com.kakao.talk", "PAYCO", "결제 12,000원"))
        assertTrue(BudgetFilter.shouldCapture("com.kakao.talk", "SC제일은행", "출금 100,000원"))
        assertTrue(BudgetFilter.shouldCapture("com.kakao.talk", "신협", "입금 50,000원"))
        assertTrue(BudgetFilter.shouldCapture("com.kakao.talk", "새마을금고", "자동이체 출금 30,000원"))
        // 삼성·구글 메시지 공식 금융 SMS
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.samsung.android.messaging",
                "BC카드",
                "[Web발신] BC카드 승인 24,500원 일시불",
            ),
        )
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.google.android.apps.messaging",
                "SC제일은행",
                "[Web발신] SC제일은행 입금 1,200,000원",
            ),
        )
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.samsung.android.messaging",
                "PAYCO",
                "PAYCO 결제 8,900원",
            ),
        )
    }

    @Test
    fun `추가된 채널이라도 광고·인증번호·취소 문자는 버린다`() {
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.kakao.talk",
                "BC카드",
                "광고 이벤트 참여하고 10,000원 할인 받으세요",
            ),
        )
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.kakao.talk",
                "신한카드",
                "인증번호 123456 승인 10,000원",
            ),
        )
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.samsung.android.messaging",
                "BC카드",
                "[광고] BC카드 결제 10,000원 할인 이벤트",
            ),
        )
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.google.android.apps.messaging",
                "SC제일은행",
                "SC제일은행 인증번호 123456 입금 10,000원",
            ),
        )
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.samsung.android.messaging",
                "BC카드",
                "BC카드 24,500원 승인취소",
            ),
        )
        assertFalse(
            BudgetFilter.shouldCapture(
                "com.google.android.apps.messaging",
                "현대카드",
                "현대카드 24,500원 결제 취소 안내",
            ),
        )
    }

    @Test
    fun `메시지 앱은 결제 앱 목록과 분리되어 있고 표시 이름이 정해져 있다`() {
        assertEquals("삼성 메시지", BudgetFilter.appLabel("com.samsung.android.messaging"))
        assertEquals("구글 메시지", BudgetFilter.appLabel("com.google.android.apps.messaging"))
        assertFalse(BudgetFilter.isPaymentApp("com.samsung.android.messaging"))
        assertFalse(BudgetFilter.isPaymentApp("com.google.android.apps.messaging"))
        assertTrue("com.samsung.android.messaging" in BudgetFilter.IGNORED_PACKAGES)
        assertTrue("com.google.android.apps.messaging" in BudgetFilter.IGNORED_PACKAGES)
    }

    // ---- v5.0.9: NH콕뱅크 입출금 알림 · 국내 주요 은행 확장 · 거래 동반 잔액 통과 ----

    @Test
    fun `NH콕뱅크 입출금 알림은 감지한다`() {
        assertTrue(
            BudgetFilter.shouldCapture(
                "nh.smart.nhcok",
                "입출금 알림",
                "농협 입금225,000원 12/22 13:47 302-****-8399-91 대구세명학교 잔...",
            ),
        )
        assertTrue(
            BudgetFilter.shouldCapture(
                "nh.smart.nhcok",
                "입출금 알림",
                "농협 입금225,000원 12/22 13:47 302-****-8399-91 대구세명학교 잔액 1,234,567원",
            ),
        )
        assertEquals("NH콕뱅크", BudgetFilter.appLabel("nh.smart.nhcok"))
    }

    @Test
    fun `NH 앱은 패키지명에 bank 가 없어도 은행 앱으로 잡는다`() {
        assertTrue(BudgetFilter.isPaymentApp("nh.smart.nhcok"))
        assertTrue(BudgetFilter.isPaymentApp("nh.smart.allonebank"))
        assertTrue(BudgetFilter.isPaymentApp("nh.smart.nhallonebank"))
        assertTrue(BudgetFilter.isPaymentApp("nh.smart.banking"))
        assertTrue(BudgetFilter.isPaymentApp("com.nonghyup.nhmall"))
        assertEquals("NH올원뱅크", BudgetFilter.appLabel("nh.smart.nhallonebank"))
        assertEquals("NH스마트뱅킹", BudgetFilter.appLabel("nh.smart.banking"))
        // 엉뚱한 앱은 여전히 금융 앱이 아니다
        assertFalse(BudgetFilter.isPaymentApp("com.example.nh.smart.calculator"))
        assertFalse(BudgetFilter.isPaymentApp("com.baemin.order"))
    }

    @Test
    fun `국내 주요 은행 앱 알림을 은행별로 감지한다`() {
        val cases = listOf(
            Triple("com.kbstar.kbbank", "KB국민은행", "입금 100,000원 홍길동 잔액 1,234,567원"),
            Triple("com.kbstar.starbanking", "KB국민은행", "출금 50,000원 김철수 잔액 900,000원"),
            Triple("com.shinhan.sbanking", "신한은행", "신한은행 입금 300,000원 박영희 잔액 1,000,000원"),
            Triple("com.shinhan.global.sol", "SOL", "SOL페이 결제 12,000원"),
            Triple("com.wooribank.smart.npib", "우리은행", "출금 30,000원 이몽룡 잔액 500,000원"),
            Triple("com.wooribank.smart.mw", "우리은행", "우리은행 입금 20,000원 성춘향 잔액 500,000원"),
            Triple("com.hanabank.ebk.channel.android.hananbank", "하나은행", "하나은행 입금 50,000원 홍길동 잔액 1,000,000원"),
            Triple("com.kebhana.hanapush", "하나은행", "하나은행 출금 10,000원 홍길동 잔액 100,000원"),
            Triple("com.ibk.android.omni", "기업은행", "IBK기업은행 입금 70,000원 회사명 잔액 2,000,000원"),
            Triple("com.ibk.neobanking", "IBK기업은행", "IBK기업은행 출금 40,000원 홍길동 잔액 1,000,000원"),
            Triple("com.kakaobank.channel", "카카오뱅크", "입금 30,000원 이영희 잔액 800,000원"),
            Triple("com.kbankwith.smartbank", "케이뱅크", "출금 20,000원 홍길동 잔액 300,000원"),
            Triple("com.kbank.app", "케이뱅크", "케이뱅크 입금 10,000원 홍길동 잔액 100,000원"),
            Triple("viva.republica.toss", "토스뱅크", "토스뱅크 입금 15,000원 홍길동 잔액 200,000원"),
            Triple("com.dgb.dgbank", "iM뱅크", "iM뱅크 입금 25,000원 홍길동 잔액 750,000원"),
            Triple("com.bsnb.bsb", "BNK부산은행", "BNK부산은행 입금 50,000원 홍길동 잔액 1,000,000원"),
            Triple("com.knbank.knbank", "BNK경남은행", "BNK경남은행 출금 20,000원 홍길동 잔액 500,000원"),
            Triple("com.knb.psb", "BNK경남은행", "경남은행 입금 30,000원 홍길동 잔액 500,000원"),
            Triple("com.kjbank.kjb", "광주은행", "광주은행 입금 40,000원 홍길동 잔액 400,000원"),
            Triple("com.kwangjubank.smart", "광주은행", "광주은행 출금 10,000원 홍길동 잔액 400,000원"),
            Triple("com.jbbank.jbbank", "전북은행", "전북은행 입금 5,000원 홍길동 잔액 50,000원"),
            Triple("kr.co.jbbank.smart", "전북은행", "전북은행 출금 5,000원 홍길동 잔액 50,000원"),
            Triple("com.jejubank.smart", "제주은행", "제주은행 입금 9,000원 홍길동 잔액 90,000원"),
            Triple("com.suhyup.sbank", "Sh수협은행", "Sh수협은행 입금 60,000원 홍길동 잔액 600,000원"),
            Triple("com.suhyup.pes", "Sh수협은행", "수협은행 출금 20,000원 홍길동 잔액 600,000원"),
            Triple("com.kfcc.mg", "새마을금고", "MG새마을금고 입금 50,000원 홍길동 잔액 500,000원"),
            Triple("kr.co.kfcc.mobilebank", "새마을금고", "새마을금고 출금 10,000원 홍길동 잔액 500,000원"),
            Triple("kr.co.cu.onbank", "신협", "신협 입금 20,000원 홍길동 잔액 200,000원"),
            Triple("com.shinhyup.smart", "신협", "신협 출금 10,000원 홍길동 잔액 200,000원"),
            Triple("com.epost.psf.smartpostbank", "우체국예금", "우체국 입금 50,000원 홍길동 잔액 500,000원"),
            Triple("com.sc.mobanking", "SC제일은행", "SC제일은행 입금 80,000원 홍길동 잔액 800,000원"),
            Triple("com.standardchartered.smart", "SC제일은행", "SC제일은행 출금 20,000원 홍길동 잔액 800,000원"),
            Triple("com.citibank.mobile", "씨티은행", "씨티은행 입금 50,000원 홍길동 잔액 500,000원"),
            Triple("com.kdb.smart", "KDB산업은행", "KDB산업은행 입금 100,000원 회사명 잔액 1,000,000원"),
        )
        for ((pkg, title, text) in cases) {
            assertTrue("$pkg $text", BudgetFilter.shouldCapture(pkg, title, text))
            assertTrue("$pkg isPaymentApp", BudgetFilter.isPaymentApp(pkg))
        }
        assertEquals("KB국민은행", BudgetFilter.appLabel("com.kbstar.starbanking"))
        assertEquals("iM뱅크", BudgetFilter.appLabel("com.dgb.dgbank"))
        assertEquals("광주은행", BudgetFilter.appLabel("com.kwangjubank.smart"))
        assertEquals("제주은행", BudgetFilter.appLabel("com.jejubank.smart"))
        assertEquals("KDB산업은행", BudgetFilter.appLabel("com.kdb.smart"))
    }

    @Test
    fun `단순 잔액 조회는 버리고 거래에 딸린 잔액은 통과시킨다`() {
        assertFalse(BudgetFilter.shouldCapture("com.kbstar.kbbank", "KB국민은행", "현재 잔액 500,000원"))
        assertFalse(BudgetFilter.shouldCapture("nh.smart.nhcok", "입출금 알림", "잔액 1,234,567원"))
        assertFalse(
            BudgetFilter.shouldCapture("com.kbstar.kbbank", "KB국민은행", "잔액 부족으로 출금 50,000원 실패"),
        )
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.kbstar.kbbank",
                "KB국민은행",
                "KB국민은행 입금 50,000원 홍길동 잔액 1,000,000원",
            ),
        )
        // 공식 알림톡도 거래 낱말이 있으면 잔액과 함께 통과한다
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.kakao.talk",
                "KB국민은행",
                "입금 100,000원 홍길동 잔액 1,000,000원",
            ),
        )
        // 개인 카톡은 잔액·입금 낱말이 있어도 차단
        assertFalse(
            BudgetFilter.shouldCapture("com.kakao.talk", "김규리", "농협 입금 50,000원 잔액 1,000,000원"),
        )
    }

    @Test
    fun `KB·NH 같은 은행 줄임말이 들어간 금융 SMS 도 잔액과 함께 감지한다`() {
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.samsung.android.messaging",
                "KB국민",
                "[Web발신] KB국민은행 입금 100,000원 홍길동 잔액 1,234,567원",
            ),
        )
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.google.android.apps.messaging",
                "NH농협",
                "[Web발신] NH농협 입금225,000원 12/22 13:47 대구세명학교 잔액 1,234,567원",
            ),
        )
        assertTrue(
            BudgetFilter.shouldCapture(
                "com.samsung.android.messaging",
                "카뱅",
                "[Web발신] 카뱅 입금 30,000원 홍길동 잔액 800,000원",
            ),
        )
        // 영문 낱말 속 kb 는 은행 이름이 아니다
        assertFalse(BudgetFilter.hasCardName("bookbag 12,000원 결제"))
        assertTrue(BudgetFilter.hasCardName("KB국민은행 입금"))
        assertTrue(BudgetFilter.hasCardName("NH농협 입금"))
        assertTrue(BudgetFilter.hasCardName("토뱅 입금"))
    }
}
