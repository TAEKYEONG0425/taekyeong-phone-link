package com.taekyeong.phonelink

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.view.View
import android.view.View.MeasureSpec
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * GEMS D안 팔레트 (v4.8.5) — 웜 아이보리 바탕 · 순백/크림 카드 · 보라/오렌지/다크 네이비 포인트.
 *
 * 디자인 원본은 `tmp/gems-ui/d.html` 이다. 값은 그 화면의 CSS 색을 그대로 옮겼다.
 */
internal object GemsD {
    val BG = 0xFFF7F4EE.toInt()
    val CARD = 0xFFFFFFFF.toInt()
    val BORDER = 0xFFEFEAE0.toInt()
    val LINE = 0xFFF4F0E9.toInt()
    val TRACK = 0xFFF0EDF5.toInt()
    val TRACK_BLUE = 0xFFEAF1FE.toInt()
    val TRACK_WARM = 0xFFF4F1EA.toInt()

    val INK = 0xFF1D2438.toInt()
    val INK_DEEP = 0xFF241F4A.toInt()
    val MID = 0xFF4E5670.toInt()
    val LABEL = 0xFF3E4660.toInt()
    val SOFT = 0xFF6B6F86.toInt()
    val SUB = 0xFF8A8FA3.toInt()
    val SUB_LIGHT = 0xFF9A9DB0.toInt()

    val NAVY = 0xFF1D2438.toInt()
    val PURPLE = 0xFF6A5AE0.toInt()
    val PURPLE_2 = 0xFF9B7BFF.toInt()
    val PURPLE_DARK = 0xFF2A2356.toInt()
    val PURPLE_LIGHT = 0xFFECE7FF.toInt()
    val PURPLE_TINT = 0xFFF3F0FF.toInt()

    val ORANGE = 0xFFFF9F43.toInt()
    val ORANGE_2 = 0xFFFFC078.toInt()
    val ORANGE_TEXT = 0xFFC76A00.toInt()
    val ORANGE_LIGHT = 0xFFFFF0DC.toInt()

    val GPT = 0xFF10B981.toInt()
    val GPT_2 = 0xFF4ADEB0.toInt()
    val BLUE = 0xFF3B82F6.toInt()
    val BLUE_2 = 0xFF7FB1FF.toInt()
    val UP = 0xFFF04452.toInt()
    val DOWN = 0xFF3B82F6.toInt()
    val GREEN = 0xFF0E8F6F.toInt()
    val RED_TINT = 0xFFFFF4E5.toInt()
    val GREEN_TINT = 0xFFEDF7F2.toInt()

    val HERO_A = 0xFFEAE4FF.toInt()
    val HERO_B = 0xFFFFF3E4.toInt()
}

/** D안 합의 점수 도넛 게이지 — 보라→오렌지 아크, 가운데 합의 점수. 합의 미확정이면 회색 링과 `--`. */
internal class GemsDonutGauge(
    context: Context,
    private val score: Double?,
    private val label: String = "합의"
) : View(context) {
    private val d = resources.displayMetrics.density
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 7f * d
        strokeCap = Paint.Cap.ROUND
    }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 7f * d
        color = 0xFFEEEAF8.toInt()
    }
    private val center = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = GemsD.SUB
        typeface = Typeface.DEFAULT_BOLD
    }

    private val shown: Boolean get() = score != null && score.isFinite()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val want = (62f * d).toInt()
        val w = resolveSize(want, widthMeasureSpec)
        val h = resolveSize(want, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        val size = minOf(width, height).toFloat()
        if (size <= 0f) return
        val radius = (size - ring.strokeWidth) / 2f
        val cx = width / 2f
        val cy = height / 2f
        canvas.drawCircle(cx, cy, radius, track)
        if (shown) {
            val fraction = (score!!.coerceIn(0.0, 100.0) / 100.0).toFloat()
            if (fraction > 0f) {
                val rect = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
                val stop = fraction.coerceAtLeast(0.001f)
                ring.shader = SweepGradient(
                    cx, cy,
                    intArrayOf(GemsD.PURPLE, GemsD.ORANGE, GemsD.ORANGE),
                    floatArrayOf(0f, stop, 1f)
                )
                canvas.save()
                canvas.rotate(-90f, cx, cy)
                canvas.drawArc(rect, 0f, 360f * fraction, false, ring)
                canvas.restore()
                ring.shader = null
            }
        }
        center.textSize = 15f * d
        center.color = if (shown) GemsD.PURPLE_DARK else GemsD.SUB
        val value = if (shown) formatScore(score!!) else "--"
        canvas.drawText(value, cx, cy + 4f * d, center)
        small.textSize = 8.5f * d
        canvas.drawText(if (shown) label else "대기", cx, cy + 14f * d, small)
    }

    companion object {
        fun formatScore(value: Double): String =
            if (abs(value - value.roundToInt()) < 0.005) value.roundToInt().toString()
            else String.format(Locale.US, "%.2f", value)
    }
}

/**
 * D안 업종 등락률 미니 막대 — 0 가운데에서 오른쪽(상승 빨강) / 왼쪽(하락 파랑)으로 뻗는다.
 * [value] 와 [peak] 는 등락률(%).
 */
internal class GemsDivergingBar(
    context: Context,
    private val value: Double,
    private val peak: Double
) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = resolveSize((8f * d).toInt(), heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0) return
        val midX = width / 2f
        val top = (height - 6f * d) / 2f
        val bottom = top + 6f * d
        // 회색 트랙
        paint.style = Paint.Style.FILL
        paint.color = GemsD.TRACK_WARM
        canvas.drawRoundRect(0f, top, width.toFloat(), bottom, 99f * d, 99f * d, paint)
        // 가운데 기준선
        paint.color = 0xFFE4DFD5.toInt()
        canvas.drawRect(midX - 0.5f * d, top, midX + 0.5f * d, bottom, paint)
        val ratio = if (peak <= 0.0) 0f else (abs(value) / peak).coerceIn(0.0, 1.0).toFloat()
        val half = midX
        val len = half * ratio
        if (len > 0f) {
            paint.color = if (value >= 0) GemsD.UP else GemsD.DOWN
            if (value >= 0) canvas.drawRoundRect(midX, top, (midX + len).coerceAtMost(width.toFloat()), bottom, 99f * d, 99f * d, paint)
            else canvas.drawRoundRect((midX - len).coerceAtLeast(0f), top, midX, bottom, 99f * d, 99f * d, paint)
        }
    }
}

/** 후보 카드 하나의 점수 묶음 — 실제 응답에 있는 값만 담고, 없으면 null(`--`)로 둔다. */
internal data class GemsScorecard(
    val code: String,
    val name: String,
    val price: Long?,
    val changePct: Double?,
    val state: String?,
    val score: Double?,
    val gpt: Long?,
    val gemini: Long?,
    val taekong: Long?,
    val paid: Boolean,
    val rank: Long? = null,
    val opinionOnly: Boolean = false,
    val summary: String? = null
) {
    val modelCount: Int get() = listOfNotNull(gpt, gemini, taekong).size
}

internal object GemsScorecards {

    /** 서버가 쓰는 모델 이름을 세 칸(GPT·GEMINI·TAEKONG)으로 맞춘다. */
    fun canonical(id: String?): String? = when (GemsConsensus.memberId(id)) {
        GemsConsensus.GPT -> "GPT"
        GemsConsensus.GEMINI -> "GEMINI"
        GemsConsensus.TAEKONG -> "TAEKONG"
        else -> null
    }

    private fun candidateScores(cand: JSONObject?): Triple<Long?, Long?, Long?> {
        var gpt: Long? = null
        var gemini: Long? = null
        var taekong: Long? = null
        val models = cand?.optJSONObject("models") ?: return Triple(null, null, null)
        for (key in models.keys()) {
            val row = models.optJSONObject(key) ?: continue
            val score = row.num("score")?.toLong() ?: continue
            when (canonical(key)) {
                "GPT" -> gpt = score
                "GEMINI" -> gemini = score
                "TAEKONG" -> taekong = score
            }
        }
        return Triple(gpt, gemini, taekong)
    }

    private fun fromReview(review: GemsScan.SessionReview?): Triple<Long?, Long?, Long?> {
        var gpt: Long? = null
        var gemini: Long? = null
        var taekong: Long? = null
        for (m in review?.models ?: emptyList()) {
            val score = m.score ?: continue
            when (canonical(m.id)) {
                "GPT" -> if (gpt == null) gpt = score
                "GEMINI" -> if (gemini == null) gemini = score
                "TAEKONG" -> if (taekong == null) taekong = score
            }
        }
        return Triple(gpt, gemini, taekong)
    }

    private fun combine(cand: JSONObject?, review: GemsScan.SessionReview?): Triple<Long?, Long?, Long?> {
        val a = candidateScores(cand)
        val b = fromReview(review)
        return Triple(a.first ?: b.first, a.second ?: b.second, a.third ?: b.third)
    }

    fun fromCandidate(
        cand: JSONObject,
        review: GemsScan.SessionReview?,
        name: String? = null,
        paid: Boolean = false
    ): GemsScorecard {
        val code = cand.str("symbol").ifBlank { cand.str("code") }
        val models = combine(cand, review)
        val state = review?.state?.takeIf { it.isNotBlank() } ?: cand.str("state").takeIf { it.isNotBlank() }
        val consensus = review?.consensus ?: cand.num("score")
        val price = cand.num("price")?.toLong() ?: review?.price
        val change = cand.num("change_pct")
        return GemsScorecard(
            code = code,
            name = name?.takeIf { it.isNotBlank() } ?: cand.str("name").ifBlank { code },
            price = price,
            changePct = change,
            state = state,
            score = consensus,
            gpt = models.first,
            gemini = models.second,
            taekong = models.third,
            paid = paid || cand.optJSONObject("models") != null,
            summary = cand.str("plan_status").takeIf { it.isNotBlank() }
        )
    }

    fun fromShortlist(
        item: GemsScan.ShortlistRow,
        name: String,
        review: GemsScan.SessionReview?,
        cand: JSONObject?
    ): GemsScorecard {
        val models = combine(cand, review)
        val state = review?.state?.takeIf { it.isNotBlank() }
            ?: cand?.str("state")?.takeIf { it.isNotBlank() }
        val consensus = review?.consensus ?: cand?.num("score")
        val price = cand?.num("price")?.toLong() ?: item.close ?: review?.price
        val change = cand?.num("change_pct")
        return GemsScorecard(
            code = item.code,
            name = item.name?.takeIf { it.isNotBlank() } ?: name,
            price = price,
            changePct = change,
            state = state,
            score = consensus,
            gpt = models.first,
            gemini = models.second,
            taekong = models.third,
            paid = true,
            rank = item.rank,
            opinionOnly = review?.opinionOnly == true,
            summary = null
        )
    }

    fun fromReviewOnly(review: GemsScan.SessionReview, name: String, fallbackPrice: Long? = null): GemsScorecard {
        val models = combine(null, review)
        return GemsScorecard(
            code = review.symbol,
            name = review.name?.takeIf { it.isNotBlank() } ?: name,
            price = review.price ?: fallbackPrice,
            changePct = null,
            state = review.state,
            score = review.consensus,
            gpt = models.first,
            gemini = models.second,
            taekong = models.third,
            paid = false,
            opinionOnly = review.opinionOnly
        )
    }
}

/** 검색기 포착 배지 글자 — v4.8.3 규칙 그대로. */
internal object GemsCapture {
    fun badge(bits: Int, paid: Boolean): String {
        val parts = ArrayList<String>()
        val count = GemsScan.overlapCount(bits)
        when {
            count >= 2 -> parts.add("★ " + count + "개 검색기 포착")
            count == 1 -> parts.add("검색기 포착")
            bits and 32 != 0 -> parts.add("6호 단독 뉴스")
        }
        if (paid) parts.add("★ 유료 AI 분석 대상")
        return parts.joinToString("  ·  ")
    }
}
