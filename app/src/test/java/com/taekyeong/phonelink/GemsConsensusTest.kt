package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 3인 합의(GPT · Gemini · 태콩) 테스트 (v4.6.0 → v4.7.0).
 *
 * 지금 게이트웨이는 Gemini·GPT 만 내려준다. 그 상태에서 앱이 **태콩 칸을 0점이나
 * '보류'로 채우지 않고 '대기'로 두는지**, 그리고 PC 가 태콩 판단을 여러 모양으로
 * 내려보내기 시작했을 때 앱 수정 없이 읽는지를 확인한다.
 */
class GemsConsensusTest {

    private val ai = """
        {
          "symbol": "005930",
          "gemini": {"status": "OK", "decision": {"verdict": "BUY", "confidence": 72,
                     "thesis_status": "INTACT", "reason_codes": ["T1_PASS", "RVOL_OK"]}},
          "gpt": {"status": "OK", "decision": {"verdict": "HOLD", "confidence": 61,
                  "thesis_status": "WEAK", "reason_codes": ["NEWS_UNCLEAR"]}},
          "meta": {"status": "OK", "reasons": []}
        }
    """.trimIndent()

    private val consensusTwo = """
        {
          "symbol": "005930",
          "consensus": {"status": "OK", "state": "DISAGREE", "verdict": null, "conflict": true,
                        "ai_eligible": true, "models": ["GEMINI", "GPT"],
                        "decided_at": "2026-12-14T23:50:00Z", "confidence": null},
          "meta": {"status": "OK", "reasons": []}
        }
    """.trimIndent()

    @Test
    fun `태콩 판단이 없으면 대기로 남고 0점이 되지 않는다`() {
        val result = GemsConsensus.parse(ai, consensusTwo)
        assertEquals(3, result.votes.size)
        assertEquals(GemsConsensus.GEMINI, result.votes[0].member)
        assertEquals("BUY", result.votes[0].verdict)
        assertEquals(72L, result.votes[0].score)
        assertEquals(GemsConsensus.GPT, result.votes[1].member)
        assertEquals("HOLD", result.votes[1].verdict)

        val taekong = result.taekong!!
        assertTrue(taekong.pending)
        assertNull(taekong.verdict)
        assertNull(taekong.score)
        assertEquals(GemsConsensus.PENDING, taekong.status)
        assertEquals("대기", GemsConsensus.scoreText(taekong))
        assertTrue(result.reasons.contains(GemsConsensus.TAEKONG_NOT_REPORTED))
    }

    @Test
    fun `합의 라벨은 미수신 주체와 지금까지의 표를 함께 말한다`() {
        val result = GemsConsensus.parse(ai, consensusTwo)
        val agreement = GemsConsensus.agreement(result)
        assertEquals(2, agreement.decided)
        assertEquals(3, agreement.total)
        assertEquals(listOf(GemsConsensus.TAEKONG), agreement.pendingMembers)
        assertTrue(agreement.label.contains("대기"))
        assertTrue(agreement.label.contains("태콩 미수신"))
        assertTrue(agreement.label.contains("매수 1"))
        assertTrue(agreement.label.contains("보류 1"))
    }

    @Test
    fun `members 배열로 온 태콩 판단을 읽는다`() {
        val consensus = """
            {"symbol": "005930",
             "consensus": {"status": "OK", "state": "AGREE", "conflict": false,
               "members": [
                 {"id": "GEMINI", "verdict": "BUY", "confidence": 72, "status": "OK",
                  "reason_codes": ["T1_PASS"]},
                 {"id": "GPT", "verdict": "BUY", "confidence": 61, "status": "OK",
                  "reason_codes": ["NEWS_OK"]},
                 {"id": "TAEKONG", "verdict": "BUY", "confidence": 80, "status": "OK",
                  "reason_codes": ["POSITION_ROOM_OK"], "note": "한도 안, 손절 짧음",
                  "as_of": "2026-12-15T00:10:00Z"}
               ]},
             "meta": {"status": "OK", "reasons": []}}
        """.trimIndent()
        val result = GemsConsensus.parse(ai, consensus)
        assertEquals(3, result.votes.size)
        val taekong = result.taekong!!
        assertEquals(false, taekong.pending)
        assertEquals("BUY", taekong.verdict)
        assertEquals(80L, taekong.score)
        assertEquals("한도 안, 손절 짧음", taekong.note)
        assertTrue(taekong.reasons.contains("POSITION_ROOM_OK"))
        assertEquals("3인 합의 · 매수 (3/3)", GemsConsensus.agreement(result).label)
        assertTrue(result.reasons.none { it == GemsConsensus.TAEKONG_NOT_REPORTED })
    }

    @Test
    fun `최상위 taekong 블록과 한글 아이디도 읽는다`() {
        val consensus = """
            {"symbol": "005930", "consensus": {"status": "OK", "state": "AGREE"},
             "taekong": {"status": "OK", "decision": {"verdict": "BUY", "confidence": 77},
                          "reason_codes": ["RISK_OK"]},
             "meta": {"status": "OK"}}
        """.trimIndent()
        val result = GemsConsensus.parse(ai, consensus)
        assertEquals("BUY", result.taekong!!.verdict)
        assertEquals("77%", GemsConsensus.scoreText(result.taekong!!))

        assertEquals(GemsConsensus.TAEKONG, GemsConsensus.memberId("태콩"))
        assertEquals(GemsConsensus.TAEKONG, GemsConsensus.memberId("tae-kong"))
        assertEquals(GemsConsensus.TAEKONG, GemsConsensus.memberId("PICKLE"))
        assertEquals(GemsConsensus.GPT, GemsConsensus.memberId("openai"))
        assertEquals(GemsConsensus.GEMINI, GemsConsensus.memberId("GEMINI"))
        assertNull(GemsConsensus.memberId("CLAUDE"))
    }

    @Test
    fun `votes 객체 모양과 점수 없는 판단도 받는다`() {
        val consensus = """
            {"symbol": "000660", "consensus": {"status": "OK", "state": "AGREE",
              "votes": {
                "GEMINI": {"verdict": "BUY", "confidence": 70},
                "GPT": {"verdict": "BUY", "confidence": 66},
                "TAEKONG": {"verdict": "BUY", "note": "근거 확인됨"}
              }}, "meta": {"status": "OK"}}
        """.trimIndent()
        val result = GemsConsensus.parse(null, consensus)
        assertEquals(3, result.votes.count { !it.pending })
        assertEquals("BUY", result.taekong!!.verdict)
        assertEquals("—", GemsConsensus.scoreText(result.taekong!!))
        assertEquals("근거 확인됨", result.taekong!!.note)
    }

    @Test
    fun `세 사람이 갈리면 의견 갈림과 표를 보여 준다`() {
        val consensus = """
            {"symbol": "005930", "consensus": {"status": "OK", "state": "DISAGREE",
              "members": [{"id": "GEMINI", "verdict": "BUY", "confidence": 70},
                          {"id": "GPT", "verdict": "HOLD", "confidence": 60},
                          {"id": "TAEKONG", "verdict": "HOLD", "confidence": 55}]},
             "meta": {"status": "OK"}}
        """.trimIndent()
        val label = GemsConsensus.agreement(GemsConsensus.parse(null, consensus)).label
        assertTrue(label.contains("의견 갈림"))
        assertTrue(label.contains("매수 1"))
        assertTrue(label.contains("보류 2"))
    }

    @Test
    fun `응답이 하나도 없으면 세 칸 모두 대기다`() {
        val result = GemsConsensus.parse(null, null)
        assertEquals(3, result.votes.count { it.pending })
        assertTrue(GemsConsensus.agreement(result).label.contains("판단이 없습니다"))
        assertEquals(3, GemsConsensus.lines(result).size - 1) // 세 줄 + 합의 한 줄
    }

    @Test
    fun `화면과 금콩 요약은 세 사람과 합의를 한 번에 보여 준다`() {
        val result = GemsConsensus.parse(ai, consensusTwo)
        val lines = GemsConsensus.lines(result).joinToString("\n")
        assertTrue(lines.contains("Gemini: 매수 · 점수 72%"))
        assertTrue(lines.contains("GPT: 보류 · 점수 61%"))
        assertTrue(lines.contains("태콩: 대기 (아직 받지 못함)"))
        assertTrue(lines.contains("T1_PASS"))

        val brief = GemsConsensus.brief(result)
        assertTrue(brief.contains("[GEMS 3인 합의] 005930"))
        assertTrue(brief.contains("- Gemini: 매수 · 점수 72%"))
        assertTrue(brief.contains("- 태콩: 대기 (미수신)"))
        assertTrue(brief.contains("합의: 3인 합의 대기"))
    }

    @Test
    fun `판단 말은 한국어로 옮기고 모르는 값은 그대로 둔다`() {
        assertEquals("매수", GemsConsensus.verdictKo("BUY"))
        assertEquals("보류", GemsConsensus.verdictKo("HOLD"))
        assertEquals("진입 안 함", GemsConsensus.verdictKo("AVOID"))
        assertEquals("UNKNOWN_X", GemsConsensus.verdictKo("UNKNOWN_X"))
        assertEquals("—", GemsConsensus.verdictKo(null))
    }

    @Test
    fun `v4_6_0 시절 아이디도 태콩 한 칸으로 읽는다`() {
        assertEquals(GemsConsensus.TAEKONG, GemsConsensus.memberId("GEUMKONG"))
        assertEquals(GemsConsensus.TAEKONG, GemsConsensus.memberId("금콩"))
        assertEquals(GemsConsensus.TAEKONG, GemsConsensus.memberId("goldkong"))
        val result = GemsConsensus.parse(
            null,
            """{"symbol":"005930","consensus":{"status":"OK","members":[{"id":"GEUMKONG","verdict":"BUY","confidence":80}]}}"""
        )
        assertEquals("태콩", result.taekong!!.member)
        assertEquals(false, result.taekong!!.pending)
    }

    // ---------------------------------------------------------- 오라클 중계 점수표 (v4.7.0)

    @Test
    fun `중계 점수표에서 세 사람 점수를 읽고 오지 않은 칸은 대기다`() {
        val relay = GemsJson.relay(relayBody())!!
        val row = relay.scores.forSymbol("005930")!!
        val result = GemsConsensus.fromScores("005930", row)
        assertEquals(3, result.votes.size)
        assertEquals(GemsConsensus.GEMINI, result.votes[0].member)
        assertEquals(74L, result.votes[0].score)
        assertEquals(GemsConsensus.GPT, result.votes[1].member)
        assertEquals(80L, result.votes[1].score)
        assertEquals(GemsConsensus.TAEKONG, result.votes[2].member)
        assertEquals(90L, result.votes[2].score)
        assertEquals("90점", GemsConsensus.scoreText(result.votes[2]))
        assertEquals(false, result.votes[2].pending)
        assertTrue(result.reasons.none { it == GemsConsensus.TAEKONG_NOT_REPORTED })
    }

    @Test
    fun `점수표에 태콩이 없으면 대기로 남고 0점이 되지 않는다`() {
        val relay = GemsJson.relay(relayBody(withTaekong = false))!!
        val result = GemsConsensus.fromScores("005930", relay.scores.forSymbol("005930"))
        val taekong = result.taekong!!
        assertTrue(taekong.pending)
        assertNull(taekong.score)
        assertEquals("대기", GemsConsensus.scoreText(taekong))
        assertTrue(result.reasons.contains(GemsConsensus.TAEKONG_NOT_REPORTED))
        assertEquals("3인 합의 대기 · 태콩 미수신 (지금까지 매수 1)", GemsConsensus.agreement(result).label)
    }

    @Test
    fun `점수표가 아예 없으면 세 칸 모두 대기다`() {
        val result = GemsConsensus.fromScores("005930", null)
        assertEquals(3, result.votes.count { it.pending })
        assertEquals("UNAVAILABLE", result.status)
        assertTrue(result.reasons.contains("RELAY_SCORES_NOT_REPORTED"))
    }

    private fun relayBody(withTaekong: Boolean = true): String {
        val members = ArrayList<String>()
        members.add("""{"participant_id":"gemini","score":74,"verdict":null,"confidence":null,"at":"2026-12-15T01:00:00Z"}""")
        members.add("""{"participant_id":"gpt","score":80,"verdict":"BUY","at":"2026-12-15T01:01:00Z"}""")
        if (withTaekong) {
            members.add("""{"participant_id":"taekong","score":90,"verdict":"BUY","basis":["한도 안"],"at":"2026-12-15T01:02:00Z"}""")
        }
        return """
            {"ok":true,"relayVersion":"gems-relay-1","updatedAt":"2026-12-14T17:18:18.225Z",
             "source":{"gems":"GEMS","mode":"READ_ONLY"},
             "sections":{},
             "ai_scores":{"updatedAt":"2026-12-14T17:18:00.000Z","count":3,
               "consensus":[{"symbol":"005930","date":"2026-12-15","count":${members.size},
                 "avg":82,"min":74,"max":90,"members":[${members.joinToString(",")}]}]}}
        """.trimIndent()
    }
}
