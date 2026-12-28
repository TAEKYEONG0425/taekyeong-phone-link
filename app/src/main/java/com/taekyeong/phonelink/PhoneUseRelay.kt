package com.taekyeong.phonelink

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.Locale

/**
 * 원격 폰유즈(금콩 채팅 ↔ 이 폰)의 **순수한 부분** (v5.0.14).
 *
 * 금콩 채팅이 폰 조작 지시를 서버(`aigit` `/api/phone-use/…`)에 작업(task)으로 넣어 두면,
 * 이 폰의 [PhoneUseClient]가 유휴 1초·작업 직후 0.1초마다 가져가(claim) 기존 도구([ToolExecutor])로 단계를
 * 차례로 실행하고 결과를 돌려준다. 이 파일은 그 왕복에서 안드로이드·네트워크를 뺀
 * 나머지 — 주소, 단계 → 도구 화이트리스트, 승인 필요 판정, 토큰 분리, 보호된 입력칸
 * 판정, 응답 파싱, 결과 본문, 상태 한 줄 — 만 모아 기기 없이 `gradle test`로 검증한다
 * ([PhoneUseRelayTest]).
 *
 * 계약(`aigit` `docs/PHONE_USE_API.md` · `phone-use.mjs`, 12-27 PR #48 — 기본 주소는
 * [GemsRelay.base]):
 * - `GET {주소}/api/phone-use/next?device=z-fold7`
 *   헤더 `X-Phone-Use-Token`(과 `Authorization: Bearer`)
 *   → `{"ok":true,"task":{"id":"pu_…","title":"…","steps":[{"action":…},…]},"serverAt":"…"}`
 *   할 일이 없으면 `task:null`. 작업은 `steps`를 0번부터 차례로 실행한다.
 * - `POST {주소}/api/phone-use/result`
 *   `{"id","stepIndex","status","ok"?,"tool"?,"short"?,"data"?,"error"?,"summary"?,"image"?}`
 *   - `step` — 단계 하나를 마쳤다(작업은 계속 `claimed`)
 *   - `awaiting_approval` — `tap_text` 단계 앞에서 주인 승인을 묻는다(같은 요청을 다시
 *     보내면 응답의 `approval`이 `pending`·`approved`·`denied`로 돌아온다)
 *   - `done`(`summary`) · `failed`(`error`) · `denied` — 작업 끝
 *   - `tap_text` 단계를 승인 없이 `step`으로 보고하면 `409 phone_use_approval_required`
 *
 * 안전: 이 파일에는 토큰 값이 들어오지 않는다. 단계는 [stepToTool] 화이트리스트에
 * 있는 것만 도구로 옮겨지고, `tap_text`와 `tap_xy`(v5.0.16 — WebView처럼 글자로 못 찾는
 * 곳을 좌표로 누르기)는 서버가 무엇이라 보내든 **항상 주인 승인**을 거친다
 * ([requiresApproval]).
 */
object PhoneUseRelay {

    const val PATH_NEXT = "/api/phone-use/next"
    const val PATH_RESULT = "/api/phone-use/result"
    /** 실시간 Push WebSocket 길 (v5.1.0). */
    const val PATH_WS = "/api/phone-use/ws"
    const val HEADER_TOKEN = "X-Phone-Use-Token"

    /** 기기 이름 쿼리(`?device=`). 폰유즈 서버가 어느 폰의 단계인지 가릴 때 쓴다. */
    const val DEVICE = "z-fold7"

    /** 단계 하나를 마친 보고. */
    const val STATUS_STEP = "step"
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

    /** `tap_xy` 좌표 상한 — 실제 화면 픽셀(폴드7 최대 5000px 안)이며 0..[TAP_XY_MAX] 정수만 받는다. */
    const val TAP_XY_MAX = 5000

    /** `wait`가 받는 범위(초) — 도구의 `wait_seconds`와 같은 범위. */
    const val WAIT_MIN = 0.3
    const val WAIT_MAX = 5.0

    /** 결과 본문 필드 상한 — 서버 `phone-use.mjs`의 상한(넘으면 400·413). */
    const val TOOL_LIMIT = 40
    const val SHORT_LIMIT = 200
    const val ERROR_LIMIT = 300
    const val SUMMARY_LIMIT = 500
    const val DATA_LIMIT_BYTES = 32 * 1024

    /** 이미지 b64 상한 — 디코드 400KB(`ceil(409600 / 3) * 4`). */
    const val IMAGE_B64_LIMIT = 546_136

    private val DIRECTIONS = setOf("up", "down", "left", "right")

    // --------------------------------------------------------------- 주소

    /** `GET /api/phone-use/next?device=z-fold7`. */
    fun nextUrl(base: String): String =
        base.trimEnd('/') + PATH_NEXT + "?device=" + DEVICE

    /** `POST /api/phone-use/result`. */
    fun resultUrl(base: String): String = base.trimEnd('/') + PATH_RESULT

    /** `wss://{host}/api/phone-use/ws` — http 주소면 `ws://`. */
    fun wsUrl(base: String): String {
        val b = base.trim().trimEnd('/')
        val lower = b.lowercase(Locale.US)
        val root = when {
            lower.startsWith("https://") -> "wss://" + b.substring(8)
            lower.startsWith("http://") -> "ws://" + b.substring(7)
            lower.startsWith("wss://") || lower.startsWith("ws://") -> b
            else -> "wss://" + b
        }
        return root + PATH_WS
    }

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
     * - `type_text` (`node_id`: `screen_read`가 준 항목 번호, 숫자 또는 숫자 문자열;
     *   `text` ≤ [TEXT_LIMIT]) → `edit_text`
     * - `tap_text` (`text` ≤ 60자, `exact?`) → `click_by_text`
     * - `tap_xy` (`x`·`y` 각각 0~[TAP_XY_MAX] 정수) → `tap_xy` (v5.0.16 — WebView의
     *   `상품 리뷰`처럼 글자로 못 찾는 곳을 좌표로 누른다. 기존 도구 [ToolExecutor]의
     *   `tap_xy`를 그대로 불러 `FinanceGuard`·자기 창 보호가 자동 적용된다)
     * - `scroll` (`direction` ∈ up|down|left|right) → `scroll`
     * - `wait` (`seconds` 0.3~5) → `wait_seconds`
     * - `back` → `go_back`
     * - `home` → `go_home`
     * - `open_app` (`package_name`, 형식 검사) → `open_app`
     *
     * 거절(null): `swipe`·`drag`·`click_node`·`fetch_office_messages`와 모르는 action —
     * 밀기·끌기 같은 제스처는 화면을 보고 되돌릴 수 없고, 방 메시지 읽기는 폰 조작이
     * 아니다. 좌표가 0~[TAP_XY_MAX] 정수가 아닌 `tap_xy`도 거절한다. 이유는 [rejectReason].
     */
    fun stepToTool(step: JSONObject): Pair<String, JSONObject>? {
        val action = step.optString("action", "").trim().lowercase(Locale.US)
        return when (action) {
            "screen_read" -> {
                // v5.1.0 경량 노드 전용 — nodesOnly: true 면 get_screen_state 가 사진을 찍지 않는다.
                val args = JSONObject()
                if (boolOf(step, "nodesOnly") == true) args.put("nodesOnly", true)
                "get_screen_state" to args
            }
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
            "tap_xy" -> {
                val x = strictIntOf(step, "x") ?: return null
                val y = strictIntOf(step, "y") ?: return null
                if (x < 0 || x > TAP_XY_MAX || y < 0 || y > TAP_XY_MAX) return null
                "tap_xy" to JSONObject().put("x", x).put("y", y)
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
     * [stepToTool]이 null을 돌려준 이유 — 거절 보고(`denied`)의 `error`에 싣는다.
     *
     * 서버는 `type_text.node_id`를 1~120자 **문자열**로 받는다(예: `"7"`, `"msg_input"`).
     * 이 폰의 `get_screen_state`는 항목을 숫자 `id`로만 주소하므로 숫자(문자열 포함)만
     * 쓸 수 있고, 이름표(`msg_input`) 꼴은 이 폰에서 해석할 수 없다.
     */
    fun rejectReason(step: JSONObject): String {
        val action = step.optString("action", "").trim().lowercase(Locale.US)
        return when (action) {
            "" -> "허용되지 않은 동작입니다: (빈 동작)"
            "type_text" -> {
                val nodeId = intOf(step, "node_id")
                if (nodeId == null || nodeId <= 0) {
                    "type_text의 node_id가 항목 번호(숫자)가 아닙니다 — screen_read가 준 숫자 id를 넣어 주세요."
                } else {
                    "type_text의 text가 없거나 ${TEXT_LIMIT}자를 넘습니다."
                }
            }
            "tap_text" -> "tap_text의 text가 1~${TAP_LIMIT}자가 아닙니다."
            "tap_xy" -> "tap_xy의 x·y가 0~${TAP_XY_MAX} 정수가 아닙니다."
            "scroll" -> "scroll 방향이 up·down·left·right 밖입니다."
            "wait" -> "wait는 ${WAIT_MIN}~${WAIT_MAX}초만 됩니다."
            "open_app" -> "open_app의 package_name이 올바르지 않습니다."
            else -> "허용되지 않은 동작입니다: " + action.take(40)
        }
    }

    /**
     * 이 단계가 주인 승인을 거쳐야 하는가.
     *
     * `tap_text`·`tap_xy`는 서버가 보낸 필드와 무관하게 **항상 true**(이중 방어) — 남의
     * 앱에서 누르기는 되돌릴 수 없으므로 서버가 승인 플래그를 빠뜨려도 이 폰이 막아 선다.
     * 그 밖의 단계는 서버가 `requires_approval`(또는 `approval` 등)을 참으로 보냈을 때만.
     */
    fun requiresApproval(step: JSONObject): Boolean {
        val action = step.optString("action", "").trim().lowercase(Locale.US)
        if (action == "tap_text" || action == "tap_xy") return true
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

    // ------------------------------------------------- 자동 통과 (v5.1.0)

    /** 서버가 `autoApprove: true` 를 내렸는가. `auto_approve` 꼴도 읽는다. */
    fun autoApproveFlag(step: JSONObject): Boolean =
        boolOf(step, "autoApprove") == true || boolOf(step, "auto_approve") == true

    private val NO_AUTO_APPROVE_PREFIXES = listOf(
        "com.android.settings",
        "com.samsung.android.settings",
        "com.android.providers.settings"
    )

    private const val PROTECTED_MARK = "[PROTECTED]"

    /**
     * 자동 통과를 절대 허용하지 않는 패키지인가 — 금융·결제·송금(FinanceGuard),
     * 설정, 금콩 자신의 창, 이름을 모르는 패키지(빈 값)는 모두 막는다.
     */
    fun autoApprovePackageBlocked(pkg: String?): Boolean {
        val p = pkg?.trim()?.lowercase(Locale.US).orEmpty()
        if (p.isEmpty()) return true
        if (p == "com.taekyeong.phonelink") return true
        if (FinanceGuard.isBlocked(p)) return true
        return NO_AUTO_APPROVE_PREFIXES.any { p == it || p.startsWith("$it.") }
    }

    /** 화면이 비밀번호·OTP·보안키패드 화면([PROTECTED])인가. 읽지 못했으면 막는다(true). */
    fun isProtectedScreen(screenJson: String): Boolean {
        val root = try {
            JSONObject(screenJson.trim())
        } catch (e: Exception) {
            return true
        }
        if (!root.optBoolean("ok", false)) return true
        if (root.optBoolean("protected", false)) return true
        val nodes = root.optJSONArray("nodes") ?: return false
        for (i in 0 until nodes.length()) {
            val n = nodes.optJSONObject(i) ?: continue
            if (n.optBoolean("protected", false)) return true
            if (n.optString("text", "").contains(PROTECTED_MARK)) return true
        }
        return false
    }

    /**
     * `tap_text`·`tap_xy` 단계를 주인 승인 왕복 없이 바로 실행해도 되는가 (v5.1.0).
     *
     * 모두 참일 때만 허용: 서버 `autoApprove: true`, 동작이 누르기(tap_text·tap_xy),
     * 앞 앱과 화면의 패키지가 금융·설정·자기 창이 아님, 화면이 [PROTECTED] 비밀화면이
     * 아님([lastProtected] 포함). 하나라도 아니면 false — 일반 승인 절차를 탄다.
     */
    fun canAutoApprove(
        step: JSONObject,
        pkg: String?,
        screenJson: String,
        lastProtected: Boolean = false
    ): Boolean {
        val action = step.optString("action", "").trim().lowercase(Locale.US)
        if (action != "tap_text" && action != "tap_xy") return false
        if (!autoApproveFlag(step)) return false
        if (lastProtected) return false
        if (autoApprovePackageBlocked(pkg)) return false
        val screenPkg = try {
            JSONObject(screenJson.trim()).optString("package", "").trim()
        } catch (e: Exception) {
            ""
        }
        if (screenPkg.isEmpty() || autoApprovePackageBlocked(screenPkg)) return false
        if (isProtectedScreen(screenJson)) return false
        return true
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
     * [error]가 있으면 나머지는 비어 있고, [hasTask]가 거짓이면 지금 할 일이 없다.
     * [steps]는 서버 `task.steps` 그대로(0번부터 실행) — 읽지 못한 항목은 빈 객체로
     * 두어 번호가 밀리지 않게 한다(그 단계는 `denied`로 거절된다).
     */
    data class Next(
        val taskId: String = "",
        val title: String = "",
        val steps: List<JSONObject> = emptyList(),
        /** 작업 만료 시각(epoch ms). 없으면 null — 승인 대기는 이때까지 이어 간다. */
        val expiresAtMs: Long? = null,
        val error: String? = null
    ) {
        val hasTask: Boolean get() = taskId.isNotEmpty()
    }

    /**
     * `GET /api/phone-use/next` 응답 본문.
     *
     * `{"ok":true,"task":{"id":"pu_…","steps":[…]}}` — `task:null`은 할 일 없음
     * (오류가 아니다). 실패는 `{"ok":false,"code":…,"error":…}` 또는 4xx/5xx
     * (부르는 쪽이 상태 코드를 먼저 본다).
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
            val why = root.optString("error", "").trim().ifEmpty { root.optString("message", "").trim() }
            return Next(error = why.ifEmpty { "서버가 폰유즈 요청을 거절했습니다." })
        }
        val task = root.optJSONObject("task") ?: return Next()
        val id = task.optString("id", "").trim()
        if (id.isEmpty()) return Next(error = "폰유즈 작업에 id가 없습니다.")
        val arr = task.optJSONArray("steps")
        if (arr == null || arr.length() == 0) return Next(error = "폰유즈 작업에 단계가 없습니다.")
        val steps = (0 until arr.length()).map { i -> arr.optJSONObject(i) ?: JSONObject() }
        return Next(
            taskId = id,
            title = task.optString("title", "").trim(),
            steps = steps,
            expiresAtMs = epochMs(task.optString("expiresAt", ""))
        )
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

    // --------------------------------------------------- 실시간 Push (v5.1.0)

    /**
     * `/api/phone-use/ws` 가 보내는 한 줄을 뜻으로 옮긴 것.
     * - [TaskReady] — 대기 중인 작업이 생겼다 → 잠자기를 깨워 `/next` 를 바로 확인한다
     * - [ApprovalUpdated] — 주인이 승인/거부했다 → 승인 대기 루프를 깨운다
     * - [Ping] — 서버의 살아 있음 확인 → [WS_PONG] 으로 답한다
     */
    sealed class WsEvent {
        data class TaskReady(val taskId: String) : WsEvent()
        data class ApprovalUpdated(val taskId: String, val decision: String) : WsEvent()
        object Ping : WsEvent()
        object Unknown : WsEvent()
    }

    /** 서버 메시지 한 줄 파싱 — 모르는 모양이나 깨진 JSON 은 [WsEvent.Unknown]. */
    fun parseWsEvent(text: String): WsEvent {
        val raw = text.trim()
        if (raw.isEmpty()) return WsEvent.Unknown
        val o = try {
            JSONObject(raw)
        } catch (e: Exception) {
            return WsEvent.Unknown
        }
        return when (o.optString("type", "").trim().lowercase(Locale.US)) {
            "task_ready" -> WsEvent.TaskReady(o.optString("taskId", "").trim())
            "approval_updated" -> {
                val decision = o.optString("decision", "").trim().lowercase(Locale.US)
                if (decision == APPROVAL_APPROVED || decision == APPROVAL_DENIED) {
                    WsEvent.ApprovalUpdated(o.optString("taskId", "").trim(), decision)
                } else {
                    WsEvent.Unknown
                }
            }
            "ping" -> WsEvent.Ping
            else -> WsEvent.Unknown
        }
    }

    /** 서버의 `{"type":"ping"}` 에 대한 답. */
    const val WS_PONG = "{\"type\":\"pong\"}"

    /** 연결이 끊긴 뒤 다시 붙기까지의 기다림 — 2초 → 5초 → 15초 → 30초(그 뒤 고정). */
    fun wsBackoffMs(attempt: Int): Long = when {
        attempt <= 0 -> 2_000L
        attempt == 1 -> 5_000L
        attempt == 2 -> 15_000L
        else -> 30_000L
    }

    /** WS 가 붙어 있을 때 HTTP 안전 폴링 간격 — 알림을 놓쳐도 이 간격 안에 한 번은 확인한다. */
    const val WS_SAFETY_POLL_MS = 15_000L

    /** 일시정지·다른 작업 때 집어온 작업을 조용히 버리지 않고 `failed` 로 끝낼 때의 `error` (v5.1.0). */
    const val ERROR_PAUSED_BUSY = "paused_or_busy"

    /** 일시정지·다른 작업 중에 집어온 작업을 `failed`(`paused_or_busy`)로 바로 보고하는 본문. */
    fun pausedBusyBody(taskId: String, stepIndex: Int? = null): String = resultBody(
        taskId, STATUS_FAILED, stepIndex = stepIndex, ok = false,
        short = "일시정지·다른 작업 중이라 실행하지 않았습니다.",
        error = ERROR_PAUSED_BUSY
    )

    // --------------------------------------------------------------- 결과

    /**
     * `POST /api/phone-use/result`의 본문 — 서버 `phone-use.mjs`의 `result` 그대로.
     *
     * `{id, stepIndex?, status, ok?, tool?, short?, data?, error?, summary?, image?}`
     * - [taskId]: 작업 id(`pu_…`) — `next`의 `task.id`
     * - [status]: [STATUS_STEP] · [STATUS_AWAITING] · [STATUS_DONE] · [STATUS_FAILED] · [STATUS_DENIED]
     * - [stepIndex]: 0번부터. 끝 상태(`done`)에서는 **넣지 않는다** — 서버가 마지막
     *   단계 결과를 덮어쓰지 않게
     * - [tool]: 쓴 도구 이름(≤40자) · [short]: 한 줄 설명(≤200자)
     * - [data]: 도구가 돌려준 JSON. 32KB를 넘으면 싣지 않는다(413 방지)
     * - [error]: 실패·거절 이유(≤300자) · [summary]: `done`의 한 줄 요약(≤500자)
     * - [shot]: 화면 사진 → `image:{mime:"image/jpeg", b64, w, h}` (400KB 상한 안일 때만)
     */
    fun resultBody(
        taskId: String,
        status: String,
        stepIndex: Int? = null,
        ok: Boolean? = null,
        tool: String? = null,
        short: String? = null,
        data: String? = null,
        error: String? = null,
        summary: String? = null,
        shot: ScreenShot? = null
    ): String {
        val body = JSONObject()
            .put("id", taskId)
            .put("status", status)
        if (stepIndex != null && stepIndex >= 0) body.put("stepIndex", stepIndex)
        if (ok != null) body.put("ok", ok)
        if (!tool.isNullOrBlank()) body.put("tool", tool.trim().take(TOOL_LIMIT))
        if (!short.isNullOrBlank()) body.put("short", short.trim().take(SHORT_LIMIT))
        if (!error.isNullOrBlank()) body.put("error", error.trim().take(ERROR_LIMIT))
        if (!summary.isNullOrBlank()) body.put("summary", summary.trim().take(SUMMARY_LIMIT))
        if (!data.isNullOrBlank()) dataValue(data)?.let { body.put("data", it) }
        if (shot != null) imageOf(shot)?.let { body.put("image", it) }
        return body.toString()
    }

    /** `data`로 실을 수 있는 값 — JSON이면 객체·배열, 아니면 글자. 서버 상한(32KB)을 넘으면 null. */
    private fun dataValue(raw: String): Any? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val value: Any = when {
            text.startsWith("{") -> try {
                JSONObject(text)
            } catch (e: Exception) {
                return null
            }
            text.startsWith("[") -> try {
                JSONArray(text)
            } catch (e: Exception) {
                return null
            }
            else -> text
        }
        val size = if (value is String) {
            JSONObject.quote(value).toByteArray(Charsets.UTF_8).size
        } else {
            value.toString().toByteArray(Charsets.UTF_8).size
        }
        return if (size <= DATA_LIMIT_BYTES) value else null
    }

    /** `image`로 실을 수 있는 사진 — b64 길이·크기가 서버 상한 안일 때만. */
    private fun imageOf(shot: ScreenShot): JSONObject? {
        val b64 = shot.base64
        if (b64.isEmpty() || b64.length > IMAGE_B64_LIMIT) return null
        if (shot.width !in 1..10000 || shot.height !in 1..10000) return null
        return JSONObject()
            .put("mime", "image/jpeg")
            .put("b64", b64)
            .put("w", shot.width)
            .put("h", shot.height)
    }

    // --------------------------------------------------------------- 폴링

    /** 유휴(idle) 폴링 간격 — 작업이 없을 때. */
    const val POLL_IDLE_MS = 1_000L

    /** 연속 동작(burst) 폴링 간격 — 작업을 처리한 뒤 다음 동작을 0.1초 안에 확인한다. */
    const val POLL_BURST_MS = 100L

    /** 작업을 받았거나 처리한 뒤 0.1초 폴링을 유지하는 최소 시간. */
    const val POLL_BURST_WINDOW_MS = 15_000L

    /** 승인 대기 중 다시 묻는 간격(v5.0.18 — 0.2초). */
    const val APPROVAL_POLL_MS = 200L

    /** 429(rate limit)를 받았을 때 쉬는 시간. */
    const val RATE_LIMIT_BACKOFF_MS = 1_000L

    /**
     * `/next` 폴링 리듬(v5.0.18).
     *
     * - 처음에는 유휴([POLL_IDLE_MS] 1초).
     * - 작업을 받았거나 처리했을 때([onTask]) 그 시각부터 [POLL_BURST_WINDOW_MS](15초)
     *   동안 [POLL_BURST_MS](0.1초)마다 다음 동작을 확인한다. 작업이 또 오면 15초가 다시 채워진다.
     * - 창이 끝나면 [POLL_IDLE_MS](1초)로 돌아간다.
     */
    class PollPacer {
        private var burstUntilMs: Long = Long.MIN_VALUE

        /** 지금 폴링 간격 — 버스트 창 안이면 0.1초, 밖이면 1초. */
        fun delayMs(nowMs: Long): Long =
            if (nowMs < burstUntilMs) POLL_BURST_MS else POLL_IDLE_MS

        /** 작업을 받았거나 처리했다 — 지금부터 최소 15초는 0.1초 폴링. */
        fun onTask(nowMs: Long) {
            burstUntilMs = nowMs + POLL_BURST_WINDOW_MS
        }
    }

    // --------------------------------------------------------------- 표시

    /** 단계 동작 이름 → 화면·오버레이에 보일 짧은 우리말. */
    fun actionLabel(action: String): String = when (action.trim().lowercase(Locale.US)) {
        "screen_read" -> "화면 읽기"
        "type_text" -> "글자 입력"
        "tap_text" -> "누르기"
        "tap_xy" -> "좌표 누르기"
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
        val last: String,
        /** v5.1.0 — WebSocket 실시간 Push 가 붙어 있는가. */
        val wsConnected: Boolean = false
    )

    /**
     * 설정 화면의 「최근 폰유즈 상태」. 왜 도는지/왜 안 도는지가 한 줄로 보이게 한다 —
     * 스위치만 켜 두고 토큰이 비어 조용히 아무것도 안 하는 상태가 가장 나쁘다.
     * v5.1.0 — 도는 줄 앞에 `WS 연결됨` / `폴링 대기` 를 붙인다.
     */
    fun statusText(v: View): String {
        if (!v.on) return "꺼짐 · 스위치를 켜면 1초마다 금콩 채팅의 폰 조작 지시를 확인합니다."
        if (!v.hasToken) return "켜짐 · 폰유즈 토큰이 없습니다(서버의 PHONE_USE_TOKEN과 같은 값)."
        if (!v.accessOn) return "켜짐 · 접근성 서비스가 꺼져 있어 지시를 실행할 수 없습니다."
        if (v.paused) return "켜짐 · 일시정지 중입니다(▶를 누르면 다시 확인합니다)."
        val mode = if (v.wsConnected) "WS 연결됨" else "폴링 대기"
        if (v.last.isBlank()) return "켜짐 · $mode · 아직 확인 전입니다(1초 안에 확인합니다)."
        return "$mode · " + v.last
    }

    // ------------------------------------------------------------- 필드 읽기
    //
    // 서버 단계는 필드를 단계 객체 바로 아래에 둔다. `params`/`args` 안에 두는 꼴도
    // 같은 이름으로 읽어 준다.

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

    /** 정수만 받는다 — 소수(`10.5`)·문자가 섞인 값은 버림(`tap_xy` 좌표용). */
    private fun strictIntOf(step: JSONObject, name: String): Int? = when (val v = field(step, name)) {
        is Int -> v
        is Long -> if (v in Int.MIN_VALUE..Int.MAX_VALUE) v.toInt() else null
        is Number -> {
            val d = v.toDouble()
            if (d.isFinite() && d == Math.floor(d) && d >= Int.MIN_VALUE && d <= Int.MAX_VALUE) d.toInt() else null
        }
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

    /** ISO 8601 시각(`2026-12-27T08:40:00.000Z`) → epoch ms. 읽지 못하면 null. */
    private fun epochMs(iso: String): Long? = try {
        if (iso.isBlank()) null else Instant.parse(iso.trim()).toEpochMilli()
    } catch (e: Exception) {
        null
    }
}
