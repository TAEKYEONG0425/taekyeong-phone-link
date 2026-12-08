package com.taekyeong.phonelink

/**
 * Code-level block for banking, securities, pay and payment apps.
 * Enforced before any read or gesture; the model cannot lift it.
 *
 * The line is drawn on money, not on shopping. A free 체험단 신청, a review, a
 * free giveaway entry or a 0원 order never touches a bank, card or pay app, so
 * the messenger and shop apps they happen in (카카오톡 선물하기, 무신사, 쿠팡,
 * 네이버 …) are named in [shopAndmessengerPackages] and are never blocked here.
 * Only a real payment screen is stopped, and that is the model's rule in
 * ai_guide.txt — the app's hard block stays on the finance apps themselves.
 */
object FinanceGuard {
    /** Bank, securities, card and pay app ids. Blocked before any read/gesture. */
    private val blockedPrefixes = listOf(
        "com.kakaopay.app",
        "com.kakaopay",
        "viva.republica.toss",
        "com.samsung.android.spay",
        "com.samsung.android.samsungpay",
        "com.samsung.android.app.spay",
        "com.kbstar",
        "com.shinhan",
        "com.wooribank",
        "com.hanabank",
        "nh.smart",
        "nh.smarthome",
        "com.naverfin",
        "com.ibk",
        "com.kbankwith",
        "com.kakaobank.channel",
        "com.epost.psf",
        "com.skt.smartpay",
        "com.kt.olleh.pay",
        "com.ssg.ssgpay",
        "com.kbcard",
        "com.hyundaicard",
        "com.hmc.hyundaicard",
        "com.wooricard",
        "com.bccard",
        "com.nh.card",
        "com.shinhancard",
        "com.kbsec",
        "com.miraeasset",
        "com.nhqv",
        "com.kiwoom",
        "kr.co.banksalad",
        "com.tosspayments",
        "com.payco",
        "com.ktb.ktbank",
        "com.ahnlab.v3mobileplus",
        "com.liberty.mobile"
    )

    /**
     * Messengers and shops where the owner's free 체험단·리뷰·응모 work happens.
     * Checked first, so no entry above can ever catch one of these. They only
     * appear here to document the exception: shopping is not finance.
     */
    private val shopAndmessengerPackages = listOf(
        "com.kakao.talk",            // 카카오톡 (선물하기 포함)
        "com.kakao.talk.theme",
        "com.kakao.story",
        "com.musinsa.store",         // 무신사
        "com.musinsa.app",
        "com.coupang.mobile",        // 쿠팡
        "com.nhn.android.search",    // 네이버
        "com.nhn.android.nmap",
        "com.ebay.kr.gmarket",       // 지마켓
        "com.elevenst",              // 11번가
        "com.ssg.android.ssg",       // SSG
        "com.tmon",                  // 티몬
        "com.coupang.mobile.play",
        "com.lotte.lotteshopping",
        "com.hyundaihmall",
        "com.interpark.app"
    )

    private fun matches(pkg: String, entry: String): Boolean =
        pkg == entry || pkg.startsWith("$entry.")

    fun isBlocked(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        val p = pkg.lowercase()
        // Our own app and the system UI are never finance apps.
        if (p == "com.taekyeong.phonelink") return false
        if (shopAndmessengerPackages.any { matches(p, it) }) return false
        return blockedPrefixes.any { p.startsWith(it) }
    }

    fun message(): String = "금융 앱이라 열 수 없습니다"
}
