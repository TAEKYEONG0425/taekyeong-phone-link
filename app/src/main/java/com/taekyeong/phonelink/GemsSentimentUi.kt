package com.taekyeong.phonelink

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

/**
 * v5.0.12 — GEMS 탭 맨 위 **시장 심리·타이밍 대시보드** 카드.
 *
 * 기존 GEMS 화면(시장 한눈에 · 원격 상태 · 운용 현황 · 실거래/스냅샷/게이트웨이 카드)은
 * 그대로 두고, 그 위에 시장 심리 API(`GET /api/gems/market-sentiment`)에서 읽은
 * 공포·탐욕 게이지 · 종합 타이밍 배지 · 핵심 지표 신호등 · 뉴스 심리 · 관심종목을
 * 보여 준다.
 *
 * 상태 처리
 *  - 로딩: "시장 심리를 불러오고 있어요…"
 *  - 성공: 카드 전체 그림 (일부 섹션만 비어도 그 섹션만 "미수신" 안내)
 *  - 404(미배포)·502·타임아웃·비-JSON·`ok:false`: 사유 안내 + 「다시 시도」
 *  - 토큰 미설정: GEMS 설정에서 중계 토큰을 넣으라는 안내(네트워크를 부르지 않음)
 *  - 실패해도 직전 성공 값을 지우지 않고 "최신 갱신 실패 · 이전 값 표시"로 남긴다.
 *
 * [GemsMarkets] 와 같은 방식으로 자기가 만든 자리만 다시 그린다 — 시장 심리 응답이
 * 늦게 도착해도 GEMS 탭의 다른 카드는 그대로 남는다.
 */
internal class GemsSentimentUi {

    @Volatile
    private var result: GemsSentiment.Result? = null

    @Volatile
    private var pending = false

    /** 진행 중에 새로고침을 눌렀다 — 이번 응답이 끝나면 한 번 더 읽는다. */
    @Volatile
    private var again = false

    @Volatile
    private var lastAttemptAt = 0L

    private var repaint: (() -> Unit)? = null
    private var refreshNow: (() -> Unit)? = null
    private var activityRef: Activity? = null

    fun attached(): Boolean = repaint != null

    fun detach() {
        repaint = null
        refreshNow = null
        activityRef = null
    }

    /** 상단 ↻ 등에서 강제 재조회. 5초 제한 없이 바로 다시 읽는다. */
    fun refresh(force: Boolean = true) {
        if (force) refreshNow?.invoke() else activityRef?.let { load(it, false) }
    }

    /**
     * GEMS 탭 본문([parent]) 맨 앞에 카드 자리를 잡고 그린다.
     * 화면을 다시 그릴 때마다 새로 붙으며, 이전에 받은 값이 있으면 로딩 없이 그대로 보여 준다.
     */
    fun mount(activity: Activity, parent: LinearLayout) {
        activityRef = activity
        val ui = GemsDeskUi(activity)
        val host = ui.column()
        val box = ui.column()
        host.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        parent.addView(host, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        repaint = {
            box.removeAllViews()
            runCatching { render(activity, ui, box) }
                .onFailure { CrashCatcher.note(activity, "GEMS 시장 심리 그리기", it) }
        }
        refreshNow = { load(activity, true) }
        repaint?.invoke()
        load(activity, false)
    }

    // ------------------------------------------------------------ 읽기

    private fun intervalFor(r: GemsSentiment.Result): Long = when {
        r.ok -> ((r.snapshot?.cacheTtlSec ?: 300L).coerceIn(60L, 900L)) * 1000L
        r.tokenMissing || r.unavailable -> 300_000L
        else -> 30_000L
    }

    private fun load(activity: Activity, force: Boolean) {
        if (pending) {
            if (force) again = true
            return
        }
        val now = SystemClock.elapsedRealtime()
        val current = result
        if (!force && current != null && lastAttemptAt > 0L && now - lastAttemptAt < intervalFor(current)) return
        pending = true
        if (force) repaint?.invoke()
        val ctx = activity.applicationContext
        Bg.start("gems-sentiment") {
            val next = try {
                GemsSentiment.fetch(ctx)
            } catch (t: Throwable) {
                CrashCatcher.note(ctx, "GEMS 시장 심리 읽기", t)
                GemsSentiment.Result(false, 0, null, "시장 심리를 읽지 못했습니다 · " + (t.message ?: t.javaClass.simpleName))
            }
            val previous = result?.takeIf { it.ok && it.snapshot != null }
            // 새로 읽기가 실패해도 직전 성공 값은 지우지 않는다.
            val merged = if (next.ok) next else if (previous != null) {
                GemsSentiment.Result(false, next.code, previous.snapshot, next.error, next.unavailable, next.tokenMissing)
            } else next
            val againNow = again
            again = false
            lastAttemptAt = SystemClock.elapsedRealtime()
            result = merged
            pending = false
            val act = activityRef ?: activity
            try {
                act.runOnUiThread {
                    if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                    runCatching { repaint?.invoke() }
                        .onFailure { CrashCatcher.note(act, "GEMS 시장 심리 갱신", it) }
                    if (againNow) load(act, true)
                }
            } catch (t: Throwable) {
                CrashCatcher.note(ctx, "GEMS 시장 심리 화면 갱신 요청", t)
            }
        }
    }

    // ------------------------------------------------------------ 그리기

    private fun render(activity: Activity, ui: GemsDeskUi, box: LinearLayout) {
        with(ui) {
            val res = result
            val snap = res?.snapshot
            val card = column().apply {
                background = cardBg(GemsD.CARD, 20, GemsD.BORDER)
                setPadding(dp(15), dp(12), dp(15), dp(14))
            }
            box.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
            })

            // 머리 — 제목 · 상태 배지 · ↻
            val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(TextView(a).apply {
                text = "시장 심리 · 타이밍"
                textSize = 15f
                setTextColor(GemsD.INK)
                setTypeface(typeface, Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val badge = when {
                pending && res == null -> pill("불러오는 중", GemsD.PURPLE_LIGHT, GemsD.PURPLE)
                res == null -> pill("대기", GemsD.TRACK, GemsD.SUB)
                res.ok -> pill("정상", GemsD.GREEN_TINT, GemsD.GREEN)
                res.tokenMissing -> pill("토큰 필요", GemsD.ORANGE_LIGHT, GemsD.ORANGE_TEXT)
                res.unavailable -> pill("미배포", GemsD.ORANGE_LIGHT, GemsD.ORANGE_TEXT)
                res.snapshot != null -> pill("이전 값", GemsD.ORANGE_LIGHT, GemsD.ORANGE_TEXT)
                else -> pill("연결 실패", 0xFFFFE4E8.toInt(), 0xFFC03346.toInt())
            }
            head.addView(badge, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
            head.addView(TextView(a).apply {
                text = if (pending) "…" else "↻"
                textSize = 15f
                setTextColor(GemsD.PURPLE)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                minWidth = dp(44)
                minHeight = dp(40)
                isClickable = true
                isEnabled = !pending
                alpha = if (pending) 0.5f else 1f
                background = bg(GemsD.PURPLE_LIGHT, 18)
                contentDescription = "시장 심리 새로고침"
                setOnClickListener { load(activity, true) }
            }, LinearLayout.LayoutParams(-2, -2))
            card.addView(head)

            // 기준 시각 · 캐시 안내
            val stamps = ArrayList<String>()
            snap?.updatedAt?.takeIf { it.isNotBlank() }?.let { stamps.add("기준 " + it.clockLabel()) }
            GemsSentiment.cacheLabel(snap?.cacheTtlSec).takeIf { it.isNotBlank() }?.let { stamps.add(it) }
            if (stamps.isNotEmpty()) card.txt(stamps.joinToString(" · "), 11, GemsD.SUB)

            // 실패 안내 — 직전 값이 있으면 그 위에 경고만 띄운다.
            if (res != null && !res.ok) {
                val warm = res.tokenMissing || res.unavailable
                val banner = column().apply {
                    background = bg(if (warm) GemsD.ORANGE_LIGHT else 0xFFFFF1F2.toInt(), 14)
                    setPadding(dp(11), dp(9), dp(11), dp(10))
                }
                banner.addView(TextView(a).apply {
                    text = if (res.snapshot != null) "최신 갱신 실패 · 이전 값 표시" else "시장 심리를 불러오지 못했어요"
                    textSize = 13f
                    setTextColor(if (warm) GemsD.ORANGE_TEXT else 0xFFC03346.toInt())
                    setTypeface(typeface, Typeface.BOLD)
                })
                banner.addView(TextView(a).apply {
                    text = res.error ?: "사유 미수신"
                    textSize = 12f
                    setTextColor(GemsD.MID)
                    setLineSpacing(dp(2).toFloat(), 1f)
                    setPadding(0, dp(3), 0, 0)
                })
                if (!res.tokenMissing) {
                    banner.addView(TextView(a).apply {
                        text = "다시 시도"
                        textSize = 12f
                        setTextColor(0xFFFFFFFF.toInt())
                        setTypeface(typeface, Typeface.BOLD)
                        gravity = Gravity.CENTER
                        minHeight = dp(38)
                        isClickable = true
                        background = bg(GemsD.NAVY, 16)
                        setOnClickListener { load(activity, true) }
                    }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(6)
                    })
                } else {
                    banner.addView(TextView(a).apply {
                        text = "GEMS 탭 오른쪽 위 ⚙ → 운용 설정에서 중계 토큰을 저장한 뒤 ↻ 를 눌러 주세요."
                        textSize = 11.5f
                        setTextColor(GemsD.SUB)
                        setPadding(0, dp(4), 0, 0)
                    })
                }
                card.addView(banner, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(8)
                })
            }

            if (res == null) {
                card.txt(if (pending) "시장 심리를 불러오고 있어요…" else "시장 심리를 아직 불러오지 않았어요", 13, GemsD.SUB)
                return
            }
            if (snap == null) {
                when {
                    res.ok -> card.txt("시장 심리 자료가 비어 있습니다", 12, GemsD.SUB)
                    res.tokenMissing || res.unavailable -> card.txt(
                        "서버에 시장 심리 API가 준비되면 이 카드에 공포·탐욕 게이지와 종합 타이밍이 표시됩니다.",
                        12, GemsD.SUB
                    )
                }
                return
            }
            if (snap.empty) {
                card.txt("시장 심리 자료가 아직 없습니다 · 잠시 뒤 ↻ 로 다시 시도해 주세요.", 12, GemsD.SUB)
                return
            }

            drawFearGreed(ui, card, snap)
            drawVerdict(ui, card, snap.verdict)
            drawIndicators(ui, card, snap.indicators)
            drawNews(ui, activity, card, snap.news)
            drawWatchlist(ui, card, snap.watchlist)

            val foot = listOfNotNull(
                snap.updatedAt.takeIf { it.isNotBlank() }?.let { "기준 " + it.clockLabel() },
                GemsSentiment.cacheLabel(snap.cacheTtlSec).takeIf { it.isNotBlank() },
                "오라클 중계"
            ).joinToString(" · ")
            card.txt(foot, 10, GemsD.SUB_LIGHT)
        }
    }

    /** 1. 공포·탐욕 게이지 — 미국 · 한국. */
    private fun drawFearGreed(ui: GemsDeskUi, card: LinearLayout, snap: GemsSentiment.Snapshot) {
        with(ui) {
            card.txt("공포·탐욕 지수", 13, GemsD.INK, true)
            for ((label, fg) in listOf("미국" to snap.us, "한국" to snap.kr)) {
                val score = fg?.score
                val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                head.addView(TextView(a).apply {
                    text = label; textSize = 12.5f; setTextColor(GemsD.INK); setTypeface(typeface, Typeface.BOLD)
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                head.addView(TextView(a).apply {
                    text = GemsSentiment.formatScore(score)
                    textSize = 16f
                    setTextColor(fearGreedColor(score))
                    setTypeface(typeface, Typeface.BOLD)
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
                head.addView(TextView(a).apply {
                    text = when {
                        fg == null -> "미수신"
                        fg.label.isNotBlank() -> fg.label
                        else -> ""
                    }
                    textSize = 12f
                    setTextColor(if (fg == null) GemsD.SUB else fearGreedColor(score))
                    setTypeface(typeface, Typeface.BOLD)
                })
                card.addView(head, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(8)
                })
                card.addView(GemsSentimentGauge(a, score), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(16)).apply {
                    topMargin = dp(1)
                })
                val bits = ArrayList<String>()
                if (fg != null && fg.rating.isNotBlank() && fg.rating != fg.label) bits.add(fg.rating)
                if (fg != null && fg.source.isNotBlank()) bits.add("출처 " + fg.source)
                if (bits.isNotEmpty()) card.txt(bits.joinToString(" · "), 10, GemsD.SUB)
            }
            val scale = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            scale.addView(TextView(a).apply { text = "0 · 극단적 공포"; textSize = 10f; setTextColor(GemsD.SUB_LIGHT) },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            scale.addView(TextView(a).apply { text = "중립"; textSize = 10f; setTextColor(GemsD.SUB_LIGHT) })
            scale.addView(TextView(a).apply { text = "극단적 탐욕 · 100"; textSize = 10f; setTextColor(GemsD.SUB_LIGHT) },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { gravity = Gravity.END })
            card.addView(scale, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
            })
        }
    }

    /** 2. 종합 타이밍 배지 — 분할매수 구간 / 관망 / 과열·주의. */
    private fun drawVerdict(ui: GemsDeskUi, card: LinearLayout, verdict: GemsSentiment.Verdict?) {
        with(ui) {
            val action = verdict?.action ?: GemsSentiment.Action.UNKNOWN
            val fill: Int
            val fg: Int
            when (action) {
                GemsSentiment.Action.BUY -> { fill = GemsD.GREEN_TINT; fg = GemsD.GREEN }
                GemsSentiment.Action.WATCH -> { fill = GemsD.ORANGE_LIGHT; fg = GemsD.ORANGE_TEXT }
                GemsSentiment.Action.CAUTION -> { fill = 0xFFFFE4E8.toInt(); fg = 0xFFC03346.toInt() }
                GemsSentiment.Action.UNKNOWN -> { fill = GemsD.TRACK; fg = GemsD.SUB }
            }
            val panel = column().apply {
                background = bg(fill, 14)
                setPadding(dp(12), dp(10), dp(12), dp(11))
            }
            val top = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            top.addView(TextView(a).apply {
                text = "종합 타이밍"; textSize = 12f; setTextColor(GemsD.SOFT); setTypeface(typeface, Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            verdict?.score?.let { score ->
                top.addView(TextView(a).apply {
                    text = GemsSentiment.formatScore(score) + "점"
                    textSize = 13f; setTextColor(fg); setTypeface(typeface, Typeface.BOLD)
                })
            }
            panel.addView(top)
            val title = when {
                action != GemsSentiment.Action.UNKNOWN -> action.label
                verdict != null && verdict.label.isNotBlank() -> verdict.label
                else -> "판단 대기"
            }
            panel.addView(TextView(a).apply {
                text = title; textSize = 19f; setTextColor(fg); setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(2), 0, 0)
            })
            if (verdict != null) {
                if (verdict.label.isNotBlank() && verdict.label != title) {
                    panel.addView(TextView(a).apply {
                        text = verdict.label; textSize = 12f; setTextColor(fg); setTypeface(typeface, Typeface.BOLD)
                        setPadding(0, dp(2), 0, 0)
                    })
                }
                if (verdict.reason.isNotBlank()) panel.addView(TextView(a).apply {
                    text = verdict.reason; textSize = 13f; setTextColor(GemsD.INK)
                    setLineSpacing(dp(2).toFloat(), 1f); setPadding(0, dp(4), 0, 0)
                })
            } else {
                panel.addView(TextView(a).apply {
                    text = "타이밍 판단이 아직 오지 않았어요"; textSize = 12f; setTextColor(GemsD.SUB)
                    setPadding(0, dp(3), 0, 0)
                })
            }
            card.addView(panel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(9)
            })
        }
    }

    /** 3. 핵심 지표 4종 신호등 — VIX 변동성 · 원/달러 · 이평선 배열 · RSI(14). */
    private fun drawIndicators(ui: GemsDeskUi, card: LinearLayout, indicators: List<GemsSentiment.Indicator>) {
        with(ui) {
            card.txt("핵심 지표 신호등", 13, GemsD.INK, true)
            if (indicators.isEmpty()) {
                card.txt("지표가 아직 오지 않았어요", 12, GemsD.SUB)
                return
            }
            for (pair in indicators.chunked(2)) {
                val line = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
                for ((index, ind) in pair.withIndex()) {
                    val cell = column().apply {
                        background = bg(GemsD.TRACK_WARM, 14)
                        setPadding(dp(10), dp(8), dp(10), dp(9))
                    }
                    val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    row.addView(View(a).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(signalColor(ind.signal))
                        }
                    }, LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(5) })
                    row.addView(TextView(a).apply {
                        text = ind.label; textSize = 12f; setTextColor(GemsD.INK); setTypeface(typeface, Typeface.BOLD)
                        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    row.addView(TextView(a).apply {
                        text = ind.signal.label; textSize = 10f
                        setTextColor(signalColor(ind.signal)); setTypeface(typeface, Typeface.BOLD)
                    })
                    cell.addView(row)
                    cell.addView(TextView(a).apply {
                        text = ind.value.ifBlank { "--" }
                        textSize = 15f; setTextColor(GemsD.INK); setTypeface(typeface, Typeface.BOLD)
                        setPadding(0, dp(3), 0, 0); maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                    })
                    if (ind.note.isNotBlank()) cell.addView(TextView(a).apply {
                        text = ind.note; textSize = 11f; setTextColor(GemsD.SUB)
                        maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                    })
                    line.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (index == 0) marginEnd = dp(6)
                    })
                }
                if (pair.size == 1) {
                    line.addView(View(a), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(6) })
                }
                card.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(6)
                })
            }
        }
    }

    /** 4. 뉴스 심리 요약 — 톤 배지 + 한줄 요약 + 헤드라인(탭하면 외부 브라우저). */
    private fun drawNews(ui: GemsDeskUi, activity: Activity, card: LinearLayout, news: GemsSentiment.News?) {
        with(ui) {
            val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(TextView(a).apply {
                text = "뉴스 심리"; textSize = 13f; setTextColor(GemsD.INK); setTypeface(typeface, Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val toneText = GemsSentiment.newsToneLabel(news)
            if (toneText.isNotBlank()) {
                val (fill, fg) = toneColors(news?.tone)
                head.addView(pill(toneText, fill, fg), LinearLayout.LayoutParams(-2, -2))
            }
            card.addView(head, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            })
            if (news == null) {
                card.txt("뉴스 심리 요약이 아직 오지 않았어요", 12, GemsD.SUB)
                return
            }
            if (news.summary.isNotBlank()) card.txt(news.summary, 13, GemsD.INK)
            val items = news.items.take(6)
            if (items.isEmpty()) {
                if (news.summary.isBlank()) card.txt("뉴스 헤드라인이 아직 오지 않았어요", 12, GemsD.SUB)
                return
            }
            for (item in items) {
                val url = GemsSentiment.safeUrl(item.url)
                card.addView(TextView(a).apply {
                    text = "· " + item.title
                    textSize = 12.5f
                    setTextColor(if (url != null) GemsD.BLUE else GemsD.INK)
                    setLineSpacing(dp(2).toFloat(), 1f)
                    setPadding(0, dp(5), 0, dp(2))
                    if (url != null) {
                        isClickable = true
                        setOnClickListener { openExternal(activity, url) }
                    }
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }
            if (news.items.size > items.size) card.txt("외 " + (news.items.size - items.size) + "건", 11, GemsD.SUB)
        }
    }

    /** 5. 관심종목 미니 체크 — 현재가 · 등락률 · RSI · 이평선 · 신호. */
    private fun drawWatchlist(ui: GemsDeskUi, card: LinearLayout, watchlist: List<GemsSentiment.Watch>) {
        with(ui) {
            card.txt("관심종목 미니 체크", 13, GemsD.INK, true)
            if (watchlist.isEmpty()) {
                card.txt("관심종목이 아직 오지 않았어요", 12, GemsD.SUB)
                return
            }
            for (w in watchlist) {
                val cell = column().apply {
                    background = bg(GemsD.TRACK_WARM, 14)
                    setPadding(dp(11), dp(9), dp(11), dp(9))
                }
                val top = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                top.addView(View(a).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(signalColor(w.signal))
                    }
                }, LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(6) })
                val title = if (w.symbol.isNotBlank() && w.symbol != w.name) w.name + "  " + w.symbol else w.name
                top.addView(TextView(a).apply {
                    text = title; textSize = 14f; setTextColor(GemsD.INK); setTypeface(typeface, Typeface.BOLD)
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
                top.addView(TextView(a).apply {
                    text = GemsSentiment.formatChange(w.changePct)
                    textSize = 13f
                    setTextColor(changeColor(w.changePct))
                    setTypeface(typeface, Typeface.BOLD)
                })
                cell.addView(top)
                val bits = ArrayList<String>()
                bits.add("현재가 " + GemsSentiment.formatPrice(w.price))
                bits.add("RSI " + GemsSentiment.formatDecimal(w.rsi14))
                if (w.maStatus.isNotBlank()) bits.add("이평선 " + w.maStatus)
                bits.add(w.signal.label)
                cell.addView(TextView(a).apply {
                    text = bits.joinToString("  ·  ")
                    textSize = 11.5f; setTextColor(GemsD.MID); setPadding(0, dp(3), 0, 0)
                })
                card.addView(cell, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(6)
                })
            }
        }
    }

    private fun openExternal(activity: Activity, url: String) {
        val safe = GemsSentiment.safeUrl(url) ?: return
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safe)))
        } catch (t: Throwable) {
            CrashCatcher.note(activity, "GEMS 시장 심리 뉴스 열기", t)
            runCatching { Toast.makeText(activity, "브라우저를 열지 못했습니다", Toast.LENGTH_SHORT).show() }
        }
    }

    private fun fearGreedColor(score: Double?): Int = when {
        score == null || !score.isFinite() -> GemsD.SUB
        score < 45 -> GemsD.DOWN
        score <= 55 -> GemsD.MID
        score <= 75 -> GemsD.ORANGE_TEXT
        else -> GemsD.UP
    }

    private fun changeColor(value: Double?): Int = when {
        value == null || !value.isFinite() || value == 0.0 -> GemsD.SUB
        value > 0 -> GemsD.UP
        else -> GemsD.DOWN
    }

    private fun signalColor(signal: GemsSentiment.Signal): Int = when (signal) {
        GemsSentiment.Signal.GOOD -> GemsD.GREEN
        GemsSentiment.Signal.NEUTRAL -> 0xFFD98E00.toInt()
        GemsSentiment.Signal.CAUTION -> GemsD.UP
        GemsSentiment.Signal.UNKNOWN -> GemsD.SUB_LIGHT
    }

    private fun toneColors(tone: String?): Pair<Int, Int> = when (tone?.trim()?.lowercase(Locale.ROOT)) {
        "good", "positive", "bullish", "up" -> GemsD.GREEN_TINT to GemsD.GREEN
        "caution", "negative", "bearish", "bad", "down" -> 0xFFFFE4E8.toInt() to 0xFFC03346.toInt()
        "neutral" -> GemsD.ORANGE_LIGHT to GemsD.ORANGE_TEXT
        else -> GemsD.PURPLE_LIGHT to GemsD.PURPLE
    }
}

/**
 * 공포·탐욕 게이지 막대 — 0(공포·파랑) → 50(중립·회색) → 100(탐욕·빨강) 그라데이션 위에
 * 점수 위치를 흰 점으로 표시한다. 점수가 없으면 빈 회색 트랙.
 */
internal class GemsSentimentGauge(context: Context, private val score: Double?) : View(context) {

    private val d = resources.displayMetrics.density
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val markerFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val markerStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * d
        color = GemsD.INK
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = resolveSize((16f * d).toInt(), heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0) return
        val barHeight = 8f * d
        val top = (height - barHeight) / 2f
        val radius = barHeight / 2f
        val rect = RectF(0f, top, width.toFloat(), top + barHeight)
        barPaint.style = Paint.Style.FILL

        val value = score
        if (value == null || !value.isFinite()) {
            barPaint.color = GemsD.TRACK
            canvas.drawRoundRect(rect, radius, radius, barPaint)
            return
        }
        val fraction = (value.coerceIn(0.0, 100.0) / 100.0).toFloat()
        barPaint.shader = LinearGradient(
            0f, 0f, width.toFloat(), 0f,
            intArrayOf(
                0xFF3B82F6.toInt(), // 공포 — 파랑
                0xFF9EC5FF.toInt(),
                0xFFD8D5DE.toInt(), // 중립 — 회색
                0xFFFFB36B.toInt(),
                0xFFF04452.toInt()  // 탐욕 — 빨강
            ),
            floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, radius, radius, barPaint)
        barPaint.shader = null

        val cx = (width * fraction).coerceIn(6f * d, (width - 6f * d).coerceAtLeast(6f * d))
        val markerRadius = 5.5f * d
        canvas.drawCircle(cx, height / 2f, markerRadius, markerFill)
        canvas.drawCircle(cx, height / 2f, markerRadius, markerStroke)
    }
}
