package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 비서실 주소 테스트 (v4.4.1).
 *
 * v4.4.0의 증상: 설정에 오라클 링크(`https://168-110-12-217.sslip.io/r/…`)를 넣어도
 * 요청은 기본 워커로 나가 `403`이 떨어졌다. 링크 하나로 주소까지 정해지고, 링크만
 * 저장해 둔 폰도 다시 입력하지 않고 오라클로 가는지 여기서 지킨다.
 *
 *     gradle test
 */
class OfficeAddressTest {

    private val default = Prefs.OFFICE_BASE_DEFAULT
    private val oracle = "https://168-110-12-217.sslip.io"

    // ------------------------------------------------------------ origin 추출

    @Test
    fun `호스트만 있는 주소는 그대로`() {
        assertEquals(oracle, OfficeAddress.origin(oracle))
        assertEquals(oracle, OfficeAddress.origin("  $oracle  "))
    }

    @Test
    fun `경로·쿼리·열쇠는 버리고 스킴과 호스트만`() {
        assertEquals(
            oracle,
            OfficeAddress.origin("https://168-110-12-217.sslip.io/r/nzUwvAgFXRMC?key=amk_0123456789")
        )
        assertEquals(
            oracle,
            OfficeAddress.origin("https://168-110-12-217.sslip.io/r/nzUwvAgFXRMC#tail")
        )
        assertEquals(
            oracle,
            OfficeAddress.origin("https://168-110-12-217.sslip.io/")
        )
    }

    @Test
    fun `스킴과 호스트는 소문자로`() {
        assertEquals(
            "https://oracle.example.com",
            OfficeAddress.origin("HTTPS://Oracle.Example.COM/r/x")
        )
    }

    @Test
    fun `포트는 살리고 기본 포트는 적지 않는다`() {
        assertEquals(
            "https://oracle.example.com:8443",
            OfficeAddress.origin("https://oracle.example.com:8443/r/x")
        )
        assertEquals(
            "https://oracle.example.com",
            OfficeAddress.origin("https://oracle.example.com:443/r/x")
        )
        assertEquals(
            "http://192.168.0.7:8787",
            OfficeAddress.origin("http://192.168.0.7:8787/api")
        )
        assertEquals(
            "http://192.168.0.7",
            OfficeAddress.origin("http://192.168.0.7:80/")
        )
    }

    @Test
    fun `사용자 정보가 붙어도 호스트만 남긴다`() {
        assertEquals(
            "https://oracle.example.com",
            OfficeAddress.origin("https://someone:pass@oracle.example.com/r/x")
        )
    }

    @Test
    fun `빈 값과 읽을 수 없는 링크는 null`() {
        assertNull(OfficeAddress.origin(""))
        assertNull(OfficeAddress.origin("   "))
        assertNull(OfficeAddress.origin("168-110-12-217.sslip.io/r/x"))
        assertNull(OfficeAddress.origin("oracle.example.com"))
        assertNull(OfficeAddress.origin("ftp://oracle.example.com"))
        assertNull(OfficeAddress.origin("https://"))
        assertNull(OfficeAddress.origin("https:///r/x"))
        assertNull(OfficeAddress.origin("https://oracle example.com/r/x"))
    }

    // ------------------------------------------------------ 실제로 쓸 주소

    @Test
    fun `기본 워커 그대로면 링크의 주소를 쓴다`() {
        assertEquals(
            oracle,
            OfficeAddress.effectiveBase(default, "$oracle/r/nzUwvAgFXRMC", default)
        )
    }

    @Test
    fun `주소가 비어 있어도 링크의 주소를 쓴다`() {
        assertEquals(oracle, OfficeAddress.effectiveBase("", oracle, default))
        assertEquals(oracle, OfficeAddress.effectiveBase("   ", oracle, default))
    }

    @Test
    fun `기본 주소에 슬래시가 붙어 있어도 링크가 이긴다`() {
        assertEquals(
            oracle,
            OfficeAddress.effectiveBase(default + "/", oracle, default)
        )
    }

    @Test
    fun `링크가 없으면 기본 워커`() {
        assertEquals(default, OfficeAddress.effectiveBase("", "", default))
        assertEquals(default, OfficeAddress.effectiveBase(default, "", default))
        assertEquals(default, OfficeAddress.effectiveBase("", "oracle.example.com/r/x", default))
    }

    @Test
    fun `읽을 수 없는 링크는 저장된 주소를 건드리지 않는다`() {
        assertEquals(default, OfficeAddress.effectiveBase(default, "not a link", default))
        assertEquals(oracle, OfficeAddress.effectiveBase(oracle, "ftp://x.example.com", default))
    }

    @Test
    fun `손으로 다르게 잡아 둔 주소는 지킨다`() {
        val mine = "https://office.my-domain.dev"
        assertEquals(mine, OfficeAddress.effectiveBase(mine, oracle, default))
    }

    @Test
    fun `저장된 주소의 끝 슬래시는 떼고 돌려준다`() {
        assertEquals(
            default,
            OfficeAddress.effectiveBase(default + "/", "", default)
        )
        assertEquals(
            "https://office.example.com",
            OfficeAddress.effectiveBase("https://office.example.com/", "", default)
        )
    }

    @Test
    fun `링크가 기본 워커를 가리키면 그대로 기본 워커`() {
        assertEquals(default, OfficeAddress.effectiveBase(default, "$default/r/x", default))
    }

    @Test
    fun `이미 오라클로 저장된 폰은 그대로 오라클`() {
        assertEquals(oracle, OfficeAddress.effectiveBase(oracle, "", default))
        assertEquals(oracle, OfficeAddress.effectiveBase(oracle, "$oracle/r/x", default))
    }
}
