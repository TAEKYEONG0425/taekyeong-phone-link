package com.taekyeong.phonelink

import android.app.Activity
import android.graphics.Typeface
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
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
    /** v4.8.4 — 업종 카드 접힘 상태(화면을 다시 그려도 유지)와 업종 수. */
    private val industryFold get()=GemsFolds.of("breadth-industry")
    private var industryCount=0

    /** 응답에 실제로 들어 있는 추이 배열만 꺼낸다 — 없으면 null(가짜 값 금지). */
    private fun seriesOf(row:JSONObject):List<Double>?{
        for(key in listOf("trend","recentTrend","chart","prices","changeRates")){
            val arr=row.optJSONArray(key)?:continue
            val values=(0 until arr.length()).mapNotNull{arr.optDouble(it).takeIf{d->d.isFinite()}}
            if(values.size>1)return values
        }
        return null
    }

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
        heat.txt("네이버페이 증권  ·  상승은 빨강, 하락은 파랑  ·  막대 길이는 등락률 크기에 비례",12,sub)
        // v4.8.4 — 업종 카드도 접고 편다. 접힌 채로 열어도 요약 줄은 남는다.
        val heatBody=column()
        val heatToggle=TextView(a).apply{
            text=GemsScanList.toggleLabel(industryFold.open,0,"업종 목록")
            textSize=13f;gravity=Gravity.CENTER
            setTypeface(typeface,Typeface.BOLD)
            isClickable=true;minHeight=dp(44)
            setPadding(dp(10),dp(6),dp(10),dp(6))
        }
        fun paintHeat(){
            heatToggle.text=GemsScanList.toggleLabel(industryFold.open,industryCount,"업종 목록")
            heatToggle.setTextColor(if(industryFold.open)white else blue)
            heatToggle.background=bg(if(industryFold.open)blue else 0xffe1ecfe.toInt(),12)
            heatBody.visibility=if(industryFold.open)LinearLayout.VISIBLE else LinearLayout.GONE
        }
        heatToggle.setOnClickListener{industryFold.toggle();paintHeat()}
        heat.addView(heatToggle,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(6)})
        heat.addView(heatBody)
        paintHeat()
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
                        industryCount=items.size
                        paintHeat()
                        // v4.8.4 — 등락률 가로 막대 미니 차트. 위 6 · 아래 6업종을 한눈에.
                        val shown=(items.take(6)+items.takeLast(6)).distinct()
                        val peak=shown.maxOfOrNull{kotlin.math.abs(it.num("changeRate")!!)}?.coerceAtLeast(0.01) ?: 1.0
                        for(r in shown){
                            val v=r.num("changeRate")!!
                            val name=r.str("name").ifBlank{"--"}
                            val line=heatBody.row()
                            val label=TextView(a).apply{
                                text=name;textSize=13f;setTextColor(ink)
                                setTypeface(typeface,Typeface.BOLD)
                                maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END
                                gravity=Gravity.CENTER_VERTICAL
                            }
                            line.addView(label,LinearLayout.LayoutParams(0,-2,2.4f))
                            // 비례 막대 — 길이는 |등락률|/최대, 색은 방향
                            val track=LinearLayout(a).apply{
                                orientation=LinearLayout.HORIZONTAL
                                background=bg(0xffeef2f8.toInt(),4)
                                setPadding(0,0,0,0)
                            }
                            val share=(kotlin.math.abs(v)/peak).coerceIn(0.02,1.0).toFloat()
                            track.addView(View(a).apply{setBackgroundColor(if(v>=0)red else blue)},
                                LinearLayout.LayoutParams(0,dp(9),share))
                            track.addView(View(a),LinearLayout.LayoutParams(0,dp(9),1f-share))
                            line.addView(track,LinearLayout.LayoutParams(0,dp(9),4.2f).apply{marginStart=dp(6);marginEnd=dp(6)})
                            val value=TextView(a).apply{
                                text=v.fmt(2)+"%";textSize=12f
                                setTextColor(if(v>=0)red else blue)
                                setTypeface(typeface,Typeface.BOLD);gravity=Gravity.END
                            }
                            line.addView(value,LinearLayout.LayoutParams(0,-2,1.6f))
                        }
                        // 실제 응답에 추이 배열이 있으면 미니선까지. 없으면 막대만(값을 지어내지 않는다).
                        val series=shown.firstNotNullOfOrNull{row->seriesOf(row)}
                        if(series!=null && series.size>1){
                            heatBody.txt("최근 추이  ·  응답에 포함된 값만 표시",11,sub)
                            heatBody.addView(GemsChart(a,series,blue,"업종 추이"),LinearLayout.LayoutParams(-1,dp(90)))
                        }
                    }
                }
            }
        }
    }
}
