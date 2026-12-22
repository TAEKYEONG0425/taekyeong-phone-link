package com.taekyeong.phonelink

import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder

/**
 * 방 카드의 **AI 오피스 WebView** 주소·명령 규칙 (v5.0.6).
 *
 * `TAEKYEONG0425/aigit` PR #32 스펙 그대로다:
 *
 * - 화면: `GET /office?room=<roomId>&embed=1&k=<ownerKey>`
 *   (`?k=`는 공개 호스트에서 세션 쿠키로 바뀌며 303 → `/office?room=…&embed=1`,
 *   `room`·`embed` 쿼리는 유지된다. 화면은 `embed=1`이면 사이드바·헤더·하단
 *   입력창을 숨기고 AI 오피스 장면 + 한 줄 압축 흐름도만 그린다.)
 * - 지시: `POST /api/rooms/<id>/office/command` `{ "text": "…" }` (방 주인만,
 *   `X-Mailbox-Key: <방 주인 열쇠>` 헤더 — 기존 방 API와 같은 인증)
 *
 * 주소 조립과 응답 해석처럼 안드로이드 기기 없이 셈할 수 있는 부분만 여기 둔다.
 * 기기 없이 `gradle test`로 검증한다([OfficeWebTest]).
 *
 * 열쇠는 주소의 `k=`에만 들어가며 로그·안내 문구에는 남기지 않는다.
 */
object OfficeWeb {

    /** 카드 미리보기 상자의 높이(dp) — item_room_card.xml 의 roomOfficeHost 와 같은 값. */
    const val HEIGHT_DP = 208

    /** 서버가 받는 지시 글 상한(2000자, aigit `server.mjs`). */
    const val COMMAND_LIMIT = 2_000

    /**
     * 카드 WebView가 여는 **열쇠 없는** 주소 (v5.0.10)
     * `https://<host>/office?room=<roomId>&embed=1`.
     *
     * 방 주인 열쇠(`k=`)를 주소에 싣지 않는다. 앱이 방 주인 열쇠 헤더로
     * `POST /api/auth/web-session` 에서 받은 세션을 WebView 쿠키(`ag_owner_s`)에
     * 직접 넣은 뒤 이 주소를 연다. 구형 서버에는 [embedUrl]로 폴백한다.
     */
    fun officeUrl(base: String, roomId: String): String? {
        val b = httpsBase(base) ?: return null
        val room = roomId.trim()
        if (room.isEmpty() || room.any { it.isWhitespace() }) return null
        return "$b/office?room=" + enc(room) + "&embed=1"
    }

    /**
     * 방 카드 WebView가 열 주소
     * `https://<host>/office?room=<roomId>&embed=1&k=<ownerKey>`.
     *
     * v5.0.6~5.0.9가 쓰던 구형 서버 폴백 — 새 서버는 [officeUrl]과 쿠키를 쓴다(열쇠를 주소에 싣지 않는다).
     * 비서실 주소가 `https://`가 아니거나 호스트·방 코드·열쇠가 비면 null이다
     * (`http://`·`javascript:` 같은 주소로 WebView를 열지 않는다).
     */
    fun embedUrl(base: String, roomId: String, ownerKey: String): String? {
        val b = httpsBase(base) ?: return null
        val room = roomId.trim()
        if (room.isEmpty() || room.any { it.isWhitespace() }) return null
        val key = ownerKey.trim()
        if (key.isEmpty() || key.any { it.isWhitespace() }) return null
        return "$b/office?room=" + enc(room) + "&embed=1&k=" + enc(key)
    }

    /** `https://` 비서실 주소의 기본형(끝 슬래시 정리, 호스트 확인). 아니면 null. */
    private fun httpsBase(base: String): String? {
        val b = base.trim().trimEnd('/')
        if (!b.startsWith("https://")) return null
        val authority = b.removePrefix("https://")
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
        if (authority.isEmpty() || authority.startsWith(":") || authority.any { it.isWhitespace() }) return null
        return b
    }

    /**
     * 앱 내장 WebView용 세션을 받는 주소 (v5.0.10)
     * `https://<host>/api/auth/web-session` — 방 주인 열쇠는 `X-Mailbox-Key` 헤더로 보낸다.
     */
    fun sessionUrl(base: String): String? {
        val b = httpsBase(base) ?: return null
        return "$b/api/auth/web-session"
    }

    /** `{"client": "…"}` — 서버가 같은 기기의 옛 세션을 정리하는 데만 쓰는 표식. */
    fun sessionBody(client: String): String {
        val clean = client.trim().filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(32)
        return JSONObject().put("client", clean.ifEmpty { "android" }).toString()
    }

    /** WebView 쿠키에 넣을 앱 세션 하나 — [token]은 서버가 준 세션 값, [maxAge]는 초. */
    class WebSession(val token: String, val maxAge: Int)

    /** 쿠키에 넣어도 되는 세션 값인지 — 영숫자·`_`·`-`만, 20~120자. */
    fun validToken(token: String): Boolean = Regex("^[A-Za-z0-9_-]{20,120}$").matches(token.trim())

    /**
     * `POST /api/auth/web-session` 응답 해석. 2xx이고 세션 값이 올바를 때만 돌려준다 —
     * 아니면 null(부르는 쪽이 `?k=` 주소로 폴백).
     */
    fun sessionOutcome(code: Int, body: String): WebSession? {
        if (code !in 200..299) return null
        val json = try {
            JSONObject(body)
        } catch (e: Exception) {
            return null
        }
        if (json.has("ok") && !json.optBoolean("ok", false)) return null
        val token = json.optString("token", "").trim()
        if (!validToken(token)) return null
        val maxAge = json.optInt("maxAge", DEFAULT_SESSION_MAX_AGE)
        return WebSession(token, maxAge.coerceIn(60, MAX_SESSION_MAX_AGE))
    }

    /**
     * WebView 쿠키에 넣을 Set-Cookie 값. 서버의 `ag_owner_s` 쿠키와 같은 속성
     * (`Path=/; HttpOnly; Secure; SameSite=Lax`)이다 — 세션 값이 이상하면 null.
     */
    fun sessionCookie(token: String, maxAge: Int): String? {
        val t = token.trim()
        if (!validToken(t)) return null
        val age = maxAge.coerceIn(60, MAX_SESSION_MAX_AGE)
        return "ag_owner_s=$t; Path=/; Max-Age=$age; HttpOnly; Secure; SameSite=Lax"
    }

    /** `CookieManager.setCookie`에 넘길 주소 — origin + `/`. */
    fun cookieUrl(base: String): String? = originOf(base)?.let { it + "/" }

    /** 기기마다 한 번 만드는 WebView 세션 표식(무작위 16자). */
    fun newClientId(): String =
        java.util.UUID.randomUUID().toString().replace("-", "").take(16)

    const val DEFAULT_SESSION_MAX_AGE = 30 * 86400
    const val MAX_SESSION_MAX_AGE = 90 * 86400

    /**
     * `POST /api/rooms/<id>/office/command` 주소. 비서실 주소가 https가 아니거나
     * 방 코드가 비면 null이다.
     */
    fun commandUrl(base: String, roomId: String): String? {
        val b = base.trim().trimEnd('/')
        if (!b.startsWith("https://")) return null
        val room = roomId.trim()
        if (room.isEmpty() || room.any { it.isWhitespace() }) return null
        return "$b/api/rooms/" + enc(room) + "/office/command"
    }

    /** `{"text": "…"}` 본문 — 앞뒤 공백을 지우고 서버 상한([COMMAND_LIMIT])까지. */
    fun commandBody(text: String): String =
        JSONObject().put("text", text.trim().take(COMMAND_LIMIT)).toString()

    /** `/office/command` 한 번의 해석. */
    class CommandOutcome(
        val ok: Boolean,
        val created: Boolean,
        val projectId: String,
        val error: String?
    )

    /**
     * `/office/command` 응답 해석.
     *
     * 2xx면 성공으로 보고 `created`·`projectId`를 읽는다(본문이 JSON이 아니어도
     * 2xx면 성공으로 본다 — 서버가 받았다는 뜻이므로 카드 갱신은 한다).
     */
    fun commandOutcome(code: Int, body: String): CommandOutcome {
        if (code in 200..299) {
            val json = try {
                JSONObject(body)
            } catch (e: Exception) {
                null
            }
            return CommandOutcome(
                ok = true,
                created = json?.optBoolean("created", false) ?: false,
                projectId = json?.optString("projectId", "") ?: "",
                error = null
            )
        }
        return CommandOutcome(false, false, "", "HTTP $code")
    }

    /**
     * 카드 「보내기」 한 번의 갈래 — `/office/command` 응답 코드(연결 실패는 0)로 정한다.
     *
     * aigit PR #32가 배포된 서버의 `POST /api/rooms/<id>/office/command`는 방에
     * `@금콩 …` 글까지 직접 남긴다. 그래서 카드는 `/office/command`를 먼저 부르고,
     * 그 결과에 따라 이렇게 나눈다(v5.0.7, 중복 방 글 방지):
     *
     * - [OFFICE_DONE] (2xx): 성공. `/messages`를 더 부르지 않아([callMessages] false)
     *   글이 두 번 남지 않는다. 해당 카드 오피스 화면만 바로 새로 그린다([refreshOffice]).
     * - [FALLBACK_MESSAGES] (404·405): 아직 `/office/command`가 없는 구형 서버라
     *   기존 `POST /api/rooms/<id>/messages`로 폴백한다([callMessages] true).
     * - [FAIL] (그 밖: 400·401·403·429·5xx·연결 실패 code 0): 전송 실패다.
     */
    class CardSendPlan(
        val callMessages: Boolean,
        val refreshOffice: Boolean,
        val failed: Boolean
    ) {
        companion object {
            val OFFICE_DONE = CardSendPlan(callMessages = false, refreshOffice = true, failed = false)
            val FALLBACK_MESSAGES = CardSendPlan(callMessages = true, refreshOffice = false, failed = false)
            val FAIL = CardSendPlan(callMessages = false, refreshOffice = false, failed = true)
        }
    }

    /** `/office/command` 응답 코드에 따른 카드 「보내기」의 다음 수. */
    fun cardSendPlan(commandCode: Int): CardSendPlan = when (commandCode) {
        in 200..299 -> CardSendPlan.OFFICE_DONE
        404, 405 -> CardSendPlan.FALLBACK_MESSAGES
        else -> CardSendPlan.FAIL
    }

    /**
     * 같은 주소면 다시 불러오지 않는다 — 카드가 열을 다시 나누거나 방 목록이
     * 갱신될 때마다 같은 `/office`를 새로 로드해 깜빡이지 않게.
     * [loaded]가 비어 있으면(아직 연 적이 없으면) 로드한다.
     */
    fun shouldLoad(loaded: String, next: String): Boolean =
        next.isNotEmpty() && loaded != next

    /** 이 스킴은 카드 WebView에서도 절대 열지 않는다. */
    fun blockedScheme(url: String): Boolean {
        val v = url.trim().lowercase()
        return v.startsWith("javascript:") || v.startsWith("file:") || v.startsWith("data:") ||
            v.startsWith("content:") || v.startsWith("intent:") || v.startsWith("about:")
    }

    /**
     * `scheme://host[:port]` 형태의 origin(소문자, 기본 포트 생략).
     * http/https가 아니거나 호스트가 없으면 null.
     */
    fun originOf(raw: String): String? {
        val v = raw.trim()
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

    /** 비서실 주소와 같은 origin(스킴·호스트·포트)의 페이지만 카드 WebView 안에 머문다. */
    fun sameSite(url: String, base: String): Boolean {
        val a = originOf(url) ?: return false
        val b = originOf(base) ?: return false
        return a == b
    }

    private fun enc(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
