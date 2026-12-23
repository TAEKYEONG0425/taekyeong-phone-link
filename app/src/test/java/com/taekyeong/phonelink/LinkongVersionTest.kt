package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 버전 문자열 시험 (v5.0.11).
 *
 * `versionName`·`versionCode`(app/build.gradle.kts)와 [LinkongVersion] 이 따로 놀면
 * 서버 기록·User-Agent 가 거짓말을 한다. 손으로 두 곳을 고치는 대신, 이 시험이
 * 어긋난 순간을 잡는다. (gradle 파일은 단위 시험에서 읽지 않는다 — 아래 값이
 * build.gradle.kts 와 같은지 빌드할 때 함께 확인한다.)
 */
class LinkongVersionTest {

    @Test
    fun `버전은 5_0_11 이고 코드는 63`() {
        assertEquals("5.0.11", LinkongVersion.NAME)
        assertEquals(63, LinkongVersion.CODE)
    }

    @Test
    fun `User-Agent 는 이름과 코드로 만든다`() {
        assertEquals("Linkong/5.0.11 (Android)", LinkongVersion.UA)
        assertTrue(LinkongVersion.UA.startsWith("Linkong/" + LinkongVersion.NAME))
    }
}
