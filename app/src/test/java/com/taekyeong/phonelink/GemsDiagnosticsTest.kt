package com.taekyeong.phonelink

import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.util.Base64
import java.util.zip.DeflaterOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v5.0.5 — GEMS 신규 심사 진단 API(`sections.system.rule_diagnostics`, v1) 시험.
 *
 * 실제 오라클 스냅샷(2026-12-21 15:40 KST 조회)의 모양을 그대로 넣고
 *  - 전체/사전 확인/매수 본심사 집계 분리(7,579 / 7,575 / 4건, 종목 2,412개),
 *  - 018310 삼목에스폼 `R3_RULE_NEWS_STALE` `total_ms=31261.609`(31.26초) 파싱,
 *  - 자료 준비율 9종 counts·pct(QUOTE_READY=0 과 null 구분), current/40초 과거 표시,
 *  - 13종 차단 사유 묶음, 7종 이력 필터, zlib 압축 해제·8,000,000바이트 상한,
 *  - 9상태 실거래 표기·시작 중 끄기·APPROVAL_TIME 400 사유
 * 를 기기 없이 확인한다. 실제 제어 API(주문·승인·전송)는 부르지 않는다.
 */
class GemsDiagnosticsTest {

    private val pcTime = "2026-12-21T15:27:59+09:00"

    private fun row018310(): String = """
        {"at":"2026-12-21T15:16:10.673129+09:00","symbol":"018310","venue":"KRX","stage":"REVIEW",
         "strategy":"SWING","total_ms":31261.609,"queue_ms":76.912,"attempts":1,"api_count":7,
         "api_wait_ms":11155,"api_max_wait_ms":8406,"api_response_ms":3908,"history_requests":0,
         "refresh_count":0,"reason":"R3_RULE_NEWS_STALE","sent":false,"missing":[],
         "api":[
           {"tr":"ka10100","wait_ms":782,"response_ms":1328,"status":"HTTP_RESPONSE","at_ms":3332.001},
           {"tr":"ka10004","wait_ms":1078,"response_ms":94,"status":"HTTP_RESPONSE","at_ms":4508.23},
           {"tr":"kt00011","wait_ms":187,"response_ms":985,"status":"HTTP_RESPONSE","at_ms":7840.206},
           {"tr":"ka10001","wait_ms":140,"response_ms":94,"status":"HTTP_RESPONSE","at_ms":8164.689},
           {"tr":"kt00010","wait_ms":8406,"response_ms":125,"status":"HTTP_RESPONSE","at_ms":16698.515},
           {"tr":"ka10004","wait_ms":500,"response_ms":1125,"status":"HTTP_RESPONSE","at_ms":18900.332},
           {"tr":"kt00011","wait_ms":62,"response_ms":157,"status":"HTTP_RESPONSE","at_ms":19122.772}
         ],"refresh":[]}
    """.trimIndent()

    private fun recentRow(): String = """
        {"at":"2026-12-21T15:17:23.650732+09:00","symbol":"002025","venue":"KRX","stage":"PRECHECK",
         "strategy":null,"total_ms":51,"queue_ms":24.304,"attempts":0,"api_count":0,"api_wait_ms":0,
         "api_max_wait_ms":0,"api_response_ms":0,"history_requests":0,"refresh_count":0,
         "reason":"MISSING_INPUTS","sent":false,"missing":["history","prior"],"api":[],"refresh":[]}
    """.trimIndent()

    private fun systemRoot(recentCount: Int = 30, reviewCount: Int = 4, readinessNow: Boolean = false): JSONObject {
        val rd = JSONObject()
            .put("version", 1)
            .put("day", "2026-12-21")
            .put("authority", "NONE")
            .put("published_at", "2026-12-21T15:35:43.303899+09:00")
            .put("invalid_records", 0)
        val all = JSONObject(
            """
            {"count":7579,"symbols":2412,"timed":7579,"avg_ms":962.554,"p50_ms":53.277,"p95_ms":9253.244,
             "max_ms":35099.669,"over_40s":0,"api_count":508,"api_wait_ms":2942785.298,"api_max_wait_ms":23852.552,
             "history_requests":0,"history_known":6577,"refresh_count":13,"refresh_known":7579,
             "sent":0,"unknown_sent":0,"missing_symbols":2412,
             "reasons":{"MISSING_INPUTS":7046,"CONDITION_INVALID":519,"R3_RULE_NEWS_STALE":1,"QUEUE_TIMEOUT":7,
                        "SURGE_600_CONFIRMED":1,"API_TIMEOUT":2,"REVIEW_TIMEOUT":2,"RISK_REJECTED":1}}
            """.trimIndent()
        )
        val precheck = JSONObject(
            """
            {"count":7575,"symbols":2412,"timed":7575,"avg_ms":951.718,"p50_ms":53.262,"p95_ms":8550.325,
             "max_ms":35099.669,"over_40s":0,"api_count":493,"api_wait_ms":2895053.388,"api_max_wait_ms":23852.552,
             "history_requests":0,"history_known":6576,"refresh_count":13,"refresh_known":7575,
             "sent":0,"unknown_sent":0,"missing_symbols":2412,
             "reasons":{"MISSING_INPUTS":7046,"CONDITION_INVALID":518,"QUEUE_TIMEOUT":7,"API_TIMEOUT":2,"REVIEW_TIMEOUT":2}}
            """.trimIndent()
        )
        val review = JSONObject(
            """
            {"count":4,"symbols":4,"timed":4,"avg_ms":21483.367,"p50_ms":18066.157,"p95_ms":31261.609,
             "max_ms":31261.609,"over_40s":0,"api_count":15,"api_wait_ms":47731.91,"api_max_wait_ms":18499.523,
             "history_requests":0,"history_known":1,"refresh_count":0,"refresh_known":4,
             "sent":0,"unknown_sent":0,"missing_symbols":0,
             "reasons":{"R3_RULE_NEWS_STALE":1,"SURGE_600_CONFIRMED":1,"CONDITION_INVALID":1,"RISK_REJECTED":1}}
            """.trimIndent()
        )
        val krx = JSONObject(all.toString())
        val nxt = JSONObject(
            """
            {"count":0,"symbols":0,"timed":0,"avg_ms":null,"p50_ms":null,"p95_ms":null,"max_ms":null,
             "over_40s":0,"api_count":0,"api_wait_ms":0,"api_max_wait_ms":null,"history_requests":0,
             "history_known":0,"refresh_count":0,"refresh_known":0,"sent":0,"unknown_sent":0,
             "missing_symbols":0,"reasons":{}}
            """.trimIndent()
        )
        val readiness = JSONObject(
            """
            {"at":"${if (readinessNow) "2026-12-21T15:27:50+09:00" else "2026-12-21T15:17:22.204228+09:00"}",
             "market":"KRX","total":2881,"current":${readinessNow},"opening":41,"partial_or_missing":2859,
             "missing_all":2570,"recovering":6855,"requests":2,"history_requests":0,"finished":5326,
             "reviewing":0,"max_wait_ms":11718,"current_wait_ms":5125,"worker_idle_sec":5.16,
             "trade_sec":[0.2,28.2,807.2],"quote_sec":[73.2,73.2,73.2],"worker_error":"HISTORY_INSUFFICIENT",
             "account":true,"priorities":{"P0":0,"P1":1,"P2":0,"P3":0,"P4":0,"P5":1},
             "reasons":{"HISTORY_INSUFFICIENT":1,"RECEIVE_GAP":1},
             "ready":{"SWING":194,"OPEN":18},
             "counts":{"DAILY_READY":936,"WEEKLY_READY":766,"GRID_READY":588,"OPEN_VOLUME_READY":824,
                       "INTRADAY_BAR_READY":45,"BOLLINGER_READY":4,"TRADE_READY":1445,"QUOTE_READY":0,"ACCOUNT_READY":2881},
             "pct":{"DAILY_READY":32.49,"WEEKLY_READY":26.59,"GRID_READY":20.41,"OPEN_VOLUME_READY":28.6,
                    "INTRADAY_BAR_READY":1.56,"BOLLINGER_READY":0.14,"TRADE_READY":50.16,"QUOTE_READY":0,"ACCOUNT_READY":100}}
            """.trimIndent()
        )
        val recent = JSONArray()
        val r = JSONObject(recentRow())
        for (i in 0 until recentCount) recent.put(JSONObject(r.toString()))
        val reviews = JSONArray()
        val rev = JSONObject(row018310())
        for (i in 0 until reviewCount) reviews.put(JSONObject(rev.toString()))
        val history = JSONObject()
            .put("columns", JSONArray(listOf("at", "symbol", "venue", "stage", "strategy", "total_ms", "queue_ms",
                "attempts", "api_count", "api_wait_ms", "api_max_wait_ms", "api_response_ms", "history_requests",
                "refresh_count", "reason", "sent", "missing")))
            .put("total", 7579).put("included", 7579).put("truncated", false)
            .put("rows_zlib_base64", encodeHistory(historyRowsJson()))
        rd.put("summary", JSONObject().put("all", all).put("precheck", precheck).put("review", review))
            .put("venues", JSONObject().put("KRX", krx).put("NXT", nxt))
            .put("readiness", readiness)
            .put("recent", recent)
            .put("reviews", reviews)
            .put("history", history)
        return JSONObject().put("system", JSONObject().put("runner", "OFF").put("pc_time", pcTime).put("live", false))
            .put("rule_diagnostics", rd)
    }

    private fun historyRowsJson(): String {
        val cols = listOf("at", "symbol", "venue", "stage", "strategy", "total_ms", "queue_ms", "attempts",
            "api_count", "api_wait_ms", "api_max_wait_ms", "api_response_ms", "history_requests", "refresh_count",
            "reason", "sent", "missing")
        fun row(at: String, symbol: String, venue: String, stage: String, strategy: String?, total: Double,
                reason: String, sent: Boolean, missing: List<String>): JSONArray {
            val r = JSONArray()
            r.put(0, at); r.put(1, symbol); r.put(2, venue); r.put(3, stage)
            r.put(4, strategy ?: JSONObject.NULL); r.put(5, total); r.put(6, 24.0); r.put(7, if (stage == "REVIEW") 1 else 0)
            r.put(8, if (stage == "REVIEW") 7 else 0); r.put(9, if (stage == "REVIEW") 11155.0 else 0.0)
            r.put(10, 8406.0); r.put(11, if (stage == "REVIEW") 3908.0 else 0.0)
            r.put(12, 0); r.put(13, 0); r.put(14, reason); r.put(15, sent)
            r.put(16, JSONArray(missing))
            return r
        }
        val arr = JSONArray()
        arr.put(row("2026-12-21T15:16:10.673129+09:00", "018310", "KRX", "REVIEW", "SWING", 31261.609, "R3_RULE_NEWS_STALE", false, emptyList()))
        arr.put(row("2026-12-21T15:17:23.650732+09:00", "002025", "KRX", "PRECHECK", null, 51.0, "MISSING_INPUTS", false, listOf("history", "prior")))
        arr.put(row("2026-12-21T15:05:00+09:00", "099190", "NXT", "PRECHECK", "OPEN", 35099.669, "QUEUE_TIMEOUT", true, emptyList()))
        arr.put(row("2026-12-21T15:04:00+09:00", "005930", "KRX", "PRECHECK", "BAND", 900.0, "CONDITION_INVALID", false, emptyList()))
        // columns 순서 수 검증용 — 17개 칸
        check(cols.size == 17)
        return arr.toString()
    }

    private fun encodeHistory(json: String): String {
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out).use { it.write(json.toByteArray(Charsets.UTF_8)) }
        return Base64.getEncoder().encodeToString(out.toByteArray())
    }

    private val names = mapOf("018310" to "삼목에스폼", "002025" to "케이씨씨")

    private fun diagnostics(root: JSONObject = systemRoot()): GemsDiagnostics.Diagnostics =
        GemsDiagnostics.parse(root, names) ?: error("rule_diagnostics 를 읽지 못했습니다")

    // ---------------------------------------------------------- 파싱·집계

    @Test
    fun `실제 모양의 rule_diagnostics 를 읽고 전체 사전확인 본심사를 구분한다`() {
        val d = diagnostics()
        assertEquals(1, d.version)
        assertEquals("2026-12-21", d.day)
        assertEquals("NONE", d.authority)
        assertEquals(0L, d.invalidRecords)
        assertEquals(7579L, d.all!!.count)
        assertEquals(2412L, d.all!!.symbols)
        assertEquals(7575L, d.precheck!!.count)
        assertEquals(4L, d.review!!.count)
        assertEquals(4L, d.review!!.symbols)
        // 사전 확인과 본심사는 다른 값이다.
        assertTrue(d.precheck!!.count != d.review!!.count)
        // 평균·최장·P50·P95·40초 초과는 ms 그대로 둔다.
        assertEquals(962.554, d.all!!.avgMs!!, 0.0001)
        assertEquals(35099.669, d.all!!.maxMs!!, 0.0001)
        assertEquals(53.277, d.all!!.p50Ms!!, 0.0001)
        assertEquals(9253.244, d.all!!.p95Ms!!, 0.0001)
        assertEquals(0L, d.all!!.over40s)
        assertEquals(13L, d.all!!.refreshCount)
        assertEquals(2412L, d.all!!.missingSymbols)
        // 거래소별 — NXT 0건과 null(평균 없음)을 그대로 둔다.
        assertEquals(7579L, d.venues["KRX"]!!.count)
        assertEquals(0L, d.venues["NXT"]!!.count)
        assertNull(d.venues["NXT"]!!.avgMs)
        assertEquals(0L, d.venues["NXT"]!!.over40s)
    }

    @Test
    fun `018310 삼목에스폼 31_26초 R3_RULE_NEWS_STALE 차단을 그대로 읽는다`() {
        val d = diagnostics()
        val row = d.reviews.first()
        assertEquals("018310", row.symbol)
        assertEquals("삼목에스폼", row.name ?: names[row.symbol])
        assertEquals("KRX", row.venue)
        assertEquals("REVIEW", row.stage)
        assertEquals("매수 본심사", row.stageText)
        assertEquals("SWING", row.strategy)
        assertEquals("종가 스윙", row.strategyText)
        assertEquals(31261.609, row.totalMs!!, 0.0001)
        assertEquals("31.26초", row.totalText)
        assertEquals(76.912, row.queueMs!!, 0.0001)
        assertEquals(1L, row.attempts)
        assertEquals(7L, row.apiCount)
        assertEquals(11155.0, row.apiWaitMs!!, 0.0001)
        assertEquals(8406.0, row.apiMaxWaitMs!!, 0.0001)
        assertEquals(3908.0, row.apiResponseMs!!, 0.0001)
        assertEquals("R3_RULE_NEWS_STALE", row.reason)
        assertEquals("뉴스 자료 유효시간 경과", row.reasonText)
        assertEquals("뉴스 유효시간 초과", row.reasonGroup)
        assertEquals(false, row.sent)
        assertEquals("전송 안 함", GemsDiagnostics.sentLabel(row.sent))
        assertTrue(row.missing.isEmpty())
        assertEquals(7, row.api.size)
        assertEquals("ka10100", row.api[0].tr)
        assertEquals(8406.0, row.api[4].waitMs!!, 0.0001)
        assertEquals("HTTP_RESPONSE", row.api[0].status)
        assertEquals(3332.001, row.api[0].atMs!!, 0.001)
    }

    @Test
    fun `recent 는 최대 30건 reviews 는 최대 50건만 읽는다`() {
        val d = diagnostics(systemRoot(recentCount = 35, reviewCount = 55))
        assertEquals(30, d.recent.size)
        assertEquals(50, d.reviews.size)
        assertEquals("PRECHECK", d.recent[0].stage)
        assertEquals("사전 확인", d.recent[0].stageText)
        assertEquals("자료 부족 (전일 일봉, 장초 거래량)", d.recent[0].reasonText)
        assertEquals("MISSING_INPUTS", d.recent[0].reason)
        assertEquals(false, d.recent[0].sent)
        assertEquals(0L, d.recent[0].attempts)
    }

    @Test
    fun `블록이 없거나 버전이 다르면 미연동 null 로 둔다`() {
        assertNull(GemsDiagnostics.parse(JSONObject()))
        assertNull(GemsDiagnostics.parse(JSONObject().put("rule_diagnostics", JSONObject().put("version", 2))))
        assertNull(GemsDiagnostics.parse(null))
        assertNull(GemsDiagnostics.versionOf(JSONObject()))
        val v2 = JSONObject().put("rule_diagnostics", JSONObject().put("version", 2))
        assertEquals(2, GemsDiagnostics.versionOf(v2))
    }

    @Test
    fun `안쪽 system 에 있는 rule_diagnostics 도 읽는다`() {
        val inner = JSONObject().put("system", JSONObject().put("rule_diagnostics", JSONObject().put("version", 1)))
        assertNotNull(GemsDiagnostics.parse(inner))
    }

    // ---------------------------------------------------------- 준비 현황

    @Test
    fun `자료 준비율 9종 counts 와 0~100 pct 를 그대로 읽는다`() {
        val r = diagnostics().readiness!!
        assertEquals("KRX", r.market)
        assertEquals(2881L, r.total)
        assertEquals(false, r.current)
        val items = r.items()
        assertEquals(9, items.size)
        assertEquals(listOf("DAILY_READY", "WEEKLY_READY", "GRID_READY", "OPEN_VOLUME_READY", "INTRADAY_BAR_READY",
            "BOLLINGER_READY", "TRADE_READY", "QUOTE_READY", "ACCOUNT_READY"), items.map { it.key })
        assertEquals("전일 일봉", items[0].label)
        assertEquals(936L, r.countOf("DAILY_READY"))
        assertEquals(32.49, r.pctOf("DAILY_READY")!!, 0.0001)
        // QUOTE_READY = 0 은 실제 0 이고 null(미수신)이 아니다. 100 을 다시 곱하지 않는다.
        assertEquals(0L, r.countOf("QUOTE_READY"))
        assertEquals(0.0, r.pctOf("QUOTE_READY")!!, 0.0001)
        assertEquals(100.0, r.pctOf("ACCOUNT_READY")!!, 0.0001)
        assertNull(r.countOf("NO_SUCH_KEY"))
        // 작업기·대기 현황
        assertEquals(41L, r.opening)
        assertEquals(2859L, r.partialOrMissing)
        assertEquals(2570L, r.missingAll)
        assertEquals(6855L, r.recovering)
        assertEquals(2L, r.requests)
        assertEquals(5125.0, r.currentWaitMs!!, 0.0001)
        assertEquals(11718.0, r.maxWaitMs!!, 0.0001)
        assertEquals(194L, r.readySwing)
        assertEquals(18L, r.readyOpen)
        assertNull(r.readyBand)
        assertEquals(true, r.account)
        assertEquals("HISTORY_INSUFFICIENT", r.workerError)
        assertEquals(listOf(0.2, 28.2, 807.2), r.tradeSec)
        assertEquals(listOf(73.2, 73.2, 73.2), r.quoteSec)
        assertEquals(listOf("P0" to 0L, "P1" to 1L, "P2" to 0L, "P3" to 0L, "P4" to 0L, "P5" to 1L), r.priorities)
    }

    @Test
    fun `준비 현황은 current false 면 마지막 기록, 40초 이상이면 과거 자료를 표시한다`() {
        val r = diagnostics().readiness!!
        val now = LocalDateTime.of(2026, 12, 21, 15, 30, 0)
        val old = GemsDiagnostics.freshness(r, "OFF", true, now)
        assertFalse(old.isCurrent)
        assertTrue(old.tags.contains("마지막 기록"))
        assertTrue(old.tags.contains("과거 자료"))
        assertTrue(old.tags.contains("진단 시점 기준 · 실거래 비가동"))

        // 40초 미만 + ACTIVE + 최신 PC 상태 + current=true 면 현재
        val freshRoot = systemRoot(readinessNow = true)
        val fresh = GemsDiagnostics.parse(freshRoot, names)!!.readiness!!
        val freshNow = LocalDateTime.of(2026, 12, 21, 15, 27, 58)
        val cur = GemsDiagnostics.freshness(fresh, "ACTIVE", true, freshNow)
        assertTrue(cur.isCurrent)
        assertTrue(cur.tags.isEmpty())

        // current=true 여도 40초 이상 지나면 과거 자료
        val stale = GemsDiagnostics.freshness(fresh, "ACTIVE", true, LocalDateTime.of(2026, 12, 21, 15, 28, 31))
        assertFalse(stale.isCurrent)
        assertTrue(stale.tags.contains("과거 자료"))

        // current=true 여도 runner 가 ACTIVE 가 아니면 현재가 아니다 (발행 시각으로 가동 여부를 판단하지 않는다)
        val runnerOff = GemsDiagnostics.freshness(fresh, "OFF", true, freshNow)
        assertFalse(runnerOff.isCurrent)
        assertTrue(runnerOff.tags.contains("진단 시점 기준 · 실거래 비가동"))
    }

    // ---------------------------------------------------------- 차단 사유 13종

    @Test
    fun `차단 사유 13종 묶음이 전체와 본심사에서 다르게 집계된다`() {
        val d = diagnostics()
        val all = GemsDiagnostics.reasonBuckets(d.all!!.reasons.toMap())
        val review = GemsDiagnostics.reasonBuckets(d.review!!.reasons.toMap())
        assertTrue(all.size >= 13)
        assertEquals(GemsDiagnostics.REASON_CATEGORIES, all.take(13).map { it.label })
        fun count(list: List<GemsDiagnostics.ReasonBucket>, label: String) = list.first { it.label == label }.count
        assertEquals(7046L, count(all, "자료 부족"))
        assertEquals(519L, count(all, "매수 조건 미충족"))
        assertEquals(1L, count(all, "뉴스 유효시간 초과"))
        assertEquals(7L, count(all, "대기열 시간 초과"))
        assertEquals(2L, count(all, "심사시간 초과"))
        assertEquals(2L, count(all, "API 응답 지연"))
        assertEquals(1L, count(all, "600% 상승 이력 제외"))
        assertEquals(1L, count(all, "위험 심사 차단"))
        assertEquals(0L, count(all, "계좌 자료 유효시간 초과"))
        assertEquals(7579L, all.sumOf { it.count })
        // 매수 본심사는 사전 확인의 자료 부족 7046건이 없다.
        assertEquals(0L, count(review, "자료 부족"))
        assertEquals(1L, count(review, "뉴스 유효시간 초과"))
        assertEquals(1L, count(review, "매수 조건 미충족"))
        assertEquals(1L, count(review, "위험 심사 차단"))
        assertEquals(1L, count(review, "600% 상승 이력 제외"))
        assertEquals(4L, review.sumOf { it.count })
    }

    @Test
    fun `차단 사유 코드를 한국어로 옮기고 모르는 코드는 원문 그대로 둔다`() {
        assertEquals("자료 부족 (전일 일봉, 장초 거래량, 주봉 격자, 완료 5분봉)",
            GemsDiagnostics.reasonLabel("MISSING_INPUTS", listOf("history", "prior", "grid", "band")))
        assertEquals("매수 조건 미충족", GemsDiagnostics.reasonLabel("CONDITION_INVALID"))
        assertEquals("뉴스 자료 유효시간 경과", GemsDiagnostics.reasonLabel("R3_RULE_NEWS_STALE"))
        assertEquals("뉴스 위험", GemsDiagnostics.reasonLabel("R3_RULE_NEWS_RISK"))
        assertEquals("대기열 시간 초과", GemsDiagnostics.reasonLabel("QUEUE_TIMEOUT"))
        assertEquals("심사 시간 초과", GemsDiagnostics.reasonLabel("REVIEW_TIMEOUT"))
        assertEquals("신호 만료", GemsDiagnostics.reasonLabel("SIGNAL_EXPIRED"))
        assertEquals("체결 시세 유효시간 경과", GemsDiagnostics.reasonLabel("STALE_TRADE"))
        assertEquals("호가 유효시간 경과", GemsDiagnostics.reasonLabel("STALE_QUOTE"))
        assertEquals("계좌 정보 유효시간 경과", GemsDiagnostics.reasonLabel("STALE_ACCOUNT"))
        assertEquals("API 응답 지연", GemsDiagnostics.reasonLabel("API_TIMEOUT"))
        assertEquals("API 호출 제한", GemsDiagnostics.reasonLabel("API_RATE_LIMIT"))
        assertEquals("재조회 한도", GemsDiagnostics.reasonLabel("REFRESH_LIMIT"))
        assertEquals("600% 상승 이력 확인(제외)", GemsDiagnostics.reasonLabel("SURGE_600_CONFIRMED"))
        assertEquals("수정주가 이력 미확인", GemsDiagnostics.reasonLabel("ADJUSTED_HISTORY_UNVERIFIED"))
        assertEquals("위험 심사 차단", GemsDiagnostics.reasonLabel("RISK_REJECTED"))
        assertEquals("현금 부족", GemsDiagnostics.reasonLabel("INSUFFICIENT_CASH"))
        assertEquals("중복 주문", GemsDiagnostics.reasonLabel("DUPLICATE_ORDER"))
        assertEquals("주문 결과 미확인", GemsDiagnostics.reasonLabel("ORDER_STATUS_UNKNOWN"))
        assertEquals("상세 사유 미확인", GemsDiagnostics.reasonLabel("OTHER"))
        assertEquals("새 코드", GemsDiagnostics.reasonLabel("새 코드"))
        // 13종 묶음 밖의 코드는 별도 막대로 남는다.
        val buckets = GemsDiagnostics.reasonBuckets(mapOf("ORDER_STATUS_UNKNOWN" to 3L, "MY_NEW_CODE" to 2L))
        assertEquals(3L, buckets.first { it.label == "주문 결과 미확인" }.count)
        assertEquals(2L, buckets.first { it.label == "기타 · MY_NEW_CODE" }.count)
    }

    // ---------------------------------------------------------- 매수 진행 10단계

    @Test
    fun `buy_progress 가 섹션 최상위(sections_system)에 있어도 읽고 10단계·차단 사유를 표시한다`() {
        val root = JSONObject(
            """
            {"system":{"runner":"OFF","pc_time":"$pcTime","live":false},
             "buy_progress":[
               {"buy_high":14600,"buy_low":14100,"day":"2026-12-21","entry_allowed":true,"first_qty":null,
                "name":"레이크머티리얼즈","phase":"INTRADAY","price_basis":null,"qty_reason":"최근 계좌 대조 필요",
                "qty_status":"UNKNOWN","reference_price":null,"review_id":"b9d7f4f681f8e88048b87471f6198989e60117999381b5814ce476d283e24752",
                "score":74.5,"scores":{"GEMINI":78,"GPT":71,"taekong":null},"state":"매수 검토",
                "status":"진입 허용 · 현재가 대기","symbol":"281740","total_qty":null}
             ],
             "buy_progress_at":"2026-12-21T15:27:37.931438+09:00"}
            """.trimIndent()
        )
        val feed = GemsOps.progress(root, root.optJSONObject("system"))
        assertTrue(feed.received)
        assertEquals(1, feed.rows!!.size)
        val p = feed.rows!![0]
        assertEquals("레이크머티리얼즈", p.name)
        assertEquals("281740", p.review.symbol)
        assertEquals("진입 허용 · 현재가 대기", p.status)
        assertEquals("2026-12-21T15:27:37.931438+09:00", feed.at)
        assertNull(p.blockLabel)
        assertTrue(p.stages.isEmpty())
    }

    @Test
    fun `buy_progress 의 차단 코드·소요시간·10단계 진행을 파싱한다`() {
        val root = JSONObject(
            """
            {"system":{"runner":"ACTIVE","pc_time":"$pcTime","live":true},
             "buy_progress_at":"2026-12-21T15:27:37+09:00",
             "buy_progress":[
               {"symbol":"018310","name":"삼목에스폼","phase":"INTRADAY","day":"2026-12-21",
                "state":"차단","status":"뉴스 유효시간 초과","entry_allowed":false,
                "block_reason":"R3_RULE_NEWS_STALE","elapsed_ms":31261.609,
                "last_passed_stage":"자료 준비","blocked_stage":"뉴스·공시 확인"},
               {"symbol":"005930","name":"삼성전자","phase":"PRE","day":"2026-12-21",
                "state":"매수 검토","status":"진행 중","entry_allowed":true,
                "stages":[
                  {"label":"종목 포착","status":"DONE","elapsed_ms":100},
                  {"label":"매수 조건 확인","status":"DONE","elapsed_ms":250},
                  {"label":"자료 준비","status":"BLOCKED","elapsed_ms":1500,"detail":"전일 일봉 부족"}
                ]}
             ]}
            """.trimIndent()
        )
        val feed = GemsOps.progress(root, root.optJSONObject("system"))
        assertEquals(2, feed.rows!!.size)
        val blocked = feed.rows!![0]
        assertEquals("R3_RULE_NEWS_STALE", blocked.blockCode)
        assertEquals("뉴스 정보 유효시간 초과 (R3_RULE_NEWS_STALE)", blocked.blockLabel)
        assertEquals("31.26초", blocked.elapsedText)
        assertEquals("자료 준비", blocked.lastPassedStage)
        assertEquals("뉴스·공시 확인", blocked.blockedStage)
        assertEquals(10, blocked.stages.size)
        assertEquals(GemsOps.StageStatus.DONE, blocked.stages[0].status)      // 종목 포착
        assertEquals(GemsOps.StageStatus.DONE, blocked.stages[1].status)      // 매수 조건 확인
        assertEquals(GemsOps.StageStatus.DONE, blocked.stages[2].status)      // 자료 준비
        assertEquals(GemsOps.StageStatus.BLOCKED, blocked.stages[3].status)   // 뉴스·공시 확인
        assertEquals(GemsOps.StageStatus.UNKNOWN, blocked.stages[4].status)

        val withStages = feed.rows!![1]
        assertEquals(10, withStages.stages.size)
        assertEquals(GemsOps.StageStatus.DONE, withStages.stages[0].status)
        assertEquals(100L, withStages.stages[0].elapsedMs)
        assertEquals(GemsOps.StageStatus.DONE, withStages.stages[1].status)
        assertEquals(GemsOps.StageStatus.BLOCKED, withStages.stages[2].status)
        assertEquals(1500L, withStages.stages[2].elapsedMs)
        assertEquals("전일 일봉 부족", withStages.stages[2].detail)
        assertEquals(GemsOps.StageStatus.UNKNOWN, withStages.stages[3].status)
    }

    @Test
    fun `10단계 이름과 12종 매수 차단 사유를 번호·코드로 찾는다`() {
        assertEquals(10, GemsOps.BUY_STAGES.size)
        assertEquals("종목 포착", GemsOps.BUY_STAGES.first())
        assertEquals("체결", GemsOps.BUY_STAGES.last())
        assertEquals(0, GemsOps.stageIndexOf("1"))
        assertEquals(9, GemsOps.stageIndexOf("10단계"))
        assertEquals(3, GemsOps.stageIndexOf("뉴스·공시 확인"))
        assertEquals(6, GemsOps.stageIndexOf("PRE_ORDER"))
        assertNull(GemsOps.stageIndexOf("모르는 단계"))
        assertEquals("뉴스 정보 유효시간 초과 (R3_RULE_NEWS_STALE)", GemsOps.blockReasonKo("R3_RULE_NEWS_STALE"))
        assertEquals("전일 일봉 자료 부족", GemsOps.blockReasonKo("R3_RULE_DAILY_MISSING"))
        assertEquals("장초 거래량 자료 부족", GemsOps.blockReasonKo("OPEN_VOLUME_MISSING"))
        assertEquals("완료 5분봉 자료 부족", GemsOps.blockReasonKo("INTRADAY_BAR_MISSING"))
        assertEquals("주봉 격자 자료 부족", GemsOps.blockReasonKo("WEEKLY_GRID_MISSING"))
        assertEquals("시세 유효시간 초과", GemsOps.blockReasonKo("STALE_QUOTE"))
        assertEquals("계좌 정보 확인 지연", GemsOps.blockReasonKo("STALE_ACCOUNT_STATE"))
        assertEquals("주문 전송 권한 대기", GemsOps.blockReasonKo("ORDER_PERMISSION_PENDING"))
        assertEquals("주문 가능 금액 부족", GemsOps.blockReasonKo("INSUFFICIENT_CASH"))
        assertEquals("중복 주문 방지", GemsOps.blockReasonKo("DUPLICATE_BLOCKED"))
        assertEquals("시장 운영시간 외", GemsOps.blockReasonKo("OUTSIDE_TRADING_HOURS"))
        assertEquals("매수 조건 미충족", GemsOps.blockReasonKo("CONDITION_INVALID"))
        assertEquals("알수없는코드", GemsOps.blockReasonKo("알수없는코드"))
    }

    // ---------------------------------------------------------- 전체 이력·zlib·필터

    @Test
    fun `zlib 압축 이력을 풀어 columns 순서로 매핑한다`() {
        val history = diagnostics().history!!
        assertEquals(7579L, history.total)
        assertEquals(7579L, history.included)
        assertEquals(false, history.truncated)
        assertEquals(17, history.columns.size)
        val decoded = GemsDiagnostics.decodeHistory(history, names)
        assertTrue(decoded.ok)
        assertNull(decoded.error)
        val rows = decoded.rows
        assertEquals(4, rows.size)
        val first = rows.first { it.symbol == "018310" }
        assertEquals("018310", first.symbol)
        assertEquals("삼목에스폼", first.name)
        assertEquals("KRX", first.venue)
        assertEquals("REVIEW", first.stage)
        assertEquals("SWING", first.strategy)
        assertEquals(31261.609, first.totalMs!!, 0.0001)
        assertEquals("R3_RULE_NEWS_STALE", first.reason)
        assertEquals(false, first.sent)
        assertEquals(true, first.fromHistory)
        assertTrue(first.api.isEmpty())
        val second = rows.first { it.symbol == "002025" }
        assertEquals("케이씨씨", second.name)
        assertEquals("PRECHECK", second.stage)
        assertNull(second.strategy)
        assertEquals(listOf("history", "prior"), second.missing)
    }

    @Test
    fun `압축 해제 크기 상한 8,000,000바이트를 넘으면 멈춘다`() {
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out).use { it.write(ByteArray(2048) { 'a'.code.toByte() }) }
        val b64 = Base64.getEncoder().encodeToString(out.toByteArray())
        assertEquals(2048, GemsDiagnostics.inflateBase64Zlib(b64).length)
        var error: Throwable? = null
        try {
            GemsDiagnostics.inflateBase64Zlib(b64, maxBytes = 100)
        } catch (t: Throwable) {
            error = t
        }
        assertNotNull("상한을 넘으면 예외로 멈춰야 합니다", error)
        assertTrue(error!!.message!!.contains("상한"))
        // 잘못된 Base64 도 예외로 알려 준다.
        val bad = runCatching { GemsDiagnostics.inflateBase64Zlib("!!!not-base64!!!") }
        assertTrue(bad.isFailure)
    }

    @Test
    fun `압축 이력이 없거나 깨져도 예외를 밖으로 던지지 않고 사유를 돌려준다`() {
        val none = GemsDiagnostics.decodeHistory(null)
        assertFalse(none.ok)
        assertTrue(none.empty)
        val empty = GemsDiagnostics.decodeHistory(GemsDiagnostics.History(listOf("at"), 0, 0, false, null))
        assertTrue(empty.ok)
        assertTrue(empty.empty)
        val broken = GemsDiagnostics.decodeHistory(GemsDiagnostics.History(listOf("at"), 1, 1, false, "%%%"))
        assertFalse(broken.ok)
        assertNotNull(broken.error)
    }

    @Test
    fun `전체 이력 7종 필터 — 거래소 전략 단계 검색 사유 전송여부 정렬`() {
        val rows = GemsDiagnostics.decodeHistory(diagnostics().history, names).rows
        fun syms(f: GemsDiagnostics.HistoryFilter) = GemsDiagnostics.filterHistory(rows, f).map { it.symbol }
        // 기본은 최신순(at 내림차순) — 002025(15:17) → 018310(15:16) → 099190(15:05) → 005930(15:04)
        assertEquals(listOf("002025", "018310", "099190", "005930"), syms(GemsDiagnostics.HistoryFilter()))
        // 1 거래소
        assertEquals(listOf("099190"), syms(GemsDiagnostics.HistoryFilter(venue = "NXT")))
        assertEquals(3, syms(GemsDiagnostics.HistoryFilter(venue = "KRX")).size)
        // 2 전략
        assertEquals(listOf("018310"), syms(GemsDiagnostics.HistoryFilter(strategy = "SWING")))
        assertEquals(listOf("099190"), syms(GemsDiagnostics.HistoryFilter(strategy = "OPEN")))
        assertEquals(listOf("005930"), syms(GemsDiagnostics.HistoryFilter(strategy = "BAND")))
        // 3 단계
        assertEquals(listOf("018310"), syms(GemsDiagnostics.HistoryFilter(stage = "REVIEW")))
        assertEquals(3, syms(GemsDiagnostics.HistoryFilter(stage = "PRECHECK")).size)
        // 4 종목명·코드 검색
        assertEquals(listOf("018310"), syms(GemsDiagnostics.HistoryFilter(query = "삼목", names = names)))
        assertEquals(listOf("002025"), syms(GemsDiagnostics.HistoryFilter(query = "002025")))
        // 5 차단 사유 (코드·묶음 이름 둘 다)
        assertEquals(listOf("018310"), syms(GemsDiagnostics.HistoryFilter(reason = "R3_RULE_NEWS_STALE")))
        assertEquals(listOf("018310"), syms(GemsDiagnostics.HistoryFilter(reason = "뉴스 유효시간 초과")))
        assertEquals(listOf("099190"), syms(GemsDiagnostics.HistoryFilter(reason = "대기열 시간 초과")))
        // 6 심사시간 긴 순서
        assertEquals(listOf("099190", "018310", "005930", "002025"),
            syms(GemsDiagnostics.HistoryFilter(sortByDurationDesc = true)))
        // 7 실제 전송 여부
        assertEquals(listOf("099190"), syms(GemsDiagnostics.HistoryFilter(sent = "SENT")))
        assertEquals(3, syms(GemsDiagnostics.HistoryFilter(sent = "NOT_SENT")).size)
        assertEquals(0, syms(GemsDiagnostics.HistoryFilter(sent = "UNKNOWN")).size)
        // 함께 적용
        assertEquals(listOf("018310"), syms(GemsDiagnostics.HistoryFilter(
            venue = "KRX", stage = "REVIEW", reason = "뉴스 유효시간 초과", query = "018310", sent = "NOT_SENT", names = names)))
        val stats = GemsDiagnostics.rowStats(rows)
        assertEquals((31261.609 + 51.0 + 35099.669 + 900.0) / 4.0, stats.first!!, 0.0001)
        assertEquals(35099.669, stats.second!!, 0.0001)
    }

    // ---------------------------------------------------------- 9상태·제어

    private fun link(ok: Boolean = true): GemsLink.Info = GemsLink.Info(
        oracle = GemsLink.oracle(ok, if (ok) null else "중계 서버에 닿지 않습니다", "2026-12-21T06:30:00Z", "2026-12-21T06:29:00Z"),
        data = GemsLink.Endpoint(if (ok) GemsLink.Conn.CONNECTED else GemsLink.Conn.DISCONNECTED),
        gateway = GemsLink.Endpoint(GemsLink.Conn.CONNECTED),
        auth = GemsLink.Auth.READY
    )

    @Test
    fun `실거래 9상태를 이모지와 함께 구분한다`() {
        fun st(runner: String = "OFF", live: Any = false, stage: String = "", blockers: String = "",
               next: String? = null, pending: Boolean = false, emergency: Boolean = false,
               newEntryBlocked: Any? = null, pc: String = pcTime): JSONObject = JSONObject().apply {
            put("runner", runner); put("live", live); put("stage", stage); put("blockers", blockers)
            put("start_pending", pending); put("emergency_stop", emergency)
            put("next_start_at", next ?: JSONObject.NULL); put("pc_time", pc)
            if (newEntryBlocked != null) put("new_entry_blocked", newEntryBlocked)
        }
        fun label(json: JSONObject, l: GemsLink.Info = link()): String {
            val run = GemsRun.from(json, true)
            return GemsStatus.stateLabel(run, json, l)
        }
        // 1 OFF·예약 없음
        assertEquals("⚪ 실거래 꺼짐", label(st()))
        // 2 OFF + 미래 next_start_at
        assertEquals("🟡 자동 시작 예약 대기", label(st(next = "2026-12-21T20:00:00+09:00")))
        assertEquals("12월 21일 월요일 20시 자동 시작 예약 대기",
            GemsStatus.reservedLabel(st(next = "2026-12-21T20:00:00+09:00")))
        // 3 start_pending 또는 STARTING
        assertEquals("🟠 시작 조건 확인 중", label(st(pending = true)))
        assertEquals("🟠 시작 조건 확인 중", label(st(runner = "STARTING", live = JSONObject.NULL)))
        // 4 ACTIVE
        assertEquals("🟢 실거래 가동 중", label(st(runner = "ACTIVE", live = true)))
        // 5 ACTIVE + 신규 진입 제한
        assertEquals("🟡 가동 중·신규 매수 제한 · 계좌 대조 필요",
            label(st(runner = "ACTIVE", live = true, blockers = "계좌 대조 필요")))
        assertEquals("🟡 가동 중·신규 매수 제한", label(st(runner = "ACTIVE", live = true, newEntryBlocked = true)))
        assertEquals("🟢 실거래 가동 중", label(st(runner = "ACTIVE", live = true, newEntryBlocked = false)))
        // 6 STOPPING
        assertEquals("🟠 종료 처리 중", label(st(runner = "STOPPING", live = JSONObject.NULL)))
        // 7 FULL_STOP
        assertEquals("🔴 긴급정지", label(st(runner = "FULL_STOP", emergency = true)))
        // 8 UNKNOWN — 연결이 끊겨 상태를 모를 때
        val down = link(ok = false)
        assertTrue(GemsStatus.stateLabel(GemsRun.UNKNOWN, down).startsWith("🔴 실행 상태 확인 불가"))
        assertTrue(GemsStatus.stateLabel(GemsRun.UNKNOWN, st(), down).contains("오라클 연결 끊김"))
        // 9 실제 시작 실패 — 구체 원인을 붙인다
        val failed = st(runner = "OFF", stage = "시작 중단 · 설정 복구")
        assertEquals("🔴 시작 실패 · 시작 중단 · 설정 복구", label(failed))
    }

    @Test
    fun `시작 조건 확인 중에도 끄기는 가능하고 켜기는 비활성으로 둔다`() {
        val ok = link()
        assertEquals(GemsControl.Action.STOP, GemsStatus.action(GemsRun.STARTING, ok))
        assertEquals(GemsControl.Action.START, GemsStatus.action(GemsRun.OFF, ok))
        assertEquals(GemsControl.Action.STOP, GemsStatus.action(GemsRun.ACTIVE, ok))
        val avail = GemsStatus.controlAvailability(GemsRun.STARTING, ok)
        assertTrue(avail.contains("끄기"))
        assertTrue(avail.contains("중복"))
        assertTrue(GemsStatus.liveHint(GemsRun.STARTING, null, ok).contains("끄기 가능"))
    }

    @Test
    fun `APPROVAL_TIME 400 거절은 code 와 reason 을 함께 보여 준다`() {
        val msg = GemsControl.errorMessage(400, "APPROVAL_TIME", "운영 승인 기간 전입니다")
        assertTrue(msg.contains("APPROVAL_TIME"))
        assertTrue(msg.contains("즉시 시작"))
        assertTrue(msg.contains("운영 승인 기간 전입니다"))
        val json = JSONObject().put("ok", false).put("code", "APPROVAL_TIME")
            .put("reason", "승인 기간 시작 전").put("error", "raw detail")
        val out = GemsControl.decode(GemsControl.Action.START, 400, json)
        assertFalse(out.ok)
        assertEquals("APPROVAL_TIME", out.serverCode)
        assertTrue(out.message.contains("APPROVAL_TIME"))
        assertTrue(out.message.contains("승인 기간 시작 전"))
    }

    // ---------------------------------------------------------- 부분 전송 병합

    @Test
    fun `부분 전송에서 rule_diagnostics 와 buy_progress 를 지우지 않는다`() {
        val prior = GemsJson.relay(
            """{"ok":true,"sections":{"system":{"system":{"runner":"OFF"},"buy_progress":[{"symbol":"281740"}],"buy_progress_at":"2026-12-21T15:27:37+09:00","rule_diagnostics":{"version":1,"day":"2026-12-21"}}}}"""
        )!!
        val next = GemsJson.relay(
            """{"ok":true,"sections":{"system":{"system":{"runner":"ACTIVE","live":true}}}}"""
        )!!
        val merged = GemsMerge.relay(prior, next)
        val root = JSONObject(merged.section("system")!!)
        assertTrue(root.has("rule_diagnostics"))
        assertEquals(1, root.getJSONObject("rule_diagnostics").getInt("version"))
        assertTrue(root.has("buy_progress"))
        assertEquals(1, root.getJSONArray("buy_progress").length())
        assertTrue(merged.carriedFields.contains("system.rule_diagnostics"))
    }

    @Test
    fun `오래된 수신 스냅샷에서도 legacy 준비 현황은 funnel 값만 채우고 나머지는 null 로 둔다`() {
        val root = JSONObject(
            """{"system":{"runner":"OFF","pc_time":"$pcTime","funnel":{"scanned":2881,"orders":0,"fills":0}},"capital":{}}"""
        )
        val inner = root.optJSONObject("system")
        val account = JSONObject("""{"account":{"reconciled":null},"orders":[],"fills":[],"positions":[]}""")
        val funnel = GemsOps.funnel(inner)
        val r = GemsOps.readiness(root, inner, account, funnel)
        assertFalse(r.linked)
        assertEquals(2881L, r.totalSymbols)
        assertEquals(0L, r.ordersSent)
        assertEquals(0L, r.fills)
        assertNull(r.accountReady)
        assertNull(r.dailyReady)
        assertNull(r.recoverPending)
        assertNull(r.reviewAvgMs)
        assertEquals(null, r.rawStates["DAILY_READY"])
    }
}
