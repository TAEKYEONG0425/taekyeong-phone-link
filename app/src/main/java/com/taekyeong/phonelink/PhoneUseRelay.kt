package com.taekyeong.phonelink

import org.json.JSONObject
import java.util.Locale

/**
 * 원격 폰유즈(금콩 채팅 ↔ 이 폰)의 **순수한 부분** (v5.0.14).
 *
 * 금콩 채팅이 폰 조작 지시를 서버(`aigit` `/api/phone-use/…`)에 넣어 두면, 이 폰의
 * [PhoneUseClient]가 4초마다 가져가 기존 도구([ToolExecutor])로 실행하고 결과를
 * 돌려준다. 이 파일은 그 왕복에서 안드로이드·네트워크를 뺀 나머지 — 주소, 단계 →
 * 도구 화이트리스트, 승인 필요 판정, 토큰 분리, 보호된 입력칸 판정, 응답 파싱, 결과
 * 본문, 상태 한 줄 — 만 모아 기기 없이 `gradle test`로 검증한다([PhoneUseRelayTest]).
 *
 * 계약(기본 주소는 [GemsRelay.base] — `https://168-110-12-217.sslip.io`):
 * - `GET {주소}/api/phone-use/next?device=z-fold7`
 *   헤더 `X-Phone-Use-Token`(과 `Authorization: Bearer`) — 금콩이 넣어 둔 다음 단계
 * - `POST {주소}/api/phone-use/result`
 *   `{"id","status","message","result"?, "image"?}` — 결과 본문
 *   `status`는 `awaiting_approval`(승인 대기) · `done` · `failed` · `denied`
 *
 * 안전: 이 파일에는 토큰 값이 들어오지 않는다. 단계는 [stepToTool] 화이트리스트에
 * 있는 것만 도구로 옮겨지고, `tap_text`는 서버가 무엇이라 보내든 **항상 주인 승인**을
 * 거친다([requiresApproval]).
 */
object PhoneUseRelay {

    const val PATH_NEXT = "/api/phone-use/next"
    const val PATH_RESULT = "/api/phone-use/result"
    const val HEADER_TOKEN = "X-Phone-Use-Token"

    /** 기기 이름 쿼리(`?device=`). 폰유즈 서버가 어느 폰의 단계인지 가릴 때 쓴다. */
    const val DEVICE = "z-fold7"

    const val STATUS_AWAITING = "awaiting_approval"
    const val STATUS_DONE = "done"
    const val STATUS_FAILED = "failed"
    const val STATUS_DENIED = "denied"

    const val APPROVAL_APPROVED = "approved"
    const val APPROVAL_DENIED = "denied"

    /** `type_text`로 넣을 수 있는 글자 수 상한. */
    const val TEXT_LIMIT = 2000

    /** `tap_text`로 찾을 수 있는 이름 길이 상한. */
    const val TAP_LIMIT = 60

    /** `wait`가 받는 범위(초) — 도구의 `wait_seconds`와 같은 범위. */
    const val WAIT_MIN = 0.3
    const val WAIT_MAX = 5.0

    /** 결과 `message` 길이 상한(서버 기록에 실리는 한 줄). */
    const val MESSAGE_LIMIT = 300

    private val DIRECTIONS = setOf("up", "down", "left", "right")

    // --------------------------------------------------------------- 주소

    /** `GET /api/phone-use/next?device=z-fold7`. */
    fun nextUrl(base: String): String =
        base.trimEnd('/') + PATH_NEXT + "?device=" + DEVICE

    /** `POST /api/phone-use/result`. */
    fun resultUrl(base: String): String = base.trimEnd('/') + PATH_RESULT

    /** 요청 헤더 — `X-Phone-Use-Token`과 `Authorization: Bearer`를 함께 보낸다. */
    fun headers(token: String): Map<String, String> {
        val safe = HomeHubRelay.headerValue(token)
        if (safe.isEmpty()) return emptyMap()
        return linkedMapOf(
            HEADER_TOKEN to safe,
            "Authorization" to "Bearer " + safe,
            "Accept" to "application/json",
            "User-Agent" to LinkongVersion.UA
        )
    }

    // --------------------------------------------------------------- 토큰

    /**
     * 폰유즈 토큰 — [GemsControl.controlToken] 패턴 그대로.
     *
     * 공백만 있거나 형식(출력 가능한 ASCII, 공백 없음)이 틀리면 null. GEMS 중계·제어·
     * 분석 토큰, 홈허브 릴레이 키, 방 주인 열쇠 등 **다른 열쇠와 같은 값이면 null** —
     * 한 열쇠가 새면 다른 기능까지 함께 열리지 않게 한다.
     */
    fun token(token: String, others: List<String> = emptyList()): String? {
        val t = token.trim()
        if (!GemsPrivate.validToken(t)) return null
        val shared = others.map { it.trim() }.filter { it.isNotEmpty() }
        if (shared.any { it == t }) return null
        return t
    }

    // --------------------------------------------------- 단계 → 도구 화이트리스트

    /**
     * 금콩이 보낸 단계 하나를 기존 도구 이름과 인자로 옮긴다. 허용 밖이면 null.
     *
     * 화이트리스트(이것만 도구로 옮긴다):
     * - `screen_read` → `get_screen_state`
     * - `type_text` (`node_id`, `text` ≤ [TEXT_LIMIT]) → `edit_text`
     * - `tap_text` (`text` ≤ 60자, `exact?`) → `click_by_text`
     * - `scroll` (`direction` ∈ up|down|left|right) → `scroll`
     * - `wait` (`seconds` 0.3~5) → `wait_seconds`
     * - `back` → `go_back`
     * - `home` → `go_home`
     * - `open_app` (`package_name`, 형식 검사) → `open_app`
     *
     * 거절(null): `tap_xy`·`swipe`·`drag`·`click_node`·`fetch_office_messages`와
     * 모르는 action — 좌표·제스처는 화면을 보고 되돌릴 수 없고, 방 메시지 읽기는
     * 폰 조작이 아니다.
     */
    fun stepToTool(step: JSONObject): Pair<String, JSONObject>? {
        val action = step.optString("action", "").trim().lowercase(Locale.US)
        return when (action) {
            "screen_read" -> "get_screen_state" to JSONObject()
            "type_text" -> {
                val nodeId = intOf(step, "node_id") ?: return null
                if (nodeId <= 0) return null
                val text = textOf(step, "text") ?: return null
                if (text.length > TEXT_LIMIT) return null
                "edit_text" to JSONObject().put("node_id", nodeId).put("text", text)
            }
            "tap_text" -> {
                val label = textOf(step, "text")?.trim().orEmpty()
                if (label.isEmpty() || label.length > TAP_LIMIT) return null
                "click_by_text" to JSONObject()
                    .put("text", label)
                    .put("exact", boolOf(step, "exact") ?: false)
            }
            "scroll" -> {
                val dir = textOf(step, "direction")?.trim()?.lowercase(Locale.US).orEmpty()
                if (dir !in DIRECTIONS) return null
                "scroll" to JSONObject().put("direction", dir)
            }
            "wait" -> {
                val seconds = doubleOf(step, "seconds") ?: return null
                if (!seconds.isFinite() || seconds < WAIT_MIN || seconds > WAIT_MAX) return null
                "wait_seconds" to JSONObject().put("seconds", seconds)
            }
            "back" -> "go_back" to JSONObject()
            "home" -> "go_home" to JSONObject()
            "open_app" -> {
                val pkg = textOf(step, "package_name")?.trim().orEmpty()
                    .ifEmpty { textOf(step, "packageName")?.trim().orEmpty() }
                    .ifEmpty { textOf(step, "package")?.trim().orEmpty() }
                if (HomeHubRelay.packageProblem(pkg) != null) return null
                "open_app" to JSONObject().put("package_name", pkg)
            }
            else -> null
        }
    }

    /**
     * 이 단계가 주인 승인을 거쳐야 하는가.
     *
     * `tap_text`는 서버가 보낸 필드와 무관하게 **항상 true**(이중 방어) — 남의 앱에서
     * 누르기는 되돌릴 수 없으므로 서버가 승인 플래그를 빠뜨려도 이 폰이 막아 선다.
     * 그 밖의 단계는 서버가 `requires_approval`(또는 `approval` 등)을 참으로 보냈을 때만.
     */
    fun requiresApproval(step: JSONObject): Boolean {
        val action = step.optString("action", "").trim().lowercase(Locale.US)
        if (action == "tap_text") return true
        val flag = field(step, "requires_approval")
            ?: field(step, "requiresApproval")
            ?: field(step, "needs_approval")
            ?: field(step, "approval_required")
            ?: field(step, "approval")
        return when (flag) {
            is Boolean -> flag
            is String -> flag.trim().lowercase(Locale.US) in setOf("true", "yes", "1", "required", "needed")
            else -> false
        }
    }

    // ----------------------------------------------------------- 보호 입력칸

    /**
     * `type_text` 전에 대상 노드(또는 화면)가 보호돼 있는지 본다.
     *
     * [screenJson]은 `get_screen_state`가 돌려준 JSON 그대로다. 다음 중 하나면 true:
     * - 화면 자체가 `protected`(비밀번호·OTP·보안키패드 화면)
     * - 대상 노드에 `protected: true`
     * - 화면 JSON을 읽지 못했거나 노드가 목록에 없다 — 확인할 수 없는 칸에는 넣지 않는다
     */
    fun isProtectedNode(screenJson: String, nodeId: Int): Boolean {
        val root = try {
            JSONObject(screenJson.trim())
        } catch (e: Exception) {
            return true
        }
        if (!root.optBoolean("ok", false)) return true
        if (root.optBoolean("protected", false)) return true
        val nodes = root.optJSONArray("nodes") ?: return true
        for (i in 0 until nodes.length()) {
            val node = nodes.optJSONObject(i) ?: continue
            if (node.optInt("id", -1) == nodeId) return node.optBoolean("protected", false)
        }
        return true
    }

    // --------------------------------------------------------------- 파싱

    /**
     * `GET /api/phone-use/next` 한 번의 결과.
     *
     * [error]가 있으면 나머지는 비어 있고, [step]이 null이면 지금 할 일이 없다.
     */
    data class Next(val stepId: String = "", val step: JSONObject? = null, val error: String? = null)

    /**
     * `GET /api/phone-use/next` 응답 본문.
     *
     * `{"ok":true,"step":{…}}` (또는 단계 객체가 그대로 온 경우)를 읽는다.
     * `{"ok":true,"step":null}`·`{"ok":true}`는 할 일 없음 — 오류가 아니다.
     * 실패는 `{"ok":false,"message":…}` 또는 4xx/5xx(부르는 쪽이 상태 코드를 먼저 본다).
     */
    fun parseNext(body: String): Next {
        val text = body.trim()
        if (text.isEmpty()) return Next(error = "서버가 빈 응답을 보냈습니다.")
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            return Next(error = "폰유즈 응답을 읽지 못했습니다(JSON 형식).")
        }
        if (!root.optBoolean("ok", true)) {
            val why = root.optString("message", "").trim().ifEmpty { root.optString("error", "").trim() }
            return Next(error = why.ifEmpty { "서버가 폰유즈 요청을 거절했습니다." })
        }
        val step = root.optJSONObject("step") ?: if (root.has("action")) root else null
        if (step == null) return Next()
        val id = step.optString("id", "").trim()
            .ifEmpty { step.optString("step_id", "").trim() }
            .ifEmpty { step.optString("stepId", "").trim() }
            .ifEmpty { root.optString("id", "").trim() }
        if (id.isEmpty()) return Next(error = "폰유즈 단계에 id가 없습니다.")
        return Next(stepId = id, step = step)
    }

    /**
     * `awaiting_approval`을 보낸 뒤 돌아온 응답에서 승인 결과를 읽는다.
     * `"approved"` · `"denied"` · 빈 문자열(아직 대기 — 계속 물어본다).
     */
    fun parseApproval(body: String): String {
        val root = try {
            JSONObject(body.trim())
        } catch (e: Exception) {
            return ""
        }
        if (!root.optBoolean("ok", true)) return APPROVAL_DENIED
        val raw = root.optString("approval", "").trim().lowercase(Locale.US)
            .ifEmpty { root.optString("decision", "").trim().lowercase(Locale.US) }
            .ifEmpty { root.optString("status", "").trim().lowercase(Locale.US) }
        return when (raw) {
            "approved", "approve", "yes", "allowed" -> APPROVAL_APPROVED
            "denied", "deny", "rejected", "reject", "no" -> APPROVAL_DENIED
            else -> ""
        }
    }

    // --------------------------------------------------------------- 결과

    /**
     * `POST /api/phone-use/result`의 본문.
     *
     * - [id]: 단계 id 그대로
     * - [status]: [STATUS_AWAITING] · [STATUS_DONE] · [STATUS_FAILED] · [STATUS_DENIED]
     * - [message]: 한 줄 설명(도구가 준 짧은 말/오류)
     * - [result]: 도구가 돌려준 JSON(화면 읽기 결과 등) — JSON이면 객체로 싣는다
     * - [shot]: 화면 읽기와 함께 찍힌 사진이 있으면
     *   `image:{mime:"image/jpeg", b64, w, h}`로 싣는다
     */
    fun resultBody(
        id: String,
        status: String,
        message: String = "",
        result: String? = null,
        shot: ScreenShot? = null
    ): String {
        val body = JSONObject()
            .put("id", id)
            .put("status", status)
        if (message.isNotBlank()) body.put("message", message.trim().take(MESSAGE_LIMIT))
        if (!result.isNullOrBlank()) {
            val parsed = try {
                JSONObject(result)
            } catch (e: Exception) {
                null
            }
            if (parsed != null) body.put("result", parsed) else body.put("result", result.take(MESSAGE_LIMIT))
        }
        if (shot != null) {
            body.put(
                "image",
                JSONObject()
                    .put("mime", "image/jpeg")
                    .put("b64", shot.base64)
                    .put("w", shot.width)
                    .put("h", shot.height)
            )
        }
        return body.toString()
    }

    // --------------------------------------------------------------- 표시

    /** 단계 동작 이름 → 화면·오버레이에 보일 짧은 우리말. */
    fun actionLabel(action: String): String = when (action.trim().lowercase(Locale.US)) {
        "screen_read" -> "화면 읽기"
        "type_text" -> "글자 입력"
        "tap_text" -> "누르기"
        "scroll" -> "스크롤"
        "wait" -> "기다리기"
        "back" -> "뒤로"
        "home" -> "홈"
        "open_app" -> "앱 열기"
        else -> action.trim().ifEmpty { "알 수 없는 동작" }
    }

    /** 설정 화면에 보여 줄 상태 한 줄의 입력. */
    data class View(
        val on: Boolean,
        val hasToken: Boolean,
        val accessOn: Boolean,
        val paused: Boolean,
        /** 지난 확인 결과(예: "● 연결됨 · 대기 0건 · 14:03"). 비어 있으면 아직 확인 전. */
        val last: String
    )

    /**
     * 설정 화면의 「최근 폰유즈 상태」. 왜 도는지/왜 안 도는지가 한 줄로 보이게 한다 —
     * 스위치만 켜 두고 토큰이 비어 조용히 아무것도 안 하는 상태가 가장 나쁘다.
     */
    fun statusText(v: View): String {
        if (!v.on) return "꺼짐 · 스위치를 켜면 4초마다 금콩 채팅의 폰 조작 지시를 확인합니다."
        if (!v.hasToken) return "켜짐 · 폰유즈 토큰이 없습니다(서버의 PHONE_USE_TOKEN과 같은 값)."
        if (!v.accessOn) return "켜짐 · 접근성 서비스가 꺼져 있어 지시를 실행할 수 없습니다."
        if (v.paused) return "켜짐 · 일시정지 중입니다(▶를 누르면 다시 확인합니다)."
        if (v.last.isBlank()) return "켜짐 · 아직 확인 전입니다(4초 안에 확인합니다)."
        return v.last
    }

    // ------------------------------------------------------------- 필드 읽기
    //
    // 서버 단계는 필드를 단계 객체 바로 아래에 두거나 `params`/`args` 안에 둘 수 있다.
    // 어느 쪽이든 같은 이름으로 찾는다.

    private fun field(step: JSONObject, name: String): Any? {
        if (step.has(name) && !step.isNull(name)) return step.opt(name)
        for (key in listOf("params", "args")) {
            val o = step.optJSONObject(key) ?: continue
            if (o.has(name) && !o.isNull(name)) return o.opt(name)
        }
        return null
    }

    private fun textOf(step: JSONObject, name: String): String? = when (val v = field(step, name)) {
        null -> null
        is String -> v
        else -> v.toString()
    }

    private fun intOf(step: JSONObject, name: String): Int? = when (val v = field(step, name)) {
        is Number -> v.toInt()
        is String -> v.trim().toIntOrNull()
        else -> null
    }

    private fun doubleOf(step: JSONObject, name: String): Double? = when (val v = field(step, name)) {
        is Number -> v.toDouble()
        is String -> v.trim().toDoubleOrNull()
        else -> null
    }

    private fun boolOf(step: JSONObject, name: String): Boolean? = when (val v = field(step, name)) {
        is Boolean -> v
        is String -> when (v.trim().lowercase(Locale.US)) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            else -> null
        }
        else -> null
    }
}
