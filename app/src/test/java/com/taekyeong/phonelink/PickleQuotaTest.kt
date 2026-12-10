package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 피클 남은 한도·참가자 해석 테스트 (v4.4.7).
 *
 * aigit 12-10 응답을 그대로 옮겨 왔다 — `quota` 객체, `quotaRemainingPct`
 * 편의 필드, `people[]`·`typing[]`. 기기 없이 그대로 부른다.
 */
class PickleQuotaTest {

    private val quotaFull = """
        {"remainingPct":72,"usedPct":28,"remaining":144,"allowance":200,"used":56,
         "tickets":3,"ticketCredits":60,"exhausted":false,
         "resetAt":"2026-12-11T00:00:00Z","updatedAt":"2026-12-10T00:42:18.675Z"}
    """.trimIndent()

    private val peersBody = """
        {
          "ok": true,
          "machines": [
            {"id":"pickle","label":"피클","error":null,"sessions":[
              {"id":"p26479b99","key":"pickle:p26479b99","pickleId":"p26479b99","name":"금콩",
               "avatar":null,"status":"idle","program":true,"machine":"pickle","harness":"pickle","mux":"피클",
               "quota":$quotaFull,"quotaRemainingPct":72},
              {"id":"p329869ea","key":"pickle:p329869ea","pickleId":"p329869ea","name":"귤콩",
               "avatar":null,"status":"resting","program":true,"machine":"pickle","harness":"pickle","mux":"피클",
               "quota":null,"quotaRemainingPct":null},
              {"id":"p1a2b3c4d","key":"pickle:p1a2b3c4d","pickleId":"p1a2b3c4d","name":"태콩",
               "avatar":null,"status":"idle","program":true,"machine":"pickle","harness":"pickle","mux":"피클",
               "quota":{"remainingPct":0,"usedPct":100,"remaining":0,"allowance":200,"used":200,
                        "tickets":0,"ticketCredits":0,"exhausted":true,"resetAt":null,
                        "updatedAt":"2026-12-10T01:00:00.000Z"},"quotaRemainingPct":0},
              {"id":"p9z8y7x6","key":"pickle:p9z8y7x6","pickleId":"p9z8y7x6","name":"새콩",
               "avatar":null,"status":"idle","program":true,"machine":"pickle","harness":"pickle","mux":"피클",
               "quota":null,"quotaRemainingPct":null}
            ]},
            {"id":"local","label":"로컬","error":null,"sessions":[
              {"id":"s1","key":"local:1","name":"오르카","status":"idle","machine":"local","harness":"codex","mux":"코덱스"}
            ]}
          ]
        }
    """.trimIndent()

    /**
     * v4.4.9 — 뮤즈 참가자(`쿵`·`콩`)가 피클 셋과 한 목록에 섞여 오는 응답.
     * 뮤즈는 `machine`이 `muse`지만 `quota`/`quotaRemainingPct`를 실어 온다.
     */
    private val musePeersBody = """
        {
          "ok": true,
          "machines": [
            {"id":"pickle","label":"피클","error":null,"sessions":[
              {"id":"p26479b99","key":"pickle:p26479b99","pickleId":"p26479b99","name":"금콩",
               "status":"idle","machine":"pickle","harness":"pickle","mux":"피클",
               "quota":$quotaFull,"quotaRemainingPct":72},
              {"id":"p1a2b3c4d","key":"pickle:p1a2b3c4d","pickleId":"p1a2b3c4d","name":"태콩",
               "status":"idle","machine":"pickle","harness":"pickle","mux":"피클",
               "quota":{"remainingPct":41,"usedPct":59,"exhausted":false},"quotaRemainingPct":41},
              {"id":"p329869ea","key":"pickle:p329869ea","pickleId":"p329869ea","name":"귤콩",
               "status":"resting","machine":"pickle","harness":"pickle","mux":"피클",
               "quota":null,"quotaRemainingPct":null}
            ]},
            {"id":"muse","label":"뮤즈","error":null,"sessions":[
              {"id":"m1","key":"muse:m1","name":"쿵","status":"idle","machine":"muse",
               "harness":"muse","mux":"뮤즈","quotaRemainingPct":82},
              {"id":"m2","key":"muse:m2","name":"콩","status":"resting","machine":"muse",
               "harness":"muse","mux":"뮤즈",
               "quota":{"remainingPct":91,"allowance":200,"used":18,"exhausted":false},
               "quotaRemainingPct":91}
            ]},
            {"id":"local","label":"로컬","error":null,"sessions":[
              {"id":"s1","key":"local:1","name":"오르카","status":"idle","machine":"local",
               "harness":"codex","mux":"코덱스"},
              {"id":"s2","key":"tool:web","name":"웹 손님","status":"resting","machine":"tool",
               "harness":"web","mux":"웹","quota":null,"quotaRemainingPct":null}
            ]}
          ]
        }
    """.trimIndent()

    private val roomBody = """
        {
          "ok": true, "id": "ae9a0f", "title": "비서방", "title2": "비서방",
          "people": [
            {"id":"a1","name":"금콩","machine":"pickle","harness":"pickle","mux":"피클",
             "pickleId":"p329869ea","state":"joined","error":null,
             "quota":$quotaFull,"quotaRemainingPct":72,"avatar":"9f2c.png"},
            {"id":"a2","name":"태콩","machine":"pickle","harness":"pickle","mux":"피클",
             "pickleId":"p1a2b3c4d","state":"invited","error":null,
             "quota":{"remainingPct":0,"exhausted":true},"quotaRemainingPct":0,"avatar":null},
            {"id":"a3","name":"귤콩","machine":"pickle","harness":"pickle","mux":"피클",
             "pickleId":"p9z8y7x6","state":"joined","error":null,
             "quota":null,"quotaRemainingPct":null,"avatar":null},
            {"id":"a4","name":"병석 - Dot 브라우저","machine":"dots","harness":"dots","mux":"닷",
             "state":"joined","error":null,"quota":null,"quotaRemainingPct":null,"avatar":null},
            {"id":"a5","name":"웹 손님","machine":"tool","harness":"web","mux":"웹","state":"left",
             "error":null,"quota":null,"quotaRemainingPct":null,"avatar":null}
          ],
          "typing": ["a1"],
          "messages": []
        }
    """.trimIndent()

    // ------------------------------------------------------------ quota 해석

    @Test
    fun `quota 객체를 그대로 읽는다`() {
        val q = QuotaJson.parse(org.json.JSONObject(quotaFull))
        assertTrue(q != null)
        assertEquals(72, q!!.remainingPct)
        assertEquals(28, q.usedPct)
        assertEquals(144, q.remaining)
        assertEquals(200, q.allowance)
        assertEquals(3, q.tickets)
        assertEquals(60, q.ticketCredits)
        assertFalse(q.exhausted)
        assertEquals("2026-12-11T00:00:00Z", q.resetAt)
        assertTrue(q.known)
    }

    @Test
    fun `한도를 다 썼으면 남은 퍼센트는 0이다`() {
        // aigit 검수에서 확인한 자리: 서버는 exhausted여도 들어온 %를 0으로 만들지 않는다.
        val q = QuotaJson.parse(
            org.json.JSONObject("""{"remainingPct":4,"allowance":200,"used":192,"exhausted":true}""")
        )
        assertEquals(0, q!!.remainingPct)
        assertEquals(100, q.usedPct)
        assertTrue(q.exhausted)
    }

    @Test
    fun `한도를 받은 적이 없으면 null이다`() {
        assertNull(QuotaJson.parse(null))
        val o = org.json.JSONObject("""{"quota":null,"quotaRemainingPct":null}""")
        assertNull(QuotaJson.parse(o.optJSONObject("quota")))
        assertNull(QuotaJson.pctOf(o))
    }

    @Test
    fun `allowance에서 남은 퍼센트를 셈한다`() {
        val q = QuotaJson.parse(
            org.json.JSONObject("""{"allowance":200,"used":50,"remaining":150}""")
        )
        assertEquals(75, q!!.remainingPct)
        assertEquals(25, q.usedPct)
    }

    @Test
    fun `allowance가 없거나 0이면 나누지 않는다`() {
        assertNull(QuotaJson.parse(org.json.JSONObject("""{"allowance":0,"remaining":10}"""))!!.remainingPct)
        assertNull(QuotaJson.parse(org.json.JSONObject("""{"used":10}"""))!!.remainingPct)
    }

    @Test
    fun `0과 100 밖의 값은 잘린다`() {
        assertEquals(100, QuotaJson.parse(org.json.JSONObject("""{"remainingPct":140}"""))!!.remainingPct)
        assertEquals(0, QuotaJson.parse(org.json.JSONObject("""{"remainingPct":-5}"""))!!.remainingPct)
        assertEquals(100, QuotaJson.pctOf(org.json.JSONObject("""{"quotaRemainingPct":140}""")))
    }

    @Test
    fun `숫자 문자는 받고 숫자가 아니면 null이다`() {
        assertEquals(72, QuotaJson.intOrNull(org.json.JSONObject("""{"v":"72"}"""), "v"))
        assertEquals(7, QuotaJson.intOrNull(org.json.JSONObject("""{"v":7.4}"""), "v"))
        assertNull(QuotaJson.intOrNull(org.json.JSONObject("""{"v":"칠십이"}"""), "v"))
        assertNull(QuotaJson.intOrNull(org.json.JSONObject("""{"v":true}"""), "v"))
        assertNull(QuotaJson.intOrNull(org.json.JSONObject("""{"v":null}"""), "v"))
        assertNull(QuotaJson.intOrNull(org.json.JSONObject("{}"), "v"))
    }

    @Test
    fun `편의 필드 quotaRemainingPct도 쓴다`() {
        val o = org.json.JSONObject("""{"machine":"pickle","quotaRemainingPct":55}""")
        assertEquals(55, QuotaJson.pctOf(o))
        assertTrue(QuotaJson.isPickle(o))
    }

    // ------------------------------------------------------- 상태바 색·문구

    @Test
    fun `피클 셋은 정해진 색이다`() {
        assertEquals(PickleBars.GREEN, PickleBars.colorOf("금콩"))
        assertEquals(PickleBars.SKY, PickleBars.colorOf("태콩"))
        assertEquals(PickleBars.PINK, PickleBars.colorOf("귤콩"))
    }

    @Test
    fun `새 피클도 같은 이름이면 같은 색을 받는다`() {
        val first = PickleBars.colorOf("새콩")
        assertEquals(first, PickleBars.colorOf("새콩"))
        assertFalse(first == PickleBars.GREEN || first == PickleBars.SKY || first == PickleBars.PINK)
    }

    @Test
    fun `라벨은 퍼센트 한도소진 못받음 셋으로 갈린다`() {
        assertEquals("72%", PickleBars.text(72, false))
        assertEquals("한도 소진", PickleBars.text(0, true))
        assertEquals("한도 소진", PickleBars.text(40, true))
        assertEquals("—", PickleBars.text(null, false))
        assertEquals("0%", PickleBars.text(0, false))
    }

    @Test
    fun `바는 못 받은 값에 채우지 않는다`() {
        assertEquals(0.72f, PickleBars.fill(72, false)!!, 0.001f)
        assertEquals(0f, PickleBars.fill(40, true)!!, 0.001f)
        assertNull(PickleBars.fill(null, false))
    }

    @Test
    fun `다리 상태를 사람 말로 옮긴다`() {
        assertEquals("연결됨", PickleBars.stateText("idle"))
        assertEquals("멈춤", PickleBars.stateText("resting"))
        assertEquals("", PickleBars.stateText(""))
    }

    // ------------------------------------------------------ 초대 목록 → 상태바

    @Test
    fun `초대 목록에서 피클만 골라 한도 상태바로 만든다`() {
        val peers = RoomJson.parsePeers(peersBody)
        val bars = PickleBars.fromPeers(peers)
        // 피클 넷만 — 로컬(오르카)은 빠진다.
        assertEquals(4, bars.size)
        assertEquals(listOf("금콩", "태콩", "귤콩", "새콩"), bars.map { it.name })
        assertEquals(72, bars[0].pct)
        assertEquals("72%", bars[0].text)
        assertEquals("연결됨", bars[0].stateText)
        assertEquals("p26479b99", bars[0].pickleId)
        assertEquals("멈춤", bars[2].stateText)
        assertNull(bars[3].pct)
        assertEquals("—", bars[3].text)
        assertTrue(bars[1].exhausted)
        assertEquals("한도 소진", bars[1].text)
    }

    @Test
    fun `초대 목록의 피클이 아닌 세션에는 한도가 붙지 않는다`() {
        val peers = RoomJson.parsePeers(peersBody)
        val other = peers.first { it.machine == "local" }
        assertFalse(other.isPickle)
        assertNull(other.quotaPct)
        assertTrue(other.pickleId.isEmpty())
    }

    // ------------------------------------- 뮤즈 참가자가 섞인 목록 (v4.4.9)

    @Test
    fun `뮤즈 참가자도 한도가 있으면 피클 셋 아래에 함께 붙는다`() {
        val bars = PickleBars.fromPeers(RoomJson.parsePeers(musePeersBody))
        // 피클 셋 + 뮤즈 둘. 한도가 없는 오르카·움 손님은 빠진다.
        assertEquals(5, bars.size)
        assertEquals(listOf("금콩", "태콩", "귤콩", "콩", "쿵"), bars.map { it.name })
        assertEquals(listOf(72, 41, null, 91, 82), bars.map { it.pct })
        assertEquals("72%", bars[0].text)
        assertEquals("—", bars[2].text)
        assertEquals("91%", bars[3].text)
        assertEquals("82%", bars[4].text)
        // 한도는 기계 종류와 상관없이 읽힌다.
        assertEquals("muse", RoomJson.parsePeers(musePeersBody).first { it.name == "쿵" }.machine)
    }

    @Test
    fun `한도가 없는 피클이 아닌 세션은 상태바에 넣지 않는다`() {
        val bars = PickleBars.fromPeers(RoomJson.parsePeers(musePeersBody))
        assertFalse(bars.any { it.name == "오르카" })
        assertFalse(bars.any { it.name == "움 손님" })
        // 같은 목록에서는 피클 셋 중 한도가 null인 귤콩이 늘 남는다 — 피클은 한도가 없어도 자리 있다.
        assertTrue(bars.any { it.name == "귤콩" && it.pct == null })
    }

    @Test
    fun `한도 소진만 온 피클이 아닌 세션도 붙는다`() {
        val body = """
            {"ok":true,"machines":[{"id":"muse","sessions":[
              {"id":"m3","key":"muse:m3","name":"쿵","status":"idle","machine":"muse",
               "quota":{"remainingPct":3,"allowance":200,"used":200,"exhausted":true}}
            ]}]}
        """.trimIndent()
        val bars = PickleBars.fromPeers(RoomJson.parsePeers(body))
        assertEquals(1, bars.size)
        assertEquals("쿵", bars[0].name)
        assertEquals(0, bars[0].pct)
        assertTrue(bars[0].exhausted)
        assertEquals("한도 소진", bars[0].text)
        assertEquals(0f, bars[0].fill!!, 0.001f)
    }

    @Test
    fun `금콩 태콩 귤콩이 뮤즈보다 앞서고 뮤즈끼리는 이름순이다`() {
        assertEquals(0, PickleBars.rankOf("금콩"))
        assertEquals(1, PickleBars.rankOf("태콩"))
        assertEquals(2, PickleBars.rankOf("귤콩"))
        assertEquals(3, PickleBars.rankOf("콩"))
        assertEquals(3, PickleBars.rankOf("쿵"))
        // 입력 순서를 뒤집어도 정렬 결과는 같다 — 순위 먼저, 그 다음 이름순.
        val shuffled = RoomJson.parsePeers(musePeersBody).reversed()
        val bars = PickleBars.fromPeers(shuffled)
        assertEquals(listOf("금콩", "태콩", "귤콩", "콩", "쿵"), bars.map { it.name })
    }

    @Test
    fun `뮤즈도 정해진 세 가지 색을 빼고 제 색을 받는다`() {
        val bars = PickleBars.fromPeers(RoomJson.parsePeers(musePeersBody))
        val fixed = setOf(PickleBars.GREEN, PickleBars.SKY, PickleBars.PINK)
        assertEquals(PickleBars.GREEN, bars[0].color)
        assertEquals(PickleBars.SKY, bars[1].color)
        assertEquals(PickleBars.PINK, bars[2].color)
        for (bar in bars.drop(3)) {
            assertFalse("${bar.name} 색이 피클 셋과 같다", bar.color in fixed)
            assertEquals(PickleBars.colorOf(bar.name), bar.color) // 이름이 같으면 늘 같은 색
        }
        assertFalse(bars[3].color == bars[4].color)
    }

    @Test
    fun `뮤즈가 섞인 목록도 저장했다가 그대로 살아난다`() {
        val bars = PickleBars.fromPeers(RoomJson.parsePeers(musePeersBody))
        val back = PickleBars.decode(PickleBars.encode(bars))
        assertEquals(bars.map { it.name }, back.map { it.name })
        assertEquals(bars.map { it.text }, back.map { it.text })
        assertEquals(bars.map { it.color }, back.map { it.color })
    }

    @Test
    fun `상태바 목록은 저장했다가 그대로 살아난다`() {
        val bars = PickleBars.fromPeers(RoomJson.parsePeers(peersBody))
        val back = PickleBars.decode(PickleBars.encode(bars))
        assertEquals(bars.map { it.name }, back.map { it.name })
        assertEquals(bars.map { it.text }, back.map { it.text })
        assertEquals(bars.map { it.stateText }, back.map { it.stateText })
        assertEquals(bars[0].pickleId, back[0].pickleId)
    }

    @Test
    fun `망가진 저장값은 빈 목록이다`() {
        assertTrue(PickleBars.decode("").isEmpty())
        assertTrue(PickleBars.decode("{not json").isEmpty())
        assertTrue(PickleBars.decode("[{\"pct\":50}]").isEmpty())
    }

    // ------------------------------------------------------------ 참가자 목록

    @Test
    fun `방 참가자의 상태 종류 한도를 읽는다`() {
        val people = RoomPeopleJson.parse(roomBody)
        assertEquals(5, people.size)

        val geum = people[0]
        assertEquals("금콩", geum.name)
        assertEquals("pickle", geum.typeLabel)
        assertEquals("돌고 있음", geum.stateLabel) // typing에 들어 있다
        assertEquals("남음 72%", geum.quotaText)
        assertEquals("9f2c.png", geum.avatarUrl)
        assertTrue(geum.isPickle)

        val tae = people[1]
        assertEquals("초대 대기", tae.stateLabel)
        assertTrue(tae.exhausted)
        assertEquals("한도 소진", tae.quotaText)

        val gyul = people[2]
        assertEquals("연결됨", gyul.stateLabel)
        assertEquals("남음 —", gyul.quotaText)

        val dot = people[3]
        assertEquals("닷", dot.typeLabel)
        assertEquals("연결됨", dot.stateLabel)
        assertNull(dot.quotaText)
        assertFalse(dot.isPickle)

        val guest = people[4]
        assertEquals("나감", guest.stateLabel)
    }

    @Test
    fun `답이 없는 참가자는 이유를 함께 쓴다`() {
        val body = """
            {"people":[{"id":"b1","name":"금콩","machine":"pickle","state":"absent",
             "error":"초대에 답이 없음","quota":null,"quotaRemainingPct":null}],"typing":[]}
        """.trimIndent()
        val p = RoomPeopleJson.parse(body).first()
        assertEquals("응답 없음 · 초대에 답이 없음", p.stateLabel)
    }

    @Test
    fun `방 조회가 아니면 참가자가 비어 있다`() {
        assertTrue(RoomPeopleJson.parse("""{"room":"ae9a0f","messages":[]}""").isEmpty())
        assertTrue(RoomPeopleJson.parse("<html>").isEmpty())
    }

    @Test
    fun `참가자 목록도 저장했다가 그대로 살아난다`() {
        val people = RoomPeopleJson.parse(roomBody)
        val back = RoomPeopleJson.decode(RoomPeopleJson.encode(people))
        assertEquals(people.map { it.name }, back.map { it.name })
        assertEquals(people.map { it.stateLabel }, back.map { it.stateLabel })
        assertEquals(people.map { it.quotaText }, back.map { it.quotaText })
        assertEquals(people.map { it.typeLabel }, back.map { it.typeLabel })
    }

    @Test
    fun `망가진 참가자 저장값은 빈 목록이다`() {
        assertTrue(RoomPeopleJson.decode("").isEmpty())
        assertTrue(RoomPeopleJson.decode("nope").isEmpty())
    }
}
