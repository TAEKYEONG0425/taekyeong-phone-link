package com.taekyeong.phonelink

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.text.InputType
import android.widget.*
import android.view.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.time.*
import java.time.format.DateTimeFormatter

internal class StockSheet(a:Activity,private var data:GemsDeskData,private val id:String,private val name:String):GemsDeskUi(a) {
    private val pool=Executors.newFixedThreadPool(4)
    private val screen=Dialog(a,android.R.style.Theme_Material_Light_NoActionBar)
    private val chart=GemsCandles(a)
    private val book=column()
    private val facts=column()
    private val trend=column()
    private val title=column()
    private val controls=column()
    private val tape=column()
    private val streams=ArrayDeque<String>()
    private var lastTick=""
    private var period="일"
    private var generation=0
    private var pending=false
    @Volatile private var stopped=false
    private lateinit var summary:TextView
    private lateinit var detail:TextView
    private lateinit var delay:TextView
    private var current:Double?=null
    private var bars=emptyList<MarketBar>()
    private fun picks()=data.picks.filter{it.str("symbol")==this@StockSheet.id}.sortedByDescending{it.str("found_at")}
    private fun plan()=picks().firstOrNull()?.optJSONObject("trade_plan")
    private fun renderFacts(){
        facts.removeAllViews()
        val positions=data.positions.filter{it.str("symbol")==this@StockSheet.id}
        val executions=data.executions.filter{it.str("symbol")==this@StockSheet.id}
        val orders=data.orders.filter{it.str("symbol")==this@StockSheet.id}
        val picks=picks()
        val p=plan()
        facts.section().apply{
            txt("매매 계획",17,ink,true)
            if(p==null)txt("확정된 가격 계획을 수신하지 못했어요.",13,sub)
            else {
                val lo=p.num("buy_low");val hi=p.num("buy_high")
                txt("매수  "+lo.krw()+" – "+hi.krw(),18,teal,true)
                txt("손절  "+p.num("stop").krw()+"     1차 목표  "+p.num("target").krw(),14,ink,true)
                val price=current
                if(price!=null && lo!=null && hi!=null)txt(when{
                    price>hi->"상단보다 "+(price-hi).krw()+" 높음 · 추격 주의"
                    price<lo->"하단보다 "+(lo-price).krw()+" 낮음"
                    else->"표시 시세가 매수 구간 안에 있어요"
                },13,blue,true)
                val rule=picks.first().optJSONObject("plan_rules")
                txt("유효 기한  "+rule.str("valid_until").clockLabel()+"   ·   "+picks.first().str("plan_status"),12,sub)
                // v4.9.2 — 첫 매수 비율은 서버 `plan_rules.first_percent` 만 쓴다(50% 고정값을 넣지 않는다).
                val first=rule.num("first_percent")
                val profit=rule.num("first_profit_percent")
                txt("첫 매수 "+(first?.let{it.fmt()+"%"}?:"미수신")+"  ·  1차 익절 "+(profit?.let{it.fmt()+"%"}?:"미수신")+
                    (if(rule?.optBoolean("add_once_net_winner")==true)"  ·  순수익 중 1회 추가" else ""),12,sub)
                // 선호 구간과 별도인 모델별 절대상한(`chase_cap`). 없으면 `--` 이고 구간 상단으로 대신 채우지 않는다.
                val caps=GemsOps.chaseCaps(picks.first())
                if(caps.isNotEmpty())txt("절대상한   "+caps.joinToString("   ·   "){it.first+" "+GemsJson.group(it.second)+"원"},13,ink,true)
                else txt("절대상한   모델별 chase_cap 미수신(구간 상단으로 대신 보지 않음)",12,sub)
            }
            txt("표시용 가격 비교입니다. 실제 진입 여부는 PC에서 결정합니다.",12,sub)
        }
        facts.section().apply{
            txt("보유와 체결",17,ink,true)
            if(positions.isEmpty())txt("수신한 보유 기록 없음",13,sub)
            for(v in positions)txt(v.num("quantity").fmt()+"주   ·   평단 "+v.num("average_price").krw()+"   ·   평가손익 "+v.num("unrealized_pnl").krw())
            for(v in executions.take(30))txt(v.str("filled_at").clockLabel()+"   "+v.str("venue")+" "+v.str("side")+" "+v.num("quantity").fmt()+"주 @ "+v.num("price").krw(),13)
            for(v in orders.take(15)){
                txt(v.str("time")+"  "+v.str("venue")+"  "+v.str("side")+" "+v.str("state")+"   "+v.num("filled").fmt()+"/"+v.num("quantity").fmt()+"주",13,blue,true)
                if(v.str("progress").isNotBlank())txt(v.str("progress"),12,sub)
                if(v.num("basis")!=null)txt("매도 원가 "+v.num("basis").krw()+"   순손익 "+v.num("pnl").krw(),12,sub)
                if(v.str("reason").isNotBlank())txt(v.str("reason"),13)
            }
            if(executions.isEmpty())txt("실제 체결가가 있는 거래만 차트에 표시해요.",12,sub)
        }
        val closeReview=data.closingScan.reviews[id]
        closeReview?.let { facts.section().closingReview(it) }
        if(picks.isEmpty() && closeReview==null)facts.section().txt("포착 · AI 분석 기록 미수신",14,sub)
        picks.forEach{v->
            if (closeReview!=null && v in data.close && v.str("day")==closeReview.day &&
                closeReview.models.size>=v.optJSONObject("models")?.length().let { it ?: 0 }) return@forEach
            facts.section().apply{
                txt(if(v in data.live)"장중 포착" else "종가 포착",13,teal,true)
                txt(v.hits()+"   ·   순위 점수 "+v.num("rank_score").fmt(1),16,ink,true)
                txt(v.str("found_at").clockLabel()+"   "+v.str("market")+"  "+v.num("price").krw(),12,sub)
                if(v.str("reason").isNotEmpty())txt(v.str("reason"))
                v.num("trade_value")?.let{txt("거래대금 "+(it/1e8).fmt(2)+"억원",13,sub)}
                v.list("hit_reasons").forEach { txt(it.str("label")+"   "+it.str("reason").replace("support_held","지지 유지").replace("prior_resistance_exists","이전 저항선 확인").replace("breakout_this_bar","현재 봉 돌파"),12,sub) }
                txt(v.str("state")+"   "+v.num("score")?.let{"합의 "+it.fmt(1)+"점"}.orEmpty(),16,ink,true)
                aiDetail(v)
            }
        }
        priceRecords()
        facts.section().apply{
            txt("관련 뉴스 · 공시",17,ink,true)
            val items=data.news.filter{it.str("symbol")==this@StockSheet.id}
            if(items.isEmpty())txt("최근 수신 기사에 관련 항목이 없어요.",13,sub)
            for(n in items){
                txt(n.str("classification")+"   "+n.str("initial_grade")+" → "+n.str("reviewed_grade")+"   "+n.str("published_at").clockLabel(),12,blue,true)
                txt(n.str("title"),14,ink,true)
                txt(n.str("source")+"   "+n.str("status"),12,sub)
            }
        }
    }
    /**
     * v4.9.2 — 이 종목의 PC 진입 목록(`system.buy_progress`)과 판단별 가격 기록
     * (`performance.price_watch`·`price_followup`). 장전·장중 판단을 각각 따로 보여 준다.
     */
    private fun priceRecords() {
        val mine = data.progress.rows?.filter { it.review.symbol == id }.orEmpty()
        if (mine.isNotEmpty()) {
            facts.section().apply {
                txt("PC 매수 진행   ·   " + (data.progress.at?.clockLabel() ?: "갱신 시각 미수신"), 16, ink, true)
                if (data.carriedField("system.buy_progress")) txt("이전에 받은 값입니다", 11, GemsD.ORANGE_TEXT)
                for (p in mine) {
                    txt(p.review.phaseText + "   ·   " + (p.review.day ?: "날짜 미수신") + "   ·   판단 ID " + p.review.shortId, 12, sub)
                    txt(
                        "점수 GPT " + (p.scores["GPT"]?.toString() ?: "--") + " · Gemini " + (p.scores["GEMINI"]?.toString() ?: "--") +
                            " · 태콩 " + (p.scores["TAEKONG"]?.toString() ?: "--") + " · 합의 " + (p.score?.let { it.fmt(1) } ?: "--"),
                        13, ink
                    )
                    txt(
                        (p.state ?: "상태 미수신") + (p.status?.let { "   ·   " + it } ?: "") + "   ·   " +
                            when (p.entryAllowed) { true -> "진입 목록 포함"; false -> "진입 목록 밖"; null -> "포함 여부 미수신" },
                        13, if (p.entryAllowed == true) teal else sub, true
                    )
                    txt("매수 구간 " + GemsOps.wonText(p.buyLow) + " – " + GemsOps.wonText(p.buyHigh), 13, ink)
                    txt(
                        GemsOps.qtyText(p.qty) +
                            (p.qty.referencePrice?.let { "   ·   기준가 " + GemsOps.wonText(it) + " (" + GemsOps.basisText(p.qty.basis) + ")" } ?: ""),
                        12, sub
                    )
                }
                txt("예상 수량은 확정 주문량이 아닙니다 · 진입 목록 포함도 주문·체결이 아닙니다.", 11, sub)
            }
        }
        val watch = data.priceWatch?.filter { it.review.symbol == id }.orEmpty()
        val follow = data.priceFollowup?.filter { it.review.symbol == id }.orEmpty()
        if (watch.isEmpty() && follow.isEmpty()) return
        facts.section().apply {
            txt("가격 판단 기록", 16, ink, true)
            for (w in watch) {
                txt(
                    "보류 · " + w.review.phaseText + "   ·   " + (w.review.day ?: "날짜 미수신") +
                        "   ·   점수 " + (w.score?.let { it.fmt(1) } ?: "--"),
                    13, GemsD.ORANGE_TEXT, true
                )
                txt("하단 최댓값 " + GemsOps.wonText(w.maxLow) + "   ·   상단 최솟값 " + GemsOps.wonText(w.minHigh), 12, ink)
                txt(if (w.inverted) "공통 가격 없음 · 구간으로 만들지 않음" else "공통 호가 한 칸 이하 · 재검토 대상", 11, sub)
            }
            for (f in follow) {
                txt(
                    "판단 " + (f.outcome ?: "결과 미수신") + "   ·   " + f.review.phaseText +
                        "   ·   " + (f.review.day ?: "날짜 미수신"),
                    13, ink, true
                )
                txt(
                    "포착가 " + GemsOps.wonText(f.mark.price) + "   →   " +
                        (if (f.mark.decided) "다음 종가 " + GemsOps.wonText(f.mark.laterPrice) + " (" + (f.mark.laterDay ?: "--") + ")"
                        else "다음 거래일 종가 미확정 —"),
                    12, ink
                )
                if (f.mark.decided) txt(
                    "변화   " + (f.mark.changeKrw?.let { (if (it > 0) "+" else "") + GemsJson.group(it) + "원" } ?: "—") +
                        "   ·   " + (f.mark.changePct?.let { (if (it > 0) "+" else "") + it.fmt(2) + "%" } ?: "—"),
                    12, sub
                )
            }
            txt("실제 체결 손익과 별개입니다 · 미확정은 — 로 둡니다.", 11, sub)
        }
    }

    private fun <T> task(fetch:()->T,draw:(T?)->Unit){
        if(stopped)return
        pool.execute{
            val v=runCatching(fetch).getOrNull()
            a.runOnUiThread{if(!stopped && screen.isShowing && !a.isDestroyed && !a.isFinishing)draw(v)}
        }
    }
    private fun loadBars(reset:Boolean=false){
        if(pending && !reset)return
        pending=true
        val key=++generation
        val p=period
        if(reset){bars=emptyList();chart.bind(p,bars,null,emptyList());detail.text="봉 조회 중"}
        task({StockFeed.bars(id,p)}){result->
            if(key!=generation)return@task
            pending=false
            if(result==null){detail.text=if(bars.isEmpty())"봉 조회 실패 · 다시 선택해 주세요" else "갱신 실패 · 직전 자료";return@task}
            bars=result
            chart.bind(p,bars,plan(),data.marks(id))
            detail.text="네이버페이 증권   ·   "+p+(if(p.endsWith("분"))"봉" else "봉")+"   ·   "+bars.size+"개   ·   진행 중인 봉 포함"
        }
    }
    private fun tabs(){
        controls.removeAllViews()
        val row=controls.row()
        StockFeed.windows.forEach{p->
            row.action(p.removeSuffix("분"),period==p){period=p;tabs();loadBars(true)}.apply{textSize=12f;setPadding(0,0,0,0)}
        }
    }
    private fun updateQuote(){
        task({StockFeed.basic(id)}){q->
            if(q==null){current=null;delay.text="현재가 갱신 실패 · 직전 시세"; renderFacts();return@task}
            val stamp=q.str("localTradedAt")
            current=q.num("closePrice")
            title.removeAllViews()
            title.txt(q.str("stockName")+"   "+id+"   ·   "+q.str("stockExchangeName"),15,mint,true)
            title.txt(current.krw()+"    "+q.str("fluctuationsRatio")+"%",25,white,true)
            val other=q.optJSONObject("overMarketPriceInfo")
            if(other.num("overPrice")!=null)title.txt("NXT   "+other.num("overPrice").krw()+"    "+other.str("localTradedAt").clockLabel(),12,mint)
            delay.text="KRX   "+stamp.clockLabel()+"   ·   "+q.str("marketStatus")+"   ·   "+q.str("delayTimeName").ifBlank{"지연 가능"}
            if(stamp!=lastTick && stamp.isNotEmpty()){
                lastTick=stamp;streams.addFirst(stamp.clockLabel()+"      "+current.krw()+"     "+q.str("fluctuationsRatio")+"%")
                if(streams.size>5)streams.removeLast()
                tape.removeAllViews();streams.forEach{tape.txt(it,12,sub)}
            }
            renderFacts()
        }
        task({JSONObject(StockFeed.read(StockFeed.mobile+"/stock/"+id+"/askingPrice"))}){v->
            book.removeAllViews()
            book.txt("매도 잔량          호가          매수 잔량",13,ink,true)
            if(v==null){book.txt("호가 미수신",13,sub);return@task}
            for(side in listOf("sellInfo","buyInfos")){
                for(line in v.list(side).take(5)){
                    val sell=side=="sellInfo"
                    val col=if(sell)blue else red
                    val qty=line.num("count").fmt()
                    val row=book.row()
                    for(s in listOf(if(sell)qty else "",line.num("price").fmt(),if(sell)"" else qty)){
                        row.txt(s,13,col,true).apply{gravity=Gravity.CENTER;layoutParams=LinearLayout.LayoutParams(0,-2,1f)}
                    }
                }
            }
            book.txt("조회  "+LocalTime.now(seoul).format(DateTimeFormatter.ofPattern("HH:mm:ss"))+"   ·   제공처 기준 5호가",12,sub)
        }
    }
    @Volatile private var socket:javax.net.ssl.HttpsURLConnection?=null
    @Volatile private var visibleFeed=false
    private fun stream(){
        val key=GemsApi.token(a)
        if(key.isBlank() || !visibleFeed || stopped || socket!=null)return
        Bg.start("gems-live-stock"){
            runCatching{
                val c=GemsPrivate.connect(GemsApi.base(a),"/quotes/"+id,key)
                socket=c
                try{
                    require(c.responseCode==200 && c.contentType?.startsWith("text/event-stream")==true)
                    c.inputStream.bufferedReader().use{reader->
                        while(visibleFeed && !stopped){
                            val line=reader.readLine()?:break
                            if(!line.startsWith("data: ") || line.length>4096)continue
                            val values=JSONArray(line.removePrefix("data: ")).objects().filter{it.str("code")==id}
                            a.runOnUiThread{
                                if(visibleFeed && !stopped){
                                    latest=values
                                    displayStream()
                                }
                            }
                        }
                    }
                }finally{c.disconnect();socket=null}
            }
            a.runOnUiThread{if(!stopped && visibleFeed)streamRow.postDelayed({stream()},12000)}
        }
    }
    private var latest=listOf<JSONObject>()
    private val streamRow=column()
    private fun displayStream(){
        streamRow.removeAllViews()
        val fresh=latest.filter{row->row.str("trade").kst()?.let{Duration.between(it,LocalDateTime.now(seoul)).seconds in 0..15}==true}
        if(fresh.isEmpty())streamRow.txt(if(GemsApi.configured(a))"키움 체결 표본 대기 · PC 구독 종목만" else "키움 체결 스트림 미연결 · PC 조회 설정 필요",11,sub)
        for(r in fresh)streamRow.txt(r.str("venue")+"  "+r.str("trade").clockLabel()+"  "+r.num("price").krw()+"  누적 "+r.num("volume").fmt()+"주",12,teal,true)
    }
    private var loop=0
    private val pulse=object:Runnable{
        override fun run(){
            if(stopped || !screen.isShowing)return
            if(screen.window?.decorView?.hasWindowFocus()==true && a.lifecycleOK()){
                displayStream()
                if(pool is java.util.concurrent.ThreadPoolExecutor && pool.queue.isEmpty() && pool.activeCount==0){
                    updateQuote()
                    if(loop%3==0 && period.endsWith("분") || loop%8==0) loadBars()
                    if(loop%3==0 && GemsRelay.configured(a) && Prefs.gemsSource(a)!=GemsJson.SOURCE_GATEWAY)task({GemsRelay.fetch(a).takeIf{it.ok}?.relay}){r->
                        if(r!=null){data=GemsDeskData(r);renderFacts();chart.bind(period,bars,plan(),data.marks(id))}
                    }
                    loop++
                }
            }
            title.postDelayed(this,8000)
        }
    }
    private fun Activity.lifecycleOK()=!isFinishing && !isDestroyed

    // ------------------------------------------------------------ v4.8.6 오라클 경유 한 종목 AI 분석
    // 오라클 중계 모드(sslip.io/중계 주소)는 `POST/GET /api/gems/single-review/{day}/{symbol}` 을
    // `GEMS_SINGLE_REVIEW_TOKEN`(읽기 열쇠와 분리) Bearer 로 부른다.
    // PC 게이트웨이 직접 모드의 Tailscale HTTPS 경로(`/api/v1/swing/single-review/…`)도 그대로 둔다.
    private val manualBox=column()
    private var requesting=false
    private var manualTag=0
    private var manualStartAt=0L

    private fun manualTargetMode():SingleReviewMode?=GemsPrivate.singleReviewMode(
        GemsJson.sourceOf(Prefs.gemsSource(a))==GemsJson.SOURCE_RELAY,
        GemsApi.base(a),
        GemsRelay.base(a)
    )

    private fun manualBase(mode:SingleReviewMode):String =
        if(mode==SingleReviewMode.ORACLE_RELAY) GemsRelay.base(a) else GemsApi.base(a)

    private fun askManual(){
        val day=data.closingScan.day
        if(requesting || stopped) return
        if(day==null || !Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}").matches(day)){
            manualBox.txt("PC에서 최근 종가 기준일을 먼저 받아 주세요.",13,sub);return
        }
        val mode=manualTargetMode()
        if(mode==null){
            manualBox.txt("설정에서 오라클 중계 주소 또는 PC Tailscale HTTPS 주소를 확인하세요.",13,sub);return
        }
        if(mode==SingleReviewMode.ORACLE_RELAY){
            val saved=Prefs.gemsSingleReviewToken(a).trim()
            if(saved.isEmpty()){
                promptSingleReviewToken(day)
                return
            }
            val token=GemsPrivate.singleReviewToken(mode,saved,"",Prefs.gemsRelayToken(a))
            if(token==null){
                manualBox.txt("분석 요청 전용 토큰(GEMS_SINGLE_REVIEW_TOKEN)이 조회용 중계 열쇠와 다르지 않거나 형식이 올바르지 않습니다. 설정에서 확인해 주세요.",13,sub);return
            }
            confirmManual(day,mode,token)
            return
        }
        val base=GemsApi.base(a)
        val field=EditText(a).apply{
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint="PC 전용 제어 토큰";isSingleLine=true
            importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        val confirm=AlertDialog.Builder(a).setTitle("$name ($id) 한 종목 분석")
            .setMessage("$day 확정 종가 기준입니다. 분석을 요청할까요? 기존 의견을 먼저 확인합니다. GPT·Gemini 유료 호출과 태콩방 요청이 발생할 수 있습니다. 자동매매에는 반영되지 않습니다.\n$base")
            .setView(field).setNegativeButton("취소",null).setPositiveButton("분석 요청"){_,_ ->
                val key=field.text.toString().trim()
                field.text.clear()
                if(!stopped && !requesting && key.isNotEmpty()) {
                    if(!GemsPrivate.validToken(key)) manualBox.txt("PC 전용 토큰 형식을 확인하세요.",13,sub)
                    else startManual(day,mode,key)
                }
            }.create()
        confirm.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        confirm.show()
    }

    private fun promptSingleReviewToken(day:String){
        val field=EditText(a).apply{
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint="GEMS_SINGLE_REVIEW_TOKEN";isSingleLine=true
            importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        val dlg=AlertDialog.Builder(a).setTitle("분석 요청 전용 토큰")
            .setMessage("오라클 경유 분석 요청에는 조회 열쇠(GEMS_RELAY_TOKEN)와 다른 GEMS_SINGLE_REVIEW_TOKEN 이 필요합니다. 여기에 입력하면 이 폰에 저장합니다.")
            .setView(field).setNegativeButton("닫기",null).setPositiveButton("저장하고 계속"){_,_ ->
                val entered=field.text.toString().trim()
                field.text.clear()
                if(stopped || requesting || entered.isEmpty()) return@setPositiveButton
                if(entered==Prefs.gemsRelayToken(a).trim()){
                    manualBox.txt("조회용 중계 열쇠와 다른 분석 요청 전용 토큰을 넣어 주세요.",13,sub);return@setPositiveButton
                }
                if(!GemsPrivate.validToken(entered)){
                    manualBox.txt("공백 없는 토큰 값을 넣어 주세요.",13,sub);return@setPositiveButton
                }
                Prefs.setGemsSingleReviewToken(a,entered)
                confirmManual(day,SingleReviewMode.ORACLE_RELAY,entered)
            }.create()
        dlg.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dlg.show()
    }

    private fun confirmManual(day:String,mode:SingleReviewMode,token:String){
        if(requesting || stopped) return
        val base=manualBase(mode)
        val where=if(mode==SingleReviewMode.ORACLE_RELAY) "오라클 중계" else "PC Tailscale"
        val confirm=AlertDialog.Builder(a).setTitle("$name ($id) 한 종목 분석")
            .setMessage("$day 확정 종가 기준입니다. 분석을 요청할까요?\n기존 의견을 먼저 확인합니다. GPT·Gemini 유료 호출과 태콩방 요청이 발생할 수 있습니다. 자동매매에는 반영되지 않습니다.\n$where · $base")
            .setNegativeButton("취소",null).setPositiveButton("분석 요청"){_,_ ->
                if(!stopped && !requesting) startManual(day,mode,token)
            }.create()
        confirm.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        confirm.show()
    }

    private fun startManual(day:String,mode:SingleReviewMode,token:String){
        requesting=true
        val tag=++manualTag
        manualStartAt=android.os.SystemClock.elapsedRealtime()
        manualBox.removeAllViews()
        manualBox.txt(if(mode==SingleReviewMode.ORACLE_RELAY) "오라클 중계로 개별 분석 요청 중 · 최대 40초 기다립니다" else "PC에 개별 분석 요청 중 · 최대 40초 기다립니다",13,blue)
        val base=manualBase(mode)
        pool.execute { fetchManual(mode,base,token,day,true,tag) }
    }

    private class ManualReply(val code:Int,val body:String)
    private class ManualResult(val review:GemsScan.SessionReview?,val pending:Boolean)

    private fun parseManual(body:String,day:String,symbol:String):ManualResult?{
        val obj=runCatching{JSONObject(body)}.getOrNull() ?: return null
        val row=obj.optJSONObject("review") ?: obj.optJSONObject("row") ?: obj
        val review=GemsScan.manualRow(row,day)?.takeIf{it.symbol==symbol}
        val pending=obj.optBoolean("pending") || row.optBoolean("pending")
        if(review==null && !pending) return null
        return ManualResult(review,pending)
    }

    private fun manualError(code:Int,body:String):String{
        val server=runCatching{
            val o=JSONObject(body)
            listOf("error","message","detail").firstNotNullOfOrNull{k->o.optString(k).trim().takeIf{it.isNotEmpty()}}
        }.getOrNull()
        return when(code){
            200 -> server ?: "결과 미확인 · 응답을 해석하지 못했습니다. 자동 재요청하지 않습니다."
            401,403 -> "분석 요청이 거절되었습니다 · 분석 요청 전용 토큰(GEMS_SINGLE_REVIEW_TOKEN)을 확인하세요"+(server?.let{" (서버: $it)"}?: "")
            404 -> "분석 요청 경로를 찾지 못했습니다 · 중계 서버 버전을 확인하세요"
            409 -> server ?: "이미 처리 중이거나 상태가 바뀌었습니다"
            429 -> "분석 요청 한도에 걸렸습니다"+(server?.let{" · $it"}?: " · 잠시 뒤 다시 시도하세요")
            in 500..599 -> server ?: "서버 오류(HTTP $code)"
            else -> server ?: "결과 미확인(HTTP $code) · 연결과 기준일을 확인하세요"
        }
    }

    private fun fetchManual(mode:SingleReviewMode,base:String,key:String,day:String,submit:Boolean,tag:Int){
        if(stopped || tag!=manualTag)return
        val reply=runCatching {
            val url=GemsPrivate.singleReviewUrl(mode,base,day,id)
            val conn=GemsPrivate.open(url,key)
            try {
                if(submit){
                    conn.requestMethod="POST";conn.doOutput=true
                    conn.setRequestProperty("Content-Type","application/json")
                    conn.setRequestProperty("Accept","application/json")
                    val bytes="""{"confirm":true}""".toByteArray(Charsets.UTF_8)
                    conn.setFixedLengthStreamingMode(bytes.size)
                    conn.outputStream.use { it.write(bytes) }
                }
                val code=conn.responseCode
                val stream=if(code in 200..299) conn.inputStream else conn.errorStream
                val body=stream?.bufferedReader()?.use{it.readText()}.orEmpty()
                ManualReply(code,body)
            } finally {conn.disconnect()}
        }.getOrNull()
        a.runOnUiThread {
            if(stopped || tag!=manualTag)return@runOnUiThread
            manualBox.removeAllViews()
            val elapsed=android.os.SystemClock.elapsedRealtime()-manualStartAt
            val result=reply?.takeIf{it.code in 200..299}?.let{parseManual(it.body,day,id)}
            requesting=result?.pending==true && elapsed<40_000L
            when{
                reply==null -> manualBox.txt("결과 미확인 · 연결, 분석 요청 전용 토큰, 기준일을 확인하세요. 자동 재요청하지 않습니다.",13,sub)
                reply.code !in 200..299 -> manualBox.txt(manualError(reply.code,reply.body),13,sub)
                result==null -> manualBox.txt(manualError(reply.code,reply.body),13,sub)
                result.review==null -> manualBox.txt(if(requesting) "분석 진행 중 · 최대 40초 기다립니다" else "40초 안에 분석 결과를 받지 못했습니다 · 잠시 뒤 다시 확인하세요.",13,if(requesting) blue else sub)
                else -> {
                    manualBox.closingReview(result.review)
                    if(result.pending && !requesting) manualBox.txt("40초가 지나 더 기다리지 않았습니다 · 위는 지금까지 받은 의견입니다.",12,sub)
                }
            }
            if(requesting) manualBox.postDelayed({
                if(!stopped && tag==manualTag) pool.execute { fetchManual(mode,base,key,day,false,tag) }
            },2000)
        }
    }

    fun show(){
        if(!StockFeed.code.matches(id))return
        val wrap=column()
        wrap.setPadding(dp(13),dp(6),dp(13),dp(28));wrap.setBackgroundColor(GemsD.BG)
        val top=wrap.row()
        top.action("‹  돌아가기"){screen.dismiss()}
        top.action("시세 갱신",true){if(pool is java.util.concurrent.ThreadPoolExecutor && pool.activeCount==0){updateQuote();loadBars()}}
        wrap.section(ink).apply{
            title.txt(name+"  "+id+"   ·   조회 중",16,white,true)
            addView(title);delay=txt("네이버페이 증권",12,0xffbdcde5.toInt())
            addView(controls);tabs()
            detail=txt("차트",11,white)
            summary=txt("",11,white)
            chart.describe={summary.text=it}
            chart.contentDescription="봉을 터치해 시가 고가 저가 종가 거래량과 해당 기록 확인"
            addView(chart,LinearLayout.LayoutParams(-1,dp(256)))
            txt("주황 MA5    보라 MA20    민트 매수 구간",11,white)
            txt("B 매수   S 매도   N 뉴스   ! 포착   ·   봉을 터치하세요",11,white)
            row().apply{action("‹ 이전"){chart.move(1)};action("확대"){chart.zoom(-12)};action("축소"){chart.zoom(12)};action("최근 ›"){chart.move(-1)}}
        }
        wrap.addView(streamRow);displayStream()
        // v4.8.5 한 종목 AI 분석 — D안 카드 · 합의 게이지/3인 프로그레스 바로 결과를 보여 준다.
        wrap.section().apply{
            txt("한 종목 AI 분석",17,ink,true)
            txt("최근 확정 종가 · GPT / Gemini / 태콩 · 조회 전용",12,sub)
            action("이 종목 분석 요청",true){ askManual() }
            addView(manualBox)
        }
        data.closingScan.manual[id]?.let { manualBox.closingReview(it) }
        wrap.addView(facts);renderFacts()
        wrap.section().apply{addView(book);txt("현재가 변화  ·  화면 열림 중 8초 간격",13,ink,true);addView(tape)}
        wrap.section().apply{txt("투자자별 순매수  ·  주",15,ink,true);addView(trend)}
        screen.setContentView(ScrollView(a).apply{addView(wrap)})
        screen.window?.statusBarColor=ink
        screen.setOnDismissListener{stopped=true;visibleFeed=false;socket?.disconnect();title.removeCallbacks(pulse);pool.shutdownNow()}
        screen.show()
        screen.window?.decorView?.viewTreeObserver?.addOnWindowFocusChangeListener{focused->
            visibleFeed=focused
            if(focused)stream() else socket?.disconnect()
        }
        updateQuote();loadBars(true)
        task({JSONArray(StockFeed.read(StockFeed.mobile+"/stock/"+id+"/trend?pageSize=5&page=1")).objects()}){rows->
            if(rows.isNullOrEmpty())trend.txt("수급 자료 미수신",13,sub)
            rows?.forEach{trend.txt(it.str("bizdate")+"    외국인 "+it.str("foreignerPureBuyQuant")+"    기관 "+it.str("organPureBuyQuant"),12)}
        }
        title.postDelayed(pulse,8000)
    }
}
