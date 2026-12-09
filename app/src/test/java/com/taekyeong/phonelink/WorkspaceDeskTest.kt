package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/**
 * `Pickle Desk` 스타일 워크스페이스의 순수 부분 테스트 (v4.4.3).
 *
 * 기기가 필요 없다 — [DeskSpeakers]·[DeskAvatar]·[DeskFont]·[DeskColumns]·
 * [DeskFilter]·[DeskAgent]은 안드로이드 클래스를 쓰지 않는다.
 *
 *     gradle test
 *
 * 지켜야 할 것:
 * - 채팅창에서 **누가 쓴 글인지** 색과 아바타로 갈릴 것(금콩 초록·태콩 하늘·
 *   귤콩 분홍, 병석은 🤖/원래 아바타)
 * - 아바타는 **https만** 열 것(`http:`·`javascript:`·`data:` 차단)
 * - 글자 크기·열 수·상태 필터·연결 배지가 정해진 규칙대로일 것
 * - 배지에 **지어낸 %**가 없을 것
 */
class WorkspaceDeskTest {

    // ------------------------------------------------------ 화자 아바타·색

    @Test
    fun `금콩은 초록 원형 배지에 피클`() {
        val s = DeskSpeakers.of("금콩")
        assertEquals(0xFF16A34A.toInt(), s.color)
        assertEquals(DeskSpeakers.PICKLE, s.label)
        assertEquals("금콩", s.name)
        assertFalse(s.mine)
    }

    @Test
    fun `태콩은 하늘색 원형 배지에 피클`() {
        val s = DeskSpeakers.of("태콩")
        assertEquals(0xFF0EA5E9.toInt(), s.color)
        assertEquals(DeskSpeakers.PICKLE, s.label)
    }

    @Test
    fun `귤콩은 분홍색 원형 배지에 피클`() {
        val s = DeskSpeakers.of("귤콩")
        assertEquals(0xFFEC4899.toInt(), s.color)
        assertEquals(DeskSpeakers.PICKLE, s.label)
    }

    @Test
    fun `태경과 태콩은 다른 사람이다`() {
        val taekong = DeskSpeakers.of("태콩")
        val taegyeong = DeskSpeakers.of("태경")
        assertTrue(taekong.color != taegyeong.color || taekong.label != taegyeong.label)
    }

    @Test
    fun `병석과 닷은 원래 닷 아바타와 같은 로봇 색`() {
        for (name in listOf("병석", "닷")) {
            val s = DeskSpeakers.of(name)
            assertEquals("🤖", s.label)
            assertEquals(0xFF2563EB.toInt(), s.color)
        }
    }

    @Test
    fun `내 글은 나 이고 다른 색`() {
        val me = DeskSpeakers.of("태경", mine = true)
        assertEquals("나", me.name)
        assertTrue(me.mine)
        assertTrue(me.color != DeskSpeakers.GREEN)
        val ownerByRole = DeskSpeakers.of("아무개", mine = true)
        assertEquals("나", ownerByRole.name)
    }

    @Test
    fun `이름을 모르면 첫 글자와 이름마다 같은 색`() {
        val a1 = DeskSpeakers.of("민수")
        val a2 = DeskSpeakers.of("민수")
        val b = DeskSpeakers.of("지혜")
        assertEquals("민", a1.label)
        assertEquals(a1.color, a2.color)
        assertEquals(a1.badge, a2.badge)
        // 이름이 다르면 색도 갈릴 가능성이 높다(해시) — 적어도 같은 색을 강제하지 않는다.
        assertEquals(1, a1.label.length)
        assertEquals(1, b.label.length)
    }

    @Test
    fun `시스템 안내도 아바타를 가진다`() {
        assertEquals("⚙️", DeskSpeakers.of("안내", role = "system").label)
        assertEquals("⚙️", DeskSpeakers.of("시스템").label)
    }

    @Test
    fun `말풍선 머리는 이름과 시각`() {
        assertEquals(
            "금콩 · 02:46",
            DeskSpeakers.head(DeskSpeakers.of("금콩"), "02:46")
        )
        assertEquals("금콩", DeskSpeakers.head(DeskSpeakers.of("금콩"), ""))
        assertEquals("02:46", DeskSpeakers.head(DeskSpeakers.of(""), "02:46"))
    }

    // ------------------------------------------------------- avatar_url 해결

    @Test
    fun `상대 경로는 방 주소와 결합한다`() {
        assertEquals(
            "https://office.example.com/api/media/a.png",
            DeskAvatar.resolve("https://office.example.com", "/api/media/a.png")
        )
    }

    @Test
    fun `절대 https 주소는 그대로`() {
        assertEquals(
            "https://cdn.example.com/a.png",
            DeskAvatar.resolve("https://office.example.com", "https://cdn.example.com/a.png")
        )
    }

    @Test
    fun `슬래시 둘은 https로`() {
        assertEquals(
            "https://cdn.example.com/a.png",
            DeskAvatar.resolve("https://office.example.com", "//cdn.example.com/a.png")
        )
    }

    @Test
    fun `http와 위험한 스킴은 열지 않는다`() {
        val base = "https://office.example.com"
        assertNull(DeskAvatar.resolve(base, "http://office.example.com/a.png"))
        assertNull(DeskAvatar.resolve(base, "javascript:alert(1)"))
        assertNull(DeskAvatar.resolve(base, "data:image/png;base64,AAAA"))
        assertNull(DeskAvatar.resolve(base, "file:///etc/passwd"))
        assertNull(DeskAvatar.resolve(base, ""))
        assertNull(DeskAvatar.resolve(base, "   "))
        // 방 주소가 http면 상대 경로를 절대 주소로 만들 수 없다.
        assertNull(DeskAvatar.resolve("http://office.example.com", "/api/media/a.png"))
    }

    @Test
    fun `빈 방 주소로는 상대 경로를 만들지 않는다`() {
        assertNull(DeskAvatar.resolve("", "/api/media/a.png"))
        assertNull(DeskAvatar.resolve("", "a.png"))
    }

    @Test
    fun `경로가 있는 방 주소도 결합한다`() {
        assertEquals(
            "https://office.example.com/linkong/api/media/a.png",
            DeskAvatar.resolve("https://office.example.com/linkong/", "/api/media/a.png")
        )
    }

    // ------------------------------------------------------------ 글자 크기

    @Test
    fun `글자 크기는 기본 15`() {
        assertEquals(15, DeskFont.DEFAULT)
        assertEquals("15", DeskFont.label(15))
    }

    @Test
    fun `글자 크기는 12에서 22로 자른다`() {
        assertEquals(12, DeskFont.clamp(1))
        assertEquals(22, DeskFont.clamp(99))
        assertEquals(18, DeskFont.clamp(18))
    }

    @Test
    fun `가 더하기와 빼기는 14에서 20 사이`() {
        assertEquals(16, DeskFont.step(15, 1))
        assertEquals(14, DeskFont.step(15, -1))
        assertEquals(20, DeskFont.step(20, 1))
        assertEquals(14, DeskFont.step(14, -1))
        assertFalse(DeskFont.canUp(20))
        assertTrue(DeskFont.canUp(19))
        assertFalse(DeskFont.canDown(14))
        assertTrue(DeskFont.canDown(15))
    }

    // -------------------------------------------------------------- 열 수

    @Test
    fun `열 수 자동은 너비 규칙`() {
        assertEquals(1, DeskColumns.count(DeskColumns.AUTO, 411, 3))
        assertEquals(2, DeskColumns.count(DeskColumns.AUTO, 674, 3))
        assertEquals(3, DeskColumns.count(DeskColumns.AUTO, 1200, 3))
        // 방이 하나면 자동은 1열(v4.4.2 규칙 그대로)
        assertEquals(1, DeskColumns.count(DeskColumns.AUTO, 1200, 1))
    }

    @Test
    fun `열 수를 손으로 고르면 규칙을 이긴다`() {
        assertEquals(2, DeskColumns.count("2", 411, 1))
        assertEquals(3, DeskColumns.count("3", 411, 5))
        assertEquals(1, DeskColumns.count("1", 1200, 5))
        assertEquals("3열", DeskColumns.label("3"))
        assertEquals("자동", DeskColumns.label("망가진 값"))
        assertEquals(DeskColumns.AUTO, DeskColumns.normalize("망가진 값"))
    }

    // -------------------------------------------------------- 상태 필터

    @Test
    fun `읽지 않은 글이 있으면 진행 중`() {
        val now = 1_000_000_000L
        assertEquals(RoomStatus.ACTIVE, DeskFilter.status(2, null, now))
        assertEquals(RoomStatus.WAITING, DeskFilter.status(0, null, now))
    }

    @Test
    fun `10분 안에 글이 오갔으면 진행 중`() {
        val now = 1_000_000_000L
        assertEquals(
            RoomStatus.ACTIVE,
            DeskFilter.status(0, now - DeskFilter.FRESH_MS + 1_000L, now)
        )
        assertEquals(
            RoomStatus.WAITING,
            DeskFilter.status(0, now - DeskFilter.FRESH_MS - 1_000L, now)
        )
    }

    @Test
    fun `필터는 고른 상태만 남긴다`() {
        assertTrue(DeskFilter.matches("전체", RoomStatus.ACTIVE))
        assertTrue(DeskFilter.matches("전체", RoomStatus.WAITING))
        assertTrue(DeskFilter.matches("진행 중", RoomStatus.ACTIVE))
        assertFalse(DeskFilter.matches("진행 중", RoomStatus.WAITING))
        assertTrue(DeskFilter.matches("대기", RoomStatus.WAITING))
        assertFalse(DeskFilter.matches("대기", RoomStatus.ACTIVE))
        // 모르는 값은 전체로.
        assertEquals(DeskFilter.ALL, DeskFilter.normalize("아무거나"))
        assertTrue(DeskFilter.matches("아무거나", RoomStatus.WAITING))
    }

    @Test
    fun `상태 점 색`() {
        assertEquals(0xFF16A34A.toInt(), DeskFilter.dotColor(RoomStatus.ACTIVE))
        assertEquals(0xFF94A3B8.toInt(), DeskFilter.dotColor(RoomStatus.WAITING))
    }

    // ------------------------------------------------------- 에이전트 배지

    @Test
    fun `연결된 방은 연결됨`() {
        val b = DeskAgent.badge(null, 3)
        assertEquals("연결됨", b.text)
        assertFalse(b.text.contains("%"))
    }

    @Test
    fun `읽지 못한 방은 연결 오류`() {
        assertEquals("연결 오류", DeskAgent.badge("HTTP 500", 0).text)
    }

    @Test
    fun `글이 없으면 확인 중`() {
        assertEquals("확인 중", DeskAgent.badge(null, 0).text)
    }

    @Test
    fun `한도 소진 보고를 읽어 낸다`() {
        assertTrue(DeskAgent.reportsQuota(listOf("이번 주 사용 한도 소진되었습니다")))
        assertTrue(DeskAgent.reportsQuota(listOf("Quota exceeded, try later")))
        assertFalse(DeskAgent.reportsQuota(listOf("한도 안에서 처리했습니다")))
        assertFalse(DeskAgent.reportsQuota(emptyList()))
    }

    @Test
    fun `방 카드 배지는 연결 상태만`() {
        assertEquals("연결됨", DeskAgent.badge(null, 1).text)
        assertEquals("연결 오류", DeskAgent.badge("HTTP 500", 0).text)
        assertEquals("확인 중", DeskAgent.badge(null, 0).text)
    }

    @Test
    fun `어떤 배지에도 지어낸 퍼센트가 없다`() {
        val badges = listOf(
            DeskAgent.badge(null, 5),
            DeskAgent.badge("실패", 0),
            DeskAgent.badge(null, 0)
        )
        for (b in badges) assertFalse(b.text, b.text.contains("%"))
    }

    // ------------------------------------------------ 워크스페이스 홈 사용량

    @Test
    fun `홈 사용량 줄은 오늘 토큰과 예상 금액`() {
        val tokens = DeskUsage.tokensLine(1200, 345)
        assertTrue(tokens, tokens.contains("1,545"))
        assertTrue(tokens, tokens.contains("Gemini 오늘"))
        val cost = DeskUsage.costLine(1_000_000)
        assertTrue(cost, cost.contains("원"))
        assertTrue(cost, cost.contains("무료 티어면 0원"))
    }

    @Test
    fun `남은 한도는 조회 미지원으로 적고 퍼센트를 지어내지 않는다`() {
        val line = DeskUsage.quotaLine(0)
        assertEquals(DeskUsage.NO_QUOTA, line)
        assertFalse(line.contains("%"))
        val withReport = DeskUsage.quotaLine(2)
        assertTrue(withReport.contains("한도 소진 보고 2곳"))
        assertFalse(withReport.contains("%"))
    }

    // ------------------------------------------------ 방 카드 상태(한도는 홈에서)

    @Test
    fun `방 카드에는 방별 한도 배지를 달지 않는다`() {
        // 대표님 정정: 방마다 한도를 달지 않고 워크스페이스 홈에서 한눈에 본다.
        val badge = DeskAgent.badge(null, 3)
        assertEquals("연결됨", badge.text)
        assertFalse(badge.text.contains("한도"))
        assertFalse(badge.text.contains("%"))
    }

    // -------------------------------------------------------------- 시각

    @Test
    fun `서버 시각을 밀리초로 읽는다`() {
        val zone = ZoneId.of("Asia/Seoul")
        val a = DeskTime.epochOf("2026-12-10T03:20:11Z", zone)
        assertNotNull(a)
        val b = DeskTime.epochOf("2026-12-10T12:20:11+09:00", zone)
        assertEquals(a, b)
        assertEquals(a, DeskTime.epochOf("2026-12-10 12:20:11", zone))
        assertEquals(a, DeskTime.epochOf("2026-12-10T12:20:11", zone))
    }

    @Test
    fun `알아볼 수 없는 시각은 null`() {
        assertNull(DeskTime.epochOf(""))
        assertNull(DeskTime.epochOf("어제"))
    }

    // ------------------------------------------------------------- 사이드바

    @Test
    fun `사이드바는 600dp부터`() {
        assertFalse(DeskSidebar.shows(411))
        assertFalse(DeskSidebar.shows(599))
        assertTrue(DeskSidebar.shows(600))
        assertTrue(DeskSidebar.shows(842))
    }
}
