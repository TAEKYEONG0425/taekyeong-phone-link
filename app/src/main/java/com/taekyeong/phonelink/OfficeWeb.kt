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
     * 방 카드 WebView가 열 주소
     * `https://<host>/office?room=<roomId>&embed=1&k=<ownerKey>`.
     *
     * 비서실 주소가 `https://`가 아니거나 호스트·방 코드·열쇠가 비면 null이다
     * (`http://`·`javascript:` 같은 주소로 WebView를 열지 않는다).
     */
    fun embedUrl(base: String, roomId: String, ownerKey: String): String? {
        val b = base.trim().trimEnd('/')
        if (!b.startsWith("https://")) return null
        val authority = b.removePrefix("https://")
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
        if (authority.isEmpty() || authority.startsWith(":") || authority.any { it.isWhitespace() }) return null
        val room = roomId.trim()
        if (room.isEmpty() || room.any { it.isWhitespace() }) return null
        val key = ownerKey.trim()
        if (key.isEmpty() || key.any { it.isWhitespace() }) return null
        return "$b/office?room=" + enc(room) + "&embed=1&k=" + enc(key)
    }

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
