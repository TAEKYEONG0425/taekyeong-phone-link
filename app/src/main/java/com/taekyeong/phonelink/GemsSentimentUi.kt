package com.taekyeong.phonelink

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SweepGradient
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
 * v5.0.13 — 공포·탐욕을 미국·한국 2열 반원 계기판([GemsSentimentDialView])으로 바꾸고,
 *            영문 등급·하단 0/100 글자 제거, 관심종목 빈 시세는 `-` · `데이터 없음`.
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

    /** 1. 공포·탐욕 — v5.0.13 미국 · 한국 2열 반원 계기판(눈금형 게이지) 카드. */
    private fun drawFearGreed(ui: GemsDeskUi, card: LinearLayout, snap: GemsSentiment.Snapshot) {
        with(ui) {
            card.txt("공포·탐욕 지수", 13, GemsD.INK, true)
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            val entries = listOf(
                Triple("미국", snap.us, "CNN Fear & Greed"),
                Triple("한국", snap.kr, "KOSPI·환율·VIX 합성")
            )
            for ((index, entry) in entries.withIndex()) {
                val country = entry.first
                val fg = entry.second
                val fallbackSource = entry.third
                val status = GemsSentiment.fearGreedStatus(fg)
                val score = fg?.score?.takeIf { it.isFinite() }
                val cell = column().apply {
                    background = bg(GemsD.TRACK_WARM, 16, GemsD.BORDER, 1)
                    setPadding(dp(8), dp(8), dp(8), dp(2))
                }
                val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                head.addView(TextView(a).apply {
                    text = country
                    textSize = 13.5f
                    setTextColor(GemsD.INK)
                    setTypeface(typeface, Typeface.BOLD)
                    maxLines = 1
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(4)
                })
                head.addView(TextView(a).apply {
                    text = GemsSentiment.fearGreedSource(fg, fallbackSource)
                    textSize = 9.5f
                    setTextColor(GemsD.SUB)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.END
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                cell.addView(head, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                cell.addView(
                    GemsSentimentDialView(a, score, status, fearGreedColor(score)),
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(1)
                    }
                )
                row.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (index == 0) marginEnd = dp(7)
                })
            }
            card.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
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
                val missing = GemsSentiment.watchMissing(w)
                top.addView(TextView(a).apply {
                    text = GemsSentiment.watchChangeLabel(w)
                    textSize = 13f
                    setTextColor(if (missing) GemsD.SUB else changeColor(w.changePct))
                    setTypeface(typeface, Typeface.BOLD)
                })
                cell.addView(top)
                cell.addView(TextView(a).apply {
                    text = GemsSentiment.watchDetailLabel(w)
                    textSize = 11.5f
                    setTextColor(if (missing) GemsD.SUB else GemsD.MID)
                    setPadding(0, dp(3), 0, 0)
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
 * v5.0.13 — 공포·탐욕 반원 계기판(눈금형 게이지).
 *
 * 0(왼쪽) → 100(오른쪽) 반원 아크를 파랑 → 하늘 → 연회색 → 주황 → 빨강 그라데이션으로 그리고,
 * 안쪽에 0·25·50·75·100 큰 눈금과 숫자, 5단위 잔눈금을 그린다. 값에 맞춰 가운데 바늘을 돌리고
 * 아래에 큰 점수와 한글 상태를 적는다. 점수가 없으면 바늘 없이 `-` · `데이터 없음`.
 */
internal class GemsSentimentDialView(
    context: Context,
    private val score: Double?,
    private val status: String,
    private val statusColor: Int
) : View(context) {

    private val dm = resources.displayMetrics
    private val d = dm.density
    private val sp = dm.scaledDensity

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
    }
    private val majorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = GemsD.INK
        strokeCap = Paint.Cap.ROUND
    }
    private val minorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFFB9B7C2.toInt()
        strokeCap = Paint.Cap.ROUND
    }
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GemsD.SOFT
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val hubFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val hubRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val scorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GemsD.INK
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val needlePath = Path()
    private val arcRect = RectF()

    private val shown: Boolean get() = score != null && score.isFinite()

    private fun sidePad(): Float = 5f * d
    private val topPad: Float get() = 6f * d
    private val arcStroke: Float get() = 8f * d

    private fun radiusFor(widthPx: Int): Float =
        ((widthPx - 2f * sidePad() - arcStroke) / 2f).coerceAtLeast(1f)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val r = radiusFor(w)
        val want = (topPad + arcStroke + r + 49f * d).toInt()
        val h = resolveSize(want, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        if (w <= 0f) return
        val r = radiusFor(width)
        val cx = w / 2f
        val cy = topPad + arcStroke / 2f + r
        val accent = if (shown && GemsSentiment.greedDial(score, status)) GemsD.UP else GemsD.NAVY

        // 1) 반원 아크 — 왼쪽(0) 파랑 → 위(50) 연회색 → 오른쪽(100) 빨강.
        arcRect.set(cx - r, cy - r, cx + r, cy + r)
        arcPaint.strokeWidth = arcStroke
        arcPaint.shader = SweepGradient(
            cx, cy,
            intArrayOf(
                0xFF4A90E2.toInt(), // 0 — 파랑 (왼쪽)
                0xFF4A90E2.toInt(),
                0xFF9CC7F2.toInt(), // 25 — 하늘
                0xFFD9D6D2.toInt(), // 50 — 연회색 (위)
                0xFFF59A4A.toInt(), // 75 — 주황
                0xFFE8453C.toInt()  // 100 — 빨강 (오른쪽)
            ),
            floatArrayOf(0f, 0.5f, 0.625f, 0.75f, 0.875f, 1f)
        )
        canvas.drawArc(arcRect, 180f, 180f, false, arcPaint)
        arcPaint.shader = null

        // 2) 눈금 — 5단위 잔눈금, 25단위 큰 눈금(0·25·50·75·100)과 숫자.
        val tickOuter = r - arcStroke / 2f - 3f * d
        majorPaint.strokeWidth = 1.8f * d
        minorPaint.strokeWidth = 1.1f * d
        numberPaint.textSize = 8.5f * sp
        for (v in 0..100 step 5) {
            val theta = Math.toRadians((180f + 1.8f * v).toDouble())
            val cos = kotlin.math.cos(theta).toFloat()
            val sin = kotlin.math.sin(theta).toFloat()
            val major = v % 25 == 0
            val len = (if (major) 9f else 5f) * d
            val paint = if (major) majorPaint else minorPaint
            val r0 = tickOuter - len
            canvas.drawLine(cx + r0 * cos, cy + r0 * sin, cx + tickOuter * cos, cy + tickOuter * sin, paint)
            if (major) {
                val rNum = (r0 - 9f * d).coerceAtLeast(7f * d)
                val tx = cx + rNum * cos
                val ty = cy + rNum * sin + numberPaint.textSize * 0.36f
                canvas.drawText(v.toString(), tx, ty, numberPaint)
            }
        }

        // 3) 가운데 바늘 + 빈 원 허브. 점수가 없으면 바늘을 그리지 않는다.
        val hubRadius = 5.2f * d
        if (shown) {
            val tip = tickOuter.coerceAtLeast(hubRadius + 3f * d)
            val halfBase = 2.9f * d
            needlePaint.color = accent
            needlePath.reset()
            needlePath.moveTo(cx, cy - tip)
            needlePath.lineTo(cx - halfBase, cy + 1.5f * d)
            needlePath.lineTo(cx + halfBase, cy + 1.5f * d)
            needlePath.close()
            canvas.save()
            canvas.rotate(GemsSentiment.dialRotationDeg(score), cx, cy)
            canvas.drawPath(needlePath, needlePaint)
            canvas.restore()
            canvas.drawCircle(cx, cy, hubRadius, hubFill)
            hubRing.strokeWidth = 2.4f * d
            hubRing.color = accent
            canvas.drawCircle(cx, cy, hubRadius, hubRing)
        } else {
            canvas.drawCircle(cx, cy, hubRadius, hubFill)
            hubRing.strokeWidth = 2f * d
            hubRing.color = GemsD.SUB_LIGHT
            canvas.drawCircle(cx, cy, hubRadius, hubRing)
        }

        // 4) 아래 큰 점수 · 한글 상태.
        val scoreText = GemsSentiment.fearGreedScoreText(score)
        scorePaint.textSize = ((width / d) / 5.2f).coerceIn(18f, 28f) * sp
        val scoreY = cy + 26f * d
        canvas.drawText(scoreText, cx, scoreY, scorePaint)
        statusPaint.textSize = 12f * sp
        statusPaint.color = if (shown) statusColor else GemsD.SUB
        canvas.drawText(status.ifBlank { "데이터 없음" }, cx, scoreY + 17f * d, statusPaint)
    }
}
