package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v5.0.12 — GEMS 시장 심리·타이밍 대시보드 API 해석 시험.
 * v5.0.13 — 반원 계기판 각도·바늘 색, 한글 상태 라벨, 관심종목 빈 시세, 야후 종목 기호 시험 추가.
 *
 * 고정 계약(`GET /api/gems/market-sentiment?symbols=490470`)의 정상 응답, 부분 누락·null,
 * 모르는 `action`/`signal`, HTTP 404(미배포)·5xx·비-JSON·`ok:false`, URL 검증을 확인한다.
 * 안드로이드 기기 없이 JVM 에서 돈다.
 */
class GemsSentimentTest {

    private val full = """
        {
          "ok": true,
          "updatedAt": "2026-12-25T11:30:00+09:00",
          "fearGreed": {
            "us": { "score": 62, "label": "탐욕", "rating": "greed", "source": "CNN Business" },
            "kr": { "score": 28, "label": "공포", "rating": "fear", "source": "한국거래소" }
          },
          "verdict": {
            "score": 58,
            "action": "buy",
            "label": "분할매수 구간",
            "reason": "공포 구간에서 이평선이 정배열로 돌아섰습니다."
          },
          "indicators": [
            { "key": "vix", "label": "VIX 변동성", "value": "18.4", "signal": "good", "note": "20 아래로 안정" },
            { "key": "usdkrw", "label": "원/달러", "value": "1,372.50", "signal": "neutral", "note": "보합권" },
            { "key": "ma_alignment", "label": "이평선 배열", "value": "정배열", "signal": "good", "note": "20일선 위" },
            { "key": "rsi14", "label": "RSI(14)", "value": "54.2", "signal": "neutral", "note": "과열 아님" }
          ],
          "news": {
            "tone": "neutral",
            "toneLabel": "중립",
            "summary": "반도체 업황 기대와 금리 부담이 맞서고 있습니다.",
            "items": [
              { "title": "미국 12월 소비자심리 지수 반등", "url": "https://example.com/news/1", "tone": "good" },
              { "title": "내일 국내 증시 휴장", "url": "http://example.com/news/2", "tone": "neutral" }
            ]
          },
          "watchlist": [
            { "symbol": "490470", "name": "세미파이브", "price": 12345, "changePct": -1.24, "rsi14": 47.6, "maStatus": "정배열", "signal": "good" }
          ],
          "cacheTtlSec": 300
        }
    """.trimIndent()

    // ------------------------------------------------------------ 정상 응답

    @Test
    fun `정상 응답을 계약 그대로 모두 읽는다`() {
        val r = GemsSentiment.parse(full)
        assertTrue(r.ok)
        assertNull(r.error)
        val s = r.snapshot!!
        assertEquals("2026-12-25T11:30:00+09:00", s.updatedAt)
        assertFalse(s.empty)

        assertEquals(GemsSentiment.FearGreed(62.0, "탐욕", "greed", "CNN Business"), s.us)
        assertEquals(GemsSentiment.FearGreed(28.0, "공포", "fear", "한국거래소"), s.kr)

        val v = s.verdict!!
        assertEquals(GemsSentiment.Action.BUY, v.action)
        assertEquals(58.0, v.score!!, 0.0)
        assertEquals("분할매수 구간", v.label)
        assertEquals("공포 구간에서 이평선이 정배열로 돌아섰습니다.", v.reason)

        assertEquals(listOf("VIX 변동성", "원/달러", "이평선 배열", "RSI(14)"), s.indicators.map { it.label })
        assertEquals(listOf("18.4", "1,372.50", "정배열", "54.2"), s.indicators.map { it.value })
        assertEquals(
            listOf(
                GemsSentiment.Signal.GOOD, GemsSentiment.Signal.NEUTRAL,
                GemsSentiment.Signal.GOOD, GemsSentiment.Signal.NEUTRAL
            ),
            s.indicators.map { it.signal }
        )
        assertEquals("20 아래로 안정", s.indicators.first().note)
        assertEquals("vix", s.indicators.first().key)

        val news = s.news!!
        assertEquals("neutral", news.tone)
        assertEquals("중립", news.toneLabel)
        assertEquals("반도체 업황 기대와 금리 부담이 맞서고 있습니다.", news.summary)
        assertEquals(2, news.items.size)
        assertEquals("미국 12월 소비자심리 지수 반등", news.items[0].title)
        assertEquals("https://example.com/news/1", news.items[0].url)
        assertEquals("good", news.items[0].tone)
        assertEquals("http://example.com/news/2", news.items[1].url)

        val w = s.watchlist.single()
        assertEquals("490470", w.symbol)
        assertEquals("세미파이브", w.name)
        assertEquals(12345.0, w.price!!, 0.0)
        assertEquals(-1.24, w.changePct!!, 0.0001)
        assertEquals(47.6, w.rsi14!!, 0.0001)
        assertEquals("정배열", w.maStatus)
        assertEquals(GemsSentiment.Signal.GOOD, w.signal)

        assertEquals(300L, s.cacheTtlSec)
    }

    // ------------------------------------------------------------ 부분 누락·null

    @Test
    fun `필드가 없거나 null 이어도 크래시 없이 빈 스냅샷이 된다`() {
        for (body in listOf(
            """{"ok":true}""",
            """{"ok":true,"fearGreed":null,"verdict":null,"indicators":[],"news":null,"watchlist":[],"cacheTtlSec":null}""",
            """{"ok":true,"fearGreed":{"us":{"score":null,"label":null},"kr":null}}"""
        )) {
            val r = GemsSentiment.parse(body)
            assertTrue(body, r.ok)
            val s = r.snapshot!!
            assertNull(s.us)
            assertNull(s.kr)
            assertNull(s.verdict)
            assertTrue(s.indicators.isEmpty())
            assertNull(s.news)
            assertTrue(s.watchlist.isEmpty())
            assertNull(s.cacheTtlSec)
            assertTrue(s.empty)
        }
    }

    @Test
    fun `일부 섹션만 와도 있는 것만 채우고 라벨을 대신 채운다`() {
        val body = """
            {
              "ok": true,
              "fearGreed": { "us": { "score": "71" } },
              "verdict": { "action": "watch", "reason": "방향 확인 필요" },
              "indicators": [ { "key": "vix", "value": 19.2, "signal": "good" } ],
              "news": { "items": [
                { "title": "헤드라인", "url": "javascript:alert(1)" },
                { "title": "", "url": "https://example.com/ignored" }
              ] },
              "watchlist": [ { "symbol": "005930" } ]
            }
        """.trimIndent()
        val r = GemsSentiment.parse(body)
        assertTrue(r.ok)
        val s = r.snapshot!!
        assertFalse(s.empty)

        assertEquals(71.0, s.us!!.score!!, 0.0)
        assertEquals("탐욕", s.us!!.label)
        assertEquals("", s.us!!.rating)
        assertEquals("", s.us!!.source)

        val v = s.verdict!!
        assertEquals(GemsSentiment.Action.WATCH, v.action)
        assertEquals("관망", v.label)
        assertNull(v.score)
        assertEquals("방향 확인 필요", v.reason)

        val ind = s.indicators.single()
        assertEquals("VIX 변동성", ind.label)
        assertEquals("19.2", ind.value)
        assertEquals(GemsSentiment.Signal.GOOD, ind.signal)

        val news = s.news!!
        assertEquals("", news.toneLabel)
        assertEquals("", news.summary)
        assertEquals(1, news.items.size)
        assertEquals("헤드라인", news.items[0].title)
        assertEquals("", news.items[0].url)

        val w = s.watchlist.single()
        assertEquals("005930", w.symbol)
        assertEquals("005930", w.name)
        assertNull(w.price)
        assertNull(w.changePct)
        assertNull(w.rsi14)
        assertEquals("", w.maStatus)
        assertEquals(GemsSentiment.Signal.UNKNOWN, w.signal)
    }

    @Test
    fun `숫자형 문자형 필드를 모두 읽고 잘못된 모양은 건너뛴다`() {
        val body = """
            {
              "ok": "true",
              "fearGreed": {
                "us": { "score": "63.5", "label": "탐욕" },
                "kr": { "score": { "bad": 1 }, "label": "한국" }
              },
              "verdict": { "score": "41", "action": "CAUTION" },
              "indicators": [
                { "key": "rsi14", "value": 42.5, "signal": "caution", "note": null },
                "문자열",
                { "key": "usdkrw", "label": "원/달러", "value": "1,380", "signal": 123 },
                { "foo": "bar" }
              ],
              "news": { "items": [ { "title": "뉴스", "url": 123 }, "bad", null ] },
              "watchlist": [
                { "symbol": "490470", "name": "세미파이브", "price": "12,345", "changePct": "-0.5", "rsi14": "48.2", "maStatus": "정배열", "signal": "GOOD" },
                null,
                { "symbol": "" }
              ]
            }
        """.trimIndent()
        val r = GemsSentiment.parse(body)
        assertTrue(r.ok)
        val s = r.snapshot!!
        assertEquals(63.5, s.us!!.score!!, 0.0)
        assertNull(s.kr!!.score)
        assertEquals("한국", s.kr!!.label)

        assertEquals(41.0, s.verdict!!.score!!, 0.0)
        assertEquals(GemsSentiment.Action.CAUTION, s.verdict!!.action)
        assertEquals("과열·주의", s.verdict!!.label)

        assertEquals(2, s.indicators.size)
        assertEquals("42.5", s.indicators[0].value)
        assertEquals(GemsSentiment.Signal.CAUTION, s.indicators[0].signal)
        assertEquals("", s.indicators[0].note)
        assertEquals("원/달러", s.indicators[1].label)
        assertEquals("1,380", s.indicators[1].value)
        assertEquals(GemsSentiment.Signal.UNKNOWN, s.indicators[1].signal)

        assertEquals(1, s.news!!.items.size)
        assertEquals("뉴스", s.news!!.items[0].title)
        assertEquals("", s.news!!.items[0].url)

        val w = s.watchlist.single()
        assertEquals(12345.0, w.price!!, 0.0)
        assertEquals(-0.5, w.changePct!!, 0.0001)
        assertEquals(48.2, w.rsi14!!, 0.0001)
        assertEquals(GemsSentiment.Signal.GOOD, w.signal)
    }

    @Test
    fun `공포탐욕 점수는 0에서 100으로 자른다`() {
        val r = GemsSentiment.parse("""{"ok":true,"fearGreed":{"us":{"score":150},"kr":{"score":-5}}}""")
        val s = r.snapshot!!
        assertEquals(100.0, s.us!!.score!!, 0.0)
        assertEquals(0.0, s.kr!!.score!!, 0.0)
        assertEquals("극단적 탐욕", s.us!!.label)
        assertEquals("극단적 공포", s.kr!!.label)
    }

    // ------------------------------------------------------------ 매핑

    @Test
    fun `행동 배지 매핑 — buy 는 분할매수 구간, watch 는 관망, caution 은 과열 주의`() {
        assertEquals(GemsSentiment.Action.BUY, GemsSentiment.Action.of("buy"))
        assertEquals(GemsSentiment.Action.WATCH, GemsSentiment.Action.of("watch"))
        assertEquals(GemsSentiment.Action.CAUTION, GemsSentiment.Action.of("caution"))
        assertEquals("분할매수 구간", GemsSentiment.Action.BUY.label)
        assertEquals("관망", GemsSentiment.Action.WATCH.label)
        assertEquals("과열·주의", GemsSentiment.Action.CAUTION.label)

        assertEquals(GemsSentiment.Action.BUY, GemsSentiment.Action.of(" BUY "))
        assertEquals(GemsSentiment.Action.CAUTION, GemsSentiment.Action.of("Caution"))
        for (raw in listOf(null, "", "   ", "strong_buy", "hold", "42")) {
            assertEquals("모르는 값은 판단 대기: $raw", GemsSentiment.Action.UNKNOWN, GemsSentiment.Action.of(raw))
        }
        assertEquals("판단 대기", GemsSentiment.Action.UNKNOWN.label)

        assertEquals(
            "관망",
            GemsSentiment.verdictLabel(GemsSentiment.Verdict(null, GemsSentiment.Action.WATCH, "관망", ""))
        )
        assertEquals(
            "지금은 관망",
            GemsSentiment.verdictLabel(GemsSentiment.Verdict(null, GemsSentiment.Action.WATCH, "지금은 관망", ""))
        )
        assertEquals(
            "커스텀 라벨",
            GemsSentiment.verdictLabel(GemsSentiment.Verdict(null, GemsSentiment.Action.UNKNOWN, "커스텀 라벨", ""))
        )
        assertEquals("판단 대기", GemsSentiment.verdictLabel(null))
    }

    @Test
    fun `신호등 매핑 — good 초록, neutral 노랑, caution 빨강, 모르면 확인 중`() {
        assertEquals(GemsSentiment.Signal.GOOD, GemsSentiment.Signal.of("good"))
        assertEquals(GemsSentiment.Signal.NEUTRAL, GemsSentiment.Signal.of("neutral"))
        assertEquals(GemsSentiment.Signal.CAUTION, GemsSentiment.Signal.of("caution"))
        assertEquals("좋음", GemsSentiment.Signal.GOOD.label)
        assertEquals("중립", GemsSentiment.Signal.NEUTRAL.label)
        assertEquals("주의", GemsSentiment.Signal.CAUTION.label)
        assertEquals(GemsSentiment.Signal.CAUTION, GemsSentiment.Signal.of(" CAUTION "))
        for (raw in listOf(null, "", "warn", "bad", "danger", "1")) {
            assertEquals("모르는 신호: $raw", GemsSentiment.Signal.UNKNOWN, GemsSentiment.Signal.of(raw))
        }
        assertEquals("확인 중", GemsSentiment.Signal.UNKNOWN.label)
    }

    @Test
    fun `공포탐욕 라벨은 점수 경계에서 극단적 공포부터 극단적 탐욕까지 나눈다`() {
        assertEquals("극단적 공포", GemsSentiment.fearGreedLabel(0.0))
        assertEquals("극단적 공포", GemsSentiment.fearGreedLabel(24.9))
        assertEquals("공포", GemsSentiment.fearGreedLabel(25.0))
        assertEquals("공포", GemsSentiment.fearGreedLabel(44.9))
        assertEquals("중립", GemsSentiment.fearGreedLabel(45.0))
        assertEquals("중립", GemsSentiment.fearGreedLabel(55.0))
        assertEquals("탐욕", GemsSentiment.fearGreedLabel(55.1))
        assertEquals("탐욕", GemsSentiment.fearGreedLabel(75.0))
        assertEquals("극단적 탐욕", GemsSentiment.fearGreedLabel(75.1))
        assertEquals("극단적 탐욕", GemsSentiment.fearGreedLabel(100.0))
        assertEquals("", GemsSentiment.fearGreedLabel(null))
        assertEquals("", GemsSentiment.fearGreedLabel(Double.NaN))
    }

    @Test
    fun `지표 라벨이 비면 키로 기본 이름을 고른다`() {
        assertEquals("VIX 변동성", GemsSentiment.defaultIndicatorLabel("vix"))
        assertEquals("원/달러", GemsSentiment.defaultIndicatorLabel("usdkrw"))
        assertEquals("이평선 배열", GemsSentiment.defaultIndicatorLabel("ma_alignment"))
        assertEquals("RSI(14)", GemsSentiment.defaultIndicatorLabel("rsi14"))
        assertEquals("RSI(14)", GemsSentiment.defaultIndicatorLabel(" RSI_14 "))
        assertEquals("", GemsSentiment.defaultIndicatorLabel("unknown_key"))
    }

    // ------------------------------------------------------------ 오류·미배포

    @Test
    fun `HTTP 404 는 배포 전 안내로 떨어진다`() {
        val r = GemsSentiment.classify(
            GemsApi.Res(false, 404, "<html>Not Found</html>", "주소를 찾지 못했습니다(HTTP 404) · 게이트웨이 버전을 확인하세요")
        )
        assertFalse(r.ok)
        assertTrue(r.unavailable)
        assertEquals(404, r.code)
        assertNull(r.snapshot)
        assertTrue(r.error!!.contains("404"))
        assertTrue(r.error!!.contains("배포"))
    }

    @Test
    fun `HTTP 5xx 와 401 과 연결 실패를 사람 말 안내로 바꾼다`() {
        val r502 = GemsSentiment.classify(GemsApi.Res(false, 502, "", "게이트웨이 오류(HTTP 502)"))
        assertFalse(r502.ok)
        assertFalse(r502.unavailable)
        assertTrue(r502.error!!.contains("502"))

        val r401 = GemsSentiment.classify(GemsApi.Res(false, 401, """{"error":"unauthorized"}""", "인증 실패"))
        assertTrue(r401.error!!.contains("토큰"))
        assertTrue(r401.error!!.contains("unauthorized"))

        val r503 = GemsSentiment.classify(GemsApi.Res(false, 503, """{"detail":"upstream down"}""", "게이트웨이 오류(HTTP 503)"))
        assertTrue(r503.error!!.contains("503"))
        assertTrue(r503.error!!.contains("upstream down"))

        val r400 = GemsSentiment.classify(GemsApi.Res(false, 400, """{"detail":"symbols 값이 필요합니다"}""", "요청 실패(HTTP 400)"))
        assertTrue(r400.error!!.contains("400"))
        assertTrue(r400.error!!.contains("symbols 값이 필요합니다"))

        val r429 = GemsSentiment.classify(GemsApi.Res(false, 429, "", "요청 실패(HTTP 429)"))
        assertTrue(r429.error!!.contains("429"))

        val fallback = "응답이 없습니다 · 잠시 뒤 다시 시도하세요"
        val r0 = GemsSentiment.classify(GemsApi.Res(false, 0, "", fallback))
        assertEquals(fallback, r0.error)
        assertFalse(r0.unavailable)

        val rNoMsg = GemsSentiment.classify(GemsApi.Res(false, 0, "", null))
        assertTrue(rNoMsg.error!!.isNotBlank())
    }

    @Test
    fun `비-JSON 응답과 빈 본문은 해석 실패로 떨어진다`() {
        val html = GemsSentiment.classify(GemsApi.Res(true, 200, "<html>login</html>", null))
        assertFalse(html.ok)
        assertNull(html.snapshot)
        assertTrue(html.error!!.contains("JSON"))

        val empty = GemsSentiment.parse("   ")
        assertFalse(empty.ok)
        assertNull(empty.snapshot)
        assertTrue(empty.error!!.contains("비어"))

        val array = GemsSentiment.parse("[1,2,3]")
        assertFalse(array.ok)
        assertTrue(array.error!!.contains("JSON"))

        val nullBody = GemsSentiment.parse(null)
        assertFalse(nullBody.ok)
    }

    @Test
    fun `ok false 응답은 서버 사유를 그대로 보여 준다`() {
        val r = GemsSentiment.parse("""{"ok":false,"error":"시장 심리 자료 수집 전입니다","fearGreed":{"us":{"score":50}}}""")
        assertFalse(r.ok)
        assertNull(r.snapshot)
        assertEquals("시장 심리 자료 수집 전입니다", r.error)

        val noMessage = GemsSentiment.parse("""{"ok":false}""")
        assertFalse(noMessage.ok)
        assertTrue(noMessage.error!!.isNotBlank())

        val numericFalse = GemsSentiment.parse("""{"ok":0}""")
        assertFalse(numericFalse.ok)

        val stringFalse = GemsSentiment.parse("""{"ok":"false"}""")
        assertFalse(stringFalse.ok)

        val detailOnly = GemsSentiment.parse("""{"ok":false,"detail":"잠시 점검 중"}""")
        assertEquals("잠시 점검 중", detailOnly.error)
    }

    @Test
    fun `중계 토큰이 비면 네트워크 없이 안내 상태로 떨어진다`() {
        val missing = GemsSentiment.precheck("   ")
        assertNotNull(missing)
        assertFalse(missing!!.ok)
        assertTrue(missing.tokenMissing)
        assertNull(missing.snapshot)
        assertTrue(missing.error!!.contains("토큰"))

        assertNull(GemsSentiment.precheck("test-token-placeholder"))
    }

    // ------------------------------------------------------------ URL·경로

    @Test
    fun `뉴스 링크는 http 와 https 주소만 연다`() {
        assertEquals("https://example.com/news/1", GemsSentiment.safeUrl(" https://example.com/news/1 "))
        assertEquals("http://example.com/a?b=1#c", GemsSentiment.safeUrl("http://example.com/a?b=1#c"))

        val bad = listOf(
            "javascript:alert(1)",
            "JAVASCRIPT:alert(1)",
            "data:text/html,<b>x</b>",
            "file:///etc/passwd",
            "intent://scan/#Intent;scheme=zxing;end",
            "ftp://example.com/a",
            "//example.com/news",
            "/relative/path",
            "example.com/news",
            "https://",
            "",
            "   ",
            "https://exa mple.com/x",
            "https://example.com/\nnext",
            "https://example.com/" + "a".repeat(2100)
        )
        for (url in bad) assertNull("거절해야 합니다: $url", GemsSentiment.safeUrl(url))
    }

    @Test
    fun `시장 심리 경로와 종목 코드를 안전하게 만든다`() {
        assertEquals("/api/gems/market-sentiment?symbols=490470", GemsSentiment.path())
        assertEquals("/api/gems/market-sentiment?symbols=490470", GemsSentiment.path(""))
        assertEquals("/api/gems/market-sentiment?symbols=490470", GemsSentiment.path("  ,, .. "))
        assertEquals("/api/gems/market-sentiment?symbols=490470,005930", GemsSentiment.path(" 490470 , 005930 "))
        assertEquals("/api/gems/market-sentiment?symbols=490470", GemsSentiment.path("490470,490470"))
        assertEquals("/api/gems/market-sentiment?symbols=AAPL", GemsSentiment.path("AAPL"))
        assertEquals("/api/gems/market-sentiment?symbols=490470", GemsSentiment.path("../secret"))
    }

    // ------------------------------------------------------------ 표시 숫자

    @Test
    fun `가격과 등락률과 점수를 읽기 좋게 만든다`() {
        assertEquals("12,345원", GemsSentiment.formatPrice(12345.0))
        assertEquals("1,234.50원", GemsSentiment.formatPrice(1234.5))
        assertEquals("--", GemsSentiment.formatPrice(null))
        assertEquals("--", GemsSentiment.formatPrice(Double.NaN))

        assertEquals("+1.20%", GemsSentiment.formatChange(1.2))
        assertEquals("-0.45%", GemsSentiment.formatChange(-0.45))
        assertEquals("+0.00%", GemsSentiment.formatChange(0.0))
        assertEquals("--", GemsSentiment.formatChange(null))

        assertEquals("58", GemsSentiment.formatScore(58.0))
        assertEquals("58.25", GemsSentiment.formatScore(58.25))
        assertEquals("--", GemsSentiment.formatScore(null))

        assertEquals("47.6", GemsSentiment.formatDecimal(47.6))
        assertEquals("--", GemsSentiment.formatDecimal(null))

        assertEquals("5분 캐시", GemsSentiment.cacheLabel(300))
        assertEquals("30초 캐시", GemsSentiment.cacheLabel(30))
        assertEquals("1분 30초 캐시", GemsSentiment.cacheLabel(90))
        assertEquals("", GemsSentiment.cacheLabel(null))
        assertEquals("", GemsSentiment.cacheLabel(0))
    }

    // ------------------------------------------------------------ v5.0.13 반원 계기판 · 한글 상태

    @Test
    fun `계기판 각도는 0점 왼쪽 50점 위 100점 오른쪽이다`() {
        assertEquals(180f, GemsSentiment.dialAngleDeg(0.0), 0.001f)
        assertEquals(90f, GemsSentiment.dialAngleDeg(50.0), 0.001f)
        assertEquals(0f, GemsSentiment.dialAngleDeg(100.0), 0.001f)
        assertEquals(180f - 180f * 0.543f, GemsSentiment.dialAngleDeg(54.3), 0.01f)
        assertEquals(180f - 180f * 0.586f, GemsSentiment.dialAngleDeg(58.6), 0.01f)
        // 범위를 벗어나면 0~100으로 자른다.
        assertEquals(180f, GemsSentiment.dialAngleDeg(-20.0), 0.001f)
        assertEquals(0f, GemsSentiment.dialAngleDeg(150.0), 0.001f)
        // 값이 없으면 NaN — 바늘을 그리지 않는다.
        assertTrue(GemsSentiment.dialAngleDeg(null).isNaN())
        assertTrue(GemsSentiment.dialAngleDeg(Double.NaN).isNaN())

        assertEquals(-90f, GemsSentiment.dialRotationDeg(0.0), 0.001f)
        assertEquals(0f, GemsSentiment.dialRotationDeg(50.0), 0.001f)
        assertEquals(90f, GemsSentiment.dialRotationDeg(100.0), 0.001f)
        assertEquals(180f * 0.543f - 90f, GemsSentiment.dialRotationDeg(54.3), 0.01f)
        assertTrue(GemsSentiment.dialRotationDeg(null).isNaN())
    }

    @Test
    fun `바늘 색은 탐욕 구간에서 빨강이고 중립은 어두운 남색이다`() {
        // 시안: 미국 54.3 중립 → 남색, 한국 58.6 탐욕 → 빨강.
        assertFalse(GemsSentiment.greedDial(54.3, "중립"))
        assertTrue(GemsSentiment.greedDial(58.6, "탐욕"))
        assertTrue(GemsSentiment.greedDial(56.0, "중립"))
        assertFalse(GemsSentiment.greedDial(55.9, "중립"))
        assertTrue(GemsSentiment.greedDial(80.0, "극단적 탐욕"))
        assertTrue(GemsSentiment.greedDial(null, "탐욕"))
        assertTrue(GemsSentiment.greedDial(null, "greed"))
        assertFalse(GemsSentiment.greedDial(null, "데이터 없음"))
        assertFalse(GemsSentiment.greedDial(Double.NaN, null))
    }

    @Test
    fun `영문 등급은 한글 상태로만 보여 주고 영문을 그대로 내보내지 않는다`() {
        // 서버가 영문 rating 을 주거나 label 이 영문이어도 화면에는 한글만.
        assertEquals("중립", GemsSentiment.displayStatus("neutral", "neutral", 54.3))
        assertEquals("탐욕", GemsSentiment.displayStatus("greed", "greed", 58.6))
        assertEquals("중립", GemsSentiment.displayStatus("", "neutral", 54.3))
        assertEquals("극단적 공포", GemsSentiment.displayStatus("extreme fear", "", 10.0))
        assertEquals("극단적 탐욕", GemsSentiment.displayStatus("Extreme_Greed", "", 80.0))
        assertEquals("공포", GemsSentiment.displayStatus("unknown", "fear", 30.0))
        // 한글 라벨은 그대로, 모르는 영문은 점수로 고른다.
        assertEquals("중립", GemsSentiment.displayStatus("중립", "neutral", 54.3))
        assertEquals("중립", GemsSentiment.displayStatus("neutral", "", 50.0))
        assertEquals("", GemsSentiment.displayStatus("unknown", "unknown", null))

        val us = GemsSentiment.FearGreed(54.3, "중립", "neutral", "CNN Fear & Greed")
        val kr = GemsSentiment.FearGreed(58.6, "탐욕", "greed", "KOSPI-USD/KRW-VIX 합성")
        assertEquals("중립", GemsSentiment.fearGreedStatus(us))
        assertEquals("탐욕", GemsSentiment.fearGreedStatus(kr))
        assertEquals("CNN Fear & Greed", GemsSentiment.fearGreedSource(us, "fallback"))
        assertEquals("fallback", GemsSentiment.fearGreedSource(null, "fallback"))
        assertEquals("fallback", GemsSentiment.fearGreedSource(GemsSentiment.FearGreed(null, "", "", " "), "fallback"))
        // 영문이 섞여 나오면 안 된다.
        for (fg in listOf(us, kr, GemsSentiment.FearGreed(null, "unknown", "unknown", ""))) {
            val status = GemsSentiment.fearGreedStatus(fg)
            assertFalse("영문 등급이 노출되면 안 됩니다: $status", status.any { it in 'a'..'z' || it in 'A'..'Z' })
        }
        assertEquals("데이터 없음", GemsSentiment.fearGreedStatus(null))
        assertEquals("데이터 없음", GemsSentiment.fearGreedStatus(GemsSentiment.FearGreed(null, "", "unknown", "")))
        // 빈 점수는 `-`.
        assertEquals("54.3", GemsSentiment.fearGreedScoreText(54.3))
        assertEquals("54", GemsSentiment.fearGreedScoreText(54.0))
        assertEquals("-", GemsSentiment.fearGreedScoreText(null))
        assertEquals("-", GemsSentiment.fearGreedScoreText(Double.NaN))
    }

    @Test
    fun `ma_trend 지표 키는 이평선 추세로 이름을 붙인다`() {
        assertEquals("이평선 추세", GemsSentiment.defaultIndicatorLabel("ma_trend"))
        assertEquals("이평선 추세", GemsSentiment.defaultIndicatorLabel(" MA_TREND "))
        val r = GemsSentiment.parse(
            """{"ok":true,"indicators":[{"key":"ma_trend","value":"상승","signal":"good"}]}"""
        )
        assertEquals("이평선 추세", r.snapshot!!.indicators.single().label)
    }

    // ------------------------------------------------------------ v5.0.13 관심종목 빈 시세

    @Test
    fun `관심종목 시세를 못 받으면 0원 대신 데이터 없음으로 보여 준다`() {
        val missing = GemsSentiment.Watch("^VIX", "VIX", 0.0, 0.0, null, "", GemsSentiment.Signal.UNKNOWN)
        assertTrue(GemsSentiment.watchMissing(missing))
        assertEquals("-", GemsSentiment.watchChangeLabel(missing))
        assertEquals("데이터 없음", GemsSentiment.watchDetailLabel(missing))
        // 가격이 아예 없어도(parse 가 null 로 둔 경우) 같은 안내.
        val nullPrice = GemsSentiment.Watch("490470", "세미파이브", null, null, null, "", GemsSentiment.Signal.UNKNOWN)
        assertTrue(GemsSentiment.watchMissing(nullPrice))
        assertEquals("-", GemsSentiment.watchChangeLabel(nullPrice))
        assertEquals("데이터 없음", GemsSentiment.watchDetailLabel(nullPrice))

        // 정상 시세는 그대로 보여 준다.
        val ok = GemsSentiment.Watch("490470", "세미파이브", 12345.0, -1.24, 47.6, "정배열", GemsSentiment.Signal.GOOD)
        assertFalse(GemsSentiment.watchMissing(ok))
        assertEquals("-1.24%", GemsSentiment.watchChangeLabel(ok))
        assertEquals("현재가 12,345원  ·  RSI 47.6  ·  이평선 정배열  ·  좋음", GemsSentiment.watchDetailLabel(ok))
        // 신호는 있는데 가격이 0 인 경우처럼 애매하면 기존 표시를 유지한다.
        val goodZero = ok.copy(price = 0.0)
        assertFalse(GemsSentiment.watchMissing(goodZero))
    }

    // ------------------------------------------------------------ v5.0.13 야후 종목 기호

    @Test
    fun `야후 종목 기호를 허용하고 위험한 기호는 거절한다`() {
        for (sym in listOf("^VIX", "^KS11", "^GSPC", "005930.KS", "BRK-B", "KRW=X", "CL=F", "AAPL", "490470")) {
            assertTrue("허용해야 합니다: $sym", GemsSentiment.validSymbol(sym))
        }
        for (sym in listOf(
            "", "   ", "../secret", "a/b", "a?b", "a#b", "a b", "a\nb", "a..b", "..", "/", "?", "#",
            "a".repeat(21), "=", "..=..", "a;b", "a&b", "a%b", "a+b"
        )) {
            assertFalse("거절해야 합니다: $sym", GemsSentiment.validSymbol(sym))
        }
        // 경로에는 UTF-8 로 인코딩되어 들어가고, 인코딩된 결과에 위험 문자가 없다.
        assertEquals("/api/gems/market-sentiment?symbols=%5EVIX,005930.KS", GemsSentiment.path("^VIX, 005930.KS"))
        assertEquals("/api/gems/market-sentiment?symbols=KRW%3DX,BRK-B,CL%3DF", GemsSentiment.path("KRW=X,BRK-B,CL=F"))
        val p = GemsSentiment.path("^VIX,../secret,a/b,005930")
        assertEquals("/api/gems/market-sentiment?symbols=%5EVIX,005930", p)
        assertFalse(p.contains(".."))
        assertFalse(p.contains("#"))
        assertFalse(p.contains(" "))
        // 기존 동작 유지.
        assertEquals("/api/gems/market-sentiment?symbols=490470", GemsSentiment.path("  ,, .. "))
    }

    // ------------------------------------------------------------ 화면 연결

    private fun source(relative: String): String {
        val candidates = listOf(
            File("src/main/java/com/taekyeong/phonelink/$relative"),
            File("app/src/main/java/com/taekyeong/phonelink/$relative")
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("소스를 찾지 못했습니다: ${candidates.map { it.absolutePath }}")
        return file.readText(Charsets.UTF_8)
    }

    @Test
    fun `GEMS 탭 맨 위에 시장 심리 카드를 붙이고 상단 새로고침과 연결한다`() {
        val panel = source("GemsPanel.kt")
        val sentimentMount = panel.indexOf("sentiment.mount(activity, box)")
        val marketMount = panel.indexOf("markets.mount(activity, box, true)")
        assertTrue("시장 심리 카드 장착이 있어야 합니다", sentimentMount >= 0)
        assertTrue("시장 한눈에보다 위(최상단)에 있어야 합니다", marketMount > sentimentMount)
        assertTrue(panel.contains("sentiment.detach()"))
        assertTrue(panel.contains("sentiment.refresh()"))

        val model = source("GemsSentiment.kt")
        assertTrue(model.contains("/api/gems/market-sentiment"))
        assertTrue(model.contains("GemsRelay.base(ctx)"))
        assertTrue(model.contains("GemsRelay.token(ctx)"))
        assertTrue(model.contains("GemsApi.getWith"))

        val ui = source("GemsSentimentUi.kt")
        assertTrue(ui.contains("GemsSentiment.safeUrl"))
        assertTrue(ui.contains("Intent.ACTION_VIEW"))
        for (heading in listOf("공포·탐욕 지수", "종합 타이밍", "핵심 지표 신호등", "뉴스 심리", "관심종목 미니 체크")) {
            assertTrue("카드 구성 '$heading' 이 있어야 합니다", ui.contains(heading))
        }
        // v5.0.13 — 반원 계기판과 옛 글자 제거
        assertTrue("반원 계기판 뷰가 있어야 합니다", ui.contains("GemsSentimentDialView"))
        assertTrue("대한민국/미국 2열 배치", ui.contains("\"미국\"") && ui.contains("\"한국\""))
        assertFalse("옛 하단 0/100 글자가 남으면 안 됩니다", ui.contains("극단적 탐욕 · 100"))
        assertFalse("옛 영문 rating 표시가 남으면 안 됩니다", ui.contains("bits.add(fg.rating)"))
        assertTrue("관심종목 빈 시세 안내를 써야 합니다", ui.contains("watchDetailLabel"))
        val layoutFile = listOf(
            File("src/main/res/layout/activity_main.xml"),
            File("app/src/main/res/layout/activity_main.xml")
        ).firstOrNull { it.isFile } ?: error("activity_main.xml 을 찾지 못했습니다")
        val layout = layoutFile.readText(Charsets.UTF_8)
        val statusBlock = layout.substringAfter("@+id/tvGemsStatus").substringBefore("/>")
        assertTrue("상태 알약은 wrap_content 여야 합니다", statusBlock.contains("layout_height=\"wrap_content\""))
        assertFalse("상태 알약에 maxLines 고정이 없어야 합니다", statusBlock.contains("maxLines"))
        assertTrue("상태 알약에 줄 간격이 있어야 합니다", statusBlock.contains("lineSpacingExtra"))
    }
}
