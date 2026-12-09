package com.taekyeong.phonelink

/**
 * 홈허브 탭의 WebView가 열어도 되는 주소인지 판단하는 **순수 함수** (v4.4.0).
 *
 * 홈허브는 집 안의 웹 화면이다. 이 WebView는 로그인 쿠키를 들고 있으므로,
 * 페이지가 `javascript:`·`file://`·`data:` 같은 주소로 넘어가거나 다른 사이트로
 * 이동하면 그 쿠키와 화면이 엉뚱한 곳에 닿는다. 그래서:
 *
 * - **https만** 이 WebView 안에서 연다. `http`·`file`·`javascript`·`data`·
 *   `intent`는 열지 않는다(외부 앱으로도 넘기지 않는다).
 * - 홈허브와 **같은 호스트(또는 그 하위 도메인)** 만 WebView 안에 머문다.
 *   다른 https 사이트는 외부 브라우저로 보낸다 — 세션을 들고 가지 않는다.
 *
 * [sameSite]는 주소 문자열만 본다(안드로이드 클래스 없음). 테스트는
 * [HomehubWebTest]가 기기 없이 돈다.
 */
object HomehubWeb {

    /** 홈허브 탭의 기본 주소. 설정에서 바꿀 수 있다(주소는 비밀이 아니다). */
    const val DEFAULT_BASE = "https://home.168-110-12-217.sslip.io"

    /**
     * 설정에 적힌 주소를 다듬는다. `home.…`처럼 스킴이 없으면 https를 붙이고,
     * 끝의 `/`는 지운다. `http://`는 https로 바꾸지 않고 그대로 둬서
     * [problem]이 "https만 됩니다"라고 알려 준다(몰래 바꾸면 주인은 왜 안 열리는지
     * 알 수 없다).
     */
    fun normalize(url: String): String {
        var v = url.trim()
        if (v.isEmpty()) return ""
        if (!v.contains("://")) v = "https://" + v
        return v.trimEnd('/')
    }

    /** 설정 칸에 쓸 수 없는 주소면 이유 한 줄, 쓸 수 있으면 null. */
    fun problem(url: String): String? {
        val v = normalize(url)
        return when {
            v.isEmpty() -> null // 비면 기본값을 쓴다
            !v.startsWith("https://") -> "홈허브 주소는 https:// 로 시작해야 합니다."
            hostOf(v) == null -> "홈허브 주소의 호스트를 알아보지 못했습니다."
            else -> null
        }
    }

    /** `https://host[:port]/…`의 호스트(소문자). 없으면 null. */
    fun hostOf(url: String): String? {
        val v = url.trim()
        if (!v.startsWith("https://", ignoreCase = true)) return null
        val rest = v.substring("https://".length)
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfterLast('@')
        val host = if (authority.startsWith("[")) {
            authority.substringBefore(']').removePrefix("[") // IPv6 리터럴
        } else {
            authority.substringBefore(':')
        }
        return host.trim().lowercase().takeIf { it.isNotEmpty() && it.none { ch -> ch.isWhitespace() } }
    }

    /**
     * 이 주소를 WebView 안에서 열어도 되는가 — **https이고, 호스트가 있으며,
     * base와 같거나 그 하위 도메인**일 때만.
     */
    fun sameSite(url: String, base: String): Boolean {
        val h = hostOf(url) ?: return false
        val b = hostOf(normalize(base)) ?: return false
        return h == b || h.endsWith(".$b")
    }

    /** 안전하게 열 수 있는 https 주소인가(외부 브라우저로 보낼지 판단에도 쓴다). */
    fun safeToOpen(url: String): Boolean = hostOf(url) != null

    /** 이 스킴은 이 WebView에서 절대 열지 않는다 — 외부 앱으로도 넘기지 않는다. */
    fun blockedScheme(url: String): Boolean {
        val v = url.trim().lowercase()
        return v.startsWith("javascript:") || v.startsWith("file:") || v.startsWith("data:") ||
            v.startsWith("content:") || v.startsWith("intent:") || v.startsWith("about:")
    }
}
