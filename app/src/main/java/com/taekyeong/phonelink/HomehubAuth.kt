package com.taekyeong.phonelink

/**
 * 홈허브 WebView의 **마이크 허용**과 **HTTP Basic 로그인** (v4.4.4) 중
 * 기기 없이 판단할 수 있는 부분만 모은 순수 객체.
 *
 * v4.4.3까지는 홈허브 WebView에 `WebChromeClient`도 `onReceivedHttpAuthRequest`도
 * 없어서, (1) 화면의 마이크 버튼을 누르면 `"마이크 권한이 필요해요"`로 막히고
 * (2) Caddy `basic_auth`가 돌려주는 `401`을 아무도 받지 않아 **데모 모드**로
 * 떨어졌다. 이 파일은 그 두 길목에서 **무엇을 허용하고 무엇을 거절하는지**를
 * 정하고, [HomehubAuthTest]가 기기 없이 그 규칙을 확인한다.
 *
 * 규칙의 뿌리는 [HomehubWeb]과 같다 — 이 WebView는 홈허브 세션을 들고 있으므로
 * **https이고 홈허브와 같은 호스트(또는 하위 도메인)** 인 요청에만 마이크를
 * 내주고, 비밀번호는 **그 host+realm에만** 저장한다. 다른 사이트가 마이크나
 * 로그인 창을 가로챌 수 없다.
 */
object HomehubAuth {

    /**
     * 페이지가 요청하는 마이크 리소스 이름. `PermissionRequest.RESOURCE_AUDIO_CAPTURE`
     * 와 같은 값이지만, 안드로이드 클래스를 부르지 않아야 단위 테스트에서 쓸 수 있다.
     */
    const val AUDIO_CAPTURE = "android.webkit.resource.AUDIO_CAPTURE"

    /**
     * 로그인 칸에 미리 채워 두는 아이디. 오라클 홈허브의 Caddy `basic_auth` 사용자가
     * `taekyeong`이라 힌트로만 쓴다 — **비밀번호에는 기본값을 두지 않는다.**
     */
    const val HINT_USER = "taekyeong"

    /** 로그인 창을 한 host+realm에서 몇 번까지 다시 띄우는지(무한 루프 방지). */
    const val PROMPT_LIMIT = 2

    /**
     * 마이크를 요청한 페이지의 origin이 신뢰된 홈허브인가.
     *
     * [HomehubWeb.sameSite]가 https·호스트·하위 도메인을 모두 본다. origin이 비었거나
     * `javascript:` 같은 스킴이면 거절한다.
     */
    fun trustedOrigin(origin: String?, base: String): Boolean {
        val o = origin?.trim().orEmpty()
        if (o.isEmpty() || HomehubWeb.blockedScheme(o)) return false
        return HomehubWeb.sameSite(o, base)
    }

    /**
     * Basic 인증을 요구한 host가 홈허브의 host(또는 하위 도메인)인가.
     *
     * `onReceivedHttpAuthRequest`는 origin 문자열이 아니라 host만 준다(스킴 없음).
     * 이 WebView는 https만 열도록 [HomehubWeb]이 막고 있으므로 host 비교로 충분하다.
     */
    fun trustedHost(host: String?, base: String): Boolean {
        val h = host?.trim()?.lowercase().orEmpty()
        if (h.isEmpty() || h.any { it.isWhitespace() }) return false
        val b = HomehubWeb.hostOf(HomehubWeb.normalize(base)) ?: return false
        return h == b || h.endsWith(".$b")
    }

    /**
     * 페이지가 요청한 리소스 중 **오디오 캡처만** 남긴다.
     *
     * 카메라(`VIDEO_CAPTURE`)나 화면 공유가 함께 와도 그것까지 내주지 않는다.
     * 오디오가 없으면 빈 배열이고, 부르는 쪽은 그때 `deny()`한다.
     */
    fun audioOnly(resources: Array<String>?): Array<String> =
        if (resources != null && resources.any { it == AUDIO_CAPTURE }) {
            arrayOf(AUDIO_CAPTURE)
        } else {
            emptyArray()
        }

    /** 저장·조회 열쇠 — 같은 서버라도 realm이 다르면 다른 자격증명이다. */
    fun key(host: String, realm: String?): String =
        host.trim().lowercase() + "\n" + (realm ?: "").trim()

    /**
     * SharedPreferences 키에 쓸 수 있게 다듬은 id. 키에는 줄바꿈·공백이 들어갈 수
     * 없으므로 글자·숫자·`.-`만 남기고 나머지는 `_`로 바꾼다.
     */
    fun storageId(host: String, realm: String?): String =
        safePart(host.trim().lowercase()) + "__" + safePart((realm ?: "").trim())

    private fun safePart(v: String): String = buildString {
        for (ch in v) {
            append(if (ch.isLetterOrDigit() || ch == '.' || ch == '-') ch else '_')
        }
    }

    /**
     * 저장된 아이디·비밀번호로 **묻지 않고** 들어가도 되는가.
     *
     * `useHttpAuthUsernamePassword()`가 false라는 것은 이미 한 번 실패해 서버가
     * **다시** 물었다는 뜻이다. 그때 저장된 값을 또 넣으면 같은 401을 무한히
     * 반복하므로, 첫 시도이고 저장된 값이 온전할 때만 자동 로그인한다.
     */
    fun canAutoLogin(firstAttempt: Boolean, user: String, password: String): Boolean =
        firstAttempt && user.trim().isNotEmpty() && password.isNotEmpty()

    /**
     * 같은 host+realm에서 로그인 창을 몇 번 띄웠는지 세는 그릇. 앱이 사는 동안만
     * (메모리에만) 남는다 — 저장하면 다음 실행에서도 창이 안 떠 영영 막힌다.
     */
    class Prompts(private val limit: Int = PROMPT_LIMIT) {
        private val asked = HashMap<String, Int>()

        fun allow(key: String): Boolean = (asked[key] ?: 0) < limit

        fun note(key: String) {
            asked[key] = (asked[key] ?: 0) + 1
        }

        /** 저장에 성공해 다시 물을 일이 없어졌을 때 그 기록을 지운다. */
        fun forget(key: String) {
            asked.remove(key)
        }

        fun clear() {
            asked.clear()
        }
    }
}
