package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 홈허브 WebView의 **파일 고르기** 규칙 테스트 (v4.4.6).
 *
 * 실제로 홈허브가 쓰는 두 입력 — 사진 액자
 * (`accept="image/jpeg,image/png,image/webp"`, 여러 장)와 타임트리 일정
 * (`.ics,text/calendar`) — 이 안드로이드 파일 창에서 **보이는 목록**이 되는지,
 * 그리고 홈허브가 아닌 페이지가 파일 창을 열지 못하는지를 기기 없이 확인한다.
 */
class HomehubFilesTest {

    private val base = "https://home.168-110-12-217.sslip.io"

    // ---------------------------------------------------- accept → MIME

    @Test
    fun `사진 액자의 accept는 그대로 MIME 셋`() {
        val types = HomehubFiles.mimeTypes(arrayOf("image/jpeg", "image/png", "image/webp"))
        assertEquals(listOf("image/jpeg", "image/png", "image/webp"), types)
        // 셋을 한 번에 고르게 하려면 type은 "모든 파일"이고 실제 목록은 EXTRA_MIME_TYPES로 간다.
        assertEquals(HomehubFiles.ANY, HomehubFiles.intentType(types))
        assertTrue(HomehubFiles.needsExtraTypes(types))
    }

    @Test
    fun `ics 확장자는 text-calendar로 옮긴다`() {
        // ".ics"를 그대로 type=에 넣으면 DocumentsUI가 아무 파일도 보여 주지 않는다.
        assertEquals(listOf("text/calendar"), HomehubFiles.mimeTypes(arrayOf(".ics")))
        assertEquals(
            listOf("text/calendar"),
            HomehubFiles.mimeTypes(arrayOf(".ics", "text/calendar"))
        )
    }

    @Test
    fun `타임트리 입력은 한 가지 MIME이 되어 type에 바로 쓴다`() {
        val types = HomehubFiles.mimeTypes(arrayOf(".ICS", "text/calendar"))
        assertEquals(1, types.size)
        assertEquals("text/calendar", HomehubFiles.intentType(types))
        assertFalse(HomehubFiles.needsExtraTypes(types))
    }

    @Test
    fun `별표 붙은 확장자와 점 없는 확장자도 받는다`() {
        assertEquals(listOf("text/calendar"), HomehubFiles.mimeTypes(arrayOf("*.ics")))
        assertEquals(listOf("text/calendar"), HomehubFiles.mimeTypes(arrayOf("ics")))
        assertEquals(listOf("image/jpeg"), HomehubFiles.mimeTypes(arrayOf("jpg")))
    }

    @Test
    fun `아무거나는 빈 목록`() {
        assertEquals(emptyList<String>(), HomehubFiles.mimeTypes(arrayOf("*/*")))
        assertEquals(emptyList<String>(), HomehubFiles.mimeTypes(arrayOf("image/png", "*/*")))
        assertEquals(emptyList<String>(), HomehubFiles.mimeTypes(null))
        assertEquals(emptyList<String>(), HomehubFiles.mimeTypes(arrayOf()))
        assertEquals(HomehubFiles.ANY, HomehubFiles.intentType(emptyList()))
    }

    @Test
    fun `와일드카드 MIME은 그대로 둔다`() {
        assertEquals(listOf("image/*"), HomehubFiles.mimeTypes(arrayOf("image/*")))
        assertEquals("image/*", HomehubFiles.intentType(HomehubFiles.mimeTypes(arrayOf("image/*"))))
    }

    @Test
    fun `모르는 확장자와 깨진 MIME은 버린다`() {
        assertEquals(emptyList<String>(), HomehubFiles.mimeTypes(arrayOf(".exe")))
        assertEquals(emptyList<String>(), HomehubFiles.mimeTypes(arrayOf("not a mime")))
        assertEquals(emptyList<String>(), HomehubFiles.mimeTypes(arrayOf("/png")))
        assertEquals(emptyList<String>(), HomehubFiles.mimeTypes(arrayOf("image/")))
        assertEquals(emptyList<String>(), HomehubFiles.mimeTypes(arrayOf("image/png/x")))
        assertEquals(emptyList<String>(), HomehubFiles.mimeTypes(arrayOf("image/ png")))
    }

    @Test
    fun `같은 MIME은 한 번만, 처음 순서대로`() {
        assertEquals(
            listOf("image/png", "image/jpeg"),
            HomehubFiles.mimeTypes(arrayOf("image/png", "PNG", ".png", "image/jpeg"))
        )
    }

    // ------------------------------------------------------- 여러 장

    @Test
    fun `여러 장 고르기는 MODE_OPEN_MULTIPLE 하나`() {
        assertTrue(HomehubFiles.multiple(HomehubFiles.MODE_OPEN_MULTIPLE))
        assertFalse(HomehubFiles.multiple(0)) // MODE_OPEN
        assertFalse(HomehubFiles.multiple(3)) // MODE_SAVE — 저장은 한 개로 본다
    }

    @Test
    fun `안드로이드 상수와 값이 같다`() {
        // 기기 없이 쓰려고 숫자로 둔 값이 실제 상수와 어긋나면 여러 장이 안 된다.
        assertEquals(
            android.webkit.WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE,
            HomehubFiles.MODE_OPEN_MULTIPLE
        )
    }

    // --------------------------------------------------- 페이지 신뢰

    @Test
    fun `홈허브 페이지는 연다`() {
        assertTrue(HomehubFiles.trustedPage(base + "/", base))
        assertTrue(HomehubFiles.trustedPage(base + "/index.html?tab=photo", base))
        assertTrue(HomehubFiles.trustedPage("https://sub.home.168-110-12-217.sslip.io/x", base))
    }

    @Test
    fun `홈허브가 아닌 페이지는 열지 않는다`() {
        assertFalse(HomehubFiles.trustedPage("https://evil.example.com/", base))
        assertFalse(HomehubFiles.trustedPage(null, base))
        assertFalse(HomehubFiles.trustedPage("", base))
        assertFalse(HomehubFiles.trustedPage("about:blank", base))
        assertFalse(HomehubFiles.trustedPage("javascript:alert(1)", base))
        assertFalse(HomehubFiles.trustedPage("file:///sdcard/a.jpg", base))
        assertFalse(HomehubFiles.trustedPage("http://home.168-110-12-217.sslip.io/", base))
    }
}
