package com.taekyeong.phonelink

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Inflater

/**
 * GEMS **검색 이력** 세 블록 해석 (v4.8.1).
 *
 * 계약은 `gems-quant` 의 `docs/GEMS_SEARCH_LOG_KO.md`(PC 운용판 · 태콩·오라클 서버 절)다.
 * 오라클 중계 스냅샷에는 지금까지 `intraday_candidates`·`closing_candidates`(유효 후보)만
 * 있었고, **검색 전체 결과**는 다음 세 곳으로 따로 온다.
 *
 *  - `searchers.closing_scan`   — 종가 검색 전체 결과(`close`), 검색기별 중복(`overlap`),
 *    최종 압축 후보(`shortlist`), 이름표(`names`), 대조(`scanned`·`failed`·`coverage`)
 *  - `search_history.session`   — 장중 누적 포착(`hits`), 6호 단독 뉴스(`news`),
 *    AI 판단 이력(`reviews`), 제외 사유(`excluded`), 이름표(`names`)
 *  - `system.system.live_scan`  — 지금 장중 실시간 포착(`rows`), `ttl`, `authority`
 *  - `system.system.funnel`     — 전체 포착과 유료 AI 분석 대상의 구분(`analysis_limit`·`dispatched`)
 *
 * 이 파일은 **화면도 네트워크도 없는 순수 함수**만 둔다 — 기기 없이 JUnit 으로 검증한다
 * ([GemsScanTest]). 지키는 규칙은 [GemsJson] 과 같다.
 *
 *  - 없는 값은 `null` 로 두고 화면이 `--` 로 보여 준다. 0 으로 채우지 않는다.
 *  - 큰 목록은 `{"encoding":"zlib+base64","bytes":N,"data":"…"}` 로 온다. Base64 → zlib 순서로
 *    풀고 `bytes` 길이를 확인한 뒤 UTF-8 JSON 을 읽는다. 길이 상한과 중첩 오류를 검사하고,
 *    풀지 못하면 **자료 확인 필요**로 남긴다 — 빈 목록으로 바꾸지 않는다.
 *  - 상태(검색 결과 0개 / 자료 확인 필요 / 대조 대기 / 유료 분석 한도 도달 / 이전 응답)를
 *    구분해 남긴다([notes]).
 *  - 이력은 **조회 전용**이다. 주문·취소·검토 제출로 이어지는 값을 만들지 않는다.
 */
object GemsScan {

    /** 큰 목록 압축 표기 — 서버 `search_history.pack()` 과 같은 값. */
    const val ENCODING = "zlib+base64"

    /** 압축 문자열 하나의 상한(문자). 중계 스냅샷 전체 상한(4MB)보다 넉넉히 아래다. */
    const val MAX_BLOCK_CHARS = 8_000_000

    /** 풀린 원본의 상한(바이트) — 압축 폭탄을 막는다. */
    const val MAX_RAW_BYTES = 12_000_000

    /** 검색기 비트 — 1~5호는 1·2·4·8·16, 6호(단독 뉴스)는 32. */
    val UNIT_BITS = listOf(1, 2, 4, 8, 16, 32)

    /** 화면에 보여 주는 검색기 이름. 비트 순서 그대로다. */
    val UNIT_LABELS = listOf("1호", "2호", "3호", "4호", "5호", "6호")

    /** 종가 검색 순위가 보는 1~5호 비트 합. */
    const val UNIT_MASK = 0b11111

    // ------------------------------------------------------------ 상태 이름

    const val NOTE_EMPTY = "검색 결과 0개"
    const val NOTE_DATA_CHECK = "자료 확인 필요"
    const val NOTE_RECONCILE = "대조 대기"
    const val NOTE_LIMIT = "유료 분석 한도 도달"
    const val NOTE_LEGACY = "이전 응답 · 검색 이력 아직 없음"

    /** 블록을 읽지 못한 사유 — 화면·보고에 그대로 쓴다. */
    const val BLOCK_MISSING = "BLOCK_MISSING"
    const val BLOCK_UNREADABLE = "BLOCK_UNREADABLE"
    const val BLOCK_ENCODING_UNKNOWN = "BLOCK_ENCODING_UNKNOWN"
    const val BLOCK_PAYLOAD_MISSING = "BLOCK_PAYLOAD_MISSING"
    const val BLOCK_TOO_LARGE = "BLOCK_TOO_LARGE"
    const val BLOCK_BASE64 = "BLOCK_BASE64_INVALID"
    const val BLOCK_INFLATE = "BLOCK_ZLIB_INVALID"
    const val BLOCK_LENGTH_MISMATCH = "BLOCK_BYTES_MISMATCH"
    const val BLOCK_JSON = "BLOCK_JSON_INVALID"

    // ------------------------------------------------------------ 압축 풀기

    /** 압축 블록 하나를 읽은 결과. [node] 가 null 이면 [error] 에 사유가 있다. */
    class Block(val node: JSONObject?, val packed: Boolean, val error: String?)

    /**
     * 블록 하나(압축 또는 평문)를 객체로. 풀지 못하면 null 과 사유를 돌려준다.
     *
     * `data` 는 **Base64 를 먼저, zlib 을 나중에** 푼다(서버 `base64(zlib.compress(json))`).
     * `bytes` 가 있으면 풀린 바이트 길이와 같아야 한다 — 다르면 잘린 자료로 보고 버린다.
     */
    fun block(text: String?): Block {
        val trimmed = text?.trim().orEmpty()
        if (trimmed.isEmpty()) return Block(null, false, BLOCK_MISSING)
        val head = try {
            JSONObject(trimmed)
        } catch (t: Throwable) {
            return Block(null, false, BLOCK_UNREADABLE)
        }
        val encoding = head.optString("encoding").trim().lowercase()
        if (encoding.isEmpty()) return Block(head, false, null)
        if (encoding != ENCODING) return Block(null, true, BLOCK_ENCODING_UNKNOWN)
        val payload = head.opt("data")
        if (payload !is String || payload.isBlank()) return Block(null, true, BLOCK_PAYLOAD_MISSING)
        if (payload.length > MAX_BLOCK_CHARS) return Block(null, true, BLOCK_TOO_LARGE)
        val bytes = head.opt("bytes").let { if (it is Number) it.toLong() else null }
        val raw = try {
            unpack(Base64.getMimeDecoder().decode(payload))
        } catch (t: Throwable) {
            return Block(null, true, BLOCK_BASE64)
        } ?: return Block(null, true, BLOCK_INFLATE)
        if (bytes != null && bytes != raw.size.toLong()) return Block(null, true, BLOCK_LENGTH_MISMATCH)
        val body = try {
            String(raw, Charsets.UTF_8).trim()
        } catch (t: Throwable) {
            return Block(null, true, BLOCK_JSON)
        }
        if (body.startsWith("[")) {
            return try {
                Block(JSONObject().put("items", JSONArray(body)), true, null)
            } catch (t: Throwable) {
                Block(null, true, BLOCK_JSON)
            }
        }
        val node = try {
            JSONObject(body)
        } catch (t: Throwable) {
            return Block(null, true, BLOCK_JSON)
        }
        return Block(node, true, null)
    }

    /** zlib 압축 해제 — 출력 상한을 넘으면 null(압축 폭탄 방어). */
    private fun unpack(compressed: ByteArray): ByteArray? {
        if (compressed.isEmpty()) return null
        val inflater = Inflater()
        return try {
            inflater.setInput(compressed)
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (!inflater.finished()) {
                val n = try {
                    inflater.inflate(buffer)
                } catch (t: Throwable) {
                    return null
                }
                if (n == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                }
                out.write(buffer, 0, n)
                if (out.size() > MAX_RAW_BYTES) return null
            }
            if (out.size() == 0) null else out.toByteArray()
        } finally {
            try {
                inflater.end()
            } catch (t: Throwable) {
                // 정리 실패는 결과를 바꾸지 않는다.
            }
        }
    }

    // ------------------------------------------------------------ 값 읽기

    private fun str(parent: JSONObject?, key: String): String? {
        val value = parent?.opt(key) ?: return null
        if (value === JSONObject.NULL) return null
        val text = if (value is String) value else value.toString()
        return text.trim().ifEmpty { null }
    }

    private fun long(parent: JSONObject?, key: String): Long? = GemsJson.number(parent, key)

    private fun at(node: JSONArray?, index: Int): Any? =
        if (node == null || index < 0 || index >= node.length()) null else node.opt(index)

    private fun longAt(node: JSONArray?, index: Int): Long? = when (val value = at(node, index)) {
        null, JSONObject.NULL -> null
        is Number -> Math.round(value.toDouble())
        is String -> value.trim().replace(",", "").toBigDecimalOrNull()?.toLong()
        else -> null
    }

    private fun textAt(node: JSONArray?, index: Int): String? = when (val value = at(node, index)) {
        null, JSONObject.NULL -> null
        is String -> value.trim().ifEmpty { null }
        is Number -> value.toString()
        else -> null
    }

    /** 이름표(`names`) — `{코드: 이름}`. 값이 null 인 칸은 넣지 않는다. */
    fun names(parent: JSONObject?): Map<String, String> {
        if (parent == null) return emptyMap()
        val source = parent.optJSONObject("names") ?: parent.optJSONObject("name") ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (key in source.keys()) {
            val name = str(source, key) ?: continue
            out[key] = name
        }
        return out
    }

    /** 제외 사유(`{코드: 사유}`) — "제일 먼저 적용된 제외 사유"가 서버에서 이 모양으로 온다. */
    fun excluded(parent: JSONObject?): Map<String, String> {
        val source = parent?.optJSONObject("excluded") ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (key in source.keys()) {
            val reason = str(source, key) ?: continue
            out[key] = reason
        }
        return out
    }

    /** `overlap` — 1~5개 이상 순서의 종목 수. 없으면 빈 목록(0 으로 지어내지 않는다). */
    fun overlap(parent: JSONObject?): List<Long> {
        val rows = parent?.optJSONArray("overlap") ?: return emptyList()
        val out = ArrayList<Long>()
        for (i in 0 until rows.length()) {
            val value = longAt(rows, i) ?: rows.optJSONObject(i)?.let { long(it, "count") }
            out.add(value ?: -1L)
        }
        return out
    }

    /** `overlap` 을 `1162 / 147 / 99 / 1 / 0` 처럼. 값이 없으면 `--`. */
    fun overlapText(overlap: List<Long>, parts: Int = 5): String =
        if (overlap.isEmpty()) "--"
        else (0 until parts).joinToString(" / ") { i -> overlap.getOrNull(i)?.takeIf { it >= 0 }?.toString() ?: "--" }

    /** 비트 하나에서 검색기 이름 — `1` → `1호`, `32` → `6호`. */
    fun unitLabels(bits: Int): List<String> = UNIT_BITS.indices
        .filter { bits and UNIT_BITS[it] != 0 }
        .map { UNIT_LABELS[it] }

    /** 켜진 1~5호 비트 수 — '2개 이상 중복'의 그 수다(6호 뉴스는 세지 않는다). */
    fun overlapCount(bits: Int): Int = UNIT_BITS.take(5).count { bits and it != 0 }

    fun bitOf(unit: Int): Int = UNIT_BITS.getOrNull(unit - 1) ?: 0

    // ------------------------------------------------------------ 종가 검색 전체 결과

    /**
     * `close` 한 줄 — `[코드, 종가, 거래량, 대조된 거래대금(원), 포착 비트, 종가 자료 관측 시각, 이유]`.
     *
     * 이름표·시세가 없는 칸은 null 이다. `bits` 가 0 이면 그 검색기가 잡지 못한 종목이다.
     */
    class ClosingRow(
        val code: String,
        val close: Long?,
        val volume: Long?,
        val amount: Long?,
        val bits: Int,
        val observed: String?,
        val reason: String?
    ) {
        val units: List<String> get() = unitLabels(bits)
        val captured: Boolean get() = bits and UNIT_MASK != 0

        /** 검색기에 걸린 종목 — 1~5호 비트 또는 6호 뉴스 비트라도 하나라도 켜져 있으면 참. */
        val matched: Boolean get() = bits != 0
    }

    /** `shortlist` 한 줄 — 유료 AI 분석 대상(최종 압축 후보). */
    class ShortlistRow(
        val code: String,
        val name: String?,
        val close: Long?,
        val amount: Long?,
        val rank: Long?,
        val units: List<String>
    )

    /** 종가 검색 전체 결과 블록. [error] 가 있으면 화면은 '자료 확인 필요'로 남긴다. */
    class ClosingScan(
        val day: String?,
        val authority: String?,
        val names: Map<String, String>,
        val rows: List<ClosingRow>,
        val shortlist: List<ShortlistRow>,
        val scanned: Long?,
        val failed: Long?,
        val coverage: Long?,
        val overlap: List<Long>,
        val packed: Boolean,
        val error: String?,
        val reviews: Map<String,SessionReview> = emptyMap(),
        /** v4.8.5 — 한 종목 AI 분석(개별 수동 요청) 결과. 자동 합의·압축 후보와 섞지 않는다. */
        val manual: Map<String,SessionReview> = emptyMap()
    ) {
        val captured: Int get() = rows.count { it.captured }
        val shortlisted: Set<String> get() = shortlist.map { it.code }.toSet()
        val readable: Boolean get() = error == null

        /** PC `search_history.quality()` 와 같은 판정 — 서버 문구가 없을 때만 쓴다. */
        val quality: String
            get() = when {
                error != null -> NOTE_DATA_CHECK
                scanned == null || scanned == 0L -> "종가 수신 대기"
                (scanned - (failed ?: 0L)) <= 0L -> NOTE_DATA_CHECK
                coverage == null || coverage == 0L -> NOTE_DATA_CHECK
                coverage < scanned - (failed ?: 0L) -> "일부 종가 대조 대기"
                (overlap.firstOrNull() ?: 0L) > 0L -> "종가 대조 완료"
                else -> "대조 완료 · 포착 없음"
            }
    }

    private fun closingRow(node: Any?, names: Map<String, String>): ClosingRow? {
        return when (node) {
        is JSONArray -> {
            val code = textAt(node, 0) ?: return null
            ClosingRow(
                code = code,
                close = longAt(node, 1),
                volume = longAt(node, 2),
                amount = longAt(node, 3),
                bits = (longAt(node, 4) ?: 0L).toInt(),
                observed = textAt(node, 5),
                reason = textAt(node, 6)
            )
        }
        is JSONObject -> {
            val code = str(node, "code") ?: str(node, "symbol") ?: return null
            ClosingRow(
                code = code,
                close = long(node, "close") ?: long(node, "price"),
                volume = long(node, "volume"),
                amount = long(node, "amount") ?: long(node, "trade_value"),
                bits = (long(node, "bits") ?: long(node, "mask") ?: 0L).toInt(),
                observed = str(node, "observed") ?: str(node, "at"),
                reason = str(node, "reason") ?: str(node, "excluded")
            )
        }
        else -> null
    }
    }

    private fun shortlistRow(node: Any?, names: Map<String, String>): ShortlistRow? {
        return when (node) {
        is JSONObject -> {
            val code = str(node, "code") ?: str(node, "symbol") ?: return null
            val bits = (long(node, "bits") ?: long(node, "mask") ?: 0L).toInt()
            ShortlistRow(
                code = code,
                name = str(node, "name") ?: names[code],
                close = long(node, "close") ?: long(node, "price"),
                amount = long(node, "amount"),
                rank = long(node, "rank") ?: long(node, "rank_score"),
                units = if (bits != 0) unitLabels(bits) else emptyList()
            )
        }
        is JSONArray -> {
            val code = textAt(node, 0) ?: return null
            ShortlistRow(code, names[code], longAt(node, 1), longAt(node, 2), longAt(node, 3), emptyList())
        }
        else -> null
    }
    }

    /**
     * `sections.searchers.closing_scan` — 종가 검색 전체 결과.
     *
     * 블록이 없으면 [ClosingScan.error] 가 [BLOCK_MISSING] 이고 목록은 빈다. 이때 화면은
     * "이전 응답"으로 남기고, `closing_candidates`(유효 후보)만 보여 준다.
     */
    fun closingScan(text: String?): ClosingScan {
        val read = block(text)
        val node = read.node
        if (node == null) {
            return ClosingScan(null, null, emptyMap(), emptyList(), emptyList(), null, null, null,
                emptyList(), read.packed, read.error)
        }
        val names = names(node)
        val rows = ArrayList<ClosingRow>()
        node.optJSONArray("close")?.let { close ->
            for (i in 0 until close.length()) {
                closingRow(close.opt(i), names)?.let { rows.add(it) }
            }
        }
        val shortlist = ArrayList<ShortlistRow>()
        node.optJSONArray("shortlist")?.let { list ->
            for (i in 0 until list.length()) {
                shortlistRow(list.opt(i), names)?.let { shortlist.add(it) }
            }
        }
        val day = str(node, "day")
        val opinions = linkedMapOf<String, SessionReview>()
        node.optJSONArray("reviews")?.let { list ->
            for (i in 0 until list.length()) {
                val opinion = reviewRow(list.opt(i)) ?: continue
                if (day == null || opinion.day != day || !opinion.isClosing) continue
                val before = opinions[opinion.symbol]
                if (before == null || opinion.quality > before.quality ||
                    (opinion.quality == before.quality && opinion.updated.orEmpty() > before.updated.orEmpty())) {
                    opinions[opinion.symbol] = opinion
                }
            }
        }
        val manual=linkedMapOf<String,SessionReview>()
        node.optJSONArray("manual_reviews")?.let { list ->
            for (i in 0 until list.length()) {
                val review=manualRow(list.opt(i),day) ?: continue
                manual[review.symbol]=review
            }
        }
        return ClosingScan(
            manual = manual,
            reviews = opinions,
            day = day,
            authority = str(node, "authority"),
            names = names,
            rows = rows,
            shortlist = shortlist,
            scanned = long(node, "scanned"),
            failed = long(node, "failed"),
            coverage = long(node, "coverage"),
            overlap = overlap(node),
            packed = read.packed,
            error = null
        )
    }

    // ------------------------------------------------------------ 장중 누적 포착

    /**
     * `hits` 한 줄 — `[코드, 거래소, 최초 시각, 최근 시각, 최초가, 최근 관측가,
     * 최근 거래대금(원), 최근 포착 비트, 관측 횟수, 누적 포착 비트]`.
     */
    class HitRow(
        val code: String,
        val venue: String?,
        val first: String?,
        val last: String?,
        val initial: Long?,
        val price: Long?,
        val amount: Long?,
        val mask: Int,
        val seen: Long?,
        val combined: Int
    ) {
        /** 그 종목을 잡은 검색기 전체(누적) — 1~5호 비트 값은 1·2·4·8·16. */
        val units: List<String> get() = unitLabels(combined)

        /** 가장 최근 관측에서 잡은 검색기. */
        val recentUnits: List<String> get() = unitLabels(mask)
    }

    /** 6호 단독 뉴스 — `[코드, 게시 시각, 제목, 처리 상태]`. */
    class ScanNews(val code: String, val published: String?, val title: String?, val status: String?)

    /** AI 판단 한 칸 — 모델별 점수·근거·매매 계획. */
    class ReviewModel(val id: String, val score: Long?, val reason: String?, val tradePlan: String?,
                      val verdict: String? = null)

    /**
     * AI 판단 이력 한 건 — `{symbol, day, found_at, updated, state, phase, models{…}}`.
     *
     * `phase` 가 `close_opinion` 이면 **그 종목 한 건의 개별 응답**이다 — 합의로 세지 않는다.
     */
    class SessionReview(
        val symbol: String,
        val name: String?,
        val day: String?,
        val foundAt: String?,
        val updated: String?,
        val state: String?,
        val phase: String?,
        val models: List<ReviewModel>,
        val price: Long?,
        val searchers: List<String>,
        val tradePlan: String?,
        val market: String?,
        val tradeValue: Long?,
        val consensus: Double? = null,
        val analysisStatus: String? = null
    ) {
        val isClosing: Boolean get() = opinionOnly || phase == "closing_candidates"
        val quality: Int get() = models.count { it.score != null && !it.reason.isNullOrBlank() } +
            if (!opinionOnly && consensus != null) 10 else 0
        val opinionOnly: Boolean get() = phase == "close_opinion"
    }

    /** 장중 누적 포착 블록(`search_history.session`). */
    class Session(
        val day: String?,
        val authority: String?,
        val names: Map<String, String>,
        val hits: List<HitRow>,
        val news: List<ScanNews>,
        val reviews: List<SessionReview>,
        val excluded: Map<String, String>,
        val packed: Boolean,
        val error: String?
    ) {
        val symbols: Int get() = hits.map { it.code }.distinct().size
        val readable: Boolean get() = error == null
    }

    private fun hitRow(node: Any?): HitRow? {
        return when (node) {
        is JSONArray -> {
            val code = textAt(node, 0) ?: return null
            HitRow(
                code = code,
                venue = textAt(node, 1),
                first = textAt(node, 2),
                last = textAt(node, 3),
                initial = longAt(node, 4),
                price = longAt(node, 5),
                amount = longAt(node, 6),
                mask = (longAt(node, 7) ?: 0L).toInt(),
                seen = longAt(node, 8),
                combined = (longAt(node, 9) ?: longAt(node, 7) ?: 0L).toInt()
            )
        }
        is JSONObject -> {
            val code = str(node, "code") ?: str(node, "symbol") ?: return null
            HitRow(
                code = code,
                venue = str(node, "venue") ?: str(node, "market"),
                first = str(node, "first"),
                last = str(node, "last"),
                initial = long(node, "initial"),
                price = long(node, "price"),
                amount = long(node, "amount"),
                mask = (long(node, "mask") ?: 0L).toInt(),
                seen = long(node, "seen"),
                combined = (long(node, "combined") ?: long(node, "mask") ?: 0L).toInt()
            )
        }
        else -> null
    }
    }

    private fun newsRow(node: Any?): ScanNews? = when (node) {
        is JSONArray -> textAt(node, 0)?.let { ScanNews(it, textAt(node, 1), textAt(node, 2), textAt(node, 3)) }
        is JSONObject -> (str(node, "code") ?: str(node, "symbol"))?.let {
            ScanNews(it, str(node, "published") ?: str(node, "published_at"), str(node, "title"), str(node, "status"))
        }
        else -> null
    }

    private fun reviewModels(node: JSONObject?): List<ReviewModel> {
        if (node == null) return emptyList()
        val out = ArrayList<ReviewModel>()
        for (key in node.keys()) {
            val row = node.optJSONObject(key) ?: continue
            out.add(
                ReviewModel(
                    id = key,
                    score = long(row, "score") ?: long(row, "confidence"),
                    reason = str(row, "reason") ?: str(row, "basis"),
                    verdict = str(row,"verdict"),
                    tradePlan = textOf(row.opt("trade_plan"))
                )
            )
        }
        return out
    }

    /** `trade_plan` 은 객체·글자 어느 쪽으로도 온다 — 화면에 쓸 한 줄로. */
    private fun textOf(node: Any?): String? = when (node) {
        null, JSONObject.NULL -> null
        is String -> node.trim().ifEmpty { null }
        is JSONObject -> {
            val parts = ArrayList<String>()
            for (key in node.keys()) {
                val value = node.opt(key)
                if (value == JSONObject.NULL) continue
                val label = planLabel(key)
                parts.add(label + " " + (if (value is String) value.trim() else value.toString()))
            }
            parts.joinToString(" · ").ifEmpty { null }
        }
        is Number -> node.toString()
        else -> null
    }

    private fun planLabel(key: String): String = when (key) {
        "entry" -> "진입"
        "fair_price" -> "적정가"
        "stop_loss", "stop" -> "손절"
        "target", "target_price" -> "목표"
        "holding_days" -> "보유일"
        "basis", "note", "reason" -> "근거"
        else -> key.replace('_', ' ')
    }

    /** v4.8.5 — 오라클 `searchers.closing_scan.manual_reviews` 한 줄(개별 분석 결과). */
    internal fun manualRow(node: Any?, day: String?): SessionReview? {
        val row=node as? JSONObject ?: return null
        if(day==null || row.optString("authority")!="NONE" || row.optString("phase")!="manual") return null
        return reviewRow(row)?.takeIf { it.day==day }
    }

    private fun reviewRow(node: Any?): SessionReview? {
        val row = node as? JSONObject ?: return null
        val symbol = str(row, "symbol") ?: str(row, "code") ?: return null
        return SessionReview(
            consensus = row.optDouble("score").takeIf { it.isFinite() && it in 0.0..100.0 },
            analysisStatus = str(row,"analysis_status"),
            symbol = symbol,
            name = str(row, "name"),
            day = str(row, "day"),
            foundAt = str(row, "found_at"),
            updated = str(row, "updated") ?: str(row, "at"),
            state = str(row, "state"),
            phase = str(row, "phase"),
            models = reviewModels(row.optJSONObject("models")),
            price = long(row, "price"),
            searchers = run {
                val rows = row.optJSONArray("searchers") ?: return@run emptyList<String>()
                (0 until rows.length()).mapNotNull { i ->
                    when (val value = rows.opt(i)) {
                        is String -> value.trim().ifEmpty { null }
                        is Number -> GemsJson.unitLabel(value.toLong())
                        else -> null
                    }
                }
            },
            tradePlan = textOf(row.opt("trade_plan")),
            market = str(row, "market"),
            tradeValue = long(row, "trade_value")
        )
    }

    /**
     * `sections.search_history.session` — 장중 누적 포착·6호 뉴스·AI 판단 이력.
     * `search_history.rows`(검색기별 회차 기록)는 v4.7.1 부터 [GemsJson.searchHistory] 가 읽는다.
     */
    fun session(text: String?): Session {
        val read = block(text)
        val node = read.node
        if (node == null) {
            return Session(null, null, emptyMap(), emptyList(), emptyList(), emptyList(), emptyMap(), read.packed, read.error)
        }
        val names = names(node)
        val hits = ArrayList<HitRow>()
        node.optJSONArray("hits")?.let { rows ->
            for (i in 0 until rows.length()) hitRow(rows.opt(i))?.let { hits.add(it) }
        }
        val news = ArrayList<ScanNews>()
        node.optJSONArray("news")?.let { rows ->
            for (i in 0 until rows.length()) newsRow(rows.opt(i))?.let { news.add(it) }
        }
        val reviews = ArrayList<SessionReview>()
        node.optJSONArray("reviews")?.let { rows ->
            for (i in 0 until rows.length()) reviewRow(rows.opt(i))?.let { reviews.add(it) }
        }
        return Session(
            day = str(node, "day"),
            authority = str(node, "authority"),
            names = names,
            hits = hits,
            news = news,
            reviews = reviews,
            excluded = excluded(node),
            packed = read.packed,
            error = null
        )
    }

    // ------------------------------------------------------------ 지금 장중

    /** `live_scan.rows` 한 줄 — `[코드, 거래소, 체결 시각, 가격, 대금(원), 포착 비트, 관측 시각]`. */
    class LiveRow(
        val code: String,
        val venue: String?,
        val tradedAt: String?,
        val price: Long?,
        val amount: Long?,
        val bits: Int,
        val observed: String?
    ) {
        val units: List<String> get() = unitLabels(bits)
    }

    /** `system.system.live_scan` — 지금 장중 실시간 포착. [ttl] 초가 지나면 현재 포착에서만 빠진다. */
    class LiveScan(
        val day: String?,
        val authority: String?,
        val rows: List<LiveRow>,
        val ttl: Long?,
        val error: String?
    ) {
        val readable: Boolean get() = error == null
    }

    private fun liveRow(node: Any?): LiveRow? {
        return when (node) {
        is JSONArray -> {
            val code = textAt(node, 0) ?: return null
            LiveRow(code, textAt(node, 1), textAt(node, 2), longAt(node, 3), longAt(node, 4),
                (longAt(node, 5) ?: 0L).toInt(), textAt(node, 6))
        }
        is JSONObject -> {
            val code = str(node, "code") ?: str(node, "symbol") ?: return null
            LiveRow(
                code = code,
                venue = str(node, "venue"),
                tradedAt = str(node, "trade") ?: str(node, "traded_at"),
                price = long(node, "price"),
                amount = long(node, "amount"),
                bits = (long(node, "bits") ?: long(node, "mask") ?: 0L).toInt(),
                observed = str(node, "observed")
            )
        }
        else -> null
    }
    }

    fun liveScan(text: String?): LiveScan {
        val read = block(text)
        val node = read.node ?: return LiveScan(null, null, emptyList(), null, read.error)
        val rows = ArrayList<LiveRow>()
        node.optJSONArray("rows")?.let { list ->
            for (i in 0 until list.length()) liveRow(list.opt(i))?.let { rows.add(it) }
        }
        return LiveScan(
            day = str(node, "day"),
            authority = str(node, "authority"),
            rows = rows,
            ttl = long(node, "ttl"),
            error = null
        )
    }

    // ------------------------------------------------------------ 유료 분석 구분

    /** `funnel.rejected[]` 한 줄 — 제외 사유별 수. */
    class Cut(val label: String, val count: Long?)

    /**
     * `system.system.funnel` — **전체 검색 포착**과 **유료 AI 분석 대상**을 가르는 값.
     *
     * `analysis_limit`(하루 유료 분석 한도)과 `dispatched`(오늘 보낸 수)가 둘 다 있을 때만
     * '한도 도달'을 말한다 — 한쪽이 없으면 모른다고 둔다.
     */
    class Funnel(
        val closingDay: String?,
        val matched: Long?,
        val overlap: List<Long>,
        val dailyHits: Long?,
        val recent: Long?,
        val errors: Long?,
        val dispatched: Long?,
        val analysisLimit: Long?,
        val status: String?,
        val updated: String?,
        val rejected: List<Cut>
    ) {
        val limitReached: Boolean
            get() = analysisLimit != null && dispatched != null && analysisLimit > 0 && dispatched >= analysisLimit
    }

    fun funnel(parent: JSONObject?): Funnel? {
        val node = parent ?: return null
        if (!node.has("analysis_limit") && !node.has("closing_day") && !node.has("matched") &&
            !node.has("daily_hits") && !node.has("status") && !node.has("dispatched")
        ) {
            return null
        }
        val cuts = ArrayList<Cut>()
        node.optJSONArray("rejected")?.let { list ->
            for (i in 0 until list.length()) {
                val row = list.optJSONObject(i) ?: continue
                val label = str(row, "label") ?: str(row, "reason") ?: continue
                cuts.add(Cut(label, long(row, "count")))
            }
        }
        return Funnel(
            closingDay = str(node, "closing_day"),
            matched = long(node, "matched"),
            overlap = overlap(node),
            dailyHits = long(node, "daily_hits"),
            recent = long(node, "recent"),
            errors = long(node, "errors"),
            dispatched = long(node, "dispatched"),
            analysisLimit = long(node, "analysis_limit"),
            status = str(node, "status"),
            updated = str(node, "updated"),
            rejected = cuts
        )
    }

    // ------------------------------------------------------------ 상태 구분

    class Note(val code: String, val label: String)

    /**
     * 지금 화면이 무엇을 말해야 하는지 — 겹치는 상태를 모두 남긴다.
     *
     * ① 새 블록이 아예 없으면 **이전 응답**(PC 가 아직 안 올림)
     * ② 풀지 못했거나 대조에 실패하면 **자료 확인 필요**
     * ③ 대조가 끝나지 않았으면 **대조 대기**
     * ④ 종가 대조는 끝났는데 포착이 0 이면 **검색 결과 0개**
     * ⑤ 유료 분석 한도에 닿았으면 **유료 분석 한도 도달**
     */
    fun notes(
        closing: ClosingScan?,
        session: Session?,
        live: LiveScan?,
        funnel: Funnel?
    ): List<Note> {
        val out = ArrayList<Note>()
        val blocks = listOfNotNull(closing?.error, session?.error, live?.error)
        if (blocks.isNotEmpty() && blocks.all { it == BLOCK_MISSING }) {
            out.add(Note("LEGACY", NOTE_LEGACY))
            return out
        }
        val broken = blocks.any { it != BLOCK_MISSING }
        if (broken) {
            out.add(Note("DATA_CHECK", NOTE_DATA_CHECK + " · 압축·JSON"))
        } else if (closing != null && closing.error == null) {
            if (closing.quality == NOTE_DATA_CHECK) out.add(Note("DATA_CHECK", NOTE_DATA_CHECK))
            else if (closing.quality.startsWith("일부")) out.add(Note("RECONCILE", NOTE_RECONCILE))
            else if (closing.scanned != null && closing.scanned > 0 && closing.captured == 0) {
                out.add(Note("EMPTY", NOTE_EMPTY))
            }
        }
        if (funnel?.limitReached == true) out.add(Note("LIMIT", NOTE_LIMIT))
        return out
    }

    // ------------------------------------------------------------ 조회·검색

    /**
     * 화면의 조회 조건 — 검색기별([unit])·중복 수([minUnits])·종목([query]).
     *
     * `unit` 은 1~5호(6호 뉴스는 [unit] 6), `minUnits` 는 '2개 이상' 같은 중복 조건,
     * [shortlistOnly] 는 유료 분석 대상만/제외를 고른다(null 이면 둘 다).
     */
    class Filter(
        val query: String = "",
        val unit: Int = 0,
        val minUnits: Int = 0,
        val shortlistOnly: Boolean? = null
    ) {
        fun matches(code: String, name: String?, bits: Int): Boolean {
            if (unit > 0) {
                val bit = bitOf(unit)
                if (bit == 0 || bits and bit == 0) return false
            }
            if (minUnits > 0 && overlapCount(bits) < minUnits) return false
            val term = query.trim().lowercase()
            if (term.isEmpty()) return true
            return code.lowercase().contains(term) || (name ?: "").lowercase().contains(term)
        }
    }

    fun filterClosing(scan: ClosingScan, filter: Filter): List<ClosingRow> {
        val shortlisted = scan.shortlisted
        return scan.rows.filter { row ->
            if (!filter.matches(row.code, scan.names[row.code], row.bits)) return@filter false
            when (filter.shortlistOnly) {
                true -> row.code in shortlisted
                false -> row.code !in shortlisted
                null -> true
            }
        }
    }

    fun filterHits(session: Session, filter: Filter): List<HitRow> = session.hits.filter { row ->
        filter.matches(row.code, session.names[row.code], row.combined)
    }

    // ------------------------------------------------------------ 정렬 (v4.8.3)

    /**
     * 종가 검색 목록 정렬 — **검색기에 걸린 종목을 무조건 맨 위**로 올린다.
     *
     * 1. 검색기에 걸린 종목([ClosingRow.matched]) 이 미포착 종목보다 위
     * 2. 걸린 종목 안에서는 중복 포착 수([overlapCount]) 많은 순 — 5개 → 4개 → … → 1개 → 6호 뉴스만
     * 3. 같은 중복 수면 최종 압축 후보(유료 AI 분석 대상)가 먼저, 후보끼리는 순위([ShortlistRow.rank]) 높은 순
     * 4. 그다음 거래대금([ClosingRow.amount]) 많은 순, 금액이 없으면 뒤
     * 5. 그래도 같으면 원래 순서(코드 순)를 지킨다
     *
     * 미포착 종목은 걸린 종목 아래에 **원래 순서 그대로** 남는다(목록이 사라지지 않는다).
     */
    fun sortClosing(
        rows: List<ClosingRow>,
        shortlisted: Set<String> = emptySet(),
        ranks: Map<String, Long> = emptyMap()
    ): List<ClosingRow> {
        val hit = ArrayList<ClosingRow>()
        val missed = ArrayList<ClosingRow>()
        for (row in rows) if (row.matched) hit.add(row) else missed.add(row)
        val sortedHit = hit.sortedWith(
            compareByDescending<ClosingRow> { overlapCount(it.bits) }
                .thenByDescending { it.code in shortlisted }
                .thenByDescending { ranks[it.code] ?: Long.MIN_VALUE }
                .thenByDescending { it.amount ?: Long.MIN_VALUE }
        )
        return sortedHit + missed
    }

    /** [ClosingScan] 의 압축 후보·순위를 그대로 써서 종가 목록을 정렬한다. */
    fun sortClosing(scan: ClosingScan, rows: List<ClosingRow> = scan.rows): List<ClosingRow> =
        sortClosing(
            rows,
            scan.shortlisted,
            scan.shortlist.mapNotNull { row -> row.rank?.let { row.code to it } }.toMap()
        )

    /**
     * 장중 누적 포착 정렬 — 중복 포착 수(누적 비트 [HitRow.combined]) 많은 순 →
     * 거래대금 많은 순 → 최근 관측이 늦은 순. 6호 뉴스만 있는 줄(중복 0)은 1~5호 포착 아래로 간다.
     */
    fun sortHits(rows: List<HitRow>): List<HitRow> = rows.sortedWith(
        compareByDescending<HitRow> { overlapCount(it.combined) }
            .thenByDescending { it.amount ?: Long.MIN_VALUE }
            .thenByDescending { it.last ?: "" }
    )

    /**
     * 지금 장중 실시간 포착 정렬 — 중복 포착 수([LiveRow.bits]) 많은 순 →
     * 거래대금 많은 순 → 관측 시각이 늦은 순.
     */
    fun sortLive(rows: List<LiveRow>): List<LiveRow> = rows.sortedWith(
        compareByDescending<LiveRow> { overlapCount(it.bits) }
            .thenByDescending { it.amount ?: Long.MIN_VALUE }
            .thenByDescending { it.observed ?: it.tradedAt ?: "" }
    )

    fun filterReviews(session: Session, filter: Filter): List<SessionReview> {
        val term = filter.query.trim().lowercase()
        return session.reviews.filter { review ->
            if (filter.unit > 0) {
                val label = GemsJson.unitLabel(filter.unit.toLong())
                if (review.searchers.none { it == label }) return@filter false
            }
            if (term.isEmpty()) return@filter true
            review.symbol.lowercase().contains(term) ||
                (review.name ?: session.names[review.symbol] ?: "").lowercase().contains(term)
        }
    }

    /** 종목 이름 — 이름표에 없으면 코드 그대로(`--` 로 숨기지 않는다). */
    fun nameOf(names: Map<String, String>, code: String): String = names[code]?.takeIf { it.isNotBlank() } ?: code

    /** 화면 목록에 쓸 이름표 합치기 — 종가 블록과 세션 블록이 서로 다른 종목을 알 수 있다. */
    fun mergeNames(vararg maps: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (map in maps) for ((code, name) in map) if (name.isNotBlank()) out[code] = name
        return out
    }

    // ------------------------------------------------------------ 날짜별 조회 (조회 전용)

    /**
     * 오라클·사설 조회 API 의 한 페이지 — `{total, offset, items[], day, group, authority,
     * names, excluded, overlap, coverage, failed}`.
     *
     * `items` 는 그룹마다 모양이 다르다(`close`·`hits`·`news`·`current` 는 배열 줄,
     * `reviews`·`shortlist` 는 객체). 그래서 원문을 들고 그룹별 해석기로 읽는다.
     */
    class Page(
        val day: String?,
        val group: String?,
        val total: Long?,
        val offset: Long?,
        val items: JSONArray?,
        val names: Map<String, String>,
        val excluded: Map<String, String>,
        val overlap: List<Long>,
        val coverage: Long?,
        val failed: Long?,
        val authority: String?,
        val error: String?
    ) {
        val readable: Boolean get() = error == null
        val size: Int get() = items?.length() ?: 0
        fun hasMore(): Boolean {
            val total = total ?: return false
            val start = offset ?: 0L
            return start + size < total
        }
    }

    fun page(text: String?): Page {
        val node = try {
            if (text.isNullOrBlank()) null else JSONObject(text)
        } catch (t: Throwable) {
            null
        } ?: return Page(null, null, null, null, null, emptyMap(), emptyMap(), emptyList(), null, null, null,
            BLOCK_UNREADABLE)
        return Page(
            day = str(node, "day"),
            group = str(node, "group"),
            total = long(node, "total"),
            offset = long(node, "offset"),
            items = node.optJSONArray("items"),
            names = names(node),
            excluded = excluded(node),
            overlap = overlap(node),
            coverage = long(node, "coverage"),
            failed = long(node, "failed"),
            authority = str(node, "authority"),
            error = null
        )
    }

    fun closingRows(page: Page): List<ClosingRow> {
        val rows = page.items ?: return emptyList()
        return (0 until rows.length()).mapNotNull { closingRow(rows.opt(it), page.names) }
    }

    fun hitRows(page: Page): List<HitRow> {
        val rows = page.items ?: return emptyList()
        return (0 until rows.length()).mapNotNull { hitRow(rows.opt(it)) }
    }

    fun liveRows(page: Page): List<LiveRow> {
        val rows = page.items ?: return emptyList()
        return (0 until rows.length()).mapNotNull { liveRow(rows.opt(it)) }
    }

    fun newsRows(page: Page): List<ScanNews> {
        val rows = page.items ?: return emptyList()
        return (0 until rows.length()).mapNotNull { newsRow(rows.opt(it)) }
    }

    fun reviewRows(page: Page): List<SessionReview> {
        val rows = page.items ?: return emptyList()
        return (0 until rows.length()).mapNotNull { reviewRow(rows.opt(it)) }
    }

    fun shortlistRows(page: Page): List<ShortlistRow> {
        val rows = page.items ?: return emptyList()
        return (0 until rows.length()).mapNotNull { shortlistRow(rows.opt(it), page.names) }
    }

    /** `GET /api/gems/scan-days` · `GET /api/v1/swing/scan-days` — `{days:[…]}`. */
    fun days(text: String?): List<String> {
        val node = try {
            if (text.isNullOrBlank()) null else JSONObject(text)
        } catch (t: Throwable) {
            null
        } ?: return emptyList()
        val rows = node.optJSONArray("days") ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until rows.length()) {
            val value = textAt(rows, i)
            if (value != null && DATE.matches(value)) out.add(value)
        }
        return out
    }

    /** 조회 그룹 — 사설 API 가 받는 여섯 이름. */
    val GROUPS = listOf("current", "hits", "close", "news", "reviews", "shortlist")

    val DATE = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")

    fun groupLabel(group: String): String = when (group) {
        "current" -> "장중 최근"
        "hits" -> "장중 누적"
        "close" -> "전체 종가"
        "news" -> "6호 뉴스"
        "reviews" -> "AI 판단"
        "shortlist" -> "압축 후보"
        else -> group
    }
}
