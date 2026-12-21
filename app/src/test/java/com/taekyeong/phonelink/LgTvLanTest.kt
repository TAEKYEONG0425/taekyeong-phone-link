package com.taekyeong.phonelink

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LG TV LAN 제어의 순수 로직 시험 (v4.7.4).
 *
 * 소켓은 [LgTvLan.TextSocket]·[LgTvLan.DatagramSink] 인터페이스로만 쓰이므로 여기서는
 * 보낸 글을 모아 두는 가짜로 대신한다 — 기기·TV 없이 `gradle test` 로 돈다.
 *
 * 지켜야 할 것:
 * - 매직 패킷의 모양(0xFF 6 + MAC 16번 = 102바이트)과 MAC 표기 흡수
 * - 전원은 WOL, 끄기·볼륨·음소거·앱 실행은 SSAP 로 갈라지는가
 * - 집 밖 주소는 거절하는가
 * - 등록(`registered`) 전에는 요청을 보내지 않고, 받은 `client-key` 를 결과에 실어 보내는가
 */
class LgTvLanTest {

    private fun command(
        target: String = "tv",
        action: String = "",
        params: JSONObject = JSONObject()
    ) = HomeHubRelay.Command(
        id = "cmd_tv",
        route = "agent",
        target = target,
        action = action,
        params = params,
        createdAt = "2026-12-15T05:00:00.000Z"
    )

    private val home = LgTvLan.Settings(
        host = "192.168.0.20",
        mac = "AA:BB:CC:DD:EE:FF",
        clientKey = "KEY1"
    )

    // ------------------------------------------------------------- 패킷·MAC

    @Test
    fun `매직 패킷은 FF 여섯 바이트 뒤에 MAC 열여섯 번`() {
        val packet = LgTvLan.magicPacket("AA:BB:CC:DD:EE:FF")
        assertNotNull(packet)
        assertEquals(102, packet!!.size)
        for (i in 0 until 6) assertEquals(0xFF, packet[i].toInt() and 0xFF)
        for (rep in 0 until 16) {
            val at = 6 + rep * 6
            assertEquals(0xAA, packet[at].toInt() and 0xFF)
            assertEquals(0xBB, packet[at + 1].toInt() and 0xFF)
            assertEquals(0xFF, packet[at + 5].toInt() and 0xFF)
        }
    }

    @Test
    fun `MAC 은 콜론 없이도 대시로도 받는다`() {
        assertEquals("AA:BB:CC:DD:EE:FF", LgTvLan.normalizeMac("aabbccddeeff"))
        assertEquals("AA:BB:CC:DD:EE:FF", LgTvLan.normalizeMac("aa-bb-cc-dd-ee-ff"))
        assertEquals("AA:BB:CC:DD:EE:FF", LgTvLan.normalizeMac(" AA BB CC DD EE FF "))
        assertNull(LgTvLan.normalizeMac("AA:BB:CC:DD:EE"))
        assertNull(LgTvLan.normalizeMac("ZZ:BB:CC:DD:EE:FF"))
        assertNull(LgTvLan.magicPacket(""))
    }

    @Test
    fun `WOL 은 TV 주소와 브로드캐스트로 함께 보낸다`() {
        assertEquals(
            listOf("192.168.0.20", "192.168.0.255", "255.255.255.255"),
            LgTvLan.wakeHosts("192.168.0.20")
        )
        assertEquals(listOf("255.255.255.255"), LgTvLan.wakeHosts(""))
        assertEquals("192.168.1.255", LgTvLan.subnetBroadcast("192.168.1.7"))
        assertNull(LgTvLan.subnetBroadcast("tv.local"))
    }

    @Test
    fun `주소는 스킴과 포트를 흡수한다`() {
        assertEquals(LgTvLan.Endpoint("192.168.0.20", 3000), LgTvLan.endpoint("192.168.0.20"))
        assertEquals(LgTvLan.Endpoint("192.168.0.20", 3001), LgTvLan.endpoint("wss://192.168.0.20:3001/"))
        assertEquals(LgTvLan.Endpoint("tv.local", 3000), LgTvLan.endpoint("http://tv.local:3000"))
        assertNull(LgTvLan.endpoint(""))
        assertNull(LgTvLan.endpoint("192.168.0.20:99999"))
    }

    // ------------------------------------------------------------- 계획

    @Test
    fun `전원 켜기는 WOL 로 간다`() {
        val plan = LgTvLan.plan(command(action = "wol"), home)
        assertTrue(plan is LgTvLan.Plan.Wake)
        plan as LgTvLan.Plan.Wake
        assertEquals("AA:BB:CC:DD:EE:FF", plan.mac)
        assertEquals(9, plan.port)
        assertTrue(plan.hosts.contains("255.255.255.255"))
    }

    @Test
    fun `끄기와 볼륨과 음소거와 앱은 SSAP 주소로`() {
        val off = LgTvLan.plan(command(action = "power_off"), home) as LgTvLan.Plan.Remote
        assertEquals("ssap://system/turnOff", off.uri)

        val up = LgTvLan.plan(command(action = "volume_up"), home) as LgTvLan.Plan.Remote
        assertEquals("ssap://audio/volumeUp", up.uri)

        val set = LgTvLan.plan(
            command(action = "set_volume", params = JSONObject().put("volume", 12)),
            home
        ) as LgTvLan.Plan.Remote
        assertEquals("ssap://audio/setVolume", set.uri)
        assertEquals(12, set.payload.optInt("volume"))

        val loud = LgTvLan.plan(
            command(action = "set_volume", params = JSONObject().put("volume", 250)),
            home
        ) as LgTvLan.Plan.Remote
        assertEquals("볼륨은 0~100 으로 자른다", 100, loud.payload.optInt("volume"))

        val mute = LgTvLan.plan(command(action = "mute"), home) as LgTvLan.Plan.Remote
        assertEquals("ssap://audio/setMute", mute.uri)
        assertTrue(mute.payload.optBoolean("mute"))

        val unmute = LgTvLan.plan(command(action = "unmute"), home) as LgTvLan.Plan.Remote
        assertFalse(unmute.payload.optBoolean("mute"))

        val launch = LgTvLan.plan(
            command(action = "launch_app", params = JSONObject().put("appId", "netflix")),
            home
        ) as LgTvLan.Plan.Remote
        assertEquals("ssap://system.launcher/launch", launch.uri)
        assertEquals("netflix", launch.payload.optString("id"))
    }

    @Test
    fun `명령이 보낸 주소와 MAC 이 저장된 설정보다 먼저`() {
        val plan = LgTvLan.plan(
            command(
                action = "wol",
                params = JSONObject().put("host", "192.168.1.9").put("mac", "11-22-33-44-55-66")
            ),
            home
        ) as LgTvLan.Plan.Wake
        assertEquals("11:22:33:44:55:66", plan.mac)
        assertTrue(plan.hosts.contains("192.168.1.9"))
        assertTrue(plan.hosts.contains("192.168.1.255"))
    }

    @Test
    fun `주소가 없으면 TV 는 이유를 말하고 ThinQ 이름은 예전 길로`() {
        val empty = LgTvLan.Settings(mac = "AA:BB:CC:DD:EE:FF")
        val tv = LgTvLan.plan(command(action = "power_off"), empty)
        assertTrue(tv is LgTvLan.Plan.Unavailable)
        assertTrue((tv as LgTvLan.Plan.Unavailable).message.contains("주소"))

        assertEquals(
            LgTvLan.Plan.NotLan,
            LgTvLan.plan(command(target = "thinq", action = "power_off"), empty)
        )
    }

    @Test
    fun `집 밖 주소는 거절한다`() {
        val public = LgTvLan.Settings(host = "203.0.113.5", mac = "AA:BB:CC:DD:EE:FF")
        assertTrue(LgTvLan.plan(command(action = "power_off"), public) is LgTvLan.Plan.Unavailable)
        assertTrue(LgTvLan.plan(command(action = "wol"), public) is LgTvLan.Plan.Unavailable)
    }

    @Test
    fun `TV 가 아닌 대상과 모르는 동작은 LAN 이 아니다`() {
        assertEquals(LgTvLan.Plan.NotLan, LgTvLan.plan(command(target = "light.living", action = "on"), home))
        assertEquals(LgTvLan.Plan.NotLan, LgTvLan.plan(command(target = "thinq", action = "status"), home))
        assertTrue(LgTvLan.plan(command(target = "tv", action = "dance"), home) is LgTvLan.Plan.Unavailable)
    }

    @Test
    fun `MAC 이 없으면 켜지 않고 무엇을 넣을지 알려 준다`() {
        val plan = LgTvLan.plan(command(action = "wol"), LgTvLan.Settings(host = "192.168.0.20"))
        assertTrue(plan is LgTvLan.Plan.Unavailable)
        assertTrue((plan as LgTvLan.Plan.Unavailable).message.contains("MAC"))
    }

    @Test
    fun `저장 전에 주소와 MAC 의 형식을 본다`() {
        assertNull(LgTvLan.settingsProblem("", ""))
        assertNull(LgTvLan.settingsProblem("192.168.0.20", "AA:BB:CC:DD:EE:FF"))
        assertTrue(LgTvLan.settingsProblem("hola", "") != null)
        assertTrue(LgTvLan.settingsProblem("203.0.113.5", "")!!.contains("집 안"))
        assertTrue(LgTvLan.settingsProblem("", "AA:BB:CC")!!.contains("MAC"))
    }

    // ------------------------------------------------------------- SSAP 글

    @Test
    fun `등록 메시지는 페어링 키가 있을 때만 clientKey 를 넣는다`() {
        val fresh = JSONObject(LgTvLan.registerMessage())
        assertEquals("register", fresh.optString("type"))
        val freshPayload = fresh.getJSONObject("payload")
        assertFalse(freshPayload.has("clientKey"))
        assertEquals("PROMPT", freshPayload.optString("pairingType"))
        assertTrue(freshPayload.getJSONObject("manifest").getJSONArray("permissions").length() > 0)

        val known = JSONObject(LgTvLan.registerMessage("KEY1"))
        assertEquals("KEY1", known.getJSONObject("payload").optString("clientKey"))
    }

    @Test
    fun `요청 메시지는 id 와 uri 와 payload`() {
        val body = JSONObject(LgTvLan.requestMessage("linkong_req_1", "ssap://audio/volumeUp"))
        assertEquals("request", body.optString("type"))
        assertEquals("linkong_req_1", body.optString("id"))
        assertEquals("ssap://audio/volumeUp", body.optString("uri"))
        assertEquals(0, body.getJSONObject("payload").length())
    }

    @Test
    fun `등록 응답에서 client-key 를 꺼낸다`() {
        val body = """{"type":"registered","id":"register_0","payload":{"client-key":"abc123"}}"""
        assertEquals("abc123", LgTvLan.registeredKey(body))
        assertNull(LgTvLan.registeredKey("""{"type":"error","error":"401"}"""))
        assertNull(LgTvLan.registeredKey("not json"))
        assertEquals("401", LgTvLan.errorText("""{"type":"error","error":"401"}"""))
    }

    @Test
    fun `응답은 같은 id 일 때만 읽고 returnValue 로 성패를 가른다`() {
        val ok = """{"type":"response","id":"r1","payload":{"returnValue":true,"volume":7}}"""
        val reply = LgTvLan.reply(ok, "r1")
        assertNotNull(reply)
        assertTrue(reply!!.ok)
        assertEquals(7, reply.payload?.optInt("volume"))

        val bad = """{"type":"response","id":"r1","payload":{"returnValue":false,"errorText":"denied"}}"""
        assertFalse(LgTvLan.reply(bad, "r1")!!.ok)
        assertNull(LgTvLan.reply(ok, "other"))
    }

    @Test
    fun `성공을 금콩의 말로`() {
        assertEquals("LG TV를 껐어요.", LgTvLan.successText("ssap://system/turnOff", JSONObject()))
        assertTrue(
            LgTvLan.successText("ssap://audio/setVolume", JSONObject().put("volume", 9))
                .contains("9")
        )
        assertTrue(
            LgTvLan.successText("ssap://audio/setMute", JSONObject().put("mute", true))
                .contains("음소거")
        )
        assertTrue(LgTvLan.wakeText("AA:BB:CC:DD:EE:FF").contains("AA:BB:CC:DD:EE:FF"))
    }

    // ------------------------------------------------------------- 세션

    private class FakeSocket(
        private val replies: List<String?>,
        private val openOk: Boolean = true
    ) : LgTvLan.TextSocket {
        val sent = ArrayList<String>()
        var closed = false
        private var index = 0

        override fun open(host: String, port: Int, timeoutMs: Int): Boolean = openOk

        override fun send(text: String): Boolean {
            sent.add(text)
            return true
        }

        override fun receive(timeoutMs: Int): String? {
            if (index >= replies.size) return null
            return replies[index++]
        }

        override fun close() {
            closed = true
        }
    }

    private val endpoint = LgTvLan.Endpoint("192.168.0.20", 3000)

    @Test
    fun `등록을 받은 뒤에만 요청을 보내고 키를 결과에 싣는다`() {
        val socket = FakeSocket(
            listOf(
                """{"type":"registered","id":"register_0","payload":{"client-key":"NEWKEY"}}""",
                """{"type":"response","id":"linkong_req_1","payload":{"returnValue":true}}"""
            )
        )
        val outcome = LgTvLan.Session(socket).run(
            endpoint, "ssap://system/turnOff", JSONObject(), ""
        )
        assertTrue(outcome is LgTvLan.Outcome.Done)
        outcome as LgTvLan.Outcome.Done
        assertEquals("NEWKEY", outcome.clientKey)
        assertEquals("LG TV를 껐어요.", outcome.message)
        assertEquals(2, socket.sent.size)
        assertTrue(socket.sent[0].contains("\"register\""))
        assertTrue(socket.sent[1].contains("ssap://system/turnOff"))
        assertTrue("세션은 끝나면 소켓을 닫는다", socket.closed)
    }

    @Test
    fun `등록 전에는 요청을 보내지 않는다`() {
        val socket = FakeSocket(listOf("""{"type":"registered","id":"register_0","payload":{"client-key":"K"}}"""))
        // 등록 응답 뒤 요청의 답이 없으므로 시간 초과 — 그래도 순서는 지켜졌다.
        val outcome = LgTvLan.Session(socket).run(
            endpoint, "ssap://audio/volumeUp", JSONObject(), "K", pairTimeoutMs = 300, replyTimeoutMs = 300
        )
        assertTrue(outcome is LgTvLan.Outcome.Failed)
        assertEquals(2, socket.sent.size)
        assertFalse(socket.sent[1].contains("\"register\""))
    }

    @Test
    fun `연결이 안 되면 한 줄로 알려 준다`() {
        val socket = FakeSocket(emptyList(), openOk = false)
        val outcome = LgTvLan.Session(socket).run(endpoint, "ssap://system/turnOff", JSONObject(), "K")
        assertTrue(outcome is LgTvLan.Outcome.Failed)
        assertTrue((outcome as LgTvLan.Outcome.Failed).message.contains("연결하지 못했어요"))
        assertTrue(socket.sent.isEmpty())
    }

    @Test
    fun `TV 가 거절하면 이유를 그대로 돌려준다`() {
        val socket = FakeSocket(
            listOf(
                """{"type":"registered","id":"register_0","payload":{"client-key":"K"}}""",
                """{"type":"response","id":"linkong_req_1","payload":{"returnValue":false,"errorText":"insufficient permissions"}}"""
            )
        )
        val outcome = LgTvLan.Session(socket).run(endpoint, "ssap://system/turnOff", JSONObject(), "K")
        assertTrue(outcome is LgTvLan.Outcome.Failed)
        assertTrue((outcome as LgTvLan.Outcome.Failed).message.contains("insufficient permissions"))
    }

    @Test
    fun `처음 페어링에서 응답이 없으면 TV 화면에서 허용하라고 알려 준다`() {
        val socket = FakeSocket(emptyList())
        val outcome = LgTvLan.Session(socket).run(
            endpoint, "ssap://system/turnOff", JSONObject(), "", pairTimeoutMs = 250
        )
        assertTrue(outcome is LgTvLan.Outcome.Failed)
        assertTrue((outcome as LgTvLan.Outcome.Failed).message.contains("허용"))
    }
}
