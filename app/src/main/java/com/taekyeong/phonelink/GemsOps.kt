package com.taekyeong.phonelink

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * GEMS 국내 운용본(`gems-quant` `pc/ops-20261217`) 계약 해석 (v4.9.0).
 *
 * `operator_console/relay.py` 의 `snapshot()`·`desk_fields()`·`candidates()`·
 * `review_history()`·`usage_breakdown()` 이 실제로 보내는 칸만 읽는다. 이 파일은
 * **화면도 네트워크도 만들지 않는 순수 함수**라 기기 없이 JUnit 으로 확인한다([GemsOpsTest]).
 *
 * 지키는 규칙
 *  - 없는 값은 `null` 이고 화면은 `--`·`미수신`·`미확인` 으로 구분해 보여 준다. 0 으로 채우지 않는다.
 *  - `capital_limit`(초기 운용 상한)은 **계좌 잔액이 아니다.** 잔액처럼 큰 글씨로 쓰지 않는다.
 *  - 계좌 대조(`account.account.reconciled`)가 참이 아니면 금액을 '확인 전'으로 표시한다.
 *  - 합의 결과·점수는 매매 승인처럼 쓰지 않는다. `display_only` 는 '참고용'이다.
 *  - 실제 체결 합계와 주문 누적 체결량을 더하지 않는다(같은 체결을 두 번 세게 된다).
 */
internal object GemsOps {

    // ------------------------------------------------------------ 공통

    private fun boolOf(node: JSONObject?, key: String): Boolean? {
        val value = node?.opt(key) ?: return null
        if (value == JSONObject.NULL) return null
        return when (value) {
            is Boolean -> value
            is String -> when (value.trim().uppercase(Locale.ROOT)) {
                "TRUE", "ON", "YES", "Y", "1", "RECONCILED" -> true
                "FALSE", "OFF", "NO", "N", "0", "NOT_RECONCILED", "UNRECONCILED" -> false
                else -> null
            }
            is Number -> value.toInt() != 0
            else -> null
        }
    }

    private fun longOf(node: JSONObject?, key: String): Long? = node?.num(key)?.let {
        if (it.isFinite()) Math.round(it) else null
    }

    private fun textOf(node: JSONObject?, key: String): String? =
        node?.str(key)?.takeIf { it.isNotBlank() }

    private fun objOf(node: JSONObject?, key: String): JSONObject? {
        val value = node?.opt(key) ?: return null
        if (value == JSONObject.NULL) return null
        return value as? JSONObject
    }

    /** 숫자가 `{"value": …}` 로 한 겹 싸여 와도 같은 값으로 읽는다. */
    private fun moneyOf(node: JSONObject?, key: String): Long? =
        longOf(node, key) ?: longOf(objOf(node, key), "value")

    // ------------------------------------------------------------ 자금

    /** 홈·계좌 화면의 자금 한 벌. [reconciled] 가 `null` 이면 '대조 미확인'이다. */
    class Capital(
        val reconciled: Boolean?,
        val fundedKrw: Long?,
        val buyingPower: Long?,
        val capitalLimitKrw: Long?,
        val investedKrw: Long?,
        val reservedKrw: Long?,
        val totalEquity: Long?,
        val unrealizedPnl: Long?,
        val realizedNet: Long?,
        val observedAt: String?,
        val lossLimit: String?,
        val cost: String?,
        val currency: String?
    ) {
        /** 실제 금액(예수금·매수 여력·평가자산)을 계좌 잔액처럼 보여도 되는가. */
        val verified: Boolean get() = reconciled == true
    }

    fun capital(capital: JSONObject?, account: JSONObject?, performance: JSONObject?): Capital {
        val reconciled = boolOf(objOf(account, "account") ?: account, "reconciled")
        val summary = objOf(performance, "summary")
        return Capital(
            reconciled = reconciled,
            fundedKrw = moneyOf(capital, "funded_krw"),
            buyingPower = moneyOf(capital, "buying_power"),
            capitalLimitKrw = moneyOf(capital, "capital_limit"),
            investedKrw = moneyOf(capital, "invested_krw") ?: moneyOf(capital, "invested"),
            reservedKrw = moneyOf(capital, "reserved") ?: moneyOf(capital, "reserved_order_krw"),
            totalEquity = moneyOf(capital, "total_equity"),
            unrealizedPnl = moneyOf(capital, "unrealized_pnl"),
            realizedNet = moneyOf(summary, "net_realized") ?: moneyOf(performance, "net_realized"),
            observedAt = textOf(capital, "observed_at"),
            lossLimit = textOf(capital, "loss_limit"),
            cost = textOf(capital, "cost"),
            currency = textOf(capital, "currency")
        )
    }

    /** 보유 원가 합 — 평단과 수량이 둘 다 있는 줄만 더한다. 없으면 `null`. */
    fun investedFromPositions(positions: List<JSONObject>): Long? {
        var sum = 0L
        var any = false
        for (row in positions) {
            val qty = longOf(row, "quantity") ?: continue
            val avg = moneyOf(row, "average_price") ?: continue
            if (qty <= 0 || avg <= 0) continue
            sum += qty * avg
            any = true
        }
        return if (any) sum else null
    }

    // ------------------------------------------------------------ 매수 진행 단계

    /**
     * `system.system.funnel` — 검색에서 체결까지 단계별 수. 없는 칸은 `null`(`--`)이다.
     * [closingDay] 는 종가 검색 기준일, [dailyHits] 는 장중 누적 포착, [recent] 는 지금 장중 포착이라
     * 단계마다 기준 시각이 다르다(장전 계획이 남아 있을 수 있다).
     */
    class Funnel(
        val scanned: Long?,
        val matched: Long?,
        val shortlist: Long?,
        val qualified: Long?,
        val paired: Long?,
        val allowed: Long?,
        val orders: Long?,
        val fills: Long?,
        val affordable: Long?,
        val dispatched: Long?,
        val analysisLimit: Long?,
        val errors: Long?,
        val dailyHits: Long?,
        val recent: Long?,
        val overlap: List<Long>,
        val closingDay: String?,
        val updated: String?,
        val status: String?,
        val rejected: List<Pair<String, Long>>
    ) {
        val limitReached: Boolean
            get() = analysisLimit != null && analysisLimit > 0 && (dispatched ?: 0) >= analysisLimit

        /** 화면 단계 줄 — 값이 없는 단계도 `--` 로 남겨 '0'과 구분한다. */
        fun stages(): List<Stage> = listOf(
            Stage("scanned", "전체 검색", scanned, "종가 기준 " + (closingDay ?: "--")),
            Stage("matched", "검색기 포착", matched, "검색기에 걸린 종목"),
            Stage("shortlist", "압축 후보", shortlist ?: qualified, "유료 AI 분석 대상"),
            Stage("paired", "AI 분석", paired, "두 모델 점수 수신"),
            Stage("allowed", "진입 허용", allowed, "가격 계획까지 확정"),
            Stage("orders", "주문", orders, "당일 주문"),
            Stage("fills", "체결", fills, "체결 수량")
        )
    }

    class Stage(val key: String, val label: String, val count: Long?, val note: String)

    fun funnel(system: JSONObject?): Funnel? {
        val node = objOf(system, "funnel") ?: return null
        val rejected = ArrayList<Pair<String, Long>>()
        node.optJSONArray("rejected")?.objects()?.forEach { row ->
            val label = textOf(row, "label") ?: textOf(row, "reason") ?: return@forEach
            rejected.add(label to (longOf(row, "count") ?: 0L))
        }
        val overlap = ArrayList<Long>()
        node.optJSONArray("overlap")?.let { list ->
            for (i in 0 until list.length()) {
                val value = list.opt(i)
                if (value is Number) overlap.add(value.toLong())
            }
        }
        return Funnel(
            scanned = longOf(node, "scanned"),
            matched = longOf(node, "matched"),
            shortlist = longOf(node, "shortlist"),
            qualified = longOf(node, "qualified"),
            paired = longOf(node, "paired"),
            allowed = longOf(node, "allowed"),
            orders = longOf(node, "orders"),
            fills = longOf(node, "fills"),
            affordable = longOf(node, "affordable"),
            dispatched = longOf(node, "dispatched"),
            analysisLimit = longOf(node, "analysis_limit"),
            errors = longOf(node, "errors"),
            dailyHits = longOf(node, "daily_hits"),
            recent = longOf(node, "recent"),
            overlap = overlap,
            closingDay = textOf(node, "closing_day"),
            updated = textOf(node, "updated"),
            status = textOf(node, "status"),
            rejected = rejected
        )
    }

    /** 후보 한 줄이 지금 어느 단계에 있고 왜 멈췄는지. */
    class StageRow(
        val symbol: String,
        val name: String?,
        val stage: String,
        val state: String?,
        val execution: String?,
        val note: String?,
        val referenceOnly: Boolean
    )

    /**
     * 단계별 종목 목록 — 체결 → 주문 → 진입 허용 → 매수 보류 → 분석 대기 순으로 한 곳에만 넣는다.
     * 여러 단계에 같은 종목을 중복해 세지 않는다.
     */
    fun stageRows(
        candidates: List<JSONObject>,
        orders: List<JSONObject>
    ): List<StageRow> {
        val orderCodes = orders.mapNotNull { textOf(it, "symbol") }.toSet()
        val out = ArrayList<StageRow>()
        for (row in candidates) {
            val code = textOf(row, "symbol") ?: textOf(row, "code") ?: continue
            val models = objOf(row, "models")
            val paired = listOf("GPT", "GEMINI").all { longOf(objOf(models, it), "score") != null }
            val state = textOf(row, "state")
            val execution = textOf(row, "execution_state") ?: state
            val planStatus = textOf(row, "plan_status")
            val displayOnly = boolOf(row, "display_only") == true
            val stage = when {
                code in orderCodes -> "주문"
                execution != null && (execution.contains("검토") || execution.contains("허용")) -> "진입 허용"
                execution != null && (execution.contains("보류") || execution.contains("제외")) -> "매수 보류"
                paired -> "판단 완료"
                else -> "분석 대기"
            }
            out.add(
                StageRow(
                    symbol = code,
                    name = textOf(row, "name"),
                    stage = stage,
                    state = state,
                    execution = execution,
                    note = planStatus ?: textOf(row, "plan_status") ?: textOf(row, "reason"),
                    referenceOnly = displayOnly
                )
            )
        }
        return out
    }

    // ------------------------------------------------------------ API 사용료

    class UsageLine(val provider: String, val source: String, val calls: Long, val usd: Double?, val missing: Long)

    /**
     * `system.system.usage` + `api_estimate_usd`.
     *
     * [confirmedUsd] 는 이번 달 비용이 **모두 확인된** 경우의 합, [monthEstimateUsd] 는 그 합을
     * 기록 일수로 나눠 그 달 일수로 늘린 **예상**이다. 둘을 섞어 '확정'으로 쓰지 않는다.
     */
    class Usage(
        val calls: Long?,
        val missing: Long?,
        val daysElapsed: Int?,
        val lines: List<UsageLine>,
        val confirmedUsd: Double?,
        val estimateUsd: Double?,
        val monthEstimateUsd: Double?,
        val byProvider: List<Provider>
    ) {
        val allConfirmed: Boolean get() = missing != null && missing == 0L && lines.all { it.usd != null }
    }

    class Provider(val provider: String, val calls: Long, val usd: Double?, val missing: Long)

    fun usage(system: JSONObject?, monthDays: Int): Usage? {
        val node = objOf(system, "usage") ?: return null
        val lines = ArrayList<UsageLine>()
        node.optJSONArray("items")?.objects()?.forEach { row ->
            val provider = textOf(row, "provider") ?: return@forEach
            lines.add(
                UsageLine(
                    provider = provider,
                    source = textOf(row, "source") ?: "--",
                    calls = longOf(row, "count") ?: 0L,
                    usd = row.num("usd")?.takeIf { it.isFinite() },
                    missing = if (row.opt("usd") == JSONObject.NULL || row.num("usd") == null) 1L else 0L
                )
            )
        }
        val calls = longOf(node, "calls") ?: lines.sumOf { it.calls }
        val missing = longOf(node, "missing") ?: lines.sumOf { it.missing }
        val days = longOf(node, "days_elapsed")?.toInt()
        val confirmed = if (missing == 0L && lines.isNotEmpty() && lines.all { it.usd != null }) {
            lines.sumOf { it.usd ?: 0.0 }
        } else null
        val groups = LinkedHashMap<String, MutableList<UsageLine>>()
        for (line in lines) groups.getOrPut(line.provider) { ArrayList() }.add(line)
        val byProvider = groups.map { (provider, rows) ->
            Provider(
                provider = provider,
                calls = rows.sumOf { it.calls },
                usd = rows.map { it.usd }.takeIf { all -> all.all { it != null } }?.sumOf { it ?: 0.0 },
                missing = rows.sumOf { it.missing }
            )
        }
        return Usage(
            calls = calls,
            missing = missing,
            daysElapsed = days,
            lines = lines,
            confirmedUsd = confirmed,
            estimateUsd = system.num("api_estimate_usd")?.takeIf { it.isFinite() },
            monthEstimateUsd = if (confirmed != null && days != null && days >= 2 && monthDays > 0) {
                confirmed * monthDays / days
            } else null,
            byProvider = byProvider
        )
    }

    // ------------------------------------------------------------ 운영 알림

    /** 알림 묶음 — 0 주문·체결, 1 보유 위험, 2 가동 중단·연결·승인·정산. */
    class Alert(val time: String?, val event: String, val group: Int)

    private val ORDER_EVENTS = setOf(
        "주문 접수", "부분 체결", "체결 완료", "주문 취소 확인", "주문 거절",
        "주문 결과 미확정", "주문 대조 필요", "주문 전송 확인 중"
    )
    private val WATCH_EVENTS = setOf(
        "실거래 가동", "실거래 종료", "긴급정지", "시작 실패", "시작 예약 중단",
        "계좌 인증·점검 필요", "시세 연결 확인 필요", "시세 수신 복구", "정산 확인",
        "실행기 상태 확인 필요", "정상 장 종료", "원장 대조 필요", "시작 점검 지연"
    )

    fun alertGroup(event: String): Int = when {
        event in ORDER_EVENTS -> 0
        event in WATCH_EVENTS -> 2
        else -> 1
    }

    fun alerts(system: JSONObject?): List<Alert> {
        val rows = system?.optJSONArray("alerts") ?: return emptyList()
        val out = ArrayList<Alert>()
        for (row in rows.objects()) {
            val event = textOf(row, "event") ?: continue
            out.add(Alert(textOf(row, "time"), event, alertGroup(event)))
        }
        return out
    }

    // ------------------------------------------------------------ AI 판단 상세

    class Plan(val buyLow: Long?, val buyHigh: Long?, val stop: Long?, val target: Long?) {
        val complete: Boolean get() = buyLow != null && buyHigh != null && stop != null && target != null
    }

    fun plan(node: JSONObject?): Plan? {
        val source = objOf(node, "trade_plan") ?: return null
        val plan = Plan(
            buyLow = moneyOf(source, "buy_low"),
            buyHigh = moneyOf(source, "buy_high"),
            stop = moneyOf(source, "stop") ?: moneyOf(source, "stop_loss"),
            target = moneyOf(source, "target") ?: moneyOf(source, "target_price")
        )
        return if (listOf(plan.buyLow, plan.buyHigh, plan.stop, plan.target).all { it == null }) null else plan
    }

    /** 모델 한 칸 — GPT·Gemini 는 `models`, 태콩은 같은 `models.TAEKONG` 이다. */
    class Vote(
        val id: String,
        val score: Long?,
        val verdict: String?,
        val entry: String?,
        val holding: String?,
        val reason: String?,
        val risk: String?,
        val planReason: String?,
        val at: String?,
        val plan: Plan?,
        /**
         * v4.9.2 — `chase_cap`(절대상한). 선호 구간([plan])과 **다른 값**이라 따로 둔다.
         * 없으면 null 이고 화면은 `--` 로 둔다(구간 상단으로 대신 채우지 않는다).
         */
        val chaseCap: Long? = null
    )

    fun votes(candidate: JSONObject?): List<Vote> {
        val models = objOf(candidate, "models") ?: return emptyList()
        val order = listOf("GPT" to "GPT", "GEMINI" to "GEMINI", "TAEKONG" to "TAEKONG")
        val out = ArrayList<Vote>()
        for ((key, id) in order) {
            val row = objOf(models, key) ?: objOf(models, id) ?: continue
            out.add(
                Vote(
                    id = id,
                    score = longOf(row, "score"),
                    verdict = verdictOf(row),
                    entry = textOf(row, "entry"),
                    holding = textOf(row, "holding"),
                    reason = textOf(row, "reason") ?: textOf(row, "basis"),
                    risk = textOf(row, "risk"),
                    planReason = textOf(row, "plan_reason"),
                    at = textOf(row, "receivedAt") ?: textOf(row, "at"),
                    plan = plan(row),
                    chaseCap = moneyOf(row, "chase_cap")
                )
            )
        }
        return out
    }

    /** `store.entry_label` 이 보내는 말 그대로 — 앱이 새로 판정하지 않는다. */
    fun verdictOf(row: JSONObject?): String? {
        textOf(row, "verdict")?.let { return it }
        val entry = textOf(row, "entry")
        return entry
    }

    /** 2인/3인 합의와 매매 반영 여부. 합의를 주문 승인처럼 쓰지 않는다. */
    class Consensus(
        val mode: String?,
        val status: String?,
        val score: Double?,
        val participants: List<String>,
        val taekongJoined: Boolean,
        val taekongPending: Boolean,
        val displayOnly: Boolean,
        val executionState: String?,
        val executionMode: String?
    ) {
        val label: String get() = status ?: when {
            mode == "THREE" -> "3인 합의"
            mode != null && mode.startsWith("DUAL") -> "2인 합의"
            else -> "합의 미확인"
        }
        val reflection: String get() = if (displayOnly) "참고용 · 매매 반영 안 함" else "매매 판단에 반영된 기록"
    }

    fun consensus(candidate: JSONObject?): Consensus {
        val models = objOf(candidate, "models")
        val participants = ArrayList<String>()
        candidate?.optJSONArray("participant_ids")?.let { list ->
            for (i in 0 until list.length()) {
                val value = list.optString(i).trim()
                if (value.isNotEmpty()) participants.add(value)
            }
        }
        val taekongVote = objOf(models, "TAEKONG")
        val joined = longOf(taekongVote, "score") != null || participants.any { it.equals("taekong", true) }
        val mode = textOf(candidate, "mode")
        return Consensus(
            mode = mode,
            status = textOf(candidate, "consensus_status"),
            score = candidate?.num("score")?.takeIf { it.isFinite() },
            participants = participants,
            taekongJoined = joined,
            taekongPending = !joined && mode == "THREE",
            displayOnly = boolOf(candidate, "display_only") == true,
            executionState = textOf(candidate, "execution_state"),
            executionMode = textOf(candidate, "execution_mode")
        )
    }

    /** `plan_rules` — 분할매수·불타기·분할익절과 계획 유효기간. */
    class Rules(
        val firstPercent: Long?,
        val firstProfitPercent: Long?,
        val addOnceNetWinner: Boolean?,
        val validUntil: String?,
        val phase: String?
    )

    fun rules(candidate: JSONObject?): Rules? {
        val node = objOf(candidate, "plan_rules") ?: return null
        return Rules(
            firstPercent = longOf(node, "first_percent"),
            firstProfitPercent = longOf(node, "first_profit_percent"),
            addOnceNetWinner = boolOf(node, "add_once_net_winner"),
            validUntil = textOf(node, "valid_until"),
            phase = textOf(node, "phase")
        )
    }

    /** 포착 검색기와 근거 — `hit_reasons[{label, reason}]`. */
    fun hitReasons(candidate: JSONObject?): List<Pair<String, String>> {
        val rows = candidate?.optJSONArray("hit_reasons") ?: return emptyList()
        val out = ArrayList<Pair<String, String>>()
        for (row in rows.objects()) {
            val label = textOf(row, "label") ?: continue
            out.add(label to (textOf(row, "reason") ?: "근거 미수신"))
        }
        return out
    }

    fun phaseLabel(phase: String?): String = when (phase?.uppercase(Locale.ROOT)) {
        "PRE" -> "장전·종가 기준"
        "INTRADAY" -> "장중 기준"
        null, "" -> "기준 시점 미수신"
        else -> phase
    }

    // ------------------------------------------------------------ 성과

    class ReturnPoint(val day: String, val pnl: Long?, val basis: Long?)

    /**
     * `performance.by_day` — 일·주·월·전체 실현손익. **정산된 날만** 더한다.
     * 누적 수익률은 매도 원가 합 대비라 실제 매매 성과이고, 후보 사후 변화와 섞지 않는다.
     */
    class Returns(
        val dayLabel: String?,
        val dayPnl: Long?,
        val weekPnl: Long?,
        val monthPnl: Long?,
        val totalPnl: Long?,
        val basisTotal: Long?,
        val settledDays: Int,
        val points: List<ReturnPoint>
    ) {
        val cumulativePct: Double?
            get() = if (basisTotal != null && basisTotal > 0 && totalPnl != null) {
                totalPnl * 100.0 / basisTotal
            } else null
    }

    fun returns(performance: JSONObject?): Returns {
        val rows = performance?.optJSONArray("by_day") ?: JSONArray()
        val points = ArrayList<ReturnPoint>()
        for (row in rows.objects()) {
            val day = textOf(row, "day") ?: continue
            points.add(ReturnPoint(day, longOf(row, "pnl"), longOf(row, "basis")))
        }
        val sorted = points.sortedBy { it.day }
        fun sum(last: Int?): Long? {
            val slice = if (last == null) sorted else sorted.takeLast(last)
            if (slice.isEmpty() || slice.any { it.pnl == null }) return null
            return slice.sumOf { it.pnl ?: 0L }
        }
        val basisTotal = if (sorted.isEmpty() || sorted.any { it.basis == null }) null else sorted.sumOf { it.basis ?: 0L }
        return Returns(
            dayLabel = sorted.lastOrNull()?.day,
            dayPnl = sorted.lastOrNull()?.pnl,
            weekPnl = sum(5),
            monthPnl = sum(20),
            totalPnl = sum(null),
            basisTotal = basisTotal,
            settledDays = sorted.count { it.pnl != null },
            points = sorted
        )
    }

    /** 모델별 판단과 다음 거래일 종가 변화 — 미매수 상승률을 실현손익으로 쓰지 않는다. */
    class ModelStat(
        val id: String,
        val votes: Int,
        val avgScore: Double?,
        val buyVotes: Int,
        val known: Int,
        val up: Int,
        val avgChange: Double?
    )

    fun modelStats(performance: JSONObject?): List<ModelStat> {
        val rows = performance?.optJSONArray("reviews")?.objects() ?: return emptyList()
        val out = ArrayList<ModelStat>()
        for (id in listOf("GPT", "GEMINI", "TAEKONG")) {
            val scores = ArrayList<Long>()
            var buys = 0
            val changes = ArrayList<Double>()
            for (row in rows) {
                val model = objOf(objOf(row, "models"), id) ?: continue
                longOf(model, "score")?.let { scores.add(it) }
                val verdict = verdictOf(model)
                if (verdict != null && (verdict.contains("매수") || verdict.equals("BUY", true))) buys++
                row.num("next_close_change")?.takeIf { it.isFinite() }?.let { changes.add(it) }
            }
            out.add(
                ModelStat(
                    id = id,
                    votes = scores.size,
                    avgScore = if (scores.isEmpty()) null else scores.average(),
                    buyVotes = buys,
                    known = changes.size,
                    up = changes.count { it > 0 },
                    avgChange = if (changes.isEmpty()) null else changes.average()
                )
            )
        }
        return out
    }

    /** 검색기(1~6호)별 포착 수와 AI 판단 결과. 중복 포착은 각 검색기에 포함한다. */
    class SearcherStat(
        val unit: Int,
        val label: String,
        val captured: Int,
        val analyzed: Int,
        val judged: Int,
        val known: Int,
        val up: Int,
        val avgChange: Double?
    )

    fun searcherStats(scan: GemsScan.ClosingScan?, reviews: List<JSONObject>): List<SearcherStat> {
        val out = ArrayList<SearcherStat>()
        val rows = scan?.rows ?: emptyList()
        val shortlisted = scan?.shortlisted ?: emptySet()
        for (unit in 1..6) {
            val bit = GemsScan.bitOf(unit)
            val picked = rows.filter { it.bits and bit != 0 }
            val codes = picked.map { it.code }.toSet()
            val judged = reviews.filter { it.str("symbol") in codes }
            val changes = judged.mapNotNull { it.num("next_close_change")?.takeIf { v -> v.isFinite() } }
            out.add(
                SearcherStat(
                    unit = unit,
                    label = unit.toString() + "호",
                    captured = picked.size,
                    analyzed = picked.count { it.code in shortlisted },
                    judged = judged.count { row -> objOf(row, "models")?.let { m ->
                        listOf("GPT", "GEMINI").all { longOf(objOf(m, it), "score") != null }
                    } == true },
                    known = changes.size,
                    up = changes.count { it > 0 },
                    avgChange = if (changes.isEmpty()) null else changes.average()
                )
            )
        }
        return out
    }

    // ------------------------------------------------------------ 매수 진행·가격 보류·사후 변화 (v4.9.2)

    /**
     * 한 판단의 신원 — `system.buy_progress`·`performance.price_watch`·`performance.price_followup`
     * 세 목록의 공통 키다.
     *
     * 같은 종목이라도 장전(`PRE`)과 장중(`INTRADAY`)은 **다른 판단**이라 [key] 에 시간대를 넣는다.
     * `review_id` 가 없으면 앱이 임의로 합치지 않고 날짜·시간대·종목으로만 구분한다(계약: 임의 병합 금지).
     */
    class Review(val reviewId: String?, val day: String?, val phase: String?, val symbol: String?) {
        val key: String
            get() = reviewId?.takeIf { it.isNotBlank() }
                ?: listOf(day.orEmpty(), phase.orEmpty(), symbol.orEmpty()).joinToString("|")
        val phaseText: String get() = phaseLabel(phase)
        /** 화면에 적는 짧은 판단 ID — 없으면 `미수신`. */
        val shortId: String get() = reviewId?.takeIf { it.length >= 8 }?.take(10) ?: "미수신"
    }

    private val DAY = Regex("\\d{4}-\\d{2}-\\d{2}")
    private val CODE = Regex("[A-Z0-9]{6}")

    private fun reviewOf(row: JSONObject): Review = Review(
        reviewId = textOf(row, "review_id"),
        day = textOf(row, "day")?.takeIf { DAY.matches(it) },
        phase = textOf(row, "phase")?.uppercase(Locale.ROOT)?.takeIf { it == "PRE" || it == "INTRADAY" },
        symbol = textOf(row, "symbol")?.uppercase(Locale.ROOT)?.takeIf { CODE.matches(it) }
    )

    /** 계약의 세 가지 `qty_status` — ESTIMATE 만 수량이 있고 UNKNOWN·NOT_APPLICABLE 은 null + 사유다. */
    class Qty(
        val status: String?,
        val reason: String?,
        val first: Long?,
        val total: Long?,
        val referencePrice: Long?,
        val basis: String?
    )

    private fun qtyOf(row: JSONObject): Qty {
        val status = textOf(row, "qty_status")?.uppercase(Locale.ROOT)
        // UNKNOWN(계좌 대조·한도 미확인)·NOT_APPLICABLE(진입 대상 밖)은 수량이 '없는' 것이 맞다.
        val counted = status != "UNKNOWN" && status != "NOT_APPLICABLE"
        return Qty(
            status = status,
            reason = textOf(row, "qty_reason"),
            first = if (counted) longOf(row, "first_qty") else null,
            total = if (counted) longOf(row, "total_qty") else null,
            referencePrice = moneyOf(row, "reference_price"),
            basis = textOf(row, "price_basis")?.uppercase(Locale.ROOT)
        )
    }

    /** `buy_progress` 한 줄 — 진입 목록에 포함돼도 주문·체결이 아니다. */
    class Progress(
        val review: Review,
        val name: String?,
        val scores: Map<String, Long?>,
        val score: Double?,
        val state: String?,
        val entryAllowed: Boolean?,
        val status: String?,
        val buyLow: Long?,
        val buyHigh: Long?,
        val qty: Qty
    )

    /**
     * `system.buy_progress` — [rows] 가 `null` 이면 **미수신**(키 없음·null, 0건과 다르다),
     * 빈 목록이면 정상 조회 결과 0건이다.
     */
    class ProgressFeed(val at: String?, val rows: List<Progress>?, val skipped: Int) {
        val received: Boolean get() = rows != null
        val empty: Boolean get() = rows != null && rows.isEmpty()
    }

    private fun scoresOf(row: JSONObject): Map<String, Long?> {
        val out = linkedMapOf<String, Long?>("GPT" to null, "GEMINI" to null, "TAEKONG" to null)
        val node = objOf(row, "scores") ?: return out
        for (key in node.keys()) {
            val id = when (key.trim().uppercase(Locale.ROOT)) {
                "GPT" -> "GPT"
                "GEMINI" -> "GEMINI"
                "TAEKONG" -> "TAEKONG"
                else -> null
            } ?: continue
            out[id] = longOf(node, key)
        }
        return out
    }

    fun progress(system: JSONObject?): ProgressFeed {
        if (system == null) return ProgressFeed(null, null, 0)
        val at = textOf(system, "buy_progress_at")
        if (!system.has("buy_progress")) return ProgressFeed(at, null, 0)
        val node = system.opt("buy_progress")
        if (node == null || node == JSONObject.NULL) return ProgressFeed(at, null, 0)
        val array = node as? JSONArray ?: return ProgressFeed(at, null, 1)
        val rows = ArrayList<Progress>()
        var skipped = 0
        for (row in array.objects()) {
            val item: Progress? = runCatching {
                val review = reviewOf(row)
                if (review.symbol == null) return@runCatching null
                Progress(
                    review = review,
                    name = textOf(row, "name"),
                    scores = scoresOf(row),
                    score = row.num("score"),
                    state = textOf(row, "state"),
                    entryAllowed = boolOf(row, "entry_allowed"),
                    status = textOf(row, "status"),
                    buyLow = moneyOf(row, "buy_low"),
                    buyHigh = moneyOf(row, "buy_high"),
                    qty = qtyOf(row)
                )
            }.getOrNull()
            if (item == null) skipped++ else rows.add(item)
        }
        return ProgressFeed(at, rows, skipped)
    }

    /** 판단 시점 가격과 다음 거래일 종가 — 미확정이면사후 값 네 칸이 모두 null 이다. */
    class Mark(
        val price: Long?,
        val laterDay: String?,
        val laterPrice: Long?,
        val changeKrw: Long?,
        val changePct: Double?
    ) {
        val decided: Boolean get() = laterDay != null && laterPrice != null
    }

    private fun markOf(row: JSONObject): Mark {
        val day = textOf(row, "later_day")?.takeIf { DAY.matches(it) }
        val later = moneyOf(row, "later_price")
        val decided = day != null && later != null
        return Mark(
            price = moneyOf(row, "price"),
            laterDay = if (decided) day else null,
            laterPrice = if (decided) later else null,
            changeKrw = if (decided) longOf(row, "change_krw") else null,
            changePct = if (decided) row.num("change_pct") else null
        )
    }

    /**
     * `performance.price_watch` 한 줄 — 점수는 통과했지만 공통 매수 구간을 만들지 못한 후보다.
     * [inverted] 면 하단 최댓값이 상단 최솟값 이상이라 공통 가격이 없다 — **정렬해 구간으로 만들지 않는다.**
     */
    class Watch(
        val review: Review,
        val name: String?,
        val score: Double?,
        val maxLow: Long?,
        val minHigh: Long?,
        val mark: Mark
    ) {
        val inverted: Boolean get() = maxLow != null && minHigh != null && maxLow >= minHigh
    }

    /** `performance.price_followup` 한 줄 — 판단별 outcome 과 사후 가격 변화. */
    class Followup(val review: Review, val name: String?, val outcome: String?, val mark: Mark)

    /** 키가 없거나 `null` 이면 `null`(미수신), 배열이면 그 목록(빈 배열 = 0건). */
    private fun arrayOf(node: JSONObject?, key: String): JSONArray? {
        if (node == null || !node.has(key)) return null
        val value = node.opt(key) ?: return null
        if (value == JSONObject.NULL) return null
        return value as? JSONArray
    }

    fun watch(performance: JSONObject?): List<Watch>? {
        val array = arrayOf(performance, "price_watch") ?: return null
        val out = ArrayList<Watch>()
        for (row in array.objects()) {
            runCatching {
                val review = reviewOf(row)
                if (review.symbol == null) return@runCatching
                out.add(
                    Watch(
                        review = review,
                        name = textOf(row, "name"),
                        score = row.num("score"),
                        maxLow = moneyOf(row, "max_low"),
                        minHigh = moneyOf(row, "min_high"),
                        mark = markOf(row)
                    )
                )
            }
        }
        return out
    }

    fun followup(performance: JSONObject?): List<Followup>? {
        val array = arrayOf(performance, "price_followup") ?: return null
        val out = ArrayList<Followup>()
        for (row in array.objects()) {
            runCatching {
                val review = reviewOf(row)
                if (review.symbol == null) return@runCatching
                out.add(
                    Followup(
                        review = review,
                        name = textOf(row, "name"),
                        outcome = textOf(row, "outcome"),
                        mark = markOf(row)
                    )
                )
            }
        }
        return out
    }

    /** 후보 한 줄의 모델별 `chase_cap`(절대상한) — 값이 있는 모델만. */
    fun chaseCaps(candidate: JSONObject?): List<Pair<String, Long>> {
        val models = objOf(candidate, "models") ?: return emptyList()
        val out = ArrayList<Pair<String, Long>>()
        for (id in listOf("GPT", "GEMINI", "TAEKONG")) {
            val cap = longOf(objOf(models, id), "chase_cap") ?: continue
            out.add(id to cap)
        }
        return out
    }

    // 화면 표기 — 없는 값은 `--`·사유이고 0 으로 채우지 않는다.

    fun wonText(value: Long?): String = if (value == null) "--" else GemsJson.group(value) + "원"

    fun qtyText(qty: Qty): String {
        val reason = qty.reason?.takeIf { it.isNotBlank() }
        return when (qty.status) {
            "UNKNOWN" -> "수량 미확인" + (reason?.let { " · " + it } ?: " · 계좌 대조·한도 확인 전")
            "NOT_APPLICABLE" -> "진입 대상 밖"
            else -> {
                if (qty.first == null && qty.total == null) {
                    "수량 미수신" + (reason?.let { " · " + it } ?: "")
                } else {
                    "예상 1차 " + (qty.first?.toString() ?: "--") + "주 / 총 " +
                        (qty.total?.toString() ?: "--") + "주" + (reason?.let { " · " + it } ?: "")
                }
            }
        }
    }

    fun basisText(basis: String?): String = when (basis) {
        "TRADE" -> "구간 내 체결가 기준"
        "PLAN_HIGH" -> "구간 상단 기준"
        null -> "기준가 미수신"
        else -> basis
    }

    /** 검색기 이름(`dante_256` …)을 `1호` 로 — 화면·집계가 같은 말을 쓰게. */
    fun unitLabel(raw: String?): String? {
        val value = raw?.trim() ?: return null
        val index = listOf(
            "dante_256", "dante_rice_bowl_stage3", "dante_pullback",
            "dante_ma_strike", "dante_gonguri", "NEWS_ONLY", "news_only"
        ).indexOf(value)
        return if (index >= 0) (index + 1).toString() + "호" else value
    }
}

/**
 * 부분 전송 병합 (v4.9.0).
 *
 * 오라클 중계는 이미 섹션 단위로 병합해 두지만, 집 PC 가 **일부 섹션만** 올리거나
 * 섹션 안의 일부 칸만 채워 보내면 앱이 그 순간 받은 것만 그려 나머지가 사라진다.
 * 여기서는 **이번에 오지 않은 섹션·칸은 직전에 받은 값을 그대로 남긴다**(값을 지어내지 않는다).
 *
 *  - 섹션이 아예 없거나 `null` 이면 직전 본문을 쓴다.
 *  - `system` 은 `system`·`capital` 객체의 **없는 키만** 직전 값으로 채우고, `units` 가 없으면 직전 배열을 쓴다.
 *    `funnel`·`usage`·`live_scan` 은 오라클이 2단계로 병합하지만, 앱에서도 없는 칸을 채운다.
 *  - `account` 는 `account`·`orders`·`fills`·`positions` 키가 없을 때만 직전 값을 쓴다.
 *  - 값이 `null` 로 **명시된** 칸은 '확인 불가'라는 뜻이므로 직전 값으로 덮지 않는다.
 */
internal object GemsMerge {

    fun relay(previous: GemsJson.Relay?, next: GemsJson.Relay): GemsJson.Relay {
        if (previous == null) return next
        val sections = LinkedHashMap<String, String>()
        val carried = LinkedHashSet<String>()
        val carriedFields = LinkedHashSet<String>()
        for (name in GemsJson.RELAY_SECTIONS) {
            val incoming = next.section(name)
            val prior = previous.section(name)
            when {
                incoming == null && prior != null -> {
                    sections[name] = prior
                    carried.add(name)
                }
                incoming == null -> Unit
                prior == null -> sections[name] = incoming
                name == "system" -> sections[name] = mergeSystem(prior, incoming, carriedFields)
                name == "account" -> sections[name] = mergeObjectKeys(prior, incoming, ACCOUNT_KEYS)
                // v4.9.2 — 판단별 가격 목록(price_watch·price_followup)도 부분 전송에서 지우지 않는다.
                name == "performance" -> sections[name] = mergePerformance(prior, incoming, carriedFields)
                else -> sections[name] = incoming
            }
        }
        // 계약 밖 새 섹션은 그대로 둔다(설정 화면이 개수를 보여 준다).
        for ((name, body) in next.sections) if (!sections.containsKey(name)) sections[name] = body
        val sectionAt = LinkedHashMap<String, String?>()
        sectionAt.putAll(previous.sectionAt)
        sectionAt.putAll(next.sectionAt.filterValues { it != null })
        return GemsJson.Relay(
            ok = next.ok,
            error = next.error,
            code = next.code,
            version = next.version,
            updatedAt = next.updatedAt,
            source = next.source ?: previous.source,
            sections = sections,
            missing = GemsJson.RELAY_SECTIONS.filter { !sections.containsKey(it) || sections[it] == null },
            sectionAt = sectionAt,
            scores = if (next.scores.rows.isNotEmpty() || next.scores.updatedAt != null) next.scores else previous.scores,
            carried = carried,
            carriedFields = carriedFields,
            // v4.9.4 — 게이트웨이 연결 상태는 지금 응답의 스냅샷 값만 쓴다(오래된 연결 상태를 이어 붙이지 않는다).
            gateway = next.gateway
        )
    }

    private val ACCOUNT_KEYS = listOf("account", "orders", "fills", "positions")

    /** v4.9.2 — 판단별 가격 목록은 섹션째가 아니라 칸째로 남긴다. */
    private val PERFORMANCE_KEYS = listOf("summary", "by_day", "reviews", "price_watch", "price_followup")

    /** v4.9.2 — 진입 목록·갱신 시각은 PC 가 아직 계산하지 못해 `null` 을 보내도 직전 값을 남긴다. */
    private val PROGRESS_KEYS = listOf("buy_progress", "buy_progress_at")

    /**
     * `null` 은 '이번에는 계산 전'이라는 뜻이다 — 직전에 받은 값이 있으면 그대로 쓰고
     * [into] 에 칸 이름을 남겨 화면이 '이전 수신'으로 구분하게 한다.
     * 금액(`capital`)에는 쓰지 않는다: 대조 전 `null` 은 '확인 불가'라 되살리면 거짓 금액이 된다.
     */
    private fun carryNull(a: JSONObject, b: JSONObject, keys: List<String>, prefix: String, into: MutableSet<String>) {
        for (key in keys) {
            if (!b.has(key) || !b.isNull(key)) continue
            if (!a.has(key) || a.isNull(key)) continue
            b.put(key, a.opt(key))
            into.add(prefix + key)
        }
    }

    private fun mergePerformance(prior: String, next: String, carriedFields: MutableSet<String>): String = runCatching {
        val a = JSONObject(prior)
        val b = JSONObject(next)
        for (key in PERFORMANCE_KEYS) {
            val priorHas = a.has(key) && !a.isNull(key)
            val nextHas = b.has(key) && !b.isNull(key)
            if (nextHas || !priorHas) continue
            b.put(key, a.opt(key))
            carriedFields.add("performance." + key)
        }
        b.toString()
    }.getOrDefault(next)

    private fun mergeObjectKeys(prior: String, next: String, keys: List<String>): String = runCatching {
        val a = JSONObject(prior)
        val b = JSONObject(next)
        for (key in keys) {
            // 이번 응답에 키가 있으면 그 값(명시된 null 포함)이 정답이다. 없을 때만 직전 값을 쓴다.
            if (b.has(key) || !a.has(key)) continue
            b.put(key, a.opt(key))
        }
        b.toString()
    }.getOrDefault(next)

    /**
     * `system` 섹션 — `{system:{…}, units:[…], capital:{…}}`.
     * 안쪽 `system` 의 `funnel`·`usage`·`live_scan` 은 그 안에서 한 번 더 없는 칸을 채운다.
     */
    private fun mergeSystem(prior: String, next: String, carriedFields: MutableSet<String>): String = runCatching {
        val a = JSONObject(prior)
        val b = JSONObject(next)
        // 안쪽 system 객체
        val aCore = a.optJSONObject("system")
        val bCore = b.optJSONObject("system")
        if (aCore != null && bCore != null) {
            for (key in aCore.keys()) {
                if (bCore.has(key)) continue
                bCore.put(key, aCore.opt(key))
            }
            carryNull(aCore, bCore, PROGRESS_KEYS, "system.", carriedFields)
            for (key in listOf("funnel", "usage", "live_scan")) {
                val priorNode = aCore.optJSONObject(key) ?: continue
                val nextNode = bCore.optJSONObject(key) ?: continue
                for (sub in priorNode.keys()) {
                    if (nextNode.has(sub)) continue
                    nextNode.put(sub, priorNode.opt(sub))
                }
            }
            b.put("system", bCore)
        } else if (bCore == null && aCore != null) {
            b.put("system", aCore)
        }
        // units 배열 — 이번에 없으면 직전 배열
        if (!b.has("units") && a.has("units")) {
            b.put("units", a.opt("units"))
        }
        // capital 객체 — 없는 키만 채운다(명시된 null 은 '확인 불가'라 그대로 둔다)
        val aCap = a.optJSONObject("capital")
        val bCap = b.optJSONObject("capital")
        if (aCap != null && bCap != null) {
            for (key in aCap.keys()) {
                if (bCap.has(key)) continue
                bCap.put(key, aCap.opt(key))
            }
            b.put("capital", bCap)
        } else if (bCap == null && aCap != null) {
            b.put("capital", aCap)
        }
        b.toString()
    }.getOrDefault(next)

    /** 직전 스냅샷을 파일에 남길 때 쓰는 모양 — `GemsJson.relay()` 가 다시 읽는 형식 그대로. */
    fun encode(relay: GemsJson.Relay): String {
        val root = JSONObject()
        root.put("ok", true)
        relay.version?.let { root.put("relayVersion", it) }
        relay.updatedAt?.let { root.put("updatedAt", it) }
        relay.source?.let { root.put("source", it) }
        val sections = JSONObject()
        for ((name, body) in relay.sections) {
            val value = runCatching { JSONObject(body) as Any }
                .recoverCatching { JSONArray(body) as Any }
                .getOrNull() ?: continue
            sections.put(name, value)
        }
        root.put("sections", sections)
        val meta = JSONObject()
        val at = JSONObject()
        for ((name, time) in relay.sectionAt) {
            if (time == null) continue
            at.put(name, JSONObject().put("updatedAt", time))
        }
        meta.put("sections", at)
        root.put("meta", meta)
        return root.toString()
    }
}
