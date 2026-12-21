package com.taekyeong.phonelink

/**
 * 가계부 결제 알림 판별기 (v5.0.0 — `Taeri_budget/android/PaymentFilter.kt` 에서 옮김).
 *
 * 안드로이드 클래스에 기대지 않는 순수 코틀린이라 단위 테스트로 검증한다.
 * 이 판별기는 **알림(NotificationListenerService)** 만 본다 — 금융 앱 화면을 읽고
 * 누르는 접근성 조작은 [FinanceGuard] 가 그대로 막는다(둘은 별개다).
 *
 * 규칙
 * 1. 카드·페이·은행 앱(패키지명 기준)만 본다. 카카오톡 같은 메신저·SNS 알림은 읽지 않는다.
 * 2. 금액("…원" 또는 "₩…")이 있어야 한다.
 * 3. 광고·이벤트·한도·잔액·취소 같은 안내는 버린다.
 * 4. 승인·결제·출금·입금 같은 결제 동작 낱말이나 카드사·은행 이름이 있어야 한다.
 */
object BudgetFilter {

    /** 알려진 카드사·페이·은행 앱 패키지 → 설정 화면에 보여 줄 이름 */
    val KNOWN_APPS: Map<String, String> = mapOf(
        // 카드사
        "com.samsungcard.mpocket" to "삼성카드",
        "com.hyundaicard.appcard" to "현대카드",
        "com.kbcard.cxh.appcard" to "KB국민카드",
        "com.kbcard.kbkookmincard" to "KB국민카드",
        "com.shinhancard.smartshinhan" to "신한카드",
        "com.lottecard.lottecard" to "롯데카드",
        "com.hanaskcard.paycla" to "하나카드",
        "com.wooricard.smartapp" to "우리카드",
        "com.nhcard.nhcardapp" to "NH농협카드",
        // 간편결제
        "com.samsung.android.spay" to "삼성페이",
        "com.kakaopay.app" to "카카오페이",
        "viva.republica.toss" to "토스",
        "com.nhn.android.naverpay" to "네이버페이",
        "com.google.android.apps.walletnfcrel" to "Google 월렛",
        // 은행
        "com.kbstar.kbbank" to "KB국민은행",
        "com.kbstar.liivbank" to "KB국민은행",
        "com.shinhan.sbanking" to "신한은행",
        "com.wooribank.smart.npib" to "우리은행",
        "com.hanabank.ebk.channel.android.hananbank" to "하나은행",
        "com.nhbank.nhbanking" to "NH농협은행",
        "com.kakaobank.channel" to "카카오뱅크",
        "com.ibk.android.omni" to "IBK기업은행",
        "com.epost.psf.smartpostbank" to "우체국예금",
        "com.dgb.dgbank" to "iM뱅크",
        "com.bsnb.bsb" to "BNK부산은행",
        "com.kbank.app" to "케이뱅크",
    )

    /** 패키지 이름에 이 낱말이 있으면 금융 앱으로 본다(카드사 이름이 틀려도 잡히도록). */
    private val PAYMENT_PACKAGE_HINTS = listOf("card", "pay", "bank", "toss")

    /** 절대 읽지 않는 앱 — 메신저·SNS·시스템 */
    val IGNORED_PACKAGES: Set<String> = setOf(
        "android",
        "com.android.systemui",
        "com.kakao.talk",
        "com.google.android.apps.messaging",
        "com.samsung.android.messaging",
        "com.samsung.android.mobileservice",
        "com.instagram.android",
        "com.nhn.android.band",
        "com.facebook.katana",
        "com.twitter.android",
        "com.android.vending",
        "com.google.android.gms",
        "com.samsung.android.app.updatecenter",
    )

    private val CARD_NAMES = listOf(
        "삼성카드", "현대카드", "국민카드", "KB카드", "신한카드", "롯데카드", "하나카드",
        "우리카드", "농협카드", "NH카드", "삼성페이", "카카오페이", "네이버페이", "토스페이",
        "카카오뱅크", "토스뱅크", "케이뱅크", "국민은행", "신한은행", "우리은행", "하나은행",
        "농협은행", "기업은행", "iM뱅크", "대구은행", "부산은행", "우체국",
    )

    private val IGNORE_KEYWORDS = listOf(
        "광고", "이벤트", "혜택", "쿠폰", "적립", "포인트", "한도", "당첨", "설문",
        "청구", "결제예정", "결제 예정", "잔액", "비밀번호", "인증번호", "로그인",
        "승인취소", "취소", "환불", "가입", "신청 안내", "공지",
    )

    private val PAY_KEYWORDS = listOf(
        "승인", "결제", "출금", "입금", "이체", "사용", "자동결제", "인출", "충전",
    )

    private val AMOUNT_REGEX = Regex("""\d[\d,]*\s*원""")
    private val AMOUNT_PLAIN_REGEX = Regex("""₩\s?\d[\d,]*""")

    fun appLabel(packageName: String): String = KNOWN_APPS[packageName] ?: packageName

    fun isPaymentApp(packageName: String): Boolean {
        val pkg = packageName.trim().lowercase()
        if (pkg.isEmpty() || pkg in IGNORED_PACKAGES) return false
        if (KNOWN_APPS.keys.any { it.equals(pkg, ignoreCase = true) }) return true
        return PAYMENT_PACKAGE_HINTS.any { pkg.contains(it) }
    }

    fun hasAmount(text: String): Boolean =
        AMOUNT_REGEX.containsMatchIn(text) || AMOUNT_PLAIN_REGEX.containsMatchIn(text)

    fun hasPayKeyword(text: String): Boolean = PAY_KEYWORDS.any { text.contains(it) }

    fun hasCardName(text: String): Boolean = CARD_NAMES.any { text.contains(it, ignoreCase = true) }

    fun isIgnorable(text: String): Boolean = IGNORE_KEYWORDS.any { text.contains(it) }

    /** 이 알림을 가계부로 보낼지 판단한다. */
    fun shouldCapture(packageName: String, title: String, text: String): Boolean {
        if (!isPaymentApp(packageName)) return false
        val blob = "${title.trim()} ${text.trim()}".trim()
        if (blob.isEmpty()) return false
        if (!hasAmount(blob)) return false
        if (isIgnorable(blob)) return false
        return hasPayKeyword(blob) || hasCardName(blob)
    }

    /** 로그에 보여 줄 금액(원) — 저장은 서버가 다시 계산한다. */
    fun amountHint(text: String): Long? {
        val withWon = AMOUNT_REGEX.findAll(text)
            .mapNotNull { it.value.replace(Regex("[^0-9]"), "").toLongOrNull() }
            .filter { it > 0 }
            .toList()
        if (withWon.isNotEmpty()) return withWon.max()
        return AMOUNT_PLAIN_REGEX.find(text)
            ?.value?.replace(Regex("[^0-9]"), "")?.toLongOrNull()?.takeIf { it > 0 }
    }

    /** 알림 한 건을 알아보는 짧은 문장 — 설정 화면 로그용 */
    fun summary(title: String, text: String, maxLength: Int = 80): String {
        val merged = "$title $text".replace(Regex("\\s+"), " ").trim()
        return if (merged.length <= maxLength) merged else merged.take(maxLength - 1) + "…"
    }

    /** 같은 알림이 여러 번 올 때(알림 갱신) 한 번만 보내기 위한 열쇠 */
    fun dedupeKey(packageName: String, title: String, text: String): String =
        "$packageName|${title.trim()}|${text.trim()}"
}
