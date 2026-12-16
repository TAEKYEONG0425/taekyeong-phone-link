package com.taekyeong.phonelink

import android.app.Activity
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 검색 이력 화면 (v4.8.1) — `docs/GEMS_SEARCH_LOG_KO.md` 의 세 블록과 날짜별 조회.
 *
 *  - `searchers.closing_scan`  → [closing] : 종가 검색 **전체** 결과, 검색기별 중복, 제외 사유,
 *    최종 압축 후보(유료 분석 대상)
 *  - `search_history.session`  → [session] : 장중 누적 포착, 최초·최근 시각·가격, 6호 뉴스,
 *    AI 판단 이력(GPT·Gemini·태콩 개별 점수·근거·매매 계획과 합의 구분)
 *  - `system.system.live_scan` → [live] : 지금 장중 실시간 포착(`ttl`·`authority`·관측 시각)
 *  - `system.system.funnel`    → [funnel] : 전체 검색 포착 ⟷ 유료 AI 분석 대상
 *
 * 지키는 것
 *  - 화면은 **보기 전용**이다. 주문·취소·검토 제출 버튼을 이력에 붙이지 않는다.
 *  - 값이 없으면 `--`, 상태(0개 / 자료 확인 필요 / 대조 대기 / 한도 도달 / 이전 응답)를 구분해 말한다.
 *  - 필터(검색기·중복·종목·날짜)는 [GemsScanState] 에 남아 다시 그려도 유지된다.
 */
/**
 * 검색 이력 화면의 조회 조건 — 화면을 다시 그려도 남는다(v4.8.1).
 *
 * [closingUnit]·[sessionUnit] 은 0=전체, 1~5= 그 호기, [closingMin] 은 '2개 이상' 중복,
 * [closingMode] 는 전체/중복/순위/제외 칩의 자리, [day] 는 날짜별 조회에서 고른 날짜다.
 */
internal class GemsScanState {
    var query: String = ""
    var closingUnit: Int = 0
    var closingMin: Int = 0
    var closingMode: Int = 0
    var sessionUnit: Int = 0
    var sessionTab: Int = 0
    var roundDay: Int = -1
    var day: String = ""
    var days: List<String> = emptyList()
    var daysError: String? = null
    var page: GemsScan.Page? = null
    var pageError: String? = null
    var pageVia: String = ""
    var pageGroup: String = "hits"
    var showing: Int = 40
    /** v4.8.3 — 종가 검색에서 미포착 종목을 펼쳐 보는지와 그 목록을 몇 개까지 보여 줄지. */
    var closingShowMissed: Boolean = false
    var closingMissedShowing: Int = 40
    var busy: Boolean = false

    /** v4.8.4 — 목록 카드별 접기/펼치기 상태. 처음은 모두 **접힘**. */
    private val folds = HashMap<String, GemsListFold>()

    /** 이름으로 접기 상태를 꺼낸다 — 같은 이름이면 화면을 다시 그려도 그대로다. */
    fun fold(key: String): GemsListFold = folds.getOrPut(key) { GemsListFold() }

    val closingFold: GemsListFold get() = fold("closing")
    val liveFold: GemsListFold get() = fold("live")
    val hitsFold: GemsListFold get() = fold("hits")

    /**
     * v4.8.4 — 필터 칩이나 검색어를 바꿨을 때. 찾는 종목이 바로 보이도록 목록을 펼치고
     * 처음 40종목부터 다시 보여 준다(미포착 목록은 다시 접는다).
     */
    fun expandClosingList() {
        closingFold.expand()
        showing = 40
        closingShowMissed = false
        closingMissedShowing = 40
    }

    /** v4.8.4 — 「목록 펼치기 ▼ / 목록 접기 ▲」 단추. 접을 때는 미포착 목록도 함께 접는다. */
    fun toggleClosingList() {
        closingFold.toggle()
        if (!closingFold.open) closingShowMissed = false
    }

    /** v4.8.4 — 장중 실시간·누적 목록의 펼치기/접기. */
    fun toggle(fold: GemsListFold) {
        fold.toggle()
        if (fold.open) showing = 40
    }
}

/**
 * 긴 목록 카드 하나의 접기/펼치기 상태 (v4.8.4).
 *
 * 종가 전체 목록·장중 실시간·장중 누적 세 카드가 **기본 접힘**과 같은 규칙을 쓰게 한다.
 * 화면 없이도 검사할 수 있도록 상태만 따로 둔다(시험 [GemsScanListFoldTest]).
 */
internal class GemsListFold {
    var open: Boolean = false
        private set

    fun expand() {
        open = true
    }

    fun collapse() {
        open = false
    }

    fun toggle() {
        open = !open
    }

    /** 접혀 있으면 `true` — 목록 줄을 그리지 않는 자리. */
    val collapsed: Boolean get() = !open
}

/**
 * 화면을 다시 그려도 남는 목록 접기 상태 (v4.8.4) — 이름(키)마다 [GemsListFold] 하나.
 *
 * 홈·매매·분석처럼 화면 객체를 매번 새로 만드는 곳에서도 접어 둔 상태가 유지된다.
 */
internal object GemsFolds {
    private val folds = HashMap<String, GemsListFold>()

    fun of(key: String): GemsListFold = folds.getOrPut(key) { GemsListFold() }
}

/**
 * 긴 목록 카드의 펼치기/접기 단추 글자 (v4.8.4).
 *
 * 화면과 단위 시험이 같은 글자를 쓰도록 따로 둔다 — 접힘 `목록 펼치기 ▼ · N종목`,
 * 펼침 `목록 접기 ▲`.
 */
internal object GemsScanList {
    fun toggleLabel(open: Boolean, total: Int, noun: String = "목록"): String {
        val head = if (open) noun + " 접기 ▲" else noun + " 펼치기 ▼"
        return if (total > 0) head + "   ·   " + GemsJson.group(total.toLong()) + "종목" else head
    }
}

internal class GemsScanUi(
    act: Activity,
    val box: LinearLayout,
    val data: GemsDeskData,
    val state: GemsScanState,
    val redraw: () -> Unit
) : GemsDeskUi(act) {

    private val red = 0xffb4232f.toInt()

    // ------------------------------------------------------------ 공통 조각

    private fun LinearLayout.chips(options: List<String>, selected: Int, pick: (Int) -> Unit) {
        val line = row()
        options.forEachIndexed { index, label ->
            val on = index == selected
            val chip = TextView(a).apply {
                text = label
                textSize = 12f
                gravity = Gravity.CENTER
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(if (on) white else sub)
                // v4.8.5 D안 — 고른 칩은 다크 네이비 알약, 나머지는 순백 테두리 알약
                background = if (on) bg(GemsD.NAVY, 99) else bg(GemsD.CARD, 99, GemsD.BORDER)
                minHeight = dp(36)
                setPadding(dp(12), dp(4), dp(12), dp(4))
                isClickable = true
                setOnClickListener { pick(index) }
            }
            line.addView(chip, LinearLayout.LayoutParams(-2, -2).apply {
                marginEnd = dp(4)
                topMargin = dp(4)
            })
        }
    }

    private fun queryRow(hint: String, expand: () -> Unit) {
        val line = box.row()
        val input = EditText(a).apply {
            this.hint = hint
            setText(state.query)
            setTextColor(ink)
            setHintTextColor(sub)
            textSize = 13f
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = bg(GemsD.CARD, 16, GemsD.BORDER)
            setPadding(dp(12), 0, dp(4), 0)
        }
        line.addView(input, LinearLayout.LayoutParams(0, dp(42), 3f).apply {
            topMargin = dp(6)
            marginEnd = dp(6)
        })
        val go = line.action("검색", true) {
            state.query = input.text.toString().trim()
            // v4.8.4 — 검색어를 직접 넣어 조회했으면 그 화면의 목록을 펼쳐 결과를 바로 보여 준다.
            expand()
            redraw()
        }
        input.setOnEditorActionListener { _, _, _ ->
            go.performClick()
            true
        }
    }

    /**
     * v4.8.4 — 긴 목록 카드의 공통 접기/펼치기. 단추를 붙이고, **펼쳐져 있으면 true**.
     * 접힌 카드는 요약 줄과 단추만 남아 아래 카드가 바로 보인다.
     */
    private fun LinearLayout.listToggle(key: String, total: Int, noun: String = "목록"): Boolean {
        val fold = state.fold(key)
        action(GemsScanList.toggleLabel(fold.open, total, noun)) {
            state.toggle(fold)
            redraw()
        }
        return fold.open
    }

    /** 강조 표식 — '★ 3개 검색기 포착 · 유료 AI 분석 대상' 을 D안 알약 배지로 보여 준다(v4.8.3 → v4.8.5). */
    private fun LinearLayout.badge(text: String, color: Int) {
        if (text.isBlank()) return
        val paid = color == teal || text.contains("유료")
        captureBadgeView(text, paid = paid, muted = color == sub || color == GemsD.SUB)
    }

    /** 검색기 포착·유료 분석 배지 글자. 걸리지 않은 종목이면 빈 글자다. */
    private fun captureBadge(bits: Int, paid: Boolean): String = GemsCapture.badge(bits, paid)

    /** 종목 줄 — 코드가 6자리면 누르면 차트·판단 근거가 열린다(읽기 전용). */
    private fun stockLine(
        container: LinearLayout,
        text: String,
        code: String,
        name: String,
        tone: Int = ink,
        bold: Boolean = false
    ) {
        val view = TextView(a).apply {
            this.text = text
            textSize = 13f
            setTextColor(tone)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, dp(4), 0, dp(3))
            if (bold) setTypeface(typeface, Typeface.BOLD)
            minHeight = dp(38)
            gravity = Gravity.CENTER_VERTICAL
        }
        if (StockFeed.code.matches(code)) {
            view.setOnClickListener { runCatching { StockSheet(a, data, code, name).show() } }
        }
        container.addView(view, LinearLayout.LayoutParams(-1, -2))
    }

    private fun statusChips() {
        val notes = GemsScan.notes(data.closingScan, data.session, data.liveScan, data.funnel)
        if (notes.isEmpty()) return
        val sec = box.section(GemsD.RED_TINT)
        sec.txt(notes.joinToString("   ·   ") { it.label }, 12, red, true)
        if (notes.any { it.code == "LEGACY" }) {
            sec.txt(
                if (data.relayed) "PC(집) 가 검색 이력 블록을 아직 올리지 않았습니다 — 후보 목록만 보입니다."
                else "검색 이력은 오라클 중계로만 옵니다 — 설정에서 읽는 길을 「오라클 중계」로 바꾸면 보입니다.",
                11, sub
            )
        }
        if (notes.any { it.code == "DATA_CHECK" }) {
            sec.txt("압축(zlib+base64)·JSON 을 풀지 못했거나 종가 대조에 실패했습니다. 값을 지어내지 않습니다.", 11, sub)
        }
    }

    private fun busyLine() {
        if (state.busy) box.txt("불러오는 중… · " + GemsScan.groupLabel(state.pageGroup), 12, sub, true)
    }

    // ------------------------------------------------------------ 1. 종가 검색 전체 결과

    fun closing() {
        val scan = data.closingScan
        val names = GemsScan.mergeNames(scan.names, data.session.names)
        box.section().apply {
            txt("종가 검색 · 전체 결과", 15, ink, true)
            txt("검색일  " + (scan.day ?: "--") + "     판정  " + (data.funnel?.status ?: scan.quality), 13, ink, true)
            txt(
                "검색 " + num(scan.scanned) + "개    ·    시세 제외 " + num(scan.failed) + "개" +
                    "    ·    종가 대조 " + num(scan.coverage) + "개", 13, sub
            )
            txt("포착 " + scan.rows.count { it.matched } + "종목    ·    중복 1~5개 이상  " + GemsScan.overlapText(scan.overlap), 13, blue, true)
            if (scan.packed) txt("큰 목록은 zlib+base64 로 압축돼 왔고, 앱에서 풀어 읽었습니다.", 11, sub)
            if (scan.error != null) {
                txt(
                    if (scan.error == GemsScan.BLOCK_MISSING) "이전 응답 · 종가 전체 결과 블록이 아직 없습니다"
                    else "자료 확인 필요 · " + scan.error,
                    12, GemsD.ORANGE_TEXT, true
                )
            }
        }
        statusChips()

        // v4.8.5 D안 — 최종 압축 후보는 합의 게이지·3인 프로그레스 바가 있는 카드로.
        closingShortlist(scan, names)
        // 다른 날짜 조회도 긴 목록 밑에 깔리지 않게 후보 카드 바로 아래에 둔다.
        remoteBar("close")

        val modes = listOf("전체 종가", "2개 이상", "3개 이상", "5개 중복", "종가 순위", "종가 제외")
        box.section().apply {
            txt("조회 조건", 13, ink, true)
            chips(modes, state.closingMode) { index ->
                state.closingMode = index
                state.closingMin = when (index) { 1 -> 2; 2 -> 3; 3 -> 5; else -> 0 }
                // v4.8.4 — 조건을 바꿔 조회하면 목록을 펼쳐 결과를 바로 보여 준다.
                state.expandClosingList()
                redraw()
            }
            chips(listOf("전체 검색기", "1호", "2호", "3호", "4호", "5호"), state.closingUnit) { index ->
                state.closingUnit = index
                state.expandClosingList()
                redraw()
            }
        }
        queryRow("종목명 또는 6자리 코드") { state.expandClosingList() }

        val filter = GemsScan.Filter(
            query = state.query,
            unit = state.closingUnit,
            minUnits = state.closingMin,
            shortlistOnly = when (state.closingMode) { 4 -> true; 5 -> false; else -> null }
        )
        // v4.8.3 — 검색기에 걸린 종목을 무조건 맨 위로. 중복 많은 순 → 유료 분석 대상 → 거래대금 순.
        val rows = GemsScan.sortClosing(scan, GemsScan.filterClosing(scan, filter))
        closingList(scan, rows, names)

        funnel()
    }

    /**
     * 최종 압축 후보 · 유료 AI 분석 대상 — 종가 검색에서 **맨 먼저** 보이는 카드(v4.8.4).
     * 이 카드가 긴 전체 목록에 밀려 아래로 숨지 않도록 화면 맨 위에 둔다.
     */
    private fun closingShortlist(scan: GemsScan.ClosingScan, names: Map<String, String>) {
        box.txt("최종 압축 후보", 15, ink, true).apply { setPadding(dp(2), dp(12), dp(2), 0) }
        box.txt("유료 AI 분석 대상 · " + scan.shortlist.size + "종목", 11, sub).apply { setPadding(dp(2), 0, dp(2), dp(2)) }
        if (scan.shortlist.isEmpty()) {
            box.section().apply { txt("압축 후보를 받지 못했습니다 · --", 12, sub) }
            return
        }
        val ordered = scan.shortlist.sortedWith(
            compareByDescending<GemsScan.ShortlistRow> { it.rank ?: Long.MIN_VALUE }
        )
        for (item in ordered.take(30)) {
            val name = item.name?.takeIf { it.isNotBlank() } ?: GemsScan.nameOf(names, item.code)
            val cand = data.close.firstOrNull { it.str("symbol") == item.code }
            val review = scan.reviews[item.code]
            val card = box.candidateCard(GemsScorecards.fromShortlist(item, name, review, cand)) {
                if (StockFeed.code.matches(item.code)) StockSheet(a, data, item.code, name).show()
            }
            // v4.8.2 종가 AI 분석(기준 종가 날짜·개별 근거·가격 계획)은 카드 안에 그대로 남긴다.
            review?.let { card.closingReview(it, compact = true) }
            if (review == null) {
                card.txt((item.rank?.let { "순위 " + it + "   ·   " } ?: "") + "종가 " + won(item.close) + "   ·   AI 분석 기록 미수신", 12, sub)
            }
        }
        if (ordered.size > 30) box.txt("위 30종목만 보여 줍니다 · 전체 " + ordered.size + "종목", 11, sub)
    }

    /**
     * 종가 검색 **전체 목록** 카드 (v4.8.4).
     *
     * 기본은 접힘 — 요약(`표시 N종목 / 전체 N종목`, `포착 N 먼저 · 미포착 M 아래`)과
     * `목록 펼치기 ▼` 단추만 남겨 아래 카드가 바로 보이게 한다. 필터·검색어를 바꾸면
     * [GemsScanState.expandClosingList] 로 펼쳐지고, `목록 접기 ▲` 로 다시 접힌다.
     */
    private fun closingList(scan: GemsScan.ClosingScan, rows: List<GemsScan.ClosingRow>, names: Map<String, String>) {
        val matchedRows = rows.filter { it.matched }
        val missedRows = rows.filter { !it.matched }
        val sum = box.section()
        sum.txt("표시 " + rows.size + "종목  /  전체 " + scan.rows.size + "종목", 13, ink, true)
        if (rows.isEmpty()) {
            sum.txt(
                when {
                    scan.rows.isEmpty() && scan.error != null -> "자료 확인 필요 · 종가 전체 결과를 받지 못했습니다."
                    scan.rows.isEmpty() -> "검색 결과 0개 · 아직 받은 종가 결과가 없습니다."
                    else -> "조건에 맞는 종목이 없습니다 · 조건을 바꿔 보세요."
                }, 12, sub
            )
            return
        }
        sum.txt("포착 " + matchedRows.size + "종목 먼저  ·  미포착 " + missedRows.size + "종목 아래", 12, teal, true)
        sum.action(GemsScanList.toggleLabel(state.closingFold.open, rows.size)) {
            state.toggleClosingList()
            redraw()
        }
        if (state.closingFold.collapsed) return

        sum.txt("정렬 · 검색기에 걸린 종목 먼저 → 중복 많은 순 → 유료 분석 대상 → 거래대금 순", 11, sub)

        fun addRow(row: GemsScan.ClosingRow) {
            val name = GemsScan.nameOf(names, row.code)
            val paid = row.code in scan.shortlisted
            val badge = captureBadge(row.bits, paid)
            if (badge.isNotEmpty()) sum.badge(badge, if (paid) teal else blue)
            val ratings = scan.reviews[row.code]?.models?.joinToString("  ·  ") {
                modelName(it.id) + " " + (it.score?.let { score -> "${score}점" } ?: "미수신")
            }.orEmpty()
            val units = row.units.joinToString("·").ifEmpty { "미포착" }
            val overlap = GemsScan.overlapCount(row.bits)
            stockLine(sum,
                name + "  (" + row.code + ")\n" + "종가 " + won(row.close) + "   거래량 " + count(row.volume) +
                    (if (row.amount != null) "   거래대금 " + won(row.amount) else "") +
                    "\n검색기 " + units + (if (overlap > 0) "  (중복 " + overlap + "개)" else "") +
                    (if (ratings.isNotEmpty()) "\n$ratings" else "") +
                    "\n" + (row.reason ?: "이유 미수신") + "   ·   " + clock(row.observed),
                row.code, name,
                if (row.matched) (if (paid) teal else ink) else sub,
                row.matched
            )
        }

        for (row in matchedRows.take(state.showing)) addRow(row)
        if (matchedRows.size > state.showing) {
            sum.action("포착 더 보기 (" + (matchedRows.size - state.showing) + "종목 남음)") {
                state.showing += 40
                redraw()
            }
        }
        if (missedRows.isNotEmpty()) {
            sum.txt("─", 9, 0xffdde5f0.toInt())
            sum.txt("미포착 " + missedRows.size + "종목  ·  검색기에 걸리지 않음", 12, sub, true)
            if (!state.closingShowMissed) {
                sum.action("미포착 보기 (" + missedRows.size + "종목)") {
                    state.closingShowMissed = true
                    state.closingMissedShowing = 40
                    redraw()
                }
            } else {
                for (row in missedRows.take(state.closingMissedShowing)) addRow(row)
                if (missedRows.size > state.closingMissedShowing) {
                    sum.action("미포착 더 보기 (" + (missedRows.size - state.closingMissedShowing) + "종목 남음)") {
                        state.closingMissedShowing += 40
                        redraw()
                    }
                }
                sum.action("미포착 접기") {
                    state.closingShowMissed = false
                    redraw()
                }
            }
        }
        sum.action(GemsScanList.toggleLabel(true, rows.size)) {
            state.toggleClosingList()
            redraw()
        }
    }

    // ------------------------------------------------------------ 2. 장중 누적 포착 · AI 판단

    fun session() {
        val session = data.session
        box.section().apply {
            txt("검색 이력 · 장중 누적", 15, ink, true)
            txt("거래일  " + (session.day ?: "--") + "     authority " + (session.authority ?: "--"), 13, ink, true)
            txt(
                "포착 " + session.symbols + "종목    ·    관측 " + session.hits.size + "건" +
                    "    ·    AI 판단 " + session.reviews.size + "건    ·    6호 뉴스 " + session.news.size + "건", 13, sub
            )
            if (session.packed) txt("누적 목록도 zlib+base64 로 압축돼 옵니다 — 풀어서 읽었습니다.", 11, sub)
            if (session.error != null) {
                txt(
                    if (session.error == GemsScan.BLOCK_MISSING) "이전 응답 · 장중 누적 블록이 아직 없습니다"
                    else "자료 확인 필요 · " + session.error,
                    12, GemsD.ORANGE_TEXT, true
                )
            }
        }
        statusChips()

        val tabs = listOf("누적 포착", "6호 뉴스", "AI 판단", "제외 사유")
        box.section().apply {
            chips(tabs, state.sessionTab) { index ->
                state.sessionTab = index
                state.showing = 40
                state.hitsFold.collapse()
                redraw()
            }
            if (state.sessionTab == 0) {
                chips(listOf("전체 검색기", "1호", "2호", "3호", "4호", "5호"), state.sessionUnit) { index ->
                    state.sessionUnit = index
                    // v4.8.4 — 검색기를 골라 조회하면 누적 목록을 펼쳐 결과를 바로 보여 준다.
                    state.hitsFold.expand()
                    state.showing = 40
                    redraw()
                }
            }
        }
        queryRow("종목명 또는 6자리 코드") {
            state.hitsFold.expand()
            state.showing = 40
        }

        val names = GemsScan.mergeNames(session.names, data.closingScan.names)
        val filter = GemsScan.Filter(query = state.query, unit = if (state.sessionTab == 0) state.sessionUnit else 0)
        when (state.sessionTab) {
            0 -> hitsList(session, filter, names)
            1 -> newsList(session, names)
            2 -> reviewsList(session, filter, names)
            else -> excludedList(session, names)
        }
        rounds()
        remoteBar(if (state.sessionTab == 2) "reviews" else "hits")
    }

    private fun hitsList(session: GemsScan.Session, filter: GemsScan.Filter, names: Map<String, String>) {
        // v4.8.3 — 중복 포착 수 많은 순 → 거래대금 순 → 최근 관측이 늦은 순.
        val rows = GemsScan.sortHits(GemsScan.filterHits(session, filter))
        val sec = box.section()
        sec.txt(
            "장중 누적 포착 " + rows.size + "건  /  " + session.symbols + "종목" +
                "   ·   최초·최근 시각과 관측 횟수는 서로 다른 관측 기록 기준", 12, ink, true
        )
        if (rows.isEmpty()) {
            sec.txt(
                if (session.error != null) "자료 확인 필요 · 누적 포착을 받지 못했습니다."
                else "검색 결과 0개 · 오늘 장중 누적 포착이 아직 없습니다.", 12, sub
            )
            return
        }
        // v4.8.4 — 긴 누적 목록은 기본 접힘. 검색기 칩·검색어로 조회하면 펼쳐진다.
        sec.action(GemsScanList.toggleLabel(state.hitsFold.open, rows.size, "누적 목록")) {
            state.toggle(state.hitsFold)
            redraw()
        }
        if (state.hitsFold.collapsed) return
        sec.txt("정렬 · 중복 포착 많은 순 → 거래대금 순 → 최근 관측이 늦은 순", 11, sub)
        for (row in rows.take(state.showing)) {
            val name = GemsScan.nameOf(names, row.code)
            val badge = captureBadge(row.combined, false)
            if (badge.isNotEmpty()) sec.badge(badge, if (GemsScan.overlapCount(row.combined) >= 2) blue else sub)
            val recent = if (row.recentUnits.isNotEmpty() && row.recentUnits != row.units)
                "   ·   최근 " + row.recentUnits.joinToString("·") else ""
            stockLine(sec,
                name + "  (" + row.code + ")   " + (row.venue ?: "--") + "\n" +
                    "최초 " + clock(row.first) + " " + won(row.initial) + "  →  최근 " + clock(row.last) + " " + won(row.price) + "\n" +
                    "검색기 " + row.units.joinToString("·").ifEmpty { "--" } + recent +
                    "   ·   관측 " + count(row.seen) + "회   ·   최근 대금 " + won(row.amount),
                row.code, name, ink, true
            )
        }
        if (rows.size > state.showing) {
            sec.action("더 보기 (" + (rows.size - state.showing) + "건 남음)") {
                state.showing += 40
                redraw()
            }
        }
    }

    private fun newsList(session: GemsScan.Session, names: Map<String, String>) {
        val sec = box.section()
        sec.txt("6호 단독 뉴스 " + session.news.size + "건  ·  적격 기사와 실제 진입 승인은 다릅니다", 12, ink, true)
        if (session.news.isEmpty()) {
            sec.txt("6호 뉴스 기록이 없습니다 · --", 12, sub)
            return
        }
        if (!sec.listToggle("news", session.news.size, "뉴스 목록")) return
        val term = state.query.trim().lowercase()
        for (row in session.news.filter {
            term.isEmpty() || it.code.lowercase().contains(term) ||
                GemsScan.nameOf(names, it.code).lowercase().contains(term) ||
                (it.title ?: "").lowercase().contains(term)
        }.take(state.showing)) {
            val name = GemsScan.nameOf(names, row.code)
            stockLine(sec,
                name + "  (" + row.code + ")   " + (row.status ?: "처리 미수신") + "\n" +
                    (row.title ?: "제목 미수신") + "\n" + clock(row.published),
                row.code, name, ink, true
            )
        }
    }

    private fun reviewsList(session: GemsScan.Session, filter: GemsScan.Filter, names: Map<String, String>) {
        val rows = GemsScan.filterReviews(session, filter).sortedByDescending { it.updated ?: "" }
        val sec = box.section()
        sec.txt("AI 판단 이력 " + rows.size + "건  ·  점수는 그때 받은 값, 합의와 개별 응답을 구분합니다", 12, ink, true)
        if (rows.isEmpty()) {
            sec.txt(
                if (session.error != null) "자료 확인 필요 · AI 판단 이력을 받지 못했습니다."
                else "AI 판단 기록이 없습니다 · --", 12, sub
            )
            return
        }
        if (!sec.listToggle("reviews", rows.size, "AI 판단 목록")) return
        for (review in rows.take(state.showing)) {
            val name = review.name ?: GemsScan.nameOf(names, review.symbol)
            val head = column()
            sec.addView(head)
            head.txt(
                name + "  (" + review.symbol + ")   " + (review.state ?: "상태 미수신") +
                    if (review.opinionOnly) "   ·   개별 응답(합의 아님)" else "   ·   " + (review.phase ?: "기록"),
                13, ink, true
            )
            head.txt("기록 " + clock(review.updated ?: review.foundAt), 11, sub)
            if (review.isClosing) {
                head.closingReview(review)
                if (StockFeed.code.matches(review.symbol)) {
                    head.action("차트 보기  ›") { StockSheet(a, data, review.symbol, name).show() }
                }
                continue
            }
            if (review.models.isEmpty()) head.txt("모델별 점수 미수신", 12, sub)
            for (model in review.models) {
                head.txt(
                    "· " + modelName(model.id) + "   " + (model.score?.let { it.toString() + "점" } ?: "--"),
                    12, blue, true
                )
                model.reason?.let { head.txt("   근거  " + it, 12) }
                val plan = model.tradePlan ?: review.tradePlan
                head.txt("   계획  " + (plan ?: "기록 없음"), 12, sub)
            }
            if (review.opinionOnly) {
                head.txt("이 건은 그 종목의 개별 응답입니다 — 3인 합의로 세지 않습니다.", 11, sub)
            } else {
                val merged = GemsConsensus.merge(
                    review.symbol,
                    review.models.associate { it.id to GemsJson.ModelScore(it.id, it.score, listOfNotNull(it.reason), emptyList()) },
                    data.aiScore(review.symbol)
                )
                head.txt("합의  " + GemsConsensus.agreement(merged).label + "   (" + merged.countText() + ")", 12, teal, true)
            }
            if (StockFeed.code.matches(review.symbol)) {
                head.action((name) + "  ·  차트와 지금 판단  ›") { StockSheet(a, data, review.symbol, name).show() }
            }
            sec.txt("─", 9, 0xffdde5f0.toInt())
        }
        if (rows.size > state.showing) {
            sec.action("더 보기 (" + (rows.size - state.showing) + "건 남음)") {
                state.showing += 40
                redraw()
            }
        }
    }

    private fun excludedList(session: GemsScan.Session, names: Map<String, String>) {
        val sec = box.section()
        sec.txt("제외 사유 " + session.excluded.size + "종목  ·  제일 먼저 적용된 사유", 12, ink, true)
        if (session.excluded.isEmpty()) {
            sec.txt("제외 사유 기록이 없습니다 · --", 12, sub)
            return
        }
        if (!sec.listToggle("excluded", session.excluded.size, "제외 목록")) return
        val term = state.query.trim().lowercase()
        for ((code, reason) in session.excluded.filter {
            term.isEmpty() || it.key.lowercase().contains(term) ||
                GemsScan.nameOf(names, it.key).lowercase().contains(term)
        }.entries.take(state.showing)) {
            val name = GemsScan.nameOf(names, code)
            stockLine(sec, name + "  (" + code + ")   " + reason, code, name, sub)
        }
    }

    // ------------------------------------------------------------ 3. 지금 장중

    fun live() {
        val live = data.liveScan
        box.section().apply {
            txt("지금 장중 실시간 포착", 15, ink, true)
            txt(
                "거래일  " + (live.day ?: "--") + "     ttl " + (live.ttl?.let { it.toString() + "초" } ?: "--") +
                    "     authority " + (live.authority ?: "--"), 13, ink, true
            )
            txt("현재 포착 " + live.rows.size + "종목  ·  ttl 이 지나면 현재 목록에서만 빠집니다(과거 기록은 남습니다)", 12, sub)
            if (live.error != null) {
                txt(
                    if (live.error == GemsScan.BLOCK_MISSING) "이전 응답 · 실시간 포착(live_scan) 블록이 아직 없습니다"
                    else "자료 확인 필요 · " + live.error,
                    12, GemsD.ORANGE_TEXT, true
                )
            }
        }
        statusChips()
        val now = java.time.LocalDateTime.now(seoul)
        val sec = box.section()
        if (live.rows.isEmpty()) {
            sec.txt(
                if (live.error != null) "자료 확인 필요 · 실시간 포착을 받지 못했습니다."
                else "지금 포착된 종목이 없습니다 (장 시간이 아니면 정상입니다).", 12, sub
            )
            return
        }
        val names = GemsScan.mergeNames(data.session.names, data.closingScan.names)
        // v4.8.3 — 중복 포착 수 많은 순 → 거래대금 순 → 관측이 늦은 순.
        val rows = GemsScan.sortLive(live.rows)
        // v4.8.4 — 포착 종목 목록은 기본 접힘. 요약(현재 포착·유료 분석)을 먼저 보여 준다.
        sec.action(GemsScanList.toggleLabel(state.liveFold.open, rows.size, "실시간 목록")) {
            state.toggle(state.liveFold)
            redraw()
        }
        if (state.liveFold.collapsed) return
        sec.txt("정렬 · 중복 포착 많은 순 → 거래대금 순 → 관측 최신 순", 11, sub)
        for (row in rows.take(state.showing)) {
            val name = GemsScan.nameOf(names, row.code)
            val observed = row.observed?.kst()
            val age = observed?. let { java.time.Duration.between(it, now).seconds }
            val ttl = live.ttl ?: 90
            val stale = age != null && (age < 0 || age > ttl)
            val badge = captureBadge(row.bits, false)
            if (badge.isNotEmpty()) sec.badge(badge, if (stale) sub else if (GemsScan.overlapCount(row.bits) >= 2) blue else teal)
            stockLine(sec,
                name + "  (" + row.code + ")   " + (row.venue ?: "--") +
                    (if (stale) "   ·   이전 관측(실시간 아님)" else "   ·   실시간") + "\n" +
                    "체결 " + clock(row.tradedAt) + "   " + won(row.price) + "   대금 " + won(row.amount) + "\n" +
                    "검색기 " + row.units.joinToString("·").ifEmpty { "--" } + "   ·   관측 " + clock(row.observed),
                row.code, name,
                if (stale) sub else ink, !stale
            )
        }
        if (rows.size > state.showing) {
            sec.action("실시간 더 보기 (" + (rows.size - state.showing) + "종목 남음)") {
                state.showing += 40
                redraw()
            }
        }
    }

    // ------------------------------------------------------------ 4. 전체 포착 ⟷ 유료 분석

    fun funnel() {
        val funnel = data.funnel
        val ops = data.opsFunnel
        val sec = box.section()
        sec.txt("매수 진행   ·   검색 → 판단 → 주문 → 체결", 15, ink, true)
        if (ops == null) {
            sec.txt("유료 분석 구분(funnel) 값을 받지 못했습니다 · --", 12, sub)
            return
        }
        sec.txt("단계마다 기준 시각이 다릅니다 — 장전 계획이 남아 있을 수 있습니다.", 11, sub)
        // v4.9.0 — 7단계 수. 값이 없는 단계는 `--` 로 두고 0과 구분한다.
        for (stage in ops.stages()) {
            val line = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(5), 0, dp(5)) }
            line.addView(TextView(a).apply {
                text = stage.label; textSize = 13f; setTextColor(ink); setTypeface(typeface, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1.2f)
            })
            line.addView(TextView(a).apply {
                text = if (stage.count == null) "--" else GemsJson.group(stage.count) + (if (stage.key == "fills") "주" else "개")
                textSize = 15f; setTextColor(if (stage.count == null) sub else blue); setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.END; layoutParams = LinearLayout.LayoutParams(0, -2, 0.5f)
            })
            line.addView(TextView(a).apply {
                text = stage.note; textSize = 10.5f; setTextColor(sub)
                gravity = Gravity.END; layoutParams = LinearLayout.LayoutParams(0, -2, 1.3f)
            })
            sec.addView(line)
        }
        sec.txt(
            "기준   종가 " + (ops.closingDay ?: "--") + "   ·   장중 누적 " + count(ops.dailyHits) + "종목   ·   지금 장중 " + count(ops.recent) + "종목",
            12, sub, true
        )
        sec.txt(
            "유료 AI 분석   보냄 " + count(ops.dispatched) + " / 한도 " + (ops.analysisLimit?.toString() ?: "--") +
                (if (ops.limitReached) "   ·   한도 도달(순위는 계속 표시)" else ""),
            12, if (ops.limitReached) red else ink, true
        )
        ops.affordable?.let { sec.txt("매수 하단 1주 현금 충족   " + it + "개   ·   30초 내 대조 진액 기준(비용 전)", 12, sub) }
        ops.errors?.let { sec.txt("시세 제외 " + it + "종목", 12, sub) }
        ops.status?.let { sec.txt("판정   " + it + "   ·   " + clock(ops.updated), 12, sub) }
        if (funnel != null && funnel.overlap.isNotEmpty()) {
            sec.txt("검색기 중복   " + GemsScan.overlapText(funnel.overlap), 12, sub)
        }
        val blockers = data.status.str("blockers")
        if (blockers.isNotBlank()) sec.txt("막는 사유   " + blockers, 12, red, true)
        if (ops.rejected.isNotEmpty()) {
            val more = column()
            more.visibility = View.GONE
            sec.addView(more)
            sec.action("제외 사유별 수 보기") {
                more.visibility = if (more.visibility == View.GONE) View.VISIBLE else View.GONE
            }
            for (cut in ops.rejected.take(20)) more.txt(cut.first + "    " + count(cut.second) + "종목", 12, sub)
        }
        // v4.9.0 — 단계별 종목과 보류 사유. 체결→주문→진입 허용→보류→대기 순으로 한 곳에만 센다.
        val stages = data.stages
        if (stages.isEmpty()) {
            sec.txt("받은 후보가 없어 단계별 종목을 그릴 수 없습니다 · --", 12, sub)
            return
        }
        sec.txt("단계별 종목  " + stages.size + "개  ·  중복 없이 한 단계에만", 13, ink, true)
        if (!sec.listToggle("funnel-stages", stages.size, "단계별 종목")) return
        val order = listOf("체결", "주문", "진입 허용", "매수 보류", "판단 완료", "분석 대기")
        for (stage in order) {
            val group = stages.filter { it.stage == stage }
            if (group.isEmpty()) continue
            sec.txt(stage + "   " + group.size + "종목", 13, when (stage) {
                "진입 허용" -> teal
                "매수 보류" -> GemsD.ORANGE_TEXT
                "주문", "체결" -> blue
                else -> sub
            }, true)
            for (row in group.take(12)) {
                val reference = if (row.referenceOnly) "   ·   참고용" else ""
                stockLine(
                    sec,
                    (row.name ?: row.symbol) + "  (" + row.symbol + ")" + reference +
                        (row.note?.takeIf { it.isNotBlank() }?.let { "\n" + it } ?: ""),
                    row.symbol, row.name ?: "",
                    if (row.referenceOnly) sub else ink, false
                )
            }
            if (group.size > 12) sec.txt("   위 12종목만 표시 · 남은 " + (group.size - 12) + "종목", 11, sub)
        }
    }

    /**
     * 검색기별 **회차 기록** — `search_history.rows`(`{count, day, qualified, searcher, time, kind}`).
     * 날짜·검색기·종목 조건으로 좁혀 볼 수 있다(오라클 날짜별 API 가 없어도 오늘 올라온 회차는 보인다).
     */
    private fun rounds() {
        val rows = data.history
        val sec = box.section()
        sec.txt("검색기별 회차 기록 " + rows.size + "줄", 13, ink, true)
        if (rows.isEmpty()) {
            sec.txt("회차 기록을 받지 못했습니다 · --", 12, sub)
            return
        }
        if (!sec.listToggle("rounds", rows.size, "회차 기록")) return
        val days = rows.mapNotNull { it.str("day").ifBlank { null } }.distinct()
        if (days.isNotEmpty()) {
            sec.chips(listOf("전체 날짜") + days.take(8), state.roundDay + 1) { index ->
                state.roundDay = index - 1
                redraw()
            }
        }
        val chosen = if (state.roundDay >= 0) days.getOrNull(state.roundDay) else null
        val term = state.query.trim().lowercase()
        val shown = rows.filter { row ->
            (chosen == null || row.str("day") == chosen) &&
                (term.isEmpty() || row.str("searcher").lowercase().contains(term) || row.str("day").contains(term))
        }
        sec.txt(
            (chosen ?: "모든 날짜") + "   ·   " + shown.size + "줄" +
                (if (chosen == null && state.roundDay >= 0) "   ·   고른 날짜가 목록에 없습니다" else ""),
            12, sub, true
        )
        for (row in shown.take(40)) {
            sec.txt(
                row.str("day").ifBlank { "--" } + "   " + clock(row.str("time")) + "   " + row.str("searcher").ifBlank { "검색기 미수신" } +
                    "   ·   검색 " + count(row.num("count")?.toLong()) + "건   적격 " + (row.num("qualified")?.toLong()?.toString() ?: "--") +
                    (row.str("kind").ifBlank { "" }.let { if (it.isEmpty()) "" else "   ·   " + it }),
                12, ink
            )
        }
    }

    // ------------------------------------------------------------ 5. 날짜별 조회

    private fun remoteBar(group: String) {
        val sec = box.section(GemsD.TRACK_WARM)
        sec.txt("다른 날짜 · 검색 이력 조회 (보기 전용)", 13, ink, true)
        sec.txt("오라클 /api/gems/scan-log · PC /api/v1/swing/scan-log — 서버가 아직 없으면 그 사실을 그대로 보여 줍니다.", 11, sub)
        val bar = sec.row()
        bar.action(if (state.days.isEmpty()) "날짜 불러오기" else "날짜 새로 고침") { loadDays(group) }
        bar.action("닫기") {
            state.page = null
            state.pageError = null
            redraw()
        }
        state.daysError?.let { sec.txt("날짜 조회 실패 · " + it.take(200), 12, red) }
        if (state.days.isNotEmpty()) {
            sec.txt("기록이 있는 날짜", 12, ink, true)
            sec.chips(state.days.take(12), state.days.indexOf(state.day)) { index ->
                state.page = null
                state.pageError = null
                loadPage(state.days[index], group)
            }
        }
        busyLine()
        state.pageError?.let { sec.txt("이력 조회 실패 · " + it.take(220), 12, red) }
        val page = state.page
        if (page != null) pageSection(sec, page, page.group ?: group)
    }

    private fun pageSection(sec: LinearLayout, page: GemsScan.Page, group: String) {
        sec.txt(
            (page.day ?: "--") + "  ·  " + GemsScan.groupLabel(group) +
                "  ·  " + page.size + "건  /  전체 " + count(page.total) +
                (if (page.offset != null && page.offset != 0L) "  ·  " + page.offset + "부터" else ""),
            12, ink, true
        )
        sec.txt("읽은 길 " + state.pageVia, 11, sub)
        if (page.overlap.isNotEmpty()) sec.txt("중복 " + GemsScan.overlapText(page.overlap) + "   ·   대조 " + count(page.coverage), 11, sub)
        // v4.8.4 — 날짜별 이력도 기본 접힘. 요약만 보고 필요할 때 펼친다.
        if (!sec.listToggle("page-" + group, page.size, "이력 목록")) return
        when (group) {
            "close" -> {
                // v4.8.3 — 이 날짜의 종착 목록도 걸린 종목을 맨 위로.
                val rows = GemsScan.sortClosing(GemsScan.closingRows(page))
                if (rows.isEmpty()) sec.txt("이 날짜의 종가 결과가 없습니다.", 12, sub)
                for (row in rows.take(state.showing.coerceAtMost(60))) {
                    val name = GemsScan.nameOf(page.names, row.code)
                    val badge = captureBadge(row.bits, false)
                    if (badge.isNotEmpty()) sec.badge(badge, if (row.matched) blue else sub)
                    stockLine(sec,
                        name + "  (" + row.code + ")   종가 " + won(row.close) + "   검색기 " +
                            row.units.joinToString("·").ifEmpty { "미포착" } + "\n" + (row.reason ?: "이유 미수신"),
                        row.code, name, if (row.matched) ink else sub, row.matched
                    )
                }
            }
            "hits" -> {
                val rows = GemsScan.sortHits(GemsScan.hitRows(page))
                if (rows.isEmpty()) sec.txt("이 날짜의 누적 포착이 없습니다.", 12, sub)
                for (row in rows.take(state.showing.coerceAtMost(60))) {
                    val name = GemsScan.nameOf(page.names, row.code)
                    val badge = captureBadge(row.combined, false)
                    if (badge.isNotEmpty()) sec.badge(badge, if (GemsScan.overlapCount(row.combined) >= 2) blue else sub)
                    stockLine(sec,
                        name + "  (" + row.code + ")   최초 " + clock(row.first) + " → 최근 " + clock(row.last) +
                            "\n" + won(row.initial) + " → " + won(row.price) + "   검색기 " +
                            row.units.joinToString("·").ifEmpty { "--" } + "   관측 " + count(row.seen) + "회",
                        row.code, name, ink, true
                    )
                }
            }
            "current" -> {
                val rows = GemsScan.sortLive(GemsScan.liveRows(page))
                if (rows.isEmpty()) sec.txt("이 날짜의 실시간 포착 기록이 없습니다.", 12, sub)
                for (row in rows.take(state.showing.coerceAtMost(60))) {
                    val name = GemsScan.nameOf(page.names, row.code)
                    val badge = captureBadge(row.bits, false)
                    if (badge.isNotEmpty()) sec.badge(badge, if (GemsScan.overlapCount(row.bits) >= 2) blue else teal)
                    stockLine(sec,
                        name + "  (" + row.code + ")   " + (row.venue ?: "--") + "   " + won(row.price) +
                            "   " + row.units.joinToString("·").ifEmpty { "--" } + "   관측 " + clock(row.observed),
                        row.code, name, ink
                    )
                }
            }
            "news" -> {
                val rows = GemsScan.newsRows(page)
                if (rows.isEmpty()) sec.txt("이 날짜의 6호 뉴스가 없습니다.", 12, sub)
                for (row in rows.take(40)) {
                    val name = GemsScan.nameOf(page.names, row.code)
                    stockLine(sec, name + "  (" + row.code + ")   " + (row.status ?: "--") + "\n" + (row.title ?: "--") + "\n" + clock(row.published), row.code, name, ink)
                }
            }
            "reviews" -> {
                val rows = GemsScan.reviewRows(page)
                if (rows.isEmpty()) sec.txt("이 날짜의 AI 판단 기록이 없습니다.", 12, sub)
                for (review in rows.take(30)) {
                    val name = review.name ?: GemsScan.nameOf(page.names, review.symbol)
                    sec.txt(name + "  (" + review.symbol + ")   " + (review.state ?: "--") + (if (review.opinionOnly) "  ·  개별 응답" else ""), 12, ink, true)
                    for (model in review.models) {
                        sec.txt("· " + modelName(model.id) + " " + (model.score?.toString() ?: "--") + "점  " + (model.reason ?: ""), 12)
                        sec.txt("   계획 " + (model.tradePlan ?: review.tradePlan ?: "기록 없음"), 11, sub)
                    }
                }
            }
            "shortlist" -> {
                val rows = GemsScan.shortlistRows(page).sortedWith(
                    compareByDescending<GemsScan.ShortlistRow> { it.rank ?: Long.MIN_VALUE }
                )
                if (rows.isEmpty()) sec.txt("이 날짜의 압축 후보가 없습니다.", 12, sub)
                for (row in rows.take(40)) {
                    val name = row.name ?: GemsScan.nameOf(page.names, row.code)
                    stockLine(sec, name + "  (" + row.code + ")   종가 " + won(row.close) + "   순위 " + (row.rank?.toString() ?: "--"), row.code, name, teal, true)
                }
            }
        }
        if (page.hasMore()) {
            sec.action("다음 " + GemsScanLog.limit(100) + "건") { loadPage(page.day ?: state.day, group, ((page.offset ?: 0L) + page.size).toInt()) }
        }
    }

    private fun loadDays(group: String) {
        if (state.busy) return
        state.busy = true
        state.daysError = null
        val ctx = a.applicationContext
        Bg.start("gems-scan-days") {
            val res = runCatching { GemsScanLog.days(ctx) }.getOrNull()
            a.runOnUiThread {
                state.busy = false
                if (a.isFinishing || a.isDestroyed || !box.isShown) return@runOnUiThread
                when {
                    res == null -> state.daysError = "날짜를 읽지 못했습니다"
                    res.ok -> {
                        state.days = res.days
                        state.daysError = null
                        if (res.days.isNotEmpty()) {
                            val day = state.day.takeIf { it.isNotBlank() && it in res.days } ?: res.days.first()
                            state.day = day
                            loadPage(day, group)
                            return@runOnUiThread
                        }
                        state.daysError = "서버에 기록된 날짜가 없습니다"
                    }
                    else -> state.daysError = res.error
                }
                redraw()
            }
        }
    }

    private fun loadPage(day: String, group: String, offset: Int = 0) {
        if (!GemsScanLog.valid(day, group)) {
            state.pageError = "날짜·그룹 형식이 올바르지 않습니다"
            redraw()
            return
        }
        if (state.busy) return
        state.busy = true
        state.pageError = null
        state.day = day
        state.pageGroup = group
        val ctx = a.applicationContext
        Bg.start("gems-scan-log") {
            val res = runCatching { GemsScanLog.page(ctx, day, group, offset, 60) }.getOrNull()
            a.runOnUiThread {
                state.busy = false
                if (a.isFinishing || a.isDestroyed || !box.isShown) return@runOnUiThread
                if (res == null) state.pageError = "이력을 읽지 못했습니다"
                else if (res.ok && res.page != null) {
                    state.page = res.page
                    state.pageVia = res.via
                    state.pageError = null
                } else {
                    state.page = null
                    state.pageError = res.error ?: "이력을 받지 못했습니다"
                }
                redraw()
            }
        }
    }

    // ------------------------------------------------------------ 값 표시

    private fun num(value: Long?): String = if (value == null) "--" else GemsJson.group(value) + "개"

    private fun count(value: Long?): String = if (value == null) "--" else GemsJson.group(value)

    private fun won(value: Long?): String = if (value == null) "--" else GemsJson.group(value) + "원"

    private fun clock(iso: String?): String {
        if (iso.isNullOrBlank()) return "--"
        val at = iso.kst() ?: return iso
        return at.format(java.time.format.DateTimeFormatter.ofPattern("MM.dd HH:mm:ss"))
    }

    private fun modelName(id: String): String = when (id.trim().uppercase()) {
        "GPT", "OPENAI" -> "GPT"
        "GEMINI", "GOOGLE" -> "Gemini"
        "TAEKONG", "GOLD", "GEUMKONG", "금콩" -> "태콩"
        else -> id
    }
}
