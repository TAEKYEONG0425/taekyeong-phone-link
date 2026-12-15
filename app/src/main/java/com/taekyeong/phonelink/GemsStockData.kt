package com.taekyeong.phonelink

import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

internal val seoul = ZoneId.of("Asia/Seoul")
internal fun JSONObject?.str(k:String) = if(this==null || isNull(k)) "" else optString(k).trim().takeUnless { it=="null" }.orEmpty()
internal fun JSONObject?.num(k:String) = str(k).replace(",","").toDoubleOrNull()?.takeIf { it.isFinite() }
internal fun JSONArray?.objects() = (0 until (this?.length() ?: 0)).mapNotNull { this?.optJSONObject(it) }
internal fun JSONObject?.list(k:String) = this?.optJSONArray(k).objects()
internal fun Double?.fmt(n:Int=0) = this?.let { String.format(Locale.US,"%,."+n+"f",it) } ?: "—"
internal fun Double?.krw() = if(this==null) "미수신" else fmt()+"원"
internal fun String.kst() = runCatching { OffsetDateTime.parse(this).atZoneSameInstant(seoul).toLocalDateTime() }.getOrNull()
internal fun String.clockLabel() = kst()?.format(DateTimeFormatter.ofPattern("MM.dd HH:mm:ss")) ?: replace('T',' ').take(19).ifBlank { "시각 미수신" }

internal data class MarketBar(val at:LocalDateTime,val open:Double,val high:Double,val low:Double,val close:Double,val volume:Long?)
internal data class ChartMark(val at:LocalDateTime,val price:Double?,val label:String)
internal object StockFeed {
    const val mobile="https://m.stock.naver.com/api"
    const val chart="https://api.stock.naver.com/chart/domestic/item"
    val code=Regex("[0-9A-Z]{6}")
    val windows=listOf("1분","3분","5분","15분","60분","일","주","월")
    private val stamp=DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
    fun read(url:String):String {
        val u=URL(url)
        require(u.protocol=="https" && u.host in setOf("m.stock.naver.com","api.stock.naver.com","ac.stock.naver.com","query1.finance.yahoo.com","polling.finance.naver.com"))
        val conn=u.openConnection() as HttpsURLConnection
        try{
            conn.instanceFollowRedirects=false
            conn.connectTimeout=4000
            conn.readTimeout=5500
            conn.useCaches=false
            conn.setRequestProperty("User-Agent","Mozilla/5.0 Linkong/4.8")
            conn.setRequestProperty("Accept","application/json")
            require(conn.responseCode==200)
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { r ->
                val b=CharArray(4096)
                buildString {
                    while(true){
                        val n=r.read(b)
                        if(n<0) break
                        require(length+n<=1_000_000)
                        append(b,0,n)
                    }
                }
            }
        }finally{ conn.disconnect() }
    }
    fun find(query:String):List<Pair<String,String>> {
        val key=query.trim().take(70)
        require(key.isNotEmpty())
        if(code.matches(key.uppercase(Locale.ROOT))){
            val id=key.uppercase(Locale.ROOT)
            val j=basic(id)
            return listOf(id to j.str("stockName"))
        }
        val r=JSONObject(read("https://ac.stock.naver.com/ac?q="+URLEncoder.encode(key,"UTF-8")+"&target=stock"))
        return r.list("items").filter{ it.str("nationCode")=="KOR" && code.matches(it.str("code")) && it.str("url").startsWith("/domestic/stock/") }
            .map { it.str("code") to it.str("name") }.distinctBy{it.first}.take(12)
    }
    fun basic(id:String):JSONObject {
        require(code.matches(id))
        return JSONObject(read("$mobile/stock/$id/basic")).also { require(it.str("itemCode")==id && it.num("closePrice")?.let { p->p>0 }==true) }
    }
    fun bars(id:String,period:String):List<MarketBar>{
        require(code.matches(id) && period in windows)
        val now=LocalDate.now(seoul)
        val (type,start)=when(period){
            "일"->"day" to now.minusMonths(9)
            "주"->"week" to now.minusYears(3)
            "월"->"month" to now.minusYears(10)
            else->"minute" to now
        }
        fun d(day:LocalDate)=day.format(DateTimeFormatter.BASIC_ISO_DATE)
        val q=if(type=="minute") "" else "?startDateTime="+d(start)+"0000&endDateTime="+d(now)+"2359"
        return fold(parse(read("$chart/$id/$type$q")),period)
    }
    fun parse(raw:String):List<MarketBar> {
        val list=JSONArray(raw).objects().mapNotNull { row ->
            runCatching {
                val t=row.str("localDateTime").ifBlank {row.str("localDate")+"000000"}
                val at=LocalDateTime.parse(t,stamp)
                val o=row.num("openPrice")!!;val h=row.num("highPrice")!!;val l=row.num("lowPrice")!!
                val c=row.num("currentPrice") ?: row.num("closePrice")!!
                require(l>0 && o in l..h && c in l..h)
                MarketBar(at,o,h,l,c,row.num("accumulatedTradingVolume")?.takeIf{it>=0 && it%1.0==0.0}?.toLong())
            }.getOrNull()
        }.sortedBy { it.at }
        require(list.isNotEmpty() && list.zipWithNext().all{(x,y)->x.at<y.at})
        return list
    }
    fun bucket(t:LocalDateTime,p:String):LocalDateTime {
        val n=p.removeSuffix("분").toIntOrNull()
        return when{
            n!=null -> t.withMinute(t.minute/n*n).withSecond(0).withNano(0)
            p=="주" -> t.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay()
            p=="월" -> t.toLocalDate().withDayOfMonth(1).atStartOfDay()
            else -> t.toLocalDate().atStartOfDay()
        }
    }
    fun fold(rows:List<MarketBar>,period:String):List<MarketBar>{
        if(!period.endsWith("분")) return rows
        return rows.groupBy { bucket(it.at,period) }.map { (at,group) ->
            MarketBar(at,group.first().open,group.maxOf{it.high},group.minOf{it.low},group.last().close,
                if(group.any{it.volume==null}) null else group.sumOf{it.volume!!})
        }
    }
    fun average(rows:List<MarketBar>,i:Int,n:Int):Double? =
        if (i+1<n || n<1) null else rows.subList(i+1-n,i+1).sumOf{it.close}/n
}
