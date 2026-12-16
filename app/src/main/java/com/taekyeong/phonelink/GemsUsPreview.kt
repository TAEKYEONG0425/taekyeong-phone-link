package com.taekyeong.phonelink

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** US observations never enter the KR stock, account or remote order models. */
internal data class GemsUsPreview(val symbol:String, val lines:List<String>) {
    companion object {
        private val clock = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.of("Asia/Seoul"))
        private fun money(q:JSONObject, k:String):String? = q.optString(k)
            .takeIf { it.matches(Regex("[0-9]{1,16}(?:[.][0-9]{1,8})?")) && it.toBigDecimal().signum()>0 }

        fun read(status:JSONObject?, now:Instant = Instant.now()):GemsUsPreview? {
            val us=status?.optJSONObject("us_preview") ?: return null
            val code=us.optString("symbol")
            if (us.optInt("schema")!=1 || us.optString("mode")!="READ_ONLY" ||
                !code.matches(Regex("[A-Z][A-Z0-9.-]{0,15}"))) return null
            val q=us.optJSONObject("quote")
            val lines=mutableListOf<String>()
            if(q!=null && q.optString("source")=="NASDAQ_PUBLIC") {
                val t=runCatching { Instant.parse(q.optString("observed")) }.getOrNull()
                val last=money(q,"last")
                if(t!=null && t<=now && last!=null) {
                    val label=if(t<now.minusSeconds(120)) "과거 조회" else "최근 조회"
                    lines.add("USD $last    ·    $label "+clock.format(t)+" KST")
                    val bid=money(q,"bid")
                    val ask=money(q,"ask")
                    if(bid!=null && ask!=null && bid.toBigDecimal()<=ask.toBigDecimal())
                        lines.add("매수 호가 $bid    매도 호가 $ask")
                }
            }
            if(lines.isEmpty()) lines.add("공개 시세 미확인")
            us.optJSONArray("news")?.let { items ->
                for(i in 0 until minOf(3,items.length())) {
                    val headline=items.optJSONObject(i)?.optString("title")?.trim().orEmpty()
                    if(headline.isNotBlank()) lines.add("· "+headline.take(160))
                }
            }
            return GemsUsPreview(code,lines)
        }
    }
}
