package com.taekyeong.phonelink

import android.app.Activity
import android.widget.LinearLayout
import android.view.Gravity
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

internal object WorldFeed {
    val instruments=linkedMapOf("ES%3DF" to "S&P 선물","NQ%3DF" to "나스닥 선물","%5ETNX" to "미국 10년물","CL%3DF" to "WTI 선물","GC%3DF" to "금 선물","BTC-USD" to "비트코인")
    fun load(symbol:String):List<Pair<String,Double>>{
        require(symbol in instruments)
        val s=JSONObject(StockFeed.read("https://query1.finance.yahoo.com/v8/finance/chart/"+symbol+"?interval=1d&range=3mo"))
            .getJSONObject("chart").getJSONArray("result").getJSONObject(0)
        val zone=ZoneId.of(s.getJSONObject("meta").getString("exchangeTimezoneName"))
        val times=s.getJSONArray("timestamp")
        val prices=s.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0).getJSONArray("close")
        return (0 until times.length()).mapNotNull{i->
            val x=prices.optDouble(i).takeIf{it.isFinite()}?:return@mapNotNull null
            Instant.ofEpochSecond(times.getLong(i)).atZone(zone).toLocalDate().toString() to x
        }.takeLast(30).also{require(it.isNotEmpty())}
    }
}
internal class GemsBreadth(a:Activity):GemsDeskUi(a){
    fun mount(parent:LinearLayout){
        val macro=parent.section()
        macro.txt("선물 · 금리 · 원자재",17,ink,true)
        val readout=column()
        var seq=0
        fun open(k:String){
            val tag=++seq
            readout.removeAllViews(); readout.txt("일별 관측값 조회 중",13,sub)
            Bg.start("gems-macro"){
                val list=runCatching{WorldFeed.load(k)}.getOrNull()
                a.runOnUiThread{
                    if(tag!=seq || !macro.isShown || a.isDestroyed)return@runOnUiThread
                    readout.removeAllViews()
                    if(list.isNullOrEmpty()){readout.txt("가격 미수신 · 다시 선택하세요.",13,sub);return@runOnUiThread}
                    val unit=when(k){"%5ETNX"->"%";"ES%3DF","NQ%3DF"->" pt";else->" USD"}
                    fun line(i:Int)=WorldFeed.instruments[k]+"   "+list[i].first+"   "+list[i].second.fmt(2)+unit
                    val value=readout.txt(line(list.lastIndex),14,ink,true)
                    if(list.size>1)readout.addView(GemsChart(a,list.map{it.second},blue,line(list.lastIndex)){i->value.text=line(i)},LinearLayout.LayoutParams(-1,dp(120)))
                    readout.txt("Yahoo Finance  ·  거래소 현지 일자  ·  지연 가능",11,sub)
                }
            }
        }
        WorldFeed.instruments.keys.chunked(3).forEach{keys->val row=macro.row();keys.forEach{k->row.action(WorldFeed.instruments[k]!!){open(k)}.apply{ textSize=12f;setPadding(0,0,0,0) }}}
        macro.addView(readout);open("ES%3DF")
        val breadth=parent.section()
        breadth.txt("국내 시장 수급  ·  억 원",17,ink,true)
        val heat=parent.section()
        heat.txt("업종 등락률",17,ink,true)
        heat.txt("네이버페이 증권  ·  상승은 빨강, 하락은 파랑",12,sub)
        Bg.start("gems-breadth"){
            for(idx in listOf("KOSPI","KOSDAQ","industry")){
                val body=runCatching{JSONObject(StockFeed.read(StockFeed.mobile+if(idx=="industry")"/stocks/industry?pageSize=100&page=1" else "/index/$idx/integration"))}.getOrNull()
                a.runOnUiThread{
                    if(!breadth.isShown || a.isDestroyed)return@runOnUiThread
                    if(body==null){breadth.txt(idx+"  미수신",12,sub);return@runOnUiThread}
                    if(idx!="industry"){
                        val flow=body.optJSONObject("dealTrendInfo")
                        val pr=body.optJSONObject("programTrendInfo")
                        val count=body.optJSONObject("upDownStockInfo")
                        breadth.txt(idx+"    "+flow.str("bizdate"),14,blue,true)
                        breadth.txt("외국인 "+flow.str("foreignValue")+"   기관 "+flow.str("institutionalValue")+"   개인 "+flow.str("personalValue"),13)
                        breadth.txt("프로그램 "+pr.str("indexTotalReal")+"    상승 "+count.str("riseCount")+"    하락 "+count.str("fallCount"),13,sub)
                    }else{
                        val items=body.list("groups").filter{it.num("changeRate")!=null}.sortedByDescending{it.num("changeRate")}
                        (items.take(6)+items.takeLast(6)).distinct().chunked(3).forEach{chunk->
                            val row=heat.row()
                            chunk.forEach{r->
                                val v=r.num("changeRate")!!
                                row.txt(r.str("name")+"\n"+v.fmt(2)+"%",12,if(v>=0)red else blue,true).apply{
                                    gravity=Gravity.CENTER;minHeight=dp(64)
                                    background=bg(if(v>=0)0xffffe2e4.toInt() else 0xffdbe9ff.toInt(),9)
                                    layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(3,3,3,3)}
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
