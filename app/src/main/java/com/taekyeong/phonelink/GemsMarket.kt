package com.taekyeong.phonelink

import org.json.JSONArray
import java.net.URL
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import javax.net.ssl.HttpsURLConnection

internal data class MarketPoint(val day: LocalDate, val price: Double, val change: Double?)

internal enum class Market(val label: String, private val code: String, val unit: String = "pt") {
    KOSPI("코스피", "KOSPI"),
    KOSDAQ("코스닥", "KOSDAQ"),
    SP500("S&P 500", ".INX"),
    NASDAQ("나스닥 종합", ".IXIC"),
    K200("코스피 200", "KPI200"), DOW("다우존스",".DJI"), SOX("필라델피아 반도체",".SOX"), VIX("VIX",".VIX"), DXY("달러 인덱스",".DXY"),
    USD("미국 달러", "USD", "1 USD"),
    JPY("일본 엔", "JPY", "100 JPY"),
    EUR("유로", "EUR", "1 EUR"),
    CNY("중국 위안", "CNY", "1 CNY");

    val fx get() = unit != "pt"
    private val usIndex get() = code.startsWith(".")
    private val endpoint get() = when {
        this==DXY -> "https://api.stock.naver.com/marketindex/exchange/.DXY/prices"
        fx -> "https://api.stock.naver.com/marketindex/exchange/FX_" + code + "KRW/prices"
        usIndex -> "https://api.stock.naver.com/index/$code/price"
        else -> "https://m.stock.naver.com/api/index/$code/price"
    } + "?page=1&pageSize=30"

    // 날짜가 없는 시각이나 중복·누락 가격으로 가짜 선을 그리지 않는다.
    fun parse(body: String): List<MarketPoint> {
        val rows = JSONArray(body)
        require(rows.length() in 1..30)
        val points = (0 until rows.length()).map { i ->
            val row = rows.getJSONObject(i)
            val at = row.getString("localTradedAt")
            val day = if (at.length == 10) LocalDate.parse(at) else {
                val zone = if (usIndex) "America/New_York" else "Asia/Seoul"
                OffsetDateTime.parse(at).atZoneSameInstant(ZoneId.of(zone)).toLocalDate()
            }
            val price = row.getString("closePrice").replace(",", "").toDouble()
            require(price.isFinite() && price > 0)
            val change = row.optString("fluctuationsRatio").toDoubleOrNull()?.takeIf { it.isFinite() }
            MarketPoint(day, price, change)
        }
        return points.sortedBy { it.day }.also { sorted ->
            require(sorted.zipWithNext().all { (a, b) -> a.day < b.day })
        }
    }

    // PC 중계 주소와 인증 헤더를 사용하지 않는 공개 시세 전용 요청.
    fun fetch(): List<MarketPoint> {
        val conn = URL(endpoint).openConnection() as HttpsURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 4000
            conn.readTimeout = 5000
            conn.useCaches = false
            conn.setRequestProperty("Accept", "application/json")
            require(conn.responseCode == 200)
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(4096)
                buildString {
                    while (true) {
                        val n = reader.read(buffer)
                        if (n < 0) break
                        require(length + n <= 131072)
                        append(buffer, 0, n)
                    }
                }
            }
            return parse(body)
        } finally {
            conn.disconnect()
        }
    }
}
