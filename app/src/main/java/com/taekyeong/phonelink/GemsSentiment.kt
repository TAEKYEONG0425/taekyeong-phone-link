package com.taekyeong.phonelink

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URI
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * v5.0.12 — GEMS 시장 심리·타이밍 대시보드 API 클라이언트와 해석기.
 *
 *   GET {오라클 중계}/api/gems/market-sentiment?symbols=490470
 *   Authorization: Bearer <GEMS_RELAY_TOKEN>   (기존 [GemsRelay] 주소·열쇠 재사용)
 *
 * 지키는 것
 *  - **읽기 전용** GET 하나뿐이다. 주문·정지 요청은 보내지 않는다.
 *  - 응답의 필드가 빠지거나 `null`·빈 배열·모르는 값(`action`·`signal`)이어도 앱이
 *    죽지 않고 "미수신" 또는 "판단 대기"로 안전하게 떨어진다.
 *  - 서버 미배포(`404`)·연결 실패·JSON 아님·토큰 미설정을 각각 사람이 읽을 수 있는
 *    안내로 바꾼다. (이 객체는 화면을 모르는 순수 함수라 JVM 단위 시험으로 확인한다.)
 *  - 뉴스 링크는 `http`/`https` 주소만 외부 브라우저로 넘긴다.
 */
internal object GemsSentiment {

    /** 시장 심리·타이밍 API 경로. */
    const val PATH = "/api/gems/market-sentiment"

    /** 기본 관심종목 — 세미파이브. */
    const val DEFAULT_SYMBOLS = "490470"

    /** 타이밍 배지 세 갈래 (`verdict.action`). */
    enum class Action(val wire: String, val label: String) {
        BUY("buy", "분할매수 구간"),
        WATCH("watch", "관망"),
        CAUTION("caution", "과열·주의"),
        UNKNOWN("", "판단 대기");

        companion object {
            fun of(raw: String?): Action = when (raw?.trim()?.lowercase(Locale.ROOT)) {
                "buy" -> BUY
                "watch" -> WATCH
                "caution" -> CAUTION
                else -> UNKNOWN
            }
        }
    }

    /** 지표 신호등 세 갈래 (`signal`). */
    enum class Signal(val wire: String, val label: String) {
        GOOD("good", "좋음"),
        NEUTRAL("neutral", "중립"),
        CAUTION("caution", "주의"),
        UNKNOWN("", "확인 중");

        companion object {
            fun of(raw: String?): Signal = when (raw?.trim()?.lowercase(Locale.ROOT)) {
                "good" -> GOOD
                "neutral" -> NEUTRAL
                "caution" -> CAUTION
                else -> UNKNOWN
            }
        }
    }

    data class FearGreed(
        val score: Double?,
        val label: String,
        val rating: String,
        val source: String
    )

    data class Verdict(
        val score: Double?,
        val action: Action,
        val label: String,
        val reason: String
    )

    data class Indicator(
        val key: String,
        val label: String,
        val value: String,
        val signal: Signal,
        val note: String
    )

    data class NewsItem(val title: String, val url: String, val tone: String)

    data class News(
        val tone: String,
        val toneLabel: String,
        val summary: String,
        val items: List<NewsItem>
    )

    data class Watch(
        val symbol: String,
        val name: String,
        val price: Double?,
        val changePct: Double?,
        val rsi14: Double?,
        val maStatus: String,
        val signal: Signal
    )

    data class Snapshot(
        val updatedAt: String,
        val us: FearGreed?,
        val kr: FearGreed?,
        val verdict: Verdict?,
        val indicators: List<Indicator>,
        val news: News?,
        val watchlist: List<Watch>,
        val cacheTtlSec: Long?
    ) {
        val empty: Boolean
            get() = us == null && kr == null && verdict == null &&
                indicators.isEmpty() && news == null && watchlist.isEmpty()
    }

    class Result(
        val ok: Boolean,
        val code: Int,
        val snapshot: Snapshot?,
        val error: String?,
        /** HTTP 404 — 아직 서버에 시장 심리 API가 배포되지 않았다. */
        val unavailable: Boolean = false,
        /** 중계 토큰이 비어 있어 요청하지 않았다. */
        val tokenMissing: Boolean = false
    )

    // ------------------------------------------------------------ 경로·URL

    /**
     * v5.0.13 — 종목 코드 검증. 국내 코드·미국 티커(`AAPL`)에 더해 야후 파이낸스 기호
     * (`^VIX`·`^KS11`·`005930.KS`·`BRK-B`·`KRW=X`·`CL=F`)의 `^`, `.`, `-`, `=` 를 허용한다.
     * `/`, `?`, `#`, 공백, `..` 같은 경로 이동·주입 기호는 거절한다.
     */
    private val SYMBOL_RE = Regex("[0-9A-Za-z^.=_-]{1,20}")

    /** 종목 코드 하나가 안전한 모양인가 — 알파벳·숫자를 최소 하나 품고 `..` 가 없어야 한다. */
    fun validSymbol(raw: String): Boolean {
        val code = raw.trim()
        if (code.isEmpty() || code.length > 20) return false
        if (code.contains("..")) return false
        if (!SYMBOL_RE.matches(code)) return false
        return code.any { it.isLetterOrDigit() }
    }

    /**
     * `GET /api/gems/market-sentiment?symbols=490470`.
     * 종목 코드는 [validSymbol] 을 통과한 것만 받고, 비거나 이상값뿐이면 기본 관심종목으로 돌아간다.
     * 기호는 각각 UTF-8 URL 인코딩해서 보낸다(`^VIX` → `%5EVIX`, `KRW=X` → `KRW%3DX`).
     */
    fun path(symbols: String = DEFAULT_SYMBOLS): String {
        val clean = symbols.split(',')
            .map { it.trim() }
            .filter { validSymbol(it) }
            .distinct()
            .ifEmpty { listOf(DEFAULT_SYMBOLS) }
        val encoded = clean.map { java.net.URLEncoder.encode(it, "UTF-8") }
        return PATH + "?symbols=" + encoded.joinToString(",")
    }

    /**
     * 뉴스 링크로 열어도 되는 주소인가 — `http`/`https`에 호스트가 있는 주소만.
     * `javascript:`·`file:`·`data:`·`intent:`·상대 주소·공백 포함 주소는 거절한다.
     */
    fun safeUrl(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text.length > 2048) return null
        if (text.any { it.isISOControl() || it.isWhitespace() }) return null
        val uri = runCatching { URI(text) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (uri.host.isNullOrBlank()) return null
        return text
    }

    // ------------------------------------------------------------ 읽기

    /** 중계 토큰이 비면 네트워크를 부르지 않고 안내 상태로 떨어진다. */
    fun precheck(token: String): Result? =
        if (token.trim().isBlank()) {
            Result(
                ok = false,
                code = 0,
                snapshot = null,
                error = "GEMS 중계 토큰이 비어 있습니다 · GEMS 탭 오른쪽 위 ⚙ 설정에서 중계 토큰을 넣어 주세요",
                tokenMissing = true
            )
        } else null

    fun fetch(ctx: Context): Result {
        precheck(GemsRelay.token(ctx))?.let { return it }
        val res = GemsApi.getWith(ctx, GemsRelay.base(ctx), GemsRelay.token(ctx), path())
        return classify(res)
    }

    /** [GemsApi.Res] → 화면이 바로 쓸 [Result]. 실패 코드·비-JSON 응답도 여기서 가른다. */
    fun classify(res: GemsApi.Res): Result {
        if (!res.ok) {
            val server = serverError(res.body)
            return Result(
                ok = false,
                code = res.code,
                snapshot = null,
                error = errorMessage(res.code, server, res.error),
                unavailable = res.code == 404
            )
        }
        val parsed = parse(res.body)
        return Result(
            ok = parsed.ok,
            code = res.code,
            snapshot = parsed.snapshot,
            error = parsed.error,
            unavailable = false,
            tokenMissing = false
        )
    }

    /** 응답 본문(JSON) 해석. 어떤 모양이 와도 예외를 밖으로 던지지 않는다. */
    fun parse(body: String?): Result {
        val text = body?.trim().orEmpty()
        if (text.isEmpty()) return Result(false, 0, null, "시장 심리 응답이 비어 있습니다")
        val root = runCatching { JSONObject(text) }.getOrNull()
            ?: return Result(false, 0, null, "응답을 해석하지 못했습니다(JSON 아님)")
        val ok = when (val flag = root.opt("ok")) {
            null, JSONObject.NULL -> true
            is Boolean -> flag
            is String -> flag.equals("true", ignoreCase = true)
            is Number -> flag.toDouble() != 0.0
            else -> true
        }
        if (!ok) {
            val server = textOf(root, "error")
                .ifBlank { textOf(root, "message") }
                .ifBlank { textOf(root, "detail") }
                .ifBlank { textOf(root, "code") }
            return Result(false, 200, null, server.ifBlank { "시장 심리 API가 요청을 거절했습니다" })
        }
        val fearGreed = root.optJSONObject("fearGreed")
        val snapshot = Snapshot(
            updatedAt = textOf(root, "updatedAt"),
            us = fearGreedOf(fearGreed?.optJSONObject("us")),
            kr = fearGreedOf(fearGreed?.optJSONObject("kr")),
            verdict = verdictOf(root.optJSONObject("verdict")),
            indicators = indicatorsOf(root.optJSONArray("indicators")),
            news = newsOf(root.optJSONObject("news")),
            watchlist = watchlistOf(root.optJSONArray("watchlist")),
            cacheTtlSec = numberOf(root, "cacheTtlSec")?.takeIf { it >= 0.0 }?.toLong()
        )
        return Result(true, 200, snapshot, null)
    }

    private fun fearGreedOf(node: JSONObject?): FearGreed? {
        if (node == null) return null
        val score = numberOf(node, "score")?.coerceIn(0.0, 100.0)
        val label = textOf(node, "label").ifBlank { fearGreedLabel(score) }
        val rating = textOf(node, "rating")
        val source = textOf(node, "source")
        if (score == null && label.isBlank() && rating.isBlank() && source.isBlank()) return null
        return FearGreed(score, label, rating, source)
    }

    private fun verdictOf(node: JSONObject?): Verdict? {
        if (node == null) return null
        val action = Action.of(textOf(node, "action"))
        val score = numberOf(node, "score")
        val label = textOf(node, "label").ifBlank {
            if (action == Action.UNKNOWN) "" else action.label
        }
        val reason = textOf(node, "reason")
        if (action == Action.UNKNOWN && score == null && label.isBlank() && reason.isBlank()) return null
        return Verdict(score, action, label, reason)
    }

    private fun indicatorsOf(array: JSONArray?): List<Indicator> {
        if (array == null) return emptyList()
        val out = ArrayList<Indicator>()
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            val key = textOf(row, "key")
            val label = textOf(row, "label")
                .ifBlank { defaultIndicatorLabel(key) }
                .ifBlank { key }
                .ifBlank { "지표" }
            val value = textOf(row, "value")
            val signal = Signal.of(textOf(row, "signal"))
            val note = textOf(row, "note")
            if (textOf(row, "label").isBlank() && key.isBlank() && value.isBlank() && note.isBlank()) continue
            out.add(Indicator(key, label, value, signal, note))
        }
        return out
    }

    private fun newsOf(node: JSONObject?): News? {
        if (node == null) return null
        val items = ArrayList<NewsItem>()
        val array = node.optJSONArray("items")
        if (array != null) {
            for (i in 0 until array.length()) {
                val row = array.optJSONObject(i) ?: continue
                val title = textOf(row, "title")
                if (title.isBlank()) continue
                val url = safeUrl(textOf(row, "url")) ?: ""
                items.add(NewsItem(title, url, textOf(row, "tone")))
            }
        }
        val tone = textOf(node, "tone")
        val toneLabel = textOf(node, "toneLabel")
        val summary = textOf(node, "summary")
        if (tone.isBlank() && toneLabel.isBlank() && summary.isBlank() && items.isEmpty()) return null
        return News(tone, toneLabel, summary, items)
    }

    private fun watchlistOf(array: JSONArray?): List<Watch> {
        if (array == null) return emptyList()
        val out = ArrayList<Watch>()
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            val symbol = textOf(row, "symbol")
            val name = textOf(row, "name")
            if (symbol.isBlank() && name.isBlank()) continue
            out.add(
                Watch(
                    symbol = symbol,
                    name = name.ifBlank { symbol },
                    price = numberOf(row, "price"),
                    changePct = numberOf(row, "changePct"),
                    rsi14 = numberOf(row, "rsi14"),
                    maStatus = textOf(row, "maStatus"),
                    signal = Signal.of(textOf(row, "signal"))
                )
            )
        }
        return out
    }

    // ------------------------------------------------------------ 값 읽기·표시

    /** JSON 숫자 칸 — 숫자와 "55"·"12,345" 같은 문자열을 모두 받고, 그 밖의 모양은 무시한다. */
    private fun numberOf(node: JSONObject?, key: String): Double? {
        if (node == null || node.isNull(key)) return null
        val value = node.opt(key) ?: return null
        val number = when (value) {
            is Number -> value.toDouble()
            is String -> value.trim().replace(",", "").toDoubleOrNull()
            else -> null
        } ?: return null
        return number.takeIf { it.isFinite() }
    }

    private fun textOf(node: JSONObject?, key: String): String {
        if (node == null || node.isNull(key)) return ""
        return when (val value = node.opt(key)) {
            null -> ""
            is String -> value.trim()
            is Number, is Boolean -> value.toString()
            else -> ""
        }
    }

    /** 서버가 `{ok:false, error}`·`{detail}` 를 보내면 그 사유를 꺼낸다. */
    private fun serverError(body: String): String? {
        val text = body?.trim().orEmpty()
        if (text.isEmpty()) return null
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        return textOf(root, "error")
            .ifBlank { textOf(root, "message") }
            .ifBlank { textOf(root, "detail") }
            .takeIf { it.isNotBlank() }
    }

    /** HTTP·연결 실패를 화면에 보여 줄 한 줄 안내로 바꾼다. */
    fun errorMessage(code: Int, server: String?, fallback: String?): String {
        val suffix = server?.trim()?.takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
        return when (code) {
            0 -> fallback?.trim()?.takeIf { it.isNotEmpty() } ?: "시장 심리를 불러오지 못했습니다 · 연결을 확인하세요"
            400 -> "요청을 거절했습니다(HTTP 400)$suffix"
            401, 403 -> "중계 열쇠가 필요합니다 · GEMS 설정에서 중계 토큰을 확인해 주세요$suffix"
            404 -> "시장 심리 API가 아직 서버에 배포되지 않았습니다(HTTP 404) · 서버 배포 후 다시 시도해 주세요"
            429 -> "요청이 너무 많습니다 · 잠시 후 다시 시도해 주세요(HTTP 429)"
            in 500..599 -> "시장 심리 서버가 응답하지 않습니다(HTTP $code)$suffix"
            else -> server?.trim()?.takeIf { it.isNotEmpty() }
                ?: fallback?.trim()?.takeIf { it.isNotEmpty() }
                ?: "시장 심리를 불러오지 못했습니다(HTTP $code)"
        }
    }

    /** 공포·탐욕 점수(0~100) → 라벨. 서버가 `label` 을 안 줬을 때만 쓴다. */
    fun fearGreedLabel(score: Double?): String = when {
        score == null || !score.isFinite() -> ""
        score < 25 -> "극단적 공포"
        score < 45 -> "공포"
        score <= 55 -> "중립"
        score <= 75 -> "탐욕"
        else -> "극단적 탐욕"
    }

    /** 서버 `indicators[].label` 이 비었을 때 키로 고르는 기본 이름. */
    fun defaultIndicatorLabel(key: String): String = when (key.trim().lowercase(Locale.ROOT)) {
        "vix", "vix_volatility", "vix_vol", "volatility" -> "VIX 변동성"
        "usdkrw", "usd_krw", "usd/krw", "usdkrw_rate", "fx", "exchange", "won_dollar" -> "원/달러"
        "ma", "ma_status", "ma_alignment", "moving_average", "moving_averages" -> "이평선 배열"
        "ma_trend", "ma_direction", "ma_slope" -> "이평선 추세"
        "rsi", "rsi14", "rsi_14" -> "RSI(14)"
        else -> ""
    }

    /** 배지에 쓸 타이밍 문구 — 서버 라벨 → 행동 이름 → `판단 대기` 순서. */
    fun verdictLabel(verdict: Verdict?): String = when {
        verdict == null -> "판단 대기"
        verdict.label.isNotBlank() -> verdict.label
        verdict.action != Action.UNKNOWN -> verdict.action.label
        else -> "판단 대기"
    }

    /** 뉴스 톤 배지 문구. */
    fun newsToneLabel(news: News?): String = when {
        news == null -> ""
        news.toneLabel.isNotBlank() -> news.toneLabel
        news.tone.isNotBlank() -> news.tone
        else -> ""
    }

    // ------------------------------------------------------------ 표시용 숫자

    /** 가격 — 정수면 `12,345원`, 소수면 `1,234.50원`, 없으면 `--`. */
    fun formatPrice(value: Double?): String = when {
        value == null || !value.isFinite() -> "--"
        abs(value - value.roundToInt()) < 0.005 -> GemsJson.group(value.roundToLong()) + "원"
        else -> String.format(Locale.US, "%,.2f원", value)
    }

    /** 등락률 — `+1.23%` / `-0.45%`, 없으면 `--`. */
    fun formatChange(value: Double?): String = when {
        value == null || !value.isFinite() -> "--"
        else -> String.format(Locale.US, "%+.2f%%", value)
    }

    /** 점수 — 정수면 그대로, 소수면 소수 둘째 자리까지. */
    fun formatScore(value: Double?): String = when {
        value == null || !value.isFinite() -> "--"
        abs(value - value.roundToInt()) < 0.005 -> value.roundToInt().toString()
        else -> BigDecimal(value).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    }

    // ------------------------------------------------------------ v5.0.13 반원 계기판 · 한글 상태

    /** 글자에 한글이 들어 있는가 — 한글 라벨은 서버 문구를 그대로 보여 준다. */
    fun hasHangul(text: String?): Boolean {
        val s = text ?: return false
        return s.any { (it in '가'..'힣') || (it in 'ㄱ'..'ㅣ') }
    }
    /** 영문 공포·탐욕 등급(`neutral`·`greed`·`extreme fear` …)을 한글 상태로 바꾼다. 모르면 null. */
    fun koreanRating(raw: String?): String? {
        val key = raw?.trim()?.lowercase(Locale.ROOT)
            ?.replace('_', ' ')?.replace('-', ' ')
            ?.replace(Regex(" +"), " ")
            ?: return null
        return when (key) {
            "extreme fear", "extremefear", "panic" -> "극단적 공포"
            "fear" -> "공포"
            "neutral", "average", "fair" -> "중립"
            "greed" -> "탐욕"
            "extreme greed", "extremegreed", "euphoria" -> "극단적 탐욕"
            else -> null
        }
    }

    /**
     * 화면에 보여 줄 한글 상태 한 마디 — 영문 등급(`neutral`·`greed`·`unknown`)은 절대 그대로 내보내지 않는다.
     * 서버 `label` 이 한글이면 그대로, 영문이면 [koreanRating], 모르면 점수로 [fearGreedLabel].
     */
    fun displayStatus(label: String?, rating: String?, score: Double?): String {
        for (raw in listOf(label, rating)) {
            val text = raw?.trim().orEmpty()
            if (text.isEmpty()) continue
            if (hasHangul(text)) return text
            koreanRating(text)?.let { return it }
        }
        return fearGreedLabel(score)
    }

    /** 공포·탐욕 카드의 상태 한 줄 — 자료가 없으면 `데이터 없음`. */
    fun fearGreedStatus(fg: FearGreed?): String {
        if (fg == null) return "데이터 없음"
        return displayStatus(fg.label, fg.rating, fg.score).ifBlank { "데이터 없음" }
    }

    /** 공포·탐욕 점수 글자 — 없으면 `-`. */
    fun fearGreedScoreText(score: Double?): String =
        if (score == null || !score.isFinite()) "-" else formatScore(score)

    /** 카드 머리의 출처 — 서버 `source` 가 비면 기본 출처를 쓴다. */
    fun fearGreedSource(fg: FearGreed?, fallback: String): String =
        fg?.source?.trim()?.takeIf { it.isNotEmpty() } ?: fallback

    /** 계기판 바늘을 탐욕 색(빨강)으로 그릴 구간인가 — 점수 56 이상이거나 상태가 탐욕·greed. */
    fun greedDial(score: Double?, status: String?): Boolean {
        if (score != null && score.isFinite() && score >= 56.0) return true
        val text = status?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return text.contains("탐욕") || text.contains("greed")
    }

    /** 반원 계기판 각도 — 0점은 왼쪽(180°), 50점은 위(90°), 100점은 오른쪽(0°). 없으면 NaN. */
    fun dialAngleDeg(score: Double?): Float {
        if (score == null || !score.isFinite()) return Float.NaN
        val fraction = score.coerceIn(0.0, 100.0).toFloat() / 100f
        return 180f - 180f * fraction
    }

    /** 바늘 회전각 — 위쪽(50점)이 0°, 왼쪽(0점) -90°, 오른쪽(100점) +90°. 없으면 NaN. */
    fun dialRotationDeg(score: Double?): Float {
        val angle = dialAngleDeg(score)
        return if (angle.isNaN()) Float.NaN else 90f - angle
    }

    // ------------------------------------------------------------ v5.0.13 관심종목 빈 값

    /** 관심종목 시세를 못 받았는가 — 신호 모름(`unknown`)이고 가격이 없거나 0 이하. */
    fun watchMissing(w: Watch): Boolean =
        w.signal == Signal.UNKNOWN && (w.price == null || !w.price.isFinite() || w.price <= 0.0)

    /** 관심종목 등락률 글자 — 시세 실패면 `-`. */
    fun watchChangeLabel(w: Watch): String = if (watchMissing(w)) "-" else formatChange(w.changePct)

    /** 관심종목 아랫줄 — 시세 실패면 `데이터 없음`, 아니면 현재가·RSI·이평선·신호. */
    fun watchDetailLabel(w: Watch): String {
        if (watchMissing(w)) return "데이터 없음"
        val bits = ArrayList<String>()
        bits.add("현재가 " + formatPrice(w.price))
        bits.add("RSI " + formatDecimal(w.rsi14))
        if (w.maStatus.isNotBlank()) bits.add("이평선 " + w.maStatus)
        bits.add(w.signal.label)
        return bits.joinToString("  ·  ")
    }

    /** RSI 같은 소수 지표 — `41.5`, 없으면 `--`. */
    fun formatDecimal(value: Double?): String =
        if (value == null || !value.isFinite()) "--" else String.format(Locale.US, "%.1f", value)

    /** 캐시 시간 문구 — `5분 캐시`, 값이 없으면 빈 글자. */
    fun cacheLabel(ttlSec: Long?): String = when {
        ttlSec == null || ttlSec <= 0L -> ""
        ttlSec < 60L -> "${ttlSec}초 캐시"
        ttlSec % 60L == 0L -> "${ttlSec / 60L}분 캐시"
        else -> "${ttlSec / 60L}분 ${ttlSec % 60L}초 캐시"
    }
}
