package com.taekyeong.phonelink

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 홈허브 릴레이의 순수 로직 시험 (v4.3.0).
 *
 * 홈허브(`Taekyeong_Homehub`)의 `docs/API.md` 8절 B 계약과 실제 `lib/relay.mjs`의
 * 응답 모양을 그대로 옮겨 왔다 — 주소 다듬기, `GET /api/relay/pending` 파싱,
 * `POST /api/relay/result` 본문, 기기 상태 추정, 그리고 홈허브의 명령을 링콩의
 * 말로 옮기는 지시문. 기기·네트워크 없이 `gradle test`로 돈다.
 */
class HomeHubRelayTest {

    private fun params(json: String = "{}"): JSONObject = JSONObject(json)

    private fun command(
        id: String = "cmd_001",
        route: String = "agent",
        target: String = "",
        action: String = "",
        params: JSONObject = params(),
        createdAt: String = "2026-12-09T02:05:00.000Z"
    ) = HomeHubRelay.Command(id, route, target, action, params, createdAt)

    // --------------------------------------------------------------- 주소

    @Test
    fun `주소는 스킴과 끝슬래시를 정리한다`() {
        assertEquals("", HomeHubRelay.normalizeUrl(""))
        assertEquals("", HomeHubRelay.normalizeUrl("   "))
        assertEquals(
            "https://homehub.example",
            HomeHubRelay.normalizeUrl("  https://homehub.example/  ")
        )
        assertEquals(
            "https://homehub.example/hub",
            HomeHubRelay.normalizeUrl("https://homehub.example/hub/")
        )
    }

    @Test
    fun `스킴이 없는 주소는 집 안이면 http 공개면 https`() {
        assertEquals("http://192.168.0.7:8787", HomeHubRelay.normalizeUrl("192.168.0.7:8787"))
        assertEquals("http://localhost:8787", HomeHubRelay.normalizeUrl("localhost:8787"))
        assertEquals("https://homehub.example", HomeHubRelay.normalizeUrl("homehub.example"))
    }

    @Test
    fun `집 안 주소만 http를 받는다`() {
        assertNull(HomeHubRelay.urlProblem("https://homehub.example"))
        assertNull(HomeHubRelay.urlProblem("http://192.168.0.7:8787"))
        assertNull(HomeHubRelay.urlProblem("http://localhost:8787"))
        assertNull(HomeHubRelay.urlProblem("http://homehub.local:8787"))
    }

    @Test
    fun `공개 주소의 http와 빈 주소와 이상한 스킴은 막는다`() {
        assertTrue(HomeHubRelay.urlProblem("")!!.contains("비어"))
        assertTrue(HomeHubRelay.urlProblem("http://homehub.example")!!.contains("https"))
        assertTrue(HomeHubRelay.urlProblem("ftp://homehub.example")!!.contains("http"))
        assertTrue(HomeHubRelay.urlProblem("https://")!!.contains("형식"))
    }

    @Test
    fun `사설 주소 판별`() {
        assertTrue(HomeHubRelay.isLocalHost("localhost"))
        assertTrue(HomeHubRelay.isLocalHost("127.0.0.1"))
        assertTrue(HomeHubRelay.isLocalHost("10.1.2.3"))
        assertTrue(HomeHubRelay.isLocalHost("172.16.0.9"))
        assertTrue(HomeHubRelay.isLocalHost("172.31.255.1"))
        assertTrue(HomeHubRelay.isLocalHost("192.168.1.20"))
        assertTrue(HomeHubRelay.isLocalHost("homehub.local"))
        assertTrue(HomeHubRelay.isLocalHost("::1"))
        assertFalse(HomeHubRelay.isLocalHost("172.32.0.1"))
        assertFalse(HomeHubRelay.isLocalHost("8.8.8.8"))
        assertFalse(HomeHubRelay.isLocalHost("homehub.example"))
        assertFalse(HomeHubRelay.isLocalHost(""))
    }

    @Test
    fun `릴레이 주소는 계약 그대로 붙는다`() {
        assertEquals(
            "https://homehub.example/api/relay/pending",
            HomeHubRelay.pendingUrl("https://homehub.example", peek = false)
        )
        assertEquals(
            "https://homehub.example/api/relay/pending?peek=1",
            HomeHubRelay.pendingUrl("https://homehub.example/", peek = true)
        )
        assertEquals(
            "http://192.168.0.7:8787/api/relay/result",
            HomeHubRelay.resultUrl("http://192.168.0.7:8787/")
        )
    }

    // --------------------------------------------------------------- 파싱

    @Test
    fun `홈허브가 준 명령을 그대로 읽는다`() {
        val body = """
            {"ok":true,"commands":[
              {"id":"cmd_001","route":"agent","target":"homebrain","action":"call",
               "params":{"text":"거실 에어컨 켜줘"},
               "created_at":"2026-12-09T02:05:00.000Z","createdAt":"2026-12-09T02:05:00.000Z"},
              {"id":"cmd_002","route":"agent","target":"vehicle.primary","action":"engine_start",
               "params":{},"createdAt":"2026-12-09T02:06:00.000Z"}
            ]}
        """.trimIndent()
        val pending = HomeHubRelay.parsePending(body)
        assertNull(pending.error)
        assertEquals(2, pending.commands.size)
        val first = pending.commands[0]
        assertEquals("cmd_001", first.id)
        assertEquals("homebrain", first.target)
        assertEquals("call", first.action)
        assertEquals("거실 에어컨 켜줘", first.said)
        assertEquals("2026-12-09T02:05:00.000Z", first.createdAt)
        assertEquals("engine_start", pending.commands[1].action)
    }

    @Test
    fun `빈 큐와 파라미터 없는 명령`() {
        val empty = HomeHubRelay.parsePending("""{"ok":true,"commands":[]}""")
        assertNull(empty.error)
        assertTrue(empty.commands.isEmpty())

        val noParams = HomeHubRelay.parsePending(
            """{"ok":true,"commands":[{"id":"cmd_003","route":"agent","target":"imaju","action":"status"}]}"""
        )
        assertEquals(1, noParams.commands.size)
        assertEquals(0, noParams.commands[0].params.length())
        assertEquals("", noParams.commands[0].createdAt)
    }

    @Test
    fun `id가 없거나 모양이 틀린 항목은 건너뛴다`() {
        val pending = HomeHubRelay.parsePending(
            """{"ok":true,"commands":[{ "route":"agent" }, 7, {"id":"cmd_004","target":"imaju"}]}"""
        )
        assertEquals(1, pending.commands.size)
        assertEquals("cmd_004", pending.commands[0].id)
    }

    @Test
    fun `실패 응답과 JSON이 아닌 응답은 이유를 남긴다`() {
        val refused = HomeHubRelay.parsePending("""{"ok":false,"message":"릴레이 키가 필요해요."}""")
        assertEquals("릴레이 키가 필요해요.", refused.error)
        assertTrue(refused.commands.isEmpty())

        val html = HomeHubRelay.parsePending("<html>homehub</html>")
        assertTrue(html.error!!.contains("JSON"))

        val blank = HomeHubRelay.parsePending("  ")
        assertTrue(blank.error != null)
    }

    @Test
    fun `배열만 온 응답과 target 대신 agent로 온 명령도 받는다`() {
        val arr = HomeHubRelay.parsePending(
            """[{"id":"cmd_005","route":"agent","target":"knocktown","action":"call"}]"""
        )
        assertEquals(1, arr.commands.size)

        val byAgent = HomeHubRelay.parsePending(
            """{"ok":true,"commands":[{"id":"cmd_006","route":"agent","agent":"homebrain",
               "action":"call","params":{"speech":"홈브레인 불러"}}]}"""
        )
        assertEquals("homebrain", byAgent.commands[0].resolvedTarget)
        assertEquals("홈브레인 불러", byAgent.commands[0].said)
    }

    // --------------------------------------------------------------- 결과

    @Test
    fun `결과 본문은 홈허브 규격대로 조립된다`() {
        val body = JSONObject(
            HomeHubRelay.resultBody("cmd_001", true, " 시동을 켰어요 ", JSONObject().put("engine", true))
        )
        assertEquals("cmd_001", body.getString("id"))
        assertTrue(body.getBoolean("ok"))
        assertEquals("시동을 켰어요", body.getString("message"))
        assertTrue(body.getJSONObject("state").getBoolean("engine"))
    }

    @Test
    fun `결과 본문은 state 없이도 되고 너무 긴 말은 자른다`() {
        val body = JSONObject(
            HomeHubRelay.resultBody("cmd_002", false, "가".repeat(HomeHubRelay.MESSAGE_LIMIT + 50), null)
        )
        assertFalse(body.getBoolean("ok"))
        assertEquals(HomeHubRelay.MESSAGE_LIMIT, body.getString("message").length)
        assertFalse(body.has("state"))
    }

    @Test
    fun `차 명령의 상태는 홈허브 기기 타일 값으로 옮긴다`() {
        val start = HomeHubRelay.stateFor(command(target = "vehicle.primary", action = "engine_start"), "at")!!
        assertTrue(start.getBoolean("engine"))
        val stop = HomeHubRelay.stateFor(command(action = "engine_stop", target = "vehicle.primary"), "at")!!
        assertFalse(stop.getBoolean("engine"))
        val lock = HomeHubRelay.stateFor(command(action = "lock", target = "vehicle.primary"), "at")!!
        assertTrue(lock.getBoolean("locked"))
        val unlock = HomeHubRelay.stateFor(command(action = "unlock", target = "vehicle.primary"), "at")!!
        assertFalse(unlock.getBoolean("locked"))

        val climate = HomeHubRelay.stateFor(
            command(action = "climate_on", target = "vehicle.primary", params = params("""{"temperature":24}""")),
            "at"
        )!!
        assertTrue(climate.getBoolean("climate"))
        assertEquals(24, climate.getInt("temp"))

        val defaultClimate = HomeHubRelay.stateFor(
            command(action = "climate_on", target = "vehicle.primary"),
            "at"
        )!!
        assertEquals(22, defaultClimate.getInt("temp"))

        val off = HomeHubRelay.stateFor(command(action = "climate_off", target = "vehicle.primary"), "at")!!
        assertFalse(off.getBoolean("climate"))
    }

    @Test
    fun `에이전트 명령은 online과 last로 답하고 모르는 대상은 상태가 없다`() {
        val agent = HomeHubRelay.stateFor(command(target = "homebrain", action = "call"), "2026-12-09T02:05:12.000Z")!!
        assertTrue(agent.getBoolean("online"))
        assertEquals("2026-12-09T02:05:12.000Z", agent.getString("last"))
        assertNull(HomeHubRelay.stateFor(command(target = "light.living_room", action = "turn_on"), "at"))
        assertNull(HomeHubRelay.stateFor(command(target = "vehicle.primary", action = "unknown"), "at"))
    }

    // ----------------------------------------------------------- 안전 가드

    @Test
    fun `차량 명령은 기본으로 거절한다`() {
        val start = HomeHubRelay.refusal(command(target = "vehicle.primary", action = "engine_start"))
        assertEquals(HomeHubRelay.SENSITIVE_MESSAGE, start)
        assertEquals("차량·도어락 제어는 안전 설정에서 제외됨", start)

        // 차량 주소가 다른 이름으로 와도, 동작만으로도 막힌다.
        assertEquals(
            HomeHubRelay.SENSITIVE_MESSAGE,
            HomeHubRelay.refusal(command(target = "bluelink", action = "lock"))
        )
        assertEquals(
            HomeHubRelay.SENSITIVE_MESSAGE,
            HomeHubRelay.refusal(command(target = "car", action = "climate_on"))
        )
    }

    @Test
    fun `도어락 명령은 기본으로 거절한다`() {
        assertEquals(
            HomeHubRelay.SENSITIVE_MESSAGE,
            HomeHubRelay.refusal(command(target = "doorlock", action = "open"))
        )
        assertEquals(
            HomeHubRelay.SENSITIVE_MESSAGE,
            HomeHubRelay.refusal(command(target = "현관문", action = "open_door"))
        )
        // 집 안의 문이라도 잠금·해제 동작은 같은 분류다.
        assertEquals(
            HomeHubRelay.SENSITIVE_MESSAGE,
            HomeHubRelay.refusal(command(target = "entry.door", action = "unlock"))
        )
    }

    @Test
    fun `거실 조명과 홈 에이전트 명령은 막지 않는다`() {
        assertNull(HomeHubRelay.refusal(command(target = "light.living_room", action = "turn_on")))
        assertNull(HomeHubRelay.refusal(command(target = "light.living_room", action = "turn_off")))
        assertNull(HomeHubRelay.refusal(command(target = "homebrain", action = "call")))
        assertNull(HomeHubRelay.refusal(command(target = "imaju", action = "status")))
        assertNull(HomeHubRelay.refusal(command(target = "switch.desk_pc", action = "wake")))
    }

    @Test
    fun `명시적으로 풀지 않는 한 가드는 그대로다`() {
        val car = command(target = "vehicle.primary", action = "engine_start")
        assertNull(HomeHubRelay.refusal(car, allowSensitive = true))
        assertEquals(HomeHubRelay.SENSITIVE_MESSAGE, HomeHubRelay.refusal(car))
    }

    // ----------------------------------------------------------- 중복 방지

    @Test
    fun `처리한 명령 id는 결과와 함께 기억된다`() {
        val recent = HomeHubRelay.Recent()
        assertNull(recent.get("cmd_001"))
        assertFalse(recent.contains("cmd_001"))

        recent.remember("cmd_001", true, "거실 조명을 켰어요")
        val done = recent.get("cmd_001")!!
        assertTrue(done.ok)
        assertEquals("거실 조명을 켰어요", done.message)
        assertTrue(recent.contains("cmd_001"))
    }

    @Test
    fun `같은 id를 다시 받으면 실행하지 않고 기존 결과를 쓴다`() {
        val recent = HomeHubRelay.Recent()
        // 첫 수신: 실행 → 결과 기억
        recent.remember("cmd_002", true, "켰어요")
        // 결과 POST가 실패해 다시 받은 경우: 기억한 결과가 있으므로 실행을 건너뛴다.
        val again = recent.get("cmd_002")
        assertTrue(again != null)
        assertEquals(true, again!!.ok)
        assertEquals("켰어요", again.message)
        assertEquals(1, recent.size())
        // 다른 id는 당연히 처음이다.
        assertNull(recent.get("cmd_003"))
    }

    @Test
    fun `기억은 최근 건만 남기고 오래된 것부터 버린다`() {
        val recent = HomeHubRelay.Recent(limit = 3)
        recent.remember("cmd_001", true, "1")
        recent.remember("cmd_002", true, "2")
        recent.remember("cmd_003", false, "3")
        recent.remember("cmd_004", true, "4")
        assertEquals(3, recent.size())
        assertNull(recent.get("cmd_001"))
        assertEquals("4", recent.get("cmd_004")!!.message)
        // 같은 id를 다시 기억하면 중복 저장 없이 최신 결과로 바뀐다.
        recent.remember("cmd_004", false, "다시")
        assertEquals(3, recent.size())
        assertEquals("다시", recent.get("cmd_004")!!.message)
    }

    // --------------------------------------------------------------- 지시문

    @Test
    fun `차 명령은 블루링크 앱 지시로 옮긴다`() {
        val start = HomeHubRelay.instruction(command(target = "vehicle.primary", action = "engine_start"))
        assertTrue(start.startsWith("블루링크 앱에서"))
        assertTrue(start.contains("시동"))
        assertTrue(start.contains("앱이 없거나 열리지 않으면"))

        val lock = HomeHubRelay.instruction(command(target = "vehicle.primary", action = "lock"))
        assertTrue(lock.contains("잠가"))

        val climate = HomeHubRelay.instruction(
            command(action = "climate_on", target = "vehicle.primary", params = params("""{"temperature":26}"""))
        )
        assertTrue(climate.contains("26도"))
    }

    @Test
    fun `에이전트 명령은 앱 이름과 함께 전할 말을 담는다`() {
        val call = HomeHubRelay.instruction(
            command(target = "homebrain", action = "call", params = params("""{"text":"거실 에어컨 켜줘"}"""))
        )
        assertTrue(call.contains("홈브레인 앱"))
        assertTrue(call.contains("거실 에어컨 켜줘"))

        val status = HomeHubRelay.instruction(command(target = "imaju", action = "status"))
        assertTrue(status.contains("이마주"))
        assertTrue(status.contains("상태"))

        val nock = HomeHubRelay.instruction(command(target = "nocktown", action = "call"))
        assertTrue(nock.contains("노크타운"))
    }

    @Test
    fun `모르는 대상도 말로 만들고 아무것도 없으면 화면에서 찾는다`() {        val light = HomeHubRelay.instruction(
            command(target = "light.living_room", action = "turn_on")
        )
        assertTrue(light.contains("실행해"))
        val nothing = HomeHubRelay.instruction(command(target = "", action = ""))
        assertTrue(nothing.contains("지금 화면"))
    }

    // --------------------------------------------------------------- 표시

    @Test
    fun `설정 상태 한 줄이 왜 안 도는지 말한다`() {
        fun view(
            on: Boolean = true,
            url: String = "https://homehub.example",
            hasKey: Boolean = true,
            accessOn: Boolean = true,
            paused: Boolean = false,
            last: String = ""
        ) = HomeHubRelay.View(on, url, hasKey, accessOn, paused, last)

        assertTrue(HomeHubRelay.statusText(view(on = false)).startsWith("꺼짐"))
        assertTrue(HomeHubRelay.statusText(view(url = "")).contains("주소가 비어"))
        assertTrue(HomeHubRelay.statusText(view(url = "http://homehub.example")).contains("https"))
        assertTrue(HomeHubRelay.statusText(view(hasKey = false)).contains("릴레이 키"))
        assertTrue(HomeHubRelay.statusText(view(accessOn = false)).contains("접근성"))
        assertTrue(HomeHubRelay.statusText(view(paused = true)).contains("일시정지"))
        assertTrue(HomeHubRelay.statusText(view()).contains("아직 확인 전"))
        assertEquals("● 연결됨 · 대기 0건 · 14:03", HomeHubRelay.statusText(view(last = "● 연결됨 · 대기 0건 · 14:03")))
    }

    @Test
    fun `확인 시각은 HH colon mm 이다`() {
        val clock = HomeHubRelay.clock(1_766_000_000_000L)
        assertTrue(Regex("""\d{2}:\d{2}""").matches(clock))
        assertTrue(HomeHubRelay.iso(1_766_000_000_000L).endsWith("Z"))
    }

    // ------------------------------------------- LG ThinQ · 앱 패키지 (v4.4.5)

    @Test
    fun `ThinQ는 어떤 이름으로 와도 LG ThinQ 앱 지시가 된다`() {
        for (name in listOf("thinq", "lg_thinq", "thinq_relay", "THINQ", "LG_ThinQ")) {
            val text = HomeHubRelay.instruction(
                command(target = name, action = "", params = params("""{"text":"거실 불 켜 줘"}"""))
            )
            assertTrue("$name: $text", text.contains("LG ThinQ 앱에서"))
            assertTrue("$name: $text", text.contains("거실 불 켜 줘"))
            // 패키지를 아니 바로 열 수 있다.
            assertTrue("$name: $text", text.contains("com.lgeha.nuts"))
            assertTrue("$name: $text", text.contains("open_app"))
        }
    }

    @Test
    fun `ThinQ 대상은 com lgeha nuts 패키지로 풀린다`() {
        assertEquals("com.lgeha.nuts", HomeHubRelay.targetPackage(command(target = "thinq")))
        assertEquals("com.lgeha.nuts", HomeHubRelay.targetPackage(command(target = "lg_thinq")))
        assertEquals("com.lgeha.nuts", HomeHubRelay.targetPackage(command(target = "thinq_relay")))
        // 패키지를 모르는 대상은 null — 예전처럼 앱 이름으로 말한다.
        assertNull(HomeHubRelay.targetPackage(command(target = "imaju")))
        assertNull(HomeHubRelay.targetPackage(command(target = "")))
    }

    @Test
    fun `홈허브가 보낸 packageName을 먼저 쓴다`() {
        val cmd = command(
            target = "light.living_room",
            action = "turn_on",
            params = params("""{"packageName":"com.lgeha.nuts","text":"거실 불 켜 줘"}""")
        )
        assertEquals("com.lgeha.nuts", cmd.packageName)
        assertEquals("com.lgeha.nuts", HomeHubRelay.targetPackage(cmd))
        val text = HomeHubRelay.instruction(cmd)
        assertTrue(text.contains("com.lgeha.nuts"))
        assertTrue(text.contains("open_app"))
        assertTrue(text.contains("거실 불 켜 줘"))

        // snake_case와 pkg도 받는다.
        assertEquals(
            "com.lgeha.nuts",
            command(params = params("""{"package_name":"com.lgeha.nuts"}""")).packageName
        )
        assertEquals(
            "com.lgeha.nuts",
            command(params = params("""{"pkg":" com.lgeha.nuts "}""")).packageName
        )
    }

    @Test
    fun `앱 기기 대상도 LG ThinQ 이름으로 말한다`() {
        // 홈허브 lib/thinq-app.mjs는 TV·조명·난방·환기·가스밸브를 기기 id로 보내고
        // packageName(com.lgeha.nuts)을 함께 싣는다. 이름이 없으면 지시문이
        // "com.lgeha.nuts 앱에서 …"로 시작해 AI가 읽는 문장이 패키지 이름이 된다.
        for (target in listOf("tv", "light.living", "heat.bedroom1", "vent", "gas")) {
            val cmd = command(
                target = target,
                action = if (target == "gas") "turn_off" else "turn_on",
                params = params(
                    """{"packageName":"com.lgeha.nuts","device":"TV","text":"앱을 열어 기기를 눌러 줘"}"""
                )
            )
            val text = HomeHubRelay.instruction(cmd)
            assertTrue("$target: $text", text.startsWith("LG ThinQ 앱에서"))
            assertFalse("$target: $text", text.startsWith("com.lgeha.nuts"))
            assertTrue("$target: $text", text.contains("앱을 열어 기기를 눌러 줘"))
            assertTrue("$target: $text", text.contains("open_app"))
            assertTrue("$target: $text", text.contains("com.lgeha.nuts"))
        }
    }

    @Test
    fun `이름을 모르는 패키지는 패키지 이름 그대로 말한다`() {
        val text = HomeHubRelay.instruction(
            command(
                target = "some.device",
                action = "turn_on",
                params = params("""{"packageName":"com.example.smart","text":"켜 줘"}""")
            )
        )
        assertTrue(text, text.startsWith("com.example.smart 앱에서"))
        assertTrue(text, text.contains("켜 줘"))
    }

    @Test
    fun `패키지가 틀리면 없는 것으로 보고 앱 이름으로 말한다`() {
        val cmd = command(target = "imaju", action = "status", params = params("""{"packageName":"홈브레인 열어"}"""))
        assertNull(HomeHubRelay.targetPackage(cmd))
        val text = HomeHubRelay.instruction(cmd)
        assertTrue(text.contains("이마주"))
        assertFalse(text.contains("open_app"))
    }

    @Test
    fun `패키지 이름 형식 검사`() {
        assertNull(HomeHubRelay.packageProblem("com.lgeha.nuts"))
        assertNull(HomeHubRelay.packageProblem(" com.taekyeong.phonelink "))
        assertNull(HomeHubRelay.packageProblem("a.b_c9"))
        assertTrue(HomeHubRelay.packageProblem("")!!.contains("비어"))
        assertTrue(HomeHubRelay.packageProblem("   ")!!.contains("비어"))
        assertTrue(HomeHubRelay.packageProblem("com")!!.contains("형식"))
        assertTrue(HomeHubRelay.packageProblem("com..lgeha")!!.contains("형식"))
        assertTrue(HomeHubRelay.packageProblem("com.lgeha.nuts; reboot")!!.contains("형식"))
        assertTrue(HomeHubRelay.packageProblem("../../etc/passwd")!!.contains("형식"))
        assertTrue(HomeHubRelay.packageProblem("가전.앱")!!.contains("형식"))
        assertTrue(HomeHubRelay.packageProblem("a".repeat(160) + ".b")!!.contains("너무"))
    }

    @Test
    fun `open_app 과 launch_app 은 앱을 여는 동작이다`() {
        assertTrue(HomeHubRelay.isOpenAction("open_app"))
        assertTrue(HomeHubRelay.isOpenAction("LAUNCH_APP"))
        assertFalse(HomeHubRelay.isOpenAction("turn_on"))
        assertFalse(HomeHubRelay.isOpenAction(""))
    }

    @Test
    fun `앱 열기 명령은 앱을 열라고만 말한다`() {
        val text = HomeHubRelay.instruction(command(target = "thinq", action = "open_app"))
        assertTrue(text.startsWith("LG ThinQ 앱을 open_app으로 열어 줘"))
        assertTrue(text.contains("com.lgeha.nuts"))

        // 패키지만 오고 이름을 모르는 대상은 패키지로 말한다.
        val byPkg = HomeHubRelay.instruction(
            command(target = "unknown.thing", action = "launch_app", params = params("""{"packageName":"com.lgeha.nuts"}"""))
        )
        assertTrue(byPkg.contains("com.lgeha.nuts"))
        assertTrue(byPkg.contains("open_app"))
    }

    // ------------------------------------------- 결과 보고 ok (v4.4.5)

    @Test
    fun `말로 마무리해도 마지막 동작이 실패했으면 실패로 보고한다`() {
        // 현장 증상: 앱이 없어 누르지 못했는데 모델이 "했어요"라고 마무리하면 ok:true가 갔다.
        assertFalse(
            HomeHubRelay.commandOk(
                talkOnly = false, actionFailed = true, saidSomething = true, actionTook = false
            )
        )
        assertTrue(
            HomeHubRelay.commandOk(
                talkOnly = false, actionFailed = false, saidSomething = true, actionTook = true
            )
        )
    }

    @Test
    fun `중단과 빈 마무리는 성공이 아니다`() {
        assertFalse(
            HomeHubRelay.commandOk(
                talkOnly = false, actionFailed = false, saidSomething = true,
                actionTook = true, stopped = true
            )
        )
        // 아무 말도 없이, 아무것도 하지 않고 끝난 턴
        assertFalse(
            HomeHubRelay.commandOk(
                talkOnly = false, actionFailed = false, saidSomething = false, actionTook = false
            )
        )
    }

    @Test
    fun `상태 질문에 말로 답한 턴은 성공이다`() {
        assertTrue(
            HomeHubRelay.commandOk(
                talkOnly = true, actionFailed = false, saidSomething = true, actionTook = false
            )
        )
        // 동작 없이 읽기만 하고 말로 알린 턴도 성공이다.
        assertTrue(
            HomeHubRelay.commandOk(
                talkOnly = false, actionFailed = false, saidSomething = true, actionTook = false
            )
        )
    }

    @Test
    fun `ThinQ 문 잠금 동작은 여전히 안전 가드에 걸린다`() {
        // ThinQ는 가전 앱이지만 문 잠금·해제까지 다루므로, 동작 기준 가드는 그대로다.
        val unlock = command(target = "thinq", action = "unlock")
        assertEquals(HomeHubRelay.SENSITIVE_MESSAGE, HomeHubRelay.refusal(unlock))
        assertNull(HomeHubRelay.refusal(command(target = "thinq", action = "")))
    }

    // --------------------------------------------------------------- 인증 헤더

    @Test
    fun `릴레이 키는 X-Homehub-Key 헤더로 나간다`() {
        // 홈허브의 HOMEHUB_RELAY_KEY 와 같은 값 — 헤더 이름은 서버 계약 그대로다.
        assertEquals(
            mapOf("X-Homehub-Key" to "relay-key-123"),
            HomeHubRelay.headers("  relay-key-123  ")
        )
        assertEquals(HomeHubRelay.HEADER_KEY, HomeHubRelay.headers("k").keys.first())
    }

    @Test
    fun `키가 없으면 헤더도 없다`() {
        assertTrue(HomeHubRelay.headers("").isEmpty())
        assertTrue(HomeHubRelay.headers("   ").isEmpty())
    }

    @Test
    fun `키에 섞인 줄바꿈은 헤더를 쪼개지 못한다`() {
        // 잘못 붙여넣은 값이 헤더를 둘로 만들면 엉뚱한 헤더가 서버에 닿는다.
        assertEquals("abc", HomeHubRelay.headerValue("ab\r\nc"))
        assertEquals("abcdef", HomeHubRelay.headerValue("abc\u0000def"))
        assertFalse(HomeHubRelay.headers("a\r\nX-Evil: 1").containsKey("X-Evil: 1"))
        assertEquals(HomeHubRelay.HEADER_LIMIT, HomeHubRelay.headerValue("a".repeat(2000)).length)
    }
}
