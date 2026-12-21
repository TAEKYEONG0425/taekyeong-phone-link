package com.taekyeong.phonelink

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** 가계부 서버가 기대하는 시각 형식(ISO 8601, 기기 시간대 오프셋 포함). */
object BudgetTime {
    fun isoNow(epochMillis: Long = System.currentTimeMillis(), timeZone: TimeZone = TimeZone.getDefault()): String {
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
        format.timeZone = timeZone
        return format.format(Date(epochMillis))
    }

    fun clockLabel(epochMillis: Long, timeZone: TimeZone = TimeZone.getDefault()): String {
        val format = SimpleDateFormat("HH:mm", Locale.KOREA)
        format.timeZone = timeZone
        return format.format(Date(epochMillis))
    }
}

/**
 * `/api/ingest/notification` 으로 보낼 JSON 본문.
 * 서버(lib/parser.js)가 금액·가맹점·카테고리를 읽고 중복 해시를 만든다.
 */
object BudgetPayloads {
    const val SOURCE = "android-notification"

    fun build(
        appName: String,
        title: String,
        text: String,
        owner: String,
        paidAt: String,
        packageName: String = "",
        dryRun: Boolean = false,
    ): String {
        val json = JSONObject()
            .put("source", SOURCE)
            .put("appName", appName)
            .put("title", title)
            .put("text", text)
            .put("owner", owner)
            .put("paidAt", paidAt)
        if (packageName.isNotBlank()) json.put("package", packageName)
        if (dryRun) json.put("dryRun", true)
        return json.toString()
    }

    /** 설정 화면의 "테스트 알림 전송" — 서버에서 파싱만 하고 저장하지 않는다(dryRun). */
    fun test(owner: String, paidAt: String = BudgetTime.isoNow()): String = build(
        appName = "삼성카드",
        title = "삼성카드",
        text = "12/13 09:12 스타벅스 5,600원 승인",
        owner = owner,
        paidAt = paidAt,
        packageName = "com.samsungcard.mpocket",
        dryRun = true,
    )
}
