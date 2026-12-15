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

internal const val ink=0xff12243c.toInt()
internal const val sub=0xff536681.toInt()
internal const val blue=0xff2059bb.toInt()
internal const val teal=0xff007561.toInt()
internal const val red=0xffc03346.toInt()
internal const val light=0xfff1f5fb.toInt()
internal const val mint=0xff78efd0.toInt()
internal const val white=0xffffffff.toInt()
internal val routes=listOf("dante_256","dante_rice_bowl_stage3","dante_pullback","dante_ma_strike","dante_gonguri","NEWS_ONLY")
internal fun JSONObject.hits():String {
    val a=optJSONArray("searchers") ?: return ""
    return (0 until a.length()).map { a.optString(it) }.map{ s-> routes.indexOf(s).let{if(it<0)s else ""+(it+1)+"호"} }.distinct().sorted().joinToString(" · ")
}
internal class GemsDeskData(relay:GemsJson.Relay?){
    private val values=relay?.sections?.mapValues { runCatching{ JSONObject(it.value) }.getOrNull() }.orEmpty()
    fun sec(k:String)=values[k]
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
    val age get()=status.str("pc_time").kst()?.let{ Duration.between(it,LocalDateTime.now(seoul)).seconds }
    val fresh get()=age?.let{it in 0..90}==true
    val state get()=when{
        !fresh -> "연결 확인 필요"
        status?.optBoolean("emergency_stop")==true -> "긴급정지"
        status?.optBoolean("live")==true -> "실거래 가동"
        status.str("runner")=="OFF" -> "실거래 꺼짐"
        else->status.str("runner").ifBlank{"실행 상태 미수신"}
    }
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
    fun bg(col:Int,r:Int=16)=GradientDrawable().apply{setColor(col);cornerRadius=dp(r).toFloat()}
    fun column()=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL}
    fun LinearLayout.section(col:Int=light):LinearLayout=column().also{
        it.background=bg(col);it.setPadding(dp(15),dp(13),dp(15),dp(15))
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
        v.setPadding(dp(10),dp(6),dp(10),dp(6))
        v.background=bg(if(strong)blue else 0xffe1ecfe.toInt(),12)
        v.layoutParams=LinearLayout.LayoutParams(if(orientation==LinearLayout.HORIZONTAL)0 else -1,-2,if(orientation==LinearLayout.HORIZONTAL)1f else 0f).apply{topMargin=dp(6);marginEnd=dp(3)}
        v.setOnClickListener{click()};return v
    }
    fun LinearLayout.link(id:String,name:String,data:GemsDeskData){
        if(StockFeed.code.matches(id)) action((name.ifBlank{id})+"   ·   차트와 판단 근거   ›"){StockSheet(a,data,id,name).show()}
    }
    fun LinearLayout.models(v:JSONObject){
        val models=v.optJSONObject("models")
        models?.keys()?.asSequence()?.toList()?.forEach{k->
            val m=models.optJSONObject(k)
            val name=mapOf("GOLD" to "금콩","TAEKONG" to "태콩","GEMINI" to "Gemini","MUSE" to "뮤즈")[k]?:k
            txt(name+"   "+m.num("score")?.let{it.fmt(1)+"점"}.orEmpty()+"   "+m.str("verdict"),14,blue,true)
            txt(m.str("reason").ifBlank{m.str("basis")}.ifBlank{"근거 미수신"},13)
            if(m.str("plan_reason").isNotEmpty())txt(m.str("plan_reason"),12,sub)
        }
        if(models==null || models.length()==0) txt("아직 수신한 AI 의견이 없어요.",13,sub)
    }
}
