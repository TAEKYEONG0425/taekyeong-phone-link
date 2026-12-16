package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v4.8.6 — 오라클 경유 한 종목 AI 분석 라우팅·토큰 분리 시험.
 *
 * 오라클 중계는 `POST/GET {relay}/api/gems/single-review/{day}/{symbol}` +
 * `Authorization: Bearer <GEMS_SINGLE_REVIEW_TOKEN>` 만 쓴다. 조회용 중계 열쇠
 * (`GEMS_RELAY_TOKEN`)는 분석 요청 토큰으로 대신 쓰지 않는다. Tailscale 직접 경로는 그대로다.
 */
class GemsSingleReviewTest {
    private val relay = "https://168-110-12-217.sslip.io"
    private val tailscale = "https://desktop-pe7idh0.taild4f623.ts.net"

    @Test fun oracleRelayModeUsesOracleEndpointAndDedicatedToken() {
        val mode = GemsPrivate.singleReviewMode(true, tailscale, relay)
        assertEquals(SingleReviewMode.ORACLE_RELAY, mode)
        val url = GemsPrivate.singleReviewUrl(mode!!, relay, "2026-12-16", "005930")
        assertEquals("$relay/api/gems/single-review/2026-12-16/005930", url)
        assertEquals("review-token", GemsPrivate.singleReviewToken(mode, "review-token", "pc-token", "relay-token"))
        // 조회 열쇠(GEMS_RELAY_TOKEN)는 분석 요청 토큰으로 대신 쓰지 않는다.
        assertNull(GemsPrivate.singleReviewToken(mode, "", "pc-token", "relay-token"))
        // 같은 값을 양쪽에 넣은 경우도 거절한다.
        assertNull(GemsPrivate.singleReviewToken(mode, "relay-token", "pc-token", "relay-token"))
    }

    @Test fun sslipAddressSelectsOracleEvenInGatewayMode() {
        assertEquals(SingleReviewMode.ORACLE_RELAY, GemsPrivate.singleReviewMode(false, relay, tailscale))
        val configured = "https://norr.example.com"
        assertEquals(SingleReviewMode.ORACLE_RELAY, GemsPrivate.singleReviewMode(false, configured, configured))
    }

    @Test fun tailscaleDirectStillWorks() {
        val mode = GemsPrivate.singleReviewMode(false, tailscale, relay)
        assertEquals(SingleReviewMode.TAILSCALE_DIRECT, mode)
        assertEquals(
            "$tailscale/api/v1/swing/single-review/2026-12-16/005930",
            GemsPrivate.singleReviewUrl(mode!!, tailscale, "2026-12-16", "005930")
        )
        assertEquals("pc-token", GemsPrivate.singleReviewToken(mode, "review-token", "pc-token", "relay-token"))
    }

    @Test fun invalidInputsRejected() {
        assertNull(GemsPrivate.singleReviewMode(false, "https://example.org", relay))
        assertNull(GemsPrivate.singleReviewMode(false, "http://a.b.ts.net", relay))
        val mode = SingleReviewMode.ORACLE_RELAY
        assertTrue(runCatching { GemsPrivate.singleReviewUrl(mode, relay, "2026-12-16/../x", "005930") }.isFailure)
        assertTrue(runCatching { GemsPrivate.singleReviewUrl(mode, relay, "2026-12-16", "00000") }.isFailure)
        assertTrue(runCatching { GemsPrivate.singleReviewUrl(mode, "http://example.org", "2026-12-16", "005930") }.isFailure)
        assertTrue(runCatching { GemsPrivate.singleReviewUrl(SingleReviewMode.TAILSCALE_DIRECT, "https://a.b.ts.net/evil", "2026-12-16", "005930") }.isFailure)
        assertNull(GemsPrivate.singleReviewToken(mode, " ", "", "relay-token"))
        assertNull(GemsPrivate.singleReviewToken(mode, "bad token", "", "relay-token"))
    }
}
