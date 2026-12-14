package com.taekyeong.phonelink

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat

/**
 * GEMS 탭 (v4.6.0) — PC 게이트웨이(`gems-quant` `mobile_gateway/`)의 **읽기 전용**
 * 화면과, 링콩 워크스페이스(노르 방)로 넘기는 다리.
 *
 * 화면 구성 (위에서 아래로)
 *  1. 게이트웨이 상태 — 주소·마지막 확인·오류 사유
 *  2. 긴급정지 — `halt_latched`/`kill_state` 확인 + 제어 자리([GemsControl])
 *  3. 자금 — 운용한도·투입·예약·사용가능·오늘/누적 실현손익·비용 계약 상태
 *  4. 보유 포지션
 *  5. 1~6호 호기 상태 — 상태·마지막 판단·차단 사유·미체결·오늘 체결·오늘 손익
 *  6. 검색 후보 — 종목·검색기·신호, [근거]·[3인 합의]·[링콩에 묻기]
 *  7. 6호 뉴스 — [링콩에 묻기]
 *  8. 주문·체결
 *  9. GEMS 설정(주소·Bearer 토큰·제어 자리)
 *
 * 규칙: 값이 없으면 `--`, 사유는 서버가 준 코드 그대로. 숫자를 앱이 만들지 않는다.
 * 새로 고침이 실패해도 지난 값을 지우지 않고, 실패 사유를 위에 한 줄로 남긴다.
 */
class GemsPanel(private val host: GemsHost) {

    interface GemsHost {
        fun gemsToast(text: String)
        /** 종목·근거 요약을 링콩 워크스페이스 방으로 보낸다. */
        fun gemsHandoff(text: String)
    }

    /** 한 번 읽은 값 묶음. 실패한 칸은 null 이고 [errors] 에 사유가 남는다. */
    class Snapshot(
        val funding: GemsJson.Fund?,
        val positions: GemsJson.Positions?,
        val units: GemsJson.Units?,
        val candidates: GemsJson.Candidates?,
        val news: GemsJson.NewsFeed?,
        val orders: List<GemsJson.Order>,
        val orderStatus: String?,
        val orderReasons: List<String>,
        val fills: List<GemsJson.Fill>,
        val fillStatus: String?,
        val fillReasons: List<String>,
        val stop: GemsJson.Stop,
        val errors: List<String>,
        val atMillis: Long
    )

    private var statusView: TextView? = null
    private var body: LinearLayout? = null
    private var snapshot: Snapshot? = null
    private var loading = false
    private var showFills = false

    fun bind(status: TextView, body: LinearLayout) {
        statusView = status
        this.body = body
    }

    fun attached(): Boolean = body != null

    // ------------------------------------------------------------ 읽기

    /** 게이트웨이에서 필요한 것을 모두 읽어 화면을 다시 그린다. 네트워크는 백그라운드. */
    fun refresh(activity: Activity, force: Boolean = false) {
        if (loading) return
        if (!force && snapshot != null && System.currentTimeMillis() - snapshot!!.atMillis < 5_000L) {
            render(activity)
            return
        }
        loading = true
        val ctx = activity.applicationContext
        Bg.start("gems-refresh") {
            val errors = ArrayList<String>()
            fun <T> read(path: String, label: String, parse: (String) -> T?): T? {
                val res = GemsApi.get(ctx, path)
                if (!res.ok) {
                    errors.add(label + ": " + (res.error ?: "읽지 못했습니다"))
                    return null
                }
                return try {
                    parse(res.body)
                } catch (t: Throwable) {
                    errors.add(label + ": 응답을 해석하지 못했습니다")
                    null
                }
            }

            val funding = read(GemsApi.CAPITAL, "자금") { GemsJson.funding(it) }
            val positions = read(GemsApi.POSITIONS, "보유 포지션") { GemsJson.positions(it) }
            val units = read(GemsApi.UNITS, "호기 상태") { GemsJson.units(it) }
            val candidates = read(GemsApi.CANDIDATES, "검색 후보") { GemsJson.candidates(it) }
            val news = read(GemsApi.NEWS, "뉴스") { GemsJson.news(it, 12) }
            val ordersRes = GemsApi.get(ctx, GemsApi.ORDERS)
            val orders = if (ordersRes.ok) GemsJson.orders(ordersRes.body) else emptyList()
            if (!ordersRes.ok) errors.add("주문: " + (ordersRes.error ?: "읽지 못했습니다"))
            val fillsRes = GemsApi.get(ctx, GemsApi.FILLS)
            val fills = if (fillsRes.ok) GemsJson.fills(fillsRes.body) else emptyList()
            if (!fillsRes.ok) errors.add("체결: " + (fillsRes.error ?: "읽지 못했습니다"))
            val stopRes = GemsApi.get(ctx, GemsApi.STOP)
            val stop = if (stopRes.ok) GemsJson.stop(stopRes.body) else GemsJson.stopError(stopRes.error)

            val next = Snapshot(
                funding = funding,
                positions = positions,
                units = units,
                candidates = candidates,
                news = news,
                orders = orders,
                orderStatus = GemsJson.ledgerStatus(ordersRes.body, "internal_orders_meta"),
                orderReasons = GemsJson.ledgerReasons(ordersRes.body, "internal_orders_meta"),
                fills = fills,
                fillStatus = GemsJson.ledgerStatus(fillsRes.body, "internal_fills_meta"),
                fillReasons = GemsJson.ledgerReasons(fillsRes.body, "internal_fills_meta"),
                stop = stop,
                errors = errors,
                atMillis = System.currentTimeMillis()
            )
            loading = false
            Prefs.setGemsSyncAt(ctx, next.atMillis)
            activity.runOnUiThread {
                snapshot = next
                render(activity)
            }
        }
    }

    // ------------------------------------------------------------ 그리기

    fun render(activity: Activity) {
        val box = body ?: return
        val view = statusView ?: return
        val data = snapshot
        box.removeAllViews()
        if (data == null) {
            view.text = "GEMS 연결 확인 중…"
            box.addView(note(activity, "PC 게이트웨이에서 자금·호기·후보를 읽어 옵니다."))
            return
        }
        val base = GemsApi.base(activity)
        val whenText = GemsJson.clock(java.time.Instant.ofEpochMilli(data.atMillis).toString())
        val problem = data.errors.isNotEmpty()
        view.text = buildString {
            append(if (problem) "⚠ " else "GEMS · ")
            append(GemsJson.summaryLine(data.funding, data.units, data.positions, data.stop))
            append("\n")
            append(base)
            append(" · 확인 ").append(whenText ?: "--")
            if (!GemsApi.configured(activity)) append("\nBearer 토큰이 없습니다 · 설정에서 넣어 주세요 (401 이면 token)")
        }
        view.setTextColor(color(activity, if (problem) R.color.danger else R.color.text_dim))
        if (data.errors.isNotEmpty()) {
            box.addView(note(activity, data.errors.take(4).joinToString("\n")))
        }

        box.addView(section(activity, "긴급정지", "PC 가 마지막으로 기록한 상태"))
        box.addView(stopCard(activity, data.stop))

        box.addView(section(activity, "자금", "운용한도 100만 원 · PC 계약 기준"))
        box.addView(fundingCard(activity, data.funding))

        box.addView(section(activity, "보유 포지션", "GEMS R3 포지션 기준"))
        box.addView(positionsCard(activity, data.positions))

        box.addView(section(activity, "1~6호 호기", "1호 256 · 2호 밥그릇 3단계 · 3호 눌림목 · 4호 이평선 타점 · 5호 공구리 · 6호 뉴스 단독"))
        box.addView(unitsCard(activity, data.units))

        box.addView(section(activity, "검색 후보", "1~5호 검색기 · 누르면 3인 합의를 봅니다"))
        box.addView(candidatesCard(activity, data.candidates))

        box.addView(section(activity, "뉴스", "6호 뉴스 단독 · 최근 12건"))
        box.addView(newsCard(activity, data.news))

        box.addView(section(activity, "주문 · 체결", "R3 원장 우선, 옛 기록은 중복 없이"))
        box.addView(ledgerCard(activity, data))

        box.addView(section(activity, "GEMS 설정", "주소·토큰은 폰에만 저장합니다"))
        box.addView(settingsCard(activity))
    }

    // ------------------------------------------------------------ 카드들

    private fun stopCard(activity: Activity, stop: GemsJson.Stop): View {
        val card = card(activity)
        val latched = stop.haltLatched
        val head = when (latched) {
            true -> "긴급정지 걸림 (FULL_STOP)"
            false -> "긴급정지 없음"
            null -> "긴급정지 상태 미확인"
        }
        card.addView(titleRow(activity, head, when (latched) {
            true -> R.color.danger
            false -> R.color.primary
            else -> R.color.text_dim
        }))
        if (stop.error != null) {
            card.addView(note(activity, "사유: " + stop.error))
        }
        stop.mode?.let { card.addView(line(activity, "등록 모드", it)) }
        stop.killState?.let { card.addView(line(activity, "kill 상태", it, GemsJson.tone(it))) }
        stop.registered?.let { card.addView(line(activity, "기기 등록", if (it) "등록됨" else "등록 안 됨")) }
        stop.operational?.let { card.addView(line(activity, "운영 사용", if (it) "가능" else "불가")) }
        GemsJson.clock(stop.latchedAt)?.let { card.addView(line(activity, "걸린 시각", it)) }
        stop.reason?.let { card.addView(line(activity, "사유", it)) }
        card.addView(buttonRow(activity, listOf("긴급정지 제어" to { showControlDialog(activity) })))
        card.addView(note(activity, "이 화면은 확인만 합니다 · 요청을 보내지 않습니다 (" + GemsControl.status(activity).label + ")"))
        return card
    }

    private fun fundingCard(activity: Activity, fund: GemsJson.Fund?): View {
        val card = card(activity)
        if (fund == null) {
            card.addView(note(activity, "자금 응답을 받지 못했습니다 · ↻ 로 다시 시도하세요"))
            return card
        }
        card.addView(titleRow(activity, "한도 " + GemsJson.won(fund.capKrw), R.color.text))
        if (fund.capUnverified) {
            card.addView(note(activity, "운용한도는 PC 활성 기록의 정책값입니다 · SEMANTICS_UNVERIFIED (서명 검증은 PC 몫)"))
        }
        card.addView(line(activity, "투입", GemsJson.won(fund.investedKrw)))
        card.addView(line(activity, "미체결 예약", GemsJson.won(fund.reservedKrw)))
        card.addView(line(activity, "사용 가능", GemsJson.won(fund.availableKrw), toneOf(fund.availableKrw)))
        if (fund.availableReason != null) card.addView(note(activity, "사용 가능 사유: " + fund.availableReason))
        card.addView(line(activity, "오늘 실현손익", GemsJson.signedWon(fund.realizedToday), pnlTone(fund.realizedToday)))
        card.addView(line(activity, "누적 실현손익", GemsJson.signedWon(fund.realizedCumulative), pnlTone(fund.realizedCumulative)))
        card.addView(line(activity, "예수금", GemsJson.won(fund.brokerCash)))
        card.addView(line(activity, "주문가능", GemsJson.won(fund.buyingPower)))
        fund.costContract?.let { card.addView(line(activity, "비용 계약", it, GemsJson.tone(it))) }
        card.addView(note(activity, "상태 " + fund.status + reasons(fund.reasons) + " · 기준 " + (GemsJson.clock(fund.asOf) ?: "--")))
        return card
    }

    private fun positionsCard(activity: Activity, positions: GemsJson.Positions?): View {
        val card = card(activity)
        if (positions == null) {
            card.addView(note(activity, "보유 포지션을 받지 못했습니다"))
            return card
        }
        if (positions.items.isEmpty()) {
            card.addView(note(activity, if (positions.status == "UNAVAILABLE") "보유 포지션 원장을 읽지 못했습니다" else "보유 포지션 없음"))
            card.addView(note(activity, "상태 " + positions.status + reasons(positions.reasons)))
            return card
        }
        for (row in positions.items) {
            val head = (row.name ?: row.symbol) + " (" + row.symbol + ")"
            card.addView(titleRow(activity, head, R.color.text))
            card.addView(line(activity, "수량 · 평균", GemsJson.qty(row.quantity) + " · " + GemsJson.won(row.averagePrice)))
            card.addView(line(activity, "현재가 · 평가", GemsJson.won(row.currentPrice) + " · " + GemsJson.won(row.marketValue)))
            card.addView(line(activity, "평가손익", GemsJson.signedWon(row.unrealizedPnl), pnlTone(row.unrealizedPnl)))
        }
        card.addView(note(activity, "상태 " + positions.status + reasons(positions.reasons)))
        return card
    }

    private fun unitsCard(activity: Activity, units: GemsJson.Units?): View {
        val card = card(activity)
        if (units == null) {
            card.addView(note(activity, "호기 상태를 받지 못했습니다"))
            return card
        }
        if (units.items.isEmpty()) {
            card.addView(note(activity, "응답에 호기가 없습니다 · UNIT_NOT_REPORTED (0/IDLE 로 추정하지 않습니다)"))
        }
        for (unit in units.items) {
            val head = unit.unitId + " · " + unit.strategyName + " · " + unit.status
            card.addView(titleRow(activity, head, toneColor(activity, GemsJson.tone(unit.status))))
            unit.lastDecision?.let {
                val at = GemsJson.clock(unit.lastDecisionAt)
                card.addView(line(activity, "마지막 판단", it + (at?.let { a -> " · $a" } ?: "")))
            }
            if (unit.blockReasons.isNotEmpty()) {
                card.addView(line(activity, "차단 사유", unit.blockReasons.take(3).joinToString(", "), "BAD"))
            }
            card.addView(
                line(
                    activity, "미체결 · 오늘 체결",
                    // 미체결 건수도 null 이면 -- 다. 못 받은 값을 0건으로 보이지 않게 한다.
                    (unit.openOrders?.let { GemsJson.group(it) + "건" } ?: "--") +
                        " · " + GemsJson.qty(unit.filledQtyToday)
                )
            )
            card.addView(line(activity, "오늘 실현손익", GemsJson.signedWon(unit.realizedPnlToday), pnlTone(unit.realizedPnlToday)))
            if ((unit.openPositionQty ?: 0L) > 0L) {
                card.addView(line(activity, "보유 수량", GemsJson.qty(unit.openPositionQty)))
            }
        }
        card.addView(
            note(
                activity,
                "상태 " + units.status + " · " + (units.semantics ?: "GATEWAY_DERIVED") +
                    " · 기준 " + (GemsJson.clock(units.sourceAsOf) ?: "--") + reasons(units.reasons)
            )
        )
        return card
    }

    private fun candidatesCard(activity: Activity, candidates: GemsJson.Candidates?): View {
        val card = card(activity)
        if (candidates == null) {
            card.addView(note(activity, "후보를 받지 못했습니다"))
            return card
        }
        if (candidates.items.isEmpty()) {
            card.addView(note(activity, "지금 승격된 후보가 없습니다 · 상태 " + candidates.status + reasons(candidates.reasons)))
            return card
        }
        for (candidate in candidates.items.take(12)) {
            val head = (candidate.name ?: candidate.symbol) + " (" + candidate.symbol + ")"
            card.addView(titleRow(activity, head, R.color.text))
            val meta = ArrayList<String>()
            candidate.searchers.firstOrNull()?.let { meta.add("검색기 " + it) }
            candidate.lane?.let { meta.add(it) }
            candidate.signalStatus?.let { meta.add("신호 " + it) }
            GemsJson.clock(candidate.observedAt)?.let { meta.add(it) }
            if (meta.isNotEmpty()) card.addView(note(activity, meta.joinToString(" · ")))
            card.addView(
                buttonRow(
                    activity,
                    listOf(
                        "근거" to { openEvidence(activity, candidate) },
                        "3인 합의" to { openConsensus(activity, candidate) },
                        "링콩에 묻기" to { handoff(candidate) }
                    )
                )
            )
        }
        card.addView(note(activity, "상태 " + candidates.status + reasons(candidates.reasons)))
        return card
    }

    private fun newsCard(activity: Activity, feed: GemsJson.NewsFeed?): View {
        val card = card(activity)
        if (feed == null) {
            card.addView(note(activity, "뉴스를 받지 못했습니다"))
            return card
        }
        if (feed.items.isEmpty()) {
            card.addView(note(activity, "뉴스가 없습니다 · 상태 " + feed.status + reasons(feed.reasons)))
            return card
        }
        for (item in feed.items) {
            card.addView(titleRow(activity, item.title, R.color.text))
            val meta = ArrayList<String>()
            item.sourceName?.let { meta.add(it) }
            GemsJson.clock(item.publishedAt)?.let { meta.add(it) }
            item.symbol?.let { meta.add(it) }
            item.category?.let { meta.add(it) }
            if (meta.isNotEmpty()) card.addView(note(activity, meta.joinToString(" · ")))
            card.addView(buttonRow(activity, listOf("링콩에 묻기" to { handoffNews(item) })))
        }
        card.addView(
            note(
                activity,
                "상태 " + feed.status + (feed.total?.let { " · 전체 ${it}건" } ?: "") + reasons(feed.reasons)
            )
        )
        return card
    }

    private fun ledgerCard(activity: Activity, data: Snapshot): View {
        val card = card(activity)
        val ordersLabel = "주문 " + data.orders.size + " · 체결 " + data.fills.size
        card.addView(titleRow(activity, ordersLabel, R.color.text))
        card.addView(
            buttonRow(
                activity,
                listOf(
                    (if (showFills) "주문 보기" else "주문 ✓") to {
                        showFills = false
                        render(activity)
                    },
                    (if (showFills) "체결 ✓" else "체결 보기") to {
                        showFills = true
                        render(activity)
                    }
                )
            )
        )
        if (showFills) {
            if (data.fills.isEmpty()) card.addView(note(activity, "체결 기록이 없습니다 · 상태 " + (data.fillStatus ?: "--")))
            for (fill in data.fills.take(15)) {
                val side = fill.side ?: "--"
                card.addView(
                    line(
                        activity,
                        side + " " + (fill.name ?: fill.symbol),
                        GemsJson.qty(fill.quantity) + " · " + GemsJson.won(fill.price)
                    )
                )
                GemsJson.clock(fill.at)?.let { card.addView(note(activity, it)) }
            }
            card.addView(note(activity, "상태 " + (data.fillStatus ?: "--") + reasons(data.fillReasons)))
        } else {
            if (data.orders.isEmpty()) card.addView(note(activity, "주문 기록이 없습니다 · 상태 " + (data.orderStatus ?: "--")))
            for (order in data.orders.take(15)) {
                val side = order.side ?: "--"
                val status = order.status ?: "--"
                card.addView(
                    line(
                        activity,
                        side + " " + (order.name ?: order.symbol) + " · " + status,
                        GemsJson.qty(order.quantity) + " @ " + GemsJson.won(order.price),
                        GemsJson.tone(status)
                    )
                )
                val extra = ArrayList<String>()
                order.filledQuantity?.let { extra.add("체결 " + GemsJson.qty(it)) }
                order.avgFillPrice?.let { extra.add("평균 " + GemsJson.won(it)) }
                GemsJson.clock(order.at)?.let { extra.add(it) }
                if (extra.isNotEmpty()) card.addView(note(activity, extra.joinToString(" · ")))
            }
            card.addView(note(activity, "상태 " + (data.orderStatus ?: "--") + reasons(data.orderReasons)))
        }
        return card
    }

    private fun settingsCard(activity: Activity): View {
        val card = card(activity)
        card.addView(line(activity, "게이트웨이", GemsApi.base(activity)))
        card.addView(line(activity, "Bearer 토큰", if (GemsApi.configured(activity)) "저장됨" else "없음"))
        val status = GemsControl.status(activity)
        card.addView(line(activity, "제어 API", status.label, if (status.canControl) "OK" else "WARN"))
        card.addView(buttonRow(activity, listOf("주소·토큰 바꾸기" to { openSettings(activity) })))
        card.addView(note(activity, "주소는 https 만 저장합니다(개발용 http://127.0.0.1 제외). 토큰은 이 폰에만 있습니다."))
        return card
    }

    // ------------------------------------------------------------ 제어 자리

    /** 제어 버튼 — 지금은 '무엇이 막고 있는지'만 보여준다. 요청은 보내지 않는다. */
    private fun showControlDialog(activity: Activity) {
        val status = GemsControl.status(activity)
        AlertDialog.Builder(activity)
            .setTitle("GEMS 원격 제어")
            .setMessage(GemsControl.explain(status))
            .setPositiveButton("닫기", null)
            .setNeutralButton("GEMS 설정") { _, _ -> openSettings(activity) }
            .show()
    }

    // ------------------------------------------------------------ 3인 합의

    /** 종목 하나의 `Gemini · GPT · 금콩` 판단과 합의 결과를 한 화면에서. */
    fun openConsensus(activity: Activity, candidate: GemsJson.Candidate) {
        val ctx = activity.applicationContext
        val dialog = AlertDialog.Builder(activity)
            .setTitle((candidate.name ?: candidate.symbol) + " · 3인 합의")
            .setMessage("Gemini · GPT · 금콩 판단을 읽는 중…")
            .setPositiveButton("닫기", null)
            .setNeutralButton("링콩에 묻기") { _, _ -> handoff(candidate) }
            .create()
        dialog.show()
        Bg.start("gems-consensus-" + candidate.symbol) {
            val query = candidate.id?.let { "?candidate_id=" + GemsApi.encode(it) } ?: ""
            val ai = GemsApi.get(ctx, GemsApi.aiPath(candidate.symbol) + query)
            val con = GemsApi.get(ctx, GemsApi.consensusPath(candidate.symbol) + query)
            val result = GemsConsensus.parse(
                if (ai.ok) ai.body else null,
                if (con.ok) con.body else null
            )
            val errors = ArrayList<String>()
            if (!ai.ok) errors.add("AI 판단: " + (ai.error ?: "읽지 못했습니다"))
            if (!con.ok) errors.add("합의: " + (con.error ?: "읽지 못했습니다"))
            val text = buildString {
                append(GemsConsensus.lines(result).joinToString("\n"))
                if (errors.isNotEmpty()) append("\n\n").append(errors.joinToString("\n"))
                append("\n\n")
                append("금콩 판단은 PC가 아직 보내지 않습니다 · 자리가 비어 있으면 '대기'로 남깁니다.")
            }
            activity.runOnUiThread {
                if (!dialog.isShowing) return@runOnUiThread
                dialog.setMessage(text)
            }
        }
    }

    private fun openEvidence(activity: Activity, candidate: GemsJson.Candidate) {
        val ctx = activity.applicationContext
        val ref = candidate.id ?: candidate.symbol
        val dialog = AlertDialog.Builder(activity)
            .setTitle((candidate.name ?: candidate.symbol) + " · 근거")
            .setMessage("근거를 읽는 중…")
            .setPositiveButton("닫기", null)
            .create()
        dialog.show()
        Bg.start("gems-evidence-" + candidate.symbol) {
            val path = GemsApi.evidencePath(ref) +
                (candidate.id?.let { "?candidate_id=" + GemsApi.encode(it) } ?: "")
            val res = GemsApi.get(ctx, path)
            val text = if (res.ok) {
                GemsJson.evidenceLines(res.body).joinToString("\n")
            } else {
                res.error ?: "근거를 읽지 못했습니다"
            }
            activity.runOnUiThread {
                if (!dialog.isShowing) return@runOnUiThread
                dialog.setMessage(text)
            }
        }
    }

    // ------------------------------------------------------------ 링콩에 넘기기

    private fun handoff(candidate: GemsJson.Candidate) {
        val data = snapshot
        val text = buildString {
            append(GemsJson.briefCandidate(candidate, data?.units, data?.funding))
            append("\n\n")
            append("[GEMS 3인 합의] Gemini·GPT·금콩 판단은 링콩 GEMS 탭의 「3인 합의」에서 같은 값으로 확인할 수 있어.")
        }
        host.gemsHandoff(text)
    }

    private fun handoffNews(item: GemsJson.News) {
        host.gemsHandoff(GemsJson.briefNews(item))
    }

    // ------------------------------------------------------------ 설정 시트

    fun openSettings(activity: Activity) {
        val pad = dp(activity, 18)
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp(activity, 8), pad, 0)
        }
        val baseLabel = label(activity, "게이트웨이 주소 (https)")
        val baseInput = EditText(activity).apply {
            setText(Prefs.gemsBase(activity))
            hint = GemsJson.GEMS_BASE_DEFAULT
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            textSize = 12.5f
            setTextColor(color(activity, R.color.text))
        }
        baseInput.setText(if (Prefs.gemsBase(activity).isBlank()) "" else Prefs.gemsBase(activity))
        val tokenLabel = label(activity, "Bearer 토큰 (읽기 전용 권한)")
        val tokenInput = EditText(activity).apply {
            setText(Prefs.gemsToken(activity))
            hint = "GEMS_GATEWAY_TOKEN"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            textSize = 12.5f
            setTextColor(color(activity, R.color.text))
        }
        val controlLabel = label(
            activity,
            "제어 API 자리 (지금 게이트웨이는 읽기 전용 — 켜도 요청은 나가지 않습니다)"
        )
        val controlSwitch = Switch(activity).apply {
            text = "원격 제어 준비 (PC 제어 API가 열리면 사용)"
            isChecked = Prefs.gemsControlOn(activity)
            textSize = 12f
        }
        val controlTokenInput = EditText(activity).apply {
            setText(Prefs.gemsControlToken(activity))
            hint = "제어 토큰 (읽기 토큰과 달라야 합니다)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            textSize = 12.5f
            setTextColor(color(activity, R.color.text))
        }
        val roomLabel = label(activity, "링콩에 넘길 방 ID (비우면 워크스페이스 기본 방)")
        val roomInput = EditText(activity).apply {
            setText(Prefs.gemsRoom(activity))
            hint = "예: norr-main"
            setSingleLine(true)
            textSize = 12.5f
            setTextColor(color(activity, R.color.text))
        }
        for (view in listOf(baseLabel, baseInput, tokenLabel, tokenInput, controlLabel,
            controlSwitch, controlTokenInput, roomLabel, roomInput)) {
            column.addView(view, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        val scroll = ScrollView(activity).apply { addView(column) }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("GEMS 설정")
            .setView(scroll)
            .setPositiveButton("저장", null)
            .setNeutralButton("연결 확인", null)
            .setNegativeButton("취소", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val normalized = GemsJson.normalizeBase(baseInput.text.toString())
                if (normalized == null) {
                    baseInput.error = "https:// 로 시작하는 주소를 넣어 주세요 (개발용 http://127.0.0.1 만 예외)"
                    return@setOnClickListener
                }
                Prefs.setGemsBase(activity, normalized)
                Prefs.setGemsToken(activity, tokenInput.text.toString())
                Prefs.setGemsControlOn(activity, controlSwitch.isChecked)
                Prefs.setGemsControlToken(activity, controlTokenInput.text.toString())
                Prefs.setGemsRoom(activity, roomInput.text.toString())
                dialog.dismiss()
                host.gemsToast("GEMS 설정을 저장했습니다")
                refresh(activity, force = true)
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val normalized = GemsJson.normalizeBase(baseInput.text.toString())
                if (normalized == null) {
                    baseInput.error = "주소 형식이 올바르지 않습니다"
                    return@setOnClickListener
                }
                Prefs.setGemsBase(activity, normalized)
                Prefs.setGemsToken(activity, tokenInput.text.toString())
                host.gemsToast("연결을 확인합니다…")
                Bg.start("gems-ping") {
                    val res = GemsApi.get(activity.applicationContext, GemsApi.HEALTH)
                    val text = if (res.ok) {
                        "게이트웨이 응답 OK · " + res.body.take(160)
                    } else {
                        res.error ?: "응답이 없습니다"
                    }
                    activity.runOnUiThread { host.gemsToast(text) }
                }
            }
        }
        dialog.show()
    }

    // ------------------------------------------------------------ 작은 부품들

    private fun card(activity: Activity): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12))
        background = ContextCompat.getDrawable(activity, R.drawable.bg_card)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(activity, 8) }
    }

    private fun section(activity: Activity, title: String, subtitle: String?): View {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(activity, 18) }
        }
        box.addView(TextView(activity).apply {
            text = title
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color(activity, R.color.text))
        })
        if (!subtitle.isNullOrBlank()) {
            box.addView(TextView(activity).apply {
                text = subtitle
                textSize = 10.5f
                setTextColor(color(activity, R.color.text_dim))
                setPadding(0, dp(activity, 2), 0, 0)
            })
        }
        return box
    }

    private fun titleRow(activity: Activity, text: String, colorRes: Int): View =
        TextView(activity).apply {
            this.text = text
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color(activity, colorRes))
            setPadding(0, dp(activity, 2), 0, dp(activity, 2))
            setTextIsSelectable(true)
        }

    private fun line(activity: Activity, name: String, value: String, tone: String = "MUTED"): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(activity, 2), 0, dp(activity, 2))
        }
        row.addView(TextView(activity).apply {
            text = name
            textSize = 11.5f
            setTextColor(color(activity, R.color.text_dim))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(TextView(activity).apply {
            text = value
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(toneColor(activity, tone))
            setTextIsSelectable(true)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        })
        return row
    }

    private fun note(activity: Activity, text: String): View =
        TextView(activity).apply {
            this.text = text
            textSize = 10.5f
            setTextColor(color(activity, R.color.text_dim))
            setPadding(0, dp(activity, 2), 0, dp(activity, 2))
            setTextIsSelectable(true)
        }

    private fun label(activity: Activity, text: String): View =
        TextView(activity).apply {
            this.text = text
            textSize = 11.5f
            setTextColor(color(activity, R.color.text_dim))
            setPadding(0, dp(activity, 12), 0, dp(activity, 2))
        }

    private fun buttonRow(activity: Activity, buttons: List<Pair<String, () -> Unit>>): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(activity, 6), 0, 0)
        }
        for ((label, action) in buttons) {
            val button = Button(activity).apply {
                text = label
                textSize = 11.5f
                minHeight = 0
                minimumHeight = 0
                setPadding(dp(activity, 12), dp(activity, 6), dp(activity, 12), dp(activity, 6))
                backgroundTintList = android.content.res.ColorStateList.valueOf(
                    color(activity, R.color.card)
                )
                setTextColor(color(activity, R.color.text))
                isAllCaps = false
                setOnClickListener { action() }
            }
            val params = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            params.marginEnd = dp(activity, 6)
            row.addView(button, params)
        }
        return row
    }

    private fun toneOf(value: Long?): String = when {
        value == null -> "MUTED"
        value < 0 -> "BAD"
        else -> "OK"
    }

    private fun pnlTone(value: Long?): String = when {
        value == null -> "MUTED"
        value < 0 -> "BAD"
        value > 0 -> "OK"
        else -> "MUTED"
    }

    private fun toneColor(activity: Activity, tone: String): Int = when (tone) {
        "OK" -> color(activity, R.color.primary)
        "WARN" -> color(activity, R.color.warn)
        "BAD" -> color(activity, R.color.danger)
        else -> color(activity, R.color.text_dim)
    }

    private fun color(activity: Activity, id: Int): Int = ContextCompat.getColor(activity, id)

    private fun reasons(values: List<String>): String =
        if (values.isEmpty()) "" else " · " + values.take(3).joinToString(", ")

    private fun dp(activity: Activity, value: Int): Int =
        (value * activity.resources.displayMetrics.density + 0.5f).toInt()
}
