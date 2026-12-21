package com.taekyeong.phonelink

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*
import org.json.JSONObject
import java.time.*
import java.util.concurrent.Executors

// v4.8.5 — GEMS D안 팔레트 (GemsThemeD.kt 의 GemsD 와 같은 값)
internal const val ink=0xff1D2438.toInt()
internal const val sub=0xff8A8FA3.toInt()
internal const val blue=0xff6A5AE0.toInt()
internal const val teal=0xff0E8F6F.toInt()
internal const val red=0xffF04452.toInt()
internal const val light=0xffF4F1EA.toInt()
internal const val mint=0xffC9BFFF.toInt()
internal const val white=0xffffffff.toInt()
internal val routes=listOf("dante_256","dante_rice_bowl_stage3","dante_pullback","dante_ma_strike","dante_gonguri","NEWS_ONLY")
internal fun JSONObject.hits():String {
    val a=optJSONArray("searchers") ?: return ""
    return (0 until a.length()).map { a.optString(it) }.map{ s-> routes.indexOf(s).let{if(it<0)s else ""+(it+1)+"호"} }.distinct().sorted().joinToString(" · ")
}
internal class GemsDeskData(private val relay:GemsJson.Relay?, val link:GemsLink.Info = GemsLink.Info.UNKNOWN){
    private val values=relay?.sections?.mapValues { runCatching{ JSONObject(it.value) }.getOrNull() }.orEmpty()
    fun sec(k:String)=values[k]
    /** 섹션 안의 한 키를 JSON 글자로 — 없거나 null 이면 null(압축 블록·객체 모두). */
    private fun raw(k:String,key:String):String?{
        val v=values[k]?.opt(key) ?: return null
        if(v==JSONObject.NULL)return null
        return v.toString()
    }
    val root=sec("system")
    val status=root?.optJSONObject("system")
    val capital=root?.optJSONObject("capital")
    val positions=sec("account").list("positions")
    val orders=sec("account").list("orders")
    val executions=sec("account").list("fills").filter{it.str("scope")=="execution" && it.num("price")!=null && it.str("filled_at").kst()!=null}
    val news=sec("news").list("articles")
    val live=sec("intraday_candidates").list("candidates")
    val close=sec("closing_candidates").list("candidates")
    val picks=live+close
    val perf=sec("performance")
    val history=sec("search_history").list("rows")
    /** v4.8.1 — 종가 검색 전체 결과(`searchers.closing_scan`, 압축될 수 있음). */
    val closingScan by lazy{ GemsScan.closingScan(raw("searchers","closing_scan")) }
    /** v4.8.1 — 장중 누적 포착·6호 뉴스·AI 판단 이력(`search_history.session`). */
    val session by lazy{ GemsScan.session(raw("search_history","session")) }
    /** v4.8.1 — 지금 장중 실시간 포착(`system.system.live_scan`). */
    val liveScan by lazy{ GemsScan.liveScan(status?.opt("live_scan")?.let{ if(it==JSONObject.NULL)null else it.toString() }) }
    /** v4.8.1 — 전체 포착 ⟷ 유료 AI 분석 대상(`system.system.funnel`). */
    val funnel by lazy{ GemsScan.funnel(status?.optJSONObject("funnel")) }
    /** 이름표는 종가·세션 두 블록을 합쳐 쓴다. */
    val scanNames by lazy{ GemsScan.mergeNames(closingScan.names,session.names) }
    /** 오라클 `ai_scores` 의 한 종목 점수표 — 화면의 합의 줄이 쓴다. */
    fun aiScore(symbol:String):GemsJson.ConsensusRow? = relay?.scores?.forSymbol(symbol)
    /** 오라클 중계로 읽었는가 — 아니면 검색 이력 블록이 아예 없다. */
    val relayed:Boolean get() = relay != null
    /** v4.9.0 — 이번 응답에 없어 직전 값을 그대로 쓴 섹션(화면에 '이전 수신'으로 표시). */
    val carried:Set<String> get() = relay?.carried ?: emptySet()
    fun sectionAt(k:String):String? = relay?.at(k)
    /** v4.9.0 — 운용본(`pc/ops-20261217`) 자금·단계·사용료·알림 해석. 없으면 null(`--`). */
    val opsCapital by lazy{ GemsOps.capital(capital,sec("account"),perf) }
    val opsFunnel by lazy{ GemsOps.funnel(status) }
    /** v5.0.5 — 자료 준비 현황(`system.system.readiness`·PC 내부 상태 9종·오라클 funnel 의 현재 값). */
    val readiness by lazy{ GemsOps.readiness(root,status,sec("account"),opsFunnel) }
    val usage by lazy{ GemsOps.usage(status,LocalDate.now(seoul).lengthOfMonth()) }
    val alerts by lazy{ GemsOps.alerts(status) }
    val stages by lazy{ GemsOps.stageRows(picks,orders) }
    val returns by lazy{ GemsOps.returns(perf) }
    val modelStats by lazy{ GemsOps.modelStats(perf) }
    val searcherStats by lazy{ GemsOps.searcherStats(closingScan,perf?.optJSONArray("reviews")?.objects() ?: emptyList()) }
    /**
     * v4.9.2 — PC 진입 목록(`system.buy_progress`)과 예상 수량, 판단별 가격 기록
     * (`performance.price_watch`·`price_followup`). `null` 은 미수신(0건과 다름)이다.
     */
    val progress by lazy{ GemsOps.progress(root,status) }
    /** v5.0.5 — 신규 심사 진단(`sections.system.rule_diagnostics`, version 1). 없거나 모르는 버전이면 null. */
    val diagnostics by lazy{ GemsDiagnostics.parse(root, scanNames) }
    val diagnosticsVersion by lazy{ GemsDiagnostics.versionOf(root) }
    val priceWatch by lazy{ GemsOps.watch(perf) }
    val priceFollowup by lazy{ GemsOps.followup(perf) }
    /** 이 칸이 지난 응답 값인가 — 화면에 '이전 수신'을 적는다. */
    fun carriedField(name:String):Boolean = relay?.carriedFields?.contains(name)==true
    /** 다음 시작 예약 시각 — PC 가 아직 보내지 않으면 빈 글자(화면은 `미수신`). */
    val nextStart get()=status.str("next_start_at").ifBlank{status.str("next_start").ifBlank{status.str("queued_start_at")}}
    /**
     * 무거운 블록(압축 해제·2,800행 JSON)을 **백그라운드에서 미리** 읽어 둔다.
     * 화면을 그리는 메인 스레드에서 zlib 을 풀지 않게 하려는 것이다(실패는 삼키고 화면이 사유를 보여 준다).
     */
    fun warm(){
        runCatching{ closingScan }
        runCatching{ session }
        runCatching{ liveScan }
        runCatching{ funnel }
        runCatching{ scanNames }
    }
    val age get()=status.str("pc_time").kst()?.let{ Duration.between(it,LocalDateTime.now(seoul)).seconds }
    val fresh get()=age?.let{it in 0..90}==true && relay?.ok!=false && "system" !in carried
    var controlState: GemsRun? = null
    val runState get() = controlState ?: GemsRun.from(status, fresh && "system" !in carried)
    val state get() = if (!fresh) "연결 확인 필요" else "실거래 " + runState.label
    fun why():String=when{
        !fresh -> "PC 시각을 확인할 수 없거나 90초가 지났어요. 이전 자료로 주문 가능 여부를 판단할 수 없어요."
        status.str("runner")!="ACTIVE" -> "$state · 검색과 분석은 별도로 진행될 수 있어요."
        status.str("blockers").isNotBlank()->status.str("blockers")
        sec("account")?.optJSONObject("account")?.optBoolean("reconciled")!=true -> "계좌 대조 완료 여부가 확인되지 않아요."
        capital.num("buying_power")?.let{it<=0}==true->"주문 가능 금액이 부족해요."
        picks.isEmpty()->"현재 수신한 후보가 없어요."
        else->"아래 후보의 가격 조건과 PC 판단을 확인하세요. 매수 구간에 들어와도 주문이 확정되지는 않아요."
    }
    fun marks(id:String):List<ChartMark>{
        fun List<JSONObject>.mine()=filter{it.str("symbol")==id}
        return executions.mine().mapNotNull{r-> r.str("filled_at").kst()?.let{ChartMark(it,r.num("price"),r.str("side")+" "+r.num("quantity").fmt()+"주")}}+
            news.mine().mapNotNull{r->r.str("published_at").kst()?.let{ChartMark(it,null,"뉴스 · "+r.str("title"))}}+
            picks.mine().mapNotNull{r->r.str("found_at").kst()?.let{ChartMark(it,null,"포착 · "+r.hits())}}
    }
}

internal open class GemsDeskUi(val a:Activity){
    fun dp(x:Int)=(x*a.resources.displayMetrics.density+.5f).toInt()
    fun bg(col:Int,r:Int=16,stroke:Int=0,strokeDp:Int=1)=GradientDrawable().apply{
        setColor(col);cornerRadius=dp(r).toFloat()
        if(stroke!=0)setStroke(dp(strokeDp),stroke)
    }
    /** v4.8.5 D안 카드 — 순백/크림 바탕 + #EFEAE0 테두리 + 20dp 둥근 모서리. */
    fun cardBg(fill:Int=GemsD.CARD,r:Int=20,stroke:Int=GemsD.BORDER)=bg(fill,r,stroke)
    fun column()=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL}
    fun LinearLayout.section(col:Int=GemsD.CARD):LinearLayout=column().also{
        it.background=cardBg(col)
        it.setPadding(dp(15),dp(13),dp(15),dp(15))
        addView(it,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(10)})
    }
    fun LinearLayout.txt(s:String,size:Int=14,c:Int=ink,b:Boolean=false):TextView=TextView(a).also{
        it.text=s;it.textSize=size.toFloat();it.setTextColor(c);it.setLineSpacing(dp(2).toFloat(),1f)
        it.setPadding(0,dp(4),0,dp(3)); if(b)it.setTypeface(it.typeface,Typeface.BOLD)
        addView(it,LinearLayout.LayoutParams(-1,-2))
    }
    fun LinearLayout.row()=LinearLayout(a).also{ addView(it,LinearLayout.LayoutParams(-1,-2)) }
    fun LinearLayout.action(s:String,strong:Boolean=false,click:()->Unit):TextView{
        val v=txt(s,13,if(strong)white else blue,true)
        v.gravity=Gravity.CENTER;v.minHeight=dp(44)
        v.setPadding(dp(12),dp(6),dp(12),dp(6))
        // v4.8.5 D안 — 굵은 단추는 다크 네이비 알약, 보통 단추는 연보라 알약
        v.background=bg(if(strong)GemsD.NAVY else GemsD.PURPLE_LIGHT,18)
        v.layoutParams=LinearLayout.LayoutParams(if(orientation==LinearLayout.HORIZONTAL)0 else -1,-2,if(orientation==LinearLayout.HORIZONTAL)1f else 0f).apply{topMargin=dp(6);marginEnd=dp(3)}
        v.setOnClickListener{click()};return v
    }
    /** D안 작은 알약 라벨 — 상태·배지에 쓴다. */
    fun pill(text:String,fill:Int,fg:Int,size:Float=10.5f):TextView=TextView(a).apply{
        this.text=text;textSize=size;setTypeface(typeface,Typeface.BOLD)
        setTextColor(fg);background=bg(fill,99);setPadding(dp(8),dp(3),dp(8),dp(3));maxLines=1
    }
    /**
     * v4.8.5 D안 — GPT · Gemini · 태콩 3인 컬러 프로그레스 바.
     * 점수 비례 막대(초록·파랑·주황) + 수치, 응답이 없으면 `--` 와 빈 막대.
     */
    fun LinearLayout.scoreBars(gpt:Long?,gemini:Long?,taekong:Long?){
        val line=row();line.setPadding(0,dp(8),0,0)
        val entries=listOf(
            Triple("GPT",gpt,intArrayOf(GemsD.GPT,GemsD.GPT_2)),
            Triple("Gemini",gemini,intArrayOf(GemsD.BLUE,GemsD.BLUE_2)),
            Triple("태콩",taekong,intArrayOf(GemsD.ORANGE,GemsD.ORANGE_2))
        )
        entries.forEachIndexed{idx,(label,score,colors)->
            val cell=column()
            val head=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
            head.addView(TextView(a).apply{
                text=label;textSize=10.5f;setTextColor(GemsD.MID);setTypeface(typeface,Typeface.BOLD)
                layoutParams=LinearLayout.LayoutParams(0,-2,1f)
            })
            head.addView(TextView(a).apply{
                text=score?.toString() ?: "--";textSize=11.5f
                setTextColor(if(score!=null)GemsD.INK else GemsD.SUB);setTypeface(typeface,Typeface.BOLD)
            })
            cell.addView(head,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(3)})
            val track=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;background=bg(GemsD.TRACK,99)}
            if(score!=null){
                val frac=(score.coerceIn(0L,100L)/100.0).toFloat()
                if(frac>0f){
                    track.addView(View(a).apply{
                        background=GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,colors).apply{cornerRadius=dp(99).toFloat()}
                    },LinearLayout.LayoutParams(0,dp(6),frac))
                    if(frac<1f)track.addView(View(a),LinearLayout.LayoutParams(0,dp(6),1f-frac))
                }else track.addView(View(a),LinearLayout.LayoutParams(-1,dp(6)))
            }else track.addView(View(a),LinearLayout.LayoutParams(-1,dp(6)))
            cell.addView(track,LinearLayout.LayoutParams(-1,dp(6)))
            line.addView(cell,LinearLayout.LayoutParams(0,-2,1f).apply{if(idx<entries.lastIndex)marginEnd=dp(8)})
        }
    }
    /** D안 검색기 포착·유료 분석 배지 — 흰 글자 대신 크림/연보라 알약. */
    fun LinearLayout.captureBadgeView(text:String,paid:Boolean,muted:Boolean=false){
        if(text.isBlank())return
        val view=if(muted)pill(text,GemsD.TRACK,GemsD.SUB) else if(paid)pill(text,GemsD.PURPLE_LIGHT,GemsD.PURPLE)
            else pill(text,GemsD.ORANGE_LIGHT,GemsD.ORANGE_TEXT)
        addView(view,LinearLayout.LayoutParams(-2,-2).apply{topMargin=dp(5)})
    }
    /**
     * v4.8.5 D안 — 후보 카드 하나.
     * 합의 점수 도넛 게이지 + 3인 컬러 프로그레스 바. 모델 의견이 하나뿐이고 합의가 없으면
     * D안의 `덕성` 카드처럼 한 줄 프로그레스 바로 그린다.
     */
    fun LinearLayout.candidateCard(c:GemsScorecard,onClick:(()->Unit)?=null):LinearLayout{
        val card=column()
        card.background=cardBg(GemsD.CARD,20,GemsD.BORDER)
        card.setPadding(dp(15),dp(12),dp(15),dp(13))
        val stateText=c.state?.takeIf{it.isNotBlank()}
        val priceText=if(c.price!=null)GemsJson.group(c.price)+"원" else "--"
        val changeText=c.changePct?.let{ (if(it>0)"+" else "")+String.format(java.util.Locale.US,"%.2f",it)+"%" }
        val changeColor=c.changePct?.let{ if(it>=0)GemsD.UP else GemsD.DOWN } ?: GemsD.SUB
        if(c.modelCount<=1 && c.score==null && !c.paid){
            // 한 모델만 있는 개별 응답 — 한 줄 프로그레스 바
            val line=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
            val left=column()
            val nl=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
            nl.addView(TextView(a).apply{text=c.name;textSize=15f;setTextColor(GemsD.INK);setTypeface(typeface,Typeface.BOLD)})
            nl.addView(TextView(a).apply{text="  "+c.code;textSize=11.5f;setTextColor(GemsD.SUB)})
            left.addView(nl)
            val pl=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
            pl.addView(TextView(a).apply{text=priceText;textSize=12f;setTextColor(GemsD.INK);setTypeface(typeface,Typeface.BOLD)})
            if(changeText!=null)pl.addView(TextView(a).apply{text="  "+changeText;textSize=12f;setTextColor(changeColor);setTypeface(typeface,Typeface.BOLD)})
            left.addView(pl)
            line.addView(left,LinearLayout.LayoutParams(0,-2,1f))
            val right=column()
            val hit=when{
                c.gemini!=null->Triple("Gemini",c.gemini,GemsD.BLUE)
                c.gpt!=null->Triple("GPT",c.gpt,GemsD.GPT)
                else->Triple("태콩",c.taekong,GemsD.ORANGE)
            }
            val rh=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
            rh.addView(TextView(a).apply{
                text=hit.first+(hit.second?.let{"  ${it}점"} ?: "  --");textSize=11f;setTextColor(GemsD.MID);setTypeface(typeface,Typeface.BOLD)
                layoutParams=LinearLayout.LayoutParams(0,-2,1f)
            })
            rh.addView(TextView(a).apply{
                text=hit.second?.toString() ?: "--";textSize=16f;setTextColor(if(hit.second!=null)hit.third else GemsD.SUB);setTypeface(typeface,Typeface.BOLD)
            })
            right.addView(rh,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(4)})
            val track=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;background=bg(GemsD.TRACK_BLUE,99)}
            if(hit.second!=null && hit.second!!>0){
                val frac=(hit.second!!.coerceIn(0L,100L)/100.0).toFloat()
                track.addView(View(a).apply{
                    background=GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,when(hit.first){"GPT"->intArrayOf(GemsD.GPT,GemsD.GPT_2);"태콩"->intArrayOf(GemsD.ORANGE,GemsD.ORANGE_2);else->intArrayOf(GemsD.BLUE,GemsD.BLUE_2)}).apply{cornerRadius=dp(99).toFloat()}
                },LinearLayout.LayoutParams(0,dp(7),frac))
                if(frac<1f)track.addView(View(a),LinearLayout.LayoutParams(0,dp(7),1f-frac))
            }else track.addView(View(a),LinearLayout.LayoutParams(-1,dp(7)))
            right.addView(track,LinearLayout.LayoutParams(-1,dp(7)))
            line.addView(right,LinearLayout.LayoutParams(0,-2,1f).apply{marginStart=dp(10)})
            card.addView(line)
        }else{
            val top=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
            val left=column()
            val nl=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
            nl.addView(TextView(a).apply{text=c.name;textSize=17f;setTextColor(GemsD.INK);setTypeface(typeface,Typeface.BOLD);maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END})
            nl.addView(TextView(a).apply{text="  "+c.code;textSize=11.5f;setTextColor(GemsD.SUB)})
            if(stateText!=null){
                val warmText=stateText.contains("보류")||stateText.contains("대기")||stateText.contains("관망")
                val danger=stateText.contains("제외")||stateText.contains("불가")||stateText.contains("거절")
                val p=when{
                    danger->pill(stateText,0xFFFFE4E8.toInt(),0xFFC03346.toInt())
                    warmText->pill(stateText,GemsD.ORANGE_LIGHT,GemsD.ORANGE_TEXT)
                    else->pill(stateText,GemsD.PURPLE_LIGHT,GemsD.PURPLE)
                }
                nl.addView(p,LinearLayout.LayoutParams(-2,-2).apply{marginStart=dp(6)})
            }
            left.addView(nl)
            val pl=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
            pl.addView(TextView(a).apply{text=priceText;textSize=12f;setTextColor(GemsD.INK);setTypeface(typeface,Typeface.BOLD)})
            if(changeText!=null)pl.addView(TextView(a).apply{text="  "+changeText;textSize=12f;setTextColor(changeColor);setTypeface(typeface,Typeface.BOLD)})
            pl.addView(TextView(a).apply{
                text=when{
                    c.opinionOnly->"  ·  개별 응답"
                    c.modelCount>0||c.score!=null->"  ·  AI 3인 점수"
                    else->"  ·  AI 분석 대기"
                };textSize=11f;setTextColor(GemsD.SUB)
            })
            left.addView(pl,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(2)})
            top.addView(left,LinearLayout.LayoutParams(0,-2,1f))
            top.addView(GemsDonutGauge(a,c.score),LinearLayout.LayoutParams(dp(62),dp(62)).apply{marginStart=dp(8)})
            card.addView(top)
            card.scoreBars(c.gpt,c.gemini,c.taekong)
        }
        if(!c.summary.isNullOrBlank()){
            card.addView(TextView(a).apply{text=c.summary;textSize=11.5f;setTextColor(GemsD.SUB);setPadding(0,dp(5),0,0)})
        }
        if(onClick!=null){
            card.isClickable=true
            card.setOnClickListener{onClick()}
        }
        addView(card,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(8)})
        return card
    }
    /**
     * v4.8.4 — 긴 목록 카드의 공통 접기/펼치기. 단추를 카드에 붙이고 **펼쳐져 있으면 true**.
     * 접힌 카드는 제목·요약 줄과 단추만 남아 아래 카드가 바로 보인다.
     */
    fun LinearLayout.listToggle(key: String, total: Int, noun: String = "목록", redraw: () -> Unit): Boolean {
        val fold = GemsFolds.of(key)
        action(GemsScanList.toggleLabel(fold.open, total, noun)) {
            fold.toggle()
            redraw()
        }
        return fold.open
    }
    fun LinearLayout.link(id:String,name:String,data:GemsDeskData){
        if(StockFeed.code.matches(id)) action((name.ifBlank{id})+"   ·   차트와 판단 근거   ›"){StockSheet(a,data,id,name).show()}
    }
    fun LinearLayout.closingReview(review: GemsScan.SessionReview, compact: Boolean = false) {
        val total = if (review.opinionOnly) null else review.consensus
        if (!compact) {
            // v4.8.5 D안 — 합의 점수 도넛 게이지와 3인 컬러 프로그레스 바를 먼저 보여 준다.
            val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val headText = column()
            headText.txt("${review.day ?: "--"} 종가   ·   ${review.state ?: "판단 대기"}" +
                (total?.let { "   ·   합의 ${GemsDonutGauge.formatScore(it)}점" } ?: ""), 14, ink, true)
            if (review.opinionOnly) headText.txt("개별 응답 · 합의 기록 없음", 12, sub)
            head.addView(headText, LinearLayout.LayoutParams(0, -2, 1f))
            head.addView(GemsDonutGauge(a, total), LinearLayout.LayoutParams(dp(56), dp(56)).apply { marginStart = dp(8) })
            addView(head)
            val models = review.models.associateBy { it.id.uppercase() }
            fun scoreOf(key: String): Long? = models[key]?.score
            scoreBars(scoreOf("GPT"), scoreOf("GEMINI"), scoreOf("TAEKONG"))
        } else {
            // 후보 카드 안 — 카드가 이미 게이지와 3인 바를 그렸으니 날짜·개별 근거만 덧붙인다.
            txt("${review.day ?: "--"} 종가 기준   ·   AI 3인 상세" + if (review.opinionOnly) "   ·   개별 응답(합의 아님)" else "", 12, sub, true)
        }
        val models = review.models.associateBy { it.id.uppercase() }
        for ((key, label) in listOf("GPT" to "GPT", "GEMINI" to "Gemini", "TAEKONG" to "태콩")) {
            val vote = models[key]
            val note = when {
                vote != null -> listOfNotNull(vote.score?.let { "${it}점" } ?: "점수 미수신", vote.verdict).joinToString("  ·  ")
                key == "TAEKONG" -> "응답 미수신"
                review.analysisStatus == "한 모델만 유효" -> "유효 응답 없음"
                else -> review.analysisStatus?.takeUnless { it == "완료" } ?: "응답 미수신"
            }
            txt("$label   $note", 13, if (vote == null) sub else blue, true)
            if (vote != null) txt(vote.reason?.replace(Regex("^PLAN=[0-9,]+ *"),"")?.takeIf { it.isNotBlank() }
                ?: "근거 미수신", 13)
            vote?.tradePlan?.let { txt(it, 12, sub) }
        }
    }

    fun LinearLayout.models(v:JSONObject){        val models=v.optJSONObject("models")
        models?.keys()?.asSequence()?.toList()?.forEach{k->
            val m=models.optJSONObject(k)
            val name=mapOf("GOLD" to "금콩","TAEKONG" to "태콩","GEMINI" to "Gemini","MUSE" to "뮤즈")[k]?:k
            txt(name+"   "+m.num("score")?.let{it.fmt(1)+"점"}.orEmpty()+"   "+m.str("verdict"),14,blue,true)
            txt(m.str("reason").ifBlank{m.str("basis")}.ifBlank{"근거 미수신"},13)
            if(m.str("plan_reason").isNotEmpty())txt(m.str("plan_reason"),12,sub)
        }
        if(models==null || models.length()==0) txt("아직 수신한 AI 의견이 없어요.",13,sub)
    }

    /**
     * v4.9.0 — AI 판단 상세. 장중/종가 구분, 2인·3인 합의, 모델별 점수·의견·근거·위험,
     * 매수 구간·손절·목표, 분할매수·불타기·분할익절, 계획 유효기간, 포착 검색기 근거까지.
     *
     *  - 합의 결과를 주문 승인처럼 적지 않는다. `display_only` 는 '참고용'으로 구분한다.
     *  - 태콩 응답이 없으면 '미수신'과 합의 참여 여부를 함께 적는다.
     *  - 없는 값은 `--`·`미수신`이다(0·추정으로 채우지 않는다).
     */
    fun LinearLayout.aiDetail(v:JSONObject){
        val consensus=GemsOps.consensus(v)
        txt("AI 판단   ·   "+GemsOps.phaseLabel(v.str("phase")),14,ink,true)
        txt("합의   "+consensus.label+"   ·   "+consensus.reflection,13,
            if(consensus.displayOnly)GemsD.ORANGE_TEXT else ink,true)
        val join=when{
            consensus.taekongJoined->"태콩 참여"
            consensus.taekongPending->"태콩 응답 미수신"
            consensus.participants.isEmpty()->"참여 모델 미수신"
            else->"태콩 미선택"
        }
        txt("참여   "+(consensus.participants.joinToString(", ").ifBlank{"--"})+"   ·   "+join,12,sub)
        if(consensus.executionState!=null||consensus.executionMode!=null){
            txt("실행 판정   "+(consensus.executionState?:"--")+(consensus.executionMode?.let{"   ·   "+it}?:"")+"   ·   주문 승인 아님",12,sub)
        }
        // v4.9.2 — 같은 종목이라도 장전(PRE)·장중(INTRADAY) 판단은 다른 기록이다.
        // 판단 ID(source_review_id)를 함께 적어 두 판단을 덮어쓰지 않게 한다.
        val ref=v.str("source_review_id").ifBlank{v.str("review_id")}
        txt("판단 구분   "+GemsOps.phaseLabel(v.str("phase"))+
            (if(ref.length>=8) "   ·   판단 ID "+ref.take(10)+"…" else "   ·   판단 ID 미수신"),12,sub)
        val votes=GemsOps.votes(v)
        for(vote in votes){
            val label=when(vote.id){"GEMINI"->"Gemini";"TAEKONG"->"태콩";else->vote.id}
            txt(label+"   "+(vote.score?.let{"${it}점"}?:"점수 미수신")+"   "+(vote.verdict?:"의견 미수신"),14,blue,true)
            val entry=listOfNotNull(
                vote.entry?.let{"진입 "+it}, vote.holding?.let{"보유 "+it}
            ).joinToString("  ·  ")
            if(entry.isNotBlank())txt(entry,12,sub)
            vote.plan?.let{txt("매수 "+priceRange(it)+("   손절 "+(it.stop?.let{p->GemsJson.group(p)+"원"}?:"--"))+("   1차 목표 "+(it.target?.let{p->GemsJson.group(p)+"원"}?:"--")),12,ink)}
            // v4.9.2 — 선호 구간(trade_plan)과 별도인 절대상한(chase_cap)을 따로 적는다.
            vote.chaseCap?.let{txt("절대상한 "+GemsJson.group(it)+"원   ·   이 가격 위로는 추격 매수 없음",12,GemsD.ORANGE_TEXT)}
            vote.reason?.replace(Regex("^PLAN=[0-9,]+ *"),"")?.takeIf{it.isNotBlank()}?.let{txt(it,13)}
            vote.risk?.takeIf{it.isNotBlank()}?.let{txt("위험 · "+it,12,red)}
            vote.planReason?.takeIf{it.isNotBlank()}?.let{txt("계획 근거 · "+it,12,sub)}
            vote.at?.let{txt("접수 "+it.clockLabel(),11,sub)}
        }
        if(votes.isEmpty())txt("AI 의견 미수신 · 응답 대기",13,sub)
        for(id in listOf("GPT","GEMINI","TAEKONG")){
            if(votes.none{it.id==id})txt(when(id){"TAEKONG"->"태콩   응답 미수신";"GEMINI"->"Gemini   응답 미수신";else->"GPT   응답 미수신"},12,sub)
        }
        GemsOps.plan(v)?.let{plan->
            txt("공동 매수 구간   "+priceRange(plan),14,teal,true)
            txt("손절 "+(plan.stop?.let{p->GemsJson.group(p)+"원"}?:"--")+"     1차 목표 "+(plan.target?.let{p->GemsJson.group(p)+"원"}?:"--"),13,ink,true)
        }
        GemsOps.rules(v)?.let{r->
            // v4.9.2 — `first_percent` 는 서버 값만 쓴다(50% 를 고정값으로 넣지 않는다).
            val parts=ArrayList<String>()
            parts.add(r.firstPercent?.let{"첫 매수 "+it+"%"}?:"첫 매수 비율 미수신")
            r.firstProfitPercent?.let{parts.add("1차 익절 "+it+"%")}
            r.addOnceNetWinner?.let{parts.add(if(it)"순수익 중 1회 추가(불타기)" else "추가 매수 없음")}
            parts.add(r.validUntil?.let{"유효 "+it.clockLabel()}?:"유효기간 미수신")
            r.phase?.let{parts.add(GemsOps.phaseLabel(it))}
            txt("분할 · 계획 규칙   "+parts.joinToString("  ·  "),12,sub)
        }?:txt("분할 · 계획 규칙   plan_rules 미수신",12,sub)
        val hits=GemsOps.hitReasons(v)
        if(hits.isNotEmpty()){
            txt("포착 검색기 · 근거",13,ink,true)
            for(hit in hits)txt(hit.first+"   "+hit.second,12,sub)
        }
        txt(v.str("plan_status").ifBlank{"계획 상태 미수신"},12,sub)
    }

    private fun priceRange(plan:GemsOps.Plan):String{        val low=plan.buyLow?.let{p->GemsJson.group(p)+"원"}?:"--"
        val high=plan.buyHigh?.let{p->GemsJson.group(p)+"원"}?:"--"
        return low+" – "+high
    }

    /**
     * v4.9.0 — 비교 막대 한 줄. 모델·검색기의 건수를 길이로 비교한다(값이 없으면 빈 막대).
     * 퍼센트·건수를 새로 계산하지 않고 넘겨받은 비율만 그린다.
     */
    fun LinearLayout.comparisonBar(label:String,detail:String,frac:Double?,color:Int){
        val line=row();line.setPadding(0,dp(5),0,dp(5))
        line.txt(label,13,ink,true).apply{layoutParams=LinearLayout.LayoutParams(0,-2,1.1f)}
        val track=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;background=bg(GemsD.TRACK,99)}
        val f=(frac ?: 0.0).coerceIn(0.0,1.0).toFloat()
        if(f>0f){
            track.addView(View(a).apply{background=bg(color,99)},LinearLayout.LayoutParams(0,dp(7),f))
            if(f<1f)track.addView(View(a),LinearLayout.LayoutParams(0,dp(7),1f-f))
        }else track.addView(View(a),LinearLayout.LayoutParams(-1,dp(7)))
        line.addView(track,LinearLayout.LayoutParams(0,dp(7),1.6f).apply{gravity=Gravity.CENTER_VERTICAL})
        line.txt(detail,12,sub).apply{
            gravity=Gravity.END;layoutParams=LinearLayout.LayoutParams(0,-2,1.5f)
        }
    }
}
