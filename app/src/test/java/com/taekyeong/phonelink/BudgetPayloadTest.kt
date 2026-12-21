package com.taekyeong.phonelink

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class BudgetPayloadTest {

    private val seoul = TimeZone.getTimeZone("Asia/Seoul")

    @Test
    fun `알림 본문은 서버가 읽는 필드를 그대로 담는다`() {
        val json = JSONObject(
            BudgetPayloads.build(
                appName = "삼성카드",
                title = "삼성카드",
                text = "12/13 09:12 스타벅스 5,600원 승인",
                owner = "태경",
                paidAt = "2026-12-13T09:12:00+09:00",
                packageName = "com.samsungcard.mpocket",
            ),
        )

        assertEquals("android-notification", json.getString("source"))
        assertEquals("삼성카드", json.getString("appName"))
        assertEquals("12/13 09:12 스타벅스 5,600원 승인", json.getString("text"))
        assertEquals("태경", json.getString("owner"))
        assertEquals("2026-12-13T09:12:00+09:00", json.getString("paidAt"))
        assertEquals("com.samsungcard.mpocket", json.getString("package"))
        assertFalse(json.has("dryRun"))
    }

    @Test
    fun `테스트 알림은 저장하지 않는 미리보기로 보낸다`() {
        val json = JSONObject(BudgetPayloads.test(owner = "규리", paidAt = "2026-12-13T09:12:00+09:00"))
        assertTrue(json.getBoolean("dryRun"))
        assertEquals("android-notification", json.getString("source"))
        assertEquals("규리", json.getString("owner"))
        assertTrue(json.getString("text").contains("원"))
    }

    @Test
    fun `보낸 시각은 기기 시간대 오프셋을 붙인다`() {
        assertEquals("2026-12-13T09:12:00+09:00", BudgetTime.isoNow(1_797_120_720_000L, seoul))
        assertEquals(
            "2026-12-13T00:12:00Z",
            BudgetTime.isoNow(1_797_120_720_000L, TimeZone.getTimeZone("UTC")),
        )
        assertEquals("09:12", BudgetTime.clockLabel(1_797_120_720_000L, seoul))
    }
}
