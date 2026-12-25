package com.taekyeong.phonelink

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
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
 * GEMS 탭 (v4.7.2) — 대표님 PC 의 GEMS 화면을 **보기만** 하는 현황판.
 *
 * 읽는 길은 둘이고 설정에서 고른다.
 *  - **오라클 중계**(기본): 폰에서 Tailscale 을 켜지 않아도 된다. 집 PC 가 현황 JSON 만
 *    오라클 서버(`GET /api/gems/snapshot`)에 올려 두면 앱이 그것을 읽는다.
 *  - **PC 게이트웨이 직접**: 예전 방식(`GET /api/v1/…`). 주소(Tailscale)만 바꾸면 그대로 돈다.
 *
 * v4.7.2 에서 바뀐 것
 *  - 호기 줄이 색 값(ColorInt)을 색 리소스 ID 자리로 넘겨 `Resources$NotFoundException`
 *    (`Resource ID #0xff64748b`) 로 GEMS 탭 진입 즉시 앱이 죽었다 — [asColorValue] 로 고쳤다.
 *  - 그리기 경로 전체([render]·[refresh]·설정·합의·넘기기)에 방어막을 둘러, 한 구역이
 *    터져도 앱은 살아 있고 실패한 구역에 사유 카드가 남는다([guard]·[failureCard]).
 *
 * v4.7.1 에서 바뀐 것
 *  - 상단 상태바를 **한 줄**로: 연결 상태 · 최신 수신 시각 · 실거래 켜짐/꺼짐 (⚙ 는 옆 버튼).
 *  - 메뉴를 **대분류 3탭(모니터링 / 투자 기록 / 관리)** + 가로 스크롤 하위 선택으로 정리.
 *  - 장중·종가 검색의 종목 카드: 종목명·코드·현재가·등락률·포착 검색기·`GPT / Gemini / 태콩`
 *    점수 배지·최종 상태를 한 장에 크게 보여 주고, 누르면 근거·매매 계획·`Gems 방에 묻기`가 열린다.
 *  - 접힌 폴드/폰은 1열, 펼친 폴드(600dp~)는 카드 2열·요약 4열.
 *  - 3인 점수는 후보의 `models` 와 오라클 `ai_scores` 를 **합쳐** `3/3` 과 평균을 낸다.
 *
 * 규칙
 *  - 현황은 GET 만 읽는다. 다만 v4.9.1 부터 **실거래 켜기/끄기**만 전용 토큰으로
 *    `POST /api/gems/control` 에 보낸다(확인 다이얼로그 필수, 주문·출금 요청은 보내지 않는다).
 *  - 값이 없으면 `--`, 사유는 서버가 준 코드 그대로. 0 이나 빈 목록으로 지어내지 않는다.
 *  - 새로 고침이 실패해도 지난 값을 지우지 않고, 실패 사유를 위에 한 줄로 남긴다.
 *  - 종목·뉴스를 넘기는 다리는 `Gems` 방(`c3e4dedd`)이 기본이다.
 */
class GemsPanel(private val host: GemsHost) {

    interface GemsHost {
        fun gemsToast(text: String)
        /** 종목·근거 요약을 `Gems` 방으로 보낸다. */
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
        val atMillis: Long,
        val accountAlias: String? = null,
        val reconciled: String? = null,
        /** v4.9.0 — 이번에 중계를 읽지 못해 **직전에 받은 자료**를 그대로 보여 주는 화면인가. */
        val stale: Boolean = false,
        /** v4.9.4 — 이번 조회가 성공했는가. 실패 사유와 마지막 정상 읽은 시각을 함께 남긴다. */
        val fetchOk: Boolean = true,
        val fetchError: String? = null,
        val lastOkMillis: Long? = null,
        /** v4.9.4 — 자료 조회 연결과 실거래 제어 연결을 따로 담은 원격 연결 상태. */
        val link: GemsLink.Info = GemsLink.Info.UNKNOWN
    ) {
        fun missing(section: String): Boolean = relay?.missing?.contains(section) ?: false

        /** PC 가 아직 이 섹션을 올리지 않았는가 — 값이 비어 있는 것과 다르다. */
        fun notUploaded(section: String): Boolean =
            source == GemsJson.SOURCE_RELAY && relay != null && (!relay.has(section) || missing(section))
    }

    companion object {
        // Keep a pending start across activity recreation. No token or account data.
        private val launch = GemsLaunch()
        const val MENU_SYSTEM = "system"
        const val MENU_PROGRESS = "buy_progress"
        const val MENU_READINESS = "readiness"
        const val MENU_SEARCH = "search"
        const val MENU_MARKET = "market"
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

        /** PC 왼쪽 메뉴 한 칸. [group] 은 폰 GEMS 탭의 묶음이다(v5.0.5: 운영 / 관리). */
        class Item(val key: String, val label: String, val icon: String, val group: String, val hint: String)

        /**
         * v5.0.5 — 모바일에서 한눈에 보는 8개 구성(운영 묶음)이 먼저, 기존 상세·관리 화면이 뒤에 온다.
         *   운영 현황 · 매수 진행 · 자료 준비 현황 · 종목 검색 · 보유 종목 · 매매일지 · 수익률 · 뉴스·공시
         */
        val MAIN_MENU_KEYS = listOf(
            MENU_SYSTEM, MENU_PROGRESS, MENU_READINESS, MENU_SEARCH,
            MENU_ACCOUNT, MENU_JOURNAL, MENU_PERFORMANCE, MENU_NEWS
        )

        val ITEMS = listOf(
            Item(MENU_SYSTEM, "운영 현황", "▦", "운영", "실거래 · 호기 · 자금"),
            Item(MENU_PROGRESS, "매수 진행", "▸", "운영", "10단계 심사 · 차단 사유"),
            Item(MENU_READINESS, "자료 준비 현황", "▤", "운영", "일봉 · 5분봉 · 실시간 · 계좌"),
            Item(MENU_SEARCH, "종목 검색", "⌕", "운영", "종목 · 장중 · 종가 검색"),
            Item(MENU_ACCOUNT, "보유 종목", "▥", "운영", "자금 · 포지션 · 원장"),
            Item(MENU_JOURNAL, "매매일지", "▤", "운영", "체결과 손익"),
            Item(MENU_PERFORMANCE, "수익률", "◔", "운영", "기간별 성과"),
            Item(MENU_NEWS, "뉴스·공시", "☰", "운영", "6호 뉴스 단독"),
            Item(MENU_INTRADAY, "장중 검색", "◉", "관리", "장중 포착 종목"),
            Item(MENU_CANDIDATES, "종가 검색", "⌕", "관리", "후보와 3인 합의"),
            Item(MENU_HISTORY, "검색 기록", "◷", "관리", "검색기별 포착 기록"),
            Item(MENU_MARKET, "시장 차트", "↗", "관리", "국내외 지수 · 원화 환율"),
            Item(MENU_SEARCHERS, "검색기 관리", "⌗", "관리", "1~6호 켜짐 · 규칙"),
            Item(MENU_CONNECTIONS, "연결 상태", "⇄", "관리", "중계 · PC · 수집기")
        )

        /** 대분류 두 탭 — 운영(8개 구성)과 관리(기존 상세 · 설정). */
        val GROUPS = listOf("운영", "관리")

        const val SETTINGS_LABEL = "운용 설정"

        fun labelOf(key: String): String =
            if (key == MENU_SETTINGS) SETTINGS_LABEL else ITEMS.firstOrNull { it.key == key }?.label ?: key

        fun hintOf(key: String): String =
            if (key == MENU_SETTINGS) "주소 · 열쇠" else ITEMS.firstOrNull { it.key == key }?.hint ?: ""

        fun groupOf(key: String): String =
            if (key == MENU_SETTINGS) "관리" else ITEMS.firstOrNull { it.key == key }?.group ?: "운영"

        fun chipsOf(group: String): List<Item> {
            val out = ArrayList(ITEMS.filter { it.group == group })
            if (group == GROUPS.last()) {
                out.add(Item(MENU_SETTINGS, SETTINGS_LABEL, "⚙", "관리", "주소 · 열쇠"))
            }
            return out
        }

        /**
         * 이 숫자가 **색 리소스 ID** 인가 — 앱 리소스(`0x7f…`)와 안드로이드 리소스(`0x01…`)만 참.
         *
         * `0xff64748b` 처럼 이미 계산된 색 값은 거짓이다. v4.7.1 은 둘을 가리지 않고
         * `ContextCompat.getColor()` 에 색 값을 넘겨 `Resources$NotFoundException` 으로
         * GEMS 탭에 들어서자마자 앱이 죽었다(v4.7.2).
         */
        fun looksLikeResourceId(value: Int): Boolean {
            val pkg = value ushr 24
            return pkg == 0x7F || pkg == 0x01
        }

        /**
         * v5.0.4 — ↻ 수동 새로고침 결과 한 줄. 성공은 최신 상태를 불러왔다는 뜻, 실패는 사유를
         * 그대로 보여 준다(기존 값을 지우지 않는다는 점은 화면 상태 카드가 따로 적는다).
         */
        fun refreshFeedback(ok: Boolean, error: String?): String =
            if (ok) "GEMS 최신 상태를 불러왔습니다"
            else "GEMS 새로고침 실패 · " + (error?.trim()?.takeIf { it.isNotEmpty() } ?: "사유 미수신")
    }

    private var statusView: TextView? = null
    private var appCtx: Context? = null
    private var body: LinearLayout? = null
    private var navRow: LinearLayout? = null
    private var groupRow: LinearLayout? = null
    private var snapshot: Snapshot? = null
    /** v5.0.4 — 백그라운드에서 읽는 중인지. 새로고침은 여러 스레드에서 확인하므로 volatile. */
    @Volatile
    private var loading = false
    /** v5.0.4 — 진행 중에 ↻ 를 다시 눌렀을 때 끝나자마자 한 번 더 읽으라는 표시. */
    @Volatile
    private var pendingForceRefresh = false
    private var menu: String = MENU_SYSTEM
    private val markets = GemsMarkets()
    /** v5.0.12 — GEMS 탭 맨 위 시장 심리·타이밍 대시보드(오라클 중계 `/api/gems/market-sentiment`). */
    private val sentiment = GemsSentimentUi()
    private var showFills = false
    private var lastActivity: Activity? = null
    /** v4.8.1 검색 이력 화면의 조회 조건(검색기·중복·종목·날짜) — 다시 그려도 남긴다. */
    private val scanState = GemsScanState()
    /** 백그라운드에서 미리 만든 데스크 자료 — 화면이 zlib 을 메인 스레드에서 풀지 않게. */
    private var deskData: GemsDeskData? = null
    /** v5.0.5 — 심사 진단 화면의 전체↔본심사·이력 필터 선택 상태. */
    private val diagUi = GemsDiagUiState()
    /** v4.8.4 — 장중 후보 종목 카드 묶음을 펼쳐 두었는지. 처음은 접힘. */
    private var intradayOpen = false
    /** 카드를 펼친 종목 — 접었다 폈다만 하고 화면을 다시 그리지 않는다. */
    private val expanded = LinkedHashSet<String>()
    /** v4.9.1 — 홈·매매 상단 상태 영역의 실거래 켜기/끄기 스위치. v5.0.5 — 켜기·끄기 두 버튼. */
    private var liveRow: LinearLayout? = null
    private var liveButton: TextView? = null
    private var stopButton: TextView? = null
    /** 지금 나가 있는 제어 요청 — 켜기 중에도 끄기는 따로 누를 수 있게 동작으로 구분한다(v5.0.5). */
    @Volatile
    private var controlAction: GemsControl.Action? = null
    /** 제어 요청 순번 — 먼저 보낸 요청의 응답이 나중 요청의 상태를 덮지 않게. */
    private var controlSeq = 0

    fun bind(
        status: TextView,
        body: LinearLayout,
        nav: LinearLayout,
        groups: LinearLayout? = null,
        liveRow: LinearLayout? = null,
        liveButton: TextView? = null,
        liveStopButton: TextView? = null
    ) {
        statusView = status
        this.body = body
        navRow = nav
        groupRow = groups
        this.liveRow = liveRow
        this.liveButton = liveButton
        this.stopButton = liveStopButton
        liveButton?.setOnClickListener {
            val act = lastActivity ?: (status.context as? Activity)
            if (act != null) onLiveButtonClick(act, GemsControl.Action.START)
        }
        liveStopButton?.setOnClickListener {
            val act = lastActivity ?: (status.context as? Activity)
            if (act != null) onLiveButtonClick(act, GemsControl.Action.STOP)
        }
        appCtx = status.context.applicationContext
        // 화면을 붙이는 일 자체가 터져도 앱을 죽이지 않는다(v4.7.2).
        try {
            // v5.0.13 — 좁은 폰에서 두 줄로 넘친 상태 글이 아래 줄이 잘리지 않게 줄 제한을 풀고
            // 위아래 여백·줄 간격을 넉넉히 준다.
            status.setSingleLine(false)
            status.maxLines = Int.MAX_VALUE
            status.ellipsize = null
            val density = status.resources.displayMetrics.density
            status.setLineSpacing(3f * density, 1f)
            status.setPadding(
                status.paddingLeft,
                (10f * density).toInt().coerceAtLeast(status.paddingTop),
                status.paddingRight,
                (10f * density).toInt().coerceAtLeast(status.paddingBottom)
            )
        } catch (t: Throwable) {
            CrashCatcher.note(status.context.applicationContext, "GEMS 상태줄 붙이기", t)
        }
    }

    fun attached(): Boolean = body != null

    // ------------------------------------------------------------ 읽기

    /** 필요한 값을 모두 읽어 화면을 다시 그린다. 네트워크는 백그라운드. */
    fun refresh(activity: Activity, force: Boolean = false) {
        lastActivity = activity
        if (menu == MENU_MARKET) {
            if (force) markets.refresh() else render(activity)
            return
        }
        if (snapshot == null && !loading) render(activity)
        if (force && menu == MENU_SYSTEM && snapshot != null) markets.refresh()
        // v5.0.12 — 상단 ↻ 를 누르면 시장 심리 카드도 함께 다시 읽는다.
        if (force && menu == MENU_SYSTEM && snapshot != null) sentiment.refresh()
        if (loading) {
            // v5.0.4 — 읽는 중에 ↻ 를 눌러도 무시하지 않는다. 지금 요청이 끝나면 곧바로 한 번 더 읽는다.
            if (force) pendingForceRefresh = true
            return
        }
        val last = snapshot
        if (!force && last != null && System.currentTimeMillis() - last.atMillis < 5_000L) {
            render(activity)
            return
        }
        loading = true
        val manual = force
        if (manual) setRefreshBusy(activity, true)
        val ctx = activity.applicationContext
        try {
            Bg.start("gems-refresh") {
                val next = try {
                    read(ctx)
                } catch (t: Throwable) {
                    CrashCatcher.note(ctx, "GEMS 읽기", t)
                    empty(ctx, "읽지 못했습니다: " + (t.message ?: t.javaClass.simpleName))
                }
                // 무거운 데스크 자료(압축 해제·2,800행 JSON)는 **백그라운드에서** 미리 만든다.
                val deskNext = try {
                    next.relay?.let { GemsDeskData(it, next.link).also { d -> d.warm() } }
                } catch (t: Throwable) {
                    CrashCatcher.note(ctx, "GEMS 데스크 준비", t)
                    null
                }
                loading = false
                // v5.0.4 — 진행 중에 눌러 둔 ↻ 가 있으면 이번 요청 뒤에 한 번 더 읽는다.
                val again = pendingForceRefresh
                pendingForceRefresh = false
                try {
                    Prefs.setGemsSyncAt(ctx, next.atMillis)
                } catch (t: Throwable) {
                    CrashCatcher.note(ctx, "GEMS 수신 시각 저장", t)
                }
                // 화면이 이미 닫혔으면 그리지 않는다 — 죽은 화면을 만지다 터지는 길을 막는다.
                onUi(activity, "GEMS 화면 갱신") {
                    snapshot = next
                    deskData = deskNext
                    if (menu != MENU_MARKET) render(activity)
                    if (manual && !again) {
                        setRefreshBusy(activity, false)
                        host.gemsToast(refreshFeedback(next.fetchOk, next.fetchError ?: next.errors.firstOrNull()))
                    }
                    if (again) {
                        // 켜 둔 진행 표시를 그대로 두고 바로 이어서 다시 읽는다.
                        refresh(activity, force = true)
                    } else if (!manual) {
                        setRefreshBusy(activity, false)
                    }
                }
            }
        } catch (t: Throwable) {
            loading = false
            pendingForceRefresh = false
            if (manual) setRefreshBusy(activity, false)
            CrashCatcher.note(ctx, "GEMS 새로 고침 시작", t)
            failureCard(activity, "GEMS 새로 고침", t)
        }
    }

    /**
     * v5.0.4 — ↻ 새로고침 진행 표시. 버튼 글자를 바꾸고 상태줄에 `GEMS 새로고침 중…` 을 띄운다.
     * 화면이 없거나 버튼을 찾지 못해도 앱은 계속 동작한다.
     */
    private fun setRefreshBusy(activity: Activity, busy: Boolean) {
        try {
            val btn = activity.findViewById<TextView>(R.id.btnGemsRefresh)
            if (btn != null) {
                btn.text = if (busy) "…" else "↻"
                btn.isEnabled = !busy
                btn.alpha = if (busy) 0.5f else 1f
            }
            if (busy) {
                statusView?.text = "GEMS 새로고침 중…"
                statusView?.setTextColor(color(activity, R.color.text_dim))
            }
        } catch (t: Throwable) {
            CrashCatcher.note(activity, "GEMS 새로고침 표시", t)
        }
    }

    private fun read(ctx: Context): Snapshot =
        if (GemsJson.sourceOf(Prefs.gemsSource(ctx)) == GemsJson.SOURCE_GATEWAY) readGateway(ctx)
        else readRelay(ctx)

    /**
     * 오라클 중계 — 한 번의 GET 으로 열 개 메뉴를 모두 받는다.
     *
     * v4.9.0 — **부분 전송 병합**: 집 PC 가 일부 섹션만 올려도 직전에 받은 다른 섹션을 지우지 않는다
     * ([GemsMerge]). 중계를 아예 읽지 못하면 마지막으로 성공한 스냅샷(메모리 → 앱 저장소)을 그대로
     * 보여 주고 실패 사유만 위에 남긴다 — 실패한 새로 고침이 지난 값을 지우지 않게.
     */
    private fun readRelay(ctx: Context): Snapshot {
        val errors = ArrayList<String>()
        val previous = snapshot?.relay ?: GemsRelay.cached(ctx)
        val res = GemsRelay.fetch(ctx)
        val now = System.currentTimeMillis()
        val priorOk = snapshot?.lastOkMillis ?: Prefs.gemsLastOkAt(ctx).takeIf { it > 0L }
        val lastOk = if (res.ok) now else priorOk
        if (!res.ok) errors.add(res.error ?: "오라클 중계를 읽지 못했습니다")
        val incoming = res.relay
        if (incoming == null) {
            // 응답이 JSON 이 아예 아님 — 지난 값을 그대로 쓴다.
            if (previous == null) {
                val reason = errors.firstOrNull() ?: "중계를 읽지 못했습니다"
                return empty(ctx, reason, fetchOk = false, fetchError = res.error ?: reason, lastOkMillis = lastOk)
            }
            errors.add("마지막으로 받은 자료를 보여 줍니다 · 값이 오래되었을 수 있습니다")
            return snapshotOf(ctx, previous, errors, stale = true, fetchOk = false,
                fetchError = res.error, lastOkMillis = lastOk)
        }
        val relay = GemsMerge.relay(previous, incoming)
        if (relay.carried.isNotEmpty()) {
            errors.add(
                "이번 응답에 없어 이전 값을 그대로 쓴 메뉴: " +
                    relay.carried.joinToString(", ") { labelOf(it) }
            )
        }
        if (res.ok) {
            GemsRelay.store(ctx, relay)
            Prefs.setGemsLastOkAt(ctx, now)
        }
        if (relay.missing.isNotEmpty()) {
            errors.add("아직 오지 않은 메뉴: " + relay.missing.joinToString(", ") { labelOf(it) })
        }
        return snapshotOf(ctx, relay, errors, stale = !res.ok, fetchOk = res.ok,
            fetchError = res.error, lastOkMillis = lastOk)
    }

    private fun snapshotOf(
        ctx: Context,
        relay: GemsJson.Relay,
        errors: List<String>,
        stale: Boolean,
        fetchOk: Boolean = true,
        fetchError: String? = null,
        lastOkMillis: Long? = null
    ): Snapshot {
        val reading = GemsJson.read(relay)
        val lastOk = lastOkMillis ?: Prefs.gemsLastOkAt(ctx).takeIf { it > 0L }
        return Snapshot(
            source = GemsJson.SOURCE_RELAY,
            relay = relay,
            funding = reading.funding,
            positions = reading.positions,
            units = reading.units ?: reading.overview?.units,
            candidates = reading.candidates,
            news = reading.news,
            orders = reading.orders ?: emptyList(),
            orderStatus = reading.orderStatus,
            orderReasons = reading.orderReasons ?: emptyList(),
            fills = reading.fills ?: emptyList(),
            fillStatus = reading.fillStatus,
            fillReasons = reading.fillReasons ?: emptyList(),
            stop = reading.stop,
            overview = reading.overview,
            searchHistory = reading.searchHistory,
            journal = reading.journal,
            performance = reading.performance,
            searchers = reading.searchers,
            connections = reading.connections,
            intraday = reading.intraday,
            scores = reading.scores,
            errors = errors,
            atMillis = System.currentTimeMillis(),
            accountAlias = reading.accountAlias,
            reconciled = reading.reconciled,
            stale = stale,
            fetchOk = fetchOk,
            fetchError = fetchError,
            lastOkMillis = lastOk,
            link = linkOf(ctx, GemsJson.SOURCE_RELAY, relay, fetchOk, fetchError, lastOk, freshOverride = null)
        )
    }

    /**
     * v4.9.4 — 원격 연결 상태 묶음.
     * 자료 조회(오라클 · PC 스냅샷)와 실거래 제어(집 PC 원격 제어 게이트웨이 · 제어 토큰)를 따로 계산한다.
     */
    private fun linkOf(
        ctx: Context,
        source: String,
        relay: GemsJson.Relay?,
        fetchOk: Boolean?,
        fetchError: String?,
        lastOkMillis: Long?,
        freshOverride: Boolean?
    ): GemsLink.Info {
        val st = GemsJson.sectionObject(relay?.section("system"), "system")
        val pcAt = st?.str("pc_time")?.takeIf { it.isNotBlank() }
        val age = pcAt?.kst()?.let { java.time.Duration.between(it, java.time.LocalDateTime.now(seoul)).seconds }
        val fresh = freshOverride
            ?: (relay?.ok == true && !relay.carriedSection("system") && age?.let { it in 0..90L } == true)
        val lastControl = GemsLink.logOf(Prefs.gemsLastControl(ctx))
        val (auth, authCause) = GemsLink.auth(
            Prefs.gemsControlToken(ctx), Prefs.gemsRelayToken(ctx),
            Prefs.gemsSingleReviewToken(ctx), Prefs.gemsToken(ctx), lastControl
        )
        val nowIso = java.time.Instant.now().toString()
        val lastOkIso = lastOkMillis?.let { java.time.Instant.ofEpochMilli(it).toString() }
        val connected = GemsLink.oracle(fetchOk, fetchError, nowIso, lastOkIso)
        val data = if (source == GemsJson.SOURCE_GATEWAY) {
            if (fetchOk == true) GemsLink.Endpoint(GemsLink.Conn.CONNECTED, null, nowIso, nowIso)
            else connected
        } else {
            GemsLink.data(fresh, pcAt, age)
        }
        return GemsLink.Info(
            source = source,
            oracle = connected,
            data = data,
            gateway = GemsLink.gateway(relay, fetchOk == true && relay != null),
            auth = auth,
            authCause = authCause,
            lastPcAt = if (source == GemsJson.SOURCE_GATEWAY) nowIso.takeIf { fetchOk == true } else pcAt,
            lastRelayAt = relay?.updatedAt,
            lastReadOkAt = lastOkIso,
            lastControl = lastControl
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

        val ok = errors.isEmpty()
        val now = System.currentTimeMillis()
        val lastOk = if (ok) now else (snapshot?.lastOkMillis ?: Prefs.gemsLastOkAt(ctx).takeIf { it > 0L })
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
            atMillis = now,
            fetchOk = ok,
            fetchError = errors.firstOrNull(),
            lastOkMillis = lastOk,
            link = linkOf(ctx, GemsJson.SOURCE_GATEWAY, null, ok, errors.firstOrNull(), lastOk, freshOverride = ok)
        )
    }

    private fun empty(
        ctx: Context,
        reason: String,
        fetchOk: Boolean = false,
        fetchError: String? = reason,
        lastOkMillis: Long? = null
    ): Snapshot = Snapshot(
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
        atMillis = System.currentTimeMillis(),
        fetchOk = fetchOk,
        fetchError = fetchError,
        lastOkMillis = lastOkMillis,
        link = linkOf(ctx, GemsJson.sourceOf(Prefs.gemsSource(ctx)), null, fetchOk, fetchError, lastOkMillis, freshOverride = false)
    )

    // ------------------------------------------------------------ 그리기

    /**
     * 화면 전체 — **어떤 구역이 터져도 앱은 살아 있게** 구역마다 방어막을 두른다(v4.7.2).
     *
     * v4.7.1 은 [renderOverview] 의 호기 줄에서 색 값(ColorInt)을 색 리소스 ID 자리로 넘겨
     * `Resources$NotFoundException: Resource ID #0xff64748b` 로 GEMS 탭에 들어서자마자
     * 프로세스가 죽었다. 원인은 고쳤고, 다시는 같은 일로 앱 전체가 죽지 않도록
     * 메뉴·머리·본문·꼬리말을 따로 감싸 실패한 구역만 사유 카드로 남긴다.
     */
    fun render(activity: Activity) {
        lastActivity = activity
        val box = body ?: return
        val view = statusView ?: return
        try {
            box.removeAllViews()
        } catch (t: Throwable) {
            CrashCatcher.note(activity, "GEMS 화면 비우기", t)
        }
        // 메뉴 막대가 터져도 아래 카드는 그린다.
        guard(activity, "GEMS 메뉴") { renderNav(activity) }
        guard(activity, "실거래 스위치") { updateLiveControl(activity) }
        markets.detach()
        sentiment.detach()
        val desk=deskData ?: GemsDeskData(snapshot?.relay, snapshot?.link ?: GemsLink.Info.UNKNOWN)
        val workspace=GemsHome(activity,box,desk,{menu=it;render(activity)},{render(activity)},diagUi)
        val scan=GemsScanUi(activity,box,desk,scanState){render(activity)}
        // v4.8.4 — 홈에서는 「시장 한눈에」를 맨 위에 둔다. 시세가 늦게 와도 이 카드만 다시 그리고
        //           (host 컨테이너) 아래 운용 현황 카드는 그대로 남는다.
        if (menu == MENU_SYSTEM && box.isShown) {
            // v5.0.12 — GEMS 탭 맨 위에 시장 심리·타이밍 대시보드(공포·탐욕 · 타이밍 · 지표 · 뉴스 · 관심종목).
            // 아래 「시장 한눈에」·원격 상태·운용 현황 카드는 그대로 유지한다.
            guard(activity, "시장 심리") { sentiment.mount(activity, box) }
            guard(activity, "시장 한눈에") {
                markets.mount(activity, box, true) {
                    menu = MENU_MARKET
                    render(activity)
                }
            }
        }
        guard(activity,"GEMS 대시보드"){
            when(menu){
                MENU_SYSTEM -> if(snapshot?.relay!=null){
                    // v5.0.5 — 운영 현황에서 8개 구성을 한눈에 누를 수 있는 바로가기.
                    guard(activity,"GEMS 메뉴 8개"){workspace.quickMenu(MAIN_MENU_KEYS.map{it to labelOf(it)}){key->menu=key;render(activity)}}
                    // v4.9.4 — GEMS 탭 맨 위에 실거래·다음 자동 시작·PC 연결·원격 제어·마지막 갱신·매수 차단 사유 요약
                    guard(activity,"원격 상태"){workspace.remoteSummary()}
                    // v5.0.5 — 오늘 심사 요약(rule_diagnostics) 바로 아래에
                    guard(activity,"오늘 심사 현황"){workspace.diagBrief()}
                    // v4.8.5 D안 — 히어로 아래에 최종 압축 후보(도넛 게이지·3인 바)와 검색기 포착 카드
                    guard(activity,"최종 압축 후보"){workspace.homeCandidates()}
                    guard(activity,"검색기 포착"){workspace.homeCapture()}
                    workspace.overview();guard(activity,"검색 단계"){scan.funnel()}
                } else workspace.search()
                MENU_PROGRESS -> if(snapshot?.relay!=null) workspace.progressScreen() else workspace.search()
                MENU_READINESS -> if(snapshot?.relay!=null) workspace.readiness() else workspace.search()
                MENU_SEARCH -> {
                    workspace.search()
                    if (snapshot?.relay != null) {
                        workspace.searchHub { key -> menu = key; render(activity) }
                    } else if (snapshot != null) {
                        // PC 게이트웨이 직접일 때는 예전 장중 검색 화면을 그대로 쓴다.
                        renderIntraday(activity, snapshot!!)
                    }
                }
                MENU_MARKET -> workspace.search()
                MENU_INTRADAY -> {
                    workspace.search()
                    // v4.8.4 — 장중 후보(승격 후보) 요약을 먼저, 긴 실시간 목록은 그 아래에 접어 둔다.
                    if (snapshot != null) {
                        guard(activity, "장중 후보") { renderIntraday(activity, snapshot!!) }
                        guard(activity, "장중 실시간") { scan.live() }
                    }
                }
                MENU_CANDIDATES -> {workspace.search();if(snapshot!=null)guard(activity,"종가 전체 결과"){scan.closing()}}
                MENU_HISTORY -> {workspace.search();if(snapshot!=null)guard(activity,"검색 이력"){scan.session()}}
                MENU_PERFORMANCE -> workspace.scores()
                MENU_ACCOUNT -> {workspace.search();workspace.portfolio()}
                MENU_JOURNAL -> workspace.journal()
                MENU_NEWS -> if(snapshot?.relay!=null)workspace.news()
            }
        }
        if (menu == MENU_MARKET) {
            guard(activity, "시장 차트") {
                markets.mount(activity, box, false) {
                    menu = MENU_MARKET
                    render(activity)
                }
            }
            guard(activity,"시장 동향"){GemsBreadth(activity).mount(box)}
            view.text = "네이버페이 증권 · Yahoo Finance  |  지연 가능"
            view.setTextColor(color(activity, R.color.text_dim))
            return
        }
        val data = snapshot
        if (data == null) {
            guard(activity, "GEMS 첫 화면") {
                view.text = "○ 연결 확인 중 · 최신 -- · 실거래 --"
                view.setTextColor(color(activity, R.color.text_dim))
                box.addView(note(activity, "현황판을 읽어 옵니다. 첫 연결은 몇 초 걸릴 수 있습니다."))
                box.addView(settingsCard(activity))
            }
            return
        }
        guard(activity, "GEMS 상태줄") {
            view.text = statusText(data)
            view.setTextColor(color(activity, if (data.errors.isNotEmpty()) R.color.danger else R.color.text_dim))
            if (data.errors.isNotEmpty()) box.addView(note(activity, data.errors.take(3).joinToString("\n")))
        }

        when (menu) {
            MENU_CANDIDATES -> guard(activity, "종가 검색") { renderCandidates(activity, data) }
            // 오라클 중계면 검색 이력 화면(회차·누적·뉴스·AI 판단)이 같은 회차 기록을 이미 보여 준다 —
            // 같은 줄을 두 번 그리지 않도록 예전 카드는 PC 게이트웨이 직접일 때만 쓴다.
            MENU_HISTORY -> if (data.relay == null) guard(activity, "검색 기록") { renderSearchHistory(activity, data) }
            MENU_PROGRESS, MENU_READINESS, MENU_SEARCH -> Unit
            MENU_JOURNAL -> guard(activity, "매매일지") { renderJournal(activity, data) }
            MENU_PERFORMANCE -> guard(activity, "수익률 분석") { renderPerformance(activity, data) }
            MENU_SEARCHERS -> guard(activity, "검색기 관리") { renderSearchers(activity, data) }
            MENU_ACCOUNT -> guard(activity, "계좌·체결") { renderAccount(activity, data) }
            MENU_CONNECTIONS -> guard(activity, "연결 상태") { renderConnections(activity, data) }
            MENU_NEWS -> if(data.relay==null) guard(activity, "뉴스·공시") { renderNews(activity, data) }
            MENU_SETTINGS -> guard(activity, "운용 설정") { renderSettings(activity, data) }
            else -> guard(activity, "운용 현황") { renderOverview(activity, data) }
        }
        guard(activity, "GEMS 꼬리말") { box.addView(footer(activity, data)) }
    }

    // ------------------------------------------------------------ 방어막 (v4.7.2)

    /**
     * 화면 한 구역을 감싼다 — 여기서 무엇이 터져도(데이터·UI·리소스) 앱은 죽지 않고
     * 그 구역 자리에 사유 카드가 남는다.
     */
    private fun guard(activity: Activity, where: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            failureCard(activity, where, t)
        }
    }

    /**
     * 실패 사유 카드 — 예외 클래스와 메시지를 화면에 남긴다.
     *
     * 카드 자체가 또 터지면(리소스 조회·뷰 생성 예외) 배경도 리소스도 쓰지 않고 글자만
     * 붙인다. 방어막이 방어막 때문에 죽으면 뜻이 없기 때문이다.
     */
    private fun failureCard(activity: Activity?, where: String, t: Throwable) {
        val ctx = activity ?: appCtx
        if (ctx != null) {
            try {
                CrashCatcher.note(ctx, "GEMS $where", t)
            } catch (ignored: Throwable) {
                // 기록조차 실패하면 남길 곳이 없다 — 그래도 앱은 계속 쓴다.
            }
        }
        val box = body ?: return
        val text = "⚠ " + where + " 를 그리지 못했습니다\n" +
            t.javaClass.simpleName + (t.message?.take(300)?.let { ": " + it } ?: "") +
            "\n앱은 계속 쓸 수 있습니다 · ↻ 로 다시 시도해 주세요."
        val act = activity ?: return
        try {
            val card = card(act)
            card.addView(TextView(act).apply {
                this.text = text
                textSize = 11.5f
                setTextColor(0xFFB91C1C.toInt())
                setTextIsSelectable(true)
            })
            box.addView(card)
        } catch (inner: Throwable) {
            try {
                box.addView(
                    TextView(act).apply {
                        this.text = text
                        textSize = 11.5f
                        setTextColor(0xFFB91C1C.toInt())
                    }
                )
            } catch (ignored: Throwable) {
                // 화면에 붙일 수 없으면 위의 기록만 남긴다.
            }
        }
    }

    /** 백그라운드에서 UI 로 넘어오는 길 — 화면이 닫혔는지 보고, 예외는 사유 카드로. */
    private fun onUi(activity: Activity, where: String, block: () -> Unit) {
        try {
            if (activity.isFinishing || activity.isDestroyed) return
            activity.runOnUiThread {
                try {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    block()
                } catch (t: Throwable) {
                    failureCard(activity, where, t)
                }
            }
        } catch (t: Throwable) {
            val ctx = activity.applicationContext
            CrashCatcher.note(ctx, "GEMS $where 요청", t)
        }
    }

    /**
     * 메뉴 탐색 (v5.0.5) — 대분류 두 탭(`운영` / `관리`), 아래에 그 묶음의 하위 메뉴를 가로로 넘긴다.
     * `운영` 묶음이 모바일 8개 구성(운영 현황·매수 진행·자료 준비 현황·종목 검색·보유 종목·매매일지·수익률·뉴스·공시)이다.
     */
    private val groups5 = linkedMapOf(
        "운영" to MAIN_MENU_KEYS,
        "관리" to listOf(MENU_INTRADAY, MENU_CANDIDATES, MENU_HISTORY, MENU_MARKET, MENU_SEARCHERS, MENU_CONNECTIONS, MENU_SETTINGS)
    )
    private val ticker=object:Runnable{
        override fun run(){
            val a=lastActivity ?: return
            val container=body ?: return
            if(!container.isAttachedToWindow || a.isFinishing || a.isDestroyed)return
            // v4.9.4 — 연결 장애(오라클·PC 자료 끊김) 중에는 지금 메뉴와 무관하게 상태 조회만 자동 재시도한다.
            val retry = snapshot?.let { s -> s.relay != null && (!s.fetchOk || s.stale || s.link.oracleDown || s.link.data.conn == GemsLink.Conn.DISCONNECTED) } == true
            if(container.isShown && a.hasWindowFocus() && a.currentFocus !is android.widget.EditText && (retry || menu in listOf(MENU_SYSTEM,MENU_PROGRESS,MENU_READINESS,MENU_SEARCH,MENU_INTRADAY,MENU_CANDIDATES,MENU_ACCOUNT,MENU_CONNECTIONS,MENU_JOURNAL)) && !loading)refresh(a)
            container.postDelayed(this,15000)
        }
    }
    private fun renderNav(activity: Activity) {
        val current = groups5.entries.firstOrNull{menu in it.value}?.key ?: "운영"
        body?.removeCallbacks(ticker)
        body?.postDelayed(ticker,15000)
        groupRow?.let { row ->
            row.removeAllViews()
            for (group in groups5.keys) {
                val on = group == current
                val tab = TextView(activity).apply {
                    text = group
                    textSize = 13.5f
                    gravity = Gravity.CENTER
                    setTypeface(typeface, Typeface.BOLD)
                    // v4.8.5 D안 — 고른 탭은 다크 네이비 알약, 나머지는 투명 바탕 회색 글씨
                    setTextColor(if (on) 0xFFFFFFFF.toInt() else GemsD.SUB)
                    background = GradientDrawable().apply {
                        cornerRadius = dp(activity, 16).toFloat()
                        setColor(if (on) GemsD.NAVY else 0x00000000)
                    }
                    elevation = if (on) dp(activity, 2).toFloat() else 0f
                    isClickable = true
                    minHeight = dp(activity, 36)
                    setPadding(0, dp(activity, 7), 0, dp(activity, 7))
                    setOnClickListener {
                        val first = groups5[group]?.firstOrNull()
                        if (first != null && current != group) {
                            menu = first
                            render(activity)
                        }
                    }
                }
                val params = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                params.marginEnd = dp(activity, 4)
                row.addView(tab, params)
            }
        }
        val chips = navRow ?: return
        chips.removeAllViews()
        for (item in groups5[current].orEmpty().mapNotNull{ key-> ITEMS.find{it.key==key} ?: if(key==MENU_SETTINGS) Item(key,"운용 설정","",current,"") else null }) {
            val on = item.key == menu
            val chip = TextView(activity).apply {
                text = item.label
                textSize = 12.5f
                gravity = Gravity.CENTER
                setTypeface(typeface, if (on) Typeface.BOLD else Typeface.NORMAL)
                // v4.8.5 D안 — 하위 메뉴도 다크 네이비 / 순백 테두리 알약
                setTextColor(if (on) 0xFFFFFFFF.toInt() else GemsD.SUB)
                background = GradientDrawable().apply {
                    cornerRadius = dp(activity, 16).toFloat()
                    setColor(if (on) GemsD.NAVY else GemsD.CARD)
                    if (!on) setStroke(dp(activity, 1), GemsD.BORDER)
                }
                minHeight = dp(activity, 36)
                setPadding(dp(activity, 14), dp(activity, 7), dp(activity, 14), dp(activity, 7))
                isClickable = true
                setOnClickListener {
                    if (menu != item.key) {
                        menu = item.key
                        render(activity)
                        if (item.key != MENU_MARKET && snapshot == null) refresh(activity)
                    }
                }
            }
            val params = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            params.marginEnd = dp(activity, 6)
            chips.addView(chip, params)
        }
    }

    // ------------------------------------------------------------ 1. 운용 현황

    private fun renderOverview(activity: Activity, data: Snapshot) {
        val box = body ?: return
        val overview = data.overview
        if (data.notUploaded(MENU_SYSTEM) || (overview == null && data.source == GemsJson.SOURCE_RELAY && data.missing(MENU_SYSTEM))) {
            box.addView(waiting(activity, MENU_SYSTEM, "system"))
            return
        }

        val live = overview?.live?.takeIf{data.relay==null || GemsDeskData(data.relay).fresh}
        val card = card(activity)
        card.addView(
            titleRow(
                activity,
                "실거래 " + runState(data).label,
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
                    titleRowColor(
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

    // ------------------------------------------------------------ 2. 장중 검색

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
        head.addView(note(activity, "카드를 누르면 3인 근거·매매 계획이 열립니다"))
        box.addView(head)

        val cards = ArrayList<View>()
        for (row in intraday.items.take(40)) {
            cards.add(stockCard(activity, data, stockOf(row)))
        }
        // v4.8.4 — 40장짜리 종목 카드는 기본 접힘. 단추 하나로 접고 편다(요약 줄은 늘 보인다).
        val rows = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (intradayOpen) View.VISIBLE else View.GONE
        }
        val toggle = TextView(activity).apply {
            text = GemsScanList.toggleLabel(intradayOpen, intraday.items.size, "장중 후보 목록")
            textSize = 13f
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(if (intradayOpen) 0xFFFFFFFF.toInt() else GemsD.PURPLE)
            background = GradientDrawable().apply {
                cornerRadius = dp(activity, 18).toFloat()
                setColor(if (intradayOpen) GemsD.NAVY else GemsD.PURPLE_LIGHT)
            }
            minHeight = dp(activity, 44)
            isClickable = true
            setPadding(dp(activity, 10), dp(activity, 8), dp(activity, 10), dp(activity, 8))
        }
        toggle.setOnClickListener {
            intradayOpen = !intradayOpen
            rows.visibility = if (intradayOpen) View.VISIBLE else View.GONE
            toggle.text = GemsScanList.toggleLabel(intradayOpen, intraday.items.size, "장중 후보 목록")
            toggle.setTextColor(if (intradayOpen) 0xFFFFFFFF.toInt() else GemsD.PURPLE)
            toggle.background = GradientDrawable().apply {
                cornerRadius = dp(activity, 18).toFloat()
                setColor(if (intradayOpen) GemsD.NAVY else GemsD.PURPLE_LIGHT)
            }
        }
        box.addView(toggle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(activity, 6)
        })
        box.addView(rows)
        addStockCards(activity, cards, rows)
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
        active = null,
        price = row.price,
        changePct = row.changePct,
        tradeValue = row.tradeValue,
        rankScore = row.rankScore,
        state = row.status,
        mode = row.mode ?: "장중",
        models = row.models
    )

    // ------------------------------------------------------------ 3. 종가 검색

    private fun renderCandidates(activity: Activity, data: Snapshot) {
        val box = body ?: return
        if (data.notUploaded(MENU_CANDIDATES) || (data.candidates == null && data.source == GemsJson.SOURCE_RELAY && data.missing(MENU_CANDIDATES))) {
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
        // v4.8.4 — 후보 종목 카드 20장은 기본 접힘.
        val candidateRows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        if (foldButton(activity, candidateRows, "candidates", candidates.items.size, "후보 목록")) {
            val cards = ArrayList<View>()
            for (candidate in candidates.items.take(20)) {
                cards.add(stockCard(activity, data, stockOf(candidate)))
            }
            addStockCards(activity, cards, candidateRows)
        }
        box.addView(candidateRows)
        if (candidates.items.size > 20) {
            box.addView(note(activity, "위 20개만 보여 줍니다 · 전체 " + candidates.items.size + "개"))
        }
    }

    // ------------------------------------------------------------ 4. 검색 기록

    private fun renderSearchHistory(activity: Activity, data: Snapshot) {
        val box = body ?: return
        if (data.notUploaded(MENU_HISTORY) || (data.source == GemsJson.SOURCE_RELAY && data.searchHistory == null && data.missing(MENU_HISTORY))) {
            box.addView(waiting(activity, MENU_HISTORY, "search_history"))
            return
        }
        if (data.source == GemsJson.SOURCE_GATEWAY) {
            box.addView(gatewayOnly(activity, MENU_HISTORY))
            return
        }
        val history = data.searchHistory
        if (history == null) {
            box.addView(waiting(activity, MENU_HISTORY, "search_history"))
            return
        }
        val card = card(activity)
        card.addView(titleRow(activity, "기록 " + history.items.size + "줄 · " + history.status, R.color.text))
        if (history.items.isEmpty()) card.addView(note(activity, "검색 기록이 없습니다 · 상태 " + history.status))
        // v4.8.4 — 긴 기록 목록은 기본 접힘.
        if (!foldButton(activity, card, "history", history.items.size, "기록 목록")) {
            box.addView(card)
            return
        }
        for (row in history.items.take(60)) {
            val head = ArrayList<String>()
            (GemsJson.clock(row.at) ?: row.day ?: "--").let { head.add(it) }
            row.searcher?.let { head.add(it) }
            row.kind?.let { head.add(kindKo(it)) }
            card.addView(titleRow(activity, head.joinToString(" · "), R.color.text))
            val detail = ArrayList<String>()
            row.count?.let { detail.add("검색 " + GemsJson.group(it) + "건") }
            (row.qualified ?: row.result)?.let { detail.add("적격 " + it) }
            row.name?.let { detail.add(it) }
            row.symbol?.let { detail.add(it) }
            if (detail.isNotEmpty()) card.addView(note(activity, detail.joinToString(" · ")))
            row.reason?.let { card.addView(note(activity, it)) }
        }
        card.addView(note(activity, "상태 " + history.status + reasons(history.reasons)))
        box.addView(card)
    }

    // ------------------------------------------------------------ 5. 매매일지

    private fun renderJournal(activity: Activity, data: Snapshot) {
        val box = body ?: return
        if (data.notUploaded(MENU_JOURNAL)) {
            box.addView(waiting(activity, MENU_JOURNAL, "journal"))
            return
        }
        val journal = data.journal
        if (data.source == GemsJson.SOURCE_GATEWAY || journal == null) {
            if (data.source == GemsJson.SOURCE_RELAY) {
                box.addView(waiting(activity, MENU_JOURNAL, "journal"))
            } else {
                box.addView(gatewayOnly(activity, MENU_JOURNAL))
            }
            return
        }
        val card = card(activity)
        card.addView(titleRow(activity, "매매일지 " + journal.items.size + "건 · " + journal.status, R.color.text))
        if (journal.items.isEmpty()) card.addView(note(activity, "주문·체결 기록이 아직 없습니다 · 상태 " + journal.status))
        card.addView(note(activity, "주문 누적 체결량(filled)과 개별 체결을 더해 합산하지 않습니다 · 비용 미정산은 미확정으로 적습니다."))
        // v4.8.4 — 매매일지도 기본 접힘.
        if (!foldButton(activity, card, "journal-legacy", journal.items.size, "일지 목록")) {
            box.addView(card)
            return
        }
        for (row in journal.items.take(60)) {
            card.addView(
                titleRow(
                    activity,
                    (GemsJson.clock(row.at) ?: row.at ?: "--") + " · " + (row.venue ?: "거래소 --") + " · " + sideKo(row.side) + " " + (row.name ?: row.symbol ?: "--"),
                    R.color.text
                )
            )
            card.addView(
                line(
                    activity,
                    "체결 · 주문 · 단가",
                    GemsJson.qty(row.filled) + " / " + GemsJson.qty(row.quantity) + " · " + GemsJson.won(row.price)
                )
            )
            row.progress?.let { card.addView(note(activity, it)) }
            row.settled?.let { card.addView(line(activity, "정산", it, if (it.contains("대기") || it.contains("미배분")) "WARN" else "OK")) }
            if (row.basis != null) {
                val rate = row.pnl?.let { p -> row.basis?.takeIf { b -> b > 0 }?.let { b -> p * 100.0 / b } }
                card.addView(line(activity, "매도 원가 · 순손익", GemsJson.won(row.basis) + " · " + GemsJson.signedWon(row.pnl) +
                    (rate?.let { "  (" + String.format(java.util.Locale.US, "%.2f", it) + "%)" } ?: ""), pnlTone(row.pnl)))
            } else {
                card.addView(line(activity, "실현손익", GemsJson.signedWon(row.pnl), pnlTone(row.pnl)))
            }
            if (row.searchers.isNotEmpty()) card.addView(note(activity, "포착 근거 " + row.searchers.joinToString(" · ")))
            row.note?.let { card.addView(note(activity, it)) }
        }
        card.addView(note(activity, "상태 " + journal.status + reasons(journal.reasons)))
        box.addView(card)
    }

    // ------------------------------------------------------------ 6. 수익률 분석

    private fun renderPerformance(activity: Activity, data: Snapshot) {
        val box = body ?: return
        if (data.notUploaded(MENU_PERFORMANCE)) {
            box.addView(waiting(activity, MENU_PERFORMANCE, "performance"))
            return
        }
        val performance = data.performance
        if (data.source == GemsJson.SOURCE_GATEWAY || performance == null) {
            if (data.source == GemsJson.SOURCE_RELAY) {
                box.addView(waiting(activity, MENU_PERFORMANCE, "performance"))
            } else {
                box.addView(gatewayOnly(activity, MENU_PERFORMANCE))
            }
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

        MarketUi(activity).profits(box, performance.items)
        box.addView(section(activity, "기간별", "최근 순"))
        val rowsCard = card(activity)
        if (performance.items.isEmpty()) {
            rowsCard.addView(note(activity, "기간별 기록이 없습니다 · 상태 " + performance.status))
        }
        // v4.8.4 — 기간별 목록은 기본 접힘.
        if (!foldButton(activity, rowsCard, "performance", performance.items.size, "기간별 목록")) {
            box.addView(rowsCard)
            return
        }
        for (row in performance.items.take(40)) {
            rowsCard.addView(line(activity, row.label, metricText(row), metricTone(row)))
        }
        rowsCard.addView(note(activity, "상태 " + performance.status + reasons(performance.reasons)))
        box.addView(rowsCard)
    }

    // ------------------------------------------------------------ 7. 검색기 관리

    private fun renderSearchers(activity: Activity, data: Snapshot) {
        val box = body ?: return
        if (data.notUploaded(MENU_SEARCHERS)) {
            box.addView(waiting(activity, MENU_SEARCHERS, "searchers"))
            return
        }
        val searchers = data.searchers
        if (data.source == GemsJson.SOURCE_GATEWAY || searchers == null) {
            if (data.source == GemsJson.SOURCE_RELAY) {
                box.addView(waiting(activity, MENU_SEARCHERS, "searchers"))
            } else {
                box.addView(gatewayOnly(activity, MENU_SEARCHERS))
            }
            return
        }
        val card = card(activity)
        if (searchers.items.isEmpty()) {
            card.addView(note(activity, "검색기 목록을 받지 못했습니다 · 상태 " + searchers.status))
        }
        // v4.8.4 — 검색기 목록은 기본 접힘.
        if (!foldButton(activity, card, "searchers", searchers.items.size, "검색기 목록")) {
            card.addView(note(activity, "상태 " + searchers.status + reasons(searchers.reasons)))
            box.addView(card)
            return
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
            row.lastRun?.let { at -> card.addView(note(activity, "마지막 실행 " + (GemsJson.clock(at) ?: at))) }
            row.note?.let { card.addView(note(activity, it)) }
        }
        card.addView(note(activity, "상태 " + searchers.status + reasons(searchers.reasons)))
        card.addView(note(activity, "검색기를 켜고 끄는 일은 PC 화면에서 합니다 — 이 앱은 보기만 합니다."))
        box.addView(card)
    }

    // ------------------------------------------------------------ 8. 계좌·체결

    private fun renderAccount(activity: Activity, data: Snapshot) {
        val box = body ?: return
        if (data.notUploaded(MENU_ACCOUNT)) {
            box.addView(waiting(activity, MENU_ACCOUNT, "account"))
            return
        }
        // v4.9.0 — 자금은 `system.capital` 의 실제 운용자금·상한·예약금·평가자산과 계좌 대조 상태를 함께 본다.
        box.addView(section(activity, "자금", "초기 운용 상한은 계좌 잔액이 아닙니다"))
        box.addView(opsFundingCard(activity, data))
        box.addView(fundingCard(activity, data.funding))
        if (data.accountAlias != null || data.reconciled != null) {
            val row = card(activity)
            data.accountAlias?.let { row.addView(line(activity, "계좌", it)) }
            data.reconciled?.let {
                row.addView(line(activity, "원장 대사", reconciledKo(it), GemsJson.tone(it)))
            }
            box.addView(row)
        }
        box.addView(section(activity, "보유 포지션", "GEMS R3 포지션 기준"))
        box.addView(positionsCard(activity, data.positions))
        box.addView(section(activity, "주문 · 체결", "R3 원장 우선, 옛 기록은 중복 없이"))
        box.addView(ledgerCard(activity, data))
    }

    // ------------------------------------------------------------ 9. 연결 상태

    private fun connTone(conn: GemsLink.Conn): String = when (conn) {
        GemsLink.Conn.CONNECTED -> "OK"
        GemsLink.Conn.DISCONNECTED -> "BAD"
        GemsLink.Conn.UNKNOWN -> "MUTED"
    }

    private fun renderConnections(activity: Activity, data: Snapshot) {
        val box = body ?: return
        val link = data.link
        val direct = data.source == GemsJson.SOURCE_GATEWAY
        box.addView(section(activity, "원격 연결 상태", "자료 조회 연결과 실거래 제어 연결을 따로 봅니다"))
        val remoteCard = card(activity)
        remoteCard.addView(titleRow(activity, "자료 조회 연결", R.color.text))
        val oracle = link.oracle
        remoteCard.addView(
            line(activity, if (direct) "PC 게이트웨이(직접)" else "오라클 서버",
                oracle.label + (oracle.cause?.let { " · $it" } ?: ""), connTone(oracle.conn))
        )
        remoteCard.addView(line(activity, "마지막 정상 연결", oracle.lastOkAt?.clockLabel() ?: "--"))
        val dataLink = link.data
        remoteCard.addView(
            line(activity, "집 PC 자료 연결",
                dataLink.label + (dataLink.cause?.let { " · $it" } ?: ""), connTone(dataLink.conn))
        )
        remoteCard.addView(line(activity, "PC 자료 시각", link.lastPcAt?.clockLabel() ?: "--"))
        remoteCard.addView(line(activity, "오라클 마지막 수신", link.lastRelayAt?.clockLabel() ?: "--"))
        remoteCard.addView(line(activity, "앱 마지막 확인", link.lastReadOkAt?.clockLabel() ?: "--"))
        remoteCard.addView(titleRow(activity, "실거래 제어 연결", R.color.text))
        val gateway = link.gateway
        remoteCard.addView(
            line(activity, "집 PC 원격 제어 게이트웨이",
                gateway.label + (gateway.cause?.let { " · $it" } ?: ""), connTone(gateway.conn))
        )
        gateway.checkedAt?.let { remoteCard.addView(line(activity, "게이트웨이 확인 시각", it.clockLabel() ?: it)) }
        remoteCard.addView(line(activity, "게이트웨이 마지막 정상", gateway.lastOkAt?.clockLabel() ?: "--"))
        gateway.authOk?.let {
            remoteCard.addView(line(activity, "중계→PC 인증", if (it) "확인됨" else "거절됨", if (it) "OK" else "BAD"))
        }
        remoteCard.addView(
            line(activity, "원격 제어 인증",
                link.auth.label + (link.authCause?.let { " · $it" } ?: ""),
                if (link.auth == GemsLink.Auth.READY) "OK" else "WARN")
        )
        link.lastControl?.let { last ->
            val at = java.time.Instant.ofEpochMilli(last.at).atZone(seoul)
                .format(java.time.format.DateTimeFormatter.ofPattern("MM.dd HH:mm:ss"))
            remoteCard.addView(
                line(activity, "마지막 제어 요청", at + " · " + last.message, if (last.ok) "OK" else "WARN")
            )
        }
        remoteCard.addView(
            note(
                activity,
                "자료 조회 연결과 실거래 제어 연결은 다른 길입니다. PC 자료가 잠시 오지 않아도 실거래가 꺼진 것은 아닙니다." +
                    " 중계가 보내지 않은 연결 상태는 지어내지 않고 미확인으로 둡니다."
            )
        )
        box.addView(remoteCard)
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
            if (foldButton(activity, menuCard, "relay-menu", ITEMS.size, "받은 메뉴")) {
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
            }
            box.addView(menuCard)
        }

        val connections = data.connections
        box.addView(section(activity, "PC 가 알려 준 연결", "증권사 · 자료원"))
        val connectionCard = card(activity)
        if (data.source == GemsJson.SOURCE_GATEWAY) {
            connectionCard.addView(note(activity, "연결 목록은 오라클 중계에서 옵니다 · 지금은 PC 게이트웨이를 직접 읽습니다"))
        } else if (connections == null) {
            connectionCard.addView(note(activity, if (data.missing(MENU_CONNECTIONS)) "아직 오지 않았습니다 · --" else "연결 목록을 받지 못했습니다 · --"))
        } else if (connections.items.isEmpty()) {
            connectionCard.addView(note(activity, "연결 목록이 비어 있습니다 · 상태 " + connections.status))
        } else if (foldButton(activity, connectionCard, "connections", connections.items.size, "연결 목록")) {
            for (row in connections.items) {
                connectionCard.addView(
                    line(
                        activity,
                        (row.group?.let { "[$it] " } ?: "") + row.name +
                            (GemsJson.clock(row.at)?.let { " · $it" } ?: ""),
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

    // ------------------------------------------------------------ 10. 뉴스·공시

    private fun renderNews(activity: Activity, data: Snapshot) {
        val box = body ?: return
        if (data.notUploaded(MENU_NEWS)) {
            box.addView(waiting(activity, MENU_NEWS, "news"))
            return
        }
        box.addView(section(activity, "뉴스", "6호 뉴스 단독 · 최근 12건"))
        box.addView(newsCard(activity, data.news))
    }

    // ------------------------------------------------------------ 아래: 운용 설정

    private fun renderSettings(activity: Activity, data: Snapshot) {
        val box = body ?: return
        with(GemsDeskUi(activity)){
            box.action("운용 알림 · 시간별 요약 설정"){DeskAlerts.choose(activity)}
            box.txt("감시 시작 후 오라클을 30초 간격으로 조회합니다. 데이터와 배터리를 사용하며 Android에서 감시를 중지할 수 있습니다.",12,sub)
            box.action("PC 리모컨 열기  ·  긴급정지 및 설정",true){GemsRemote(activity).start()}
        }
        box.addView(section(activity, "실거래 제어", "켜기·끄기는 전용 토큰 GEMS_CONTROL_TOKEN 으로만 요청합니다"))
        val controlCard = card(activity)
        val savedControl = Prefs.gemsControlToken(activity)
        val controlOk = GemsControl.controlToken(
            savedControl, Prefs.gemsRelayToken(activity), Prefs.gemsSingleReviewToken(activity), Prefs.gemsToken(activity)
        ) != null
        controlCard.addView(
            line(
                activity,
                "제어 토큰",
                when {
                    savedControl.isBlank() -> "없음"
                    !controlOk -> "저장됨 · 조회·분석 토큰과 같음"
                    else -> "저장됨"
                },
                if (controlOk) "OK" else "WARN"
            )
        )
        controlCard.addView(line(activity, "요청 길", GemsRelay.base(activity) + GemsControl.PATH))
        controlCard.addView(buttonRow(activity, listOf("제어 토큰 입력 · 변경" to { openControlTokenDialog(activity) })))
        controlCard.addView(note(activity, "실거래 켜기/끄기는 홈·매매 상단의 스위치에서 확인 다이얼로그를 거쳐 보냅니다. 조회·분석 토큰은 제어에 쓰지 않습니다."))
        box.addView(controlCard)
        box.addView(section(activity, "운용 설정", "주소·열쇠·넘길 방은 이 폰에만 저장합니다"))
        box.addView(settingsCard(activity))
        box.addView(
            note(
                activity,
                "오라클 중계는 현황 보관·전달만 하고, 실거래 켜기/끄기는 전용 제어 토큰(GEMS_CONTROL_TOKEN)으로만 요청합니다. 주문·출금 길은 없습니다."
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

    // ------------------------------------------------------------ 종목 카드

    /** 카드 하나에 필요한 값만 추린 것 — 장중 줄과 종가 후보가 같은 카드로 그려진다. */
    private class Stock(
        val symbol: String,
        val name: String?,
        val price: Long?,
        val changePct: String?,
        val searchers: List<String>,
        val state: String?,
        val mode: String?,
        val rankScore: Long?,
        val tradeValue: Long?,
        val at: String?,
        val models: Map<String, GemsJson.ModelScore>,
        val fairPrice: Long?,
        val stopPrice: Long?,
        val targetPrice: Long?,
        val lastCloses: List<Long>
    )

    private fun stockOf(row: GemsJson.IntradayRow): Stock = Stock(
        symbol = row.symbol,
        name = row.name,
        price = row.price,
        changePct = row.changePct,
        searchers = row.searchers,
        state = row.status,
        mode = row.mode ?: "장중",
        rankScore = row.rankScore,
        tradeValue = row.tradeValue,
        at = row.at,
        models = row.models,
        fairPrice = null,
        stopPrice = null,
        targetPrice = null,
        lastCloses = row.lastCloses
    )

    private fun stockOf(candidate: GemsJson.Candidate): Stock = Stock(
        symbol = candidate.symbol,
        name = candidate.name,
        price = candidate.price,
        changePct = candidate.changePct,
        searchers = candidate.searchers,
        state = candidate.state ?: candidate.signalStatus,
        mode = candidate.mode ?: candidate.period,
        rankScore = candidate.rankScore,
        tradeValue = candidate.tradeValue,
        at = candidate.observedAt,
        models = candidate.models,
        fairPrice = candidate.fairPrice,
        stopPrice = candidate.stopPrice,
        targetPrice = candidate.targetPrice,
        lastCloses = candidate.lastCloses
    )

    /**
     * 종목 한 장 — 종목명·코드·현재가·등락률·포착 검색기·3인 점수·최종 상태를 한눈에.
     * 카드를 누르면 3인 근거·매매 계획·`Gems 방에 묻기`가 아래로 열린다(접기/펼치기).
     */
    private fun stockCard(activity: Activity, data: Snapshot, stock: Stock): View {
        val consensus = GemsConsensus.merge(stock.symbol, stock.models, data.scores?.forSymbol(stock.symbol))
        val card = card(activity)
        card.isClickable = true

        // 1) 이름 · 코드 · 최종 상태
        val head = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val names = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        names.addView(TextView(activity).apply {
            text = stock.name ?: stock.symbol
            textSize = 17f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color(activity, R.color.text))
            setTextIsSelectable(true)
        })
        names.addView(TextView(activity).apply {
            text = listOfNotNull(stock.symbol, stock.mode?.let { kindKo(it) }).joinToString(" · ")
            textSize = 11.5f
            setTextColor(color(activity, R.color.text_dim))
        })
        head.addView(names)
        head.addView(stateBadge(activity, stock.state))
        card.addView(head)

        // 2) 현재가 · 등락률 (큼직하게)
        val priceRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(activity, 8), 0, 0)
        }
        priceRow.addView(TextView(activity).apply {
            text = GemsJson.won(stock.price)
            textSize = 21f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color(activity, R.color.text))
            setTextIsSelectable(true)
        })
        val pct = pctText(stock.changePct)
        priceRow.addView(TextView(activity).apply {
            text = "  " + pct
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(toneColor(activity, pctTone(stock.changePct)))
        })
        card.addView(priceRow)
        with(GemsDeskUi(activity)){card.link(stock.symbol,stock.name.orEmpty(),GemsDeskData(snapshot?.relay))}
        MarketUi(activity).closes(card, stock.lastCloses)

        // 3) 포착 검색기 · 거래대금 · 순위
        val meta = ArrayList<String>()
        if (stock.searchers.isNotEmpty()) meta.add("포착 " + stock.searchers.joinToString(" · "))
        stock.tradeValue?.let { meta.add("거래대금 " + wonShort(it)) }
        stock.rankScore?.let { meta.add("순위점수 " + it) }
        GemsJson.clock(stock.at)?.let { meta.add(it) }
        if (meta.isNotEmpty()) {
            card.addView(TextView(activity).apply {
                text = meta.joinToString("   ")
                textSize = 12f
                setTextColor(color(activity, R.color.text_dim))
                setPadding(0, dp(activity, 6), 0, 0)
            })
        }

        // 4) 3인 점수 배지 + 평균·n/3
        val scoreRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(activity, 10), 0, 0)
        }
        for (vote in consensus.votes) {
            scoreRow.addView(scoreBadge(activity, vote))
        }
        scoreRow.addView(TextView(activity).apply {
            text = consensus.countText()
            textSize = 12.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color(activity, if (consensus.decided == 3) R.color.primary else R.color.warn))
            setPadding(dp(activity, 6), 0, 0, 0)
        })
        card.addView(scoreRow)

        // 5) 펼치기 표시
        val toggle = TextView(activity).apply {
            text = "▾ 근거 · 매매 계획 · Gems 방에 묻기"
            textSize = 12f
            setTextColor(color(activity, R.color.primary))
            setPadding(0, dp(activity, 10), 0, 0)
        }
        card.addView(toggle)

        // 6) 펼친 내용
        val detail = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (expanded.contains(stock.symbol)) View.VISIBLE else View.GONE
            setPadding(0, dp(activity, 6), 0, 0)
        }
        detail.addView(divider(activity))
        for (vote in consensus.votes) {
            val head = ArrayList<String>()
            head.add(vote.member)
            if (vote.pending) {
                head.add("대기 (아직 받지 못함)")
            } else {
                vote.verdict?.let { head.add(GemsConsensus.verdictKo(it)) }
                head.add(GemsConsensus.scoreText(vote))
            }
            detail.addView(TextView(activity).apply {
                text = head.joinToString(" · ")
                textSize = 13f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(toneColor(activity, voteTone(vote)))
                setPadding(0, dp(activity, 8), 0, 0)
            })
            for (reason in vote.reasons.take(3)) {
                detail.addView(TextView(activity).apply {
                    text = "· " + reason
                    textSize = 12f
                    setTextColor(color(activity, R.color.text_dim))
                    setPadding(0, dp(activity, 2), 0, 0)
                    setTextIsSelectable(true)
                })
            }
            vote.note?.let {
                detail.addView(TextView(activity).apply {
                    text = "· " + it
                    textSize = 12f
                    setTextColor(color(activity, R.color.text_dim))
                })
            }
        }
        detail.addView(TextView(activity).apply {
            text = "매매 계획"
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color(activity, R.color.text))
            setPadding(0, dp(activity, 12), 0, dp(activity, 2))
        })
        val plan = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for ((label, value) in listOf(
            "적정가" to stock.fairPrice,
            "손절" to stock.stopPrice,
            "목표가" to stock.targetPrice
        )) {
            val tile = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(activity, 10), dp(activity, 8), dp(activity, 10), dp(activity, 8))
                background = ContextCompat.getDrawable(activity, R.drawable.bg_card)
            }
            tile.addView(TextView(activity).apply {
                text = label
                textSize = 11f
                setTextColor(color(activity, R.color.text_dim))
            })
            tile.addView(TextView(activity).apply {
                text = GemsJson.won(value)
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(color(activity, if (value == null) R.color.text_dim else R.color.text))
                setTextIsSelectable(true)
            })
            val params = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            params.marginEnd = dp(activity, 6)
            plan.addView(tile, params)
        }
        detail.addView(plan)
        if (stock.fairPrice == null && stock.stopPrice == null && stock.targetPrice == null) {
            detail.addView(TextView(activity).apply {
                text = "서버가 매매 계획(적정가·손절·목표가)을 싣지 않았습니다 · --"
                textSize = 11.5f
                setTextColor(color(activity, R.color.text_dim))
                setPadding(0, dp(activity, 4), 0, 0)
            })
        }
        detail.addView(
            buttonRow(
                activity,
                listOf(
                    "Gems 방에 묻기" to { handoff(stock.symbol, stock.name, stock.searchers, stock.mode, consensus) },
                    "3인 합의 자세히" to { openConsensus(activity, stock, consensus) }
                )
            )
        )
        card.addView(detail)

        card.setOnClickListener {
            val open = detail.visibility == View.VISIBLE
            detail.visibility = if (open) View.GONE else View.VISIBLE
            toggle.text = if (open) "▾ 근거 · 매매 계획 · Gems 방에 묻기" else "▴ 접기"
            if (open) expanded.remove(stock.symbol) else expanded.add(stock.symbol)
        }
        return card
    }

    /** 좁은 폰/접힌 폴드는 1열, 펼친 폴드(600dp~)는 2열. */
    private fun addStockCards(activity: Activity, cards: List<View>, into: LinearLayout? = null) {
        val box = into ?: body ?: return
        val columns = if (wide(activity)) 2 else 1
        if (columns == 1) {
            cards.forEach { box.addView(it) }
            return
        }
        var index = 0
        while (index < cards.size) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            for (column in 0 until columns) {
                if (index + column >= cards.size) {
                    row.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
                    break
                }
                val view = cards[index + column]
                val params = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                params.marginEnd = dp(activity, 4)
                params.marginStart = dp(activity, 4)
                row.addView(view, params)
            }
            box.addView(row)
            index += columns
        }
    }

    /** 3인 점수 한 칸 — `GPT 80` / 점수가 없으면 `태콩 --`. */
    private fun scoreBadge(activity: Activity, vote: GemsConsensus.Vote): View =
        TextView(activity).apply {
            val name = when (vote.member) {
                GemsConsensus.GPT -> "GPT"
                GemsConsensus.GEMINI -> "Gemini"
                else -> "태콩"
            }
            text = name + " " + (vote.score?.let { "$it" } ?: "--")
            textSize = 12.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(
                color(
                    activity,
                    if (vote.pending) R.color.text_dim else R.color.text
                )
            )
            setBackgroundResource(if (vote.pending) R.drawable.bg_pill_soft else R.drawable.bg_pill_blue)
            setPadding(dp(activity, 10), dp(activity, 6), dp(activity, 10), dp(activity, 6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(activity, 6) }
        }

    /** 최종 상태 — 서버가 준 `state` 글자만 한국어로 옮긴다. 모르는 값은 그대로. */
    private fun stateBadge(activity: Activity, state: String?): View {
        val raw = state?.trim()
        val (label, tone) = when (raw?.uppercase()?.replace('-', '_')?.replace(' ', '_')) {
            "BUY_REVIEW", "BUY", "ENTER", "BUY_CANDIDATE", "CANDIDATE" -> "매수 검토" to R.color.primary
            "HOLD", "WATCH", "WAIT", "SKIP", "NO_ENTRY", "HOLD_REVIEW" -> "보류" to R.color.warn
            "AVOID", "BLOCK", "REJECT", "REJECTED", "EXCLUDED" -> "제외" to R.color.danger
            null, "" -> "상태 --" to R.color.text_dim
            else -> (raw ?: "--") to R.color.text_dim
        }
        return TextView(activity).apply {
            text = label
            textSize = 12.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color(activity, tone))
            setBackgroundResource(R.drawable.bg_pill_soft)
            setPadding(dp(activity, 10), dp(activity, 6), dp(activity, 10), dp(activity, 6))
            setTextIsSelectable(true)
        }
    }

    private fun voteTone(vote: GemsConsensus.Vote): String = when {
        vote.pending -> "WARN"
        vote.verdict == null -> "MUTED"
        vote.verdict.uppercase() in setOf("BUY", "ENTER", "LONG") -> "OK"
        vote.verdict.uppercase() in setOf("HOLD", "WAIT", "NO_ENTRY", "SKIP") -> "WARN"
        vote.verdict.uppercase() in setOf("AVOID", "BLOCK") -> "BAD"
        else -> "MUTED"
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
        fund.lossLimitKrw?.let { card.addView(line(activity, "손실한도", GemsJson.won(it))) }
        fund.unrealizedPnl?.let { card.addView(line(activity, "평가손익", GemsJson.signedWon(it), pnlTone(it))) }
        fund.costKrw?.let { card.addView(line(activity, "누적 비용", GemsJson.won(it))) }
        fund.currency?.let { card.addView(line(activity, "통화", it)) }
        fund.costContract?.let { card.addView(line(activity, "비용 계약", it, GemsJson.tone(it))) }
        card.addView(
            note(
                activity,
                "상태 " + fund.status + reasons(fund.reasons) + " · 기준 " + (GemsJson.clock(fund.asOf) ?: "--")
            )
        )
        return card
    }

    /**
     * v4.9.0 — 운용본 `system.capital` 카드. 실제 운용자금·초기 상한·매수 여력·미체결 예약금·
     * 총 평가자산·평가손익·순실현손익·최종 조회 시각과 **계좌 대조 여부**를 함께 보여 준다.
     *
     *  - `capital_limit`(초기 운용 상한)을 계좌 잔액처럼 쓰지 않는다.
     *  - 대조가 끝나지 않았으면 `미확인`이라 적고 0원으로 채우지 않는다.
     */
    private fun opsFundingCard(activity: Activity, data: Snapshot): View {
        val card = card(activity)
        val relay = data.relay ?: return card.also { it.addView(note(activity, "운용본 자금은 오라클 중계로만 옵니다 · --")) }
        val system = relay.section("system")
        val funded = GemsOps.capital(
            GemsJson.sectionObject(system, "capital"),
            GemsJson.sectionJson(relay.section("account")),
            GemsJson.sectionJson(relay.section("performance"))
        )
        card.addView(
            titleRowColor(
                activity,
                "실제 운용자금 " + (funded.fundedKrw?.let { GemsJson.won(it) } ?: "--") +
                    "   ·   " + when (funded.reconciled) {
                        true -> "계좌 대조 완료"
                        false -> "계좌 대조 안 됨"
                        null -> "계좌 대조 미확인"
                    },
                toneColor(activity, if (funded.reconciled == true) "OK" else "WARN")
            )
        )
        card.addView(line(activity, "초기 운용 상한", GemsJson.won(funded.capitalLimitKrw) + "  (계좌 잔액 아님)"))
        card.addView(line(activity, "실제 주문 가능 금액", GemsJson.won(funded.buyingPower), toneOf(funded.buyingPower)))
        card.addView(line(activity, "보유 투자금", GemsJson.won(funded.investedKrw ?: positionsCost(data))))
        card.addView(line(activity, "미체결 예약금", GemsJson.won(funded.reservedKrw)))
        card.addView(line(activity, "총 평가자산", GemsJson.won(funded.totalEquity)))
        card.addView(line(activity, "평가손익", GemsJson.signedWon(funded.unrealizedPnl), pnlTone(funded.unrealizedPnl)))
        card.addView(line(activity, "순실현손익", GemsJson.signedWon(funded.realizedNet), pnlTone(funded.realizedNet)))
        card.addView(line(activity, "최종 계좌 조회", GemsJson.clock(funded.observedAt) ?: "--"))
        funded.lossLimit?.let { card.addView(line(activity, "손실 한도", it)) }
        funded.cost?.let { card.addView(line(activity, "거래비용", it)) }
        if (funded.reconciled != true) {
            card.addView(note(activity, "계좌 대조 전 값입니다 — 확정 금액으로 보지 말고 PC 대조를 기다려 주세요."))
        }
        if (relay.carriedSection("system")) {
            card.addView(note(activity, "이전에 받은 운용 현황입니다 · " + (GemsJson.clock(relay.at("system")) ?: "시각 미수신")))
        }
        return card
    }

    private fun positionsCost(data: Snapshot): Long? =
        GemsOps.investedFromPositions(
            data.positions?.items?.map { row ->
                org.json.JSONObject().apply {
                    row.quantity?.let { put("quantity", it) }
                    row.averagePrice?.let { put("average_price", it) }
                }
            }.orEmpty()
        )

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
            item.status?.let { meta.add(it) }
            if (meta.isNotEmpty()) card.addView(note(activity, meta.joinToString(" · ")))
            card.addView(buttonRow(activity, listOf("Gems 방에 묻기" to { handoffNews(item) })))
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
            card.addView(note(activity, "개별 체결(execution)만 차트에 B·S 로 표시합니다. 주문 누적(order_total)은 개별 위치가 없어 합산하지 않습니다."))
            for (fill in data.fills.take(15)) {
                val side = fill.side ?: "--"
                card.addView(
                    line(
                        activity,
                        side + " " + (fill.name ?: fill.symbol) + (fill.venue?.let { " · " + it } ?: ""),
                        GemsJson.qty(fill.quantity) + " · " + GemsJson.won(fill.price) +
                            (fill.scope?.takeIf { it != "execution" }?.let { "  (" + it + ")" } ?: "")
                    )
                )
                GemsJson.clock(fill.at)?.let { card.addView(note(activity, it)) }
            }
            card.addView(note(activity, "상태 " + (data.fillStatus ?: "--") + reasons(data.fillReasons)))
        } else {
            if (data.orders.isEmpty()) card.addView(note(activity, "주문 기록이 없습니다 · 상태 " + (data.orderStatus ?: "--")))
            card.addView(note(activity, "주문 누적 체결량(filled)과 개별 체결을 더해 합산하지 않습니다 · 미정산 비용은 미확정입니다."))
            for (order in data.orders.take(15)) {
                val side = order.side ?: "--"
                val status = order.status ?: "--"
                card.addView(
                    line(
                        activity,
                        side + " " + (order.name ?: order.symbol) + " · " + (order.venue?.let { it + " · " } ?: "") + status,
                        GemsJson.qty(order.filledQuantity ?: order.quantity) + " / " + GemsJson.qty(order.quantity) + " @ " + GemsJson.won(order.price),
                        GemsJson.tone(status)
                    )
                )
                val extra = ArrayList<String>()
                order.progress?.let { extra.add(it) }
                order.settled?.let { extra.add("정산 " + it) }
                if (order.basis != null) extra.add("매도 원가 " + GemsJson.won(order.basis) + " · 순손익 " + GemsJson.signedWon(order.pnl))
                else order.pnl?.let { extra.add("순손익 " + GemsJson.signedWon(it)) }
                if (order.searchers.isNotEmpty()) extra.add("포착 " + order.searchers.joinToString("·"))
                GemsJson.clock(order.at)?.let { extra.add(it) }
                if (extra.isNotEmpty()) card.addView(note(activity, extra.joinToString("\n")))
                order.progress?.takeIf { it.contains("미확인") || it.contains("확인 필요") || it.contains("대기") }?.let {
                    card.addView(line(activity, "확인 필요", it, "WARN"))
                }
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
        val reviewToken = Prefs.gemsSingleReviewToken(activity)
        card.addView(line(activity, "분석 요청 토큰", if (reviewToken.isNotBlank()) "저장됨" else "없음", if (reviewToken.isNotBlank()) "OK" else "WARN"))
        val controlToken = Prefs.gemsControlToken(activity)
        val controlOk = GemsControl.controlToken(
            controlToken, Prefs.gemsRelayToken(activity), Prefs.gemsSingleReviewToken(activity), Prefs.gemsToken(activity)
        ) != null
        card.addView(
            line(
                activity,
                "제어 토큰",
                when {
                    controlToken.isBlank() -> "없음"
                    !controlOk -> "저장됨 · 조회·분석 토큰과 같음"
                    else -> "저장됨"
                },
                if (controlOk) "OK" else "WARN"
            )
        )
        card.addView(line(activity, "PC 게이트웨이", GemsApi.base(activity)))
        card.addView(line(activity, "게이트웨이 토큰", if (GemsApi.configured(activity)) "저장됨" else "없음"))
        card.addView(line(activity, "넘길 방", roomLabel(activity)))
        card.addView(buttonRow(activity, listOf("주소·열쇠 바꾸기" to { openSettings(activity) })))
        card.addView(note(activity, "주소는 https 만 저장합니다(개발용 http://127.0.0.1 예외). 열쇠는 이 폰에만 있습니다."))
        return card
    }

    private fun footer(activity: Activity, data: Snapshot): View =
        note(
            activity,
            "현황 조회 전용 · 실거래 켜기/끄기만 전용 토큰으로 요청 · " +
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
    private fun openConsensus(activity: Activity, stock: Stock, consensus: GemsConsensus.Result) {
        try {
            consensusDialog(activity, stock, consensus)
        } catch (t: Throwable) {
            failureCard(activity, "3인 합의 창", t)
        }
    }

    /** 3인 합의 창 본체 — [openConsensus] 의 방어막 안에서만 돈다(v4.7.2). */
    private fun consensusDialog(activity: Activity, stock: Stock, consensus: GemsConsensus.Result) {
        val lines = ArrayList<String>(GemsConsensus.lines(consensus))
        lines.add("")
        lines.add("평균 " + (consensus.average?.let { "${it}점" } ?: "--") + " · " + consensus.countText().substringBefore(" ·"))
        if (consensus.reasons.contains(GemsConsensus.TAEKONG_NOT_REPORTED)) {
            lines.add("태콩 판단은 PC·중계가 아직 보내지 않았습니다 · 자리가 비어 있으면 '대기'로 남깁니다.")
        }
        AlertDialog.Builder(activity)
            .setTitle((stock.name ?: stock.symbol) + " · 3인 합의")
            .setMessage(lines.joinToString("\n"))
            .setPositiveButton("닫기", null)
            .setNeutralButton("Gems 방에 묻기") { _, _ ->
                handoff(stock.symbol, stock.name, stock.searchers, stock.mode, consensus)
            }
            .show()
    }

    // ------------------------------------------------------------ Gems 방에 넘기기

    /** 종목·3인 점수를 `Gems` 방으로 — 서버가 준 값만 담고 주문은 요청하지 않는다. */
    private fun handoff(
        symbol: String,
        name: String?,
        searchers: List<String>,
        mode: String?,
        consensus: GemsConsensus.Result
    ) {
        val candidate = GemsJson.Candidate(
            id = null,
            symbol = symbol,
            name = name,
            lane = null,
            searchers = searchers,
            sources = emptyList(),
            signalStatus = null,
            observedAt = null,
            period = mode,
            active = null
        )
        val data = snapshot
        val text = buildString {
            append(GemsJson.briefCandidate(candidate, data?.units, data?.funding))
            append("\n\n")
            append(GemsConsensus.lines(consensus).joinToString("\n"))
            append("\n\n")
            append("[GEMS 3인 합의] GPT · Gemini · 태콩 점수와 평균입니다. 이 종목을 지금 사도 되는지 판단해 줘.")
        }
        try {
            host.gemsHandoff(text)
        } catch (t: Throwable) {
            failureCard(null, "Gems 방에 묻기", t)
        }
    }

    private fun handoffNews(item: GemsJson.News) {
        try {
            host.gemsHandoff(GemsJson.briefNews(item))
        } catch (t: Throwable) {
            failureCard(null, "Gems 방에 뉴스 묻기", t)
        }
    }

    // ------------------------------------------------------------ 설정 시트

    fun openSettings(activity: Activity) {
        try {
            settingsDialog(activity)
        } catch (t: Throwable) {
            failureCard(activity, "GEMS 설정 창", t)
        }
    }

    /** 설정 시트 본체 — [openSettings] 의 방어막 안에서만 돈다(v4.7.2). */
    private fun settingsDialog(activity: Activity) {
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
        val singleReviewLabel = label(activity, "분석 요청 전용 토큰 (GEMS_SINGLE_REVIEW_TOKEN · 읽기와 분리)")
        val singleReviewInput = EditText(activity).apply {
            setText(Prefs.gemsSingleReviewToken(activity))
            hint = "GEMS_SINGLE_REVIEW_TOKEN"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            textSize = 12.5f
            setTextColor(color(activity, R.color.text))
        }
        val controlLabel = label(activity, "실거래 제어 전용 토큰 (GEMS_CONTROL_TOKEN · 조회·분석과 분리)")
        val controlInput = EditText(activity).apply {
            setText(Prefs.gemsControlToken(activity))
            hint = "GEMS_CONTROL_TOKEN"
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
        val roomLabelView = label(activity, "Gems 방 ID (기본 " + GemsJson.GEMS_ROOM_DEFAULT + " · 비우면 기본 방)")
        val roomInput = EditText(activity).apply {
            setText(Prefs.gemsRoom(activity))
            hint = GemsJson.GEMS_ROOM_DEFAULT
            setSingleLine(true)
            textSize = 12.5f
            setTextColor(color(activity, R.color.text))
        }
        for (view in listOf(
            relaySwitch, relayBaseLabel, relayBaseInput, relayTokenLabel, relayTokenInput,
            singleReviewLabel, singleReviewInput, controlLabel, controlInput,
            baseLabel, baseInput, tokenLabel, tokenInput, roomLabelView, roomInput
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
                val relayTokenValue = relayTokenInput.text.toString().trim()
                val singleReviewTokenValue = singleReviewInput.text.toString().trim()
                val controlTokenValue = controlInput.text.toString().trim()
                val gatewayTokenValue = tokenInput.text.toString().trim()
                if (singleReviewTokenValue.isNotEmpty() && singleReviewTokenValue == relayTokenValue) {
                    singleReviewInput.error = "조회용 중계 열쇠와 다른 분석 요청 전용 토큰을 넣어 주세요"
                    return@setOnClickListener
                }
                if (singleReviewTokenValue.isNotEmpty() && controlTokenValue.isNotEmpty() && singleReviewTokenValue == controlTokenValue) {
                    singleReviewInput.error = "실거래 제어 토큰과 다른 분석 요청 전용 토큰을 넣어 주세요"
                    return@setOnClickListener
                }
                if (singleReviewTokenValue.isNotEmpty() && !GemsPrivate.validToken(singleReviewTokenValue)) {
                    singleReviewInput.error = "공백 없는 토큰 값을 넣어 주세요"
                    return@setOnClickListener
                }
                if (controlTokenValue.isNotEmpty() && !GemsPrivate.validToken(controlTokenValue)) {
                    controlInput.error = "공백 없는 토큰 값을 넣어 주세요"
                    return@setOnClickListener
                }
                if (controlTokenValue.isNotEmpty() && (
                        controlTokenValue == relayTokenValue ||
                            controlTokenValue == singleReviewTokenValue ||
                            controlTokenValue == gatewayTokenValue
                        )) {
                    controlInput.error = "조회·분석 토큰과 다른 전용 제어 토큰을 넣어 주세요"
                    return@setOnClickListener
                }
                Prefs.setGemsSource(activity, if (relaySwitch.isChecked) GemsJson.SOURCE_RELAY else GemsJson.SOURCE_GATEWAY)
                Prefs.setGemsRelayBase(activity, relayBaseInput.text.toString())
                Prefs.setGemsRelayToken(activity, relayTokenInput.text.toString())
                Prefs.setGemsSingleReviewToken(activity, singleReviewTokenValue)
                if (Prefs.gemsControlToken(activity).trim() != controlTokenValue) Prefs.setGemsLastControl(activity, "")
                Prefs.setGemsControlToken(activity, controlTokenValue)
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

    // ------------------------------------------------------------ 실거래 켜기/끄기 (v4.9.1)

    /** 지금 위 대분류 탭 — 스위치는 「홈」·「매매」 상단 상태 영역에서만 보인다. */
    private fun currentGroup(): String =
        groups5.entries.firstOrNull { menu in it.value }?.key ?: "홈"

    private fun runState(data: Snapshot?): GemsRun {
        if (data == null) return GemsRun.UNKNOWN
        val desk = deskData
        val fresh = data.fetchOk && !data.stale && if (data.relay != null)
            data.relay.ok && desk != null && desk.fresh && "system" !in desk.carried
        else System.currentTimeMillis() - data.atMillis in 0L..90_000L
        val fallback = when (data.overview?.live) {
            true -> GemsRun.ACTIVE
            false -> GemsRun.OFF
            null -> GemsRun.UNKNOWN
        }
        val state = launch.state(desk?.status, fresh, System.currentTimeMillis(),
            if (data.relay == null) fallback else GemsRun.UNKNOWN)
        desk?.controlState = state
        return state
    }

    /**
     * 지금 누를 수 있는 제어 동작 (v4.9.4).
     * 연결이 끊겼거나 상태를 모르면 아무 동작도 내지 않는다 — 상태 조회만 자동 재시도한다.
     * 사용자가 확인 다이얼로그를 거치기 전에는 요청을 보내지 않는다.
     */
    private fun liveAction(data: Snapshot?, state: GemsRun): GemsControl.Action? =
        GemsStatus.action(state, data?.link ?: GemsLink.Info.UNKNOWN)

    private fun updateLiveControl(activity: Activity, data: Snapshot? = snapshot) {
        val row = liveRow ?: return
        val button = liveButton ?: return
        val stop = stopButton
        val group = currentGroup()
        // v5.0.5 — 운영 묶음(8개 구성) 어디서든 실거래 상태와 켜기·끄기 버튼을 보인다.
        val show = group == "운영"
        row.visibility = if (show) View.VISIBLE else View.GONE
        val state = runState(data)
        if (!show) return
        val action = liveAction(data, state)
        val link = data?.link ?: GemsLink.Info.UNKNOWN
        val st = deskData?.status
        val liveState = GemsStatus.liveState(state, st)
        val hint = row.findViewById<TextView>(R.id.tvGemsLiveHint)
        hint?.text = GemsStatus.liveHint(state, st, link)
        hint?.setTextColor(when (liveState) {
            GemsStatus.LiveState.ACTIVE -> GemsD.GREEN
            GemsStatus.LiveState.RESERVED -> GemsD.PURPLE
            GemsStatus.LiveState.START_FAILED, GemsStatus.LiveState.HALTED -> GemsD.UP
            GemsStatus.LiveState.STARTING, GemsStatus.LiveState.STOPPING,
            GemsStatus.LiveState.ACTIVE_LIMITED, GemsStatus.LiveState.UNKNOWN -> GemsD.ORANGE_TEXT
            else -> GemsD.SUB
        })
        val startBusy = controlAction == GemsControl.Action.START
        val stopBusy = controlAction == GemsControl.Action.STOP
        // 시작 요청 중에도 끄기는 따로 누를 수 있다. 켜기만 중복을 막고 STARTING 에서는 비활성이다.
        val canStart = !startBusy && !stopBusy && action == GemsControl.Action.START
        val canStop = !stopBusy && action == GemsControl.Action.STOP
        button.isEnabled = canStart
        button.alpha = if (canStart) 1f else 0.55f
        button.text = if (startBusy) "켜는 중…" else "실거래 켜기"
        button.background = GradientDrawable().apply {
            cornerRadius = dp(activity, 20).toFloat()
            setColor(GemsD.NAVY)
        }
        button.setTextColor(0xFFFFFFFF.toInt())
        stop?.isEnabled = canStop
        stop?.alpha = if (canStop) 1f else 0.55f
        stop?.text = when {
            stopBusy -> "끄는 중…"
            state == GemsRun.STOPPING -> "종료 중…"
            else -> "실거래 끄기"
        }
        stop?.background = GradientDrawable().apply {
            cornerRadius = dp(activity, 20).toFloat()
            setColor(GemsD.UP)
        }
        stop?.setTextColor(0xFFFFFFFF.toInt())
    }

    /** 스위치 클릭 — 제어 토큰이 없거나 분리되지 않았으면 보내지 않고 안내한다. */
    private fun onLiveButtonClick(activity: Activity, requested: GemsControl.Action) {
        val ctx = activity.applicationContext
        val action = liveAction(snapshot, runState(snapshot)) ?: return
        if (action != requested) return
        val busy = controlAction
        if (requested == GemsControl.Action.START && busy != null) return
        if (requested == GemsControl.Action.STOP && busy == GemsControl.Action.STOP) return
        val saved = Prefs.gemsControlToken(ctx)
        val token = GemsControl.controlToken(
            saved, Prefs.gemsRelayToken(ctx), Prefs.gemsSingleReviewToken(ctx), Prefs.gemsToken(ctx)
        )
        if (token == null) {
            showControlTokenGuide(activity, saved.isNotBlank())
            return
        }
        val titled = if (action == GemsControl.Action.START) "실거래를 지금 켤까요? (즉시 시작)" else "실거래를 끌까요?"
        val message = if (action == GemsControl.Action.START) {
            "실거래를 즉시 시작할까요? 실제 주문이 실행될 수 있습니다.\n\n오라클 중계(" + GemsRelay.base(ctx) + ")를 거쳐 집 PC 에 요청합니다.\n계좌 대조와 운영 승인 상태를 먼저 확인하세요.\n\n예약된 자동 시작과 별개로 지금 바로 켜기를 요청하며, 운영 승인 기간 전이면 PC 가 거절합니다."
        } else {
            "실거래를 끌까요?\n\n자동매매 실행기가 중지됩니다. 보유 종목과 미체결 주문은 그대로 남습니다."
        }
        AlertDialog.Builder(activity)
            .setTitle(titled)
            .setMessage(message)
            .setNegativeButton("취소", null)
            .setPositiveButton(if (action == GemsControl.Action.START) "실거래 켜기" else "실거래 끄기") { _, _ ->
                sendLiveControl(activity, action, token)
            }
            .show()
    }

    /** 제어 토큰이 없거나 조회·분석 토큰과 같을 때 — 요청은 보내지 않고 설정 안내만 띄운다. */
    private fun showControlTokenGuide(activity: Activity, duplicate: Boolean) {
        val message = if (duplicate) {
            "저장된 제어 토큰이 조회·분석 토큰과 같습니다.\n\n실거래 켜기·끄기는 조회용 열쇠(GEMS_RELAY_TOKEN)·분석 요청 토큰(GEMS_SINGLE_REVIEW_TOKEN)과 다른 전용 토큰(GEMS_CONTROL_TOKEN)으로만 보냅니다.\n\n관리 > 운용 설정 또는 GEMS 설정에서 제어 토큰을 따로 넣어 주세요."
        } else {
            "실거래 켜기·끄기에는 전용 제어 토큰(GEMS_CONTROL_TOKEN)이 필요합니다.\n\n조회용 열쇠·분석 요청 토큰과 다른 값을 관리 > 운용 설정 또는 GEMS 설정에서 넣어 주세요."
        }
        AlertDialog.Builder(activity)
            .setTitle("실거래 제어 토큰이 필요합니다")
            .setMessage(message)
            .setNegativeButton("닫기", null)
            .setNeutralButton("전체 설정") { _, _ -> openSettings(activity) }
            .setPositiveButton("제어 토큰 입력") { _, _ -> openControlTokenDialog(activity) }
            .show()
    }

    /** 확인 다이얼로그 뒤 실제 POST — 응답을 사람 말로 보여 주고 성공하면 스냅샷을 다시 읽는다. */
    private fun sendLiveControl(activity: Activity, action: GemsControl.Action, token: String) {
        val busy = controlAction
        // 시작 요청 중에도 끄기는 나갈 수 있다(같은 끄기 요청이 겹치는 것만 막는다).
        if (action == GemsControl.Action.START && busy != null) return
        if (action == GemsControl.Action.STOP && busy == GemsControl.Action.STOP) return
        if (liveAction(snapshot, runState(snapshot)) != action) return
        controlAction = action
        val seq = ++controlSeq
        if (action == GemsControl.Action.START) launch.sent(System.currentTimeMillis())
        render(activity)
        val ctx = activity.applicationContext
        val base = GemsRelay.base(ctx)
        try {
            Bg.start("gems-live-control") {
                val outcome = GemsControl.send(base, token, action)
                // 마지막 제어 결과(토큰 없음)를 남겨 인증 상태를 실제 응답으로만 보여 준다.
                try {
                    Prefs.setGemsLastControl(ctx, GemsLink.encodeLog(outcome, System.currentTimeMillis()))
                } catch (ignored: Throwable) {
                }
                onUi(activity, "실거래 제어") {
                    val mine = seq == controlSeq
                    if (action == GemsControl.Action.START) launch.response(outcome)
                    if (mine) controlAction = null
                    render(activity)
                    if (mine) {
                        if (outcome.ok || outcome.pending || outcome.uncertain) {
                            host.gemsToast(outcome.message)
                            refreshAfterControl(activity)
                        } else {
                            AlertDialog.Builder(activity)
                                .setTitle(if (action == GemsControl.Action.START) "실거래 켜기 실패" else "실거래 끄기 실패")
                                .setMessage(outcome.message)
                                .setPositiveButton("확인", null)
                                .show()
                        }
                    } else if (!(outcome.ok || outcome.pending || outcome.uncertain)) {
                        // 뒤이어 다른 제어가 시작돼 이 응답은 최신이 아니지만, 거절 사유는 알려 준다.
                        host.gemsToast(outcome.message)
                    }
                }
            }
        } catch (t: Throwable) {
            if (seq == controlSeq) controlAction = null
            if (action == GemsControl.Action.START) launch.failed()
            try {
                Prefs.setGemsLastControl(ctx, GemsLink.encodeLog(
                    GemsControl.Outcome(false, 0, null, t.javaClass.simpleName, null, "실거래 요청을 시작하지 못했습니다"),
                    System.currentTimeMillis()
                ))
            } catch (ignored: Throwable) {
            }
            render(activity)
            CrashCatcher.note(ctx, "실거래 제어 시작", t)
            host.gemsToast("실거래 요청을 시작하지 못했습니다")
        }
    }

    /** 제어 성공 뒤 스냅샷을 즉시 다시 읽는다. 읽기가 겹치면 끝난 뒤 한 번 더 시도한다. */
    private fun refreshAfterControl(activity: Activity, attempt: Int = 0) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (loading && attempt < 10) {
            body?.postDelayed({ refreshAfterControl(activity, attempt + 1) }, 300)
        } else {
            refresh(activity, force = true)
        }
    }

    /** 관리 탭·설정에서 제어 토큰만 따로 넣고 지우는 작은 창. */
    private fun openControlTokenDialog(activity: Activity) {
        val ctx = activity.applicationContext
        val input = EditText(activity).apply {
            setText(Prefs.gemsControlToken(ctx))
            hint = "GEMS_CONTROL_TOKEN"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            textSize = 13f
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 18), dp(activity, 8), dp(activity, 18), 0)
            addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("실거래 제어 토큰 (GEMS_CONTROL_TOKEN)")
            .setMessage("실거래 켜기·끄기 요청에만 쓰는 전용 토큰입니다. 조회용(GEMS_RELAY_TOKEN)·분석용(GEMS_SINGLE_REVIEW_TOKEN)과 다른 값을 넣어 주세요. 이 폰에만 저장합니다.")
            .setView(column)
            .setPositiveButton("저장", null)
            .setNeutralButton("지우기", null)
            .setNegativeButton("닫기", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = input.text.toString().trim()
                val relay = Prefs.gemsRelayToken(ctx).trim()
                val single = Prefs.gemsSingleReviewToken(ctx).trim()
                val gateway = Prefs.gemsToken(ctx).trim()
                if (value.isNotEmpty()) {
                    if (!GemsPrivate.validToken(value)) {
                        input.error = "공백 없는 토큰 값을 넣어 주세요"
                        return@setOnClickListener
                    }
                    if (value == relay || value == single || value == gateway) {
                        input.error = "조회·분석 토큰과 다른 전용 제어 토큰을 넣어 주세요"
                        return@setOnClickListener
                    }
                }
                Prefs.setGemsControlToken(ctx, value)
                Prefs.setGemsLastControl(ctx, "")
                dialog.dismiss()
                host.gemsToast(if (value.isEmpty()) "제어 토큰을 지웠습니다" else "제어 토큰을 저장했습니다")
                render(activity)
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                Prefs.setGemsControlToken(ctx, "")
                Prefs.setGemsLastControl(ctx, "")
                dialog.dismiss()
                host.gemsToast("제어 토큰을 지웠습니다")
                render(activity)
            }
        }
        dialog.show()
    }

    // ------------------------------------------------------------ 작은 부품들

    /**
     * 상단 상태바 **한 줄** — 연결 상태 · 최신 수신 시각 · 실거래 켜짐/꺼짐.
     * ⚙ 설정은 오른쪽 버튼이다. 사유는 아래 카드에 한 번 더 적는다.
     */
    private fun statusText(data: Snapshot): String {
        val run = runState(data)
        val link = data.link
        val stateText = GemsStatus.statusLine(run, link)
        if (data.relay?.ok == true) {
            val desk = deskData ?: GemsDeskData(data.relay, link)
            val carried = data.relay.carried.isNotEmpty()
            val oracle = if (!data.stale && data.fetchOk) "● 오라클 연결됨" else "○ 오라클 연결 끊김"
            return oracle + "   ·   " + stateText + "   ·   PC " + desk.status.str("pc_time").clockLabel() +
                (if (data.stale) "   ·   이전 수신" else if (carried) "   ·   일부 이전 수신" else "")
        }
        val connected = data.fetchOk && data.relay?.ok != false && data.errors.none {
            it.contains("열쇠") || it.contains("중계를 읽지 못") || it.contains("읽지 못했습니다")
        }
        val dot = if (connected) "●" else "○"
        val label = if (connected) "오라클 연결됨" else "오라클 연결 끊김"
        val latest = data.relay?.updatedAt?.let { GemsJson.clock(it) }
            ?: GemsJson.clock(java.time.Instant.ofEpochMilli(data.atMillis).toString())
        return listOf(dot + " " + label, "최신 " + (latest ?: "--"), stateText).joinToString(" · ")
    }

    private fun roomLabel(activity: Activity): String {
        val saved = Prefs.gemsRoom(activity).ifBlank { GemsJson.GEMS_ROOM_DEFAULT }
        return saved + if (saved == GemsJson.GEMS_ROOM_DEFAULT) " (기본)" else ""
    }

    /**
     * v4.8.4 — 목록 카드의 접기/펼치기 단추. **펼쳐져 있으면 true**.
     * 접힌 카드는 제목·요약 줄과 단추만 남는다.
     */
    private fun foldButton(
        activity: Activity,
        card: LinearLayout,
        key: String,
        total: Int,
        noun: String = "목록"
    ): Boolean {
        val fold = GemsFolds.of(key)
        val button = TextView(activity).apply {
            text = GemsScanList.toggleLabel(fold.open, total, noun)
            textSize = 13f
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(if (fold.open) 0xFFFFFFFF.toInt() else GemsD.PURPLE)
            background = GradientDrawable().apply {
                cornerRadius = dp(activity, 18).toFloat()
                setColor(if (fold.open) GemsD.NAVY else GemsD.PURPLE_LIGHT)
            }
            minHeight = dp(activity, 44)
            isClickable = true
            setPadding(dp(activity, 10), dp(activity, 8), dp(activity, 10), dp(activity, 8))
            setOnClickListener {
                fold.toggle()
                render(activity)
            }
        }
        card.addView(
            button,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(activity, 6)
                bottomMargin = dp(activity, 4)
            }
        )
        return fold.open
    }

    private fun card(activity: Activity): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 14))
        // v4.8.5 D안 — 순백 카드 + #EFEAE0 테두리 + 20dp 둥근 모서리
        background = GradientDrawable().apply {
            setColor(GemsD.CARD)
            cornerRadius = dp(activity, 20).toFloat()
            setStroke(dp(activity, 1), GemsD.BORDER)
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(activity, 10) }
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
            setTextColor(GemsD.INK)
        })
        if (!subtitle.isNullOrBlank()) {
            box.addView(TextView(activity).apply {
                text = subtitle
                textSize = 10.5f
                setTextColor(GemsD.SUB)
                setPadding(0, dp(activity, 2), 0, 0)
            })
        }
        return box
    }

    /** 숫자 카드 — 폰/접힌 폴드는 2열, 펼친 폴드(600dp~)는 4열. */
    private fun tileGrid(activity: Activity, metrics: List<GemsJson.Metric>): View {
        val columns = if (wide(activity)) 4 else 2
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

    /**
     * 제목 한 줄. [colorValue] 는 **색 값(ColorInt)** 이다.
     *
     * v4.7.1 은 호기 줄에서 `toneColor()` 가 돌려준 색 값(`0xff64748b`)을 색 리소스 ID 자리로
     * 넘겨 `Resources$NotFoundException: Resource ID #0xff64748b` 로 앱이 죽었다. 이제는
     * 색 값을 받고, 옛 호출처럼 `R.color.*` 리소스 ID 가 들어와도 [asColorValue] 가 풀어
     * 주므로 **어느 쪽을 넘겨도 앱이 죽지 않는다**(v4.7.2).
     */
    private fun titleRow(activity: Activity, text: String, colorValue: Int): View =
        TextView(activity).apply {
            this.text = text
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(asColorValue(activity, colorValue))
            setPadding(0, dp(activity, 4), 0, dp(activity, 2))
            setTextIsSelectable(true)
        }

    /** 이미 계산한 색 값으로 그리는 제목 줄 — 의도를 드러내는 이름이다. */
    private fun titleRowColor(activity: Activity, text: String, colorValue: Int): View =
        titleRow(activity, text, colorValue)

    /**
     * 리소스 ID 와 색 값을 가려 **색 값**으로 만든다. 잘못 넘어와도 예외를 던지지 않는다.
     *
     * 앱 리소스(`0x7f…`)·안드로이드 리소스(`0x01…`)만 리소스로 보고 나머지는 색 값 그대로
     * 쓴다. 리소스를 풀지 못하면 기본 회색으로 둔다 — 색이 틀리는 것은 괜찮지만
     * 앱이 튀는 것은 괜찮지 않다.
     */
    private fun asColorValue(activity: Activity, value: Int): Int {
        if (looksLikeResourceId(value)) {
            return try {
                ContextCompat.getColor(activity, value)
            } catch (t: Throwable) {
                CrashCatcher.note(activity, "GEMS 색 리소스", t)
                0xFF64748B.toInt()
            }
        }
        return value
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

    private fun divider(activity: Activity): View = View(activity).apply {
        setBackgroundColor(color(activity, R.color.card))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(activity, 1)
        ).apply { topMargin = dp(activity, 4) }
    }

    private fun buttonRow(activity: Activity, buttons: List<Pair<String, () -> Unit>>): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(activity, 10), 0, 0)
        }
        for ((label, action) in buttons) {
            val button = Button(activity).apply {
                text = label
                textSize = 12.5f
                isAllCaps = false
                minHeight = dp(activity, 44)
                minimumHeight = dp(activity, 44)
                setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 10))
                backgroundTintList = android.content.res.ColorStateList.valueOf(
                    color(activity, R.color.card)
                )
                setTextColor(color(activity, R.color.text))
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

    private fun pctTone(raw: String?): String {
        val number = raw?.trim()?.replace("%", "")?.replace(",", "")?.toBigDecimalOrNull() ?: return "MUTED"
        return when {
            number.signum() > 0 -> "BAD"   // 국내 표기: 상승은 빨강
            number.signum() < 0 -> "OK"
            else -> "MUTED"
        }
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

    private fun kindKo(kind: String): String = when (kind.uppercase()) {
        "INTRADAY" -> "장중"
        "CLOSING", "CLOSE" -> "종가"
        else -> kind
    }

    private fun reconciledKo(value: String): String = when (value.uppercase()) {
        "OK", "RECONCILED", "TRUE" -> "맞음"
        "NOT_RECONCILED", "FALSE", "MISMATCH" -> "어긋남"
        else -> value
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
        // v4.8.5 D안 팔레트
        "OK" -> GemsD.GREEN
        "WARN" -> GemsD.ORANGE_TEXT
        "BAD" -> GemsD.UP
        else -> GemsD.SUB
    }

    private fun color(activity: Activity, id: Int): Int = ContextCompat.getColor(activity, id)

    private fun reasons(values: List<String>): String =
        if (values.isEmpty()) "" else " · " + values.take(3).joinToString(", ")

    /** 펼친 폴드 판단 — 600dp 이상이면 2열 카드·4열 요약. */
    private fun wide(activity: Activity): Boolean =
        activity.resources.configuration.screenWidthDp >= 600

    private fun dp(activity: Activity, value: Int): Int =
        (value * activity.resources.displayMetrics.density + 0.5f).toInt()
}
