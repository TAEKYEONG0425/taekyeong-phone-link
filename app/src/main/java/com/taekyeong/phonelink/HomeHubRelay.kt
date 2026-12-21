package com.taekyeong.phonelink

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 홈허브 릴레이의 **순수한 부분** (v4.3.0).
 *
 * 홈허브(`Taekyeong_Homehub`)는 공식 API가 없는 앱(블루링크·홈브레인·이마주·노크타운)의
 * 명령을 큐에 넣고, 공기계 금콩이 가져가 실행한 뒤 결과를 돌려주는 구조다. 이 파일은
 * 그 왕복에서 안드로이드와 네트워크를 뺀 나머지 — 주소 다듬기, `GET /api/relay/pending`
 * 응답 파싱, 결과 본문 조립, 기기 상태 추정, 명령을 금콩의 말로 옮기는 일 — 만 모아
 * 기기 없이 `gradle test`로 검증한다([HomeHubRelayTest]).
 *
 * 계약은 홈허브 저장소의 `docs/API.md` 8절 B(전용 릴레이 API) 그대로다.
 *
 * - `GET {주소}/api/relay/pending` — 헤더 `X-Homehub-Key`(또는 `Authorization: Bearer`).
 *   응답 `{"ok":true,"commands":[{"id","route","target","action","params","createdAt"}]}`
 * - `POST {주소}/api/relay/result` — `{"id","ok","message","state"}`,
 *   `Content-Type: application/json`. 결과가 오면 홈허브 큐에서 그 명령이 빠진다.
 *
 * 보안: 주소만 다루고 키는 절대 이 파일(공개 저장소)에 들어오지 않는다. 키는
 * [Prefs.homehubRelayKey]로 폰에만 저장되고, 공개 인터넷 주소에는 https로만 보낸다
 * ([urlProblem]).
 */
object HomeHubRelay {

    /** 홈허브가 키를 받는 헤더 이름. 서버는 `Authorization: Bearer`도 받는다. */
    const val HEADER_KEY = "X-Homehub-Key"

    const val PATH_PENDING = "/api/relay/pending"
    const val PATH_RESULT = "/api/relay/result"

    /** 한 번에 가져가 실행할 명령 수. 30분짜리 큐가 몰려와도 한 번에 다 돌지 않게 한다. */
    const val MAX_PER_TICK = 5

    /** 결과 `message`는 홈허브가 500자로 자르므로, 그 안에서 보낸다. */
    const val MESSAGE_LIMIT = 300

    /** 명령 하나가 될 수 있는 최대 길이(모델에 넘기는 지시문). */
    private const val INSTRUCTION_LIMIT = 400

    /** 홈허브가 보낸 명령 하나. `params`는 늘 객체다(없으면 빈 객체). */
    data class Command(
        val id: String,
        val route: String,
        val target: String,
        val action: String,
        val params: JSONObject,
        val createdAt: String
    ) {
        /** `target`이 비고 `params.agent`로 온 경우까지 해석한 대상. */
        val resolvedTarget: String
            get() = target.trim().ifEmpty { params.optString("agent", "").trim() }

        /** 홈허브가 함께 보낸 말 — 에이전트에게 전할 문장. */
        val said: String
            get() {
                val text = params.optString("text", "").trim()
                return text.ifEmpty { params.optString("speech", "").trim() }
            }

        /**
         * 홈허브가 함께 보낸 앱 패키지 (v4.4.5).
         *
         * 홈허브는 앱 이름만 알고 있었기 때문에 릴레이가 "○○ 앱에서 …"라고 말한 뒤
         * 화면에서 그 앱을 찾아 헤매야 했다. `params.packageName`(예: `com.lgeha.nuts`)이
         * 오면 금콩이 그 앱을 바로 띄우고 시작한다. 이름은 `packageName`·`package_name`·
         * `pkg` 순으로 받는다(홈허브는 camelCase로 보낸다).
         */
        val packageName: String
            get() = params.optString("packageName", "")
                .ifEmpty { params.optString("package_name", "") }
                .ifEmpty { params.optString("pkg", "") }
                .trim()
    }

    /** `GET /api/relay/pending` 한 번의 결과. [error]가 있으면 나머지는 비어 있다. */
    data class Pending(val commands: List<Command> = emptyList(), val error: String? = null)

    // ----------------------------------------------------------- 안전 가드

    /**
     * 차량·도어락 제어를 거절할 때 돌려주는 한 줄. 홈허브 오피스 기록·몬치치 대사에
     * 그대로 실린다.
     */
    const val SENSITIVE_MESSAGE = "차량·도어락 제어는 안전 설정에서 제외됨"

    /**
     * 차량·도어락처럼 잘못 누르면 사람과 집이 직접 영향을 받는 대상·동작.
     *
     * 릴레이는 홈허브가 큐에 넣은 것을 그대로 실행하므로, 그 큐에 들어온 한 줄이
     * 곧 폰의 손이 된다. 문이 열리거나 시동이 걸리는 일은 화면을 보고 되돌릴 수
     * 없고, 주인이 그 자리에 없다. 그래서 4.3.0은 이 분류를 **기본으로 거절**하고,
     * 거절 사실을 `ok:false` + [SENSITIVE_MESSAGE]로 홈허브에 돌려준다 — 조용히
     * 무시하면 홈허브는 실행된 줄 알고 기기 타일을 바꾼다.
     *
     * 첫 테스트 대상은 거실 조명 같은 단순한 집 안 조작이다. [allowSensitive]는
     * 이 가드를 푸는 유일한 문인데, 4.3.0에는 이 값을 참으로 두는 설정 화면이 없다
     * (나중에 주인이 명시적으로 켜는 스위치를 붙일 자리).
     */
    fun refusal(command: Command, allowSensitive: Boolean = false): String? {
        if (allowSensitive) return null
        val target = command.resolvedTarget.lowercase(Locale.US).trim()
        val action = command.action.lowercase(Locale.US).trim()
        if (target in SENSITIVE_TARGETS) return SENSITIVE_MESSAGE
        if (target.contains("doorlock") || target.contains("door_lock") || target.contains("도어락")) {
            return SENSITIVE_MESSAGE
        }
        if (action in SENSITIVE_ACTIONS) return SENSITIVE_MESSAGE
        return null
    }

    private val SENSITIVE_TARGETS = setOf(
        "vehicle.primary", "bluelink", "블루링크", "vehicle", "car", "차량", "자동차",
        "doorlock", "door.lock", "frontdoor", "도어락", "현관문"
    )

    private val SENSITIVE_ACTIONS = setOf(
        "engine_start", "engine_stop", "engine_off", "climate_on", "climate_off",
        "lock", "unlock", "door_lock", "door_unlock", "open_door"
    )

    // --------------------------------------------------------------- 주소

    /**
     * 주인이 적은 주소를 요청에 쓸 모양으로 다듬는다.
     *
     * - 빈 값은 빈 값 그대로(설정이 없다는 뜻).
     * - `https://…`는 그대로, 끝의 `/`만 지운다(경로가 있으면 그 경로 아래로 붙인다).
     * - 스킴이 없으면: 로컬 주소(`192.168.0.7:8787`, `localhost:8787`)는 `http://`,
     *   그 밖은 `https://`를 붙인다. 집 안의 홈허브는 보통 http이고, 바깥 주소는
     *   https여야 하기 때문이다.
     */
    fun normalizeUrl(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return ""
        val withScheme = when {
            t.startsWith("https://", ignoreCase = true) -> t
            t.startsWith("http://", ignoreCase = true) -> t
            else -> (if (looksLocal(t)) "http://" else "https://") + t
        }
        return withScheme.trimEnd('/')
    }

    /** 스킴 없이 적힌 주소가 집·기기 안쪽을 가리키는가. */
    private fun looksLocal(raw: String): Boolean {
        val host = raw.substringBefore('/').substringBefore(':').substringBefore(']')
        return isLocalHost(host.trim().removePrefix("["))
    }

    /**
     * 주소의 문제 한 줄. 문제가 없으면 null.
     *
     * 공개 인터넷 주소를 `http://`로 적으면 릴레이 키가 평문으로 지나가므로 막는다.
     * 집 안(사설 IP·`.local`·localhost)은 주인의 네트워크 안이므로 http를 받는다.
     */
    fun urlProblem(base: String): String? {
        if (base.isBlank()) return "홈허브 주소가 비어 있습니다."
        val uri = try {
            URI(base)
        } catch (e: Exception) {
            return "홈허브 주소의 형식이 맞지 않습니다. 예: https://homehub.example"
        }
        val scheme = uri.scheme?.lowercase(Locale.US).orEmpty()
        val host = uri.host.orEmpty()
        if (scheme != "http" && scheme != "https") {
            return "https:// 또는 http:// 주소만 됩니다."
        }
        if (host.isBlank()) return "홈허브 주소에 호스트가 없습니다."
        if (scheme == "http" && !isLocalHost(host)) {
            return "공개 주소는 https로만 연결합니다(키가 평문으로 지나가지 않게)."
        }
        return null
    }

    /**
     * 집·기기 안쪽 주소인가 — localhost, 사설 IPv4(10/8·172.16/12·192.168/16·127/8·
     * 169.254/16), 사설 IPv6(::1·fc00::/7·fe80::/10), mDNS(`.local`)·`.lan`·`.home.arpa`.
     */
    fun isLocalHost(host: String): Boolean {
        val h = host.trim().lowercase(Locale.US).trimEnd('.')
        if (h.isEmpty()) return false
        if (h == "localhost" || h == "::1" || h == "0.0.0.0") return true
        if (h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home.arpa")) return true
        if (h.startsWith("fe80:") || h.startsWith("fc") || h.startsWith("fd")) return true
        if (h.startsWith("::ffff:")) return isLocalHost(h.removePrefix("::ffff:"))
        val parts = h.split('.')
        if (parts.size != 4) return false
        val n = parts.map { it.toIntOrNull() ?: return false }
        if (n.any { it < 0 || it > 255 }) return false
        return when {
            n[0] == 127 || n[0] == 10 -> true
            n[0] == 192 && n[1] == 168 -> true
            n[0] == 172 && n[1] in 16..31 -> true
            n[0] == 169 && n[1] == 254 -> true
            else -> false
        }
    }

    /** `GET /api/relay/pending`. [peek]이면 홈허브가 전달 표시를 남기지 않는다. */
    fun pendingUrl(base: String, peek: Boolean): String =
        base.trimEnd('/') + PATH_PENDING + if (peek) "?peek=1" else ""

    fun resultUrl(base: String): String = base.trimEnd('/') + PATH_RESULT

    // --------------------------------------------------------------- 헤더

    /**
     * 홈허브로 보내는 **인증 헤더** (v4.7.4).
     *
     * 릴레이 키는 홈허브의 `HOMEHUB_RELAY_KEY` 와 같은 값이고, 홈허브는
     * `X-Homehub-Key`(또는 `Authorization: Bearer`)를 본다. 요청을 만드는 곳이
     * 하나가 아니어서(폴링·결과·연결 확인) 헤더를 손으로 적으면 한 곳만 빠져도
     * 401 이 된다 — 여기서 한 번만 만든다.
     *
     * 키는 폰에만 있고 로그·결과 본문·오류 문구에 절대 넣지 않는다. 줄바꿈·제어
     * 문자는 지운다 — 다른 데서 잘못 붙여넣은 값이 헤더를 둘로 쪼개지 못하게.
     */
    fun headers(key: String): Map<String, String> {
        val safe = headerValue(key)
        if (safe.isEmpty()) return emptyMap()
        return mapOf(HEADER_KEY to safe)
    }

    /** 헤더에 넣을 수 있는 값으로 — 앞뒤 공백 제거, CR/LF·제어 문자 삭제, 길이 제한. */
    fun headerValue(raw: String): String =
        raw.filter { it.code in 0x21..0x7E }.trim().take(HEADER_LIMIT)

    /** 헤더 값 길이 한도(서버가 받는 키는 200자 남짓). */
    const val HEADER_LIMIT = 512

    // --------------------------------------------------------------- 파싱

    /**
     * `GET /api/relay/pending`의 응답 본문.
     *
     * 홈허브는 `{"ok":true,"commands":[…]}`로 답하고, 실패는 `{"ok":false,"message":…}`
     * 또는 4xx/5xx다. 이 함수는 200으로 온 본문만 본다(상태 코드는 부르는 쪽이 먼저
     * 확인한다). `commands` 배열이 그대로 온 경우도 받아 준다.
     */
    fun parsePending(body: String): Pending {
        val text = body.trim()
        if (text.isEmpty()) return Pending(error = "홈허브가 빈 응답을 보냈습니다.")
        val root: JSONObject = try {
            JSONObject(text)
        } catch (e: Exception) {
            if (text.startsWith("[")) {
                return try {
                    Pending(commands = parseCommandArray(JSONArray(text)))
                } catch (t: Exception) {
                    Pending(error = "홈허브 응답을 읽지 못했습니다(JSON 형식).")
                }
            }
            return Pending(error = "홈허브 응답을 읽지 못했습니다(JSON 형식).")
        }
        if (!root.optBoolean("ok", true)) {
            val why = root.optString("message", "").trim()
            return Pending(error = why.ifEmpty { "홈허브가 명령 조회를 거절했습니다." })
        }
        val arr = root.optJSONArray("commands") ?: return Pending(error = "응답에 commands가 없습니다.")
        return Pending(commands = parseCommandArray(arr))
    }

    private fun parseCommandArray(arr: JSONArray): List<Command> {
        val out = ArrayList<Command>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id", "").trim()
            if (id.isEmpty()) continue
            val params = o.optJSONObject("params") ?: JSONObject()
            out.add(
                Command(
                    id = id,
                    route = o.optString("route", "").trim(),
                    // 계약: 에이전트 호출은 `target` 대신 `agent`로 올 수 있다.
                    target = o.optString("target", "").trim()
                        .ifEmpty { o.optString("agent", "").trim() },
                    action = o.optString("action", "").trim(),
                    params = params,
                    createdAt = o.optString("createdAt", "")
                        .ifEmpty { o.optString("created_at", "") }
                )
            )
        }
        return out
    }

    // --------------------------------------------------------------- 결과

    /**
     * 이번 실행을 성공으로 보고해도 되는가 (v4.4.5).
     *
     * 홈허브는 `POST /api/relay/result`의 `ok`로 기기 타일을 고치고 오피스 기록에
     * 남긴다. 그런데 모델이 말로 마무리하면 언제나 성공으로 보고되던 탓에, 누름이
     * 실패했거나 명령이 중간에 멈춰도 홈허브에는 `ok:true`가 갔다 — 현장에서 확인된
     * 증상이다. 규칙은 이렇다.
     *
     * - 중단됐으면([stopped]) 실패. 이유는 부르는 쪽이 따로 붙인다.
     * - 말로만 답하는 턴([talkOnly])은 그 자체가 답이라 성공.
     * - 마지막 **동작**이 실패했으면([actionFailed]) 실패.
     * - 그 밖에는, 말이든 동작이든 무엇인가 남았을 때만([saidSomething]·[actionTook])
     *   성공 — 아무 말도 없이 조용히 끝난 턴은 성공이 아니다.
     */
    fun commandOk(
        talkOnly: Boolean,
        actionFailed: Boolean,
        saidSomething: Boolean,
        actionTook: Boolean,
        stopped: Boolean = false
    ): Boolean {
        if (stopped) return false
        if (talkOnly) return true
        if (actionFailed) return false
        return saidSomething || actionTook
    }

    /**
     * `POST /api/relay/result`의 본문. 홈허브는 `id`가 없으면 400, 큐에 없는 id면
     * 404로 답하므로 id는 그대로 옮긴다. `state`는 기기 타일을 바로 고치는 값이다.
     *
     * 실패(`ok:false`)에는 [HomeHubRelay.commandOk]가 정한 이유가 message로 함께
     * 간다 — "실패했는데 무엇이 실패했는지 모르는" 결과를 보내지 않는다.
     */
    fun resultBody(id: String, ok: Boolean, message: String, state: JSONObject?): String {
        val body = JSONObject()
            .put("id", id)
            .put("ok", ok)
            .put("message", message.trim().take(MESSAGE_LIMIT))
        if (state != null && state.length() > 0) body.put("state", state)
        return body.toString()
    }

    /**
     * 결과와 함께 보낼 기기 상태. 홈허브의 `applyVehicleState`·`applyAgentState`가
     * 이 값을 그대로 타일에 반영하므로, 실행이 성공했을 때만 부른다(부르는 쪽 책임).
     *
     * - `vehicle.primary`: `engine`·`locked`·`climate`·`temp`
     * - 에이전트(홈브레인·이마주·노크타운): `online`·`last`
     * - 그 밖: null(홈허브가 action으로 추정한다)
     */
    fun stateFor(command: Command, at: String): JSONObject? {
        val target = command.resolvedTarget.lowercase(Locale.US)
        if (target == "vehicle.primary" || target == "bluelink" || target == "블루링크") {
            return when (command.action.lowercase(Locale.US)) {
                "engine_start" -> JSONObject().put("engine", true)
                "engine_stop", "engine_off" -> JSONObject().put("engine", false)
                "lock" -> JSONObject().put("locked", true)
                "unlock" -> JSONObject().put("locked", false)
                "climate_on" -> JSONObject()
                    .put("climate", true)
                    .put("temp", paramsTemp(command) ?: 22)
                "climate_off" -> JSONObject().put("climate", false)
                else -> null
            }
        }
        if (target in AGENTS) {
            return JSONObject().put("online", true).put("last", at)
        }
        return null
    }

    private fun paramsTemp(command: Command): Int? {
        if (!command.params.has("temperature")) return null
        val v = command.params.optDouble("temperature", Double.NaN)
        if (v.isNaN()) return null
        return v.toInt()
    }

    private val AGENTS = setOf("homebrain", "imaju", "knocktown", "nocktown")

    // ------------------------------------------------------- 앱 패키지 (v4.4.5)

    /**
     * 홈허브 대상 이름 → 앱 패키지. 지금은 확인된 것만 적는다.
     *
     * 무신사·쿠팡 같은 쇼핑 앱이 아니라 **집 안 조작 대상**만 둔다. LG ThinQ는
     * 가전(TV·조명·난방)을 한 앱에서 다루므로 홈허브가 `thinq`·`lg_thinq`·
     * `thinq_relay` 어느 이름으로 보내도 같은 패키지를 연다.
     */
    private val APP_PACKAGES = mapOf(
        "thinq" to "com.lgeha.nuts",
        "lg_thinq" to "com.lgeha.nuts",
        "thinq_relay" to "com.lgeha.nuts",
        // v4.7.4: TV 를 가리키는 이름. 집 LAN 설정이 없는 폰에서는 이 패키지를 열어
        // 예전처럼 화면에서 처리하고, 설정이 있으면 LgTvControl 이 먼저 직접 처리한다.
        "tv" to "com.lgeha.nuts",
        "lg_tv" to "com.lgeha.nuts",
        "lgtv" to "com.lgeha.nuts",
        "living_tv" to "com.lgeha.nuts"
    )

    /**
     * 앱 패키지 → 사람이 읽는 앱 이름 (v4.4.6).
     *
     * 홈허브의 `lib/thinq-app.mjs`는 LG ThinQ 앱에만 있는 기기(TV·조명·난방·환기·
     * 가스밸브)를 **기기 id를 대상으로** 보낸다(`tv`·`light.living`·`heat.bedroom1`
     * ·`vent`·`gas` …). 그래서 [APP_NAMES]에 없는 대상이지만 `params.packageName`이
     * `com.lgeha.nuts`로 함께 온다. 이름 없이 패키지만 있으면 지시문이
     * `"com.lgeha.nuts 앱에서 …"`가 되어 AI가 읽는 문장이 패키지 이름으로 시작했다.
     * 여기서 이름을 붙여 `"LG ThinQ 앱에서 …"`로 만든다 — 패키지는 열 때 그대로 쓴다.
     */
    private val PACKAGE_NAMES = mapOf("com.lgeha.nuts" to "LG ThinQ")

    /** 앱을 여는 것만 시키는 동작 이름. 이때는 "앱에서 …해 줘"가 아니라 "앱을 열어 줘". */
    private val OPEN_ACTIONS = setOf("open_app", "launch_app")

    fun isOpenAction(action: String): Boolean =
        action.trim().lowercase(Locale.US) in OPEN_ACTIONS

    /**
     * 패키지 이름의 형식 검사. 문제가 없으면 null.
     *
     * 홈허브가 보낸 문자열이 그대로 `getLaunchIntentForPackage`로 들어가므로, 앱
     * 이름답지 않은 것(명령·공백·경로·너무 긴 값)은 여기서 막는다. 설치 여부는
     * 기기에서만 알 수 있으니 [AppLauncher]가 확인한다.
     */
    fun packageProblem(pkg: String): String? {
        val p = pkg.trim()
        if (p.isEmpty()) return "앱 패키지 이름이 비어 있습니다."
        if (p.length > 150) return "앱 패키지 이름이 너무 깁니다."
        if (!PACKAGE_PATTERN.matches(p)) {
            return "앱 패키지 이름의 형식이 맞지 않습니다. 예: com.lgeha.nuts"
        }
        return null
    }

    private val PACKAGE_PATTERN = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

    /**
     * 이 명령이 열어야 할 앱 패키지. 없으면 null.
     *
     * 1순위는 홈허브가 함께 보낸 [Command.packageName], 2순위는 대상 이름의
     * [APP_PACKAGES] 매핑이다. 형식이 틀린 값은 없는 것으로 본다(그때는 예전처럼
     * 앱 이름으로 말하고 화면에서 찾는다).
     */
    fun targetPackage(command: Command): String? {
        val direct = command.packageName
        if (direct.isNotEmpty() && packageProblem(direct) == null) return direct
        return APP_PACKAGES[command.resolvedTarget.lowercase(Locale.US).trim()]
    }

    // --------------------------------------------------------------- 지시문

    /**
     * 홈허브의 명령을 금콩의 말로 옮긴다 — 이 문장이 그대로 [AgentEngine]에 들어가
     * 접근성 제어·앱 실행 흐름(화면 읽기 → 누르기 → 확인)을 탄다.
     *
     * 홈허브에는 앱 패키지가 없다. 그래서 "○○ 앱에서 …"처럼 앱 이름으로 말하고,
     * 앱이 없거나 열리지 않으면 지금 화면에서 할 수 있는 만큼 하라고 덧붙인다 —
     * 명령이 조용히 사라지는 것보다, 못 했다는 결과가 홈허브로 돌아가는 편이 낫다.
     *
     * v4.4.5부터는 홈허브가 `params.packageName`(예: `com.lgeha.nuts`)을 함께 보낼 수
     * 있고, 알려진 대상(`thinq`·`lg_thinq`·`thinq_relay`)은 [APP_PACKAGES]로 패키지를
     * 안다. 그때는 문장에 패키지를 넣어 "앱이 안 떠 있으면 open_app으로 먼저 열어"라고
     * 말한다 — 지금 앞에 금콩 화면(홈허브 탭)이 있어도 릴레이가 막히지 않는 길이다.
     */
    fun instruction(command: Command): String {
        val target = command.resolvedTarget.lowercase(Locale.US)
        val said = command.said
        val app = APP_NAMES[target]
        val pkg = targetPackage(command)
        val label = app ?: pkg?.let { PACKAGE_NAMES[it] } ?: pkg
        val body: String = when {
            target == "vehicle.primary" || target == "bluelink" || target == "블루링크" ->
                vehicleInstruction(command)
            target in AGENTS -> agentInstruction(app ?: "홈허브 에이전트", command.action, said)
            label != null && isOpenAction(command.action) -> openInstruction(label, pkg)
            label != null -> appSay(label, command.action, said, pkg)
            else -> {
                val what = said.ifEmpty {
                    listOf(command.action, target).filter { it.isNotBlank() }.joinToString(" ")
                }
                if (what.isEmpty()) "홈허브가 보낸 명령을 지금 화면에서 찾아 실행해 줘."
                else "지금 폰에서 「$what」을 실행해 줘. 그런 앱이 없으면 지금 화면에서 찾아서 해 줘."
            }
        }
        return body.take(INSTRUCTION_LIMIT)
    }

    private fun vehicleInstruction(command: Command): String {
        val action = command.action.lowercase(Locale.US)
        val what = when (action) {
            "engine_start" -> "차 시동을 걸어 줘"
            "engine_stop", "engine_off" -> "차 시동을 꺼 줘"
            "lock" -> "차 문을 잠가 줘"
            "unlock" -> "차 문을 열어 줘"
            "climate_on" -> {
                val temp = paramsTemp(command)
                if (temp != null) "차 공조를 켜 줘(온도 ${temp}도)" else "차 공조를 켜 줘"
            }
            "climate_off" -> "차 공조를 꺼 줘"
            else -> command.said.ifEmpty { "차에서 $action 을(를) 해 줘" }
        }
        return "블루링크 앱에서 $what. 앱이 없거나 열리지 않으면 지금 화면에서 할 수 있는 만큼 하고 결과를 알려 줘."
    }

    private fun agentInstruction(app: String, action: String, said: String): String {
        val act = action.lowercase(Locale.US)
        val ask = when (act) {
            "call" -> if (said.isEmpty()) "불러 줘" else "불러서 「$said」라고 전해 줘"
            "status" -> "지금 상태를 알려 줘"
            "" -> if (said.isEmpty()) "열어 줘" else "열어서 「$said」라고 전해 줘"
            else -> if (said.isEmpty()) "$act 해 줘" else "「$said」를 부탁해"
        }
        return "$app 앱을 열어서 $ask. 앱이 없으면 지금 화면에서 찾아서 해 줘."
    }

    private fun appSay(app: String, action: String, said: String, pkg: String?): String {
        val act = action.lowercase(Locale.US)
        val what = if (said.isNotEmpty()) {
            "「$said」"
        } else when (act) {
            "call" -> "불러 줘"
            "status" -> "지금 상태를 알려 줘"
            "" -> "열어 줘"
            else -> "$act 해 줘"
        }
        val head = "$app 앱에서 $what."
        // 패키지를 알면 open_app으로 바로 띄우게 한다 — 지금 금콩 화면(홈허브 탭)이
        // 앞에 있어도 릴레이가 막히지 않는 길이 이것이다.
        return if (pkg != null) {
            "$head 앱이 안 떠 있으면 open_app으로 패키지 $pkg 를 먼저 열어(지금 금콩 화면이 앞에 있어도 돼). " +
                "앱이 없으면 지금 화면에서 찾아서 해 줘."
        } else {
            "$head 앱이 없으면 지금 화면에서 찾아서 해 줘."
        }
    }

    /** 앱을 여는 것만 시키는 명령(`open_app`/`launch_app`). */
    private fun openInstruction(label: String, pkg: String?): String = when {
        pkg != null && label != pkg ->
            "$label 앱을 open_app으로 열어 줘(패키지 $pkg). 열리면 무엇이 보이는지 한 줄로 알려 줘."
        pkg != null ->
            "패키지 $pkg 앱을 open_app으로 열어 줘. 열리면 무엇이 보이는지 한 줄로 알려 줘."
        else -> "$label 앱을 열어 줘. 앱이 없으면 지금 화면에서 찾아서 해 줘."
    }

    private val APP_NAMES = mapOf(
        "vehicle.primary" to "블루링크",
        "bluelink" to "블루링크",
        "블루링크" to "블루링크",
        "homebrain" to "홈브레인",
        "imaju" to "이마주",
        "knocktown" to "노크타운",
        "nocktown" to "노크타운",
        // LG ThinQ (가전: TV·조명·난방). 홈허브는 이 셋 중 아무 이름으로 보낸다.
        "thinq" to "LG ThinQ",
        "lg_thinq" to "LG ThinQ",
        "thinq_relay" to "LG ThinQ",
        // v4.7.4: TV 이름도 같은 앱을 연다(LAN 설정이 없을 때의 길).
        "tv" to "LG ThinQ",
        "lg_tv" to "LG ThinQ",
        "lgtv" to "LG ThinQ",
        "living_tv" to "LG ThinQ"
    )

    // --------------------------------------------------------- 처리한 명령 기억

    /**
     * 이미 처리한 명령 id와 그 결과 (v4.3.0).
     *
     * 홈허브는 결과가 도착하기 전까지 같은 명령을 `GET /api/relay/pending`에 다시
     * 실어 보낸다(전달 표시를 하고 2분 동안). 결과 POST가 늦거나 실패하면 그 사이
     * 다음 확인이 같은 명령을 또 가져오고, 그대로 실행하면 거실 불이 두 번 켜지거나
     * 신청이 두 번 나간다.
     *
     * 그래서 실행한 id는 결과와 함께 여기에 남긴다. 같은 id가 다시 오면 **다시
     * 실행하지 않고**, 기억한 결과만 그대로 다시 보고한다 — 홈허브 큐에서도 그때
     * 빠지고, 실제 동작은 한 번만 일어난다.
     *
     * 메모리에만 둔다(최근 [limit]건). 앱이 다시 뜨면 홈허브가 큐에서 만료시키므로
     * (기본 30분), 재시작을 걸친 중복은 실행되지 않는다.
     */
    class Recent(limit: Int = 50) {
        /** 한 번 처리한 명령의 결과. */
        data class Done(val ok: Boolean, val message: String)

        private val cap = limit.coerceAtLeast(1)
        private val map = LinkedHashMap<String, Done>()

        /** 처리한 적이 있으면 그때의 결과, 처음 보는 id면 null. */
        fun get(id: String): Done? = map[id]

        fun contains(id: String): Boolean = map.containsKey(id.trim())

        /** 결과를 남긴다. 가장 오래된 것부터 버려 [cap]건을 넘지 않는다. */
        fun remember(id: String, ok: Boolean, message: String) {
            val key = id.trim()
            if (key.isEmpty()) return
            map.remove(key)
            map[key] = Done(ok, message)
            while (map.size > cap) {
                val oldest = map.keys.firstOrNull() ?: break
                map.remove(oldest)
            }
        }

        fun size(): Int = map.size
    }

    /** 앱 전체가 함께 쓰는 "처리한 명령" 기억. [HomeHubRelayClient]만 쓴다. */
    val recent: Recent = Recent()

    // --------------------------------------------------------------- 표시

    /** 설정 화면에 보여 줄 상태 한 줄의 입력. */
    data class View(
        val on: Boolean,
        val url: String,
        val hasKey: Boolean,
        val accessOn: Boolean,
        val paused: Boolean,
        /** 지난 확인 결과(예: "● 연결됨 · 대기 0건 · 14:03"). 비어 있으면 아직 확인 전. */
        val last: String
    )

    /**
     * 설정 화면의 「최근 릴레이 상태」. 왜 도는지/왜 안 도는지가 한 줄로 보이게 한다 —
     * 스위치만 켜 두고 주소나 키가 비어 조용히 아무것도 안 하는 상태가 가장 나쁘다.
     */
    fun statusText(v: View): String {
        if (!v.on) return "꺼짐 · 스위치를 켜면 3~5초마다 홈허브를 확인합니다."
        if (v.url.isBlank()) return "켜짐 · 홈허브 주소가 비어 있습니다."
        urlProblem(v.url)?.let { return "켜짐 · $it" }
        if (!v.hasKey) return "켜짐 · 릴레이 키가 없습니다(홈허브의 HOMEHUB_RELAY_KEY와 같은 키)."
        if (!v.accessOn) return "켜짐 · 접근성 서비스가 꺼져 있어 명령을 실행할 수 없습니다."
        if (v.paused) return "켜짐 · 일시정지 중입니다(▶를 누르면 다시 확인합니다)."
        if (v.last.isBlank()) return "켜짐 · 아직 확인 전입니다(3~5초 안에 확인합니다)."
        return v.last
    }

    /** `HH:mm` — 상태 줄에 붙일 확인 시각. */
    fun clock(atMillis: Long): String =
        SimpleDateFormat("HH:mm", Locale.KOREA).format(Date(atMillis))

    /** 결과 `state.last`에 넣을 ISO 시각. */
    fun iso(atMillis: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            .format(Date(atMillis))
}
