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
        val cap=data.capital
        // v4.8.5 D안 — 웜 아이보리 바탕 위의 순백 카드 · 보라/민트 대신 잉크와 보라 포인트
        box.section().apply{
            txt("GEMS   /   "+data.state,14,if(data.fresh)blue else GemsD.ORANGE_TEXT,true)
            txt("주문 가능 금액",12,sub)
            txt(cap.num("buying_power").krw(),28,ink,true)
            txt("운용한도   "+cap.num("capital_limit").krw()+"     평가손익   "+cap.num("unrealized_pnl").krw(),13,ink)
            txt("총 평가   "+cap.num("total_equity").krw()+"     실현   "+data.perf?.optJSONObject("summary").num("net_realized").krw(),13,ink)
            val equity=cap.num("total_equity")
            if(cap.num("reserved")!=null)txt("미체결 예약   "+cap.num("reserved").krw(),12,ink)
            if(equity!=null && equity>0 && cap.num("buying_power")!=null)txt("평가액 대비 주문 가능   "+(100*cap.num("buying_power")!!/equity).fmt(1)+"%",12,blue,true)
            txt("PC  "+data.status.str("pc_time").clockLabel()+"    계좌  "+cap.str("observed_at").clockLabel(),11,sub)
            row().apply{
                action("장중 "+data.live.size){open("intraday_candidates")}
                action("종가 "+data.close.size){open("closing_candidates")}
                action("계좌"){open("account")}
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
        if(trades.isEmpty())return
        box.txt("주문별 기록",18,ink,true)
        // v4.8.4 — 주문 30건짜리 긴 목록은 기본 접힘.
        val sum = box.section()
        sum.txt("주문 " + trades.size + "건  ·  최근 30건 표시", 12, sub, true)
        if (!sum.listToggle("journal", trades.size, "주문 목록", redraw)) return
        for(t in trades.take(30)){
            box.section().apply{
                txt(t.str("time")+"   "+t.str("venue"),12,sub)
                txt(t.str("name")+"   "+t.str("side")+"   "+t.str("state"),15,ink,true)
                txt("체결 "+t.num("filled").fmt()+" / "+t.num("quantity").fmt()+"주    지정가 "+t.num("limit_price").krw(),13)
                if(t.num("basis")!=null)txt("매도 원가 "+t.num("basis").krw()+"   순손익 "+t.num("pnl").krw(),13)
                if(t.str("reason").isNotEmpty())txt(t.str("reason"),13,sub)
                link(t.str("symbol"),"진입·청산 기록",data)
            }
        }
    }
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
    fun scores(){
        val api=data.status?.optJSONObject("usage")
        // v4.8.5 D안 — 어두운 카드 대신 순백 카드에 보라 포인트
        box.section().apply{
            txt("AI 사용료   ·   추정",14,blue,true)
            txt(data.status.num("api_estimate_usd")?.let{"$"+it.fmt(4)} ?: "비용 미수신",23,ink,true)
            txt("누적 추정액   ·   증권 거래비용과 별도",12,sub)
            for(r in api.list("items"))txt(r.str("provider")+"  "+r.str("source")+"   "+r.num("count").fmt()+"회   "+(r.num("usd")?.let{"$"+it.fmt(5)} ?: "미확정"),13,ink)
            txt("이번 달 기록   "+api.num("calls").fmt()+"회    비용 미확정   "+api.num("missing").fmt()+"회",12,sub)
            val p=api.list("items")
            if(p.isNotEmpty() && api.num("missing")==0.0 && p.all{it.num("usd")!=null}){
                val monthly=p.sumOf{it.num("usd")!!}
                txt("이번 달 확인분   $"+monthly.fmt(4),14,ink,true)
                val at=data.status.str("pc_time").kst()
                if(at!=null && at.dayOfMonth>=2){
                    txt("기록 일평균 환산 월 예상   $"+(monthly*at.toLocalDate().lengthOfMonth()/at.dayOfMonth).fmt(3),12,sub)
                }
                val n=api.num("calls")
                if(n!=null && n>0)txt("호출당 평균   $"+(monthly/n).fmt(5)+"    ·    외부 AI 별도",12,ink)
            }else txt("누락 비용이 있으면 월 예상을 계산하지 않아요.",12,sub)
            val won=data.perf.list("by_day")
            val confirmed=won.filter{it.num("pnl")!=null}
            if(confirmed.size>=2){
                val path=mutableListOf<Double>()
                var sum=0.0
                for(v in confirmed.sortedBy{it.str("day")}){sum+=v.num("pnl")!!;path.add(sum)}
                txt("기간 누적 순실현   "+sum.krw(),15,ink,true)
                addView(GemsChart(a,path,blue,"누적 순실현손익"),LinearLayout.LayoutParams(-1,dp(100)))
                txt("정산된 "+confirmed.size+"일  ·  입출금과 AI 비용 제외",11,sub)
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
        }
    }
}
