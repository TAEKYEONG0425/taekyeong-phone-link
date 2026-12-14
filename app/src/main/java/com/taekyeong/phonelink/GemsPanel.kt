package com.taekyeong.phonelink

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat

/**
 * GEMS 탭 (v4.7.0) — 대표님 PC 의 GEMS 화면을 **보기만** 하는 현황판.
 *
 * 읽는 길은 둘이고 설정에서 고른다.
 *  - **오라클 중계**(기본): 폰에서 Tailscale 을 켜지 않아도 된다. 집 PC 가 현황 JSON 만
 *    오라클 서버(`GET /api/gems/snapshot`)에 올려 두면 앱이 그것을 읽는다.
 *  - **PC 게이트웨이 직접**: 예전 방식(`GET /api/v1/…`). 주소(Tailscale)만 바꾸면 그대로 돈다.
 *
 * 메뉴는 대표님이 보내 주신 PC 화면(2026-12-15)의 왼쪽 목록 그대로다.
 *   모니터링: 운용 현황 · 종가 검색 · 검색 기록
 *   투자 기록: 매매일지 · 수익률 분석
 *   관리: 검색기 관리 · 계좌·체결 · 연결 상태 · 뉴스·공시
 *   아래: 운용 설정(주소·열쇠)
 *
 * 규칙
 *  - 앱은 **GET 만** 한다. 주문·긴급정지 요청은 보내지 않고, 보낸 것처럼 보이는 버튼도 두지 않는다.
 *  - 값이 없으면 `--`, 사유는 서버가 준 코드 그대로. 0 이나 빈 목록으로 지어내지 않는다.
 *  - 새로 고침이 실패해도 지난 값을 지우지 않고, 실패 사유를 위에 한 줄로 남긴다.
 *  - 종목·뉴스를 링콩 워크스페이스 방으로 넘기는 다리는 v4.6.0 그대로 둔다.
 */
class GemsPanel(private val host: GemsHost) {

    interface GemsHost {
        fun gemsToast(text: String)
        /** 종목·근거 요약을 링콩 워크스페이스 방으로 보낸다. */
        fun gemsHandoff(text: String)
    }

    /** 한 번 읽은 값 묶음. 실패하거나 오지 않은 칸은 null 이고 [errors] 에 사유가 남는다. */
    class Snapshot(
        val source: String,
        val relay: GemsJson.Relay?,
        val funding: GemsJson.Fund?,
        val positions: GemsJson.Positions?,
        val units: GemsJson.Units?,
        val candidates: GemsJson.Candidates?,
        val news: GemsJson.NewsFeed?,
        val orders: List<GemsJson.Order>,
        val orderStatus: String?,
        val orderReasons: List<String>,
        val fills: List<GemsJson.Fill>,
        val fillStatus: String?,
        val fillReasons: List<String>,
        val stop: GemsJson.Stop,
        val overview: GemsJson.Overview?,
        val searchHistory: GemsJson.SearchHistory?,
        val journal: GemsJson.Journal?,
        val performance: GemsJson.Performance?,
        val searchers: GemsJson.Searchers?,
        val connections: GemsJson.Connections?,
        val intraday: GemsJson.Intraday?,
        val scores: GemsJson.Scores?,
        val errors: List<String>,
        val atMillis: Long
    ) {
        fun missing(section: String): Boolean = relay?.missing?.contains(section) ?: false
    }

    companion object {
        const val MENU_SYSTEM = "system"
        const val MENU_INTRADAY = GemsJson.INTRADAY_SECTION
        const val MENU_CANDIDATES = "closing_candidates"
        const val MENU_HISTORY = "search_history"
        const val MENU_JOURNAL = "journal"
        const val MENU_PERFORMANCE = "performance"
        const val MENU_SEARCHERS = "searchers"
        const val MENU_ACCOUNT = "account"
        const val MENU_CONNECTIONS = "connections"
        const val MENU_NEWS = "news"
        const val MENU_SETTINGS = "settings"

        /** PC 왼쪽 메뉴 한 칸. [group] 은 PC 화면의 묶음 이름 그대로. */
        class Item(val key: String, val label: String, val icon: String, val group: String, val hint: String)

        val ITEMS = listOf(
            Item(MENU_SYSTEM, "운용 현황", "▦", "모니터링", "실거래 · 호기 · 자금"),
            Item(MENU_INTRADAY, "장중 검색", "◉", "모니터링", "장중 포착 종목"),
            Item(MENU_CANDIDATES, "종가 검색", "⌕", "모니터링", "후보와 3인 합의"),
            Item(MENU_HISTORY, "검색 기록", "◷", "모니터링", "검색기별 포착 기록"),
            Item(MENU_JOURNAL, "매매일지", "▤", "투자 기록", "체결과 손익"),
            Item(MENU_PERFORMANCE, "수익률 분석", "◔", "투자 기록", "기간별 성과"),
            Item(MENU_SEARCHERS, "검색기 관리", "⌗", "관리", "1~6호 켜짐 · 규칙"),
            Item(MENU_ACCOUNT, "계좌·체결", "▥", "관리", "자금 · 포지션 · 원장"),
            Item(MENU_CONNECTIONS, "연결 상태", "⇄", "관리", "중계 · PC · 수집기"),
            Item(MENU_NEWS, "뉴스·공시", "☰", "관리", "6호 뉴스 단독")
        )

        const val SETTINGS_LABEL = "운용 설정"

        fun labelOf(key: String): String =
            if (key == MENU_SETTINGS) SETTINGS_LABEL else ITEMS.firstOrNull { it.key == key }?.label ?: key
    }

    private var statusView: TextView? = null
    private var body: LinearLayout? = null
    private var navRow: LinearLayout? = null
    private var snapshot: Snapshot? = null
    private var loading = false
    private var menu: String = MENU_SYSTEM
    private var showFills = false
    private var lastActivity: Activity? = null

    fun bind(status: TextView, body: LinearLayout, nav: LinearLayout) {
        statusView = status
        this.body = body
        navRow = nav
    }

    fun attached(): Boolean = body != null

    // ------------------------------------------------------------ 읽기

    /** 필요한 값을 모두 읽어 화면을 다시 그린다. 네트워크는 백그라운드. */
    fun refresh(activity: Activity, force: Boolean = false) {
        lastActivity = activity
        if (loading) return
        if (!force && snapshot != null && System.currentTimeMillis() - snapshot!!.atMillis < 5_000L) {
            render(activity)
            return
        }
        loading = true
        val ctx = activity.applicationContext
        Bg.start("gems-refresh") {
            val next = try {
                read(ctx)
            } catch (t: Throwable) {
                CrashCatcher.note(ctx, "GEMS 읽기", t)
                empty(ctx, "읽지 못했습니다: " + (t.message ?: t.javaClass.simpleName))
            }
            loading = false
            Prefs.setGemsSyncAt(ctx, next.atMillis)
            activity.runOnUiThread {
                snapshot = next
                render(activity)
            }
        }
    }

    private fun read(ctx: Context): Snapshot =
        if (GemsJson.sourceOf(Prefs.gemsSource(ctx)) == GemsJson.SOURCE_GATEWAY) readGateway(ctx)
        else readRelay(ctx)

    /** 오라클 중계 — 한 번의 GET 으로 메뉴 아홉 개를 모두 받는다. */
    private fun readRelay(ctx: Context): Snapshot {
        val errors = ArrayList<String>()
        val res = GemsRelay.fetch(ctx)
        if (!res.ok) errors.add(res.error ?: "오라클 중계를 읽지 못했습니다")
        val relay = res.relay
        val reading = relay?.let { GemsJson.read(it) }
        if (relay != null && relay.missing.isNotEmpty()) {
            errors.add("아직 오지 않은 메뉴: " + relay.missing.joinToString(", ") { labelOf(it) })
        }
        return Snapshot(
            source = GemsJson.SOURCE_RELAY,
            relay = relay,
            funding = reading?.funding,
            positions = reading?.positions,
            units = reading?.units ?: reading?.overview?.units,
            candidates = reading?.candidates,
            news = reading?.news,
            orders = reading?.orders ?: emptyList(),
            orderStatus = reading?.orderStatus,
            orderReasons = reading?.orderReasons ?: emptyList(),
            fills = reading?.fills ?: emptyList(),
            fillStatus = reading?.fillStatus,
            fillReasons = reading?.fillReasons ?: emptyList(),
            stop = reading?.stop ?: GemsJson.stopError("중계를 읽지 못했습니다"),
            overview = reading?.overview,
            searchHistory = reading?.searchHistory,
            journal = reading?.journal,
            performance = reading?.performance,
            searchers = reading?.searchers,
            connections = reading?.connections,
            intraday = reading?.intraday,
            scores = reading?.scores,
            errors = errors,
            atMillis = System.currentTimeMillis()
        )
    }

    /** PC 게이트웨이 직접 — v4.6.0 과 같은 경로를 하나씩 읽는다. */
    private fun readGateway(ctx: Context): Snapshot {
        val errors = ArrayList<String>()
        fun <T> read(path: String, label: String, parse: (String) -> T?): T? {
            val res = GemsApi.get(ctx, path)
            if (!res.ok) {
                errors.add(label + ": " + (res.error ?: "읽지 못했습니다"))
                return null
            }
            return try {
                parse(res.body)
            } catch (t: Throwable) {
                errors.add(label + ": 응답을 해석하지 못했습니다")
                null
            }
        }

        val funding = read(GemsApi.CAPITAL, "자금") { GemsJson.funding(it) }
        val positions = read(GemsApi.POSITIONS, "보유 포지션") { GemsJson.positions(it) }
        val units = read(GemsApi.UNITS, "호기 상태") { GemsJson.units(it) }
        val candidates = read(GemsApi.CANDIDATES, "검색 후보") { GemsJson.candidates(it) }
        val news = read(GemsApi.NEWS, "뉴스") { GemsJson.news(it, 12) }
        val ordersRes = GemsApi.get(ctx, GemsApi.ORDERS)
        if (!ordersRes.ok) errors.add("주문: " + (ordersRes.error ?: "읽지 못했습니다"))
        val fillsRes = GemsApi.get(ctx, GemsApi.FILLS)
        if (!fillsRes.ok) errors.add("체결: " + (fillsRes.error ?: "읽지 못했습니다"))
        val stopRes = GemsApi.get(ctx, GemsApi.STOP)
        val stop = if (stopRes.ok) GemsJson.stop(stopRes.body) else GemsJson.stopError(stopRes.error)

        return Snapshot(
            source = GemsJson.SOURCE_GATEWAY,
            relay = null,
            funding = funding,
            positions = positions,
            units = units,
            candidates = candidates,
            news = news,
            orders = if (ordersRes.ok) GemsJson.orders(ordersRes.body) else emptyList(),
            orderStatus = GemsJson.ledgerStatus(ordersRes.body, "internal_orders_meta"),
            orderReasons = GemsJson.ledgerReasons(ordersRes.body, "internal_orders_meta"),
            fills = if (fillsRes.ok) GemsJson.fills(fillsRes.body) else emptyList(),
            fillStatus = GemsJson.ledgerStatus(fillsRes.body, "internal_fills_meta"),
            fillReasons = GemsJson.ledgerReasons(fillsRes.body, "internal_fills_meta"),
            stop = stop,
            overview = null,
            searchHistory = null,
            journal = null,
            performance = null,
            searchers = null,
            connections = null,
            intraday = null,
            scores = null,
            errors = errors,
            atMillis = System.currentTimeMillis()
        )
    }

    private fun empty(ctx: Context, reason: String): Snapshot = Snapshot(
        source = GemsJson.sourceOf(Prefs.gemsSource(ctx)),
        relay = null,
        funding = null,
        positions = null,
        units = null,
        candidates = null,
        news = null,
        orders = emptyList(),
        orderStatus = null,
        orderReasons = emptyList(),
        fills = emptyList(),
        fillStatus = null,
        fillReasons = emptyList(),
        stop = GemsJson.stopError(reason),
        overview = null,
        searchHistory = null,
        journal = null,
        performance = null,
        searchers = null,
        connections = null,
        intraday = null,
        scores = null,
        errors = listOf(reason),
        atMillis = System.currentTimeMillis()
    )

    // ------------------------------------------------------------ 그리기

    fun render(activity: Activity) {
        lastActivity = activity
        val box = body ?: return
        val view = statusView ?: return
        box.removeAllViews()
        renderNav(activity)
        val data = snapshot
        if (data == null) {
            view.text = "GEMS 연결 확인 중…"
            box.addView(note(activity, "현황판을 읽어 옵니다. 첫 연결은 몇 초 걸릴 수 있습니다."))
            box.addView(settingsCard(activity))
            return
        }
        view.text = statusText(activity, data)
        view.setTextColor(color(activity, if (data.errors.isNotEmpty()) R.color.danger else R.color.text_dim))
        if (data.errors.isNotEmpty()) box.addView(note(activity, data.errors.take(4).joinToString("\n")))

        when (menu) {
            MENU_INTRADAY -> renderIntraday(activity, data)
            MENU_CANDIDATES -> renderCandidates(activity, data)
            MENU_HISTORY -> renderSearchHistory(activity, data)
            MENU_JOURNAL -> renderJournal(activity, data)
            MENU_PERFORMANCE -> renderPerformance(activity, data)
            MENU_SEARCHERS -> renderSearchers(activity, data)
            MENU_ACCOUNT -> renderAccount(activity, data)
            MENU_CONNECTIONS -> renderConnections(activity, data)
            MENU_NEWS -> renderNews(activity, data)
            MENU_SETTINGS -> renderSettings(activity, data)
            else -> renderOverview(activity, data)
        }
        box.addView(footer(activity, data))
    }

    /** 위쪽 칩 줄 — PC 왼쪽 메뉴를 폰 폭에 맞춰 옆으로 넘긴다. 지금 메뉴는 파랗게. */
    private fun renderNav(activity: Activity) {
        val row = navRow ?: return
        row.removeAllViews()
        val entries = ITEMS.map { it.key to it.label } + (MENU_SETTINGS to SETTINGS_LABEL)
        for ((key, label) in entries) {
            val on = key == menu
            val chip = TextView(activity).apply {
                text = label
                textSize = 11.5f
                setTypeface(typeface, if (on) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(color(activity, if (on) R.color.primary else R.color.text_dim))
                setBackgroundResource(if (on) R.drawable.bg_pill_blue else R.drawable.bg_pill_soft)
                setPadding(dp(activity, 12), dp(activity, 7), dp(activity, 12), dp(activity, 7))
                isClickable = true
                setOnClickListener {
                    if (menu != key) {
                        menu = key
                        render(activity)
                    }
                }
            }
            val params = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            params.marginEnd = dp(activity, 6)
            row.addView(chip, params)
        }
    }

    // ------------------------------------------------------------ 1. 운용 현황

    private fun renderOverview(activity: Activity, data: Snapshot) {
        val box = body ?: return
        val overview = data.overview
        if (data.source == GemsJson.SOURCE_RELAY && overview == null && data.missing(MENU_SYSTEM)) {
            box.addView(waiting(activity, MENU_SYSTEM, "system"))
            return
        }

        val live = overview?.live
        val card = card(activity)
        card.addView(
            titleRow(
                activity,
                when (live) {
                    true -> "실거래 켜짐"
                    false -> "실거래 꺼짐"
                    null -> "실거래 상태 미확인"
                },
                when (live) {
                    true -> R.color.danger
                    false -> R.color.primary
                    null -> R.color.text_dim
                }
            )
        )
        overview?.liveNote?.let { card.addView(note(activity, it)) }
        card.addView(line(activity, "예약", overview?.reservation ?: "--"))
        card.addView(
            line(
                activity,
                "긴급정지",
                when (data.stop.haltLatched) {
                    true -> "걸림 (FULL_STOP)"
                    false -> "없음"
                    null -> "--"
                },
                when (data.stop.haltLatched) {
                    true -> "BAD"
                    false -> "OK"
                    else -> "MUTED"
                }
            )
        )
        data.stop.killState?.let { card.addView(line(activity, "kill 상태", it, GemsJson.tone(it))) }
        GemsJson.clock(data.stop.latchedAt)?.let { card.addView(line(activity, "걸린 시각", it)) }
        (data.stop.reason ?: data.stop.error)?.let { card.addView(note(activity, "사유: " + it)) }
        overview?.guards?.take(3)?.forEach { card.addView(note(activity, it)) }
        overview?.asOf?.let { at -> GemsJson.clock(at)?.let { card.addView(note(activity, "기준 " + it)) } }
        box.addView(card)

        // 장 시간대 — PC 화면의 NXT 오전·KRX 정규·NXT 야간
        box.addView(section(activity, "장 시간대", "PC 가 알려 준 운용 일정"))
        val windows = overview?.windows ?: emptyList()
        val windowCard = card(activity)
        if (windows.isEmpty()) {
            windowCard.addView(note(activity, "장 시간대를 받지 못했습니다 · --"))
        } else {
            for (window in windows) {
                windowCard.addView(
                    line(activity, window.name, listOfNotNull(window.open, window.close).joinToString("–").ifEmpty { "--" })
                )
            }
        }
        box.addView(windowCard)

        // 숫자 카드 — PC 화면의 초기 운용 상향 · 매수 여력 · 손실한도 · 누적 비용
        box.addView(section(activity, "자금 요약", "값이 없으면 -- (0원이 아닙니다)"))
        val metrics = overview?.metrics ?: emptyList()
        val tiles = if (metrics.isEmpty()) {
            listOf(
                GemsJson.Metric("초기 운용 상향", null, null, null),
                GemsJson.Metric("매수 여력", null, null, null),
                GemsJson.Metric("손실한도", null, null, null),
                GemsJson.Metric("누적 비용", null, null, null)
            )
        } else {
            metrics.take(8)
        }
        box.addView(tileGrid(activity, tiles))

        // 1~6호 — PC 표의 뜻을 그대로, 폰에서는 한 호기씩
        box.addView(section(activity, "1~6호 호기", "1호 256 · 2호 밥그릇 3단계 · 3호 눌림목 · 4호 이평선 타점 · 5호 공구리 · 6호 뉴스 단독"))
        val units = data.units
        val unitCard = card(activity)
        if (units == null) {
            unitCard.addView(note(activity, "호기 상태를 받지 못했습니다 · --"))
        } else {
            if (units.items.isEmpty()) {
                unitCard.addView(note(activity, "응답에 호기가 없습니다 · UNIT_NOT_REPORTED (0/IDLE 로 추정하지 않습니다)"))
            }
            for (unit in units.items) {
                unitCard.addView(
                    titleRow(
                        activity,
                        unit.unitId + " · " + unit.strategyName.ifBlank { "--" } + " · " + statusKo(unit.status),
                        toneColor(activity, GemsJson.tone(unit.status))
                    )
                )
                unitCard.addView(line(activity, "보유", GemsJson.qty(unit.openPositionQty)))
                unitCard.addView(line(activity, "누적 체결", GemsJson.qty(unit.filledQtyToday)))
                unitCard.addView(
                    line(
                        activity,
                        "미체결",
                        unit.openOrders?.let { GemsJson.group(it) + "건" } ?: "--"
                    )
                )
                unitCard.addView(line(activity, "오늘 실현손익", GemsJson.signedWon(unit.realizedPnlToday), pnlTone(unit.realizedPnlToday)))
                val decision = unit.lastDecision
                val at = GemsJson.clock(unit.lastDecisionAt)
                if (decision != null || at != null) {
                    unitCard.addView(note(activity, "최근 판단: " + (decision ?: "--") + (at?.let { " · $it" } ?: "")))
                }
                if (unit.blockReasons.isNotEmpty()) {
                    unitCard.addView(note(activity, "차단 이유: " + unit.blockReasons.take(3).joinToString(", ")))
                }
            }
            unitCard.addView(
                note(
                    activity,
                    "상태 " + units.status + reasons(units.reasons) +
                        (units.semantics?.let { " · " + it } ?: "")
                )
            )
        }
        unitCard.addView(note(activity, "PC 표의 '공통 실행기(승인 확인)' 열은 서버가 보내지 않아 생략합니다."))
        box.addView(unitCard)

        overview?.notes?.forEach { box.addView(note(activity, it)) }
        box.addView(note(activity, "1~6호는 매수 검색기이고, 보유 관리는 선택과 무관하게 공통 실행기가 맡습니다."))
    }

    // ------------------------------------------------------------ 1-b. 장중 검색

    /** 장중 검색기(1~6호)에 걸린 종목. 아직 안 오면 「대기」라고 말한다. */
    private fun renderIntraday(activity: Activity, data: Snapshot) {
        val box = body ?: return
        val intraday = data.intraday
        if (intraday == null || intraday.waiting) {
            val card = card(activity)
            card.addView(titleRow(activity, "장중 검색기 포착 대기 중", R.color.warn))
            card.addView(
                note(
                    activity,
                    if (data.source == GemsJson.SOURCE_GATEWAY) {
                        "장중 포착 목록은 오라클 중계로 옵니다 · 설정에서 읽는 길을 「오라클 중계」로 바꾸면 보입니다."
                    } else {
                        "집 PC 의 장중 검색기(1~6호)가 종목을 잡으면 이 화면에 그대로 나타납니다."
                    }
                )
            )
            if (intraday != null && intraday.status != "WAITING") {
                card.addView(note(activity, "상태 " + intraday.status + reasons(intraday.reasons)))
            }
            box.addView(card)
            return
        }

        val head = card(activity)
        head.addView(titleRow(activity, "장중 포착 " + intraday.items.size + "종목", R.color.text))
        val newest = intraday.items.mapNotNull { it.at }.maxOrNull()
        GemsJson.clock(newest)?.let { head.addView(note(activity, "최근 포착 " + it)) }
        head.addView(note(activity, "1~6호 검색기가 장중에 잡은 종목입니다 · 3인 합의는 집 PC 점수표 기준"))
        box.addView(head)

        for (row in intraday.items.take(40)) {
            val rowCard = card(activity)
            rowCard.addView(titleRow(activity, (row.name ?: row.symbol) + " (" + row.symbol + ")", R.color.text))
            val meta = ArrayList<String>()
            if (row.searchers.isNotEmpty()) meta.add("검색기 " + row.searchers.joinToString(", "))
            GemsJson.clock(row.at)?.let { meta.add(it + " 포착") }
            row.status?.let { meta.add(it) }
            if (meta.isNotEmpty()) rowCard.addView(note(activity, meta.joinToString(" · ")))
            rowCard.addView(line(activity, "현재가 · 등락", GemsJson.won(row.price) + " · " + pctText(row.changePct)))
            rowCard.addView(line(activity, "거래대금", wonShort(row.tradeValue)))
            val score = data.scores?.forSymbol(row.symbol)
            rowCard.addView(
                line(
                    activity,
                    "3인 합의",
                    if (score == null) "점수 미수신"
                    else (score.avg?.let { it.toString() + "점" } ?: "--") + " · " + (score.count ?: score.members.size) + "/3",
                    if (score == null) "WARN" else "OK"
                )
            )
            row.note?.let { rowCard.addView(note(activity, it)) }
            val candidate = intradayCandidate(row)
            rowCard.addView(
                buttonRow(
                    activity,
                    listOf(
                        "3인 합의" to { openConsensus(activity, candidate) },
                        "링콩에 묻기" to { handoff(candidate) }
                    )
                )
            )
            box.addView(rowCard)
        }
        if (intraday.items.size > 40) {
            box.addView(note(activity, "위 40종목만 보여 줍니다 · 전체 " + intraday.items.size + "종목"))
        }
    }

    private fun intradayCandidate(row: GemsJson.IntradayRow): GemsJson.Candidate = GemsJson.Candidate(
        id = null,
        symbol = row.symbol,
        name = row.name,
        lane = null,
        searchers = row.searchers,
        sources = emptyList(),
        signalStatus = row.status,
        observedAt = row.at,
        period = "INTRADAY",
        active = null
    )

    // ------------------------------------------------------------ 2. 종가 검색

    private fun renderCandidates(activity: Activity, data: Snapshot) {
        val box = body ?: return
        if (data.source == GemsJson.SOURCE_RELAY && data.missing(MENU_CANDIDATES)) {
            box.addView(waiting(activity, MENU_CANDIDATES, "closing_candidates"))
            return
        }
        val candidates = data.candidates
        val card = card(activity)
        if (candidates == null) {
            card.addView(note(activity, "후보를 받지 못했습니다 · --"))
            box.addView(card)
            return
        }
        card.addView(titleRow(activity, "후보 " + candidates.items.size + "개 · " + candidates.status, R.color.text))
        if (data.scores != null) {
            card.addView(
                note(
                    activity,
                    "3인 합의 점수 " + data.scores.rows.size + "종목 · 집 PC 올림 " +
                        (GemsJson.clock(data.scores.updatedAt) ?: "--")
                )
            )
        }
        card.addView(note(activity, "상태 " + candidates.status + reasons(candidates.reasons)))
        box.addView(card)

        if (candidates.items.isEmpty()) {
            box.addView(note(activity, "지금 승격된 후보가 없습니다. PC 가 검색기를 돌리면 여기에 들어옵니다."))
            return
        }
        for (candidate in candidates.items.take(20)) {
            val rowCard = card(activity)
            rowCard.addView(titleRow(activity, (candidate.name ?: candidate.symbol) + " (" + candidate.symbol + ")", R.color.text))
            val meta = ArrayList<String>()
            if (candidate.searchers.isNotEmpty()) meta.add("검색기 " + candidate.searchers.joinToString(", "))
            candidate.lane?.let { meta.add(it) }
            candidate.signalStatus?.let { meta.add("신호 " + it) }
            GemsJson.clock(candidate.observedAt)?.let { meta.add(it) }
            if (meta.isNotEmpty()) rowCard.addView(note(activity, meta.joinToString(" · ")))

            val score = data.scores?.forSymbol(candidate.symbol)
            val scoreLine = if (score == null) {
                "3인 합의 대기 · 점수 미수신"
            } else {
                val avg = score.avg
                val count = score.count ?: score.members.size
                "3인 합의 " + (avg?.let { it.toString() + "점" } ?: "--") + " · " + count + "/3"
            }
            rowCard.addView(line(activity, "3인 합의", scoreLine, if (score == null) "WARN" else "OK"))
            rowCard.addView(
                buttonRow(
                    activity,
                    listOf(
                        "근거" to { openEvidence(activity, candidate) },
                        "3인 합의" to { openConsensus(activity, candidate) },
                        "링콩에 묻기" to { handoff(candidate) }
                    )
                )
            )
            box.addView(rowCard)
        }
        if (candidates.items.size > 20) {
            box.addView(note(activity, "위 20개만 보여 줍니다 · 전체 " + candidates.items.size + "개"))
        }
    }

    // ------------------------------------------------------------ 3. 검색 기록

    private fun renderSearchHistory(activity: Activity, data: Snapshot) {
        val box = body ?: return
        if (data.source == GemsJson.SOURCE_RELAY && data.missing(MENU_HISTORY)) {
            box.addView(waiting(activity, MENU_HISTORY, "search_history"))
            return
        }
        val history = data.searchHistory
        if (data.source == GemsJson.SOURCE_GATEWAY) {
            box.addView(gatewayOnly(activity, MENU_HISTORY))
            return
        }
        if (history == null) {
            box.addView(waiting(activity, MENU_HISTORY, "search_history"))
            return
        }
        val card = card(activity)
        card.addView(titleRow(activity, "기록 " + history.items.size + "줄 · " + history.status, R.color.text))
        if (history.items.isEmpty()) card.addView(note(activity, "검색 기록이 없습니다 · 상태 " + history.status))
        for (row in history.items.take(60)) {
            card.addView(
                titleRow(
                    activity,
                    (GemsJson.clock(row.at) ?: "--") + " · " + (row.searcher ?: "--"),
                    R.color.text
                )
            )
            card.addView(
                line(
                    activity,
                    (row.name ?: row.symbol ?: "종목 미상"),
                    row.result ?: "--",
                    GemsJson.tone(row.result)
                )
            )
            row.reason?.let { card.addView(note(activity, it)) }
        }
        card.addView(note(activity, "상태 " + history.status + reasons(history.reasons)))
        box.addView(card)
    }

    // ------------------------------------------------------------ 4. 매매일지

    private fun renderJournal(activity: Activity, data: Snapshot) {
        val box = body ?: return
        if (data.source == GemsJson.SOURCE_RELAY && data.missing(MENU_JOURNAL)) {
            box.addView(waiting(activity, MENU_JOURNAL, "journal"))
            return
        }
        val journal = data.journal
        if (data.source == GemsJson.SOURCE_GATEWAY || journal == null) {
            box.addView(gatewayOnly(activity, MENU_JOURNAL))
            return
        }
        val card = card(activity)
        card.addView(titleRow(activity, "기록 " + journal.items.size + "건 · " + journal.status, R.color.text))
        if (journal.items.isEmpty()) card.addView(note(activity, "매매일지가 아직 없습니다 · 상태 " + journal.status))
        for (row in journal.items.take(60)) {
            card.addView(
                titleRow(
                    activity,
                    (GemsJson.clock(row.at) ?: row.at ?: "--") + " · " + sideKo(row.side) + " " + (row.name ?: row.symbol ?: "--"),
                    R.color.text
                )
            )
            card.addView(
                line(
                    activity,
                    "수량 · 단가",
                    GemsJson.qty(row.quantity) + " · " + GemsJson.won(row.price)
                )
            )
            card.addView(line(activity, "실현손익", GemsJson.signedWon(row.pnl), pnlTone(row.pnl)))
            row.note?.let { card.addView(note(activity, it)) }
        }
        card.addView(note(activity, "상태 " + journal.status + reasons(journal.reasons)))
        box.addView(card)
    }

    // ------------------------------------------------------------ 5. 수익률 분석

    private fun renderPerformance(activity: Activity, data: Snapshot) {
        val box = body ?: return
        if (data.source == GemsJson.SOURCE_RELAY && data.missing(MENU_PERFORMANCE)) {
            box.addView(waiting(activity, MENU_PERFORMANCE, "performance"))
            return
        }
        val performance = data.performance
        if (data.source == GemsJson.SOURCE_GATEWAY || performance == null) {
            box.addView(gatewayOnly(activity, MENU_PERFORMANCE))
            return
        }
        box.addView(section(activity, "요약", "PC 가 계산한 값 그대로"))
        val card = card(activity)
        if (performance.metrics.isEmpty()) {
            card.addView(note(activity, "요약 값을 받지 못했습니다 · --"))
        } else {
            for (metric in performance.metrics) {
                card.addView(line(activity, metric.label, metricText(metric), metricTone(metric)))
                metric.note?.let { card.addView(note(activity, it)) }
            }
        }
        box.addView(card)

        box.addView(section(activity, "기간별", "최근 순"))
        val rowsCard = card(activity)
        if (performance.items.isEmpty()) {
            rowsCard.addView(note(activity, "기간별 기록이 없습니다 · 상태 " + performance.status))
        }
        for (row in performance.items.take(40)) {
            rowsCard.addView(line(activity, row.label, metricText(row), metricTone(row)))
        }
        rowsCard.addView(note(activity, "상태 " + performance.status + reasons(performance.reasons)))
        box.addView(rowsCard)
    }

    // ------------------------------------------------------------ 6. 검색기 관리

    private fun renderSearchers(activity: Activity, data: Snapshot) {
        val box = body ?: return
        if (data.source == GemsJson.SOURCE_RELAY && data.missing(MENU_SEARCHERS)) {
            box.addView(waiting(activity, MENU_SEARCHERS, "searchers"))
            return
        }
        val searchers = data.searchers
        if (data.source == GemsJson.SOURCE_GATEWAY || searchers == null) {
            box.addView(gatewayOnly(activity, MENU_SEARCHERS))
            return
        }
        val card = card(activity)
        if (searchers.items.isEmpty()) {
            card.addView(note(activity, "검색기 목록을 받지 못했습니다 · 상태 " + searchers.status))
        }
        for (row in searchers.items) {
            card.addView(
                titleRow(
                    activity,
                    (row.id?.let { "$it · " } ?: "") + row.name + " · " + when (row.enabled) {
                        true -> "켜짐"
                        false -> "꺼짐"
                        null -> "선택 미확인"
                    },
                    when (row.enabled) {
                        true -> R.color.primary
                        false -> R.color.text_dim
                        null -> R.color.text_dim
                    }
                )
            )
            card.addView(line(activity, "오늘 후보", GemsJson.group(row.candidatesToday ?: 0L).let { if (row.candidatesToday == null) "--" else it + "개" }))
            row.matchedToday?.let { card.addView(line(activity, "오늘 포착", it.toString() + "개")) }
            row.note?.let { card.addView(note(activity, it)) }
        }
        card.addView(note(activity, "상태 " + searchers.status + reasons(searchers.reasons)))
        card.addView(note(activity, "검색기를 켜고 끄는 일은 PC 화면에서 합니다 — 이 앱은 보기만 합니다."))
        box.addView(card)
    }

    // ------------------------------------------------------------ 7. 계좌·체결

    private fun renderAccount(activity: Activity, data: Snapshot) {
        val box = body ?: return
        if (data.source == GemsJson.SOURCE_RELAY && data.missing(MENU_ACCOUNT)) {
            box.addView(waiting(activity, MENU_ACCOUNT, "account"))
            return
        }
        box.addView(section(activity, "자금", "운용한도 100만 원 · PC 계약 기준"))
        box.addView(fundingCard(activity, data.funding))
        box.addView(section(activity, "보유 포지션", "GEMS R3 포지션 기준"))
        box.addView(positionsCard(activity, data.positions))
        box.addView(section(activity, "주문 · 체결", "R3 원장 우선, 옛 기록은 중복 없이"))
        box.addView(ledgerCard(activity, data))
    }

    // ------------------------------------------------------------ 8. 연결 상태

    private fun renderConnections(activity: Activity, data: Snapshot) {
        val box = body ?: return
        box.addView(section(activity, "읽는 길", "설정에서 바꿉니다"))
        val linkCard = card(activity)
        linkCard.addView(line(activity, "경로", GemsJson.sourceLabel(data.source)))
        linkCard.addView(
            line(
                activity,
                "주소",
                if (data.source == GemsJson.SOURCE_GATEWAY) GemsApi.base(activity) else GemsRelay.base(activity)
            )
        )
        val hasKey = if (data.source == GemsJson.SOURCE_GATEWAY) GemsApi.configured(activity) else GemsRelay.configured(activity)
        linkCard.addView(line(activity, "열쇠", if (hasKey) "저장됨" else "없음", if (hasKey) "OK" else "WARN"))
        GemsJson.clock(java.time.Instant.ofEpochMilli(data.atMillis).toString())?.let {
            linkCard.addView(line(activity, "마지막 확인", it))
        }
        data.relay?.updatedAt?.let { at ->
            GemsJson.clock(at)?.let { linkCard.addView(line(activity, "집 PC 올림", it)) }
        }
        data.relay?.version?.let { linkCard.addView(line(activity, "중계 판", it)) }
        data.relay?.source?.let { linkCard.addView(line(activity, "올린 곳", it)) }
        box.addView(linkCard)

        if (data.relay != null) {
            box.addView(section(activity, "받은 메뉴", "오라클 중계가 보관한 섹션"))
            val menuCard = card(activity)
            for (item in ITEMS) {
                val incoming = data.relay.has(item.key)
                val at = data.relay.at(item.key)
                menuCard.addView(
                    line(
                        activity,
                        item.label,
                        if (incoming) (GemsJson.clock(at) ?: "받음") else "안 옴",
                        if (incoming) "OK" else "WARN"
                    )
                )
            }
            box.addView(menuCard)
        }

        val connections = data.connections
        box.addView(section(activity, "PC 가 알려 준 연결", "중계·수집기·브로커"))
        val connectionCard = card(activity)
        if (data.source == GemsJson.SOURCE_GATEWAY) {
            connectionCard.addView(note(activity, "연결 목록은 오라클 중계에서 옵니다 · 지금은 PC 게이트웨이를 직접 읽습니다"))
        } else if (connections == null) {
            connectionCard.addView(note(activity, if (data.missing(MENU_CONNECTIONS)) "아직 오지 않았습니다 · --" else "연결 목록을 받지 못했습니다 · --"))
        } else if (connections.items.isEmpty()) {
            connectionCard.addView(note(activity, "연결 목록이 비어 있습니다 · 상태 " + connections.status))
        } else {
            for (row in connections.items) {
                connectionCard.addView(
                    line(
                        activity,
                        row.name + (GemsJson.clock(row.at)?.let { " · $it" } ?: ""),
                        row.status ?: "--",
                        GemsJson.tone(row.status)
                    )
                )
                row.note?.let { connectionCard.addView(note(activity, it)) }
            }
            connectionCard.addView(note(activity, "상태 " + connections.status + reasons(connections.reasons)))
        }
        box.addView(connectionCard)
    }

    // ------------------------------------------------------------ 9. 뉴스·공시

    private fun renderNews(activity: Activity, data: Snapshot) {
        val box = body ?: return
        if (data.source == GemsJson.SOURCE_RELAY && data.missing(MENU_NEWS)) {
            box.addView(waiting(activity, MENU_NEWS, "news"))
            return
        }
        box.addView(section(activity, "뉴스", "6호 뉴스 단독 · 최근 12건"))
        box.addView(newsCard(activity, data.news))
    }

    // ------------------------------------------------------------ 아래: 운용 설정

    private fun renderSettings(activity: Activity, data: Snapshot) {
        val box = body ?: return
        box.addView(section(activity, "운용 설정", "주소·열쇠는 이 폰에만 저장합니다"))
        box.addView(settingsCard(activity))
        box.addView(
            note(
                activity,
                "이 앱은 GEMS 를 읽기만 합니다. 주문·긴급정지는 PC 화면에서 합니다(" +
                    GemsControl.status(activity).label + ")."
            )
        )
        data.relay?.let { relay ->
            box.addView(
                note(
                    activity,
                    "중계 응답: " + (relay.version ?: "판 미상") + " · 섹션 " + relay.sections.size + "개" +
                        if (relay.missing.isEmpty()) "" else " · 아직 안 옴 " + relay.missing.size + "개"
                )
            )
        }
    }

    // ------------------------------------------------------------ 카드들

    private fun fundingCard(activity: Activity, fund: GemsJson.Fund?): View {
        val card = card(activity)
        if (fund == null) {
            card.addView(note(activity, "자금 응답을 받지 못했습니다 · ↻ 로 다시 시도하세요"))
            return card
        }
        card.addView(titleRow(activity, "한도 " + GemsJson.won(fund.capKrw), R.color.text))
        if (fund.capUnverified) {
            card.addView(note(activity, "운용한도는 PC 활성 기록의 정책값입니다 · SEMANTICS_UNVERIFIED (서명 검증은 PC 몫)"))
        }
        card.addView(line(activity, "투입", GemsJson.won(fund.investedKrw)))
        card.addView(line(activity, "미체결 예약", GemsJson.won(fund.reservedKrw)))
        card.addView(line(activity, "사용 가능", GemsJson.won(fund.availableKrw), toneOf(fund.availableKrw)))
        if (fund.availableReason != null) card.addView(note(activity, "사용 가능 사유: " + fund.availableReason))
        card.addView(line(activity, "오늘 실현손익", GemsJson.signedWon(fund.realizedToday), pnlTone(fund.realizedToday)))
        card.addView(line(activity, "누적 실현손익", GemsJson.signedWon(fund.realizedCumulative), pnlTone(fund.realizedCumulative)))
        card.addView(line(activity, "예수금", GemsJson.won(fund.brokerCash)))
        card.addView(line(activity, "주문가능", GemsJson.won(fund.buyingPower)))
        fund.costContract?.let { card.addView(line(activity, "비용 계약", it, GemsJson.tone(it))) }
        card.addView(
            note(
                activity,
                "상태 " + fund.status + reasons(fund.reasons) + " · 기준 " + (GemsJson.clock(fund.asOf) ?: "--")
            )
        )
        return card
    }

    private fun positionsCard(activity: Activity, positions: GemsJson.Positions?): View {
        val card = card(activity)
        if (positions == null) {
            card.addView(note(activity, "보유 포지션을 받지 못했습니다 · --"))
            return card
        }
        if (positions.items.isEmpty()) {
            card.addView(note(activity, if (positions.status == "UNAVAILABLE") "보유 포지션 원장을 읽지 못했습니다" else "보유 포지션 없음"))
            card.addView(note(activity, "상태 " + positions.status + reasons(positions.reasons)))
            return card
        }
        for (row in positions.items) {
            val head = (row.name ?: row.symbol) + " (" + row.symbol + ")"
            card.addView(titleRow(activity, head, R.color.text))
            card.addView(line(activity, "수량 · 평균", GemsJson.qty(row.quantity) + " · " + GemsJson.won(row.averagePrice)))
            card.addView(line(activity, "현재가 · 평가", GemsJson.won(row.currentPrice) + " · " + GemsJson.won(row.marketValue)))
            card.addView(line(activity, "평가손익", GemsJson.signedWon(row.unrealizedPnl), pnlTone(row.unrealizedPnl)))
        }
        card.addView(note(activity, "상태 " + positions.status + reasons(positions.reasons)))
        return card
    }

    private fun newsCard(activity: Activity, feed: GemsJson.NewsFeed?): View {
        val card = card(activity)
        if (feed == null) {
            card.addView(note(activity, "뉴스를 받지 못했습니다 · --"))
            return card
        }
        if (feed.items.isEmpty()) {
            card.addView(note(activity, "뉴스가 없습니다 · 상태 " + feed.status + reasons(feed.reasons)))
            return card
        }
        for (item in feed.items) {
            card.addView(titleRow(activity, item.title, R.color.text))
            val meta = ArrayList<String>()
            item.sourceName?.let { meta.add(it) }
            GemsJson.clock(item.publishedAt)?.let { meta.add(it) }
            item.symbol?.let { meta.add(it) }
            item.category?.let { meta.add(it) }
            if (meta.isNotEmpty()) card.addView(note(activity, meta.joinToString(" · ")))
            card.addView(buttonRow(activity, listOf("링콩에 묻기" to { handoffNews(item) })))
        }
        card.addView(
            note(
                activity,
                "상태 " + feed.status + (feed.total?.let { " · 전체 ${it}건" } ?: "") + reasons(feed.reasons)
            )
        )
        return card
    }

    private fun ledgerCard(activity: Activity, data: Snapshot): View {
        val card = card(activity)
        val ordersLabel = "주문 " + data.orders.size + " · 체결 " + data.fills.size
        card.addView(titleRow(activity, ordersLabel, R.color.text))
        card.addView(
            buttonRow(
                activity,
                listOf(
                    (if (showFills) "주문 보기" else "주문 ✓") to {
                        showFills = false
                        render(activity)
                    },
                    (if (showFills) "체결 ✓" else "체결 보기") to {
                        showFills = true
                        render(activity)
                    }
                )
            )
        )
        if (showFills) {
            if (data.fills.isEmpty()) card.addView(note(activity, "체결 기록이 없습니다 · 상태 " + (data.fillStatus ?: "--")))
            for (fill in data.fills.take(15)) {
                val side = fill.side ?: "--"
                card.addView(
                    line(
                        activity,
                        side + " " + (fill.name ?: fill.symbol),
                        GemsJson.qty(fill.quantity) + " · " + GemsJson.won(fill.price)
                    )
                )
                GemsJson.clock(fill.at)?.let { card.addView(note(activity, it)) }
            }
            card.addView(note(activity, "상태 " + (data.fillStatus ?: "--") + reasons(data.fillReasons)))
        } else {
            if (data.orders.isEmpty()) card.addView(note(activity, "주문 기록이 없습니다 · 상태 " + (data.orderStatus ?: "--")))
            for (order in data.orders.take(15)) {
                val side = order.side ?: "--"
                val status = order.status ?: "--"
                card.addView(
                    line(
                        activity,
                        side + " " + (order.name ?: order.symbol) + " · " + status,
                        GemsJson.qty(order.quantity) + " @ " + GemsJson.won(order.price),
                        GemsJson.tone(status)
                    )
                )
                val extra = ArrayList<String>()
                order.filledQuantity?.let { extra.add("체결 " + GemsJson.qty(it)) }
                order.avgFillPrice?.let { extra.add("평균 " + GemsJson.won(it)) }
                GemsJson.clock(order.at)?.let { extra.add(it) }
                if (extra.isNotEmpty()) card.addView(note(activity, extra.joinToString(" · ")))
            }
            card.addView(note(activity, "상태 " + (data.orderStatus ?: "--") + reasons(data.orderReasons)))
        }
        return card
    }

    private fun settingsCard(activity: Activity): View {
        val card = card(activity)
        card.addView(line(activity, "경로", GemsJson.sourceLabel(Prefs.gemsSource(activity))))
        card.addView(line(activity, "오라클 중계", GemsRelay.base(activity)))
        card.addView(line(activity, "중계 열쇠", if (GemsRelay.configured(activity)) "저장됨" else "없음", if (GemsRelay.configured(activity)) "OK" else "WARN"))
        card.addView(line(activity, "PC 게이트웨이", GemsApi.base(activity)))
        card.addView(line(activity, "게이트웨이 토큰", if (GemsApi.configured(activity)) "저장됨" else "없음"))
        card.addView(buttonRow(activity, listOf("주소·열쇠 바꾸기" to { openSettings(activity) })))
        card.addView(note(activity, "주소는 https 만 저장합니다(개발용 http://127.0.0.1 예외). 열쇠는 이 폰에만 있습니다."))
        return card
    }

    private fun footer(activity: Activity, data: Snapshot): View =
        note(
            activity,
            "읽기 전용 · 주문·정지 요청은 보내지 않습니다 · " +
                GemsJson.sourceLabel(data.source) + " · " +
                GemsJson.clock(java.time.Instant.ofEpochMilli(data.atMillis).toString())
        )

    /** 아직 오지 않은 섹션 — 0 이나 빈 목록 대신 '대기'라고 말한다. */
    private fun waiting(activity: Activity, menuKey: String, section: String): View {
        val card = card(activity)
        card.addView(titleRow(activity, labelOf(menuKey) + " · 대기", R.color.warn))
        card.addView(note(activity, "집 PC 가 이 메뉴(`" + section + "`)를 아직 오라클 중계에 올리지 않았습니다."))
        card.addView(note(activity, "PC 가 올리기 시작하면 앱 수정 없이 여기에 그대로 나타납니다."))
        return card
    }

    /** PC 게이트웨이 직접 연결에는 이 메뉴의 조회 경로가 아직 없다. */
    private fun gatewayOnly(activity: Activity, menuKey: String): View {
        val card = card(activity)
        card.addView(titleRow(activity, labelOf(menuKey) + " · 경로 없음", R.color.warn))
        card.addView(note(activity, "PC 게이트웨이에는 이 메뉴의 조회 경로가 아직 없습니다."))
        card.addView(note(activity, "설정에서 읽는 길을 「오라클 중계」로 바꾸면 집 PC 가 올린 이 메뉴를 볼 수 있습니다."))
        return card
    }

    // ------------------------------------------------------------ 근거 · 3인 합의

    /** 종목 하나의 `Gemini · GPT · 태콩` 판단과 합의 결과를 한 화면에서. */
    fun openConsensus(activity: Activity, candidate: GemsJson.Candidate) {
        val ctx = activity.applicationContext
        val relayScore = snapshot?.scores?.forSymbol(candidate.symbol)
        val dialog = AlertDialog.Builder(activity)
            .setTitle((candidate.name ?: candidate.symbol) + " · 3인 합의")
            .setMessage("Gemini · GPT · 태콩 판단을 읽는 중…")
            .setPositiveButton("닫기", null)
            .setNeutralButton("링콩에 묻기") { _, _ -> handoff(candidate) }
            .create()
        dialog.show()
        Bg.start("gems-consensus-" + candidate.symbol) {
            val result: GemsConsensus.Result
            val notes = ArrayList<String>()
            if (snapshot?.source == GemsJson.SOURCE_RELAY) {
                result = GemsConsensus.fromScores(candidate.symbol, relayScore)
                if (relayScore == null) notes.add("오라클 중계에 이 종목의 점수표가 아직 없습니다.")
            } else {
                val query = candidate.id?.let { "?candidate_id=" + GemsApi.encode(it) } ?: ""
                val ai = GemsApi.get(ctx, GemsApi.aiPath(candidate.symbol) + query)
                val con = GemsApi.get(ctx, GemsApi.consensusPath(candidate.symbol) + query)
                result = GemsConsensus.parse(
                    if (ai.ok) ai.body else null,
                    if (con.ok) con.body else null
                )
                if (!ai.ok) notes.add("AI 판단: " + (ai.error ?: "읽지 못했습니다"))
                if (!con.ok) notes.add("합의: " + (con.error ?: "읽지 못했습니다"))
            }
            val text = buildString {
                append(GemsConsensus.lines(result).joinToString("\n"))
                if (notes.isNotEmpty()) append("\n\n").append(notes.joinToString("\n"))
                append("\n\n")
                append("태콩 판단은 PC·중계가 아직 보내지 않습니다 · 자리가 비어 있으면 '대기'로 남깁니다.")
            }
            activity.runOnUiThread {
                if (!dialog.isShowing) return@runOnUiThread
                dialog.setMessage(text)
            }
        }
    }

    private fun openEvidence(activity: Activity, candidate: GemsJson.Candidate) {
        // 중계에는 종목별 근거 묶음 경로가 없다 — 후보가 실어 온 근거 글을 그대로 보여 준다.
        if (snapshot?.source == GemsJson.SOURCE_RELAY) {
            val lines = ArrayList<String>()
            lines.add("후보: " + (candidate.name ?: candidate.symbol) + " (" + candidate.symbol + ")")
            if (candidate.searchers.isNotEmpty()) lines.add("검색기: " + candidate.searchers.joinToString(", "))
            candidate.lane?.let { lines.add("구분: " + it) }
            candidate.signalStatus?.let { lines.add("신호: " + it) }
            candidate.observedAt?.let { at -> GemsJson.clock(at)?.let { lines.add("관측: " + it) } }
            val score = snapshot?.scores?.forSymbol(candidate.symbol)
            if (score != null) {
                lines.add("3인 합의 평균: " + (score.avg?.let { "$it 점" } ?: "--"))
                for (member in score.members) {
                    lines.add("· " + member.participant + " " + (member.score?.let { "$it 점" } ?: "--"))
                    member.basis.take(2).forEach { lines.add("   " + it) }
                }
            } else {
                lines.add("3인 합의 점수: 아직 없음")
            }
            lines.add("")
            lines.add("종목별 근거 묶음(evidence)은 오라클 중계 경로에 아직 없습니다. PC 게이트웨이를 직접 읽을 때 볼 수 있습니다.")
            AlertDialog.Builder(activity)
                .setTitle((candidate.name ?: candidate.symbol) + " · 근거")
                .setMessage(lines.joinToString("\n"))
                .setPositiveButton("닫기", null)
                .show()
            return
        }
        val ctx = activity.applicationContext
        val ref = candidate.id ?: candidate.symbol
        val dialog = AlertDialog.Builder(activity)
            .setTitle((candidate.name ?: candidate.symbol) + " · 근거")
            .setMessage("근거를 읽는 중…")
            .setPositiveButton("닫기", null)
            .create()
        dialog.show()
        Bg.start("gems-evidence-" + candidate.symbol) {
            val path = GemsApi.evidencePath(ref) +
                (candidate.id?.let { "?candidate_id=" + GemsApi.encode(it) } ?: "")
            val res = GemsApi.get(ctx, path)
            val text = if (res.ok) {
                GemsJson.evidenceLines(res.body).joinToString("\n")
            } else {
                res.error ?: "근거를 읽지 못했습니다"
            }
            activity.runOnUiThread {
                if (!dialog.isShowing) return@runOnUiThread
                dialog.setMessage(text)
            }
        }
    }

    // ------------------------------------------------------------ 링콩에 넘기기

    private fun handoff(candidate: GemsJson.Candidate) {
        val data = snapshot
        val text = buildString {
            append(GemsJson.briefCandidate(candidate, data?.units, data?.funding))
            val score = data?.scores?.forSymbol(candidate.symbol)
            if (score != null) {
                append("\n3인 합의: 평균 " + (score.avg?.let { "$it 점" } ?: "--") + " · " + (score.count ?: score.members.size) + "/3")
                for (member in score.members) {
                    append("\n- " + member.participant + ": " + (member.score?.let { "$it 점" } ?: "--"))
                }
            }
            append("\n\n")
            append("[GEMS 3인 합의] Gemini·GPT·태콩 판단은 링콩 GEMS 탭의 「3인 합의」에서 같은 값으로 확인할 수 있어.")
        }
        host.gemsHandoff(text)
    }

    private fun handoffNews(item: GemsJson.News) {
        host.gemsHandoff(GemsJson.briefNews(item))
    }

    // ------------------------------------------------------------ 설정 시트

    fun openSettings(activity: Activity) {
        val pad = dp(activity, 18)
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp(activity, 8), pad, 0)
        }
        val relaySwitch = Switch(activity).apply {
            text = "오라클 중계로 읽기 (끄면 PC 게이트웨이 직접)"
            isChecked = GemsJson.sourceOf(Prefs.gemsSource(activity)) == GemsJson.SOURCE_RELAY
            textSize = 12f
        }
        val relayBaseLabel = label(activity, "오라클 중계 주소 (https)")
        val relayBaseInput = EditText(activity).apply {
            setText(Prefs.gemsRelayBase(activity))
            hint = GemsJson.GEMS_RELAY_DEFAULT
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            textSize = 12.5f
            setTextColor(color(activity, R.color.text))
        }
        val relayTokenLabel = label(activity, "중계 열쇠 (GEMS_RELAY_TOKEN · 읽기 전용)")
        val relayTokenInput = EditText(activity).apply {
            setText(Prefs.gemsRelayToken(activity))
            hint = "GEMS_RELAY_TOKEN"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            textSize = 12.5f
            setTextColor(color(activity, R.color.text))
        }
        val baseLabel = label(activity, "PC 게이트웨이 주소 (https · Tailscale)")
        val baseInput = EditText(activity).apply {
            setText(Prefs.gemsBase(activity))
            hint = GemsJson.GEMS_BASE_DEFAULT
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            textSize = 12.5f
            setTextColor(color(activity, R.color.text))
        }
        val tokenLabel = label(activity, "게이트웨이 Bearer 토큰 (읽기 전용 권한)")
        val tokenInput = EditText(activity).apply {
            setText(Prefs.gemsToken(activity))
            hint = "GEMS_GATEWAY_TOKEN"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            textSize = 12.5f
            setTextColor(color(activity, R.color.text))
        }
        val roomLabel = label(activity, "링콩에 넘길 방 ID (비우면 워크스페이스 기본 방)")
        val roomInput = EditText(activity).apply {
            setText(Prefs.gemsRoom(activity))
            hint = "예: norr-main"
            setSingleLine(true)
            textSize = 12.5f
            setTextColor(color(activity, R.color.text))
        }
        for (view in listOf(
            relaySwitch, relayBaseLabel, relayBaseInput, relayTokenLabel, relayTokenInput,
            baseLabel, baseInput, tokenLabel, tokenInput, roomLabel, roomInput
        )) {
            column.addView(
                view,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        val scroll = ScrollView(activity).apply { addView(column) }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("GEMS 설정")
            .setView(scroll)
            .setPositiveButton("저장", null)
            .setNeutralButton("연결 확인", null)
            .setNegativeButton("취소", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val relayBase = GemsJson.normalizeBase(relayBaseInput.text.toString())
                if (relaySwitch.isChecked && relayBase == null) {
                    relayBaseInput.error = "https:// 로 시작하는 주소를 넣어 주세요"
                    return@setOnClickListener
                }
                val gatewayBase = GemsJson.normalizeBase(baseInput.text.toString())
                if (!relaySwitch.isChecked && gatewayBase == null) {
                    baseInput.error = "https:// 로 시작하는 주소를 넣어 주세요 (개발용 http://127.0.0.1 만 예외)"
                    return@setOnClickListener
                }
                Prefs.setGemsSource(activity, if (relaySwitch.isChecked) GemsJson.SOURCE_RELAY else GemsJson.SOURCE_GATEWAY)
                Prefs.setGemsRelayBase(activity, relayBaseInput.text.toString())
                Prefs.setGemsRelayToken(activity, relayTokenInput.text.toString())
                Prefs.setGemsBase(activity, baseInput.text.toString())
                Prefs.setGemsToken(activity, tokenInput.text.toString())
                Prefs.setGemsRoom(activity, roomInput.text.toString())
                dialog.dismiss()
                host.gemsToast("GEMS 설정을 저장했습니다")
                refresh(activity, force = true)
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                if (relaySwitch.isChecked) {
                    host.gemsToast("오라클 중계를 확인합니다…")
                    Bg.start("gems-ping-relay") {
                        val text = GemsRelay.check(activity.applicationContext, relayBaseInput.text.toString(), relayTokenInput.text.toString())
                        activity.runOnUiThread { host.gemsToast(text) }
                    }
                } else {
                    val normalized = GemsJson.normalizeBase(baseInput.text.toString())
                    if (normalized == null) {
                        baseInput.error = "주소 형식이 올바르지 않습니다"
                        return@setOnClickListener
                    }
                    host.gemsToast("게이트웨이를 확인합니다…")
                    Bg.start("gems-ping") {
                        val res = GemsApi.getWith(activity.applicationContext, normalized, tokenInput.text.toString(), GemsApi.HEALTH)
                        val text = if (res.ok) {
                            "게이트웨이 응답 OK · " + res.body.take(160)
                        } else {
                            res.error ?: "응답이 없습니다"
                        }
                        activity.runOnUiThread { host.gemsToast(text) }
                    }
                }
            }
        }
        dialog.show()
    }

    // ------------------------------------------------------------ 작은 부품들

    private fun statusText(activity: Activity, data: Snapshot): String = buildString {
        append(if (data.errors.isNotEmpty()) "⚠ " else "")
        append("GEMS · ").append(GemsJson.sourceLabel(data.source))
        append("\n").append(GemsJson.summaryLine(data.funding, data.units, data.positions, data.stop))
        data.overview?.live?.let { append(" · ").append(if (it) "실거래 켜짐" else "실거래 꺼짐") }
        append("\n")
        append(if (data.source == GemsJson.SOURCE_GATEWAY) GemsApi.base(activity) else GemsRelay.base(activity))
        GemsJson.clock(java.time.Instant.ofEpochMilli(data.atMillis).toString())?.let { append(" · 확인 ").append(it) }
        data.relay?.updatedAt?.let { at -> GemsJson.clock(at)?.let { append("\n집 PC 올림 ").append(it) } }
        if (data.source == GemsJson.SOURCE_RELAY && !GemsRelay.configured(activity)) {
            append("\n중계 열쇠가 없습니다 · ⚙ 설정에서 넣어 주세요")
        }
        if (data.source == GemsJson.SOURCE_GATEWAY && !GemsApi.configured(activity)) {
            append("\nBearer 토큰이 없습니다 · ⚙ 설정에서 넣어 주세요")
        }
    }

    private fun card(activity: Activity): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12))
        background = ContextCompat.getDrawable(activity, R.drawable.bg_card)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(activity, 8) }
    }

    private fun section(activity: Activity, title: String, subtitle: String?): View {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(activity, 18) }
        }
        box.addView(TextView(activity).apply {
            text = title
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color(activity, R.color.text))
        })
        if (!subtitle.isNullOrBlank()) {
            box.addView(TextView(activity).apply {
                text = subtitle
                textSize = 10.5f
                setTextColor(color(activity, R.color.text_dim))
                setPadding(0, dp(activity, 2), 0, 0)
            })
        }
        return box
    }

    /** 숫자 카드 두 줄 — 폰 폭에서는 2열, 펼친 폴드(600dp~)에서는 4열. */
    private fun tileGrid(activity: Activity, metrics: List<GemsJson.Metric>): View {
        val columns = if (activity.resources.configuration.screenWidthDp >= 600) 4 else 2
        val grid = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(activity, 8) }
        }
        var index = 0
        while (index < metrics.size) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(activity, 6) }
            }
            for (column in 0 until columns) {
                if (index + column >= metrics.size) break
                val metric = metrics[index + column]
                val tile = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10))
                    background = ContextCompat.getDrawable(activity, R.drawable.bg_card)
                }
                tile.addView(TextView(activity).apply {
                    text = metric.label
                    textSize = 10.5f
                    setTextColor(color(activity, R.color.text_dim))
                })
                tile.addView(TextView(activity).apply {
                    text = metricText(metric)
                    textSize = 14f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(toneColor(activity, metricTone(metric)))
                    setPadding(0, dp(activity, 2), 0, 0)
                })
                metric.note?.let { note ->
                    tile.addView(TextView(activity).apply {
                        text = note
                        textSize = 9.5f
                        setTextColor(color(activity, R.color.text_dim))
                    })
                }
                val params = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                params.marginEnd = dp(activity, 6)
                row.addView(tile, params)
            }
            grid.addView(row)
            index += columns
        }
        return grid
    }

    private fun titleRow(activity: Activity, text: String, colorRes: Int): View =
        TextView(activity).apply {
            this.text = text
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color(activity, colorRes))
            setPadding(0, dp(activity, 4), 0, dp(activity, 2))
            setTextIsSelectable(true)
        }

    private fun line(activity: Activity, name: String, value: String, tone: String = "MUTED"): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(activity, 2), 0, dp(activity, 2))
        }
        row.addView(TextView(activity).apply {
            text = name
            textSize = 11.5f
            setTextColor(color(activity, R.color.text_dim))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(TextView(activity).apply {
            text = value
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(toneColor(activity, tone))
            setTextIsSelectable(true)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        })
        return row
    }

    private fun note(activity: Activity, text: String): View =
        TextView(activity).apply {
            this.text = text
            textSize = 10.5f
            setTextColor(color(activity, R.color.text_dim))
            setPadding(0, dp(activity, 2), 0, dp(activity, 2))
            setTextIsSelectable(true)
        }

    private fun label(activity: Activity, text: String): View =
        TextView(activity).apply {
            this.text = text
            textSize = 11.5f
            setTextColor(color(activity, R.color.text_dim))
            setPadding(0, dp(activity, 12), 0, dp(activity, 2))
        }

    private fun buttonRow(activity: Activity, buttons: List<Pair<String, () -> Unit>>): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(activity, 6), 0, 0)
        }
        for ((label, action) in buttons) {
            val button = Button(activity).apply {
                text = label
                textSize = 11.5f
                minHeight = 0
                minimumHeight = 0
                setPadding(dp(activity, 12), dp(activity, 6), dp(activity, 12), dp(activity, 6))
                backgroundTintList = android.content.res.ColorStateList.valueOf(
                    color(activity, R.color.card)
                )
                setTextColor(color(activity, R.color.text))
                isAllCaps = false
                setOnClickListener { action() }
            }
            val params = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            params.marginEnd = dp(activity, 6)
            row.addView(button, params)
        }
        return row
    }

    /** 거래대금 같은 큰 금액을 폰 폭에 맞게 — 억/만/원. 값이 없으면 `--`. */
    private fun wonShort(value: Long?): String {
        if (value == null) return "--"
        val abs = Math.abs(value)
        val sign = if (value < 0) "-" else ""
        return when {
            abs >= 100_000_000L -> sign + String.format(java.util.Locale.US, "%.1f", abs / 100_000_000.0) + "억"
            abs >= 10_000L -> sign + GemsJson.group(abs / 10_000L) + "만원"
            else -> sign + GemsJson.group(abs) + "원"
        }
    }

    /** 등락률은 서버가 준 글을 그대로 — 숫자만 오면 `%` 를 붙인다. */
    private fun pctText(raw: String?): String {
        val value = raw?.trim()
        if (value.isNullOrEmpty()) return "--"
        if (value.endsWith("%")) return value
        val number = value.replace(",", "").toBigDecimalOrNull() ?: return value
        val text = if (number.signum() > 0) "+" else ""
        return text + number.stripTrailingZeros().toPlainString() + "%"
    }

    private fun metricText(metric: GemsJson.Metric): String = when {
        metric.text != null && metric.value != null -> metric.text + " (" + GemsJson.group(metric.value) + ")"
        metric.text != null -> metric.text
        metric.value != null -> GemsJson.group(metric.value)
        else -> "--"
    }

    private fun metricTone(metric: GemsJson.Metric): String = when {
        metric.value == null && metric.text == null -> "MUTED"
        metric.value != null && metric.value < 0 -> "BAD"
        metric.value != null && metric.value > 0 -> "OK"
        else -> "MUTED"
    }

    private fun statusKo(status: String?): String = when (status?.uppercase()) {
        "OK", "ACTIVE", "READY", "RUNNING", "ON" -> "켜짐"
        "IDLE" -> "대기"
        "BLOCKED" -> "차단"
        "STOPPED", "OFF" -> "꺼짐"
        "UNAVAILABLE" -> "미수신"
        "UNKNOWN", null -> "미확인"
        else -> status
    }

    private fun sideKo(side: String?): String = when (side?.uppercase()) {
        "BUY" -> "매수"
        "SELL" -> "매도"
        else -> side ?: "--"
    }

    private fun toneOf(value: Long?): String = when {
        value == null -> "MUTED"
        value < 0 -> "BAD"
        else -> "OK"
    }

    private fun pnlTone(value: Long?): String = when {
        value == null -> "MUTED"
        value < 0 -> "BAD"
        value > 0 -> "OK"
        else -> "MUTED"
    }

    private fun toneColor(activity: Activity, tone: String): Int = when (tone) {
        "OK" -> color(activity, R.color.primary)
        "WARN" -> color(activity, R.color.warn)
        "BAD" -> color(activity, R.color.danger)
        else -> color(activity, R.color.text_dim)
    }

    private fun color(activity: Activity, id: Int): Int = ContextCompat.getColor(activity, id)

    private fun reasons(values: List<String>): String =
        if (values.isEmpty()) "" else " · " + values.take(3).joinToString(", ")

    private fun dp(activity: Activity, value: Int): Int =
        (value * activity.resources.displayMetrics.density + 0.5f).toInt()
}
