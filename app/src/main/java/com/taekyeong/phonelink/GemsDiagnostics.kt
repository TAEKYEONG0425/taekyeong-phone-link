package com.taekyeong.phonelink

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Duration
import java.time.LocalDateTime
import java.util.Base64
import java.util.Locale
import java.util.zip.InflaterInputStream
import org.json.JSONArray
import org.json.JSONObject

/**
 * GEMS 신규 심사 진단 API(`sections.system.rule_diagnostics`, v1) 해석 (v5.0.5).
 *
 * 집 PC 모니터가 `POST /api/gems/snapshot` 으로 올리는 `rule_diagnostics` 블록을 읽는다.
 * 이 객체는 **화면도 네트워크도 만들지 않는 순수 함수**라 기기 없이 JUnit 으로 확인한다.
 *
 * 지키는 것
 *  - `version` 이 없거나 1 이 아니면 `미연동`으로 둔다(null).
 *  - 실거래 가동 여부는 이 블록이 아니라 `system.system.runner`·`pc_time` 으로만 판단한다.
 *  - `sent=true` 는 주문 전송 경로 호출이라는 뜻일 뿐 — 증권사 접수·체결은 기존 주문·체결로 본다.
 *  - `pct` 는 0~100 백분율 그대로 쓴다(100을 다시 곱하지 않는다).
 *  - `QUOTE_READY == 0` 만으로 시세 연결 장애라고 단정하지 않는다.
 *  - 압축 이력은 작업 스레드에서만 풀고, 해제 크기 상한 8,000,000 바이트를 넘으면 멈춘다.
 */
internal object GemsDiagnostics {

    const val VERSION = 1
    const val MAX_HISTORY_DECOMPRESSED = 8_000_000
    const val MAX_RECENT = 30
    const val MAX_REVIEWS = 50

    // ------------------------------------------------------------ 공통

    private fun text(v: Any?): String? = when (v) {
        null -> null
        is JSONObject -> null
        JSONObject.NULL -> null
        else -> v.toString().trim().takeIf { it.isNotEmpty() && it != "null" }
    }

    private fun textOf(node: JSONObject?, key: String): String? = text(node?.opt(key))

    private fun longOf(node: JSONObject?, key: String): Long? {
        if (node == null || !node.has(key) || node.isNull(key)) return null
        val value = node.opt(key)
        return when (value) {
            is Number -> if (value.toDouble().isFinite()) Math.round(value.toDouble()) else null
            is String -> value.trim().toLongOrNull()
            else -> null
        }
    }

    private fun doubleOf(node: JSONObject?, key: String): Double? {
        if (node == null || !node.has(key) || node.isNull(key)) return null
        val value = node.opt(key)
        return when (value) {
            is Number -> value.toDouble().takeIf { it.isFinite() }
            is String -> value.trim().toDoubleOrNull()?.takeIf { it.isFinite() }
            else -> null
        }
    }

    private fun boolOf(node: JSONObject?, key: String): Boolean? {
        if (node == null || !node.has(key) || node.isNull(key)) return null
        val value = node.opt(key)
        return when (value) {
            is Boolean -> value
            is Number -> value.toInt() != 0
            is String -> when (value.trim().lowercase(Locale.ROOT)) {
                "true", "1", "yes", "on" -> true
                "false", "0", "no", "off" -> false
                else -> null
            }
            else -> null
        }
    }

    private fun objOf(node: JSONObject?, key: String): JSONObject? {
        if (node == null || !node.has(key) || node.isNull(key)) return null
        return node.optJSONObject(key)
    }

    private fun arrayOf(node: JSONObject?, key: String): JSONArray? {
        if (node == null || !node.has(key) || node.isNull(key)) return null
        return node.optJSONArray(key)
    }

    private fun objects(array: JSONArray?): List<JSONObject> {
        if (array == null) return emptyList()
        val out = ArrayList<JSONObject>()
        for (i in 0 until array.length()) array.optJSONObject(i)?.let { out.add(it) }
        return out
    }

    private fun stringList(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until array.length()) {
            val value = array.opt(i) ?: continue
            if (value == JSONObject.NULL) continue
            val s = value.toString().trim()
            if (s.isNotEmpty()) out.add(s)
        }
        return out
    }

    private fun doubleList(array: JSONArray?): List<Double> {
        if (array == null) return emptyList()
        val out = ArrayList<Double>()
        for (i in 0 until array.length()) {
            val v = array.opt(i)
            if (v is Number && v.toDouble().isFinite()) out.add(v.toDouble())
        }
        return out
    }

    private fun reasonsOf(obj: JSONObject?): List<Pair<String, Long>> {
        if (obj == null) return emptyList()
        val out = ArrayList<Pair<String, Long>>()
        for (key in obj.keys()) longOf(obj, key)?.let { out.add(key to it) }
        return out.sortedWith(compareByDescending<Pair<String, Long>> { it.second }.thenBy { it.first })
    }

    // ------------------------------------------------------------ 표시 이름

    /** `history.columns` 와 종목별 행에 공통으로 쓰는 한국어 이름. 모르는 코드는 원문 그대로. */
    fun reasonLabel(code: String?, missing: List<String> = emptyList()): String {
        val raw = code?.trim()?.takeIf { it.isNotEmpty() } ?: return "사유 미수신"
        val base = when (raw.uppercase(Locale.ROOT)) {
            "MISSING_INPUTS" -> {
                val parts = missing.map { missingLabel(it) }
                if (parts.isEmpty()) "자료 부족" else "자료 부족 (" + parts.joinToString(", ") + ")"
            }
            "CONDITION_INVALID" -> "매수 조건 미충족"
            "R3_RULE_NEWS_STALE" -> "뉴스 자료 유효시간 경과"
            "R3_RULE_NEWS_RISK" -> "뉴스 위험"
            "QUEUE_TIMEOUT" -> "대기열 시간 초과"
            "REVIEW_TIMEOUT" -> "심사 시간 초과"
            "SIGNAL_EXPIRED" -> "신호 만료"
            "STALE_TRADE" -> "체결 시세 유효시간 경과"
            "STALE_QUOTE" -> "호가 유효시간 경과"
            "STALE_ACCOUNT" -> "계좌 정보 유효시간 경과"
            "API_TIMEOUT" -> "API 응답 지연"
            "API_RATE_LIMIT" -> "API 호출 제한"
            "REFRESH_LIMIT" -> "재조회 한도"
            "SURGE_600_CONFIRMED" -> "600% 상승 이력 확인(제외)"
            "ADJUSTED_HISTORY_UNVERIFIED" -> "수정주가 이력 미확인"
            "RISK_REJECTED" -> "위험 심사 차단"
            "INSUFFICIENT_CASH" -> "현금 부족"
            "DUPLICATE_ORDER" -> "중복 주문"
            "ORDER_STATUS_UNKNOWN" -> "주문 결과 미확인"
            "OTHER" -> "상세 사유 미확인"
            else -> raw
        }
        return base
    }

    fun missingLabel(code: String): String = when (code.trim().lowercase(Locale.ROOT)) {
        "history" -> "전일 일봉"
        "prior" -> "장초 거래량"
        "grid" -> "주봉 격자"
        "band" -> "완료 5분봉"
        else -> code
    }

    fun venueLabel(venue: String?): String = when (venue?.trim()?.uppercase(Locale.ROOT)) {
        "KRX" -> "KRX"
        "NXT" -> "NXT"
        null, "" -> "거래소 미수신"
        else -> venue
    }

    fun stageLabel(stage: String?): String = when (stage?.trim()?.uppercase(Locale.ROOT)) {
        "PRECHECK" -> "사전 확인"
        "REVIEW" -> "매수 본심사"
        null, "" -> "단계 미수신"
        else -> stage
    }

    fun strategyLabel(strategy: String?): String = when (strategy?.trim()?.uppercase(Locale.ROOT)) {
        "SWING" -> "종가 스윙"
        "OPEN" -> "장초 돌파"
        "BAND" -> "볼린저 하단 복귀"
        null, "" -> "전략 미확정"
        else -> strategy
    }

    fun sentLabel(sent: Boolean?): String = when (sent) {
        true -> "주문 전송 경로 호출"
        false -> "전송 안 함"
        null -> "전송 미확인"
    }

    /** `_ms` 를 보기 쉬운 초로. 60초 이상은 `1분 5.20초`. 값이 없으면 `--`. */
    fun secondsText(ms: Double?): String {
        if (ms == null) return "--"
        val sign = if (ms < 0) "-" else ""
        val abs = Math.abs(ms)
        return if (abs >= 60_000.0) {
            val minutes = (abs / 60_000.0).toInt()
            String.format(Locale.US, "%s%d분 %.2f초", sign, minutes, (abs - minutes * 60_000.0) / 1000.0)
        } else {
            String.format(Locale.US, "%s%.2f초", sign, abs / 1000.0)
        }
    }

    fun secondsText(ms: Long?): String = if (ms == null) "--" else secondsText(ms.toDouble())

    // ------------------------------------------------------------ 차단 사유 13종 묶음

    val REASON_CATEGORIES = listOf(
        "자료 부족", "매수 조건 미충족", "뉴스 유효시간 초과", "시세 유효시간 초과",
        "계좌 자료 유효시간 초과", "대기열 시간 초과", "심사시간 초과", "API 호출 제한",
        "API 응답 지연", "위험 심사 차단", "600% 상승 이력 제외", "중복 주문 방지", "매수 가능 금액 부족"
    )

    /** 코드 → 13종 묶음 이름. 모르는 코드는 `기타 · {코드}`. */
    fun reasonCategory(code: String?): String {
        val raw = code?.trim()?.takeIf { it.isNotEmpty() } ?: return "사유 미수신"
        return when (raw.uppercase(Locale.ROOT)) {
            "MISSING_INPUTS" -> "자료 부족"
            "CONDITION_INVALID" -> "매수 조건 미충족"
            "R3_RULE_NEWS_STALE", "R3_RULE_NEWS_RISK" -> "뉴스 유효시간 초과"
            "STALE_TRADE", "STALE_QUOTE" -> "시세 유효시간 초과"
            "STALE_ACCOUNT" -> "계좌 자료 유효시간 초과"
            "QUEUE_TIMEOUT" -> "대기열 시간 초과"
            "REVIEW_TIMEOUT", "SIGNAL_EXPIRED" -> "심사시간 초과"
            "API_RATE_LIMIT", "REFRESH_LIMIT" -> "API 호출 제한"
            "API_TIMEOUT" -> "API 응답 지연"
            "RISK_REJECTED" -> "위험 심사 차단"
            "SURGE_600_CONFIRMED", "ADJUSTED_HISTORY_UNVERIFIED" -> "600% 상승 이력 제외"
            "DUPLICATE_ORDER" -> "중복 주문 방지"
            "INSUFFICIENT_CASH" -> "매수 가능 금액 부족"
            "ORDER_STATUS_UNKNOWN" -> "주문 결과 미확인"
            "OTHER" -> "상세 사유 미확인"
            else -> "기타 · " + raw
        }
    }

    class ReasonBucket(val label: String, val count: Long)

    /** 13종 묶음을 고정 순서로, 그 밖의 코드(주문 결과 미확인 등)는 뒤에 붙인다. */
    fun reasonBuckets(reasons: Map<String, Long>): List<ReasonBucket> {
        val counts = LinkedHashMap<String, Long>()
        for (label in REASON_CATEGORIES) counts[label] = 0L
        for ((code, n) in reasons) {
            val label = reasonCategory(code)
            counts[label] = (counts[label] ?: 0L) + n
        }
        val extra = counts.filterKeys { it !in REASON_CATEGORIES }
        val out = ArrayList<ReasonBucket>()
        for (label in REASON_CATEGORIES) out.add(ReasonBucket(label, counts[label] ?: 0L))
        for ((label, n) in extra) out.add(ReasonBucket(label, n))
        return out
    }

    // ------------------------------------------------------------ 집계·준비율·행

    class Summary(
        val count: Long?,
        val symbols: Long?,
        val timed: Long?,
        val avgMs: Double?,
        val p50Ms: Double?,
        val p95Ms: Double?,
        val maxMs: Double?,
        val over40s: Long?,
        val apiCount: Long?,
        val apiWaitMs: Double?,
        val apiMaxWaitMs: Double?,
        val refreshCount: Long?,
        val refreshKnown: Long?,
        val historyRequests: Long?,
        val historyKnown: Long?,
        val missingSymbols: Long?,
        val sent: Long?,
        val unknownSent: Long?,
        val reasons: List<Pair<String, Long>>
    ) {
        val reasonMap: Map<String, Long> get() = reasons.toMap()
    }

    private fun summary(node: JSONObject?): Summary? {
        if (node == null) return null
        return Summary(
            count = longOf(node, "count"),
            symbols = longOf(node, "symbols"),
            timed = longOf(node, "timed"),
            avgMs = doubleOf(node, "avg_ms"),
            p50Ms = doubleOf(node, "p50_ms"),
            p95Ms = doubleOf(node, "p95_ms"),
            maxMs = doubleOf(node, "max_ms"),
            over40s = longOf(node, "over_40s"),
            apiCount = longOf(node, "api_count"),
            apiWaitMs = doubleOf(node, "api_wait_ms"),
            apiMaxWaitMs = doubleOf(node, "api_max_wait_ms"),
            refreshCount = longOf(node, "refresh_count"),
            refreshKnown = longOf(node, "refresh_known"),
            historyRequests = longOf(node, "history_requests"),
            historyKnown = longOf(node, "history_known"),
            missingSymbols = longOf(node, "missing_symbols"),
            sent = longOf(node, "sent"),
            unknownSent = longOf(node, "unknown_sent"),
            reasons = reasonsOf(objOf(node, "reasons"))
        )
    }

    class ApiCall(
        val tr: String?,
        val waitMs: Double?,
        val responseMs: Double?,
        val status: String?,
        val atMs: Double?
    )

    class RefreshCall(val atMs: Double?, val reason: String?)

    /** 종목별 심사 한 줄 — `recent[]`·`reviews[]`·`history` 행 모두 같은 모양. */
    class Row(
        val at: String?,
        val symbol: String?,
        val venue: String?,
        val stage: String?,
        val strategy: String?,
        val totalMs: Double?,
        val queueMs: Double?,
        val attempts: Long?,
        val apiCount: Long?,
        val apiWaitMs: Double?,
        val apiMaxWaitMs: Double?,
        val apiResponseMs: Double?,
        val historyRequests: Long?,
        val refreshCount: Long?,
        val reason: String?,
        val sent: Boolean?,
        val missing: List<String>,
        val api: List<ApiCall> = emptyList(),
        val refresh: List<RefreshCall> = emptyList(),
        val name: String? = null,
        val fromHistory: Boolean = false
    ) {
        val reasonText: String get() = reasonLabel(reason, missing)
        val reasonGroup: String get() = reasonCategory(reason)
        val stageText: String get() = stageLabel(stage)
        val strategyText: String get() = strategyLabel(strategy)
        val totalText: String get() = secondsText(totalMs)
    }

    private fun apiCalls(node: JSONObject?): List<ApiCall> {
        val out = ArrayList<ApiCall>()
        for (row in objects(arrayOf(node, "api"))) {
            out.add(ApiCall(
                tr = textOf(row, "tr"),
                waitMs = doubleOf(row, "wait_ms"),
                responseMs = doubleOf(row, "response_ms"),
                status = textOf(row, "status"),
                atMs = doubleOf(row, "at_ms")
            ))
        }
        return out
    }

    private fun refreshCalls(node: JSONObject?): List<RefreshCall> {
        val out = ArrayList<RefreshCall>()
        for (row in objects(arrayOf(node, "refresh"))) {
            out.add(RefreshCall(atMs = doubleOf(row, "at_ms"), reason = textOf(row, "reason")))
        }
        return out
    }

    fun rowOf(node: JSONObject, names: Map<String, String> = emptyMap(), fromHistory: Boolean = false): Row {
        val symbol = textOf(node, "symbol")?.padStart(6, '0')
        return Row(
            at = textOf(node, "at"),
            symbol = symbol,
            venue = textOf(node, "venue"),
            stage = textOf(node, "stage"),
            strategy = textOf(node, "strategy"),
            totalMs = doubleOf(node, "total_ms"),
            queueMs = doubleOf(node, "queue_ms"),
            attempts = longOf(node, "attempts"),
            apiCount = longOf(node, "api_count"),
            apiWaitMs = doubleOf(node, "api_wait_ms"),
            apiMaxWaitMs = doubleOf(node, "api_max_wait_ms"),
            apiResponseMs = doubleOf(node, "api_response_ms"),
            historyRequests = longOf(node, "history_requests"),
            refreshCount = longOf(node, "refresh_count"),
            reason = textOf(node, "reason"),
            sent = boolOf(node, "sent"),
            missing = stringList(arrayOf(node, "missing")),
            api = apiCalls(node),
            refresh = refreshCalls(node),
            name = symbol?.let { names[it] },
            fromHistory = fromHistory
        )
    }

    class ReadyItem(val key: String, val label: String, val count: Long?, val pct: Double?)

    class Readiness(
        val at: String?,
        val market: String?,
        val total: Long?,
        val current: Boolean?,
        val opening: Long?,
        val partialOrMissing: Long?,
        val missingAll: Long?,
        val recovering: Long?,
        val requests: Long?,
        val currentWaitMs: Double?,
        val maxWaitMs: Double?,
        val historyRequests: Long?,
        val finished: Long?,
        val reviewing: Long?,
        val account: Boolean?,
        val workerError: String?,
        val workerIdleSec: Double?,
        val tradeSec: List<Double>,
        val quoteSec: List<Double>,
        val readySwing: Long?,
        val readyOpen: Long?,
        val readyBand: Long?,
        val reasons: List<Pair<String, Long>>,
        val counts: Map<String, Long?>,
        val pct: Map<String, Double?>,
        val priorities: List<Pair<String, Long>>
    ) {
        fun countOf(key: String): Long? = counts[key]
        fun pctOf(key: String): Double? = pct[key]
        fun items(): List<ReadyItem> = READY_ITEMS.map { (key, label) -> ReadyItem(key, label, counts[key], pct[key]) }
    }

    /** 9종 자료 준비 항목 — 코드와 한국어 이름. */
    val READY_ITEMS = listOf(
        "DAILY_READY" to "전일 일봉",
        "WEEKLY_READY" to "완성 주봉",
        "GRID_READY" to "주봉 격자",
        "OPEN_VOLUME_READY" to "장초 거래량",
        "INTRADAY_BAR_READY" to "장중 분봉",
        "BOLLINGER_READY" to "볼린저 자료",
        "TRADE_READY" to "실시간 체결 시세",
        "QUOTE_READY" to "주문 심사용 호가",
        "ACCOUNT_READY" to "계좌 확인"
    )

    private fun readiness(node: JSONObject?): Readiness? {
        if (node == null) return null
        val countsNode = objOf(node, "counts")
        val pctNode = objOf(node, "pct")
        val counts = LinkedHashMap<String, Long?>()
        val pct = LinkedHashMap<String, Double?>()
        for ((key, _) in READY_ITEMS) {
            counts[key] = longOf(countsNode, key)
            pct[key] = doubleOf(pctNode, key)
        }
        val ready = objOf(node, "ready")
        val priorities = reasonsOf(objOf(node, "priorities")).sortedBy { it.first }
        return Readiness(
            at = textOf(node, "at"),
            market = textOf(node, "market"),
            total = longOf(node, "total"),
            current = boolOf(node, "current"),
            opening = longOf(node, "opening"),
            partialOrMissing = longOf(node, "partial_or_missing"),
            missingAll = longOf(node, "missing_all"),
            recovering = longOf(node, "recovering"),
            requests = longOf(node, "requests"),
            currentWaitMs = doubleOf(node, "current_wait_ms"),
            maxWaitMs = doubleOf(node, "max_wait_ms"),
            historyRequests = longOf(node, "history_requests"),
            finished = longOf(node, "finished"),
            reviewing = longOf(node, "reviewing"),
            account = boolOf(node, "account"),
            workerError = textOf(node, "worker_error"),
            workerIdleSec = doubleOf(node, "worker_idle_sec"),
            tradeSec = doubleList(arrayOf(node, "trade_sec")),
            quoteSec = doubleList(arrayOf(node, "quote_sec")),
            readySwing = longOf(ready, "SWING"),
            readyOpen = longOf(ready, "OPEN"),
            readyBand = longOf(ready, "BAND"),
            reasons = reasonsOf(objOf(node, "reasons")),
            counts = counts,
            pct = pct,
            priorities = priorities
        )
    }

    class History(
        val columns: List<String>,
        val total: Long?,
        val included: Long?,
        val truncated: Boolean?,
        val rowsZlibBase64: String?
    )

    private fun history(node: JSONObject?): History? {
        if (node == null) return null
        return History(
            columns = stringList(arrayOf(node, "columns")),
            total = longOf(node, "total"),
            included = longOf(node, "included"),
            truncated = boolOf(node, "truncated"),
            rowsZlibBase64 = textOf(node, "rows_zlib_base64")
        )
    }

    class Diagnostics(
        val version: Int,
        val day: String?,
        val authority: String?,
        val publishedAt: String?,
        val invalidRecords: Long?,
        val all: Summary?,
        val precheck: Summary?,
        val review: Summary?,
        val venues: Map<String, Summary?>,
        val recent: List<Row>,
        val reviews: List<Row>,
        val readiness: Readiness?,
        val history: History?
    )

    private fun diagnosticsNode(root: JSONObject?): JSONObject? =
        objOf(root, "rule_diagnostics") ?: objOf(objOf(root, "system"), "rule_diagnostics")

    /** 지원하지 않는 버전을 화면에 알려 주려고 버전만 따로 읽는다. */
    fun versionOf(root: JSONObject?): Int? = diagnosticsNode(root)?.let { longOf(it, "version")?.toInt() }

    /** `rule_diagnostics` 블록을 읽는다. 없거나 version != 1 이면 null(미연동). */
    fun parse(root: JSONObject?, names: Map<String, String> = emptyMap()): Diagnostics? {
        val node = diagnosticsNode(root) ?: return null
        val version = longOf(node, "version")?.toInt() ?: return null
        if (version != VERSION) return null
        val summaryNode = objOf(node, "summary")
        val venues = LinkedHashMap<String, Summary?>()
        val venuesNode = objOf(node, "venues")
        if (venuesNode != null) {
            for (key in listOf("KRX", "NXT")) venues[key] = summary(objOf(venuesNode, key))
            for (key in venuesNode.keys()) if (!venues.containsKey(key)) venues[key] = summary(objOf(venuesNode, key))
        }
        val recent = objects(arrayOf(node, "recent")).take(MAX_RECENT).map { rowOf(it, names) }
        val reviews = objects(arrayOf(node, "reviews")).take(MAX_REVIEWS).map { rowOf(it, names) }
        return Diagnostics(
            version = version,
            day = textOf(node, "day"),
            authority = textOf(node, "authority"),
            publishedAt = textOf(node, "published_at"),
            invalidRecords = longOf(node, "invalid_records"),
            all = summary(objOf(summaryNode, "all")),
            precheck = summary(objOf(summaryNode, "precheck")),
            review = summary(objOf(summaryNode, "review")),
            venues = venues,
            recent = recent,
            reviews = reviews,
            readiness = readiness(objOf(node, "readiness")),
            history = history(objOf(node, "history"))
        )
    }

    /** 준비 현황의 현재/과거 표시. `runner == ACTIVE`·PC 최신·`current==true`·40초 미만을 모두 만족해야 현재다. */
    class Freshness(val isCurrent: Boolean, val tags: List<String>)

    fun freshness(r: Readiness?, runner: String?, pcFresh: Boolean, now: LocalDateTime): Freshness {
        if (r == null) return Freshness(false, listOf("미연동"))
        val tags = ArrayList<String>()
        val at = r.at?.kst()
        val age = at?.let { Duration.between(it, now).seconds }
        if (r.current == false) tags.add("마지막 기록")
        if (at == null) tags.add("발행 시각 미수신")
        else if (age != null && age < 0) tags.add("시각 확인 필요")
        else if (age != null && age >= 40) tags.add("과거 자료")
        val runnerActive = runner?.trim()?.uppercase(Locale.ROOT) == "ACTIVE"
        if (!runnerActive) tags.add("진단 시점 기준 · 실거래 비가동")
        if (!pcFresh) tags.add("PC 상태 오래됨")
        val current = r.current == true && age != null && age in 0..39 && runnerActive && pcFresh
        return Freshness(current, if (current) emptyList() else tags)
    }

    // ------------------------------------------------------------ 전체 심사 이력 압축 해제

    /** 작업 스레드에서 표준 Base64 → zlib → UTF-8 JSON 을 복원한다. 최대 해제 크기를 넘으면 멈춘다. */
    fun inflateBase64Zlib(text: String, maxBytes: Int = MAX_HISTORY_DECOMPRESSED): String {
        val clean = text.filterNot { it.isWhitespace() }
        val compressed = try {
            Base64.getDecoder().decode(clean)
        } catch (t: IllegalArgumentException) {
            throw IllegalArgumentException("이력 Base64 형식이 올바르지 않습니다", t)
        }
        val out = ByteArrayOutputStream()
        InflaterInputStream(ByteArrayInputStream(compressed)).use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n <= 0) break
                if (out.size() + n > maxBytes) {
                    throw IllegalStateException("이력 압축 해제 크기가 상한(" + String.format(Locale.US, "%,d", maxBytes) + "바이트)을 넘습니다")
                }
                out.write(buffer, 0, n)
            }
        }
        return out.toString("UTF-8")
    }

    class HistoryDecode(
        val ok: Boolean,
        val rows: List<Row>,
        val error: String?,
        val empty: Boolean
    )

    /** `history.columns` 순서대로 각 행을 매핑한다(`api`·`refresh` 상세 배열은 history 에 없다). */
    fun mapHistory(array: JSONArray, columns: List<String>, names: Map<String, String> = emptyMap()): List<Row> {
        val index = HashMap<String, Int>()
        for ((i, name) in columns.withIndex()) index[name] = i
        val out = ArrayList<Row>(array.length())
        for (i in 0 until array.length()) {
            val line = array.optJSONArray(i) ?: continue
            fun raw(key: String): Any? = index[key]?.let { idx -> if (idx < line.length()) line.opt(idx) else null }
            fun str(key: String): String? {
                val v = raw(key) ?: return null
                if (v == JSONObject.NULL) return null
                return v.toString().trim().takeIf { it.isNotEmpty() && it != "null" }
            }
            fun num(key: String): Double? = when (val v = raw(key)) {
                is Number -> v.toDouble().takeIf { it.isFinite() }
                is String -> v.trim().toDoubleOrNull()?.takeIf { it.isFinite() }
                else -> null
            }
            fun lng(key: String): Long? = num(key)?.let { Math.round(it) }
            fun bool(key: String): Boolean? = when (val v = raw(key)) {
                is Boolean -> v
                is String -> when (v.trim().lowercase(Locale.ROOT)) { "true" -> true; "false" -> false; else -> null }
                is Number -> v.toInt() != 0
                else -> null
            }
            val symbol = str("symbol")?.padStart(6, '0')
            val missing = ArrayList<String>()
            (raw("missing") as? JSONArray)?.let { arr ->
                for (j in 0 until arr.length()) {
                    val v = arr.opt(j) ?: continue
                    if (v != JSONObject.NULL) missing.add(v.toString())
                }
            }
            out.add(Row(
                at = str("at"), symbol = symbol, venue = str("venue"), stage = str("stage"), strategy = str("strategy"),
                totalMs = num("total_ms"), queueMs = num("queue_ms"), attempts = lng("attempts"),
                apiCount = lng("api_count"), apiWaitMs = num("api_wait_ms"), apiMaxWaitMs = num("api_max_wait_ms"),
                apiResponseMs = num("api_response_ms"), historyRequests = lng("history_requests"),
                refreshCount = lng("refresh_count"), reason = str("reason"), sent = bool("sent"),
                missing = missing, api = emptyList(), refresh = emptyList(),
                name = symbol?.let { names[it] }, fromHistory = true
            ))
        }
        return out
    }

    /** 압축 이력 하나를 풀어 행 목록으로. 실패는 사유를 돌려주고 예외를 밖으로 던지지 않는다. */
    fun decodeHistory(history: History?, names: Map<String, String> = emptyMap()): HistoryDecode {
        if (history == null) return HistoryDecode(false, emptyList(), "history 블록이 없습니다", true)
        val payload = history.rowsZlibBase64?.trim()
        if (payload.isNullOrEmpty()) return HistoryDecode(true, emptyList(), null, true)
        if (history.columns.isEmpty()) return HistoryDecode(false, emptyList(), "history.columns 가 없습니다", false)
        return try {
            val json = inflateBase64Zlib(payload)
            val array = JSONArray(json)
            val rows = mapHistory(array, history.columns, names)
            HistoryDecode(true, rows, null, rows.isEmpty())
        } catch (t: Throwable) {
            HistoryDecode(false, emptyList(), t.message ?: t.javaClass.simpleName, false)
        }
    }

    /** 필터된 이력의 평균·최장 심사시간(ms). 시간이 없으면 null 쌍. */
    fun rowStats(rows: List<Row>): Pair<Double?, Double?> {
        val times = rows.mapNotNull { it.totalMs }
        if (times.isEmpty()) return null to null
        return times.average() to times.maxOrNull()
    }

    // ------------------------------------------------------------ 필터

    class HistoryFilter(
        val venue: String? = null,
        val strategy: String? = null,
        val stage: String? = null,
        val query: String? = null,
        val reason: String? = null,
        val sent: String? = null,
        val sortByDurationDesc: Boolean = false,
        val names: Map<String, String> = emptyMap()
    )

    /**
     * v5.0.5 — 7종 필터(거래소·전략·단계·종목명/코드 검색·차단 사유·심사시간 긴 순서·전송 여부).
     * 기본 순서는 최신(포착 시각 내림차순), `sortByDurationDesc` 면 심사시간 긴 순서다.
     */
    fun filterHistory(rows: List<Row>, f: HistoryFilter): List<Row> {
        val q = f.query?.trim().orEmpty()
        val filtered = rows.filter { r ->
            (f.venue == null || r.venue.equals(f.venue, ignoreCase = true)) &&
                (f.strategy == null || r.strategy.equals(f.strategy, ignoreCase = true)) &&
                (f.stage == null || r.stage.equals(f.stage, ignoreCase = true)) &&
                (f.reason == null || r.reason.equals(f.reason, ignoreCase = true) || r.reasonGroup == f.reason) &&
                (f.sent == null || when (f.sent) {
                    "SENT" -> r.sent == true
                    "NOT_SENT" -> r.sent == false
                    "UNKNOWN" -> r.sent == null
                    else -> true
                }) &&
                (q.isEmpty() || (r.symbol ?: "").contains(q, ignoreCase = true) ||
                    (r.name ?: f.names[r.symbol] ?: "").contains(q, ignoreCase = true))
        }
        return if (f.sortByDurationDesc) {
            filtered.sortedWith(compareByDescending<Row> { it.totalMs ?: -1.0 }.thenByDescending { it.at ?: "" })
        } else {
            filtered.sortedWith(compareByDescending<Row> { it.at ?: "" })
        }
    }
}
