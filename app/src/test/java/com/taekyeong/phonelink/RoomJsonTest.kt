package com.taekyeong.phonelink

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 방 JSON API 응답 해석 테스트.
 *
 * 기기가 필요 없다 — [RoomJson]은 안드로이드 클래스를 쓰지 않는다. 실행:
 *
 *     gradle test            (또는 ./gradlew test)
 *
 * 규격: aigit `docs/webguest-api.md` 5.2·5.4.
 */
class RoomJsonTest {

    private val sample = """
        {
          "ok": true,
          "room": "a1b2c3d4",
          "room_name": "태콩 비서방",
          "me": { "name": "김태경", "role": "owner", "avatar": null },
          "messages": [
            {
              "id": 41, "n": 41,
              "at": "2026-12-09T03:12:44.512Z",
              "time": "2026-12-09 12:12",
              "sender": "금콩", "name": "금콩",
              "avatar": "9f2c1b4e7a8d0c3b6e5f4a2d.png",
              "avatar_url": "/api/media/9f2c1b4e7a8d0c3b6e5f4a2d.png",
              "role": "guest", "kind": "talk",
              "text": "@태콩 이쪽 봐 주세요"
            },
            {
              "id": 42, "n": 42,
              "time": "2026-12-09 12:13",
              "sender": "태콩", "name": "태콩",
              "avatar": null,
              "role": "owner", "kind": "owner",
              "text": "확인했어"
            }
          ],
          "count": 2,
          "next": 42,
          "more": false,
          "hasMore": false
        }
    """.trimIndent()

    // ------------------------------------------------------------ 읽기 응답

    @Test
    fun `방 정보와 내 이름 역할을 읽는다`() {
        val page = RoomJson.parse(sample)
        assertNull(page.error)
        assertEquals("a1b2c3d4", page.room)
        assertEquals("태콩 비서방", page.roomName)
        assertEquals("김태경", page.meName)
        assertEquals("owner", page.meRole)
        assertEquals(42L, page.next)
        assertFalse(page.more)
        assertEquals(2, page.messages.size)
    }

    @Test
    fun `글의 모든 표시 필드를 읽는다`() {
        val m = RoomJson.parse(sample).messages.first()
        assertEquals(41L, m.id)
        assertEquals("2026-12-09 12:12", m.time)
        assertEquals("금콩", m.sender)
        assertEquals("금콩", m.name)
        assertEquals("guest", m.role)
        assertEquals("talk", m.kind)
        assertEquals("/api/media/9f2c1b4e7a8d0c3b6e5f4a2d.png", m.avatarUrl)
        assertEquals("@태콩 이쪽 봐 주세요", m.text)
    }

    @Test
    fun `avatar_url이 없으면 avatar 파일 이름으로 주소를 만든다`() {
        val body = """{"room":"r","messages":[{"id":1,"name":"손","avatar":"a1.png","text":"안녕"}]}"""
        val m = RoomJson.parse(body).messages.first()
        assertEquals("/api/media/a1.png", m.avatarUrl)
    }

    @Test
    fun `사진이 없는 글은 아바타 주소가 비어 있다`() {
        val body = """{"room":"r","messages":[{"id":1,"name":"손","avatar":null,"text":"안녕"}]}"""
        assertEquals("", RoomJson.parse(body).messages.first().avatarUrl)
    }

    @Test
    fun `hasMore만 있는 응답도 더 있음으로 읽는다`() {
        val body = """{"room":"r","next":10,"hasMore":true,"messages":[]}"""
        assertTrue(RoomJson.parse(body).more)
    }

    @Test
    fun `빈 방은 오류가 아니다`() {
        val body = """{"ok":true,"room":"r","room_name":"빈 방","me":{"name":"김","role":"owner"},"messages":[],"count":0,"next":0}"""
        val page = RoomJson.parse(body)
        assertNull(page.error)
        assertTrue(page.messages.isEmpty())
        assertEquals("빈 방", page.roomName)
        assertEquals(0L, page.next)
    }

    @Test
    fun `이름이 없으면 짧은 이름을 쓴다`() {
        val body = """{"room":"r","messages":[{"id":7,"sender":"금콩","text":"안녕"}]}"""
        assertEquals("금콩", RoomJson.parse(body).messages.first().who)
    }

    @Test
    fun `JSON이 아닌 응답은 알아보지 못했다고 알린다`() {
        val page = RoomJson.parse("<html><title>태경 비서실</title></html>")
        assertNotNull(page.error)
        assertTrue(page.error!!.contains("알아보지 못했"))
        assertTrue(page.messages.isEmpty())
    }

    // ---------------------------------------------------------------- 멘션

    @Test
    fun `내 이름을 부르면 멘션이다`() {
        assertTrue(RoomJson.mentions("@태콩 이쪽 봐 주세요", "태콩"))
        assertTrue(RoomJson.mentions("그거 @태콩 확인해줘", "태콩"))
        assertTrue(RoomJson.mentions("앞에 @태콩", "태콩"))
    }

    @Test
    fun `한글 조사가 붙어도 같은 이름이다`() {
        assertTrue(RoomJson.mentions("@태콩아 봐", "태콩"))
        assertTrue(RoomJson.mentions("@태콩님 확인", "태콩"))
    }

    @Test
    fun `다른 이름이나 숫자가 붙으면 멘션이 아니다`() {
        // 영문·숫자는 이름을 늘린다: @tae 는 @tae2 의 멘션이 아니다.
        assertFalse(RoomJson.mentions("@tae2 확인", "tae"))
        assertFalse(RoomJson.mentions("@tae 확인", "tae2"))
        assertFalse(RoomJson.mentions("@다른사람 봐", "태콩"))
    }

    @Test
    fun `긴 이름도 그대로 맞으면 멘션이다`() {
        assertTrue(RoomJson.mentions("@태콩이 보고 있어", "태콩이"))
    }

    @Test
    fun `골뱅이가 없거나 이름이 비면 멘션이 아니다`() {
        assertFalse(RoomJson.mentions("태콩 이쪽 봐", "태콩"))
        assertFalse(RoomJson.mentions("@ 봐", ""))
        assertFalse(RoomJson.mentions("", "태콩"))
    }

    @Test
    fun `여러 번 불러도 한 번이라도 맞으면 멘션이다`() {
        assertTrue(RoomJson.mentions("@다른사람 그리고 @태콩", "태콩"))
    }

    // -------------------------------------------------------------- 자리·내글

    @Test
    fun `방 주인은 오른쪽 손님과 에이전트는 왼쪽 안내는 회색`() {
        assertEquals(RoomJson.SIDE_MINE, RoomJson.side("owner"))
        assertEquals(RoomJson.SIDE_OTHER, RoomJson.side("guest"))
        assertEquals(RoomJson.SIDE_OTHER, RoomJson.side("agent"))
        assertEquals(RoomJson.SIDE_OTHER, RoomJson.side("plugin"))
        assertEquals(RoomJson.SIDE_NOTE, RoomJson.side("system"))
    }

    @Test
    fun `메모 종류는 역할이 없어도 회색 안내다`() {
        assertEquals(RoomJson.SIDE_NOTE, RoomJson.side("", "note"))
        assertEquals(RoomJson.SIDE_OTHER, RoomJson.side("", "talk"))
    }

    @Test
    fun `방 주인 역할이면 내 글이다`() {
        val m = RoomMsg(1, "", "태콩", "태콩", "owner", "owner", "", "안녕")
        assertTrue(RoomJson.mine(m, "김태경"))
    }

    @Test
    fun `내 이름으로 올라온 글도 내 글이다`() {
        val m = RoomMsg(2, "", "김태경", "김태경", "agent", "talk", "", "안녕")
        assertTrue(RoomJson.mine(m, "김태경"))
    }

    @Test
    fun `남의 글은 내 글이 아니다`() {
        val m = RoomMsg(3, "", "금콩", "금콩", "guest", "talk", "", "안녕")
        assertFalse(RoomJson.mine(m, "김태경"))
        assertFalse(RoomJson.mine(m, ""))
    }

    // ---------------------------------------------------------------- 오류

    @Test
    fun `오류 코드마다 한국어 안내가 있다`() {
        assertTrue(RoomJson.codeError(400, "").contains("400"))
        assertTrue(RoomJson.codeError(403, "").contains("열쇠"))
        assertTrue(RoomJson.codeError(404, "").contains("없는 방"))
        assertTrue(RoomJson.codeError(409, "").contains("보관"))
        assertTrue(RoomJson.codeError(413, "").contains("8,000"))
        assertTrue(RoomJson.codeError(503, "").contains("503"))
    }

    @Test
    fun `서버가 준 오류 문구를 뒤에 붙인다`() {
        val text = RoomJson.codeError(403, """{"error":"권한 없음"}""")
        assertTrue(text.contains("403"))
        assertTrue(text.contains("권한 없음"))
    }

    @Test
    fun `본문이 JSON이 아니어도 오류 문구는 나온다`() {
        val text = RoomJson.codeError(502, "<html>bad gateway</html>")
        assertTrue(text.contains("502"))
        assertTrue(!text.contains("bad gateway"))
    }

    // -------------------------------------------------------------- 방 목록

    @Test
    fun `방 목록을 읽는다`() {
        val body = """
            {"ok":true,"rooms":[
              {"id":"a1b2c3d4","title":"태콩 비서방","topic":"일정","archived":false,"unread":2,"count":1372,"lastAt":"2026-12-09 12:12","hs":3},
              {"id":"e5f6a7b8","title":"","topic":"","unread":0,"count":0}
            ]}
        """.trimIndent()
        val rooms = RoomJson.parseRooms(body)
        assertEquals(2, rooms.size)
        assertEquals("a1b2c3d4", rooms[0].id)
        assertEquals("태콩 비서방", rooms[0].label)
        assertEquals(2, rooms[0].unread)
        assertEquals(1372L, rooms[0].count)
        // 제목이 없으면 방 코드를 이름으로 쓴다.
        assertEquals("e5f6a7b8", rooms[1].label)
    }

    @Test
    fun `방 목록이 형식이 다르면 빈 목록`() {
        assertTrue(RoomJson.parseRooms("{}").isEmpty())
        assertTrue(RoomJson.parseRooms("not json").isEmpty())
        assertTrue(RoomJson.parseRooms("""{"rooms":[]}""").isEmpty())
    }

    @Test
    fun `방 코드가 없는 항목은 건너뛴다`() {
        val body = """{"rooms":[{"title":"이름만"},{"id":"okid","title":"좋은 방"}]}"""
        val rooms = RoomJson.parseRooms(body)
        assertEquals(1, rooms.size)
        assertEquals("okid", rooms[0].id)
    }

    // -------------------------------------------------------------- 열쇠

    @Test
    fun `방 주인 열쇠 48자 hex를 받는다`() {
        val key = "0123456789abcdef".repeat(3)
        assertEquals(48, key.length)
        assertTrue(OfficeKey.looksValid(key))
        assertNull(OfficeKey.problem(key))
        assertEquals(key, OfficeKey.parse("  $key  "))
    }

    @Test
    fun `amk 열쇠도 받는다`() {
        val key = "amk_" + "A".repeat(24)
        assertTrue(OfficeKey.looksValid(key))
        assertNull(OfficeKey.problem(key))
    }

    @Test
    fun `빈 열쇠와 형식이 틀린 열쇠는 이유를 알려 준다`() {
        assertTrue(OfficeKey.problem("")!!.contains("열쇠가 없습니다"))
        assertTrue(OfficeKey.problem("ams_abc")!!.contains("ams_"))
        assertTrue(OfficeKey.problem("amt_v2_abc")!!.contains("amt_"))
        assertTrue(OfficeKey.problem("hello")!!.contains("형식이 아닙니다"))
        assertFalse(OfficeKey.looksValid("hello"))
    }

    @Test
    fun `초대링크에서 열쇠만 뽑는다`() {
        val key = "0123456789abcdef".repeat(3)
        assertEquals(key, OfficeKey.parse("https://office.example.com/r/a1b2c3d4#k=$key"))
        assertEquals(key, OfficeKey.parse("https://office.example.com/r/a1b2c3d4?k=$key"))
        val amk = "amk_" + "b".repeat(24)
        assertEquals(amk, OfficeKey.parse("https://office.example.com/r/a1b2c3d4#k=$amk"))
    }

    @Test
    fun `열쇠 꼬리는 뒤 네 자리만 보여 준다`() {
        val key = "0123456789abcdef".repeat(3)
        assertEquals("…cdef", OfficeKey.tail(key))
    }

    // ------------------------------------------------------------- 보내기 본문

    @Test
    fun `보내기 본문은 text 하나뿐이다`() {
        val body = JSONObject().put("text", "@금콩 오늘 일정 정리해 줘").toString()
        val o = JSONObject(body)
        assertEquals("@금콩 오늘 일정 정리해 줘", o.getString("text"))
        assertEquals(1, o.length())
    }

    // -------------------------------------------- 워크스페이스 방 목록 (v4.4.0)

    private val roomsSample = """
        {
          "ok": true,
          "rooms": [
            {
              "id": "a1b2c3d4", "topic": "링콩 4.4", "title": "링콩 APK 방",
              "archived": false, "unread": 2, "count": 3, "lastAt": "2026-12-10T01:00:00.000Z",
              "hs": ["claude", "pickle", "codex"]
            },
            {
              "id": "e5f6", "topic": "", "title": null,
              "archived": true, "unread": 0, "count": 0, "lastAt": "2026-12-09T10:00:00.000Z",
              "hs": []
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `방 목록의 이름과 참여자 배지를 읽는다`() {
        val rooms = RoomJson.parseRooms(roomsSample)
        assertEquals(2, rooms.size)
        val first = rooms[0]
        assertEquals("a1b2c3d4", first.id)
        assertEquals("링콩 APK 방", first.label)
        assertEquals(3L, first.count)
        assertEquals(listOf("claude", "pickle", "codex"), first.people)
        assertEquals(2, first.unread)
        assertFalse(first.archived)
        // 제목이 null이면 주제, 둘 다 없으면 방 코드를 이름으로.
        assertEquals("e5f6", rooms[1].label)
        assertTrue(rooms[1].archived)
    }

    @Test
    fun `방 목록이 아니면 빈 목록`() {
        assertTrue(RoomJson.parseRooms("<html>dashboard</html>").isEmpty())
        assertTrue(RoomJson.parseRooms("{}").isEmpty())
    }

    // ---------------------------------------------- 새 방 초대 목록 (v4.4.0)

    private val peersSample = """
        {
          "machines": [
            {
              "id": "local", "name": "이 PC",
              "sessions": [
                { "name": "금콩 - 링콩 설계", "key": "abc123", "machine": "local", "mux": "오르카" },
                { "name": "이름 없는 세션", "key": "", "machine": "local", "mux": "" }
              ]
            },
            {
              "id": "pickle", "name": "피클",
              "sessions": [
                { "name": "태콩", "key": "pickle:taekong", "machine": "pickle", "mux": "피클" }
              ]
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `초대 목록은 key와 machine이 있는 세션만`() {
        val peers = RoomJson.parsePeers(peersSample)
        assertEquals(2, peers.size)
        assertEquals("금콩 - 링콩 설계", peers[0].name)
        assertEquals("local", peers[0].machine)
        assertEquals("abc123", peers[0].key)
        assertEquals("금콩 - 링콩 설계 · 오르카", peers[0].label)
        assertEquals("pickle:taekong", peers[1].key)
        assertEquals("태콩 · 피클", peers[1].label)
    }

    @Test
    fun `초대 목록이 아니면 빈 목록`() {
        assertTrue(RoomJson.parsePeers("nope").isEmpty())
        assertTrue(RoomJson.parsePeers("{}").isEmpty())
    }

    // ------------------------------------- 피클 한도가 붙은 초대 목록 (v4.4.7)

    @Test
    fun `피클 세션은 남은 한도와 다리 상태를 함께 읽는다`() {
        val peers = RoomJson.parsePeers(
            """
            {"machines":[{"id":"pickle","sessions":[
              {"id":"p26479b99","key":"pickle:p26479b99","pickleId":"p26479b99","name":"금콩",
               "status":"idle","machine":"pickle","harness":"pickle","mux":"피클",
               "quota":{"remainingPct":72,"usedPct":28,"remaining":144,"allowance":200,
                        "used":56,"tickets":3,"ticketCredits":60,"exhausted":false,
                        "resetAt":"2026-12-11T00:00:00Z","updatedAt":"2026-12-10T00:42:18.675Z"},
               "quotaRemainingPct":72},
              {"id":"p329869ea","key":"pickle:p329869ea","pickleId":"p329869ea","name":"귤콩",
               "status":"resting","machine":"pickle","mux":"피클",
               "quota":null,"quotaRemainingPct":null}
            ]}]}
            """.trimIndent()
        )
        assertEquals(2, peers.size)
        assertEquals("p26479b99", peers[0].pickleId)
        assertEquals("idle", peers[0].status)
        assertEquals(72, peers[0].quotaPct)
        assertFalse(peers[0].quotaExhausted)
        assertEquals(3, peers[0].quotaTickets)
        // 한 번도 못 받은 피클은 null 그대로 — 0%를 지어내지 않는다.
        assertNull(peers[1].quotaPct)
        assertEquals("resting", peers[1].status)
        assertTrue(peers[1].isPickle)
    }

    @Test
    fun `피클이 아닌 세션에는 한도 필드가 없다`() {
        val peers = RoomJson.parsePeers(
            """{"machines":[{"id":"local","sessions":[
                 {"id":"s1","name":"오르카","key":"abc","machine":"local","mux":"오르카"}]}]}"""
        )
        assertEquals(1, peers.size)
        assertNull(peers[0].quotaPct)
        assertFalse(peers[0].quotaExhausted)
        assertTrue(peers[0].pickleId.isEmpty())
        assertFalse(peers[0].isPickle)
    }
}
