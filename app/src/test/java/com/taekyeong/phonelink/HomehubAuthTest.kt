package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 홈허브 WebView의 마이크·로그인 규칙 테스트 (v4.4.4).
 *
 * v4.4.3까지는 화면의 🎤가 `"마이크 권한이 필요해요"`로 막혔고, Caddy `basic_auth`의
 * `401`을 받는 자리가 없어 데모 모드로 떨어졌다. 여기서 확인하는 것은 그 두 길목의
 * **판단 규칙**이다 — 어느 origin에 마이크를 내주고, 어느 host의 비밀번호를 저장하며,
 * 언제는 묻지 않고 들어가고, 언제 창을 끊어 401 무한 루프를 막는지.
 */
class HomehubAuthTest {

    private val base = "https://home.168-110-12-217.sslip.io"
    private val host = "home.168-110-12-217.sslip.io"

    // ------------------------------------------------------------ 마이크 origin

    @Test
    fun `홈허브 origin은 마이크를 받는다`() {
        assertTrue(HomehubAuth.trustedOrigin(base, base))
        assertTrue(HomehubAuth.trustedOrigin("$base/", base))
        assertTrue(HomehubAuth.trustedOrigin("$base/rooms?x=1#top", base))
    }

    @Test
    fun `홈허브 하위 도메인 origin도 받는다`() {
        assertTrue(HomehubAuth.trustedOrigin("https://chat.$host", base))
    }

    @Test
    fun `다른 사이트 origin에는 마이크를 주지 않는다`() {
        assertFalse(HomehubAuth.trustedOrigin("https://evil.example.com", base))
        assertFalse(HomehubAuth.trustedOrigin("https://${host}.evil.example.com", base))
    }

    @Test
    fun `http origin에는 마이크를 주지 않는다`() {
        assertFalse(HomehubAuth.trustedOrigin("http://$host", base))
    }

    @Test
    fun `스킴 없는 origin은 거절한다`() {
        assertFalse(HomehubAuth.trustedOrigin("", base))
        assertFalse(HomehubAuth.trustedOrigin(null, base))
        assertFalse(HomehubAuth.trustedOrigin(host, base))
    }

    @Test
    fun `javascript origin은 거절한다`() {
        assertFalse(HomehubAuth.trustedOrigin("javascript:alert(1)", base))
    }

    @Test
    fun `설정한 주소가 바뀌면 그 주소의 origin만 받는다`() {
        val other = "https://home.example.com"
        assertTrue(HomehubAuth.trustedOrigin("https://home.example.com/a", other))
        assertFalse(HomehubAuth.trustedOrigin(base, other))
    }

    // -------------------------------------------------------------- 요청 host

    @Test
    fun `같은 host의 로그인 요청을 받는다`() {
        assertTrue(HomehubAuth.trustedHost(host, base))
        assertTrue(HomehubAuth.trustedHost("HOME.168-110-12-217.SSLIP.IO", base))
        assertTrue(HomehubAuth.trustedHost("  $host  ", base))
    }

    @Test
    fun `하위 도메인 host도 받는다`() {
        assertTrue(HomehubAuth.trustedHost("chat.$host", base))
    }

    @Test
    fun `다른 host에는 비밀번호를 넣지 않는다`() {
        assertFalse(HomehubAuth.trustedHost("evil.example.com", base))
        assertFalse(HomehubAuth.trustedHost("${host}.evil.example.com", base))
    }

    @Test
    fun `host가 비었거나 설정 주소에 호스트가 없으면 거절`() {
        assertFalse(HomehubAuth.trustedHost("", base))
        assertFalse(HomehubAuth.trustedHost(null, base))
        assertFalse(HomehubAuth.trustedHost(host, "not a url"))
        assertFalse(HomehubAuth.trustedHost("home example.com", base))
    }

    // ------------------------------------------------------- 오디오만 골라내기

    @Test
    fun `오디오가 든 요청은 오디오만 남긴다`() {
        val granted = HomehubAuth.audioOnly(
            arrayOf(HomehubAuth.AUDIO_CAPTURE, "android.webkit.resource.VIDEO_CAPTURE")
        )
        assertEquals(listOf(HomehubAuth.AUDIO_CAPTURE), granted.toList())
    }

    @Test
    fun `오디오가 없으면 빈 배열`() {
        assertTrue(HomehubAuth.audioOnly(arrayOf("android.webkit.resource.VIDEO_CAPTURE")).isEmpty())
        assertTrue(HomehubAuth.audioOnly(emptyArray()).isEmpty())
        assertTrue(HomehubAuth.audioOnly(null).isEmpty())
    }

    // --------------------------------------------------------- 자격증명 열쇠

    @Test
    fun `host와 realm이 다르면 다른 자격증명`() {
        assertNotEquals(HomehubAuth.key(host, "home"), HomehubAuth.key(host, "other"))
        assertNotEquals(HomehubAuth.key(host, "home"), HomehubAuth.key("chat.$host", "home"))
    }

    @Test
    fun `같은 host와 realm은 대소문자·공백이 달라도 같은 열쇠`() {
        assertEquals(
            HomehubAuth.key(host, "home"),
            HomehubAuth.key(" HOME.168-110-12-217.sslip.io ", " home ")
        )
    }

    @Test
    fun `realm이 비어도 열쇠를 만든다`() {
        assertEquals(HomehubAuth.key(host, null), HomehubAuth.key(host, ""))
    }

    @Test
    fun `저장 이름에는 공백과 줄바꿈이 들어가지 않는다`() {
        val id = HomehubAuth.storageId(host, "Home hub\nrealm")
        assertTrue(id.startsWith(host))
        assertFalse(id.contains(' '))
        assertFalse(id.contains('\n'))
    }

    @Test
    fun `저장 이름은 realm을 구분한다`() {
        assertNotEquals(HomehubAuth.storageId(host, "a"), HomehubAuth.storageId(host, "b"))
    }

    // ------------------------------------------------------- 자동 로그인 판단

    @Test
    fun `첫 시도에 저장된 값이 있으면 묻지 않고 들어간다`() {
        assertTrue(HomehubAuth.canAutoLogin(true, "taekyeong", "pw"))
    }

    @Test
    fun `다시 물은 요청은 자동 로그인하지 않는다`() {
        // useHttpAuthUsernamePassword()가 false = 이미 한 번 실패해 서버가 다시 물었다.
        // 같은 값을 또 넣으면 401을 무한히 반복한다.
        assertFalse(HomehubAuth.canAutoLogin(false, "taekyeong", "pw"))
    }

    @Test
    fun `저장된 비밀번호가 비면 자동 로그인하지 않는다`() {
        assertFalse(HomehubAuth.canAutoLogin(true, "taekyeong", ""))
        assertFalse(HomehubAuth.canAutoLogin(true, "  ", "pw"))
    }

    // ------------------------------------------------------- 로그인 창 횟수

    @Test
    fun `같은 key에는 두 번까지 묻고 세 번째는 끊는다`() {
        val prompts = HomehubAuth.Prompts()
        val key = HomehubAuth.key(host, "home")
        assertTrue(prompts.allow(key))
        prompts.note(key)
        assertTrue(prompts.allow(key))
        prompts.note(key)
        assertFalse(prompts.allow(key))
        // 세 번째 요청에서 cancel()로 끊는다 — 창이 무한히 다시 뜨지 않는다.
    }

    @Test
    fun `저장에 성공하면 다시 물을 수 있다`() {
        val prompts = HomehubAuth.Prompts()
        val key = HomehubAuth.key(host, "home")
        prompts.note(key)
        prompts.note(key)
        assertFalse(prompts.allow(key))
        prompts.forget(key)
        assertTrue(prompts.allow(key))
    }

    @Test
    fun `창 횟수는 host마다 따로 센다`() {
        val prompts = HomehubAuth.Prompts()
        val key = HomehubAuth.key(host, "home")
        prompts.note(key)
        prompts.note(key)
        assertFalse(prompts.allow(key))
        assertTrue(prompts.allow(HomehubAuth.key("chat.$host", "home")))
    }

    @Test
    fun `초기화하면 모든 기록이 사라진다`() {
        val prompts = HomehubAuth.Prompts()
        val key = HomehubAuth.key(host, "home")
        prompts.note(key)
        prompts.note(key)
        prompts.clear()
        assertTrue(prompts.allow(key))
    }
}
