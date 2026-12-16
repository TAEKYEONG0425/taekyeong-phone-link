package com.taekyeong.phonelink

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater

/**
 * 검색 이력 세 블록 시험 (v4.8.1) — `docs/GEMS_SEARCH_LOG_KO.md` 의 실제 키 규격 그대로.
 *
 *  - `searchers.closing_scan`  : `close` 행이 **배열**이고 `[코드, 종가, 거래량, 대금, 비트, 관측, 이유]`
 *  - `search_history.session`  : `hits` 행이 `[코드, 거래소, 최초, 최근, 최초가, 관측가, 대금, 최근비트, 횟수, 누적비트]`
 *  - `system.system.live_scan` : `rows` 가 `[코드, 거래소, 체결, 가격, 대금, 비트, 관측]`, `ttl`·`authority`
 *  - `system.system.funnel`    : 전체 포착(`daily_hits`·`recent`)과 유료 분석(`dispatched`·`analysis_limit`)
 *
 * 큰 목록은 `{"encoding":"zlib+base64","bytes":N,"data":"…"}` 로 온다 — 풀지 못하면 0 이 아니라
 * **자료 확인 필요**로 남아야 한다.
 */
class GemsScanTest {

    // ---------------------------------------------------------- 도우미

    private fun pack(json: String): String {
        val raw = json.toByteArray(Charsets.UTF_8)
        val deflater = Deflater(3)
        deflater.setInput(raw)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(buffer)
            if (n <= 0) break
            out.write(buffer, 0, n)
        }
        deflater.end()
        val encoded = Base64.getEncoder().encodeToString(out.toByteArray())
        return """{"encoding":"zlib+base64","bytes":${raw.size},"data":"$encoded"}"""
    }

    private val closing = """
        {"version":1,"day":"2026-12-15","authority":"NONE",
         "names":{"005930":"삼성전자","000660":"SK하이닉스","035900":"JYP Ent.","068270":"셀트리온","247540":"에코프로비엠"},
         "close":[
           ["005930",71200,12345678,880000000000,3,"2026-12-15T15:30:00+09:00","종가 순위 통과"],
           ["000660",185000,2250000,410000000000,7,"2026-12-15T15:30:00+09:00","종가 순위 통과"],
           ["035900",56100,980000,54000000000,0,"2026-12-15T15:30:00+09:00","미포착"],
           ["068270",198500,410000,82000000000,31,"2026-12-15T15:30:00+09:00","2차 조건 미달"],
           ["247540",91000,720000,65000000000,0,"2026-12-15T15:30:00+09:00","거래대금 미달"]
         ],
         "scanned":5,"failed":1,"coverage":4,"overlap":[3,2,1,0,0],
         "shortlist":[{"code":"005930","price":71200,"amount":880000000000,"rank":1,"bits":3}]}
    """.trimIndent()

    private val session = """
        {"version":1,"day":"2026-12-15","authority":"NONE",
         "names":{"005930":"삼성전자","035900":"JYP Ent."},
         "hits":[
           ["005930","KRX","2026-12-15T09:12:00+09:00","2026-12-15T10:40:00+09:00",70500,71200,123456789,3,7,7],
           ["035900","NXT","2026-12-15T08:05:00+09:00","2026-12-15T08:40:00+09:00",55000,56100,98765432,32,3,32]
         ],
         "news":[["035900","2026-12-15T08:20:00+09:00","JYP 신규 앨범 발표","ELIGIBLE"]],
         "reviews":[
           {"symbol":"005930","day":"2026-12-15","found_at":"2026-12-15T09:12:00+09:00",
            "updated":"2026-12-15T10:41:00+09:00","state":"매수 검토","phase":"INTRADAY",
            "searchers":["1호","2호"],"price":71200,
            "models":{"GPT":{"score":80,"reason":"돌파 유지","trade_plan":{"entry":"시가 부근","target":"73,000"}},
                      "GEMINI":{"score":74,"reason":"거래대금 상위"}}},
           {"symbol":"035900","day":"2026-12-15","updated":"2026-12-15T08:41:00+09:00",
            "state":"개별 응답","phase":"close_opinion",
            "models":{"GPT":{"score":61,"reason":"뉴스 재료만 있음"}}}
         ],
         "excluded":{"000660":"거래대금 미달"}}
    """.trimIndent()

    private val live = """
        {"day":"2026-12-15","authority":"NONE","ttl":90,
         "rows":[["005930","KRX","2026-12-15T10:40:00+09:00",71200,123456789,3,"2026-12-15T10:40:05+09:00"]]}
    """.trimIndent()

    private val funnel = """
        {"closing_day":"2026-12-15","matched":4,"overlap":[3,2,1,0,0],"daily_hits":2,"recent":1,
         "errors":1,"dispatched":3,"analysis_limit":3,"status":"종가 대조 완료",
         "updated":"2026-12-15T15:40:00+09:00","rejected":[{"label":"거래대금 미달","count":1}]}
    """.trimIndent()

    // ---------------------------------------------------------- 압축

    @Test
    fun `평문 블록은 그대로 읽는다`() {
        val block = GemsScan.block("""{"day":"2026-12-15","scanned":5}""")
        assertNull(block.error)
        assertFalse(block.packed)
        assertEquals("2026-12-15", block.node!!.optString("day"))
    }

    @Test
    fun `zlib 과 base64 를 풀어 JSON 을 읽는다`() {
        val packed = pack(closing)
        assertTrue(packed.contains("zlib+base64"))
        val block = GemsScan.block(packed)
        assertNull(block.error)
        assertTrue(block.packed)
        assertEquals(5, block.node!!.optJSONArray("close").length())
        // 풀린 값이 원문과 같다
        val scan = GemsScan.closingScan(packed)
        assertTrue(scan.packed)
        assertNull(scan.error)
        assertEquals("2026-12-15", scan.day)
        assertEquals(5, scan.rows.size)
    }

    @Test
    fun `bytes 길이가 다르면 자료 확인 필요로 남는다`() {
        val good = JSONObject(pack(closing))
        good.put("bytes", 7)
        val scan = GemsScan.closingScan(good.toString())
        assertEquals(GemsScan.BLOCK_LENGTH_MISMATCH, scan.error)
        assertTrue(scan.rows.isEmpty())
        assertEquals(GemsScan.NOTE_DATA_CHECK, scan.quality)
    }

    @Test
    fun `모르는 압축과 깨진 base64 는 빈 목록이 아니라 사유로 남는다`() {
        val unknown = GemsScan.block("""{"encoding":"gzip","data":"AAAA"}""")
        assertEquals(GemsScan.BLOCK_ENCODING_UNKNOWN, unknown.error)
        val broken = GemsScan.block("""{"encoding":"zlib+base64","data":"@@@@"}""")
        assertEquals(GemsScan.BLOCK_INFLATE, broken.error)
        val notZlib = GemsScan.block("""{"encoding":"zlib+base64","data":"aGVsbG8="}""")
        assertEquals(GemsScan.BLOCK_INFLATE, notZlib.error)
        val notJson = GemsScan.block("그냥 글자")
        assertEquals(GemsScan.BLOCK_UNREADABLE, notJson.error)
        val none = GemsScan.closingScan(null)
        assertEquals(GemsScan.BLOCK_MISSING, none.error)
    }

    @Test
    fun `압축 풀린 글이 JSON 이 아니면 사유를 남긴다`() {
        val payload = Base64.getEncoder().encodeToString("not json".toByteArray())
        val block = GemsScan.block("""{"encoding":"zlib+base64","data":"$payload"}""")
        // zlib 이 아니라 JSON 파싱 전에 풀기에서 걸린다
        assertEquals(GemsScan.BLOCK_INFLATE, block.error)
    }

    // ---------------------------------------------------------- 종가 전체 결과

    @Test
    fun `종가 검색 전체 결과의 일곱 칸과 이름표를 읽는다`() {
        val scan = GemsScan.closingScan(closing)
        assertNull(scan.error)
        assertEquals("2026-12-15", scan.day)
        assertEquals("NONE", scan.authority)
        assertEquals(5, scan.rows.size)
        assertEquals("삼성전자", GemsScan.nameOf(scan.names, "005930"))
        val first = scan.rows[0]
        assertEquals("005930", first.code)
        assertEquals(71_200L, first.close)
        assertEquals(12_345_678L, first.volume)
        assertEquals(880_000_000_000L, first.amount)
        assertEquals(3, first.bits)
        assertEquals(listOf("1호", "2호"), first.units)
        assertEquals("2026-12-15T15:30:00+09:00", first.observed)
        assertEquals("종가 순위 통과", first.reason)
        assertTrue(first.captured)
        assertEquals(3, scan.rows.count { it.captured })
        assertEquals(2, scan.rows.count { !it.captured })
        assertEquals(4L, scan.coverage)
        assertEquals(1L, scan.failed)
        assertEquals(5L, scan.scanned)
        assertEquals(listOf(3L, 2L, 1L, 0L, 0L), scan.overlap)
        assertEquals("3 / 2 / 1 / 0 / 0", GemsScan.overlapText(scan.overlap))
        assertEquals("종가 대조 완료", scan.quality)
    }

    @Test
    fun `중복은 1~5호 비트 수로 세고 6호 뉴스는 따로 센다`() {
        val scan = GemsScan.closingScan(closing)
        assertEquals(2, GemsScan.overlapCount(scan.rows[0].bits))
        assertEquals(3, GemsScan.overlapCount(scan.rows[1].bits))
        assertEquals(5, GemsScan.overlapCount(scan.rows[3].bits))
        assertEquals(listOf("1호", "2호", "3호", "4호", "5호"), scan.rows[3].units)
        assertEquals(listOf("6호"), GemsScan.unitLabels(32))
        assertEquals(0, GemsScan.overlapCount(32))
        assertEquals("3호", GemsJson.unitLabel(3))
    }

    @Test
    fun `압축 후보와 유료 분석 대상을 구분한다`() {
        val scan = GemsScan.closingScan(closing)
        assertEquals(1, scan.shortlist.size)
        assertEquals("005930", scan.shortlist[0].code)
        assertEquals(1L, scan.shortlist[0].rank)
        assertEquals(setOf("005930"), scan.shortlisted)
        val onlyPaid = GemsScan.filterClosing(scan, GemsScan.Filter(shortlistOnly = true))
        assertEquals(1, onlyPaid.size)
        val onlyCaptured = GemsScan.filterClosing(scan, GemsScan.Filter(shortlistOnly = false))
        assertEquals(4, onlyCaptured.size)
    }

    @Test
    fun `검색기와 중복 수와 종목으로 조회한다`() {
        val scan = GemsScan.closingScan(closing)
        val byUnit2 = GemsScan.filterClosing(scan, GemsScan.Filter(unit = 2))
        assertEquals(listOf("005930", "000660", "068270"), byUnit2.map { it.code })
        val byUnit5 = GemsScan.filterClosing(scan, GemsScan.Filter(unit = 5))
        assertEquals(listOf("068270"), byUnit5.map { it.code })
        val overlap3 = GemsScan.filterClosing(scan, GemsScan.Filter(minUnits = 3))
        assertEquals(listOf("000660", "068270"), overlap3.map { it.code })
        val byCode = GemsScan.filterClosing(scan, GemsScan.Filter(query = "035900"))
        assertEquals(1, byCode.size)
        val byName = GemsScan.filterClosing(scan, GemsScan.Filter(query = "삼성"))
        assertEquals(listOf("005930"), byName.map { it.code })
        val none = GemsScan.filterClosing(scan, GemsScan.Filter(query = "없는종목"))
        assertTrue(none.isEmpty())
    }

    // ---------------------------------------------------------- 정렬 (v4.8.3)

    @Test
    fun `종가 검색은 검색기에 걸린 종목을 무조건 맨 위로 정렬한다`() {
        val scan = GemsScan.closingScan(closing)
        val sorted = GemsScan.sortClosing(scan)
        // 걸린 종목: 중복 5(068270) → 3(000660) → 2(005930), 미포착은 그 아래 원래 순서
        assertEquals(listOf("068270", "000660", "005930", "035900", "247540"), sorted.map { it.code })
        assertEquals(listOf(true, true, true, false, false), sorted.map { it.matched })
        // 입력 순서는 그대로였다 — 정렬이 빠지면 포착이 코드 순에 묻혔다
        assertEquals(listOf("005930", "000660", "035900", "068270", "247540"), scan.rows.map { it.code })
    }

    @Test
    fun `정렬은 중복 많은 순 다음 유료 분석 대상과 순위와 거래대금 순이다`() {
        val body = """
            {"day":"2026-12-15","names":{},"scanned":7,"failed":0,"coverage":7,"overlap":[4,1,1,0,0],
             "close":[
               ["111111",1000,10,500,1,"2026-12-15T15:30:00+09:00","미달"],
               ["222222",1000,10,100,1,"2026-12-15T15:30:00+09:00","통과"],
               ["333333",1000,10,300,1,"2026-12-15T15:30:00+09:00","미달"],
               ["444444",1000,10,999,0,"2026-12-15T15:30:00+09:00","미포착"],
               ["555555",1000,10,50,5,"2026-12-15T15:30:00+09:00","통과"],
               ["666666",1000,10,100,1,"2026-12-15T15:30:00+09:00","통과"],
               ["777777",1000,10,10,32,"2026-12-15T15:30:00+09:00","6호 뉴스"]
             ],
             "shortlist":[
               {"code":"222222","rank":10},{"code":"555555","rank":5},{"code":"666666","rank":20}
             ]}
        """.trimIndent()
        val scan = GemsScan.closingScan(body)
        val sorted = GemsScan.sortClosing(scan)
        assertEquals(
            listOf("555555", "666666", "222222", "111111", "333333", "777777", "444444"),
            sorted.map { it.code }
        )
        // 6호 비트만 있어도 검색기에 걸린 종목이다(mask != 0)
        assertTrue(sorted.first { it.code == "777777" }.matched)
        assertFalse(sorted.first { it.code == "444444" }.matched)
        // 거래대금이 없는 종목은 같은 조건에서 뒤로 간다
        val noAmount = """
            {"day":"2026-12-15","names":{},"close":[
              ["111111",1000,10,null,1,"2026-12-15T15:30:00+09:00","--"],
              ["222222",1000,10,10,1,"2026-12-15T15:30:00+09:00","--"]
            ],"shortlist":[]}
        """.trimIndent()
        assertEquals(
            listOf("222222", "111111"),
            GemsScan.sortClosing(GemsScan.closingScan(noAmount)).map { it.code }
        )
    }

    @Test
    fun `장중 누적과 실시간 포착도 중복 많은 순과 거래대금 순으로 정렬한다`() {
        val hitsBody = """
            {"day":"2026-12-15","names":{},"hits":[
              ["111111","KRX","2026-12-15T09:00:00+09:00","2026-12-15T10:00:00+09:00",1,1,900,1,1,1],
              ["222222","KRX","2026-12-15T09:00:00+09:00","2026-12-15T10:00:00+09:00",1,1,10,7,1,7],
              ["333333","KRX","2026-12-15T09:00:00+09:00","2026-12-15T10:00:00+09:00",1,1,99999,32,1,32],
              ["444444","KRX","2026-12-15T09:00:00+09:00","2026-12-15T10:00:00+09:00",1,1,50,3,1,3],
              ["555555","KRX","2026-12-15T09:00:00+09:00","2026-12-15T12:00:00+09:00",1,1,900,1,1,1]
            ]}
        """.trimIndent()
        val hits = GemsScan.sortHits(GemsScan.session(hitsBody).hits)
        assertEquals(listOf("222222", "444444", "555555", "111111", "333333"), hits.map { it.code })

        val liveBody = """
            {"day":"2026-12-15","ttl":90,"rows":[
              ["111111","KRX","2026-12-15T10:00:00+09:00",1,900,16,"2026-12-15T10:00:05+09:00"],
              ["222222","KRX","2026-12-15T10:00:00+09:00",1,10,25,"2026-12-15T10:00:05+09:00"],
              ["333333","KRX","2026-12-15T10:00:00+09:00",1,50,9,"2026-12-15T10:00:05+09:00"],
              ["444444","KRX","2026-12-15T10:00:00+09:00",1,1000,16,"2026-12-15T10:00:05+09:00"],
              ["555555","KRX","2026-12-15T10:00:00+09:00",1,900,8,"2026-12-15T12:00:00+09:00"]
            ]}
        """.trimIndent()
        val live = GemsScan.sortLive(GemsScan.liveScan(liveBody).rows)
        assertEquals(listOf("222222", "333333", "444444", "555555", "111111"), live.map { it.code })
    }

    @Test
    fun `검색 결과가 0개면 종가 대조 완료와 포착 없음을 말한다`() {
        val empty = """
            {"day":"2026-12-15","names":{},"close":[],"scanned":0,"failed":0,"coverage":0,
             "overlap":[0,0,0,0,0],"shortlist":[]}
        """.trimIndent()
        val scan = GemsScan.closingScan(empty)
        assertNull(scan.error)
        assertEquals("종가 수신 대기", scan.quality)
        val done = """
            {"day":"2026-12-15","names":{},"close":[],"scanned":3,"failed":0,"coverage":3,
             "overlap":[0,0,0,0,0],"shortlist":[]}
        """.trimIndent()
        assertEquals("대조 완료 · 포착 없음", GemsScan.closingScan(done).quality)
        val partial = """
            {"day":"2026-12-15","names":{},"close":[],"scanned":5,"failed":0,"coverage":3,
             "overlap":[1,0,0,0,0],"shortlist":[]}
        """.trimIndent()
        assertEquals("일부 종가 대조 대기", GemsScan.closingScan(partial).quality)
    }

    // ---------------------------------------------------------- 장중 누적

    @Test
    fun `장중 누적 포착의 열 칸을 읽는다`() {
        val parsed = GemsScan.session(session)
        assertNull(parsed.error)
        assertEquals("2026-12-15", parsed.day)
        assertEquals(2, parsed.hits.size)
        assertEquals(2, parsed.symbols)
        val first = parsed.hits[0]
        assertEquals("005930", first.code)
        assertEquals("KRX", first.venue)
        assertEquals("2026-12-15T09:12:00+09:00", first.first)
        assertEquals("2026-12-15T10:40:00+09:00", first.last)
        assertEquals(70_500L, first.initial)
        assertEquals(71_200L, first.price)
        assertEquals(123_456_789L, first.amount)
        assertEquals(3, first.mask)
        assertEquals(7L, first.seen)
        assertEquals(7, first.combined)
        assertEquals(listOf("1호", "2호", "3호"), first.units)
        val news = parsed.hits[1]
        assertEquals(listOf("6호"), news.units)
        assertEquals("035900", news.code)
    }

    @Test
    fun `6호 단독 뉴스와 제외 사유와 AI 판단 이력을 읽는다`() {
        val parsed = GemsScan.session(session)
        assertEquals(1, parsed.news.size)
        assertEquals("035900", parsed.news[0].code)
        assertEquals("JYP 신규 앨범 발표", parsed.news[0].title)
        assertEquals("ELIGIBLE", parsed.news[0].status)
        assertEquals(mapOf("000660" to "거래대금 미달"), parsed.excluded)
        assertEquals(2, parsed.reviews.size)
        val gpt = parsed.reviews[0].models.first { it.id == "GPT" }
        assertEquals(80L, gpt.score)
        assertEquals("돌파 유지", gpt.reason)
        assertTrue(gpt.tradePlan!!.contains("진입"))
        assertTrue(gpt.tradePlan!!.contains("목표"))
        assertEquals(listOf("1호", "2호"), parsed.reviews[0].searchers)
        assertEquals("매수 검토", parsed.reviews[0].state)
        assertFalse(parsed.reviews[0].opinionOnly)
        // close_opinion 은 그 종목 개별 응답 — 합의로 세지 않는다
        assertTrue(parsed.reviews[1].opinionOnly)
    }

    @Test
    fun `AI 판단 이력은 종목과 검색기로 조회한다`() {
        val parsed = GemsScan.session(session)
        val byUnit2 = GemsScan.filterReviews(parsed, GemsScan.Filter(unit = 2))
        assertEquals(listOf("005930"), byUnit2.map { it.symbol })
        val byName = GemsScan.filterReviews(parsed, GemsScan.Filter(query = "JYP"))
        assertEquals(listOf("035900"), byName.map { it.symbol })
        val hits = GemsScan.filterHits(parsed, GemsScan.Filter(unit = 6))
        assertEquals(listOf("035900"), hits.map { it.code })
        val none = GemsScan.filterHits(parsed, GemsScan.Filter(unit = 4))
        assertTrue(none.isEmpty())
    }

    @Test
    fun `이름표가 없는 종목은 코드를 그대로 쓴다`() {
        val parsed = GemsScan.session(session)
        assertEquals("삼성전자", GemsScan.nameOf(parsed.names, "005930"))
        assertEquals("999999", GemsScan.nameOf(parsed.names, "999999"))
    }

    // ---------------------------------------------------------- 지금 장중

    @Test
    fun `실시간 포착의 ttl 과 authority 와 일곱 칸을 읽는다`() {
        val parsed = GemsScan.liveScan(live)
        assertNull(parsed.error)
        assertEquals("2026-12-15", parsed.day)
        assertEquals("NONE", parsed.authority)
        assertEquals(90L, parsed.ttl)
        assertEquals(1, parsed.rows.size)
        val row = parsed.rows[0]
        assertEquals("005930", row.code)
        assertEquals("KRX", row.venue)
        assertEquals("2026-12-15T10:40:00+09:00", row.tradedAt)
        assertEquals(71_200L, row.price)
        assertEquals(123_456_789L, row.amount)
        assertEquals(3, row.bits)
        assertEquals(listOf("1호", "2호"), row.units)
        assertEquals("2026-12-15T10:40:05+09:00", row.observed)
    }

    // ---------------------------------------------------------- 유료 분석 구분

    @Test
    fun `funnel 은 전체 포착과 유료 분석 대상을 가른다`() {
        val parsed = GemsScan.funnel(JSONObject(funnel))
        assertNotNull(parsed)
        assertEquals("2026-12-15", parsed!!.closingDay)
        assertEquals(4L, parsed.matched)
        assertEquals(2L, parsed.dailyHits)
        assertEquals(1L, parsed.recent)
        assertEquals(1L, parsed.errors)
        assertEquals(3L, parsed.dispatched)
        assertEquals(3L, parsed.analysisLimit)
        assertEquals("종가 대조 완료", parsed.status)
        assertEquals(listOf(3L, 2L, 1L, 0L, 0L), parsed.overlap)
        assertTrue(parsed.limitReached)
        assertEquals(1, parsed.rejected.size)
        assertEquals("거래대금 미달", parsed.rejected[0].label)
        assertEquals(1L, parsed.rejected[0].count)
        // 한도 값을 못 받으면 '도달'이라고 말하지 않는다
        val noLimit = GemsScan.funnel(JSONObject("""{"daily_hits":2,"dispatched":9}"""))!!
        assertFalse(noLimit.limitReached)
        assertNull(GemsScan.funnel(JSONObject("""{"capital":1}""")))
    }

    // ---------------------------------------------------------- 상태

    @Test
    fun `이전 응답과 자료 확인 필요와 한도 도달을 구분한다`() {
        val legacy = GemsScan.notes(GemsScan.closingScan(null), GemsScan.session(null), GemsScan.liveScan(null), null)
        assertEquals(listOf("LEGACY"), legacy.map { it.code })
        assertEquals(GemsScan.NOTE_LEGACY, legacy[0].label)

        val good = GemsScan.notes(GemsScan.closingScan(closing), GemsScan.session(session), GemsScan.liveScan(live), null)
        assertTrue(good.isEmpty())

        val broken = GemsScan.notes(GemsScan.closingScan("""{"encoding":"zlib+base64","data":"@@@@"}"""), null, null, null)
        assertTrue(broken.any { it.code == "DATA_CHECK" })

        val limited = GemsScan.notes(
            GemsScan.closingScan(closing), GemsScan.session(session), GemsScan.liveScan(live),
            GemsScan.funnel(JSONObject(funnel))
        )
        assertTrue(limited.any { it.code == "LIMIT" })
    }

    // ---------------------------------------------------------- 날짜별 조회

    @Test
    fun `날짜별 이력 페이지의 머리와 항목을 읽는다`() {
        val body = """
            {"total":2,"offset":0,"group":"close","day":"2026-12-15","authority":"NONE",
             "items":[["005930",71200,12345678,880000000000,3,"2026-12-15T15:30:00+09:00","종가 순위 통과"]],
             "names":{"005930":"삼성전자"},"excluded":{},"overlap":[3,2,1,0,0],"coverage":4,"failed":1}
        """.trimIndent()
        val page = GemsScan.page(body)
        assertTrue(page.readable)
        assertEquals("2026-12-15", page.day)
        assertEquals("close", page.group)
        assertEquals(2L, page.total)
        assertEquals(0L, page.offset)
        assertEquals(1, page.size)
        assertTrue(page.hasMore())
        val rows = GemsScan.closingRows(page)
        assertEquals(1, rows.size)
        assertEquals("삼성전자", GemsScan.nameOf(page.names, rows[0].code))
        assertEquals("3 / 2 / 1 / 0 / 0", GemsScan.overlapText(page.overlap))
        assertEquals(4L, page.coverage)
        assertEquals(1L, page.failed)
    }

    @Test
    fun `그룹마다 다른 항목 모양을 읽는다`() {
        val hitsPage = GemsScan.page(
            """{"total":1,"items":[["005930","KRX","2026-12-15T09:12:00+09:00","2026-12-15T10:40:00+09:00",
                70500,71200,123456789,3,7,7]]}"""
        )
        assertEquals(1, GemsScan.hitRows(hitsPage).size)
        val newsPage = GemsScan.page("""{"total":1,"items":[["035900","2026-12-15T08:20:00+09:00","제목","ELIGIBLE"]]}""")
        assertEquals("제목", GemsScan.newsRows(newsPage)[0].title)
        val livePage = GemsScan.page("""{"total":1,"items":[["005930","KRX","2026-12-15T10:40:00+09:00",71200,123,3,"2026-12-15T10:40:05+09:00"]]}""")
        assertEquals(1, GemsScan.liveRows(livePage).size)
        val reviewPage = GemsScan.page(
            """{"total":1,"items":[{"symbol":"005930","state":"매수 검토","models":{"GEMINI":{"score":74}}}]}"""
        )
        assertEquals(74L, GemsScan.reviewRows(reviewPage)[0].models[0].score)
        val shortPage = GemsScan.page("""{"total":1,"items":[{"code":"005930","price":71200,"rank":1}]}""")
        assertEquals(1, GemsScan.shortlistRows(shortPage).size)
        val bad = GemsScan.page("<html>404</html>")
        assertEquals(GemsScan.BLOCK_UNREADABLE, bad.error)
        assertFalse(bad.readable)
    }

    @Test
    fun `날짜 목록은 형식이 맞는 날짜만 남긴다`() {
        assertEquals(
            listOf("2026-12-15", "2026-12-12"),
            GemsScan.days("""{"days":["2026-12-15","2026-12-12","오늘"],"authority":"NONE"}""")
        )
        assertTrue(GemsScan.days("""{"days":[]}""").isEmpty())
        assertTrue(GemsScan.days("nope").isEmpty())
    }

    @Test
    fun `조회 경로와 형식 검사를 지킨다`() {
        assertEquals("/api/gems/scan-log/2026-12-15/hits?offset=0&limit=100", GemsScanLog.relayPath("2026-12-15", "hits"))
        assertEquals("/api/gems/scan-log/2026-12-15?group=hits&offset=0&limit=100", GemsScanLog.relayPathQuery("2026-12-15", "hits"))
        assertEquals("/api/v1/swing/scan-log/2026-12-15/close?offset=20&limit=250", GemsScanLog.privatePath("2026-12-15", "close", 20, 250))
        assertEquals(250, GemsScanLog.limit(9999))
        assertTrue(GemsScanLog.valid("2026-12-15", "reviews"))
        assertFalse(GemsScanLog.valid("15/12/2026", "reviews"))
        assertFalse(GemsScanLog.valid("2026-12-15", "orders"))
        assertEquals(listOf("current", "hits", "close", "news", "reviews", "shortlist"), GemsScan.GROUPS)
    }

    // ---------------------------------------------------------- 중계 스냅샷 연동

    private val snapshot = """
        {"ok":true,"relayVersion":"gems-relay-3","updatedAt":"2026-12-15T07:00:00.000Z",
         "sections":{
           "system":{"system":{"pc_time":"2026-12-15T16:00:00+09:00","live_scan":$live,
                     "funnel":$funnel}},
           "searchers":{"list":[{"enabled":true,"name":"256","no":1}],"closing_scan":${pack(closing)}},
           "search_history":{"rows":[{"count":12,"day":"2026-12-15","qualified":"3","searcher":"2호","time":"15:31","kind":"CLOSING"}],
                             "session":${pack(session)}},
           "closing_candidates":{"candidates":[]},
           "intraday_candidates":{"candidates":[]}
         },"ai_scores":{"consensus":[{"symbol":"005930","members":[{"participant_id":"taekong","score":90,"verdict":"BUY"}]}]}}
    """.trimIndent()

    @Test
    fun `중계 스냅샷에서 세 블록을 함께 읽는다`() {
        val relay = GemsJson.relay(snapshot)
        assertNotNull(relay)
        val reading = GemsJson.read(relay!!)
        assertNotNull(reading.closingScan)
        assertEquals(5, reading.closingScan!!.rows.size)
        assertTrue(reading.closingScan!!.packed)
        assertEquals("삼성전자", GemsScan.nameOf(reading.closingScan!!.names, "005930"))
        assertNotNull(reading.session)
        assertEquals(2, reading.session!!.hits.size)
        assertEquals(2, reading.session!!.reviews.size)
        assertNotNull(reading.liveScan)
        assertEquals(1, reading.liveScan!!.rows.size)
        assertEquals(90L, reading.liveScan!!.ttl)
        assertNotNull(reading.funnel)
        assertTrue(reading.funnel!!.limitReached)
        assertEquals("종가 대조 완료", reading.funnel!!.status)
        // 기존 후보 섹션도 그대로다
        assertEquals(0, reading.candidates!!.items.size)
        // 이전 PC 처럼 블록이 없으면 오류가 남는다
        val old = GemsJson.read(GemsJson.relay("""{"ok":true,"sections":{"system":{"system":{}}}}""")!!)
        assertEquals(GemsScan.BLOCK_MISSING, old.closingScan!!.error)
        assertEquals(GemsScan.BLOCK_MISSING, old.session!!.error)
    }

    @Test
    fun `데스크 자료가 세 블록과 이름표를 그대로 넘긴다`() {
        val relay = GemsJson.relay(snapshot)!!
        val desk = GemsDeskData(relay)
        assertTrue(desk.relayed)
        assertEquals(5, desk.closingScan.rows.size)
        assertEquals(2, desk.session.hits.size)
        assertEquals(1, desk.liveScan.rows.size)
        assertEquals(1, desk.session.news.size)
        assertEquals("삼성전자", desk.scanNames["005930"])
        assertEquals(90L, desk.aiScore("005930")!!.members[0].score)
        assertNull(desk.aiScore("000000"))
        assertEquals(3L, desk.funnel!!.analysisLimit)
    }
}
