package com.taekyeong.phonelink

import org.json.JSONObject
import java.util.Locale

/**
 * LG TV 를 **집 안 네트워크에서 직접** 다루는 부분 (v4.7.4) — 순수한 계산만.
 *
 * 지금까지 TV 명령은 홈허브 → 릴레이 → `LG ThinQ` 앱을 접근성으로 눌러 처리했다.
 * 그 길은 TV 가 꺼져 있으면 시작조차 못 하고, 볼륨 한 칸에 화면 읽기·누르기 몇
 * 단계가 들었다. v4.7.4는 집 LAN 에 있는 공기계 금콩이 두 가지를 직접 한다.
 *
 * - **WOL(Wake-on-LAN)** — UDP 매직 패킷으로 TV 전원을 켠다. TV 는 꺼져 있어도
 *   랜카드가 대기하므로(설정의 「WOL/모바일 TV 켜기」) 이 길만이 켜는 방법이다.
 * - **webOS SSAP** — `ws://TV_IP:3000` 에 붙어 `ssap://…` 요청으로 끄기·볼륨·
 *   음소거·앱 실행을 한다. 처음 한 번은 TV 화면에 뜨는 연결 요청을 주인이 허용해야
 *   하고, 그때 TV 가 준 `client-key` 를 폰에 저장해 두면 다음부터는 묻지 않는다.
 *
 * 이 파일에는 안드로이드도 소켓도 없다 — 만드는 패킷·보내는 글·읽은 답·그 답을
 * 금콩의 말로 옮기는 일만 있다. 실제 소켓은 [LgTvDevices] 가, 설정·실행은
 * [LgTvControl] 이 맡고, 여기의 규칙은 기기 없이 `gradle test` 로 검증한다
 * ([LgTvLanTest]).
 *
 * 안전: TV 주소는 **집 안 주소만** 받는다([HomeHubRelay.isLocalHost]). 공개 주소로
 * 매직 패킷을 쏘면 집 밖에서 아무 TV나 깨울 수 있고, SSAP 는 인증이 약해 그대로
 * 두면 위험하다. 그래서 [plan] 이 공개 주소를 [Plan.Unavailable] 로 돌려준다.
 */
object LgTvLan {

    /** webOS SSAP 의 WebSocket 포트. (일부 신형 TV 는 3001 wss — 이 빌드는 3000 만) */
    const val SSAP_PORT = 3000

    /** WOL 매직 패킷 포트. 7·9 를 모두 쓰는 공유기가 있어 9 로 보낸다. */
    const val WOL_PORT = 9

    /** TV 에 붙는 시간 한도. */
    const val CONNECT_TIMEOUT_MS = 4_000

    /** 처음 페어링에서 주인이 TV 화면의 「허용」을 누를 때까지 기다리는 시간. */
    const val PAIR_TIMEOUT_MS = 40_000

    /** 요청 하나의 답을 기다리는 시간. */
    const val REPLY_TIMEOUT_MS = 6_000

    /** 등록(register) 메시지의 id. */
    const val REGISTER_ID = "register_0"

    /** 폰에 저장해 두는 설정. [clientKey] 는 TV 가 준 페어링 키. */
    data class Settings(
        val host: String = "",
        val mac: String = "",
        val clientKey: String = ""
    )

    /** 접속 지점 — `192.168.0.20` 처럼 적어도 포트는 [SSAP_PORT] 로 채운다. */
    data class Endpoint(val host: String, val port: Int = SSAP_PORT)

    /**
     * 홈허브 명령 하나를 어떻게 처리할지.
     *
     * - [Wake] — 매직 패킷을 보낸다(전원 켜기).
     * - [Remote] — SSAP 요청 하나를 보낸다. [clientKey] 가 비어 있으면 처음 페어링.
     * - [Unavailable] — LAN 으로는 할 수 없다. 이유를 그대로 홈허브에 돌려준다.
     * - [NotLan] — TV 명령이 아니다. 기존 길(앱 누르기)로 넘긴다.
     */
    sealed class Plan {
        data class Wake(val mac: String, val hosts: List<String>, val port: Int = WOL_PORT) : Plan()

        data class Remote(
            val endpoint: Endpoint,
            val uri: String,
            val payload: JSONObject,
            val clientKey: String
        ) : Plan()

        data class Unavailable(val message: String) : Plan()

        object NotLan : Plan()
    }

    /** 동작 이름 → 무엇을 할지. */
    sealed class Call {
        object Wake : Call()

        data class Ssap(val uri: String, val payload: JSONObject) : Call()
    }

    // ------------------------------------------------------------- 명령 해석

    /** 대상 이름이 TV 를 가리키는가. 홈허브는 여러 이름으로 보낸다. */
    private val TV_TARGETS = setOf(
        "tv", "lg_tv", "lgtv", "lg-tv", "webos", "lg_webos",
        "living_tv", "tv.living", "living_room_tv", "tv_living", "tv_living_room",
        "거실티비", "티비", "텔레비전", "거실tv"
    )

    /** ThinQ 앱으로 넘기던 이름. LAN 으로 할 수 있는 동작이면 여기서도 먼저 해 본다. */
    private val THINQ_TARGETS = setOf("thinq", "lg_thinq", "thinq_relay", "lgthinq")

    fun isTvTarget(target: String): Boolean =
        target.trim().lowercase(Locale.US) in TV_TARGETS

    /** 상태만 물어보는 동작 — TV 를 직접 가리켰을 때만 LAN 으로 답한다. */
    private val STATUS_ACTIONS = setOf("status", "get_volume", "volume_status")

    /**
     * 동작 이름 하나를 [Call] 로. 모르는 동작은 null.
     *
     * 홈허브는 같은 뜻을 여러 이름으로 보낸다(사람마다 다르게 적어 두었다) — 전원은
     * `wol`·`power_on`·`turn_on`, 볼륨은 `volume_up`·`vol_up` 처럼. 여기서 한 번에
     * 받아 두면 홈허브 쪽을 고치지 않아도 된다.
     */
    fun callFor(action: String, params: JSONObject = JSONObject()): Call? =
        when (action.trim().lowercase(Locale.US)) {
            "wol", "wake", "wake_up", "power_on", "turn_on", "tv_on", "on" -> Call.Wake
            "power_off", "turn_off", "tv_off", "off", "screen_off" ->
                Call.Ssap("ssap://system/turnOff", JSONObject())
            "volume_up", "vol_up", "volumeup" ->
                Call.Ssap("ssap://audio/volumeUp", JSONObject())
            "volume_down", "vol_down", "volumedown" ->
                Call.Ssap("ssap://audio/volumeDown", JSONObject())
            "set_volume", "volume_set", "volume" -> volume(params)
            "mute", "mute_on", "set_mute" -> mute(true)
            "unmute", "mute_off" -> mute(false)
            "launch_app", "open_app", "app", "run_app" -> launch(params)
            "get_volume", "status", "volume_status" ->
                Call.Ssap("ssap://audio/getVolume", JSONObject())
            else -> null
        }

    private fun volume(params: JSONObject): Call.Ssap? {
        val raw = when {
            params.has("volume") -> params.opt("volume")
            params.has("level") -> params.opt("level")
            params.has("value") -> params.opt("value")
            else -> null
        }
        val level = when (raw) {
            is Number -> raw.toInt()
            is String -> raw.trim().toIntOrNull()
            else -> null
        } ?: return null
        val fixed = level.coerceIn(0, 100)
        return Call.Ssap("ssap://audio/setVolume", JSONObject().put("volume", fixed))
    }

    private fun mute(on: Boolean): Call.Ssap =
        Call.Ssap("ssap://audio/setMute", JSONObject().put("mute", on))

    /** 앱 실행 — 홈허브는 `params.app`·`appId`·`id` 중 아무 이름으로나 보낸다. */
    private fun launch(params: JSONObject): Call.Ssap? {
        val id = listOf("app", "appId", "app_id", "id", "applicationId", "contentId")
            .map { params.optString(it, "").trim() }
            .firstOrNull { it.isNotEmpty() }
            ?: return null
        return Call.Ssap("ssap://system.launcher/launch", JSONObject().put("id", id))
    }

    /** 홈허브가 함께 보낸 값 중 첫 번째 비어 있지 않은 것. */
    private fun fromParams(params: JSONObject, vararg names: String): String {
        for (name in names) {
            val v = params.optString(name, "").trim()
            if (v.isNotEmpty()) return v
        }
        return ""
    }

    /**
     * 명령 하나 → [Plan].
     *
     * 주소·MAC·페어링 키는 명령이 함께 보낸 값이 먼저고, 없으면 폰에 저장된 설정이다
     * — 홈허브가 TV 주소를 알고 있으면 금콩 설정을 고치지 않아도 되고, 홈허브가
     * 모르면 한 번 저장해 둔 값으로 계속 쓴다.
     */
    fun plan(command: HomeHubRelay.Command, settings: Settings = Settings()): Plan {
        val target = command.resolvedTarget.trim().lowercase(Locale.US)
        val tvLike = target in TV_TARGETS
        val thinqLike = target in THINQ_TARGETS
        if (!tvLike && !thinqLike) return Plan.NotLan

        val call = callFor(command.action, command.params) ?: return if (tvLike) {
            // TV 를 가리키는데 LAN 으로 할 수 없는 동작 — 기존 길로 넘기면 ThinQ 앱에서
            // 화면을 뒤지게 된다. 무엇이 안 되는지 한 줄로 돌려주는 편이 낫다.
            Plan.Unavailable("TV에서 할 수 없는 동작이에요: ${command.action.ifBlank { "(동작 없음)" }}")
        } else {
            Plan.NotLan
        }

        // 상태 조회는 TV 를 직접 가리쳤을 때만 LAN 으로 한다. ThinQ 라는 이름으로 온
        // "status" 는 ThinQ 앱이 답하던 일이라 그대로 넘긴다(동작이 달라지지 않게).
        if (!tvLike && command.action.trim().lowercase(Locale.US) in STATUS_ACTIONS) {
            return Plan.NotLan
        }

        val params = command.params
        val hostRaw = fromParams(params, "host", "ip", "tvIp", "tv_ip", "address")
            .ifEmpty { settings.host }
        val macRaw = fromParams(params, "mac", "macAddress", "mac_address", "tvMac", "tv_mac")
            .ifEmpty { settings.mac }
        val key = fromParams(params, "clientKey", "client_key", "pairingKey", "pairing_key")
            .ifEmpty { settings.clientKey }

        return when (call) {
            is Call.Wake -> {
                val mac = normalizeMac(macRaw)
                    ?: return Plan.Unavailable(
                        "TV를 켜려면 MAC 주소가 필요해요. 설정의 LG TV 칸에 적어 주세요(예: AA:BB:CC:DD:EE:FF)."
                    )
                val endpoint = endpoint(hostRaw)
                if (endpoint == null && hostRaw.isNotBlank()) {
                    return Plan.Unavailable("TV 주소의 형식이 맞지 않습니다: $hostRaw")
                }
                val host = endpoint?.host.orEmpty()
                if (host.isNotEmpty() && !HomeHubRelay.isLocalHost(host)) {
                    return Plan.Unavailable("TV 주소는 집 안 주소만 됩니다: $host")
                }
                // 주소를 모르면 브로드캐스트로만 쏜다 — 같은 LAN 의 TV 가 받는다.
                Plan.Wake(mac, wakeHosts(host), WOL_PORT)
            }

            is Call.Ssap -> {
                val endpoint = endpoint(hostRaw)
                if (endpoint == null) {
                    return if (tvLike) {
                        Plan.Unavailable(
                            "TV 주소를 먼저 알려 주세요. 설정의 LG TV 칸에 TV의 IP(예: 192.168.0.20)를 적어 주세요."
                        )
                    } else {
                        // ThinQ 이름으로 온 명령 — 주소가 없으면 예전처럼 앱에서 처리한다.
                        Plan.NotLan
                    }
                }
                if (!HomeHubRelay.isLocalHost(endpoint.host)) {
                    return Plan.Unavailable("TV 주소는 집 안 주소만 됩니다: ${endpoint.host}")
                }
                Plan.Remote(endpoint, call.uri, call.payload, key)
            }
        }
    }

    // ------------------------------------------------------------- 주소·MAC

    /**
     * 적힌 주소를 [Endpoint] 로. `192.168.0.20`, `192.168.0.20:3000`, `ws://…`,
     * `http://…/` 을 모두 받는다. 호스트가 없거나 집 밖 형식이면 null.
     */
    fun endpoint(raw: String): Endpoint? {
        var t = raw.trim()
        if (t.isEmpty()) return null
        t = t.removePrefix("wss://").removePrefix("ws://")
            .removePrefix("https://").removePrefix("http://")
        t = t.substringBefore('/').substringBefore('?')
        if (t.isEmpty()) return null
        var host = t
        var port = SSAP_PORT
        val colon = t.lastIndexOf(':')
        // IPv6 대괄호 주소는 이 빌드에서 다루지 않는다(집 LAN 의 TV 는 IPv4).
        if (colon > 0 && t.count { it == ':' } == 1) {
            host = t.substring(0, colon)
            port = t.substring(colon + 1).toIntOrNull() ?: return null
            if (port !in 1..65535) return null
        }
        host = host.trim()
        if (host.isEmpty() || host.any { it.isWhitespace() }) return null
        return Endpoint(host, port)
    }

    /**
     * 설정 칸에 적힌 TV 주소·MAC 이 쓸 만한가 — 문제가 없으면 null.
     *
     * 빈 값은 문제가 아니다(그 기능만 꺼진다). 주소가 있으면 **집 안 주소**여야
     * 하고, MAC 이 있으면 6바이트 꼴이어야 한다. 저장 전에 이 한 줄로 막는다.
     */
    fun settingsProblem(host: String, mac: String): String? {
        val h = host.trim()
        if (h.isNotEmpty()) {
            val endpoint = endpoint(h) ?: return "TV 주소의 형식이 맞지 않습니다. 예: 192.168.0.20"
            if (!HomeHubRelay.isLocalHost(endpoint.host)) {
                return "TV 주소는 집 안 주소만 됩니다: ${endpoint.host}"
            }
        }
        val m = mac.trim()
        if (m.isNotEmpty() && normalizeMac(m) == null) {
            return "TV MAC 주소의 형식이 맞지 않습니다. 예: AA:BB:CC:DD:EE:FF"
        }
        return null
    }

    /** 매직 패킷을 보낼 곳 — TV 주소, 그 서브넷 브로드캐스트, 전체 브로드캐스트. */
    fun wakeHosts(host: String): List<String> {
        val out = LinkedHashSet<String>()
        val h = host.trim()
        if (h.isEmpty()) {
            out.add("255.255.255.255")
            return out.toList()
        }
        out.add(h)
        subnetBroadcast(h)?.let { out.add(it) }
        out.add("255.255.255.255")
        return out.toList()
    }

    /** IPv4 의 /24 브로드캐스트(`192.168.0.7` → `192.168.0.255`). IPv4 가 아니면 null. */
    fun subnetBroadcast(ip: String): String? {
        val parts = ip.trim().split('.')
        if (parts.size != 4) return null
        val n = parts.map { it.toIntOrNull() ?: return null }
        if (n.any { it < 0 || it > 255 }) return null
        return "${n[0]}.${n[1]}.${n[2]}.255"
    }

    /**
     * MAC 주소를 `AA:BB:CC:DD:EE:FF` 로. `aa-bb-…`, `aabbccddeeff`, 공백·점 섞인
     * 것도 받는다. 6바이트가 아니면 null.
     */
    fun normalizeMac(raw: String): String? {
        val bytes = macBytes(raw) ?: return null
        return bytes.joinToString(":") { String.format(Locale.US, "%02X", it.toInt() and 0xFF) }
    }

    /** MAC 주소 6바이트. */
    fun macBytes(raw: String): ByteArray? {
        val hex = raw.trim().filter { it.isLetterOrDigit() }
        if (hex.length != 12 || hex.any { it.digitToIntOrNull(16) == null }) return null
        return ByteArray(6) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    /** 6×0xFF + MAC 16번 = 102바이트. */
    fun magicPacket(rawMac: String): ByteArray? {
        val mac = macBytes(rawMac) ?: return null
        val packet = ByteArray(6 + 16 * 6)
        for (i in 0 until 6) packet[i] = 0xFF.toByte()
        for (i in 0 until 16) {
            System.arraycopy(mac, 0, packet, 6 + i * 6, 6)
        }
        return packet
    }

    // ------------------------------------------------------------- SSAP 글

    /** 처음/다시 붙을 때 보내는 등록 메시지. [clientKey] 가 있으면 TV 가 묻지 않는다. */
    fun registerMessage(clientKey: String = ""): String {
        val payload = JSONObject()
            .put("forcePairing", false)
            .put("pairingType", "PROMPT")
            .put("manifest", manifest())
        if (clientKey.isNotBlank()) payload.put("clientKey", clientKey.trim())
        return JSONObject()
            .put("type", "register")
            .put("id", REGISTER_ID)
            .put("payload", payload)
            .toString()
    }

    /** lgtv2·aiopylgtv 가 쓰는 것과 같은 권한 목록 — TV 가 이 목록으로 허용 창을 띄운다. */
    private fun manifest(): JSONObject {
        val permissions = listOf(
            "CONTROL_AUDIO", "CONTROL_DISPLAY", "CONTROL_INPUT_JOYSTICK",
            "CONTROL_INPUT_MEDIA_PLAYBACK", "CONTROL_INPUT_TV", "CONTROL_POWER",
            "READ_APP_STATUS", "READ_CURRENT_CHANNEL", "READ_INPUT_DEVICE_LIST",
            "READ_INSTALLED_APPS", "READ_NETWORK_STATE", "READ_RUNNING_APPS",
            "READ_TV_CHANNEL_LIST", "WRITE_NOTIFICATION_TOAST",
            "CONTROL_INPUT_TEXT", "CONTROL_MOUSE_AND_KEYBOARD"
        )
        return JSONObject()
            .put("manifestVersion", 1)
            .put("appVersion", "1.0")
            .put("signed", JSONObject().put("appId", "com.taekyeong.phonelink").put("vendorId", ""))
            .put("permissions", org.json.JSONArray(permissions))
    }

    /** 요청 하나. 답은 같은 `id` 로 온다. */
    fun requestMessage(id: String, uri: String, payload: JSONObject = JSONObject()): String =
        JSONObject()
            .put("type", "request")
            .put("id", id)
            .put("uri", uri)
            .put("payload", payload)
            .toString()

    /** TV 가 등록을 받아들였으면 그 `client-key`. 아니면 null. */
    fun registeredKey(body: String?): String? {
        val root = parse(body) ?: return null
        if (root.optString("type", "") != "registered") return null
        val payload = root.optJSONObject("payload") ?: return null
        val key = payload.optString("client-key", "")
            .ifEmpty { payload.optString("clientKey", "") }
            .trim()
        return key.ifEmpty { null }
    }

    /** TV 가 보낸 오류 한 줄(`{"type":"error","error":"401 insufficient permissions"}`). */
    fun errorText(body: String?): String? {
        val root = parse(body) ?: return null
        if (root.optString("type", "") != "error") return null
        return root.optString("error", "").trim().ifEmpty { "알 수 없는 오류" }
    }

    /** 요청 하나의 답. */
    data class Reply(val id: String, val ok: Boolean, val message: String, val payload: JSONObject?)

    /** [body] 가 [id] 요청의 응답이면 [Reply], 아니면 null(등록 알림·다른 답). */
    fun reply(body: String?, id: String): Reply? {
        val root = parse(body) ?: return null
        if (root.optString("type", "") != "response") return null
        if (root.optString("id", "") != id) return null
        val payload = root.optJSONObject("payload")
        val ok = payload?.optBoolean("returnValue", true) ?: true
        val why = payload?.optString("errorText", "").orEmpty().trim()
            .ifEmpty { payload?.optString("error", "").orEmpty().trim() }
        return Reply(id, ok, why, payload)
    }

    private fun parse(body: String?): JSONObject? {
        val text = body?.trim().orEmpty()
        if (text.isEmpty() || !text.startsWith("{")) return null
        return try {
            JSONObject(text)
        } catch (e: Exception) {
            null
        }
    }

    // ------------------------------------------------------------- 결과 말

    /** 성공한 요청 하나를 금콩의 말로 — 홈허브 기록·오피스 대화에 그대로 실린다. */
    fun successText(uri: String, payload: JSONObject?, reply: JSONObject? = null): String =
        when (uri) {
            "ssap://system/turnOff" -> "LG TV를 껐어요."
            "ssap://audio/volumeUp" -> "LG TV 볼륨을 올렸어요${volumeNote(reply)}."
            "ssap://audio/volumeDown" -> "LG TV 볼륨을 내렸어요${volumeNote(reply)}."
            "ssap://audio/setVolume" ->
                "LG TV 볼륨을 ${payload?.optInt("volume", -1)?.takeIf { it >= 0 } ?: "요청한 값"}으로 맞췄어요."
            "ssap://audio/setMute" ->
                if (payload?.optBoolean("mute", true) == true) "LG TV를 음소거했어요." else "LG TV 음소거를 풀었어요."
            "ssap://audio/getVolume" -> {
                val volume = reply?.optInt("volume", -1) ?: -1
                val muted = reply?.optBoolean("mute", false) == true
                if (volume >= 0) {
                    "LG TV 볼륨은 $volume${if (muted) " · 음소거 중" else ""}이에요."
                } else {
                    "LG TV 상태를 확인했어요."
                }
            }
            "ssap://system.launcher/launch" ->
                "LG TV에서 앱을 열었어요(${payload?.optString("id", "").orEmpty()})."
            else -> "LG TV에 요청을 보냈어요."
        }

    private fun volumeNote(reply: JSONObject?): String {
        val volume = reply?.optInt("volume", -1) ?: -1
        return if (volume >= 0) "(지금 $volume)" else ""
    }

    /** 매직 패킷을 보낸 뒤의 말. */
    fun wakeText(mac: String): String = "LG TV에 전원 켜기 신호(WOL)를 보냈어요 — $mac."

    // ------------------------------------------------------------- 세션

    /** UDP 한 번. 실제 소켓은 [LgTvDevices] 가 넣는다(시험에서는 가짜). */
    interface DatagramSink {
        fun send(packet: ByteArray, host: String, port: Int): Boolean
    }

    /** 글 한 줄을 주고받는 통로. 실제 구현은 WebSocket([LgTvDevices.TextSocket]), 시험은 가짜. */
    interface TextSocket {
        fun open(host: String, port: Int, timeoutMs: Int): Boolean

        fun send(text: String): Boolean

        /** [timeoutMs] 안에 온 글 한 개. 시간이 지나면 null. */
        fun receive(timeoutMs: Int): String?

        fun close()
    }

    /** 세션 하나의 결과. [clientKey] 는 TV 가 준(또는 확인해 준) 페어링 키. */
    sealed class Outcome {
        data class Done(val message: String, val clientKey: String? = null) : Outcome()

        data class Failed(val message: String) : Outcome()
    }

    /**
     * SSAP 한 번 — 붙고, 등록하고(처음이면 TV 화면의 허용을 기다린다), 요청 하나를
     * 보내고 답을 읽고, 닫는다.
     *
     * 순서를 지키는 이유: webOS 는 등록 전에 보낸 요청을 버린다. 그래서 등록의
     * `registered` 를 받기 전에는 요청을 보내지 않는다.
     */
    class Session(private val socket: TextSocket) {

        fun run(
            endpoint: Endpoint,
            uri: String,
            payload: JSONObject,
            clientKey: String,
            pairTimeoutMs: Int = PAIR_TIMEOUT_MS,
            replyTimeoutMs: Int = REPLY_TIMEOUT_MS
        ): Outcome {
            if (!socket.open(endpoint.host, endpoint.port, CONNECT_TIMEOUT_MS)) {
                return Outcome.Failed(
                    "LG TV에 연결하지 못했어요(ws://${endpoint.host}:${endpoint.port}). TV 전원과 같은 Wi-Fi인지 확인해 주세요."
                )
            }
            try {
                if (!socket.send(registerMessage(clientKey))) {
                    return Outcome.Failed("LG TV에 등록 요청을 보내지 못했어요.")
                }
                val registered = awaitRegistration(pairTimeoutMs)
                    ?: return Outcome.Failed(
                        if (clientKey.isEmpty()) {
                            "LG TV의 연결 요청을 허용해 주세요(TV 화면의 「허용」을 누르면 다음부터는 묻지 않아요)."
                        } else {
                            "LG TV가 등록을 받아 주지 않았어요. TV 설정에서 이 기기를 지우고 다시 연결해 주세요."
                        }
                    )
                if (registered is Outcome.Failed) return registered
                val key = (registered as Outcome.Done).clientKey

                val id = "linkong_req_1"
                if (!socket.send(requestMessage(id, uri, payload))) {
                    return Outcome.Failed("LG TV에 제어 요청을 보내지 못했어요.")
                }
                val deadline = System.currentTimeMillis() + replyTimeoutMs
                while (System.currentTimeMillis() < deadline) {
                    val left = (deadline - System.currentTimeMillis()).coerceAtLeast(200L).toInt()
                    val body = socket.receive(left) ?: continue
                    errorText(body)?.let { return Outcome.Failed("LG TV가 요청을 거절했어요: $it") }
                    val reply = reply(body, id) ?: continue
                    if (!reply.ok) {
                        val why = reply.message.ifEmpty { "이유는 알려 주지 않았어요" }
                        return Outcome.Failed("LG TV가 요청을 거절했어요: $why")
                    }
                    return Outcome.Done(successText(uri, payload, reply.payload), key)
                }
                return Outcome.Failed("LG TV가 제어 요청에 답하지 않았어요.")
            } finally {
                try {
                    socket.close()
                } catch (t: Throwable) {
                    // 이미 닫힘
                }
            }
        }

        /** `registered` 까지 기다린다. 실패·시간 초과는 [Outcome.Failed] 로. */
        private fun awaitRegistration(pairTimeoutMs: Int): Outcome? {
            val deadline = System.currentTimeMillis() + pairTimeoutMs
            while (System.currentTimeMillis() < deadline) {
                val left = (deadline - System.currentTimeMillis()).coerceAtLeast(200L).toInt()
                val body = socket.receive(left) ?: continue
                registeredKey(body)?.let { return Outcome.Done("", it) }
                errorText(body)?.let { return Outcome.Failed("LG TV가 등록을 거절했어요: $it") }
            }
            return null
        }
    }
}
