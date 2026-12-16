package com.taekyeong.phonelink

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class GemsUsPreviewTest {
    @Test fun readOnlySnapshot(){
        val now=Instant.parse("2026-12-17T00:00:00Z")
        val row=JSONObject("""{"schema":1,"mode":"READ_ONLY","symbol":"AAPL","quote":{"source":"NASDAQ_PUBLIC","last":"199.4","observed":"2026-12-16T22:00:00Z"},"news":[{"title":"example"}]}""")
        val state=JSONObject().put("us_preview",row)
        val us=GemsUsPreview.read(state,now)!!
        assertTrue(us.lines.first().contains("과거 조회 12-17 07:00"))
        assertTrue(us.lines.last().contains("example"))
        row.remove("quote")
        assertEquals("공개 시세 미확인",GemsUsPreview.read(state,now)!!.lines.first())
        row.put("mode","LIVE")
        assertNull(GemsUsPreview.read(state,now))
        assertNull(GemsUsPreview.read(null,now))
    }
}
