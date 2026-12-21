package com.taekyeong.phonelink

import org.json.JSONObject
import java.net.URI

/**
 * 「태리 가계부」 탭의 주소 규칙과 인증 스크립트 (v5.0.0).
 *
 * 가계부 서버(`TAEKYEONG0425/Taeri_budget`)는 두 가지 방식으로 인증한다:
 *
 * - **화면(PWA)**: PIN 로그인(`POST /api/auth/login`)이 건 `taeri_session` 쿠키
 *   (HttpOnly). 쿠키 값은 서버의 `session.key`로 서명한 HMAC이라 앱이 대신 만들 수 없다.
 * - **API**: `Authorization: Bearer <BUDGET_TOKEN>` 헤더. 단축어·외부 앱용이며,
 *   웹 화면의 `fetch('/api/…')` 는 이 헤더를 스스로 붙이지 않는다.
 *
 * 그래서 앱은 BUDGET_TOKEN을 저장해 두고:
 * 1. 결제 알림 전송·서버 확인 같은 앱 자체의 요청에는 `Bearer` 헤더를 그대로 붙이고,
 * 2. 가계부 WebView 안에서 같은 origin의 `/api/…` 요청을 보내는 `fetch`·XHR에만
 *    [authScript]를 문서 로드 전에 심어 `Authorization` 헤더를 붙인다.
 *
 * 토큰은 저장소·로그·화면에 남기지 않는다. 이 파일의 순수 함수들은 기기 없이
 * [BudgetWebTest]로 검증한다.
 */
object BudgetWeb {

    /** 가계부 서버 기본 주소. 설정에서 바꿀 수 있다. */
    const val DEFAULT_BASE = "https://budget.168-110-12-217.sslip.io"

    /**
     * 설정에 적힌 주소를 다듬는다. 스킴이 없으면 http://를 붙이고(집 안 서버),
     * 끝의 `/`와 붙여 넣은 전체 API 주소(`/api/ingest/notification` 등)를 정리한다.
     */
    fun normalize(raw: String): String {
        var url = raw.trim()
        if (url.isEmpty()) return ""
        // 스킴이 아예 없으면 집 안 서버(http)로 본다. ftp: 처럼 다른 스킴이 적혀 있으면
        // 그대로 두어 [isValidUrl]·[originOf] 가 거절하게 한다.
        if (!url.contains("://")) url = "http://$url"
        url = url.trimEnd('/')
        for (suffix in listOf("/api/ingest/notification", "/api/health", "/api")) {
            if (url.endsWith(suffix)) url = url.dropLast(suffix.length)
        }
        return url.trimEnd('/')
    }

    /** 설정 칸에 쓸 수 있는 주소인가(http/https이고 호스트가 있다). */
    fun isValidUrl(raw: String): Boolean = originOf(normalize(raw)) != null

    /**
     * `scheme://host[:port]` 형태의 origin(소문자, 기본 포트는 생략).
     * http/https가 아니거나 호스트가 없으면 null.
     */
    fun originOf(url: String): String? {
        val v = url.trim()
        if (v.isEmpty()) return null
        val uri = try {
            URI(v)
        } catch (e: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase()?.takeIf { it.isNotEmpty() && it.none { ch -> ch.isWhitespace() } }
            ?: return null
        val defaultPort = if (scheme == "https") 443 else 80
        val port = if (uri.port != -1) uri.port else defaultPort
        return if (port == defaultPort) "$scheme://$host" else "$scheme://$host:$port"
    }

    /** [url]이 [base]와 같은 origin(스킴·호스트·포트)인가. 가계부 WebView는 이 안에만 머문다. */
    fun sameSite(url: String, base: String): Boolean {
        val a = originOf(url) ?: return false
        val b = originOf(base) ?: return false
        return a == b
    }

    /** 이 스킴은 가계부 WebView에서 절대 열지 않는다. */
    fun blockedScheme(url: String): Boolean {
        val v = url.trim().lowercase()
        return v.startsWith("javascript:") || v.startsWith("file:") || v.startsWith("data:") ||
            v.startsWith("content:") || v.startsWith("intent:") || v.startsWith("about:")
    }

    /**
     * 가계부 WebView의 **문서 시작 스크립트**(같은 origin의 페이지에만 심는다).
     * 토큰이 비면 빈 문자열을 돌려주어 아무것도 심지 않는다.
     *
     * 같은 origin의 `/api/` 요청 `fetch`·`XMLHttpRequest`에만 `Authorization: Bearer`
     * 헤더가 없을 때 붙인다. 다른 사이트·`/api/` 밖의 요청에는 헤더가 나가지 않는다.
     */
    fun authScript(token: String): String {
        val t = token.trim()
        if (t.isEmpty()) return ""
        val quoted = JSONObject.quote(t)
        return """
(function(){
  var T = $quoted;
  if (!T) return;
  var O = location.origin;
  function isApi(raw) {
    try {
      var u = new URL(String(raw || ''), location.href);
      if (u.origin !== O) return false;
      return u.pathname.indexOf('/api/') === 0;
    } catch (e) { return false; }
  }
  function withAuth(headers) {
    try {
      var h = new Headers(headers || undefined);
      if (!h.has('Authorization')) h.set('Authorization', 'Bearer ' + T);
      return h;
    } catch (e) { return headers; }
  }
  if (window.fetch) {
    var origFetch = window.fetch.bind(window);
    window.fetch = function(input, init) {
      try {
        var url = typeof input === 'string' ? input : (input && input.url) || '';
        if (isApi(url)) {
          var headers = (init && init.headers) || (input && input.headers) || undefined;
          init = init ? Object.assign({}, init) : {};
          init.headers = withAuth(headers);
        }
      } catch (e) {}
      return origFetch(input, init);
    };
  }
  var xOpen = XMLHttpRequest.prototype.open;
  var xSend = XMLHttpRequest.prototype.send;
  var xSet = XMLHttpRequest.prototype.setRequestHeader;
  XMLHttpRequest.prototype.open = function(method, url) {
    this.__gkBudgetUrl = String(url);
    this.__gkBudgetAuth = false;
    return xOpen.apply(this, arguments);
  };
  XMLHttpRequest.prototype.setRequestHeader = function(name, value) {
    if (String(name).toLowerCase() === 'authorization') this.__gkBudgetAuth = true;
    return xSet.apply(this, arguments);
  };
  XMLHttpRequest.prototype.send = function() {
    try {
      if (!this.__gkBudgetAuth && isApi(this.__gkBudgetUrl)) {
        xSet.call(this, 'Authorization', 'Bearer ' + T);
      }
    } catch (e) {}
    return xSend.apply(this, arguments);
  };
})();
""".trimIndent()
    }

    /** 가계부 탭 위 얇은 줄에 보여 줄 상태 한 줄. */
    fun statusText(granted: Boolean, pending: Int): String {
        val alert = if (granted) "알림 ✓" else "알림 꺼짐"
        val queue = if (pending > 0) " · 대기 ${pending}건" else ""
        return "🍊 태리 가계부 · $alert$queue"
    }
}
