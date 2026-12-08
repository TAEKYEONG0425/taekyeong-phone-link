package com.taekyeong.phonelink

/**
 * Code-level block for banking, securities, pay and payment apps.
 * Enforced before any read or gesture; the model cannot lift it.
 */
object FinanceGuard {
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

    fun isBlocked(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        val p = pkg.lowercase()
        // Our own app and the system UI are never finance apps.
        if (p == "com.taekyeong.phonelink") return false
        return blockedPrefixes.any { p.startsWith(it) }
    }

    fun message(): String = "금융 앱이라 열 수 없습니다"
}
