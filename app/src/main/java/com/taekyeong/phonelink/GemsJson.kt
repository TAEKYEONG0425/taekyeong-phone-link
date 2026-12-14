package com.taekyeong.phonelink

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * GEMS 게이트웨이(`gems-quant` `mobile_gateway/`) 응답 해석 (v4.6.0).
 *
 * 이 파일에는 **화면을 만들지 않고 네트워크도 부르지 않는** 순수 함수만 둔다 —
 * 안드로이드 기기 없이 JUnit 으로 검증한다([GemsJsonTest]). 서버 계약은
 * `gems-quant` 의 `docs/MOBILE_GATEWAY_R3_UNITS_KO.md` 와
 * `mobile_app/docs/integration/MOBILE_APP_UNITS_CAPITAL_WIRING_KO.md` 다.
 *
 * 지키는 규칙 (계약과 같은 규칙)
 *  - 없는 값은 `null` 로 두고 화면에서 `--` 로 보여준다. 0 으로 채우지 않는다.
 *  - `status` 가 `UNAVAILABLE`/`STALE` 이면 그 사유(`meta.reasons`)를 함께 남긴다.
 *  - 서버가 준 숫자·문구만 쓴다. 앱이 손익·가능금액을 다시 계산하지 않는다.
 *  - `SEMANTICS_UNVERIFIED`(운용한도가 PC 활성 기록의 정책값)는 검증된 현재값이
 *    아니므로 화면에서 그 사실을 함께 보여준다.
 */
object GemsJson {

    /** 화면이 쓰는 값 한 묶음. [status] 는 OK/STALE/UNAVAILABLE/UNKNOWN. */
    class Fund(
        val status: String,
        val reasons: List<String>,
        val asOf: String?,
        val capKrw: Long?,
        val investedKrw: Long?,
        val reservedKrw: Long?,
        val availableKrw: Long?,
        val realizedToday: Long?,
        val realizedCumulative: Long?,
        val brokerCash: Long?,
        val buyingPower: Long?,
        val costContract: String?,
        val capUnverified: Boolean,
        val availableReason: String?
    )

    class Position(
        val symbol: String,
        val name: String?,
        val quantity: Long?,
        val averagePrice: Long?,
        val currentPrice: Long?,
        val marketValue: Long?,
        val unrealizedPnl: Long?
    )

    class Positions(val status: String, val reasons: List<String>, val items: List<Position>)

    class Unit(
        val unitId: String,
        val strategyName: String,
        val status: String,
        val lastDecision: String?,
        val lastDecisionAt: String?,
        val blockReasons: List<String>,
        val openOrders: Long?,
        val filledQtyToday: Long?,
        val realizedPnlToday: Long?,
        val openPositionQty: Long?
    )

    class Units(
        val status: String,
        val sourceAsOf: String?,
        val reasons: List<String>,
        val items: List<Unit>,
        val semantics: String?
    )

    class Candidate(
        val id: String?,
        val symbol: String,
        val name: String?,
        val lane: String?,
        val searchers: List<String>,
        val sources: List<String>,
        val signalStatus: String?,
        val observedAt: String?,
        val period: String?,
        val active: Boolean?
    )

    class Candidates(val status: String, val reasons: List<String>, val items: List<Candidate>)

    class News(
        val id: String?,
        val title: String,
        val summary: String?,
        val sourceName: String?,
        val sourceUrl: String?,
        val publishedAt: String?,
        val symbol: String?,
        val category: String?
    )

    class NewsFeed(val status: String, val reasons: List<String>, val items: List<News>, val total: Int?)

    class Order(
        val id: String?,
        val symbol: String,
        val name: String?,
        val side: String?,
        val quantity: Long?,
        val price: Long?,
        val filledQuantity: Long?,
        val avgFillPrice: Long?,
        val status: String?,
        val at: String?
    )

    class Fill(
        val symbol: String,
        val name: String?,
        val side: String?,
        val quantity: Long?,
        val price: Long?,
        val at: String?
    )

    /** 긴급정지(`/api/v1/stop-only/status` + `full_stop`). [haltLatched] `null` 은 '모른다'다. */
    class Stop(
        val registered: Boolean?,
        val mode: String?,
        val operational: Boolean?,
        val haltLatched: Boolean?,
        val latchedAt: String?,
        val killState: String?,
        val reason: String?,
        val error: String?
    )

    // ------------------------------------------------------------ 기본 값

    private fun objectOrNull(text: String?): JSONObject? = try {
        if (text.isNullOrBlank()) null else JSONObject(text)
    } catch (t: Throwable) {
        null
    }

    private fun obj(parent: JSONObject?, key: String): JSONObject? = parent?.optJSONObject(key)

    private fun array(parent: JSONObject?, key: String): JSONArray? = parent?.optJSONArray(key)

    private fun text(parent: JSONObject?, key: String): String? {
        val value = parent?.opt(key) ?: return null
        if (value is String) return value.trim().ifEmpty { null }
        return null
    }

    /** 숫자 또는 숫자 문자열. JSON 의 1000000.0 도 정수로 반올림한다. */
    fun number(parent: JSONObject?, key: String): Long? {
        if (parent == null || !parent.has(key)) return null
        val value = parent.opt(key) ?: return null
        return when (value) {
            is Number -> value.toDouble().let { d ->
                if (d.isNaN() || d.isInfinite()) null else Math.round(d)
            }
            is String -> value.trim().replace(",", "").toBigDecimalOrNull()?.setScale(0, java.math.RoundingMode.HALF_UP)?.toLong()
            else -> null
        }
    }

    /** `{value, status, source, as_of, reason}` 한 칸의 값. 값 칸이 그냥 숫자여도 읽는다. */
    fun valueOf(parent: JSONObject?, key: String): Long? {
        if (parent == null || !parent.has(key)) return null
        val node = parent.opt(key)
        if (node is JSONObject) return number(node, "value")
        return number(parent, key)
    }

    private fun reasonOf(parent: JSONObject?, key: String): String? =
        obj(parent, key)?.let { text(it, "reason") }

    private fun statusOf(parent: JSONObject?, key: String, fallback: String): String =
        (obj(parent, key)?.let { text(it, "status") } ?: text(parent, key) ?: fallback).uppercase()

    fun reasons(parent: JSONObject?): List<String> {
        val out = ArrayList<String>()
        val rows = parent?.optJSONArray("reasons") ?: return out
        for (i in 0 until rows.length()) {
            val value = rows.opt(i)
            if (value is String && value.isNotBlank()) out.add(value)
        }
        return out
    }

    private fun metaStatus(root: JSONObject?): String =
        (text(obj(root, "meta"), "status") ?: text(root, "status") ?: "UNKNOWN").uppercase()

    private fun metaReasons(root: JSONObject?): List<String> = reasons(obj(root, "meta"))

    private fun strings(parent: JSONObject?, key: String): List<String> {
        val rows = array(parent, key) ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until rows.length()) {
            val value = rows.opt(i)
            if (value is String && value.isNotBlank()) out.add(value)
        }
        return out
    }

    // ------------------------------------------------------------ 자금·계좌

    fun funding(text: String?): Fund? {
        val root = objectOrNull(text) ?: return null
        val cap = obj(root, "account_cap_krw")
        val realizedToday = obj(root, "realized_pnl_today")
        val status = metaStatus(root)
        return Fund(
            status = status,
            reasons = metaReasons(root),
            asOf = text(obj(root, "meta"), "source_as_of") ?: text(obj(root, "meta"), "as_of"),
            capKrw = number(cap, "value"),
            investedKrw = valueOf(root, "invested_krw"),
            reservedKrw = valueOf(root, "reserved_order_krw"),
            availableKrw = valueOf(root, "available_krw"),
            realizedToday = number(realizedToday, "value"),
            realizedCumulative = valueOf(root, "realized_pnl_cumulative"),
            brokerCash = valueOf(root, "broker_cash"),
            buyingPower = valueOf(root, "broker_buying_power"),
            costContract = text(root, "cost_contract_status"),
            capUnverified = text(cap, "status")?.uppercase() == "SEMANTICS_UNVERIFIED",
            availableReason = text(obj(root, "available_krw"), "reason")
                ?: text(realizedToday, "reason")
        )
    }

    fun positions(text: String?): Positions {
        val root = objectOrNull(text) ?: return Positions("UNKNOWN", listOf("RESPONSE_UNREADABLE"), emptyList())
        val rows = array(root, "items") ?: JSONArray()
        val items = ArrayList<Position>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val symbol = text(row, "symbol") ?: continue
            items.add(
                Position(
                    symbol = symbol,
                    name = text(row, "name"),
                    quantity = valueOf(row, "quantity"),
                    averagePrice = valueOf(row, "average_price"),
                    currentPrice = valueOf(row, "current_price"),
                    marketValue = valueOf(row, "market_value"),
                    unrealizedPnl = valueOf(row, "unrealized_pnl")
                )
            )
        }
        return Positions(metaStatus(root), metaReasons(root), items)
    }

    // ------------------------------------------------------------ 호기

    fun units(text: String?): Units {
        val root = objectOrNull(text)
            ?: return Units("UNKNOWN", null, listOf("RESPONSE_UNREADABLE"), emptyList(), null)
        val rows = array(root, "units") ?: JSONArray()
        val items = ArrayList<Unit>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val unitId = text(row, "unit_id") ?: continue
            items.add(
                Unit(
                    unitId = unitId,
                    strategyName = text(row, "strategy_name") ?: "",
                    status = (text(row, "status") ?: "UNKNOWN").uppercase(),
                    lastDecision = text(row, "last_decision"),
                    lastDecisionAt = text(row, "last_decision_at"),
                    blockReasons = strings(row, "block_reasons"),
                    openOrders = number(row, "open_orders_count"),
                    filledQtyToday = number(row, "filled_qty_today"),
                    realizedPnlToday = number(row, "realized_pnl_today"),
                    openPositionQty = number(row, "open_position_qty")
                )
            )
        }
        val semantics = text(obj(obj(root, "meta"), "semantics"), "status")
        return Units(
            status = (text(root, "status") ?: metaStatus(root)).uppercase(),
            sourceAsOf = text(root, "source_as_of"),
            reasons = metaReasons(root),
            items = items,
            semantics = semantics
        )
    }

    // ------------------------------------------------------------ 후보·뉴스

    fun candidates(text: String?): Candidates {
        val root = objectOrNull(text) ?: return Candidates("UNKNOWN", listOf("RESPONSE_UNREADABLE"), emptyList())
        val rows = array(root, "items") ?: JSONArray()
        val items = ArrayList<Candidate>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val symbol = text(row, "symbol") ?: continue
            val searchers = LinkedHashSet<String>()
            searchers.addAll(strings(row, "matched_searchers"))
            text(row, "searcher")?.let { searchers.add(it) }
            items.add(
                Candidate(
                    id = text(row, "id") ?: text(row, "lifecycle_id"),
                    symbol = symbol,
                    name = text(row, "name"),
                    lane = text(row, "lane"),
                    searchers = searchers.toList(),
                    sources = strings(row, "sources"),
                    signalStatus = text(row, "signal_status"),
                    observedAt = text(row, "observed_at"),
                    period = text(row, "period"),
                    active = row.opt("active") as? Boolean
                )
            )
        }
        return Candidates(metaStatus(root), metaReasons(root), items)
    }

    fun news(text: String?, limit: Int = 20): NewsFeed {
        val root = objectOrNull(text) ?: return NewsFeed("UNKNOWN", listOf("RESPONSE_UNREADABLE"), emptyList(), null)
        val rows = array(root, "items") ?: JSONArray()
        val items = ArrayList<News>()
        for (i in 0 until rows.length()) {
            if (items.size >= limit) break
            val row = rows.optJSONObject(i) ?: continue
            val title = text(row, "title") ?: continue
            items.add(
                News(
                    id = text(row, "id"),
                    title = title,
                    summary = text(row, "summary"),
                    sourceName = text(row, "source_name"),
                    sourceUrl = text(row, "source_url"),
                    publishedAt = text(row, "published_at"),
                    symbol = text(row, "symbol"),
                    category = text(row, "category")
                )
            )
        }
        return NewsFeed(metaStatus(root), metaReasons(root), items, number(obj(root, "meta"), "total_items")?.toInt())
    }

    // ------------------------------------------------------------ 주문·체결

    fun orders(text: String?): List<Order> {
        val root = objectOrNull(text) ?: return emptyList()
        val rows = array(root, "internal_orders") ?: JSONArray()
        val out = ArrayList<Order>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val symbol = text(row, "symbol") ?: continue
            out.add(
                Order(
                    id = text(row, "display_id") ?: text(row, "client_order_id") ?: text(row, "broker_order_id"),
                    symbol = symbol,
                    name = text(row, "name"),
                    side = text(row, "side"),
                    quantity = number(row, "quantity"),
                    price = number(row, "price"),
                    filledQuantity = number(row, "filled_quantity"),
                    avgFillPrice = number(row, "avg_fill_price"),
                    status = text(row, "status"),
                    at = text(row, "created_at") ?: text(row, "updated_at")
                )
            )
        }
        return out
    }

    fun fills(text: String?): List<Fill> {
        val root = objectOrNull(text) ?: return emptyList()
        val rows = array(root, "internal_fills") ?: JSONArray()
        val out = ArrayList<Fill>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val symbol = text(row, "symbol") ?: continue
            out.add(
                Fill(
                    symbol = symbol,
                    name = text(row, "name"),
                    side = text(row, "side"),
                    quantity = number(row, "quantity"),
                    price = number(row, "price"),
                    at = text(row, "filled_at") ?: text(row, "created_at")
                )
            )
        }
        return out
    }

    /** 주문/체결 응답의 원장 상태 — 목록이 비었을 때 '없음'과 '못 읽음'을 가른다. */
    fun ledgerStatus(text: String?, key: String): String? {
        val root = objectOrNull(text) ?: return null
        return text(obj(root, key), "status")?.uppercase()
    }

    fun ledgerReasons(text: String?, key: String): List<String> {
        val root = objectOrNull(text) ?: return emptyList()
        val meta = obj(root, key)
        val out = ArrayList<String>(reasons(meta))
        text(meta, "reason")?.let { out.add(it) }
        return out
    }

    // ------------------------------------------------------------ 긴급정지

    fun stop(text: String?): Stop {
        val root = objectOrNull(text)
            ?: return Stop(null, null, null, null, null, null, null, "RESPONSE_UNREADABLE")
        val full = obj(root, "full_stop")
        val latched = root.opt("halt_latched") as? Boolean
            ?: full?.opt("halt_latched") as? Boolean
        return Stop(
            registered = root.opt("registered") as? Boolean,
            mode = text(root, "mode"),
            operational = root.opt("operational_enabled") as? Boolean,
            haltLatched = latched,
            latchedAt = text(root, "latched_at") ?: text(full, "latched_at"),
            killState = text(root, "kill_state") ?: text(full, "kill_state"),
            reason = text(full, "reason") ?: text(root, "reason"),
            error = null
        )
    }

    fun stopError(reason: String?): Stop = Stop(null, null, null, null, null, null, null, reason)

    // ------------------------------------------------------------ 근거·AI 판단

    /** `GET /api/v1/evidence/{ref}` — 사람이 읽을 줄 목록. 없으면 사유만. */
    fun evidenceLines(text: String?): List<String> {
        val root = objectOrNull(text) ?: return listOf("근거 응답을 읽지 못했습니다.")
        val out = ArrayList<String>()
        val bundle = obj(root, "bundle")
        val bundleStatus = text(bundle, "status") ?: "UNKNOWN"
        out.add("근거 묶음: $bundleStatus")
        text(bundle, "lane")?.let { out.add("구분(lane): $it") }
        text(bundle, "created_at")?.let { out.add("기준 시각: ${clock(it) ?: it}") }
        (bundle?.opt("deterministic_eligible") as? Boolean)?.let {
            out.add("결정론 판단 가능: ${if (it) "예" else "아니오"}")
        }
        reasons(bundle).take(6).forEach { out.add("사유: $it") }
        val news = obj(obj(root, "linked_evidence"), "news")
        val rows = array(news, "items") ?: JSONArray()
        if (rows.length() == 0) {
            out.add("연결된 뉴스·공시: 없음")
        } else {
            out.add("연결된 뉴스·공시 ${rows.length()}건")
            for (i in 0 until rows.length().coerceAtMost(5)) {
                val row = rows.optJSONObject(i) ?: continue
                val title = text(row, "title") ?: continue
                val at = text(row, "published_at")
                out.add("· $title${if (at != null) " (${clock(at) ?: at})" else ""}")
            }
        }
        val tech = obj(root, "r3_technical")
        if (tech != null) {
            val results = array(tech, "results") ?: JSONArray()
            if (results.length() > 0) out.add("기술 신호 ${results.length()}개")
        }
        reasons(obj(root, "meta")).take(4).forEach { out.add("게이트웨이: $it") }
        return out
    }

    /** `GET /api/v1/ai/{symbol}` — Gemini·GPT 판단. 모델이 없으면 그 사실만. */
    fun aiLines(text: String?): List<String> {
        val root = objectOrNull(text) ?: return listOf("AI 판단 응답을 읽지 못했습니다.")
        val out = ArrayList<String>()
        fun model(name: String, key: String) {
            val row = obj(root, key)
            val status = text(row, "status") ?: "UNKNOWN"
            val decision = obj(row, "decision")
            if (decision == null) {
                out.add("$name: $status${text(row, "reason")?.let { " · $it" } ?: ""}")
                return
            }
            val verdict = text(decision, "verdict") ?: "?"
            val confidence = number(decision, "confidence")
            val thesis = text(decision, "thesis_status")
            out.add(
                "$name: $verdict" +
                    (confidence?.let { " · 확신 $it" } ?: "") +
                    (thesis?.let { " · $it" } ?: "")
            )
            val codes = strings(decision, "reason_codes")
            if (codes.isNotEmpty()) out.add("  사유 코드: ${codes.take(4).joinToString(", ")}")
        }
        model("Gemini", "gemini")
        model("GPT", "gpt")
        reasons(obj(root, "meta")).take(4).forEach { out.add("게이트웨이: $it") }
        return out
    }

    // ------------------------------------------------------------ 표시 문자열

    /** `--` 는 '값을 받지 못했다'는 뜻이다. 0 과 다르다. */
    fun won(value: Long?): String = if (value == null) "--" else group(value) + "원"

    fun group(value: Long): String {
        val negative = value < 0
        val digits = Math.abs(value).toString()
        val out = StringBuilder()
        for ((index, ch) in digits.withIndex()) {
            if (index > 0 && (digits.length - index) % 3 == 0) out.append(',')
            out.append(ch)
        }
        return (if (negative) "-" else "") + out.toString()
    }

    fun qty(value: Long?): String = if (value == null) "--" else group(value) + "주"

    fun signedWon(value: Long?): String = when {
        value == null -> "--"
        value > 0 -> "+" + won(value)
        else -> won(value)
    }

    private val CLOCK = DateTimeFormatter.ofPattern("MM-dd HH:mm")

    /** 서버의 UTC ISO 시각을 폰 시간대의 `MM-dd HH:mm` 로. 실패하면 원문 그대로. */
    fun clock(iso: String?, zone: ZoneId = ZoneId.systemDefault()): String? {
        if (iso.isNullOrBlank()) return null
        return try {
            CLOCK.format(Instant.parse(iso).atZone(zone))
        } catch (t: Throwable) {
            iso
        }
    }

    /** `meta.age_seconds` 같은 경과 초를 사람 말로. 값이 없으면 null. */
    fun age(seconds: Long?): String? {
        if (seconds == null) return null
        return when {
            seconds < 0 -> null
            seconds < 60 -> "${seconds}초 전"
            seconds < 3600 -> "${seconds / 60}분 전"
            seconds < 86_400 -> "${seconds / 3600}시간 전"
            else -> "${seconds / 86_400}일 전"
        }
    }

    fun metaAge(text: String?): Long? = number(obj(objectOrNull(text), "meta"), "age_seconds")

    /** 상태 배지의 색 갈래 — 화면이 색을 고르는 데만 쓴다. */
    fun tone(status: String?): String = when (status?.uppercase()) {
        "OK", "ACTIVE", "VERIFIED", "READY" -> "OK"
        "STALE", "BLOCKED", "PARTIALLY_FILLED", "SEMANTICS_UNVERIFIED", "COVERAGE_INCOMPLETE",
        "NOT_SEALED", "IDLE" -> "WARN"
        "UNAVAILABLE", "UNKNOWN", "REJECTED", "CANCELLED", "ERROR", "SEAL_MISMATCH",
        "SCHEMA_INVALID", "MALFORMED", "MISSING_SOURCE",
        "FULL_STOP", "ENGAGED", "HALTED" -> "BAD"
        else -> "MUTED"
    }

    // ------------------------------------------------------------ 설정 주소

    /**
     * 게이트웨이 주소 정규화. 빈 값이면 기본 PC 주소를 쓴다.
     * https 만 허용하고, 개발용 loopback(`http://127.0.0.1`)만 예외다 — Bearer 토큰이
     * 평문으로 흐르는 주소를 실수로 저장하지 않게 한다. 형식이 틀리면 null.
     */
    fun normalizeBase(raw: String?, fallback: String = GEMS_BASE_DEFAULT): String? {
        var value = (raw ?: "").trim()
        if (value.isEmpty()) value = fallback
        value = value.trimEnd('/')
        val lower = value.lowercase()
        val https = lower.startsWith("https://")
        val loopbackHttp = lower.startsWith("http://") &&
            (lower.startsWith("http://127.0.0.1") || lower.startsWith("http://localhost") ||
                lower.startsWith("http://[::1]"))
        if (!https && !loopbackHttp) return null
        val host = value.substringAfter("://").substringBefore('/')
        if (host.isBlank() || host.contains(' ')) return null
        return value
    }

    /**
     * 링콩 워크스페이스(노르 방)로 넘길 글. 종목·후보·근거를 **서버가 준 값 그대로**
     * 요약하고, 판단을 요청한다. 주문은 요청하지 않는다(GEMS 는 읽기 전용).
     */
    fun briefCandidate(candidate: Candidate, units: Units?, fund: Fund?): String {
        val lines = ArrayList<String>()
        val title = candidate.name?.let { "$it (${candidate.symbol})" } ?: candidate.symbol
        lines.add("[GEMS 후보] $title")
        candidate.lane?.let { lines.add("구분: $it") }
        if (candidate.searchers.isNotEmpty()) lines.add("검색기: ${candidate.searchers.joinToString(", ")}")
        if (candidate.sources.isNotEmpty()) lines.add("근거 출처: ${candidate.sources.joinToString(", ")}")
        candidate.signalStatus?.let { lines.add("신호: $it") }
        candidate.observedAt?.let { clock(it)?.let { at -> lines.add("관측: $at") } }
        candidate.id?.let { lines.add("후보 ID: $it") }
        candidate.period?.let { lines.add("구분 기간: $it") }
        val unit = units?.items?.firstOrNull { row ->
            candidate.searchers.any { it.isNotBlank() && row.strategyName.contains(it) }
        }
        if (unit != null) {
            lines.add(
                "호기: ${unit.unitId} ${unit.strategyName} · ${unit.status}" +
                    (unit.lastDecision?.let { " · $it" } ?: "")
            )
        }
        if (fund != null) {
            lines.add(
                "자금: 한도 ${won(fund.capKrw)} · 투입 ${won(fund.investedKrw)}" +
                    " · 예약 ${won(fund.reservedKrw)} · 사용가능 ${won(fund.availableKrw)}"
            )
        }
        lines.add("요청: 이 후보를 지금 사도 되는지 근거와 위험을 검토해 줘. (GEMS는 읽기 전용, 주문은 PC에서)")
        return lines.joinToString("\n")
    }

    fun briefNews(item: News): String {
        val lines = ArrayList<String>()
        lines.add("[GEMS 뉴스] ${item.title}")
        item.sourceName?.let { lines.add("출처: $it") }
        item.publishedAt?.let { clock(it)?.let { at -> lines.add("게시: $at") } }
        item.symbol?.let { lines.add("종목: $it") }
        item.category?.let { lines.add("분류: $it") }
        item.summary?.let { if (it.isNotBlank()) lines.add("요약: " + it.take(600)) }
        item.sourceUrl?.let { lines.add("원문: $it") }
        lines.add("요청: 이 뉴스가 매매 판단에 어떤 의미인지 검토해 줘. (GEMS는 읽기 전용, 주문은 PC에서)")
        return lines.joinToString("\n")
    }

    /** 설정 화면에 보여줄 '지금 무엇을 읽는지' 한 줄. */
    fun summaryLine(fund: Fund?, units: Units?, positions: Positions?, stop: Stop?): String {
        val parts = ArrayList<String>()
        fund?.let { parts.add("자금 ${it.status}") }
        units?.let { parts.add("호기 ${it.status}") }
        positions?.let { parts.add("보유 ${it.items.size}종목") }
        if (stop?.haltLatched == true) parts.add("긴급정지 걸림") else if (stop?.haltLatched == false) parts.add("긴급정지 없음")
        return if (parts.isEmpty()) "아직 받은 값이 없습니다" else parts.joinToString(" · ")
    }

    /** 기본 PC 게이트웨이 (Tailscale). 설정에서 바꿀 수 있다. */
    const val GEMS_BASE_DEFAULT = "https://desktop-pe7idh0.taild4f623.ts.net"
}
