package com.taekyeong.phonelink

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.TextView
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 시세와 선택 상태는 이 화면에만 보관한다. 계좌 연결과 독립적으로 갱신한다. */
internal class GemsMarkets {
    private val series = mutableMapOf<Market, List<MarketPoint>>()
    private val fetched = mutableMapOf<Market, Long>()
    private val pending = mutableSetOf<Market>()
    private val failed = mutableSetOf<Market>()
    private val times = mutableMapOf<Market, String>()
    private var selected = Market.KOSPI
    private var period = 30
    private var repaint: (() -> Unit)? = null

    private var refreshNow: (() -> Unit)? = null
    fun refresh() { refreshNow?.invoke() }
    fun detach() {
        repaint = null
        refreshNow = null
    }

    fun mount(activity: Activity, parent: LinearLayout, compact: Boolean, open: () -> Unit) {
        val ui = MarketUi(activity)
        // 이 화면이 소유한 자리만 다시 그린다 — 운용 현황처럼 다른 카드가 함께 있는 화면에서
        // 시세가 늦게 도착해도 옆 카드를 지우지 않는다.
        val host = ui.column()
        val box = ui.column()
        host.addView(box)
        parent.addView(host)
        val visible = if (compact) listOf(Market.KOSPI, Market.KOSDAQ, Market.USD)
            else Market.entries.filter { it.fx == selected.fx }

        fun load(force: Boolean) {
            val now = SystemClock.elapsedRealtime()
            val needed = visible.filter { m ->
                m !in pending && (fetched[m]?.let { now - it >= when {
                    force -> 5_000L
                    m in failed -> 30_000L
                    else -> 300_000L
                } } ?: true)
            }
            if (force && needed.isEmpty() && visible.none { it in pending }) {
                android.widget.Toast.makeText(activity, "최근 조회 후 5초가 지나면 갱신할 수 있어요", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            pending.addAll(needed)
            repaint?.invoke()
            for (m in needed) {
                Bg.start("gems-quote-" + m.name) {
                    val result = runCatching { m.fetch() }.getOrNull()
                    activity.runOnUiThread {
                        pending.remove(m)
                        fetched[m] = SystemClock.elapsedRealtime()
                        if (result == null) {
                            failed.add(m)
                        } else {
                            series[m] = result
                            failed.remove(m)
                            times[m] = LocalTime.now(ZoneId.of("Asia/Seoul")).format(DateTimeFormatter.ofPattern("HH:mm"))
                        }
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            runCatching { repaint?.invoke() }.onFailure { CrashCatcher.note(activity, "시장 차트 갱신", it) }
                        }
                    }
                }
            }
        }

        repaint = {
            host.removeAllViews()
            box.removeAllViews()
            host.addView(box)
            with(ui) {
                if (compact) {
                    // v4.8.5 D안 — 시장 한눈에: 보라→크림 그라데이션 히어로 + 굵은 수치 + 스파크라인
                    val panel = heroLight()
                    val header = row()
                    header.gravity = Gravity.CENTER_VERTICAL
                    header.cell(label("시장 한눈에", 15, GemsD.INK_DEEP, true))
                    val today = LocalDate.now(ZoneId.of("Asia/Seoul"))
                    val week = "월화수목금토일"[(today.dayOfWeek.value - 1).coerceIn(0, 6)]
                    val dayLabel = today.format(DateTimeFormatter.ofPattern("MM.dd")) + " " + week + "  ·  오늘의 브리핑  ›"
                    header.addView(label(dayLabel, 11, GemsD.PURPLE, true).apply {
                        gravity = Gravity.END
                        setPadding(0, dp(4), 0, dp(4))
                        setOnClickListener { open() }
                    })
                    panel.addView(header)
                    val line = row()
                    line.gravity = Gravity.TOP
                    for ((index, m) in visible.withIndex()) {
                        val cell = column()
                        val points = series[m].orEmpty()
                        val last = points.lastOrNull()
                        cell.addView(label(if (m.fx) "달러 / 원" else m.label, 11, GemsD.SOFT, true))
                        cell.addView(label(last?.let { decimal(it.price) } ?: "—", 19, GemsD.INK, true).apply {
                            setIncludeFontPadding(false)
                            setPadding(0, dp(2), 0, dp(1))
                        })
                        val chg = state(m) ?: pct(last?.change)
                        cell.addView(label(chg, 11, if (state(m) != null) muted else tone(last?.change), true))
                        if (points.size > 1) {
                            cell.plot(points.takeLast(13).map { it.price }, tone(last?.change), 25, m.label, areaAlpha = 0x24)
                        } else {
                            cell.addView(View(activity), LayoutParams(LayoutParams.MATCH_PARENT, dp(25)).apply { topMargin = dp(5) })
                        }
                        cell.setOnClickListener { selected = m; open() }
                        line.addView(cell, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (index < visible.lastIndex) marginEnd = dp(8)
                        })
                    }
                    panel.gap(line, 8)
                    panel.setOnClickListener { open() }
                    box.gap(panel, 0, 10)
                } else {
                    box.gap(segments(listOf("주요 지수", "원화 환율"), if (selected.fx) 1 else 0) { index ->
                        selected = if (index == 0) Market.KOSPI else Market.USD
                        parent.removeView(host)
                        mount(activity, parent, false, open)
                    }, 0, 12)
                    val m = selected
                    val panel = hero()
                    val header = row()
                    header.cell(label(m.label + if (m.fx) "  ·  " + m.unit else "", 16, white, true))
                    header.addView(label(if (visible.any { it in pending }) "조회 중…" else "↻  새로고침", 13, mint, true).apply {
                        minHeight = dp(42)
                        gravity = Gravity.CENTER
                        setOnClickListener { load(true) }
                    })
                    panel.addView(header)
                    val points = series[m].orEmpty().takeLast(period)
                    val quote = points.lastOrNull()
                    if (quote == null) {
                        panel.gap(label(if (m in failed) "시세를 불러오지 못했어요. 잠시 후 다시 시도해 주세요." else "시세를 불러오고 있어요…", 14, soft), 12, 18)
                    } else {
                        panel.addView(label(decimal(quote.price) + if (m.fx) " 원" else " pt", 29, white, true))
                        panel.addView(label("전일 대비  " + pct(quote.change) + "    ·    " + quote.day, 13, tone(quote.change, true), true))
                        if (m in failed) panel.gap(label("갱신 실패 · 이전 조회값 표시", 13, 0xffffcf77.toInt()), 4)
                        if (points.size > 1) {
                            val readout = label("차트를 눌러 날짜별 값 보기", 12, soft)
                            panel.gap(readout, 12)
                            panel.plot(points.map { it.price }, mint, 145, m.label + " 최근 추이") { i ->
                                readout.text = points[i].day.toString() + "    " + decimal(points[i].price) + if (m.fx) " 원" else " pt"
                            }
                            panel.addView(ends(points.first().day.toString(), quote.day.toString(), soft))
                            val prices = points.map { it.price }
                            panel.gap(label("저점  " + decimal(prices.min()) + "     고점  " + decimal(prices.max()), 12, white), 8)
                        }
                    }
                    box.addView(panel)
                    val periods = listOf(5, 10, 30)
                    box.gap(segments(periods.map { "최근 " + it + "일" }, periods.indexOf(period)) { i ->
                        period = periods[i]
                        repaint?.invoke()
                    }, 10, 4)
                    for (pair in visible.chunked(2)) {
                        val line = row()
                        for (symbol in pair) {
                            val active = symbol == selected
                            val tile = column()
                            tile.background = rounded(if (active) 0xffeaf3ff.toInt() else white, if (active) blue else border)
                            tile.setPadding(dp(12), dp(12), dp(12), dp(12))
                            val rows = series[symbol].orEmpty()
                            val last = rows.lastOrNull()
                            tile.addView(label(symbol.label + if (symbol.fx) " · " + symbol.unit else "", 12, if (active) blue else muted, true))
                            tile.addView(label(last?.let { decimal(it.price) } ?: "—", 19, dark, true))
                            tile.addView(label(state(symbol) ?: pct(last?.change), 13, tone(last?.change), true))
                            if (rows.size > 1) tile.plot(rows.takeLast(period).map { it.price }, tone(last?.change), 34, symbol.label)
                            tile.isSelected = active
                            tile.setOnClickListener { selected = symbol; repaint?.invoke() }
                            line.cell(tile, if (symbol == pair.first()) 8 else 0)
                        }
                        box.gap(line, 8)
                    }
                    val stamp = times[m]?.let { "  ·  조회 " + it + " KST" }.orEmpty()
                    box.gap(label("네이버페이 증권" + stamp + "\n일별 자료 기준 · 지연 가능 · 휴장일 제외" +
                        if (m.fx) "\n원화 기준 · 일본 엔은 100엔당 금액" else "\n미국 지수는 현지 거래일 기준", 12, muted), 12, 16)
                }
            }
        }
        refreshNow = { load(true) }
        load(false)
    }

    private fun state(m: Market) = when {
        m in pending -> "조회 중"
        m in failed -> if (m in series) "이전 조회값" else "조회 실패"
        else -> null
    }
}

private fun decimal(value: Double) = String.format(Locale.US, "%,.2f", value)
private fun pct(value: Double?) = value?.let { String.format(Locale.US, "%+.2f%%", it) } ?: "—"

internal class MarketUi(private val ctx: Activity) {
    val white = Color.WHITE
    val dark = GemsD.INK
    val muted = GemsD.SUB
    val soft = GemsD.SOFT
    val blue = GemsD.PURPLE
    val mint = GemsD.ORANGE_2
    val border = GemsD.BORDER

    fun tone(value: Double?, onDark: Boolean = false) = when {
        value == null || value == 0.0 -> if (onDark) soft else muted
        value > 0 -> if (onDark) 0xffffa8a8.toInt() else GemsD.UP
        else -> if (onDark) 0xff9cc7ff.toInt() else GemsD.DOWN
    }

    fun dp(n: Int) = (n * ctx.resources.displayMetrics.density + .5f).toInt()
    fun column() = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    fun row() = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
    fun label(copy: String, size: Int, ink: Int, strong: Boolean = false) = TextView(ctx).apply {
        text = copy
        textSize = size.toFloat()
        setTextColor(ink)
        if (strong) setTypeface(typeface, Typeface.BOLD)
    }
    fun LinearLayout.cell(view: View, margin: Int = 0) {
        addView(view, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(margin) })
    }
    fun LinearLayout.gap(view: View, top: Int, bottom: Int = 0) {
        addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(top)
            bottomMargin = dp(bottom)
        })
    }
    fun rounded(fill: Int, stroke: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(16).toFloat()
        setStroke(dp(1), stroke)
    }
    fun hero() = column().apply {
        // v4.8.5 D안 — 다크 네이비에서 보라로 이어지는 차트용 카드
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xff1D2438.toInt(), 0xff2A2356.toInt(), 0xff4A3AA8.toInt())).apply {
            cornerRadius = dp(24).toFloat()
        }
        setPadding(dp(16), dp(15), dp(16), dp(16))
    }
    fun heroLight() = column().apply {
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(GemsD.HERO_A, GemsD.HERO_A, GemsD.HERO_B)).apply {
            cornerRadius = dp(24).toFloat()
            setStroke(dp(1), 0xCCFFFFFF.toInt())
        }
        setPadding(dp(16), dp(13), dp(16), dp(12))
    }
    fun segments(labels: List<String>, selected: Int, choose: (Int) -> Unit) = row().apply {
        background = rounded(GemsD.TRACK_WARM, border)
        setPadding(dp(4), dp(4), dp(4), dp(4))
        labels.forEachIndexed { i, name ->
            val active = i == selected
            cell(label(name, 13, if (active) blue else muted, true).apply {
                gravity = Gravity.CENTER
                isSelected = active
                minHeight = dp(40)
                if (active) background = rounded(white, border)
                setOnClickListener { if (!active) choose(i) }
            })
        }
    }
    fun ends(a: String, b: String, color: Int) = row().apply {
        cell(label(a, 11, color))
        addView(label(b, 11, color))
    }
    fun LinearLayout.plot(values: List<Double>, ink: Int, heightDp: Int, name: String,
                          bars: Boolean = false, areaAlpha: Int = 0x4f, pick: ((Int) -> Unit)? = null) {
        addView(GemsChart(ctx, values, ink, name, bars, pick, areaAlpha), LayoutParams(LayoutParams.MATCH_PARENT, dp(heightDp)))
    }

    fun closes(box: LinearLayout, values: List<Long>) {
        if (values.size < 2) return
        val caption = label("최근 " + values.size + "일 종가  ·  " + GemsJson.won(values.last()), 12, muted, true)
        box.gap(caption, 10)
        box.plot(values.map { it.toDouble() }, blue, 76, "최근 종가 추이") { i ->
            caption.text = "최근 " + values.size + "일 중 " + (i + 1) + "번째  ·  " + GemsJson.won(values[i])
        }
        box.addView(ends(GemsJson.won(values.first()), GemsJson.won(values.last()), muted))
    }

    fun profits(box: LinearLayout, rows: List<GemsJson.Metric>) {
        val points = rows.mapNotNull { row ->
            val day = runCatching { LocalDate.parse(row.label) }.getOrNull() ?: return@mapNotNull null
            val pnl = row.realizedWon ?: return@mapNotNull null
            day to pnl
        }.sortedBy { it.first }.takeLast(30)
        if (points.size < 2 || points.distinctBy { it.first }.size != points.size) return
        val tile = column()
        tile.background = rounded(white, border)
        tile.setPadding(dp(14), dp(14), dp(14), dp(14))
        tile.addView(label("일별 실현손익", 16, dark, true))
        val readout = label("", 13, muted)
        fun show(i: Int) {
            readout.text = points[i].first.toString() + "   " + GemsJson.signedWon(points[i].second)
        }
        show(points.lastIndex)
        tile.gap(readout, 6)
        tile.plot(points.map { it.second.toDouble() }, blue, 132, "일별 실현손익", bars = true) { show(it) }
        tile.addView(ends(points.first().first.toString(), points.last().first.toString(), muted))
        box.gap(tile, 8, 10)
    }
}
