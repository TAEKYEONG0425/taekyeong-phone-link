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

    /**
     * 화면이 쓰는 값 한 묶음. [status] 는 OK/STALE/UNAVAILABLE/UNKNOWN.
     *
     * v4.7.1 은 실제 중계 `system.capital`(`{buying_power, capital_limit, cost, currency,
     * loss_limit, unrealized_pnl}`)도 같은 그릇에 담는다 — 없는 값은 null(`--`)이다.
     */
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
        val availableReason: String?,
        val lossLimitKrw: Long? = null,
        val unrealizedPnl: Long? = null,
        val costKrw: Long? = null,
        val currency: String? = null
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
        val openPositionQty: Long?,
        /** 실제 중계 호기 줄의 `runner` 글자(예: `RUNNING`). 없으면 null. */
        val runner: String? = null
    )

    /**
     * 후보 한 종목의 모델별 점수 — 실제 중계 `candidates[].models` 의
     * `GEMINI`/`GPT`/`TAEKONG` 한 칸(`{score, reason, basis}`).
     */
    class ModelScore(
        val id: String,
        val score: Long?,
        val reason: List<String>,
        val basis: List<String>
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
        val active: Boolean?,
        /** 실제 중계 `candidates[]` 의 값 — 없으면 null 이고 화면은 `--` 로 둔다. */
        val price: Long? = null,
        val changePct: String? = null,
        val tradeValue: Long? = null,
        val rankScore: Long? = null,
        /** 서버가 매긴 상태(`BUY_REVIEW`·`HOLD` 같은 글자). 앱이 지어내지 않는다. */
        val state: String? = null,
        val mode: String? = null,
        /** 모델별 점수 — `GEMINI`·`GPT`·`TAEKONG`. */
        val models: Map<String, ModelScore> = emptyMap(),
        /** 매매 계획 — 서버가 실어 보냈을 때만 채운다. */
        val fairPrice: Long? = null,
        val stopPrice: Long? = null,
        val targetPrice: Long? = null,
        val lastCloses: List<Long> = emptyList()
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
        val category: String?,
        /** 실제 중계 `articles[].status` — 수집·검증 상태 글자. */
        val status: String? = null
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
        val at: String?,
        /** v4.9.0 — 실제 중계 주문 줄: 거래소·주문 진행(잔량·부분체결·취소)·정산·손익·포착 검색기. */
        val venue: String? = null,
        val progress: String? = null,
        val settled: String? = null,
        val basis: Long? = null,
        val pnl: Long? = null,
        val searchers: List<String> = emptyList(),
        val date: String? = null,
        val time: String? = null
    )

    class Fill(
        val symbol: String,
        val name: String?,
        val side: String?,
        val quantity: Long?,
        val price: Long?,
        val at: String?,
        /** `execution`(개별 체결) 이면 차트 표시, `order_total`(주문 누적) 이면 개별 위치 없음. */
        val scope: String? = null,
        val venue: String? = null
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

    /**
     * 배열 하나만 온 응답도 `{"items": […]}` 처럼 읽게 감싼다(v4.7.0).
     * 오라클 중계는 섹션 본문을 PC 가 올린 모양 그대로 넘기므로, 같은 목록이
     * `[…]` 로 올 때와 `{"items": […]}` 로 올 때가 있다.
     */
    private fun wrapped(text: String?): String? {
        val trimmed = text?.trim() ?: return null
        if (!trimmed.startsWith("[")) return text
        return try {
            JSONObject().put("items", JSONArray(trimmed)).toString()
        } catch (t: Throwable) {
            text
        }
    }

    private fun flag(parent: JSONObject?, key: String): Boolean? {
        val value = parent?.opt(key) ?: return null
        return when (value) {
            is Boolean -> value
            is String -> when (value.trim().lowercase()) {
                "true", "on", "yes", "y", "1", "켜짐", "사용", "운영" -> true
                "false", "off", "no", "n", "0", "꺼짐", "미사용" -> false
                else -> null
            }
            is Number -> value.toInt() != 0
            else -> null
        }
    }

    private fun text(parent: JSONObject?, key: String): String? {
        val value = parent?.opt(key) ?: return null
        if (value is String) return value.trim().ifEmpty { null }
        return null
    }

    /** 호기 번호 하나를 화면 말로 — `1` → `1호`, `12` → `12호`. */
    fun unitLabel(value: Long): String = if (value in 1..99) "${value}호" else value.toString()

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

    /**
     * 목록 섹션의 상태 — 서버가 `status` 를 실어 보내지 않았더라도 줄이 있으면 `OK`,
     * 없으면 `UNKNOWN` 이다. 실제 중계의 `articles`·`rows`·`list`·`candidates` 는
     * 상태 없이 목록만 오기 때문에, `UNKNOWN` 으로 보이면 화면이 값을 버린 것처럼 읽힌다.
     */
    private fun listStatus(root: JSONObject?, hasRows: Boolean): String {
        val explicit = text(root, "status") ?: text(obj(root, "meta"), "status")
        return when {
            explicit != null -> explicit.uppercase()
            hasRows -> "OK"
            else -> "UNKNOWN"
        }
    }

    private fun strings(parent: JSONObject?, key: String): List<String> {
        val rows = array(parent, key) ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until rows.length()) {
            val value = rows.opt(i)
            if (value is String && value.isNotBlank()) out.add(value)
        }
        return out
    }

    /**
     * 검색기 이름 목록 — 실제 중계는 `["1호", "4호"]` 이지만 `[1, 4]` 처럼 숫자로도 온다.
     * 숫자 하나는 화면의 다른 곳과 같은 `1호` 로 읽는다.
     */
    private fun labels(parent: JSONObject?, key: String): List<String> {
        val rows = array(parent, key) ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until rows.length()) {
            when (val value = rows.opt(i)) {
                is String -> if (value.isNotBlank()) out.add(value.trim())
                is Number -> {
                    val n = value.toLong()
                    out.add(if (n in 1..99) "${n}호" else n.toString())
                }
                is JSONObject -> {
                    val name = text(value, "name") ?: text(value, "no") ?: text(value, "unit_id")
                    if (name != null) out.add(name)
                }
            }
        }
        return out
    }

    /** 글이나 글 목록 어느 쪽으로 와도 읽는다 — 모델 근거는 둘 다 온다. */
    private fun textOrStrings(parent: JSONObject?, key: String): List<String> {
        text(parent, key)?.let { return listOf(it) }
        return strings(parent, key)
    }

    private fun modelId(raw: String?): String? {
        val value = (raw ?: "").trim().uppercase().replace(" ", "").replace("_", "").replace("-", "")
        return when {
            value.startsWith("GEMINI") || value == "GOOGLE" -> "GEMINI"
            value.startsWith("GPT") || value == "OPENAI" || value == "CHATGPT" -> "GPT"
            value.startsWith("TAEKONG") || value == "PICKLE" || value == "태콩" ||
                value.startsWith("GEUMKONG") || value == "금콩" || value == "GOLDKONG" -> "TAEKONG"
            else -> null
        }
    }

    /**
     * 후보 한 종목의 `models` (`{"GEMINI": {"score", "reason"}, "GPT": {…}, "TAEKONG": {…}}`).
     * 키 이름의 대소문자·옛 이름(`금콩`)도 같은 칸으로 맞춘다.
     */
    fun modelsOf(parent: JSONObject?): Map<String, ModelScore> {
        if (parent == null) return emptyMap()
        val node = parent.opt("models") ?: parent.opt("ai_models") ?: parent.opt("scores") ?: return emptyMap()
        val out = LinkedHashMap<String, ModelScore>()
        fun put(id: String?, row: JSONObject?) {
            if (id == null || row == null) return
            val reason = LinkedHashSet<String>()
            reason.addAll(textOrStrings(row, "reason"))
            reason.addAll(textOrStrings(row, "note"))
            out[id] = ModelScore(
                id = id,
                score = number(row, "score") ?: number(row, "confidence")
                    ?: number(obj(row, "decision"), "confidence")
                    ?: number(obj(row, "decision"), "score"),
                reason = reason.toList(),
                basis = strings(row, "basis") + strings(row, "reason_codes")
            )
        }
        when (node) {
            is JSONObject -> for (key in node.keys()) {
                put(modelId(key), node.optJSONObject(key))
            }
            is JSONArray -> for (i in 0 until node.length()) {
                val row = node.optJSONObject(i) ?: continue
                put(
                    modelId(
                        text(row, "id") ?: text(row, "participant_id") ?: text(row, "model")
                            ?: text(row, "name")
                    ),
                    row
                )
            }
        }
        return out
    }

    // ------------------------------------------------------------ 자금·계좌

    fun funding(text: String?): Fund? {
        val root = objectOrNull(text) ?: return null
        val cap = obj(root, "account_cap_krw")
        val capLimit = obj(root, "capital_limit")
        val realizedToday = obj(root, "realized_pnl_today")
        val status = metaStatus(root)
        return Fund(
            status = status,
            reasons = metaReasons(root),
            asOf = text(obj(root, "meta"), "source_as_of") ?: text(obj(root, "meta"), "as_of"),
            capKrw = number(cap, "value") ?: valueOf(root, "capital_limit"),
            investedKrw = valueOf(root, "invested_krw") ?: valueOf(root, "invested"),
            reservedKrw = valueOf(root, "reserved_order_krw") ?: valueOf(root, "reserved"),
            availableKrw = valueOf(root, "available_krw") ?: valueOf(root, "available"),
            realizedToday = number(realizedToday, "value") ?: valueOf(root, "realized_today")
                ?: valueOf(root, "net_realized_today"),
            realizedCumulative = valueOf(root, "realized_pnl_cumulative")
                ?: valueOf(root, "realized_cumulative") ?: valueOf(root, "net_realized"),
            brokerCash = valueOf(root, "broker_cash") ?: valueOf(root, "cash"),
            buyingPower = valueOf(root, "broker_buying_power") ?: valueOf(root, "buying_power"),
            costContract = text(root, "cost_contract_status"),
            capUnverified = text(cap, "status")?.uppercase() == "SEMANTICS_UNVERIFIED" ||
                text(capLimit, "status")?.uppercase() == "SEMANTICS_UNVERIFIED",
            availableReason = text(obj(root, "available_krw"), "reason")
                ?: text(realizedToday, "reason"),
            lossLimitKrw = valueOf(root, "loss_limit") ?: valueOf(root, "loss_limit_krw"),
            unrealizedPnl = valueOf(root, "unrealized_pnl"),
            costKrw = valueOf(root, "cost") ?: valueOf(root, "cumulative_cost"),
            currency = text(root, "currency")
        )
    }

    fun positions(text: String?): Positions {
        val root = objectOrNull(wrapped(text)) ?: return Positions("UNKNOWN", listOf("RESPONSE_UNREADABLE"), emptyList())
        val rows = array(root, "items") ?: array(root, "positions") ?: JSONArray()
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

    /**
     * 호기 번호를 이름으로 — 실제 중계 `units[].no` 가 `1` 처럼 숫자로 와도
     * 화면의 다른 곳(`1호`)과 같은 말로 읽는다.
     */
    private fun unitNo(row: JSONObject?): String? {
        text(row, "unit_id")?.let { return it }
        text(row, "id")?.let { return it }
        text(row, "no")?.let { return it }
        val value = number(row, "no") ?: return null
        return if (value in 1..99) "${value}호" else value.toString()
    }

    fun units(text: String?): Units {
        val root = objectOrNull(wrapped(text))
            ?: return Units("UNKNOWN", null, listOf("RESPONSE_UNREADABLE"), emptyList(), null)
        val rows = array(root, "units") ?: array(root, "items") ?: array(root, "list") ?: JSONArray()
        val items = ArrayList<Unit>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val unitId = unitNo(row) ?: continue
            // 실제 중계는 `enabled`·`runner` 로 켜짐을 알리고 `status` 를 보내지 않는다.
            val status = text(row, "status")
                ?: when (flag(row, "enabled")) {
                    true -> "ON"
                    false -> "OFF"
                    null -> text(row, "runner")
                } ?: "UNKNOWN"
            items.add(
                Unit(
                    unitId = unitId,
                    strategyName = text(row, "strategy_name") ?: text(row, "name") ?: "",
                    status = status.uppercase(),
                    lastDecision = text(row, "last_decision"),
                    lastDecisionAt = text(row, "last_decision_at") ?: text(row, "last_run"),
                    blockReasons = strings(row, "block_reasons"),
                    openOrders = number(row, "open_orders_count") ?: number(row, "pending"),
                    filledQtyToday = number(row, "filled_qty_today") ?: number(row, "filled_shares"),
                    realizedPnlToday = number(row, "realized_pnl_today"),
                    openPositionQty = number(row, "open_position_qty") ?: number(row, "holdings"),
                    runner = text(row, "runner")
                )
            )
        }
        val semantics = text(obj(obj(root, "meta"), "semantics"), "status")
        return Units(
            status = (text(root, "status") ?: metaStatus(root)).uppercase(),
            sourceAsOf = text(root, "source_as_of") ?: text(root, "as_of") ?: text(root, "pc_time"),
            reasons = metaReasons(root),
            items = items,
            semantics = semantics
        )
    }

    // ------------------------------------------------------------ 후보·뉴스

    private fun closesOf(row: JSONObject): List<Long> {
        val list = row.optJSONArray("last_closes") ?: return emptyList()
        val start = (list.length() - 5).coerceAtLeast(0)
        return (start until list.length()).map { i ->
            list.optString(i).replace(",", "").toLongOrNull()?.takeIf { it > 0 } ?: return emptyList()
        }
    }

    fun candidates(text: String?): Candidates {
        val root = objectOrNull(wrapped(unwrap(text, "closing_candidates")))
            ?: return Candidates("UNKNOWN", listOf("RESPONSE_UNREADABLE"), emptyList())
        val rows = array(root, "candidates") ?: array(root, "items") ?: array(root, "rows")
            ?: array(root, "list") ?: JSONArray()
        val items = ArrayList<Candidate>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val symbol = text(row, "symbol") ?: text(row, "code") ?: continue
            val searchers = LinkedHashSet<String>()
            searchers.addAll(labels(row, "searchers"))
            searchers.addAll(labels(row, "matched_searchers"))
            text(row, "searcher")?.let { searchers.add(it) }
            text(row, "unit_id")?.let { searchers.add(it) }
            val plan = obj(row, "plan") ?: obj(row, "trade_plan") ?: row
            items.add(
                Candidate(
                    id = text(row, "id") ?: text(row, "lifecycle_id"),
                    symbol = symbol,
                    name = text(row, "name") ?: text(row, "company"),
                    lane = text(row, "lane"),
                    searchers = searchers.toList(),
                    sources = strings(row, "sources"),
                    signalStatus = text(row, "signal_status"),
                    observedAt = text(row, "observed_at") ?: text(row, "found_at")
                        ?: text(row, "captured_at"),
                    period = text(row, "period"),
                    active = row.opt("active") as? Boolean,
                    price = number(row, "price") ?: valueOf(row, "price")
                        ?: number(row, "current_price"),
                    changePct = scalar(row, "change_pct", "change_rate", "rate", "pct"),
                    tradeValue = number(row, "trade_value") ?: number(row, "trading_value")
                        ?: number(row, "trade_value_krw"),
                    rankScore = number(row, "rank_score") ?: number(row, "rank"),
                    state = text(row, "state") ?: text(row, "signal_status"),
                    mode = text(row, "mode") ?: text(row, "period"),
                    models = modelsOf(row),
                    fairPrice = number(plan, "fair_price") ?: number(plan, "target_fair_price")
                        ?: number(plan, "entry_price"),
                    stopPrice = number(plan, "stop_price") ?: number(plan, "stop_loss")
                        ?: number(plan, "stop_loss_price"),
                    targetPrice = number(plan, "target_price") ?: number(plan, "target")
                        ?: number(plan, "take_profit"),
                    lastCloses = closesOf(row)
                )
            )
        }
        return Candidates(listStatus(root, items.isNotEmpty()), metaReasons(root), items)
    }

    fun news(text: String?, limit: Int = 20): NewsFeed {
        val root = objectOrNull(wrapped(unwrap(text, "news")))
            ?: return NewsFeed("UNKNOWN", listOf("RESPONSE_UNREADABLE"), emptyList(), null)
        // 실제 중계는 `articles`, 예전 응답은 `items`·`news` 로 온다.
        val rows = array(root, "articles") ?: array(root, "items") ?: array(root, "news")
            ?: array(root, "rows") ?: array(root, "list") ?: JSONArray()
        val items = ArrayList<News>()
        for (i in 0 until rows.length()) {
            if (items.size >= limit) break
            val row = rows.optJSONObject(i) ?: continue
            val title = text(row, "title") ?: text(row, "headline") ?: continue
            items.add(
                News(
                    id = text(row, "id"),
                    title = title,
                    summary = text(row, "summary") ?: text(row, "description"),
                    sourceName = text(row, "source_name") ?: text(row, "source"),
                    sourceUrl = text(row, "source_url") ?: text(row, "url") ?: text(row, "link"),
                    publishedAt = text(row, "published_at") ?: text(row, "at")
                        ?: text(row, "time"),
                    symbol = text(row, "symbol") ?: text(row, "code"),
                    category = text(row, "category") ?: text(row, "kind"),
                    status = text(row, "status")
                )
            )
        }
        return NewsFeed(
            listStatus(root, items.isNotEmpty()), metaReasons(root), items,
            number(obj(root, "meta"), "total_items")?.toInt() ?: number(root, "count")?.toInt()
        )
    }

    // ------------------------------------------------------------ 주문·체결

    fun orders(text: String?): List<Order> {
        val root = objectOrNull(wrapped(text)) ?: return emptyList()
        val rows = array(root, "internal_orders") ?: array(root, "orders") ?: array(root, "items") ?: JSONArray()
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
                    status = text(row, "status") ?: text(row, "state"),
                    at = text(row, "created_at") ?: text(row, "updated_at") ?: text(row, "time"),
                    venue = text(row, "venue"),
                    progress = text(row, "progress"),
                    settled = text(row, "settled"),
                    basis = number(row, "basis"),
                    pnl = number(row, "pnl"),
                    searchers = labels(row, "searchers"),
                    date = text(row, "date"),
                    time = text(row, "time")
                )
            )
        }
        return out
    }

    fun fills(text: String?): List<Fill> {
        val root = objectOrNull(wrapped(text)) ?: return emptyList()
        val rows = array(root, "internal_fills") ?: array(root, "fills") ?: array(root, "items") ?: JSONArray()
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
                    at = text(row, "filled_at") ?: text(row, "created_at"),
                    scope = text(row, "scope"),
                    venue = text(row, "venue")
                )
            )
        }
        return out
    }

    /** 주문/체결 응답의 원장 상태 — 목록이 비었을 때 '없음'과 '못 읽음'을 가른다. */
    fun ledgerStatus(text: String?, key: String): String? {
        val root = objectOrNull(wrapped(text)) ?: return null
        return text(obj(root, key), "status")?.uppercase() ?: metaStatus(root).takeIf { it != "UNKNOWN" }
    }

    fun ledgerReasons(text: String?, key: String): List<String> {
        val root = objectOrNull(wrapped(text)) ?: return emptyList()
        val meta = obj(root, key)
        val out = ArrayList<String>(reasons(meta))
        text(meta, "reason")?.let { out.add(it) }
        if (out.isEmpty()) out.addAll(metaReasons(root))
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

    // ------------------------------------------------------------ 오라클 중계 (v4.7.0)

    /**
     * 오라클 중계(`GET /api/gems/snapshot`) 기본 주소. 폰에서 Tailscale 없이 보는 길이다.
     * 집 PC 는 그대로 켜 두고, 현황만 오라클(1GB)에 담아 두고 앱이 읽는다.
     */
    const val GEMS_RELAY_DEFAULT = "https://168-110-12-217.sslip.io"

    /**
     * GEMS 종목·뉴스를 넘기는 기본 방 — 노르 워크스페이스의 **`Gems` 방**(v4.7.1).
     * 예전에는 `[피클방]`(44c47f5f) 으로 섮였으나, GEMS 질문·후보 검토는 Gems 방에서 받는다.
     * 설정에서 다른 방 ID 를 넣으면 그 값이 우선한다.
     */
    const val GEMS_ROOM_DEFAULT = "c3e4dedd"

    /** 조회 경로 — 오라클 중계(기본) 또는 PC 게이트웨이 직접. */
    const val SOURCE_RELAY = "relay"
    const val SOURCE_GATEWAY = "gateway"
    const val RELAY_SNAPSHOT = "/api/gems/snapshot"

    /** PC 화면 왼쪽 메뉴와 같은 섹션 이름·순서. */
    val RELAY_SECTIONS = listOf(
        "system", "closing_candidates", "search_history", "journal", "performance",
        "searchers", "account", "connections", "news"
    )

    /**
     * 장중 검색기 포착 목록(v4.7.0). PC 메뉴에는 `장중 검색` 화면이 따로 있고,
     * 집 PC 가 `intraday_candidates` 로 올리거나 `closing_candidates` 안에 섞어 보낼 수 있다.
     * (중계의 `SECTIONS` 는 아홉 개 고정이라 둘 다 지원한다.)
     */
    const val INTRADAY_SECTION = "intraday_candidates"

    fun sourceOf(raw: String?): String =
        if ((raw ?: "").trim().lowercase() == SOURCE_GATEWAY) SOURCE_GATEWAY else SOURCE_RELAY

    fun sourceLabel(raw: String?): String =
        if (sourceOf(raw) == SOURCE_GATEWAY) "PC 게이트웨이 직접" else "오라클 중계"

    /** 장 시간대 한 칸 (NXT 오전·KRX 정규·NXT 야간). */
    class Window(val name: String, val open: String?, val close: String?)

    /** 숫자 카드 한 칸 — 값이 없으면 [value]·[text] 가 null 이고 화면은 `--` 로 둔다. */
    class Metric(val label: String, val value: Long?, val text: String?, val note: String?, val realizedWon: Long? = null)

    /** `운용 현황` — PC 화면의 머리(실거래·예약·장 시간대)와 숫자 카드, 호기 표. */
    class Overview(
        val status: String,
        val reasons: List<String>,
        val asOf: String?,
        val live: Boolean?,
        val liveNote: String?,
        val reservation: String?,
        val windows: List<Window>,
        val metrics: List<Metric>,
        val guards: List<String>,
        val notes: List<String>,
        val units: Units?
    )

    class SearchRecord(
        val at: String?,
        val searcher: String?,
        val symbol: String?,
        val name: String?,
        val result: String?,
        val reason: String?,
        /** 실제 중계 `rows[]` 의 `count`(그 회차 검색 건수)와 `kind`(장중/종가). */
        val count: Long? = null,
        val kind: String? = null,
        val day: String? = null,
        val qualified: String? = null
    )

    class SearchHistory(val status: String, val reasons: List<String>, val items: List<SearchRecord>)

    class JournalEntry(
        val at: String?,
        val symbol: String?,
        val name: String?,
        val side: String?,
        val quantity: Long?,
        val price: Long?,
        val pnl: Long?,
        val note: String?,
        /** v4.9.0 — 주문 누적 체결량(`filled`)·거래소·잔량·정산·매도 원가·포착 검색기. */
        val filled: Long? = null,
        val venue: String? = null,
        val progress: String? = null,
        val settled: String? = null,
        val basis: Long? = null,
        val searchers: List<String> = emptyList()
    )

    class Journal(val status: String, val reasons: List<String>, val items: List<JournalEntry>)

    class Performance(
        val status: String,
        val reasons: List<String>,
        val metrics: List<Metric>,
        val items: List<Metric>
    )

    class Searcher(
        val id: String?,
        val name: String,
        val enabled: Boolean?,
        val candidatesToday: Long?,
        val matchedToday: Long?,
        val note: String?,
        /** 실제 중계 `list[].last_run` — 마지막 검색 시각. */
        val lastRun: String? = null
    )

    class Searchers(val status: String, val reasons: List<String>, val items: List<Searcher>)

    class Connection(
        val name: String,
        val status: String?,
        val at: String?,
        val note: String?,
        /** `brokers`(증권사) 인지 `sources`(자료원) 인지. */
        val group: String? = null
    )

    class Connections(val status: String, val reasons: List<String>, val items: List<Connection>)

    /** 장중 검색기에 걸린 종목 한 줄. */
    class IntradayRow(
        val symbol: String,
        val name: String?,
        val searchers: List<String>,
        val at: String?,
        val price: Long?,
        val changePct: String?,
        val tradeValue: Long?,
        val status: String?,
        val note: String?,
        val rankScore: Long? = null,
        val mode: String? = null,
        val models: Map<String, ModelScore> = emptyMap(),
        val lastCloses: List<Long> = emptyList()
    )

    class Intraday(val status: String, val reasons: List<String>, val items: List<IntradayRow>) {
        val waiting: Boolean get() = items.isEmpty()
    }

    /** 중계가 보관한 3인 합의 점수 한 표(참가자별). */
    class Vote(
        val participant: String,
        val score: Long?,
        val verdict: String?,
        val confidence: Long?,
        val basis: List<String>,
        val at: String?
    )

    class ConsensusRow(
        val symbol: String,
        val date: String?,
        val count: Int?,
        val avg: Long?,
        val min: Long?,
        val max: Long?,
        val members: List<Vote>
    )

    class Scores(val updatedAt: String?, val count: Int?, val rows: List<ConsensusRow>) {
        fun forSymbol(symbol: String?): ConsensusRow? {
            val wanted = (symbol ?: "").trim().uppercase()
            if (wanted.isEmpty()) return null
            return rows.firstOrNull { it.symbol.trim().uppercase() == wanted }
        }
    }

    /**
     * `GET /api/gems/snapshot` 응답 — 집 PC 가 올린 섹션을 그대로 담고 있는 그릇.
     * 섹션 본문은 **해석하지 않고 글자 그대로** 두고, 메뉴별 해석기는 [Reading] 이 한다.
     */
    /**
     * v4.9.4 — 오라클 중계가 알려 주는 **집 PC 원격 제어 게이트웨이**의 연결 상태.
     *
     * 현재 aigit 중계 응답에는 이 칸이 없으므로(전용 필드 없음) 대개 null 이고 화면은
     * `미확인`으로 둔다. 중계가 아래 키 중 하나로 보내면 그대로 읽는다(값을 지어내지 않는다).
     *
     *   meta.gateway = { reachable/connected/ok/up/status, auth_ok/auth/auth_status,
     *                    code, error/reason, checkedAt, lastOkAt }
     *
     * 자료 조회 연결(PC → 오라클 스냅샷 업로드)과 **다른 길**이다.
     */
    class Gateway(
        val reachable: Boolean?,
        val authOk: Boolean?,
        val code: String?,
        val error: String?,
        val checkedAt: String?,
        val lastOkAt: String?
    )

    class Relay(
        val ok: Boolean,
        val error: String?,
        val code: String?,
        val version: String?,
        val updatedAt: String?,
        val source: String?,
        val sections: Map<String, String>,
        val missing: List<String>,
        val sectionAt: Map<String, String?>,
        val scores: Scores,
        /**
         * v4.9.0 — 이번 응답에 없어서 **직전에 받은 본문을 그대로 쓴** 섹션.
         * 화면은 이 섹션의 값에 '이전 수신'을 함께 적어 지금 값과 구분한다([GemsMerge]).
         */
        val carried: Set<String> = emptySet(),
        /**
         * v4.9.2 — 이번 응답에 없거나 `null` 이라 **직전 값을 그대로 쓴 칸**
         * (`system.buy_progress`, `performance.price_watch` 처럼 섹션 안의 한 칸).
         * 화면은 이 칸에 '이전 수신'을 함께 적는다.
         */
        val carriedFields: Set<String> = emptySet(),
        /** v4.9.4 — 선택 필드. 중계가 보내지 않으면 null(화면은 미확인). */
        val gateway: Gateway? = null
    ) {
        fun section(name: String): String? = sections[name]
        fun has(name: String): Boolean = sections.containsKey(name)
        fun at(name: String): String? = sectionAt[name]
        fun carriedSection(name: String): Boolean = name in carried
    }

    /**
     * 중계 스냅샷 하나를 메뉴별 값 묶음으로. 없는 섹션은 null 이고 이름이 [missing] 에 남는다 —
     * 0 이나 빈 목록으로 지어내지 않는다.
     */
    class Reading(
        val funding: Fund?,
        val positions: Positions?,
        val units: Units?,
        val candidates: Candidates?,
        val news: NewsFeed?,
        val orders: List<Order>,
        val orderStatus: String?,
        val orderReasons: List<String>,
        val fills: List<Fill>,
        val fillStatus: String?,
        val fillReasons: List<String>,
        val stop: Stop,
        val overview: Overview?,
        val searchHistory: SearchHistory?,
        val journal: Journal?,
        val performance: Performance?,
        val searchers: Searchers?,
        val connections: Connections?,
        val intraday: Intraday?,
        val scores: Scores?,
        /** 실제 중계 `account.account.alias`·`reconciled` — 증권 계좌 이름과 원장 대사 상태. */
        val accountAlias: String? = null,
        val reconciled: String? = null,
        val missing: List<String>,
        val errors: List<String>,
        /**
         * v4.8.1 검색 이력 — `searchers.closing_scan`(종가 전체 결과),
         * `search_history.session`(장중 누적·뉴스·AI 판단), `system.system.live_scan`(지금 장중),
         * `system.system.funnel`(전체 포착 ↔ 유료 분석 대상). 이전 PC 에서는 null 이다.
         */
        val closingScan: GemsScan.ClosingScan? = null,
        val session: GemsScan.Session? = null,
        val liveScan: GemsScan.LiveScan? = null,
        val funnel: GemsScan.Funnel? = null
    )

    /**
     * 섹션 본문. 집 PC 가 `{"system": {…}}` 처럼 섹션 이름으로 한 번 더 감싸 올려도
     * 같은 이름 안쪽을 연다(실제 계약: `sections.system.system`).
     */
    private fun unwrap(section: String?, name: String): String? =
        if (section.isNullOrBlank()) null else sectionValue(section, name) ?: section

    // ------------------------------------------------------------ 중계 응답 해석

    private fun sourceLine(root: JSONObject?): String? {
        val node = root?.opt("source") ?: return null
        if (node is String) return node.trim().ifEmpty { null }
        val source = node as? JSONObject ?: return null
        // 실제 중계 계약(PR #25): {"gems":"GEMS", "pc_time":"…", "mode":"READ_ONLY"}
        for (key in listOf("gems", "app", "host", "pc", "machine", "name", "label")) {
            text(source, key)?.let { return it }
        }
        for (key in source.keys()) {
            text(source, key)?.let { return it }
        }
        return null
    }

    /** 중계의 `ai_scores` — 참가자별 점수와 합의 표. */
    fun scores(node: JSONObject?): Scores {
        val updatedAt = text(node, "updatedAt") ?: text(node, "updated_at")
        val count = number(node, "count")?.toInt()
        val list = node?.optJSONArray("consensus") ?: node?.optJSONArray("scores") ?: JSONArray()
        val rows = ArrayList<ConsensusRow>()
        for (i in 0 until list.length()) {
            val row = list.optJSONObject(i) ?: continue
            val symbol = text(row, "symbol") ?: continue
            val members = ArrayList<Vote>()
            val votes = array(row, "members") ?: JSONArray()
            for (j in 0 until votes.length()) {
                val vote = votes.optJSONObject(j) ?: continue
                val participant = text(vote, "participant_id") ?: text(vote, "participant")
                    ?: text(vote, "member") ?: continue
                members.add(
                    Vote(
                        participant = participant,
                        score = number(vote, "score"),
                        verdict = text(vote, "verdict"),
                        confidence = number(vote, "confidence"),
                        basis = strings(vote, "basis"),
                        at = text(vote, "at")
                    )
                )
            }
            rows.add(
                ConsensusRow(
                    symbol = symbol,
                    date = text(row, "date"),
                    count = number(row, "count")?.toInt(),
                    avg = number(row, "avg"),
                    min = number(row, "min"),
                    max = number(row, "max"),
                    members = members
                )
            )
        }
        return Scores(updatedAt, count, rows)
    }

    /** 중계 스냅샷 본문. JSON 이 아니거나 `ok:false` 면 그 사유를 담아 돌려준다. */
    fun relay(text: String?): Relay? {
        val root = objectOrNull(text) ?: return null
        val sections = LinkedHashMap<String, String>()
        val body = obj(root, "sections")
        if (body != null) {
            for (name in RELAY_SECTIONS) {
                val value = body.opt(name) ?: continue
                if (value == JSONObject.NULL) continue
                sections[name] = value.toString()
            }
            // PC 가 새 섹션을 보내면 이름을 모르더라도 버리지 않는다(설정 화면이 개수를 보여 준다).
            for (key in body.keys()) {
                if (sections.containsKey(key)) continue
                val value = body.opt(key) ?: continue
                if (value == JSONObject.NULL) continue
                sections[key] = value.toString()
            }
        }
        // 납작한 스냅샷(`{"intraday_candidates": […], "system": {…}}`)도 같은 그릇에 담는다.
        for (name in RELAY_SECTIONS + INTRADAY_SECTION) {
            if (sections.containsKey(name)) continue
            val value = root.opt(name) ?: continue
            if (value == JSONObject.NULL) continue
            sections[name] = value.toString()
        }
        val meta = obj(root, "meta")
        val sectionAt = LinkedHashMap<String, String?>()
        obj(meta, "sections")?.let { at ->
            for (key in at.keys()) {
                sectionAt[key] = text(obj(at, key), "updatedAt") ?: text(obj(at, key), "updated_at")
            }
        }
        return Relay(
            ok = flag(root, "ok") ?: true,
            error = text(root, "error"),
            code = text(root, "code"),
            version = text(root, "relayVersion") ?: text(root, "relay_version") ?: text(root, "version"),
            updatedAt = text(root, "updatedAt") ?: text(root, "updated_at"),
            source = sourceLine(root),
            sections = sections,
            missing = strings(meta, "missing"),
            sectionAt = sectionAt,
            scores = scores(obj(root, "ai_scores") ?: obj(root, "scores")),
            gateway = gateway(root, meta)
        )
    }

    // ------------------------------------------------------------ 원격 제어 게이트웨이 상태 (v4.9.4)

    private val GATEWAY_NAMES = listOf("gateway", "pc_gateway", "control_gateway", "gateway_status", "control_link")
    private val UP_WORDS = setOf("OK", "UP", "CONNECTED", "REACHABLE", "HEALTHY", "ONLINE", "READY", "정상", "연결됨")
    private val DOWN_WORDS = setOf(
        "DOWN", "DISCONNECTED", "UNREACHABLE", "OFFLINE", "TIMEOUT", "ERROR", "FAILED",
        "AUTH_FAILED", "AUTH_REJECTED", "CLOSED", "연결 끊김"
    )

    /** Boolean 이나 참거짓 글자("true"·"OK" 아님)를 참거짓으로. 해석 못 하면 null. */
    private fun binary(parent: JSONObject, vararg keys: String): Boolean? {
        for (key in keys) {
            if (!parent.has(key)) continue
            flag(parent, key)?.let { return it }
        }
        return null
    }

    private fun gatewayNode(root: JSONObject, meta: JSONObject?): JSONObject? {
        for (name in GATEWAY_NAMES) {
            root.optJSONObject(name)?.let { return it }
            meta?.optJSONObject(name)?.let { return it }
        }
        for (box in listOf("connections", "links", "remote")) {
            val holder = meta?.optJSONObject(box) ?: root.optJSONObject(box) ?: continue
            for (name in GATEWAY_NAMES + "pc") holder.optJSONObject(name)?.let { return it }
        }
        return null
    }

    /** 중계 응답의 선택 필드 — 게이트웨이 연결 상태. 없으면 null(지어내지 않는다). */
    fun gateway(root: JSONObject, meta: JSONObject?): Gateway? {
        val node = gatewayNode(root, meta) ?: return null
        val direct = binary(node, "reachable", "connected", "ok", "up", "alive")
        val reachable = if (direct != null) direct else {
            val word = (text(node, "status") ?: text(node, "state") ?: text(node, "connection") ?: text(node, "result"))
                ?.uppercase()
            when (word) {
                null -> null
                in UP_WORDS -> true
                in DOWN_WORDS -> false
                else -> null
            }
        }
        val directAuth = binary(node, "auth_ok", "authOk", "control_auth_ok", "controlAuthOk", "authorized")
        val authOk = if (directAuth != null) directAuth else {
            val word = (text(node, "auth") ?: text(node, "auth_status") ?: text(node, "authStatus"))
                ?.uppercase()
            when (word) {
                null -> null
                in UP_WORDS, "VALID", "PASS", "AUTHORIZED", "ACCEPTED" -> true
                in DOWN_WORDS, "INVALID", "REJECTED", "UNAUTHORIZED", "MISCONFIGURED", "DENIED" -> false
                else -> null
            }
        }
        return Gateway(
            reachable = reachable,
            authOk = authOk,
            code = text(node, "code"),
            error = text(node, "error") ?: text(node, "reason") ?: text(node, "message"),
            checkedAt = text(node, "checkedAt") ?: text(node, "checked_at") ?: text(node, "probedAt") ?: text(node, "at"),
            lastOkAt = text(node, "lastOkAt") ?: text(node, "last_ok_at") ?: text(node, "lastSuccessAt") ?: text(node, "last_success_at")
        )
    }

    /** 섹션 안의 한 키를 JSON 글자로(객체·배열 모두). 없으면 null. */
    fun sectionValue(section: String?, vararg keys: String): String? {
        val root = objectOrNull(section) ?: return null
        for (key in keys) {
            if (!root.has(key)) continue
            val value = root.opt(key) ?: continue
            if (value == JSONObject.NULL) continue
            return value.toString()
        }
        return null
    }

    /** 섹션 안의 객체 하나 — 예: `system` 안의 `capital`. */
    fun sectionObject(section: String?, vararg keys: String): JSONObject? =
        objectOrNull(sectionValue(section, *keys))

    /** 섹션 본문 하나를 객체로 — v4.9.0 화면이 [GemsOps] 에 넘길 때. */
    fun sectionJson(section: String?): JSONObject? = objectOrNull(section)

    /** JSON 글 하나에서 객체 줄 목록 — 배열이거나 `{items|rows|…}` 이거나 이름→값 표. */
    fun rows(text: String?, vararg keys: String): List<JSONObject> {
        if (text.isNullOrBlank()) return emptyList()
        val trimmed = text.trim()
        if (trimmed.startsWith("[")) {
            val list = try {
                JSONArray(trimmed)
            } catch (t: Throwable) {
                return emptyList()
            }
            return (0 until list.length()).mapNotNull { list.optJSONObject(it) }
        }
        val root = objectOrNull(trimmed) ?: return emptyList()
        for (key in keys) {
            val list = array(root, key) ?: continue
            return (0 until list.length()).mapNotNull { list.optJSONObject(it) }
        }
        // 이름→값 표(`"1호": {…}`)로 온 경우 이름을 id 로 옮긴다.
        val out = ArrayList<JSONObject>()
        var objects = 0
        for (key in root.keys()) {
            val value = root.optJSONObject(key) ?: continue
            objects++
            if (!value.has("id") && !value.has("name")) value.put("id", key)
            out.add(value)
        }
        return if (objects > 0 && objects == root.length()) out else emptyList()
    }

    private fun metricLabel(key: String): String = when (key.lowercase()) {
        "initial_capital", "initial_cap", "initial_cap_krw", "initial" -> "초기 운용 상향"
        "capital_limit", "cap_krw" -> "운용 한도"
        "buying_power", "broker_buying_power", "buy_power" -> "매수 여력"
        "loss_limit", "loss_limit_krw", "max_loss" -> "손실한도"
        "cumulative_cost", "total_cost", "cost", "cost_krw" -> "누적 비용"
        "total_return", "return_pct", "cumulative_return" -> "누적 수익률"
        "win_rate", "winrate" -> "승률"
        "avg_return", "average_return" -> "평균 수익률"
        "trades", "trade_count", "count" -> "매매 건수"
        "profit_factor" -> "손익비"
        "max_drawdown", "mdd" -> "최대 낙폭"
        "realized_pnl", "realized" -> "실현손익"
        "net_realized", "net_realized_krw" -> "실현손익"
        "unrealized_pnl", "unrealized" -> "평가손익"
        "avg_holding_days", "holding_days" -> "평균 보유일"
        "days", "trading_days" -> "일수"
        "api_estimate_usd" -> "API 추정 비용"
        else -> key.replace('_', ' ')
    }

    private fun metricFrom(label: String, node: Any?): Metric? = when (node) {
        is JSONObject -> Metric(
            label = text(node, "label") ?: label,
            value = number(node, "value") ?: number(node, "amount") ?: number(node, "krw"),
            text = text(node, "text") ?: text(node, "display") ?: text(node, "pct"),
            note = text(node, "note") ?: text(node, "reason")
        )
        is Number -> Metric(label, Math.round(node.toDouble()), null, null)
        is String -> Metric(label, node.trim().replace(",", "").toBigDecimalOrNull()?.toLong(), node, null)
        else -> null
    }

    /** `metrics`/`cards`/`summary` 가 배열이거나 이름→값 표일 때 모두 읽는다. */
    fun metrics(node: String?): List<Metric> {
        val root = objectOrNull(wrapped(node)) ?: return emptyList()
        val list = array(root, "items") ?: array(root, "metrics") ?: array(root, "cards")
        val out = ArrayList<Metric>()
        if (list != null) {
            for (i in 0 until list.length()) {
                val row = list.optJSONObject(i) ?: continue
                val label = text(row, "label") ?: text(row, "name") ?: text(row, "key") ?: continue
                metricFrom(metricLabel(label), row)?.let { out.add(it) }
            }
            return out
        }
        for (key in root.keys()) {
            if (key == "status" || key == "reasons") continue
            metricFrom(metricLabel(key), root.opt(key))?.let { out.add(it) }
        }
        return out
    }

    fun overview(section: String?): Overview? {
        val root = objectOrNull(section) ?: return null
        val body = unwrap(section, "system") ?: section
        val core = objectOrNull(body) ?: root
        val meta = obj(core, "meta") ?: obj(root, "meta")
        val capital = obj(root, "capital") ?: obj(core, "capital") ?: obj(root, "funding")
        val liveNode = obj(core, "trading") ?: obj(core, "live_trading")
        val live = flag(liveNode, "enabled") ?: flag(liveNode, "on") ?: flag(core, "live_trading")
            ?: flag(core, "live") ?: flag(capital, "live")
        val liveNote = text(liveNode, "note") ?: text(liveNode, "reason")
            ?: text(core, "live_note")
        val windows = rows(
            core.opt("windows")?.toString() ?: core.opt("sessions")?.toString()
                ?: core.opt("market_windows")?.toString() ?: core.opt("hours")?.toString(),
            "items", "windows", "sessions", "markets", "hours"
        )
            .map { row ->
                Window(
                    name = text(row, "name") ?: text(row, "market") ?: text(row, "id") ?: "장",
                    open = text(row, "open") ?: text(row, "from") ?: text(row, "start"),
                    close = text(row, "close") ?: text(row, "to") ?: text(row, "end")
                )
            }
        val metricText = sectionValue(body, "metrics", "cards", "summary")
            ?: sectionValue(section, "metrics", "cards", "summary")
        val metricList = metrics(metricText).ifEmpty {
            // PC 가 카드 값을 안 보내면 자금에서 읽을 수 있는 것만 — 없는 칸은 화면이 `--` 로 둔다.
            listOfNotNull(
                (number(capital, "value") ?: number(obj(capital, "account_cap_krw"), "value")
                    ?: valueOf(capital, "capital_limit"))
                    ?.let { Metric("초기 운용 상향", it, null, null) },
                valueOf(capital, "broker_buying_power")?.let { Metric("매수 여력", it, null, null) }
                    ?: valueOf(capital, "buying_power")?.let { Metric("매수 여력", it, null, null) },
                valueOf(capital, "loss_limit")?.let { Metric("손실한도", it, null, null) },
                valueOf(capital, "cost")?.let { Metric("누적 비용", it, null, null) }
            )
        }
        // 실제 중계 `system.api_estimate_usd` — 원이 아니라 달러라 숫자로 섞지 않고 글자로 둔다.
        val apiCost = (core.opt("api_estimate_usd") as? Number)?.let { Metric("API 추정 비용", null, "$it", null) }
        val unitsText = sectionValue(section, "units", "unit_status", "strategies")
            ?: sectionValue(core.toString(), "units")
        return Overview(
            status = (text(core, "status") ?: metaStatus(core)).uppercase(),
            reasons = metaReasons(core).ifEmpty { reasons(meta) },
            asOf = text(core, "as_of") ?: text(core, "source_as_of") ?: text(core, "pc_time")
                ?: text(meta, "as_of"),
            live = live,
            liveNote = liveNote,
            reservation = text(core, "reservation") ?: text(core, "reserved")
                ?: text(core, "next_reservation"),
            windows = windows,
            metrics = if (apiCost != null) metricList + apiCost else metricList,
            guards = strings(core, "guards") + strings(core, "blocks"),
            notes = strings(core, "notes") +
                listOfNotNull(
                    text(core, "session")?.let { "장 구분: $it" },
                    text(core, "runner")?.let { "실행기: $it" }
                ),
            units = unitsText?.let { units(it) }
        )
    }

    fun searchHistory(section: String?): SearchHistory? {
        if (section.isNullOrBlank()) return null
        val body = unwrap(section, "search_history") ?: section
        val root = objectOrNull(body)
        // 실제 중계: `{"rows": [{"count", "day", "qualified", "searcher", "time", "kind"}]}`
        val items = rows(
            sectionValue(body, "rows", "items", "history", "records", "entries") ?: body,
            "rows", "items", "history", "records", "entries", "searches"
        ).map { row ->
            SearchRecord(
                at = text(row, "at") ?: text(row, "observed_at") ?: text(row, "searched_at")
                    ?: text(row, "created_at") ?: text(row, "time"),
                searcher = text(row, "searcher") ?: text(row, "searcher_name")
                    ?: text(row, "unit_id") ?: text(row, "unit"),
                symbol = text(row, "symbol"),
                name = text(row, "name"),
                result = text(row, "result") ?: text(row, "qualified")
                    ?: text(row, "status") ?: text(row, "signal_status"),
                reason = text(row, "reason") ?: strings(row, "block_reasons").firstOrNull()
                    ?: strings(row, "reasons").firstOrNull(),
                count = number(row, "count"),
                kind = text(row, "kind"),
                day = text(row, "day"),
                qualified = text(row, "qualified")
            )
        }
        return SearchHistory(listStatus(root, items.isNotEmpty()), metaReasons(root), items)
    }

    fun journal(section: String?): Journal? {
        if (section.isNullOrBlank()) return null
        val body = unwrap(section, "journal") ?: section
        val root = objectOrNull(body)
        val items = rows(
            sectionValue(body, "entries", "items", "rows", "trades", "journal") ?: body,
            "entries", "items", "rows", "trades", "journal"
        ).map { row ->
            JournalEntry(
                at = text(row, "at") ?: text(row, "filled_at") ?: text(row, "traded_at")
                    ?: text(row, "date") ?: text(row, "day") ?: text(row, "time")
                    ?: text(row, "created_at"),
                symbol = text(row, "symbol"),
                name = text(row, "name"),
                side = text(row, "side") ?: text(row, "action"),
                quantity = number(row, "quantity") ?: number(row, "qty"),
                price = number(row, "price") ?: number(row, "avg_fill_price"),
                pnl = number(row, "pnl") ?: number(row, "realized_pnl") ?: number(row, "profit")
                    ?: number(row, "net_realized"),
                note = text(row, "note") ?: text(row, "memo") ?: text(row, "reason"),
                filled = number(row, "filled") ?: number(row, "filled_quantity"),
                venue = text(row, "venue"),
                progress = text(row, "progress"),
                settled = text(row, "settled"),
                basis = number(row, "basis") ?: number(row, "sell_basis"),
                searchers = labels(row, "searchers") + labels(row, "hits")
            )
        }
        return Journal(listStatus(root, items.isNotEmpty()), metaReasons(root), items)
    }

    fun performance(section: String?): Performance? {
        if (section.isNullOrBlank()) return null
        val body = unwrap(section, "performance") ?: section
        val root = objectOrNull(body)
        // 실제 중계: `{"by_day": […], "summary": {"days", "net_realized"}}`
        val summary = sectionValue(body, "summary", "metrics", "cards")
        val list = rows(
            sectionValue(body, "by_day", "items", "rows", "periods", "returns", "series") ?: body,
            "by_day", "items", "rows", "periods", "returns", "series"
        ).mapNotNull { row ->
            val label = text(row, "day") ?: text(row, "label") ?: text(row, "period")
                ?: text(row, "date") ?: text(row, "name") ?: return@mapNotNull null
            Metric(
                label = label,
                realizedWon = number(row, "net_realized") ?: number(row, "pnl"),
                value = number(row, "net_realized") ?: number(row, "value")
                    ?: number(row, "pnl") ?: number(row, "return_krw"),
                text = text(row, "text") ?: text(row, "pct") ?: text(row, "return_pct"),
                note = text(row, "note") ?: text(row, "reason")
                    ?: number(row, "trades")?.let { "${it}건" }
            )
        }
        return Performance(listStatus(root, list.isNotEmpty()), metaReasons(root), metrics(summary), list)
    }

    fun searchers(section: String?): Searchers? {
        if (section.isNullOrBlank()) return null
        val body = unwrap(section, "searchers") ?: section
        val root = objectOrNull(body)
        // 실제 중계: `{"list": [{"enabled", "last_run", "name", "no"}]}`
        val items = rows(
            sectionValue(body, "list", "items", "rows", "searchers", "units") ?: body,
            "list", "items", "rows", "searchers", "units"
        ).mapNotNull { row ->
            val name = text(row, "name") ?: text(row, "searcher") ?: text(row, "strategy_name")
                ?: text(row, "id") ?: return@mapNotNull null
            Searcher(
                id = unitNo(row) ?: text(row, "searcher_id"),
                name = name,
                enabled = flag(row, "enabled") ?: flag(row, "on") ?: flag(row, "selected"),
                candidatesToday = number(row, "candidates_today") ?: number(row, "candidates")
                    ?: number(row, "found_today") ?: number(row, "count"),
                matchedToday = number(row, "matched_today") ?: number(row, "matched"),
                note = text(row, "note") ?: text(row, "rule") ?: text(row, "description"),
                lastRun = text(row, "last_run")
            )
        }
        return Searchers(listStatus(root, items.isNotEmpty()), metaReasons(root), items)
    }

    fun connections(section: String?): Connections? {
        if (section.isNullOrBlank()) return null
        val body = unwrap(section, "connections") ?: section
        val root = objectOrNull(body)
        // 실제 중계: `{"brokers": [{"name", "status"}], "sources": [{"name", "status"}]}`
        val grouped = ArrayList<Connection>()
        for ((key, groupLabel) in listOf("brokers" to "증권사", "sources" to "자료원")) {
            for (row in rows(sectionValue(body, key) ?: continue, key)) {
                val name = text(row, "name") ?: text(row, "service") ?: text(row, "id")
                    ?: continue
                grouped.add(
                    Connection(
                        name = name,
                        status = text(row, "status") ?: text(row, "state"),
                        at = text(row, "at") ?: text(row, "as_of") ?: text(row, "updatedAt")
                            ?: text(row, "checked_at") ?: text(row, "last_run"),
                        note = text(row, "note") ?: text(row, "reason") ?: text(row, "detail"),
                        group = groupLabel
                    )
                )
            }
        }
        val items = if (grouped.isNotEmpty()) {
            grouped
        } else {
            rows(
                sectionValue(body, "items", "rows", "connections", "services", "list") ?: body,
                "items", "rows", "connections", "services", "list"
            ).mapNotNull { row ->
                val name = text(row, "name") ?: text(row, "service") ?: text(row, "id")
                    ?: return@mapNotNull null
                Connection(
                    name = name,
                    status = text(row, "status") ?: text(row, "state"),
                    at = text(row, "at") ?: text(row, "as_of") ?: text(row, "updatedAt")
                        ?: text(row, "checked_at"),
                    note = text(row, "note") ?: text(row, "reason") ?: text(row, "detail")
                )
            }
        }
        return Connections(listStatus(root, items.isNotEmpty()), metaReasons(root), items)
    }

    // ------------------------------------------------------------ 장중 검색 (v4.7.0)

    /** 글자든 숫자든 한 값으로 — 등락률이 `-1.2`(숫자)로 와도 읽는다. */
    private fun scalar(parent: JSONObject?, vararg keys: String): String? {
        for (key in keys) {
            val value = parent?.opt(key) ?: continue
            when (value) {
                is String -> value.trim().ifEmpty { null }?.let { return it }
                is Number -> return value.toString()
                is Boolean -> return value.toString()
            }
        }
        return null
    }

    private fun intradayRow(row: JSONObject): IntradayRow? {
        val symbol = text(row, "symbol") ?: text(row, "code") ?: text(row, "ticker")
            ?: text(row, "stock_code")
        val name = text(row, "name") ?: text(row, "company") ?: text(row, "stock_name")
            ?: text(row, "company_name")
        if (symbol == null && name == null) return null
        val searchers = LinkedHashSet<String>()
        searchers.addAll(labels(row, "searchers"))
        searchers.addAll(labels(row, "matched_searchers"))
        text(row, "searcher")?.let { searchers.add(it) }
        text(row, "searcher_name")?.let { searchers.add(it) }
        text(row, "unit_id")?.let { searchers.add(it) }
        text(row, "unit")?.let { searchers.add(it) }
        return IntradayRow(
            symbol = symbol ?: name ?: "--",
            name = name,
            searchers = searchers.toList(),
            at = text(row, "at") ?: text(row, "captured_at") ?: text(row, "observed_at")
                ?: text(row, "detected_at") ?: text(row, "found_at") ?: text(row, "time")
                ?: text(row, "updated_at") ?: text(row, "created_at"),
            price = number(row, "price") ?: number(row, "current_price")
                ?: valueOf(row, "price") ?: valueOf(row, "current_price") ?: number(row, "last_price"),
            changePct = scalar(row, "change_pct", "change_rate", "pct", "rate"),
            tradeValue = number(row, "trade_value") ?: number(row, "trading_value")
                ?: number(row, "trade_value_krw") ?: number(row, "amount")
                ?: number(row, "value_krw"),
            status = text(row, "status") ?: text(row, "signal_status") ?: text(row, "state"),
            note = text(row, "note") ?: text(row, "reason") ?: strings(row, "reasons").firstOrNull(),
            rankScore = number(row, "rank_score") ?: number(row, "rank"),
            mode = text(row, "mode"),
            models = modelsOf(row),
            lastCloses = closesOf(row)
        )
    }

    /** 섹션 글 하나에서 장중 줄만 골라 읽는다. */
    fun intraday(section: String?): Intraday? {
        if (section.isNullOrBlank()) return null
        val body = unwrap(section, INTRADAY_SECTION) ?: section
        val root = objectOrNull(body)
        val rows = rows(
            sectionValue(body, "items", "rows", "candidates", "entries", "intraday") ?: body,
            "items", "rows", "candidates", "entries", "intraday"
        )
        return Intraday(listStatus(root, rows.isNotEmpty()), metaReasons(root), rows.mapNotNull { intradayRow(it) })
    }

    private fun isIntraday(row: JSONObject): Boolean {
        val marker = (text(row, "session") ?: text(row, "session_type") ?: text(row, "phase")
            ?: text(row, "type") ?: text(row, "market_phase") ?: "").uppercase()
        if (marker.contains("INTRADAY") || marker.contains("JANGJUNG") || marker == "LIVE") return true
        return flag(row, "intraday") == true
    }

    /**
     * 장중 검색기 포착 목록 — 집 PC 가 어떤 모양으로 올려도 찾아낸다.
     *
     * ① `sections.intraday_candidates` ② `sections.closing_candidates.intraday`
     * ③ `closing_candidates.items` 중 `session/type == intraday` ④ `search_history` 의 장중 줄
     * 어디에도 없으면 **대기**([Intraday.waiting]) — 목록을 지어내지 않는다.
     */
    fun intraday(relay: Relay): Intraday {
        relay.section(INTRADAY_SECTION)?.let { section ->
            intraday(section)?.let { if (it.items.isNotEmpty()) return it }
        }
        val closing = relay.section("closing_candidates")
        if (closing != null) {
            sectionValue(closing, "intraday")?.let { nested ->
                intraday(nested)?.let { if (it.items.isNotEmpty()) return it }
            }
            val mixed = rows(
                sectionValue(closing, "items", "rows", "candidates") ?: closing,
                "items", "rows", "candidates"
            ).filter { isIntraday(it) }.mapNotNull { intradayRow(it) }
            if (mixed.isNotEmpty()) return Intraday("OK", emptyList(), mixed)
        }
        val history = relay.section("search_history")
        if (history != null) {
            val body = unwrap(history, "search_history") ?: history
            val fromHistory = rows(
                sectionValue(body, "items", "rows", "history", "records") ?: body,
                "items", "rows", "history", "records"
            ).filter { isIntraday(it) }.mapNotNull { intradayRow(it) }
            if (fromHistory.isNotEmpty()) return Intraday("OK", emptyList(), fromHistory)
        }
        return Intraday("WAITING", listOf("INTRADAY_NOT_REPORTED"), emptyList())
    }

    /** 중계 스냅샷 → 메뉴별 값. 섹션이 없으면 null 이고 [Reading.missing] 에 남는다. */
    fun read(relay: Relay): Reading {
        val missing = ArrayList<String>()
        fun section(name: String): String? {
            val value = relay.section(name)
            if (value == null) missing.add(name)
            return value
        }

        val system = section("system")
        val candidatesSection = section("closing_candidates")
        val historySection = section("search_history")
        val journalSection = section("journal")
        val performanceSection = section("performance")
        val searchersSection = section("searchers")
        val accountSection = section("account")
        val connectionsSection = section("connections")
        val newsSection = section("news")

        // 집 PC 의 `system` 섹션은 `{"system": {…}, "units": […], "capital": {…}}` 모양이다(PR #25 계약).
        // 안쪽 `system` 블록과 바깥 키를 둘 다 본다.
        val core = sectionValue(system, "system") ?: system
        val capital = sectionValue(core, "capital", "funding", "fund", "account_capital")
            ?: sectionValue(system, "capital", "funding", "fund", "account_capital")
        val unitsText = sectionValue(system, "units", "unit_status", "strategies")
            ?: sectionValue(core, "units")
        val positionsText = sectionValue(accountSection, "positions", "holdings")
        val ordersText = sectionValue(accountSection, "orders", "internal_orders")
        val fillsText = sectionValue(accountSection, "fills", "internal_fills")
        val stopText = sectionValue(core, "stop_session", "full_stop", "stop")
            ?: sectionValue(system, "stop_session", "full_stop", "stop")
        // 실제 중계의 `system.emergency_stop` 은 참/거짓 한 값이다 — 걸림/없음/모름을 그대로 옮긴다.
        val emergency = flag(objectOrNull(core), "emergency_stop")
            ?: flag(objectOrNull(system), "emergency_stop")

        val stop = when {
            stopText != null -> stop(stopText)
            emergency != null -> Stop(
                registered = null,
                mode = null,
                operational = null,
                haltLatched = emergency,
                latchedAt = null,
                killState = null,
                reason = if (emergency) "EMERGENCY_STOP_ON" else null,
                error = null
            )
            system == null -> stopError("중계에 운용 현황(system)이 아직 없습니다")
            else -> stopError("STOP_STATE_NOT_IN_SNAPSHOT")
        }
        val accountNode = sectionObject(accountSection, "account")

        return Reading(
            funding = capital?.let { funding(it) },
            positions = positionsText?.let { positions(it) },
            units = unitsText?.let { units(it) },
            candidates = candidatesSection?.let { candidates(it) },
            news = newsSection?.let { news(it, 20) },
            orders = ordersText?.let { orders(it) } ?: emptyList(),
            orderStatus = accountSection?.let { ledgerStatus(it, "orders_meta") }
                ?: ordersText?.let { ledgerStatus(it, "meta") },
            orderReasons = accountSection?.let { ledgerReasons(it, "orders_meta") }
                ?: ordersText?.let { ledgerReasons(it, "meta") } ?: emptyList(),
            fills = fillsText?.let { fills(it) } ?: emptyList(),
            fillStatus = accountSection?.let { ledgerStatus(it, "fills_meta") }
                ?: fillsText?.let { ledgerStatus(it, "meta") },
            fillReasons = accountSection?.let { ledgerReasons(it, "fills_meta") }
                ?: fillsText?.let { ledgerReasons(it, "meta") } ?: emptyList(),
            stop = stop,
            overview = overview(system),
            searchHistory = searchHistory(historySection),
            journal = journal(journalSection),
            performance = performance(performanceSection),
            searchers = searchers(searchersSection),
            connections = connections(connectionsSection),
            intraday = intraday(relay),
            scores = relay.scores.takeIf { it.rows.isNotEmpty() || it.count != null || it.updatedAt != null },
            accountAlias = text(accountNode, "alias") ?: text(accountNode, "name"),
            reconciled = text(accountNode, "reconciled")
                ?: flag(accountNode, "reconciled")?.let { if (it) "RECONCILED" else "NOT_RECONCILED" },
            missing = missing.distinct(),
            errors = emptyList(),
            // v4.8.1 검색 이력 — 블록이 없으면 error=BLOCK_MISSING 으로 남고 화면은 '이전 응답'으로 말한다.
            closingScan = GemsScan.closingScan(sectionValue(searchersSection, "closing_scan")),
            session = GemsScan.session(sectionValue(historySection, "session")),
            liveScan = GemsScan.liveScan(
                sectionValue(core, "live_scan") ?: sectionValue(system, "live_scan")
            ),
            funnel = GemsScan.funnel(
                sectionObject(core, "funnel") ?: sectionObject(system, "funnel")
            )
        )
    }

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
     * 금콩 워크스페이스(노르 방)로 넘길 글. 종목·후보·근거를 **서버가 준 값 그대로**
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
