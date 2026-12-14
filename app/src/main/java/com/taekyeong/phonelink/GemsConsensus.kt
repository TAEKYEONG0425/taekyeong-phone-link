package com.taekyeong.phonelink

import org.json.JSONArray
import org.json.JSONObject

/**
 * 매수 판단 3인 합의 — **GPT · Gemini · 금콩** (v4.6.0).
 *
 * 태경 님이 정한 GEMS 매수 판단 방식은 세 주체의 합의다. 게이트웨이가 지금 내려주는
 * 것은 `GET /api/v1/ai/{symbol}`(Gemini·GPT 각각의 판단)과
 * `GET /api/v1/consensus/{symbol}`(두 모델의 합의 상태)이고, **금콩의 판단은 아직
 * 내려오지 않는다**. 그래서 이 파일은
 *
 *  1. 지금 오는 두 사람의 판단을 읽고,
 *  2. 금콩 칸은 **대기(PENDING)** 로 남기며 (0점·보류로 채우지 않는다),
 *  3. PC 가 금콩 판단을 내려보내기 시작하면 **앱 수정 없이** 그대로 받도록
 *     여러 모양(`members[]`, `votes{}`, 최상위 `geumkong`)을 읽는 어댑터를 둔다.
 *
 * 금콩 판단에 기대하는 계약(PC `mobile_gateway` 발행 시) — 어느 한 모양이면 된다:
 *
 * ```json
 * "consensus": {
 *   "state": "AGREE",
 *   "members": [
 *     {"id":"GEMINI","verdict":"BUY","confidence":72,"status":"OK","reason_codes":["..."]},
 *     {"id":"GPT","verdict":"BUY","confidence":61,"status":"OK","reason_codes":["..."]},
 *     {"id":"GEUMKONG","verdict":"BUY","confidence":80,"status":"OK",
 *      "reason_codes":["..."],"note":"근거 요약","as_of":"2026-12-15T01:00:00Z"}
 *   ]
 * }
 * ```
 *
 * ```json
 * {"symbol":"005930","consensus":{...},"geumkong":{"status":"OK",
 *   "decision":{"verdict":"BUY","confidence":80},"reason_codes":["..."],"note":"..."}}
 * ```
 *
 * 아이디 별칭: `GEUMKONG`, `GEUM_KONG`, `GEUM-KONG`, `GOLDKONG`, `금콩`, `PICKLE`.
 */
object GemsConsensus {

    const val GEMINI = "Gemini"
    const val GPT = "GPT"
    const val GEUMKONG = "금콩"

    /** 아직 서버가 보내지 않는 칸의 상태. 화면은 이 값을 '대기'로 보여준다. */
    const val PENDING = "PENDING"

    /** 금콩 판단을 받을 자리가 아직 비어 있다는 사유(화면·보고용). */
    const val GEUMKONG_NOT_REPORTED = "GEUMKONG_JUDGEMENT_NOT_REPORTED_BY_GATEWAY"

    class Vote(
        val member: String,
        val status: String,
        val verdict: String?,
        val score: Long?,
        val reasons: List<String>,
        val note: String?
    ) {
        val pending: Boolean get() = status == PENDING || verdict == null
    }

    class Result(
        val symbol: String?,
        val state: String?,
        val verdict: String?,
        val conflict: Boolean?,
        val decidedAt: String?,
        val votes: List<Vote>,
        val status: String,
        val reasons: List<String>
    ) {
        fun vote(member: String): Vote? = votes.firstOrNull { it.member == member }
        val geumkong: Vote? get() = vote(GEUMKONG)
    }

    // ------------------------------------------------------------ 파싱

    private fun objectOrNull(text: String?): JSONObject? = try {
        if (text.isNullOrBlank()) null else JSONObject(text)
    } catch (t: Throwable) {
        null
    }

    private fun obj(parent: JSONObject?, key: String): JSONObject? = parent?.optJSONObject(key)

    private fun text(parent: JSONObject?, key: String): String? {
        val value = parent?.opt(key) ?: return null
        return if (value is String) value.trim().ifEmpty { null } else null
    }

    private fun number(parent: JSONObject?, key: String): Long? = try {
        GemsJson.number(parent, key)
    } catch (t: Throwable) {
        null
    }

    private fun strings(parent: JSONObject?, key: String): List<String> {
        val rows = parent?.optJSONArray(key) ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until rows.length()) {
            val value = rows.opt(i)
            if (value is String && value.isNotBlank()) out.add(value)
        }
        return out
    }

    private fun reasons(parent: JSONObject?): List<String> = GemsJson.reasons(parent)

    /** 서버가 쓴 주체 이름을 세 칸 중 하나로 맞춘다. 모르는 이름은 null. */
    fun memberId(raw: String?): String? {
        val value = (raw ?: "").trim().uppercase().replace(" ", "").replace("_", "").replace("-", "")
        return when (value) {
            "GEMINI", "GEMINI2", "GOOGLE" -> GEMINI
            "GPT", "OPENAI", "CHATGPT" -> GPT
            "GEUMKONG", "GOLDKONG", "금콩", "PICKLE", "GEUMKONGAI" -> GEUMKONG
            else -> null
        }
    }

    private fun vote(member: String, node: JSONObject?): Vote? {
        if (node == null) return null
        val decision = obj(node, "decision") ?: node
        val verdict = text(decision, "verdict") ?: text(decision, "entry_action")
        val score = number(decision, "confidence") ?: number(decision, "score")
        val reasonCodes = LinkedHashSet<String>()
        reasonCodes.addAll(strings(decision, "reason_codes"))
        reasonCodes.addAll(strings(node, "reason_codes"))
        reasonCodes.addAll(strings(node, "reasons"))
        val note = text(node, "note") ?: text(node, "summary") ?: text(decision, "summary")
        return Vote(
            member = member,
            status = (text(node, "status") ?: if (verdict != null) "OK" else PENDING).uppercase(),
            verdict = verdict,
            score = score,
            reasons = reasonCodes.toList(),
            note = note
        )
    }

    private fun fromMembers(root: JSONObject, consensus: JSONObject?): MutableMap<String, Vote> {
        val found = HashMap<String, Vote>()
        val rows = consensus?.optJSONArray("members") ?: root.optJSONArray("members") ?: JSONArray()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val id = memberId(text(row, "id") ?: text(row, "member") ?: text(row, "provider")
                ?: text(row, "model") ?: text(row, "voter") ?: text(row, "name")) ?: continue
            vote(id, row)?.let { found[id] = it }
        }
        val votes = consensus?.optJSONObject("votes") ?: root.optJSONObject("votes")
        if (votes != null) {
            for (key in votes.keys()) {
                val id = memberId(key) ?: continue
                vote(id, votes.optJSONObject(key))?.let { if (id !in found) found[id] = it }
            }
        }
        return found
    }

    /**
     * AI 판단과 합의 응답을 합쳐 3인 합의 결과로. 어느 한쪽만 와도 된다.
     * 금콩 칸은 응답에 없으면 [PENDING] 이고, 그 사실이 [Result.reasons] 에 남는다.
     */
    fun parse(aiText: String?, consensusText: String?): Result {
        val ai = objectOrNull(aiText)
        val con = objectOrNull(consensusText)
        val consensus = obj(con, "consensus")

        val found = HashMap<String, Vote>()
        // 1) 합의 응답의 members/votes (앞으로 금콩이 오는 자리)
        if (con != null) found.putAll(fromMembers(con, consensus))
        // 2) AI 응답의 개별 판단 (지금 오는 두 사람)
        vote(GEMINI, obj(ai, "gemini"))?.let { if (it.member !in found) found[GEMINI] = it }
        vote(GPT, obj(ai, "gpt"))?.let { if (it.member !in found) found[GPT] = it }
        // 3) 최상위 금콩 블록 (다른 모양의 발행)
        val geumkong = obj(con, "geumkong") ?: obj(con, "geum_kong") ?: obj(ai, "geumkong")
        vote(GEUMKONG, geumkong)?.let { found[GEUMKONG] = it }

        val votes = listOf(GEMINI, GPT, GEUMKONG).map { member ->
            found[member] ?: Vote(
                member = member,
                status = PENDING,
                verdict = null,
                score = null,
                reasons = emptyList(),
                note = null
            )
        }.sortedBy { listOf(GEMINI, GPT, GEUMKONG).indexOf(it.member) }

        val status = (text(consensus, "status") ?: text(obj(con, "meta"), "status")
            ?: text(obj(ai, "meta"), "status") ?: "UNKNOWN").uppercase()
        val merged = ArrayList<String>()
        merged.addAll(reasons(consensus))
        merged.addAll(reasons(obj(con, "meta")))
        merged.addAll(reasons(obj(ai, "meta")))
        if (votes.first { it.member == GEUMKONG }.pending) merged.add(GEUMKONG_NOT_REPORTED)

        return Result(
            symbol = text(con, "symbol") ?: text(ai, "symbol"),
            state = text(consensus, "state") ?: text(consensus, "verdict"),
            verdict = text(consensus, "verdict"),
            conflict = consensus?.opt("conflict") as? Boolean,
            decidedAt = text(consensus, "decided_at"),
            votes = votes,
            status = status,
            reasons = merged.distinct()
        )
    }

    // ------------------------------------------------------------ 합의 판정

    class Agreement(
        val decided: Int,
        val total: Int,
        val pendingMembers: List<String>,
        val verdict: String?,
        val label: String
    )

    /** 세 칸을 세어 '지금 무엇이 합의인지'를 사람 말로. 서버 [Result.state] 가 있으면 그 말을 우선한다. */
    fun agreement(result: Result): Agreement {
        val votes = result.votes
        val decided = votes.filter { !it.pending }
        val pending = votes.filter { it.pending }.map { it.member }
        val byVerdict = decided.mapNotNull { it.verdict }.groupingBy { it.uppercase() }.eachCount()
        val top = byVerdict.maxByOrNull { it.value }
        val label = when {
            decided.isEmpty() -> "3인 합의 대기 · 아직 판단이 없습니다"
            pending.isNotEmpty() -> {
                val so = byVerdict.entries.joinToString(" · ") { "${verdictKo(it.key)} ${it.value}" }
                "3인 합의 대기 · ${pending.joinToString("·")} 미수신 (지금까지 $so)"
            }
            byVerdict.size == 1 -> "3인 합의 · ${verdictKo(top!!.key)} (3/3)"
            else -> {
                val so = byVerdict.entries.joinToString(" · ") { "${verdictKo(it.key)} ${it.value}" }
                "의견 갈림 · $so"
            }
        }
        return Agreement(decided.size, votes.size, pending, top?.takeIf { byVerdict.size == 1 }?.key, label)
    }

    fun verdictKo(raw: String?): String = when (raw?.uppercase()) {
        "BUY", "ENTER", "LONG" -> "매수"
        "SELL", "EXIT" -> "매도"
        "HOLD", "WAIT", "NO_ENTRY", "SKIP" -> "보류"
        "AVOID", "BLOCK" -> "진입 안 함"
        else -> raw ?: "—"
    }

    fun scoreText(vote: Vote): String =
        if (vote.pending) "대기" else vote.score?.let { "$it%" } ?: "—"

    /** 화면·대화에 그대로 쓰는 줄 목록. 세 줄 + 합의 한 줄. */
    fun lines(result: Result): List<String> {
        val out = ArrayList<String>()
        for (vote in result.votes) {
            val head = "${vote.member}: " + if (vote.pending) {
                "대기 (아직 받지 못함)"
            } else {
                "${verdictKo(vote.verdict)} · 점수 ${scoreText(vote)}"
            }
            out.add(head)
            vote.reasons.take(3).forEach { out.add("  · $it") }
            vote.note?.let { out.add("  · " + it.take(200)) }
        }
        val agree = agreement(result)
        out.add(agree.label)
        if (result.decidedAt != null) GemsJson.clock(result.decidedAt)?.let { out.add("합의 시각: $it") }
        return out
    }

    /** 링콩 워크스페이스로 넘길 3인 합의 요약. */
    fun brief(result: Result): String {
        val out = ArrayList<String>()
        out.add("[GEMS 3인 합의] ${result.symbol ?: ""}".trim())
        for (vote in result.votes) {
            out.add(
                "- ${vote.member}: " + if (vote.pending) "대기 (미수신)" else
                    "${verdictKo(vote.verdict)} · 점수 ${scoreText(vote)}" +
                        if (vote.reasons.isNotEmpty()) " · ${vote.reasons.take(2).joinToString(", ")}" else ""
            )
        }
        out.add("합의: " + agreement(result).label)
        return out.joinToString("\n")
    }

    /** 금콩 판단이 오기 전에도 화면이 보여줄 자리 — 값이 아니라 '대기'임을 분명히 한다. */
    fun geumkongPendingVote(): Vote = Vote(
        member = GEUMKONG,
        status = PENDING,
        verdict = null,
        score = null,
        reasons = emptyList(),
        note = null
    )
}
