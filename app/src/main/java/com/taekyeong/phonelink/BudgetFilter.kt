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
 *    다만 v5.0.2부터 `com.kakao.talk`의 **공식 알림톡**(공과금·카드·은행·간편결제)만 예외로
 *    읽고(아래 5), v5.0.3부터 삼성·구글 메시지 앱의 **공식 금융 결제·입금 SMS**도 예외로
 *    읽는다(아래 6).
 * 2. 금액("…원" 또는 "₩…")이 있어야 한다.
 * 3. 광고·이벤트·한도·취소 같은 안내는 버린다. `잔액`도 원칙적으로 버리되(v5.0.9),
 *    `입금`·`출금`·`이체`·`결제`·`승인`·`자동이체` 같은 거래 동작 낱말이 함께 있으면 통과시킨다
 *    (예: NH콕뱅크 `농협 입금225,000원 … 잔액 1,234,567원`). `잔액 부족`은 거래 낱말이 있어도 버린다.
 * 4. 승인·결제·출금·입금 같은 결제 동작 낱말이나 카드사·은행 이름이 있어야 한다.
 * 5. 카카오톡 예외 — 발신자/제목이 공식 채널 화이트리스트(공과금 + 카드·은행·간편결제)이고,
 *    금액과 고지·납부 또는 결제 낱말(요금·청구·납부·자동이체·출금·결제·고지·승인·입금 등)이
 *    있어야 통과한다. 개인 카톡 대화는 제목이 화이트리스트가 아니므로 본문에 금액이 있어도
 *    차단한다. 공식 채널이어도 광고·이벤트·쿠폰·비밀번호·인증번호 등이 있으면 차단한다.
 *    화이트리스트 경로에서는 기존 `IGNORE_KEYWORDS`의 `청구`만 빼고 판별한다
 *    ("이번 달 청구금액 45,200원"이 막히지 않도록).
 * 6. 문자 앱 예외(v5.0.3) — 삼성 메시지·구글 메시지(`com.samsung.android.messaging`,
 *    `com.google.android.apps.messaging`)는 계속 `IGNORED_PACKAGES`에 두고, 금액 · 카드사/은행/
 *    간편결제 이름 · 결제 낱말(승인·결제·출금·입금 등)이 **모두** 있고 광고·인증번호·취소 등
 *    차단 낱말이 없을 때만 통과한다. 일반 개인 문자·택배·인증번호·광고 문자는 차단한다.
 * 7. 국내 주요 은행 확장(v5.0.9) — NH콕뱅크(`nh.smart.nhcok`)처럼 패키지명에 `bank`/`card`/`pay`/`toss`가
 *    없는 은행 앱도 [KNOWN_APPS]·[PAYMENT_PACKAGE_PREFIXES]로 잡고, 은행 줄임말(KB·NH·카뱅·토뱅 등)은
 *    SMS·알림톡 본문에서도 알아본다.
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
        // 은행 (v5.0.9 — 국내 주요 은행·상호금융·인터넷은행 확장)
        // KB국민
        "com.kbstar.kbbank" to "KB국민은행",
        "com.kbstar.liivbank" to "KB국민은행",
        "com.kbstar.starbanking" to "KB국민은행",
        "com.kbstar.kbbanksmart" to "KB국민은행",
        // 신한
        "com.shinhan.sbanking" to "신한은행",
        "com.shinhan.global.sol" to "신한은행",
        "com.shinhan.o2o" to "신한은행",
        // 우리
        "com.wooribank.smart.npib" to "우리은행",
        "com.wooribank.smart.mw" to "우리은행",
        // 하나
        "com.hanabank.ebk.channel.android.hananbank" to "하나은행",
        "com.kebhana.hanapush" to "하나은행",
        // NH농협 (패키지명에 bank/card/pay/toss가 없어 별도 등록)
        "com.nhbank.nhbanking" to "NH농협은행",
        "nh.smart.nhcok" to "NH콕뱅크",
        "nh.smart.allonebank" to "NH올원뱅크",
        "nh.smart.nhallonebank" to "NH올원뱅크",
        "nh.smart.banking" to "NH스마트뱅킹",
        // IBK기업
        "com.ibk.android.omni" to "IBK기업은행",
        "com.ibk.neobanking" to "IBK기업은행",
        // 인터넷은행
        "com.kakaobank.channel" to "카카오뱅크",
        "com.kbank.app" to "케이뱅크",
        "com.kbankwith.smartbank" to "케이뱅크",
        // 지방은행·특수은행·상호금융
        "com.dgb.dgbank" to "iM뱅크",
        "com.bsnb.bsb" to "BNK부산은행",
        "com.knbank.knbank" to "BNK경남은행",
        "com.knb.psb" to "BNK경남은행",
        "com.kjbank.kjb" to "광주은행",
        "com.jbbank.jbbank" to "전북은행",
        "kr.co.jbbank.jbbank" to "전북은행",
        "com.suhyup.pes" to "Sh수협은행",
        "com.suhyup.psmb" to "Sh수협은행",
        "com.suhyup.sbank" to "Sh수협은행",
        "com.kfcc.mg" to "새마을금고",
        "kr.co.kfcc.mobilebank" to "새마을금고",
        "kr.co.cu.onbank" to "신협",
        "com.epost.psf.smartpostbank" to "우체국예금",
        "com.sc.mobanking" to "SC제일은행",
        "com.sc.scbank" to "SC제일은행",
        "com.citibank.mobile" to "씨티은행",
    )

    /**
     * 패키지 **접두사**로만 알려진 은행·상호금융 앱 (v5.0.9).
     * 앱 버전마다 꼬리 패키지명이 바뀌는 곳(광주·제주·SC제일·신협·산업은행·전북 등)과
     * `nh.smart.*`·`com.nonghyup.*` NH 앱을 받아 준다. 정확한 키는 [KNOWN_APPS]가 먼저다.
     */
    private val KNOWN_PACKAGE_PREFIXES: List<Pair<String, String>> = listOf(
        "nh.smart." to "NH농협은행",
        "com.nonghyup." to "NH농협은행",
        "com.kwangjubank." to "광주은행",
        "com.jejubank." to "제주은행",
        "com.standardchartered." to "SC제일은행",
        "com.shinhyup." to "신협",
        "com.kdb." to "KDB산업은행",
        "kr.co.jbbank." to "전북은행",
    )

    /**
     * 카드사·은행·간편결제 이름 (v5.0.0 → v5.0.3 확장).
     * SMS·카톡 본문에서 금융 기관 이름을 알아볼 때와, 카톡 공식 채널 화이트리스트를 만들 때
     * 함께 쓴다. v5.0.3에서 `BC카드`·`씨티카드`·`수협`·`신협`·`새마을금고`·`SC제일은행`·
     * 지방은행·간편결제(`KB페이`·`SOL페이`·`페이코`·`PAYCO`) 등을 더했다.
     */
    private val CARD_NAMES = listOf(
        "삼성카드", "현대카드", "KB국민카드", "국민카드", "KB카드", "신한카드", "롯데카드", "하나카드",
        "우리카드", "NH농협카드", "농협카드", "NH카드", "BC카드", "비씨카드", "씨티카드",
        "삼성페이", "카카오페이", "네이버페이", "토스", "토스페이", "KB페이", "SOL페이",
        "페이코", "PAYCO",
        // 인터넷은행
        "카카오뱅크", "토스뱅크", "케이뱅크",
        // 은행(풀네임) — v5.0.9에서 국내 주요 은행 전체로 확장
        "국민은행", "KB국민은행", "신한은행", "SOL은행", "우리은행", "하나은행", "KEB하나은행",
        "농협은행", "NH농협은행", "NH콕뱅크", "NH올원뱅크", "NH스마트뱅킹",
        "기업은행", "IBK기업은행", "iM뱅크", "대구은행",
        "부산은행", "BNK부산은행", "경남은행", "BNK경남은행", "광주은행", "전북은행", "제주은행",
        "수협은행", "Sh수협은행", "수협", "신협", "새마을금고", "우체국",
        "SC제일은행", "SC제일", "씨티은행", "한국산업은행", "산업은행", "KDB산업은행",
        // SMS·알림톡 본문에 찍히는 줄임말
        "KB국민", "NH농협", "IBK기업", "BNK부산", "BNK경남", "MG새마을", "KEB하나",
        "농협", "국민", "신한", "우리", "하나", "기업", "카뱅", "케뱅", "토뱅", "씨티",
    )

    /**
     * 알림톡 **발신자/제목**에는 쓰이지 않는 맨몸 별칭 (v5.0.9).
     * 본문 판별([hasCardName])에는 쓰지만 채널 이름 화이트리스트에는 넣지 않아,
     * `우리`·`국민`처럼 흔한 낱말이 채널 제목에 걸려 일반 알림톡이 통과하는 일을 막는다.
     */
    private val GENERIC_BANK_ALIASES: Set<String> = setOf(
        "농협", "국민", "신한", "우리", "하나", "기업", "씨티", "카뱅", "케뱅", "토뱅",
        "KB국민", "NH농협", "IBK기업", "BNK부산", "BNK경남", "MG새마을", "KEB하나",
    )

    /**
     * 2~3글자 영문 은행 약어 — 영문 낱말 안에 들어 있을 때(`bookbag`의 `kb`)는 걸리지 않게
     * 앞뒤가 영문자가 아닐 때만 맞춘다. `KB국민`, `NH농협`처럼 한글이 붙은 형태는 그대로 걸린다.
     */
    private val LATIN_BANK_ALIAS_REGEX = Regex("""(?<![A-Za-z])(?:KB|NH|IBK|BNK|KDB|MG|KEB|SC)(?![A-Za-z])""", RegexOption.IGNORE_CASE)

    /** 공식 카카오톡 알림톡(공과금·고지서) 채널 (v5.0.2). */
    private val BILL_CHANNELS: List<String> = listOf(
        "대성에너지", "한국전력", "한전", "도시가스", "상수도", "수도요금",
        "아파트아이", "관리비", "국민건강보험", "국민연금",
    )

    /**
     * 공식 카카오톡 알림톡 채널 화이트리스트 (v5.0.2 공과금 → v5.0.3 카드·은행·간편결제 확장).
     * 발신자/제목(`title`)에 이 이름이 들어 있을 때만 카카오톡 알림을 읽는다.
     */
    val OFFICIAL_KAKAO_CHANNELS: List<String> =
        (BILL_CHANNELS + CARD_NAMES.filterNot { it in GENERIC_BANK_ALIASES }).distinct()

    const val KAKAO_TALK_PACKAGE: String = "com.kakao.talk"
    const val SAMSUNG_MESSAGING_PACKAGE: String = "com.samsung.android.messaging"
    const val GOOGLE_MESSAGING_PACKAGE: String = "com.google.android.apps.messaging"

    /** 삼성·구글 메시지 앱 — 공식 금융 결제·입금 SMS 만 예외로 읽는다 (v5.0.3). */
    private val SMS_PACKAGES: Set<String> = setOf(
        SAMSUNG_MESSAGING_PACKAGE,
        GOOGLE_MESSAGING_PACKAGE,
    )

    /**
     * 결제 앱은 아니고 공식 알림톡·공식 금융 SMS 만 읽는 앱의 표시 이름.
     * [KNOWN_APPS]와 나눠 두어 [isPaymentApp]이 이 앱들을 결제 앱으로 보지 않게 한다.
     */
    val ALERT_ONLY_APPS: Map<String, String> = mapOf(
        KAKAO_TALK_PACKAGE to "카카오톡",
        SAMSUNG_MESSAGING_PACKAGE to "삼성 메시지",
        GOOGLE_MESSAGING_PACKAGE to "구글 메시지",
    )

    /** 패키지 이름에 이 낱말이 있으면 금융 앱으로 본다(카드사 이름이 틀려도 잡히도록). */
    private val PAYMENT_PACKAGE_HINTS = listOf("card", "pay", "bank", "toss")

    /**
     * 패키지 이름의 `card`·`pay`·`bank`·`toss` 단서가 없는 은행·상호금융 앱 접두사 (v5.0.9).
     * 예: `nh.smart.nhcok`(NH콕뱅크), `com.nonghyup.*`, `com.standardchartered.*`, `com.shinhyup.*`.
     */
    private val PAYMENT_PACKAGE_PREFIXES = listOf(
        "nh.smart.", "com.nonghyup.", "com.kbstar.", "com.shinhan.", "com.wooribank.",
        "com.hanabank.", "com.kebhana.", "com.ibk.", "com.kakaobank.", "com.kbank",
        "com.dgb.", "com.bsnb.", "com.knbank.", "com.knb.", "com.kjbank.", "com.jbbank.",
        "kr.co.jbbank.", "com.suhyup.", "com.kfcc.", "kr.co.kfcc.", "kr.co.cu.", "com.shinhyup.",
        "com.epost.", "com.sc.mobanking", "com.sc.scbank", "com.standardchartered.",
        "com.citibank.", "com.kdb.", "com.kwangjubank.", "com.jejubank.",
    )

    /** 절대 읽지 않는 앱 — 메신저·SNS·시스템 (메시지 앱의 공식 금융 SMS 만 별도 분기로 통과) */
    val IGNORED_PACKAGES: Set<String> = setOf(
        "android",
        "com.android.systemui",
        KAKAO_TALK_PACKAGE,
        GOOGLE_MESSAGING_PACKAGE,
        SAMSUNG_MESSAGING_PACKAGE,
        "com.samsung.android.mobileservice",
        "com.instagram.android",
        "com.nhn.android.band",
        "com.facebook.katana",
        "com.twitter.android",
        "com.android.vending",
        "com.google.android.gms",
        "com.samsung.android.app.updatecenter",
    )

    private const val BALANCE_KEYWORD = "잔액"

    private val IGNORE_KEYWORDS = listOf(
        "광고", "이벤트", "혜택", "쿠폰", "적립", "포인트", "한도", "당첨", "설문",
        "청구", "결제예정", "결제 예정", "잔액 부족", "잔액부족", BALANCE_KEYWORD,
        "비밀번호", "인증번호", "로그인",
        "승인취소", "취소", "환불", "가입", "신청 안내", "공지",
    )

    private val PAY_KEYWORDS = listOf(
        "승인", "결제", "출금", "입금", "이체", "사용", "자동결제", "인출", "충전",
    )

    /** 공식 알림톡(공과금·고지서)에 있어야 하는 고지·납부 낱말 (v5.0.2). */
    private val BILL_KEYWORDS = listOf(
        "요금", "청구", "납부", "자동이체", "출금", "결제", "고지",
    )

    /** 공식 알림톡 경로에서는 `청구`만 빼고 기존 차단 낱말을 그대로 쓴다. */
    private val OFFICIAL_IGNORE_KEYWORDS = IGNORE_KEYWORDS.filterNot { it == "청구" }

    private val AMOUNT_REGEX = Regex("""\d[\d,]*\s*원""")
    private val AMOUNT_PLAIN_REGEX = Regex("""₩\s?\d[\d,]*""")

    fun appLabel(packageName: String): String =
        KNOWN_APPS[packageName]
            ?: KNOWN_PACKAGE_PREFIXES.firstOrNull { packageName.startsWith(it.first) }?.second
            ?: ALERT_ONLY_APPS[packageName]
            ?: packageName

    fun isPaymentApp(packageName: String): Boolean {
        val pkg = packageName.trim().lowercase()
        if (pkg.isEmpty() || pkg in IGNORED_PACKAGES) return false
        if (KNOWN_APPS.keys.any { it.equals(pkg, ignoreCase = true) }) return true
        if (PAYMENT_PACKAGE_PREFIXES.any { pkg.startsWith(it) }) return true
        return PAYMENT_PACKAGE_HINTS.any { pkg.contains(it) }
    }

    fun hasAmount(text: String): Boolean =
        AMOUNT_REGEX.containsMatchIn(text) || AMOUNT_PLAIN_REGEX.containsMatchIn(text)

    /** `입출금 알림` 제목의 `입출금`은 입금·출금 방향을 알려 주지 않으므로 동작 낱말로 보지 않는다 (v5.0.9). */
    fun hasPayKeyword(text: String): Boolean {
        val cleaned = text.replace("입출금", "")
        return PAY_KEYWORDS.any { cleaned.contains(it) }
    }

    fun hasCardName(text: String): Boolean =
        CARD_NAMES.any { text.contains(it, ignoreCase = true) } || LATIN_BANK_ALIAS_REGEX.containsMatchIn(text)

    /**
     * 차단 낱말 검사 (v5.0.9).
     * `잔액`은 단순 잔액 조회(`현재 잔액 500,000원`)만 막고, `입금`·`출금`·`이체`·`결제`·`승인`·`자동이체` 같은
     * 거래 동작 낱말([PAY_KEYWORDS])이 함께 있는 알림(`농협 입금225,000원 … 잔액 1,234,567원`)은 통과시킨다.
     * 단 `잔액 부족`은 거래 낱말이 있어도 차단한다.
     */
    private fun matchesIgnore(text: String, keywords: List<String>): Boolean {
        val pay = hasPayKeyword(text)
        return keywords.any { kw -> text.contains(kw) && !(kw == BALANCE_KEYWORD && pay) }
    }

    fun isIgnorable(text: String): Boolean = matchesIgnore(text, IGNORE_KEYWORDS)

    /** 발신자/제목이 공식 알림톡 채널인지 (공과금 + 카드·은행·간편결제). */
    fun isOfficialKakaoChannel(title: String): Boolean =
        OFFICIAL_KAKAO_CHANNELS.any { title.contains(it, ignoreCase = true) }

    /** 고지·납부 낱말이 있는지. */
    fun hasBillKeyword(text: String): Boolean = BILL_KEYWORDS.any { text.contains(it) }

    private fun isIgnorableOfficial(text: String): Boolean =
        matchesIgnore(text, OFFICIAL_IGNORE_KEYWORDS)

    /**
     * 카카오톡(`com.kakao.talk`) 알림 중 공식 알림톡만 통과시킨다 (v5.0.2 → v5.0.3).
     *
     * - 제목(`title`)이 화이트리스트 채널(공과금 + 카드·은행·간편결제)이어야 한다 —
     *   일반 친구 대화는 본문에 금액이 있어도 차단.
     * - 금액(`…원` 또는 `₩…`)과 고지·납부 또는 결제 낱말(`hasBillKeyword`/`hasPayKeyword`)이
     *   있어야 한다 (v5.0.3에서 카드 승인·은행 입금 알림톡을 위해 결제 낱말도 허용).
     * - `청구`를 뺀 차단 낱말(광고·이벤트·혜택·쿠폰·비밀번호·인증번호·취소 등)이 있으면 버린다.
     */
    fun shouldCaptureKakaoAlert(title: String, text: String): Boolean {
        val channel = title.trim()
        if (channel.isEmpty() || !isOfficialKakaoChannel(channel)) return false
        val blob = "$channel ${text.trim()}".trim()
        if (!hasAmount(blob)) return false
        if (isIgnorableOfficial(blob)) return false
        return hasBillKeyword(blob) || hasPayKeyword(blob)
    }

    /**
     * 삼성·구글 메시지 앱의 **공식 금융 결제·입금 SMS** 만 통과시킨다 (v5.0.3).
     *
     * - 금액(`…원`/`₩…`), 카드사·은행·간편결제 이름(`CARD_NAMES`), 결제 낱말(`PAY_KEYWORDS`)이
     *   **모두** 있어야 한다.
     * - 광고·이벤트·쿠폰·인증번호·비밀번호·승인취소·환불 등 차단 낱말이 있으면 버린다.
     * - 일반 개인 문자·택배·인증번호·광고 문자는 이 세 조건을 못 채워 차단된다.
     */
    fun shouldCaptureFinancialSms(title: String, text: String): Boolean {
        val blob = "${title.trim()} ${text.trim()}".trim()
        if (blob.isEmpty()) return false
        if (!hasAmount(blob)) return false
        if (!hasCardName(blob)) return false
        if (!hasPayKeyword(blob)) return false
        return !isIgnorable(blob)
    }

    /** 이 알림을 가계부로 보낼지 판단한다. */
    fun shouldCapture(packageName: String, title: String, text: String): Boolean {
        val pkg = packageName.trim().lowercase()
        if (pkg == KAKAO_TALK_PACKAGE) {
            return shouldCaptureKakaoAlert(title, text)
        }
        if (pkg in SMS_PACKAGES) {
            return shouldCaptureFinancialSms(title, text)
        }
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
