package com.taekyeong.phonelink

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 색 값과 색 리소스 ID 를 가리는 규칙 테스트 (v4.7.2).
 *
 * v4.7.1 은 GEMS 「운용 현황」의 호기 줄에서 `toneColor()` 가 돌려준 **색 값**
 * (`0xff64748b`)을 `titleRow()` 의 **색 리소스 ID** 자리로 넘겼다. `ContextCompat.getColor()`
 * 가 그 숫자를 리소스로 찾다가 `Resources$NotFoundException: Resource ID #0xff64748b` 로
 * GEMS 탭에 들어서자마자 앱이 죽었다.
 *
 * 이제 `titleRow()` 는 [GemsPanel.looksLikeResourceId] 로 둘을 가려 받는다 — 리소스 ID 만
 * 풀어 쓰고, 색 값은 그대로 쓴다. 이 테스트가 그 구분을 잠근다: 색 값을 리소스로 보면
 * 앱이 죽고, 리소스 ID 를 색 값으로 보면 화면이 이상한 투명색이 된다.
 */
class GemsColorGuardTest {

    @Test
    fun `색 값은 리소스 ID 가 아니다`() {
        // v4.7.1 크래시를 낸 바로 그 값 — @color/text_dim 을 푼 색 값.
        assertFalse(GemsPanel.looksLikeResourceId(0xff64748b.toInt()))
        assertFalse(GemsPanel.looksLikeResourceId(0xFFB91C1C.toInt()))
        assertFalse(GemsPanel.looksLikeResourceId(0x00000000))
        assertFalse(GemsPanel.looksLikeResourceId(0xFF22C55E.toInt()))
    }

    @Test
    fun `앱 리소스와 안드로이드 리소스는 리소스 ID 다`() {
        // 0x7f… 는 이 앱의 리소스, 0x01… 은 안드로이드 프레임워크 리소스.
        assertTrue(GemsPanel.looksLikeResourceId(0x7f0a0015))
        assertTrue(GemsPanel.looksLikeResourceId(0x7f0b0001))
        assertTrue(GemsPanel.looksLikeResourceId(0x0106000b))
    }

    @Test
    fun `색 값과 리소스 ID 는 서로 다른 칸에 있다`() {
        // 호기 상태가 OK·WARN·BAD 가 아니면 toneColor 는 text_dim 색 값을 돌려준다 —
        // v4.7.1 은 이 값이 리소스 자리로 들어가 죽었다.
        val toneColorValue = 0xff64748b.toInt()
        assertFalse(GemsPanel.looksLikeResourceId(toneColorValue))
        // 리소스 ID 를 색 값으로 쓰면 투명색이 되므로, 리소스로 판정되어야 한다.
        assertTrue(GemsPanel.looksLikeResourceId(0x7f050005))
    }
}
