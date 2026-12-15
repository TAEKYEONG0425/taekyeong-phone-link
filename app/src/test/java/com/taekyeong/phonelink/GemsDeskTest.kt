package com.taekyeong.phonelink

import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
import java.time.*

class GemsDeskTest {
    private val rows=StockFeed.parse("""[
        {"localDateTime":"20261215090000","openPrice":11,"highPrice":14,"lowPrice":10,"currentPrice":13,"accumulatedTradingVolume":10},
        {"localDateTime":"20261215090100","openPrice":13,"highPrice":16,"lowPrice":12,"currentPrice":15,"accumulatedTradingVolume":23},
        {"localDateTime":"20261215090300","openPrice":15,"highPrice":16,"lowPrice":14,"currentPrice":15},
        {"localDateTime":"20261216090000","openPrice":11,"highPrice":13,"lowPrice":9,"currentPrice":12,"accumulatedTradingVolume":12}
    ]""")
    @Test fun groupsWithinDate() {
        val v=StockFeed.fold(rows,"3분")
        assertEquals(3,v.size)
        assertEquals(MarketBar(rows[0].at,11.0,16.0,10.0,15.0,33),v.first())
        for(n in listOf(5,15,60)){
            val bars=StockFeed.fold(rows,""+n+"분")
            assertEquals(2,bars.size); assertNull(bars[0].volume)
        }
        assertNull(StockFeed.average(rows,3,5))
        assertEquals(14.0,StockFeed.average(rows,1,2)!!,0.0)
    }
    @Test fun invalidCandleRejected() {
        assertTrue(runCatching{ StockFeed.parse("""[{"localDate":"20261215","highPrice":5,"lowPrice":8,"closePrice":6,"openPrice":7}]""") }.isFailure)
    }
    @Test fun staleCannotBeLive(){
        val j=GemsJson.relay("""{"ok":true,"sections":{"system":{"system":{"pc_time":"2021-01-01T08:00:00+09:00","live":true}}}}""")
        assertFalse(GemsDeskData(j).fresh)
        assertEquals("연결 확인 필요",GemsDeskData(j).state)
    }
    @Test fun onlyActualExecutionMarkersAndAlerts(){
        val now=OffsetDateTime.now(seoul)
        val j=GemsJson.relay("""{"ok":true,"sections":{"system":{"system":{"pc_time":"$now","runner":"OFF"}},"account":{"positions":[{"symbol":"035900"}],"fills":[
            {"symbol":"035900","quantity":3,"scope":"order_total","price":99},
            {"symbol":"035900","quantity":1,"scope":"execution","side":"매수","filled_at":"$now","price":15}]},
            "news":{"articles":[{"symbol":"035900","classification":"긴급위험","title":"a"},{"symbol":"123456","classification":"긴급위험","title":"b"}]}}}""")
        val model=GemsDeskData(j)
        assertEquals(1,model.marks("035900").size)
        assertEquals(2,DeskAlerts.events(model,now.toLocalDateTime()).size)
    }
    @Test fun preventRelayOrArbitraryTarget(){
        listOf("http://a.b.ts.net","https://a.b.ts.net/evil","https://a.b.ts.net@x.io","https://example.org").forEach{assertTrue(runCatching{GemsPrivate.endpoint(it)}.isFailure)}
        assertEquals("https://a.b.ts.net/api/v1/swing",GemsPrivate.endpoint("https://a.b.ts.net"))
    }
    @Test fun publicFeedsWhenRequested(){
        org.junit.Assume.assumeTrue(System.getenv("GEMS_PUBLIC_CHECK")=="1")
        val id="035900"
        assertTrue(StockFeed.find("JYP").any{it.first==id})
        assertEquals(id,StockFeed.basic(id).str("itemCode"))
        val one=StockFeed.bars(id,"1분")
        for(p in StockFeed.windows){
            val bars=if(p.endsWith("분")) StockFeed.fold(one,p) else StockFeed.bars(id,p)
            println(p+" "+bars.size)
            assertTrue(bars.isNotEmpty())
        }
        val book=JSONObject(StockFeed.read(StockFeed.mobile+"/stock/"+id+"/askingPrice"))
        assertTrue(book.list("sellInfo").isNotEmpty() && book.list("buyInfos").isNotEmpty())
        for(k in WorldFeed.instruments.keys)assertTrue(WorldFeed.load(k).isNotEmpty())
        for(m in Market.entries)assertTrue(m.fetch().isNotEmpty())
    }
}
