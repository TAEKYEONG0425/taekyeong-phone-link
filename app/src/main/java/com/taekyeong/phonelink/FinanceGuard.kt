package com.taekyeong.phonelink

import android.content.Context
import android.content.pm.PackageManager
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
 *
 * Every block is written down: the last [MAX_LOG] moments, with the reason and
 * the app's name, so the owner can see in the app what was stopped and when
 * instead of taking it on trust. The log is for the owner's eyes only — it is
 * never handed to the model.
 */
object FinanceGuard {
    /** Records kept; older ones fall off the end. */
    const val MAX_LOG = 20

    /** How long a block keeps the bubble's dot red. */
    private const val RED_MS = 30_000L

    /** The same app refused twice this fast is one line in the log, not two. */
    private const val DEDUPE_MS = 5_000L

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
        "com.liberty.mobile",
        // 인터넷전문은행·카드·간편결제 중 위 목록에 없던 것
        "com.kakaobank",            // 카카오뱅크
        "com.samsung.android.monimo", // 삼성 모니모
        "com.bccard.paybooc",        // BC 페이북
        "com.nhn.android.pay",       // 네이버페이
        // 가상자산 거래소: 입출금·주문이 돈을 움직이는 화면이라 같은 선으로 막는다
        "com.dunamu.exchange",       // 업비트
        "com.btckorea.bithumb",      // 빗썸
        "kr.co.coinone.android"      // 코인원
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

    /** One line of the owner-facing log. */
    class Entry(val at: Long, val why: String, val pkg: String, val app: String) {
        fun line(): String {
            val f = SimpleDateFormat("MM-dd HH:mm:ss", Locale.KOREA)
            return f.format(Date(at)) + " · " + why + " · " + app
        }
    }

    /** When something was last stopped, so the bubble can show red. */
    @Volatile
    var lastBlockAt: Long = 0L
        private set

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

    /**
     * True when [pkg] is a finance app, and — before answering — the refusal is
     * written into the owner's log. Every place that would read or press goes
     * through this, so a block never happens without a trace.
     */
    fun gate(ctx: Context, pkg: String?): Boolean {
        val blocked = isBlocked(pkg)
        if (blocked) record(ctx, pkg.orEmpty(), message())
        return blocked
    }

    /** The app's own name as the launcher shows it, for the owner's log. */
    fun appName(ctx: Context, pkg: String): String {
        if (pkg.isBlank()) return "알 수 없는 앱"
        return try {
            val pm = ctx.packageManager
            val info = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(info).toString()
        } catch (e: Throwable) {
            pkg
        }
    }

    /** Appends one refusal, newest first, keeping at most [MAX_LOG]. */
    fun record(ctx: Context, pkg: String, why: String) {
        val now = System.currentTimeMillis()
        lastBlockAt = now
        val app = appName(ctx, pkg)
        try {
            val arr = JSONArray(Prefs.guardLog(ctx))
            val items = ArrayList<JSONObject>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                items.add(o)
            }
            // A read followed by a screenshot of the same guarded app, or a
            // retry a moment later, is still one event on the owner's screen.
            val first = items.firstOrNull()
            if (first != null &&
                first.optString("pkg", "") == pkg &&
                first.optString("why", "") == why &&
                now - first.optLong("at", 0L) < DEDUPE_MS
            ) {
                return
            }
            val fresh = ArrayList<JSONObject>(items.size + 1)
            fresh.add(
                JSONObject()
                    .put("at", now)
                    .put("why", why)
                    .put("pkg", pkg)
                    .put("app", app)
            )
            fresh.addAll(items)
            val out = JSONArray()
            for (o in fresh.take(MAX_LOG)) out.put(o)
            Prefs.setGuardLog(ctx, out.toString())
        } catch (e: Throwable) {
            // The log is a courtesy; a broken read must never block the guard.
        }
    }

    /** The log, newest first. */
    fun history(ctx: Context): List<Entry> {
        val out = ArrayList<Entry>()
        try {
            val arr = JSONArray(Prefs.guardLog(ctx))
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    Entry(
                        o.optLong("at", 0L),
                        o.optString("why", ""),
                        o.optString("pkg", ""),
                        o.optString("app", "")
                    )
                )
            }
        } catch (e: Throwable) {
            // no log yet
        }
        return out
    }

    fun clearHistory(ctx: Context) = Prefs.setGuardLog(ctx, "[]")

    /** Whether the guard stopped something recently enough to show red. */
    fun recentlyBlocked(): Boolean =
        lastBlockAt > 0L && System.currentTimeMillis() - lastBlockAt < RED_MS

    /** True when the package manager even knows the app (for the "installed" hint). */
    fun installed(ctx: Context, pkg: String): Boolean = try {
        ctx.packageManager.getApplicationInfo(pkg, PackageManager.GET_META_DATA)
        true
    } catch (e: Throwable) {
        false
    }
}
