package com.taekyeong.phonelink

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.widget.*
import android.view.*
import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.json.JSONObject
import java.time.*

internal class GemsHome(
    a:Activity,
    val box:LinearLayout,
    val data:GemsDeskData,
    val open:(String)->Unit,
    /** v4.8.4 — 목록 접기/펼치기를 누르면 이 화면을 다시 그린다. */
    val redraw:()->Unit = {}
):GemsDeskUi(a){
    fun search(){
        box.row().apply{
            val input=EditText(a).apply{
                hint="종목명 또는 6자리 코드";setHintTextColor(sub);setTextColor(ink);textSize=14f
                setSingleLine(true);imeOptions=EditorInfo.IME_ACTION_SEARCH
                background=bg(GemsD.CARD,16,GemsD.BORDER);setPadding(dp(14),0,dp(4),0)
            }
            addView(input,LinearLayout.LayoutParams(0,dp(44),3.2f).apply{topMargin=dp(6);marginEnd=dp(6)})
            val button=action("차트",true){
                val q=input.text.toString().trim()
                if(q.isNotEmpty()) lookup(q)
                else Toast.makeText(a,"종목명이나 코드를 입력하세요.",Toast.LENGTH_SHORT).show()
            }
            input.setOnEditorActionListener{_,_,_->button.performClick();true}
        }
    }
    private fun lookup(q:String){
        Bg.start("gems-stock-search"){
            val found=runCatching{StockFeed.find(q)}.getOrNull()
            a.runOnUiThread{
                if(!box.isShown || a.isDestroyed || a.isFinishing)return@runOnUiThread
                if(found.isNullOrEmpty())Toast.makeText(a,if(found==null)"종목 조회 실패 · 코드와 연결 확인" else "국내 종목 검색 결과 없음",Toast.LENGTH_SHORT).show()
                else if(found.size==1) StockSheet(a,data,found.first().first,found.first().second).show()
                else AlertDialog.Builder(a).setTitle("국내 종목 선택").setItems(found.map{it.second+"    "+it.first}.toTypedArray()){_,i->StockSheet(a,data,found[i].first,found[i].second).show()}.show()
            }
        }
    }
    fun overview(){
        val ops=data.opsCapital
        // v4.8.5 D안 — 웜 아이보리 바탕 위의 순백 카드 · 보라/민트 대신 잉크와 보라 포인트
        box.section().apply{
            txt("GEMS   /   "+data.state,14,if(data.fresh)blue else GemsD.ORANGE_TEXT,true)
            txt("실제 주문 가능 금액"+(if(ops.verified) "" else " · 대조 전"),12,sub)
            txt(ops.buyingPower?.let{fmtWon(it)} ?: "--",28,ink,true)
            txt("초기 운용 상한   "+(ops.capitalLimitKrw?.let{fmtWon(it)} ?: "--")+"     평가손익   "+(ops.unrealizedPnl?.let{signedWon(it)} ?: "--"),13,ink)
            txt("총 평가   "+(ops.totalEquity?.let{fmtWon(it)} ?: "--")+"     순실현   "+(ops.realizedNet?.let{signedWon(it)} ?: "--"),13,ink)
            val equity=ops.totalEquity
            if(ops.reservedKrw!=null)txt("미체결 예약   "+fmtWon(ops.reservedKrw!!),12,ink)
            if(equity!=null && equity>0 && ops.buyingPower!=null)txt("평가액 대비 주문 가능   "+(100.0*ops.buyingPower!!/equity).fmt(1)+"%",12,blue,true)
            txt("PC  "+data.status.str("pc_time").clockLabel()+"    계좌  "+(ops.observedAt?.clockLabel() ?: "미수신"),11,sub)
            row().apply{
                action("장중 "+data.live.size){open("intraday_candidates")}
                action("종가 "+data.close.size){open("closing_candidates")}
                action("계좌"){open("account")}
            }
        }
        // v4.9.0 — 실거래 상태·거래소·승인 기간·다음 예약과 실제 운용자금을 홈 맨 앞에.
        opsState()
        opsCapital()
        opsAlerts()
        GemsUsPreview.read(data.status)?.let { us ->
            box.section().apply {
                txt("미국   /   "+us.symbol+"     ·     나스닥 조회 전용",14,blue,true)
                us.lines.forEachIndexed { i,line -> txt(line,if(i==0)16 else 12,if(i==0)ink else sub,i==0) }
            }
        }
        box.section(if(data.fresh)GemsD.PURPLE_TINT else GemsD.RED_TINT).apply{
            txt("지금 매수할 수 있나요?",16,ink,true)
            txt(data.why(),14)
            val st=data.status
            for(k in listOf("ai_note","stage","scope","report")){
                if(st.str(k).isNotEmpty())txt(st.str(k),12,sub)
            }
            if(st.str("end").isNotBlank())txt("운영 승인 종료   "+st.str("end").clockLabel(),12,sub)
            if(st.str("runner")!="ACTIVE" && st.str("blockers").isNotBlank())txt("최근 점검   "+st.str("blockers"),12,red)
            data.sec("connections").list("brokers").plus(data.sec("connections").list("sources")).forEach{
                txt(it.str("name")+"    "+it.str("status").ifBlank{"확인 대기"},12,sub)
            }
        }
        val f=data.status?.optJSONObject("funnel")
        box.section().apply{
            txt("검색에서 판단까지",16,ink,true)
            txt("장중 최근 포착   "+f.num("recent").fmt()+"개    ·    장중 후보   "+data.live.size+"개",13,teal,true)
            txt("장중 두 모델 응답   "+data.live.count{r->listOf("GPT","GEMINI").all{ r.optJSONObject("models")?.optJSONObject(it).num("score")!=null }}+
                "개    ·    가격 계획   "+data.live.count{it.optJSONObject("trade_plan")!=null}+"개",13)
            data.history.firstOrNull{it.str("searcher")=="종가·압축"}?.let{
                txt("종가 "+it.str("day")+"   검색 "+it.num("count").fmt()+"개   ·   통과 "+it.num("qualified").fmt()+"개",13)
            }
            val cuts=f.list("rejected")
            if(cuts.isNotEmpty()) {
                txt("전체 검사   "+f.num("scanned").fmt()+"개    ·    압축 전 통과   "+f.num("qualified").fmt()+"개",13,ink,true)
                val more=column()
                more.visibility=View.GONE
                action("제외 사유별 수 보기"){ more.visibility=if(more.visibility==View.GONE)View.VISIBLE else View.GONE }
                addView(more)
                cuts.forEach{more.txt(it.str("label")+"    "+it.num("count").fmt()+"개",13,sub)}
            }
            // v4.8.4 — 후보 목록은 기본 접힘. 요약만 보고 필요할 때 편다.
            if (listToggle("home-picks", data.picks.size, "후보 목록", redraw)) {
                for(r in data.picks.take(10)){
                    txt(r.str("name")+"    "+r.str("state")+"  "+r.str("plan_status"),13,blue,true).apply{
                        minHeight=dp(40);gravity=Gravity.CENTER_VERTICAL
                        setOnClickListener{StockSheet(a,data,r.str("symbol"),r.str("name")).show()}
                    }
                }
            }
            if(data.picks.isEmpty())txt("받은 후보가 없어요. 국내 종목을 검색해 차트를 열 수 있어요.",12,sub)
        }
        val changes=data.executions.take(3)
        if(changes.isNotEmpty())box.section().apply{
            txt("최근 체결",16,ink,true)
            changes.forEach{t->txt(t.str("filled_at").clockLabel()+"   "+t.str("symbol")+"   "+t.str("side")+" "+t.num("quantity").fmt()+"주",13)}
            action("전체 거래 기록"){open("journal")}
        }
        search()
    }
    /**
     * v4.8.5 D안 — 홈 맨 위 「최종 압축 후보」.
     * 합의 점수 도넛 게이지와 GPT·Gemini·태콩 3색 프로그레스 바로 후보를 보여 준다.
     * 값은 실제 종가 검색 스냅샷(shortlist·reviews)과 후보(`closing_candidates`)뿐이며, 없으면 `--`.
     */
    fun homeCandidates(){
        val scan=data.closingScan
        val ordered=scan.shortlist.sortedWith(compareByDescending<GemsScan.ShortlistRow>{it.rank ?: Long.MIN_VALUE})
        val total=maxOf(ordered.size,data.close.size)
        if(total==0){
            if(scan.error!=null)box.txt("최종 압축 후보",15,ink,true).setPadding(0,dp(10),0,dp(2))
            if(scan.error!=null)box.section().txt("압축 후보를 받지 못했습니다 · --",12,sub)
            return
        }
        box.txt("최종 압축 후보",15,ink,true).apply{setPadding(dp(2),dp(12),dp(2),0)}
        box.txt("유료 AI 분석 대상 · "+total+"종목",11,sub).apply{setPadding(dp(2),0,dp(2),dp(2))}
        val cards=ArrayList<GemsScorecard>()
        for(item in ordered.take(3)){
            val name=item.name?.takeIf{it.isNotBlank()} ?: GemsScan.nameOf(scan.names,item.code)
            val cand=data.close.firstOrNull{it.str("symbol")==item.code}
            cards.add(GemsScorecards.fromShortlist(item,name,scan.reviews[item.code],cand))
        }
        if(cards.isEmpty()){
            data.close.take(3).forEach{ cards.add(GemsScorecards.fromCandidate(it,scan.reviews[it.str("symbol")],paid=true)) }
        }
        for(c in cards){
            box.candidateCard(c){ if(StockFeed.code.matches(c.code)) StockSheet(a,data,c.code,c.name).show() }
        }
        if(total>cards.size) box.action("검색 탭에서 전체 "+total+"종목 보기  ›"){ open("closing_candidates") }
    }
    /**
     * v4.8.5 D안 — 홈 「검색기 포착」 카드. 검색기에 걸린 종목과 포착 배지, 접기/펼치기.
     * 긴 목록은 v4.8.4 규칙대로 기본 접힘이다.
     */
    fun homeCapture(){
        val scan=data.closingScan
        val matched=GemsScan.sortClosing(scan,scan.rows.filter{it.matched})
        if(matched.isEmpty() && scan.rows.isEmpty())return
        val missed=scan.rows.size-matched.size
        val fold=GemsFolds.of("home-capture")
        val card=box.section()
        val head=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        head.addView(TextView(a).apply{text="검색기 포착";textSize=15f;setTextColor(ink);setTypeface(typeface,Typeface.BOLD);layoutParams=LinearLayout.LayoutParams(0,-2,1f)})
        head.addView(TextView(a).apply{
            text=if(fold.open)"접기 ▲" else "펼치기 ▼";textSize=11.5f;setTextColor(blue);setTypeface(typeface,Typeface.BOLD)
            minHeight=dp(36);gravity=Gravity.CENTER;setPadding(dp(8),0,dp(4),0)
            setOnClickListener{fold.toggle();redraw()}
        })
        card.addView(head)
        if(matched.isEmpty()){
            card.txt("포착 "+scan.rows.count{it.matched}+"종목  ·  미포착 "+GemsJson.group(missed.toLong())+"종목 [접힘]",12,sub)
            return
        }
        if(!fold.open){
            card.txt("포착 "+matched.size+"종목  ·  미포착 "+GemsJson.group(missed.toLong())+"종목 [접힘]",12,sub)
            card.action(GemsScanList.toggleLabel(false,matched.size)){fold.toggle();redraw()}
            return
        }
        for(row in matched.take(6)){
            val name=GemsScan.nameOf(scan.names,row.code)
            val paid=row.code in scan.shortlisted
            val lineVal=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(7),0,dp(7))}
            lineVal.addView(TextView(a).apply{
                text=name;textSize=14.5f;setTextColor(ink);setTypeface(typeface,Typeface.BOLD)
                maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END
                layoutParams=LinearLayout.LayoutParams(0,-2,1f)
            })
            lineVal.addView(TextView(a).apply{text="  "+row.code;textSize=11.5f;setTextColor(sub)})
            val badge=GemsCapture.badge(row.bits,paid)
            if(badge.isNotBlank())lineVal.addView(pill(badge,if(paid)GemsD.PURPLE_LIGHT else GemsD.ORANGE_LIGHT,if(paid)blue else GemsD.ORANGE_TEXT).apply{layoutParams=LinearLayout.LayoutParams(-2,-2).apply{marginStart=dp(6)}})
            if(StockFeed.code.matches(row.code))lineVal.setOnClickListener{StockSheet(a,data,row.code,name).show()}
            card.addView(lineVal)
        }
        if(matched.size>6)card.txt("위 6종목만 보여 줍니다 · 전체 "+matched.size+"종목",11,sub)
        card.txt("미포착 "+GemsJson.group(missed.toLong())+"종목 [접힘]",12,sub)
        card.action(GemsScanList.toggleLabel(true,matched.size)){fold.toggle();redraw()}
    }
    fun portfolio(){
        val list=(data.positions+data.orders).distinctBy{it.str("symbol")}
        if(list.isNotEmpty())box.section().apply{
            txt("종목별 보유 · 실제 체결",16,ink,true)
            if(!listToggle("portfolio", list.size, "보유 목록", redraw))return@apply
            list.take(30).forEach{link(it.str("symbol"),it.str("name"),data)}
        }
    }
    fun journal(){
        val trades=data.orders
        val card=box.section()
        card.txt("매매일지   ·   주문 · 체결 · 정산",15,ink,true)
        if(trades.isEmpty()){
            card.txt("주문 기록 미수신 · 중계에 아직 매매일지가 없습니다(0건과 구분).",12,sub)
            card.txt("마지막 동기화   "+data.status.str("pc_time").clockLabel(),11,sub)
            return
        }
        val settled=trades.filter{it.num("pnl")!=null}
        card.txt("주문 "+trades.size+"건   ·   정산 확인 "+settled.size+"건   ·   체결 기록 "+data.executions.size+"건",12,sub,true)
        if(settled.isNotEmpty())card.txt("정산 순손익 합   "+
            signedWon(settled.sumOf{it.num("pnl")!!.toLong()}),14,ink,true)
        card.txt("주문 누적 체결량과 개별 체결을 더해 합산한 값은 없습니다(중복 합산 금지).",11,sub)
        if(!card.listToggle("journal",trades.size,"주문 목록",redraw))return
        for(t in trades.take(30)){
            box.section().apply{
                txt((t.str("date").ifBlank{""}+" "+t.str("time")).trim()+"   "+t.str("venue").ifBlank{"거래소 미수신"},12,sub)
                txt((t.str("name").ifBlank{t.str("symbol")})+"   "+t.str("side").ifBlank{"--"}+"   "+t.str("state").ifBlank{"상태 미수신"},15,ink,true)
                txt("체결 "+t.num("filled").fmt()+" / "+t.num("quantity").fmt()+"주    지정가 "+t.num("limit_price").krw(),13,ink)
                if(t.str("progress").isNotBlank())txt(t.str("progress"),12,if(t.str("progress").contains("확인 필요")||t.str("progress").contains("미확정"))GemsD.ORANGE_TEXT else sub)
                if(t.num("basis")!=null){
                    val pnl=t.num("pnl")
                    val rate=pnl?.let{p->t.num("basis")?.takeIf{b->b>0}?.let{b->100*p/b}}
                    txt("매도 원가 "+t.num("basis").krw()+"   순손익 "+(pnl?.let{sign(it)+"원"}?:"미확정")+
                        (rate?.let{"   ·   "+it.fmt(2)+"%"}?:""),13,if(pnl!=null&&pnl<0)GemsD.UP else ink)
                }
                if(t.str("searchers").isNotBlank())txt("포착 근거   "+t.str("searchers"),12,sub)
                if(t.str("reason").isNotBlank())txt(t.str("reason"),13,sub)
                link(t.str("symbol"),"진입·청산 기록",data)
            }
        }
        if(trades.size>30)box.txt("위 30건만 보여 줍니다 · 전체 "+trades.size+"건",11,sub)
    }
    private fun sign(v:Double):String=(if(v>0)"+" else "")+String.format(java.util.Locale.US,"%,.0f",v)
    fun news(){
        val all=data.news.distinctBy{listOf(it.str("symbol"),it.str("title"),it.str("published_at"))}
        // v4.8.4 — 기사 목록은 기본 접힘. 분류 칩과 기사는 펼쳤을 때 보인다.
        val gate=box.section()
        gate.txt("뉴스·공시 " + all.size + "건  ·  최근 수신 기사 기준", 14, ink, true)
        if(!gate.listToggle("news", all.size, "기사 목록", redraw))return
        val area=column()
        val nav=box.row()
        fun show(label:String){
            area.removeAllViews()
            val rows=all.filter { label=="전체" || it.str("classification")==label || label=="보유" && data.positions.any{p->p.str("symbol")==it.str("symbol")} }
            area.txt(label+"   "+rows.size+"건   ·   최근 수신 기사 기준",13,sub,true)
            var i=0
            fun more(){
                val high=minOf(rows.size,i+15)
                while(i<high){
                    val n=rows[i++]
                    area.section().apply{
                        txt(n.str("classification")+"   "+n.str("initial_grade")+" → "+n.str("reviewed_grade")+"    "+n.str("published_at").clockLabel(),12,if(n.str("classification") in listOf("악재","긴급위험"))red else teal,true)
                        txt(n.str("title"),15,ink,true)
                        txt(n.str("source")+"   "+n.str("status"),12,sub)
                        val url=n.str("url")
                        if(url.startsWith("https://"))action("원문 보기"){runCatching{a.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,android.net.Uri.parse(url)))}}
                        link(n.str("symbol"),"",data)
                    }
                }
                if(i<rows.size){
                    val btn=area.action("더 보기"){}
                    btn.setOnClickListener{area.removeView(btn);more()}
                }
            }
            more()
        }
        listOf("전체","보유","긴급위험","악재","호재","관찰").forEach{s->nav.action(s){show(s)}.apply{setPadding(0,0,0,0);textSize=11f}}
        box.addView(area);show("전체")
    }
    // ------------------------------------------------------------ v4.9.0 운용본(pc/ops-20261217)

    private fun fmtWon(value: Long): String = GemsJson.group(value) + "원"
    private fun signedWon(value: Long): String = (if (value > 0) "+" else "") + GemsJson.group(value) + "원"

    /** 실거래 가동·꺼짐·시작 점검·긴급정지와 거래소·운영 시간·승인 기간·다음 예약. */
    fun opsState() {
        val st = data.status ?: return
        val runner = st.str("runner")
        val stage = st.str("stage")
        val live = st.optBoolean("live")
        val emergency = st.optBoolean("emergency_stop")
        val next = data.nextStart
        val (label, tone) = when {
            !data.fresh -> "동기화 확인 필요" to GemsD.ORANGE_TEXT
            emergency || runner == "FULL_STOP" -> "긴급정지" to GemsD.UP
            runner == "STARTING" || stage.contains("시작 점검") -> "시작 점검 중" to GemsD.ORANGE_TEXT
            live || runner == "ACTIVE" -> "실거래 가동" to GemsD.GREEN
            runner == "OFF" -> "실거래 꺼짐" to GemsD.MID
            next.isNotBlank() -> "시작 예약 대기" to GemsD.PURPLE
            else -> "상태 미수신" to GemsD.SUB
        }
        val card = box.section()
        val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(a).apply {
            text = "실거래 · 운영"; textSize = 15f; setTextColor(ink); setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        head.addView(pill(label, when {
            label == "실거래 가동" -> GemsD.GREEN_TINT
            label == "긴급정지" -> 0xFFFFE4E8.toInt()
            else -> GemsD.ORANGE_LIGHT
        }, tone))
        card.addView(head)
        card.txt("거래소 범위   " + (st.str("scope").ifBlank { "미수신" }), 13, ink, true)
        card.txt("운영 시간   " + (st.str("hours").ifBlank { "미수신" }) + "     지금   " + (st.str("session").ifBlank { "미수신" }), 13, ink)
        val end = st.str("end").kst()
        card.txt(
            "승인 종료   " + (end?.let { it.format(java.time.format.DateTimeFormatter.ofPattern("MM.dd HH:mm")) } ?: "미수신") +
                (end?.let { runCatching { Duration.between(LocalDateTime.now(seoul), it).toMinutes() }.getOrNull() }
                    ?.let { left -> if (left >= 0) "   ·   남은 " + (left / 60) + "시간 " + (left % 60) + "분" else "   ·   기간 지남" } ?: ""),
            13, if (end == null) sub else ink
        )
        card.txt("다음 시작 예약   " + (next.ifBlank { "미수신" }) + (if (next.isBlank()) "  ·  PC 가 아직 보내지 않음" else ""), 13, if (next.isBlank()) sub else ink, true)
        if (stage.isNotBlank()) card.txt("단계   " + stage + (if (runner.isNotBlank()) "   ·   실행기 " + runner else ""), 12, sub)
        if (st.str("blockers").isNotBlank()) card.txt("막는 사유   " + st.str("blockers"), 12, red)
        card.txt("마지막 정상 동기화   " + data.status.str("pc_time").clockLabel() +
            (data.age?.let { "   ·   " + it + "초 전" } ?: "   ·   시각 미수신"), 11, sub)
        if (data.carried.contains("system")) {
            card.txt("운용 현황은 이전에 받은 값입니다 · " + (data.sectionAt("system")?.clockLabel() ?: "시각 미수신"), 11, GemsD.ORANGE_TEXT)
        }
    }

    /** 실제 운용자금 — 초기 상한(계좌 잔액 아님)·예수금·매수 여력·보유 원가·예약금·평가자산. */
    fun opsCapital() {
        val ops = data.opsCapital
        val card = box.section()
        val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(a).apply {
            text = "자금"; textSize = 15f; setTextColor(ink); setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        head.addView(pill(
            when (ops.reconciled) { true -> "계좌 대조 완료"; false -> "계좌 대조 안 됨"; null -> "계좌 대조 미확인" },
            if (ops.reconciled == true) GemsD.GREEN_TINT else GemsD.ORANGE_LIGHT,
            if (ops.reconciled == true) GemsD.GREEN else GemsD.ORANGE_TEXT
        ))
        card.addView(head)
        card.txt("실제 운용자금", 12, sub)
        card.txt(ops.fundedKrw?.let { fmtWon(it) } ?: "--", 26, ink, true)
        card.txt("함께 보기 · 초기 운용 상한은 계좌 잔액이 아닙니다", 11, sub)
        fun row(label: String, value: Long?, signed: Boolean = false) {
            card.txt(label + "   " + (value?.let { if (signed) signedWon(it) else fmtWon(it) } ?: "--"), 13,
                if (value == null) sub else ink)
        }
        row("초기 운용 상한", ops.capitalLimitKrw)
        row("키움 예수금", null)
        card.txt("   키움 예수금은 이번 중계에 없습니다 · 대조 후 실제 주문 가능 금액을 보세요", 11, sub)
        row("실제 주문 가능 금액", ops.buyingPower)
        row("보유 투자금", ops.investedKrw ?: GemsOps.investedFromPositions(data.positions))
        row("미체결 예약금", ops.reservedKrw)
        row("총 평가자산", ops.totalEquity)
        row("평가손익", ops.unrealizedPnl, true)
        row("순실현손익", ops.realizedNet, true)
        card.txt("최종 계좌 조회   " + (ops.observedAt?.clockLabel() ?: "미수신"), 12, sub)
        ops.lossLimit?.let { card.txt("손실 한도   " + it, 12, sub) }
        ops.cost?.let { card.txt("거래비용   " + it, 12, sub) }
        if (ops.reconciled != true) card.txt("계좌 대조 전에는 금액을 확정으로 보지 않습니다(0원으로 채우지 않음).", 11, sub)
    }

    /** 운영 알림 — 실거래 시작·종료, 주문·체결, 거절·차단, 연결 장애 이력. */
    fun opsAlerts() {
        val alerts = data.alerts
        val card = box.section()
        card.txt("운영 알림", 15, ink, true)
        if (alerts.isEmpty()) {
            card.txt("최근 운영 이벤트 없음 · PC 가 이벤트를 올리면 여기에 남습니다", 12, sub)
        } else {
            for (alert in alerts.take(12)) {
                val tone = when (alert.group) { 0 -> GemsD.BLUE; 2 -> GemsD.ORANGE_TEXT; else -> GemsD.UP }
                card.txt((alert.time?.clockLabel() ?: "시각 미수신") + "   " + alert.event, 13, tone, true)
            }
            if (alerts.size > 12) card.txt("위 12건만 보여 줍니다 · 전체 " + alerts.size + "건", 11, sub)
        }
        card.txt("마지막 정상 동기화   " + data.status.str("pc_time").clockLabel(), 11, sub)
        card.txt("휴대폰 알림은 감시를 켠 동안만 동작합니다(중복 발송 없음).", 11, sub)
        card.action("운영 알림 감시 켜기 · 끄기") { runCatching { DeskAlerts.choose(a) } }
    }

    /** v4.9.0 — 일·주·월·전체 실현손익과 누적 수익률(정산된 날만). */
    fun returnsSummary() {
        val r = data.returns
        val card = box.section()
        card.txt("수익률   ·   실현손익(정산 기준)", 15, ink, true)
        card.txt("오늘(" + (r.dayLabel ?: "--") + ")   " + (r.dayPnl?.let { signedWon(it) } ?: "--"), 14, ink, true)
        card.txt("최근 5거래일   " + (r.weekPnl?.let { signedWon(it) } ?: "--") +
            "     최근 20거래일   " + (r.monthPnl?.let { signedWon(it) } ?: "--"), 13, ink)
        card.txt("전체 누적   " + (r.totalPnl?.let { signedWon(it) } ?: "--") +
            "     정산된 날   " + r.settledDays + "일", 13, ink)
        card.txt("누적 수익률(매도 원가 대비)   " + (r.cumulativePct?.let { it.fmt(2) + "%" } ?: "--"), 20, blue, true)
        if (r.points.size >= 2) {
            val path = ArrayList<Double>()
            var sum = 0.0
            for (point in r.points) {
                sum += point.pnl ?: 0L
                path.add(sum)
            }
            card.addView(GemsChart(a, path, blue, "누적 순실현손익"), LinearLayout.LayoutParams(-1, dp(110)))
        }
        card.txt("운용자금 · 평가자산 변화 그래프는 이번 중계에 없습니다(필드 미수신 · 만들지 않음).", 11, sub)
        card.txt("입출금과 AI 비용은 제외 · 후보 사후 변화와 섞지 않습니다.", 11, sub)
    }

    /** v4.9.0 — 1~6호 포착 수·AI 판단 결과·다음 거래일 종가 변화. */
    fun searcherCompare() {
        val stats = runCatching { data.searcherStats }.getOrNull().orEmpty()
        val card = box.section()
        card.txt("검색기별 포착 · AI 판단 · 다음 종가", 15, ink, true)
        if (stats.all { it.captured == 0 }) {
            card.txt("종가 검색 결과를 받지 못했습니다 · --", 12, sub)
            return
        }
        if (!card.listToggle("searcher-compare", stats.size, "검색기 비교", redraw)) return
        val peak = stats.maxOf { it.captured }.coerceAtLeast(1)
        for (s in stats) {
            card.comparisonBar(
                s.label,
                "포착 " + s.captured + "  ·  AI " + s.analyzed + "  ·  두 모델 " + s.judged,
                s.captured.toDouble() / peak,
                if (s.analyzed > 0) GemsD.PURPLE else GemsD.SUB_LIGHT
            )
            card.txt(
                "     다음 종가 확인 " + s.known + "건   상승 " + s.up +
                    "   평균 " + (s.avgChange?.let { it.fmt(2) + "%" } ?: "평가 대기"),
                12, sub
            )
        }
        card.txt("중복 포착은 각 검색기에 포함 · 그 종목을 실제로 샀다고 가정하지 않습니다.", 11, sub)
    }

    fun scores(){
        val api=data.status?.optJSONObject("usage")
        returnsSummary()
        searcherCompare()
        // v4.8.5 D안 — 어두운 카드 대신 순백 카드에 보라 포인트
        box.section().apply{
            txt("AI 사용료   ·   추정",14,blue,true)
            txt(data.status.num("api_estimate_usd")?.let{"$"+it.fmt(4)} ?: "비용 미수신",23,ink,true)
            txt("누적 추정액   ·   증권 거래비용과 별도",12,sub)
            val ops=data.usage
            for(p in ops?.byProvider.orEmpty()){
                txt(p.provider+"   "+p.calls+"회   "+(p.usd?.let{"$"+it.fmt(5)+" 확정"}?:"비용 미확인 "+p.missing+"건"),13,ink)
            }
            for(r in if(ops==null) api.list("items") else emptyList())txt(r.str("provider")+"  "+r.str("source")+"   "+r.num("count").fmt()+"회   "+(r.num("usd")?.let{"$"+it.fmt(5)} ?: "미확정"),13,ink)
            txt("이번 달 기록   "+(ops?.calls?.let{"$it"} ?: api.num("calls").fmt())+"회    비용 미확인   "+(ops?.missing?.let{"$it"} ?: api.num("missing").fmt())+"회"+(if(ops?.daysElapsed!=null) "    "+ops.daysElapsed+"일분" else ""),12,sub)
            val confirmed=ops?.confirmedUsd
            if(confirmed!=null){
                txt("이번 달 확인된 비용   $"+confirmed.fmt(4)+"   (확정)",14,ink,true)
                ops.monthEstimateUsd?.let{txt("기록 일수로 환산한 월 예상   $"+it.fmt(3)+"   (예상 · 확정 아님)",12,sub)}
                ops.calls?.takeIf{it>0}?.let{c->txt("호출당 평균   $"+(confirmed/c).fmt(5)+"    ·    외부 AI 별도",12,ink)}
            }else txt("누락 비용이 있으면 월 예상을 계산하지 않아요(미확인 "+(ops?.missing?.toString() ?: "--")+"건).",12,sub)
            val won=data.perf.list("by_day")
            val confirmedDays=won.filter{it.num("pnl")!=null}
            if(confirmedDays.size>=2){
                val path=mutableListOf<Double>()
                var sum=0.0
                for(v in confirmedDays.sortedBy{it.str("day")}){sum+=v.num("pnl")!!;path.add(sum)}
                txt("기간 누적 순실현   "+signedWon(sum.toLong()),15,ink,true)
                addView(GemsChart(a,path,blue,"누적 순실현손익"),LinearLayout.LayoutParams(-1,dp(100)))
                txt("정산된 "+confirmedDays.size+"일  ·  입출금과 AI 비용 제외",11,sub)
            }
            txt("PC 거래비용   "+data.capital.str("cost").ifBlank{"미수신"},12,sub)
        }
        val settled=data.perf.list("by_day").filter{it.num("basis")?.let{v->v>0}==true && it.num("pnl")!=null}
        box.section().apply{
            txt("매도 원가 대비 순수익률",15,ink,true)
            if(settled.isEmpty())txt("확정 정산 기록이 없어요.",13,sub)
            else txt((settled.sumOf{it.num("pnl")!!}/settled.sumOf{it.num("basis")!!}*100).fmt(2)+"%",23,blue,true)
            txt("검색기별 · 조합별 성적",16,ink,true)
            val trades=data.orders.filter{it.str("side")=="매도" && it.num("pnl")!=null && it.hits().isNotBlank()}
            val capture=data.picks.groupingBy{it.hits()}.eachCount()
            if(capture.isEmpty() && trades.isEmpty())txt("포착 기록 대기",13,sub)
            val combos=(capture.keys+trades.map{it.hits()}).filter{it.isNotBlank()}.distinct()
            fun line(name:String,n:Int,rows:List<JSONObject>){
                val result=if(rows.isEmpty()) "정산 대기" else ""+rows.size+"건  "+(100.0*rows.count{it.num("pnl")!!>0}/rows.size).fmt(1)+"%  "+rows.sumOf{it.num("pnl")!!}.krw()
                txt(name+"    후보 "+n+"   ·   "+result,13)
            }
            // v4.8.4 — 호기·조합 성적표는 기본 접힘.
            if (listToggle("scores-units", 6 + combos.size, "성적표", redraw)) {
                for(i in 1..6)line("${i}호",data.picks.count{"${i}호" in it.hits()},trades.filter{"${i}호" in it.hits()})
                combos.filter{it.contains("·")}.forEach{n->line(n,capture[n]?:0,trades.filter{it.hits()==n})}
            }
            txt("후보는 현재 목록 기준. 성적은 포착 근거가 연결된 정산 매도 건의 승률과 손익이에요. 중복 포착은 합산하지 마세요.",12,sub)
        }
        box.section().apply{
            txt("AI별 판단 비교",16,ink,true)
            val ratings=data.perf.list("reviews").ifEmpty{data.picks}
            val models=ratings.flatMap{it.optJSONObject("models")?.keys()?.asSequence()?.toList().orEmpty()}.distinct()
            if(models.isEmpty())txt("모델별 점수 대기",13,sub)
            val stats=runCatching{data.modelStats}.getOrNull().orEmpty()
            for(m in stats)txt(m.id+"   "+m.votes+"건   평균 "+(m.avgScore?.let{it.fmt(1)+"점"}?:"--")+
                "   매수 의견 "+m.buyVotes+"건",14,blue,true)
            // v4.4.0 — 비교 그래프. 다음 거래일 종가가 확인된 건만 막대 길이로 씩는다.
            for(m in stats.filter{it.known>0}){
                comparisonBar(m.id,"상승 "+m.up+"/"+m.known+"   평균 "+(m.avgChange?.let{it.fmt(2)+"%"}?:"--"),
                    m.up.toDouble()/m.known, when(m.id){"GPT"->GemsD.GPT;"GEMINI"->GemsD.BLUE;else->GemsD.ORANGE})
            }
            // v4.8.4 — 모델별 비교 줄도 기본 접힘.
            if (models.isNotEmpty() && !listToggle("scores-models", models.size, "비교 목록", redraw)) return@apply
            models.forEach{k->
                val score=ratings.mapNotNull{it.optJSONObject("models")?.optJSONObject(k).num("score")}
                val returns=ratings.filter{it.optJSONObject("models")?.optJSONObject(k).str("verdict")=="BUY"}.mapNotNull{it.num("next_close_change")}
                txt(k+"    "+score.size+"건   평균 "+score.takeIf{it.isNotEmpty()}?.average().fmt(1)+"점",14,blue,true)
                txt(if(returns.isEmpty())"매수 의견 이후 다음 종가 대기" else "다음 종가 상승 "+returns.count{it>0}+"/"+returns.size+"   평균 "+returns.average().fmt(2)+"%",12,sub)
            }
            ratings.filter{it.str("mode") in setOf("THREE","DUAL_TIMEOUT","DUAL_ONLY")}.groupBy{it.str("mode")}.forEach{(group,items)->
                val values=items.mapNotNull{it.num("next_close_change")}
                val label=when(group){"THREE"->"외부 참여";"DUAL_ONLY"->"기본 2인";else->"외부 응답 없이 2인"}
                txt(label+"   "+items.size+"건    다음 종가 비교 "+values.size+"건"+if(values.isEmpty())"" else " · 평균 "+values.average().fmt(2)+"%",12,sub)
            }
            txt("가격 변화는 실현손익과 구분합니다. 미응답은 점수에 포함하지 않아요.",12,sub)
            txt("보여 주는 것은 후보의 사후 가격 변화이고, 실현 수익률은 위 실현손익 칸입니다.",11,sub)
        }
    }
}
