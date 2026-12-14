package com.taekyeong.phonelink

import org.json.JSONArray
import org.json.JSONObject

/**
 * 매수 판단 3인 합의 — **GPT · Gemini · 태콩** (v4.6.0 → v4.7.0).
 *
 * 태경 님이 정한 GEMS 매수 판단 방식은 세 주체의 합의다. 세 번째 위원은 v4.6.0 에서
 * `금콩` 으로 적혔으나 v4.7.0 에서 **`태콩`** 으로 바로잡았다(대표님 확정: `GPT · Gemini · 태콩`).
 *
 * 읽는 자리는 두 곳이다.
 *  - PC 게이트웨이 직접: `GET /api/v1/ai/{symbol}` + `GET /api/v1/consensus/{symbol}`
 *  - 오라클 중계(v4.7.0 기본): 스냅샷의 `ai_scores.consensus[]` — 참가자별 점수 한 표씩
 *
 * 어느 쪽이든 태콩 칸이 비어 있으면 **대기(PENDING)** 로 남기고 0점·보류로 채우지 않는다.
 *
 * 태콩 판단에 기대하는 계약(PC `mobile_gateway` 발행 시) — 어느 한 모양이면 된다:
 *
 * ```json
 * "consensus": {
 *   "state": "AGREE",
 *   "members": [
 *     {"id":"GEMINI","verdict":"BUY","confidence":72,"status":"OK","reason_codes":["..."]},
 *     {"id":"GPT","verdict":"BUY","confidence":61,"status":"OK","reason_codes":["..."]},
 *     {"id":"TAEKONG","verdict":"BUY","confidence":80,"status":"OK",
 *      "reason_codes":["..."],"note":"근거 요약","as_of":"2026-12-15T01:00:00Z"}
 *   ]
 * }
 * ```
 *
 * ```json
 * {"symbol":"005930","consensus":{...},"taekong":{"status":"OK",
 *   "decision":{"verdict":"BUY","confidence":80},"reason_codes":["..."],"note":"..."}}
 * ```
 *
 * 아이디 별칭: `TAEKONG`, `TAE_KONG`, `TAE-KONG`, `태콩`, `PICKLE`,
 * 그리고 v4.6.0 시절 이름(`GEUMKONG`, `GEUM_KONG`, `GOLDKONG`, `금콩`)도 같은 칸으로 읽는다 —
 * 서버가 옛 이름을 그대로 보내도 화면은 `태콩` 한 칸으로 보여 준다.
 */
object GemsConsensus {

    const val GEMINI = "Gemini"
    const val GPT = "GPT"
    const val TAEKONG = "태콩"

    /** 아직 서버가 보내지 않는 칸의 상태. 화면은 이 값을 '대기'로 보여준다. */
    const val PENDING = "PENDING"

    /** 태콩 판단을 받을 자리가 아직 비어 있다는 사유(화면·보고용). */
    const val TAEKONG_NOT_REPORTED = "TAEKONG_JUDGEMENT_NOT_REPORTED_BY_GATEWAY"

    class Vote(
        val member: String,
        val status: String,
        val verdict: String?,
        val score: Long?,
        val reasons: List<String>,
        val note: String?,
        /** 점수의 단위 — 게이트웨이는 확신 `%`, 오라클 중계의 점수표는 `점`. */
        val unit: String = "%"
    ) {
        /** 판단이 아직 없다 — 점수도 판정도 없을 때만 "대기"다(0점과 다르다). */
        val pending: Boolean get() = status == PENDING || (verdict == null && score == null)
    }

    class Result(
        val symbol: String?,
        val state: String?,
        val verdict: String?,
        val conflict: Boolean?,
        val decidedAt: String?,
        val votes: List<Vote>,
        val status: String,
        val reasons: List<String>,
        /** 지금까지 들어온 점수의 평균 — 한 명도 없으면 null(`--`). */
        val average: Long? = null
    ) {
        fun vote(member: String): Vote? = votes.firstOrNull { it.member == member }
        val taekong: Vote? get() = vote(TAEKONG)

        /** 실제로 점수·판정이 온 사람 수 — 화면의 `2/3`. */
        val decided: Int get() = votes.count { !it.pending }

        /** `3/3 · 평균 82점` — 점수가 아직 없으면 `0/3`. */
        fun countText(): String = "$decided/3" + (average?.let { " · 평균 ${it}점" } ?: " · 평균 --")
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
            "TAEKONG", "TAEKONG4", "태콩", "PICKLE", "TAEKONGAI" -> TAEKONG
            // v4.6.0 시절 이름 — 서버가 그대로 보내도 같은 칸으로 읽는다
            "GEUMKONG", "GOLDKONG", "금콩" -> TAEKONG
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
            status = (text(node, "status") ?: if (verdict != null || score != null) "OK" else PENDING).uppercase(),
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
     * 태콩 칸은 응답에 없으면 [PENDING] 이고, 그 사실이 [Result.reasons] 에 남는다.
     */
    fun parse(aiText: String?, consensusText: String?): Result {
        val ai = objectOrNull(aiText)
        val con = objectOrNull(consensusText)
        val consensus = obj(con, "consensus")

        val found = HashMap<String, Vote>()
        // 1) 합의 응답의 members/votes (앞으로 태콩이 오는 자리)
        if (con != null) found.putAll(fromMembers(con, consensus))
        // 2) AI 응답의 개별 판단 (지금 오는 두 사람)
        vote(GEMINI, obj(ai, "gemini"))?.let { if (it.member !in found) found[GEMINI] = it }
        vote(GPT, obj(ai, "gpt"))?.let { if (it.member !in found) found[GPT] = it }
        // 3) 최상위 태콩 블록 (다른 모양의 발행)
        // 최상위 태콩 블록 (다른 모양의 발행). v4.6.0 시절 키(`geumkong`)도 함께 본다.
        val taekong = obj(con, "taekong") ?: obj(con, "tae_kong") ?: obj(ai, "taekong")
            ?: obj(con, "geumkong") ?: obj(ai, "geumkong")
        vote(TAEKONG, taekong)?.let { found[TAEKONG] = it }

        val votes = listOf(GEMINI, GPT, TAEKONG).map { member ->
            found[member] ?: Vote(
                member = member,
                status = PENDING,
                verdict = null,
                score = null,
                reasons = emptyList(),
                note = null
            )
        }.sortedBy { listOf(GEMINI, GPT, TAEKONG).indexOf(it.member) }

        val status = (text(consensus, "status") ?: text(obj(con, "meta"), "status")
            ?: text(obj(ai, "meta"), "status") ?: "UNKNOWN").uppercase()
        val merged = ArrayList<String>()
        merged.addAll(reasons(consensus))
        merged.addAll(reasons(obj(con, "meta")))
        merged.addAll(reasons(obj(ai, "meta")))
        if (votes.first { it.member == TAEKONG }.pending) merged.add(TAEKONG_NOT_REPORTED)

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

    /**
     * 오라클 중계 점수표(`ai_scores.consensus[]` 한 줄)에서 3인 합의를 만든다(v4.7.0).
     *
     * 중계는 참가자별 **점수 한 표**만 보관한다(`participant_id`·`score`·`verdict`·`basis`).
     * 그래서 점수는 `점` 단위로 그대로 보여 주고, 판정 문구는 서버가 준 것만 쓰며,
     * 오지 않은 참가자는 지금까지처럼 `대기`로 남긴다.
     */
    fun fromScores(symbol: String?, row: GemsJson.ConsensusRow?): Result =
        merge(symbol, emptyMap(), row)

    /**
     * 실제 중계 후보의 `models`(`GEMINI`·`GPT`·`TAEKONG` 점수)와 오라클 `ai_scores` 한 줄을
     * **한 표로 합친다**(v4.7.1).
     *
     * 같은 사람의 점수가 양쪽에 있으면 후보의 `models` 를 쓰고(그 종목을 찾은 회차의 값), 판정
     * 문구는 점수표의 것을 그대로 둔다. 한쪽에만 있으면 있는 쪽을 쓴다.
     * 평균은 **들어온 점수만으로** 다시 낸다 — 0점을 섞은 평균을 만들지 않는다.
     */
    fun merge(
        symbol: String?,
        models: Map<String, GemsJson.ModelScore>,
        row: GemsJson.ConsensusRow?
    ): Result {
        val found = LinkedHashMap<String, Vote>()
        // 1) 오라클 점수표의 참가자별 한 표
        for (member in row?.members ?: emptyList()) {
            val id = memberId(member.participant) ?: continue
            if (found.containsKey(id)) continue
            val score = member.score
                ?: member.confidence?.let { if (it in 0..1) Math.round(it * 100.0) else it }
            found[id] = Vote(
                member = id,
                status = if (score != null || member.verdict != null) "OK" else PENDING,
                verdict = member.verdict,
                score = score,
                reasons = member.basis,
                note = null,
                unit = "점"
            )
        }
        // 2) 후보의 models — 점수와 근거를 그 종목 회차 값으로 덮어쓴다.
        for ((rawId, model) in models) {
            val id = memberId(rawId) ?: continue
            val existing = found[id]
            val reasons = (model.reason + model.basis).ifEmpty { existing?.reasons ?: emptyList() }
            found[id] = Vote(
                member = id,
                status = if (model.score != null || existing != null) "OK" else PENDING,
                verdict = existing?.verdict,
                score = model.score ?: existing?.score,
                reasons = reasons,
                note = existing?.note,
                unit = "점"
            )
        }
        val votes = listOf(GEMINI, GPT, TAEKONG).map { member ->
            found[member] ?: Vote(
                member = member,
                status = PENDING,
                verdict = null,
                score = null,
                reasons = emptyList(),
                note = null,
                unit = "점"
            )
        }
        val scored = votes.mapNotNull { it.score }
        val average = if (scored.isEmpty()) null else Math.round(scored.sum().toDouble() / scored.size)
        val reasons = ArrayList<String>()
        if (row == null && models.isEmpty()) {
            reasons.add("RELAY_SCORES_NOT_REPORTED")
        }
        if (votes.first { it.member == TAEKONG }.pending) {
            reasons.add(TAEKONG_NOT_REPORTED)
        }
        val decided = row?.members?.mapNotNull { it.at }?.maxOrNull()
        return Result(
            symbol = symbol ?: row?.symbol,
            state = null,
            verdict = null,
            conflict = null,
            decidedAt = decided,
            votes = votes,
            status = if (row == null && models.isEmpty()) "UNAVAILABLE"
            else if (scored.isEmpty()) "PENDING" else "OK",
            reasons = reasons,
            average = average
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
                "3인 합의 대기 · ${pending.joinToString("·")} 미수신" +
                    (if (so.isEmpty()) "" else " (지금까지 $so)")
            }
            byVerdict.isEmpty() -> "3인 합의 · 점수만 수신 (3/3)"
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
        if (vote.pending) "대기" else vote.score?.let { "$it${vote.unit}" } ?: "—"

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

    /** 태콩 판단이 오기 전에도 화면이 보여줄 자리 — 값이 아니라 '대기'임을 분명히 한다. */
    fun taekongPendingVote(): Vote = Vote(
        member = TAEKONG,
        status = PENDING,
        verdict = null,
        score = null,
        reasons = emptyList(),
        note = null
    )
}
