package com.taekyeong.phonelink

import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * `Pickle Desk` 스타일 워크스페이스의 **순수한 부분** (v4.4.3).
 *
 * 화자 아바타(이모지·색), `avatar_url` 주소 해결, 글자 크기, 열 수 선택, 상태
 * 필터, 에이전트 연결 배지 — 안드로이드 화면·네트워크를 빼고도 셈할 수 있는
 * 것만 모아 두었다. 그래서 기기 없이 `gradle test`로 검증한다([WorkspaceDeskTest]).
 *
 * 여기서 색과 이모지를 정해 두는 이유: 채팅창에서 **누가 쓴 글인지**가 색과
 * 아바타 하나로 읽혀야 한다. 같은 이름은 언제나 같은 색이어야 하고(이름 해시),
 * 대표님이 정한 이름은 폰·테마와 상관없이 늘 같은 색이어야 한다.
 */
class DeskSpeaker(
    /** 원형 배지에 넣는 글자 — 이모지, 없으면 이름 첫 글자. */
    val label: String,
    /** 이름·배지 글자색(진한 색). */
    val color: Int,
    /** 원형 배지 바탕색. */
    val badge: Int,
    /** 말풍선 머리에 쓰는 이름. 내 글이면 `나`. */
    val name: String,
    /** 이 폰 주인의 글인가. */
    val mine: Boolean = false
)

/**
 * 화자 이름 → 아바타·색 (v4.4.3).
 *
 * 대표님 지정(2026-12-10): 금콩 초록 `#16A34A`, 태콩 하늘 `#0EA5E9`, 귤콩 분홍
 * `#EC4899` — 셋 다 피클 이모지 🥒를 쓰고 **색으로** 갈린다. 병석(닷)은 원래
 * 닷 아바타(`avatar_url`)가 먼저이고, 없을 때만 🤖 + `#2563EB`로 돌아온다.
 * 내 글은 🧑‍💻 · `나`.
 */
object DeskSpeakers {

    const val GREEN = 0xFF16A34A.toInt()
    const val SKY = 0xFF0EA5E9.toInt()
    const val PINK = 0xFFEC4899.toInt()
    const val BLUE = 0xFF2563EB.toInt()
    const val SLATE = 0xFF334155.toInt()
    const val AMBER = 0xFFD97706.toInt()
    const val GREY = 0xFF64748B.toInt()

    /** 피클 셋이 함께 쓰는 이모지 — 색이 이름을 가른다. */
    const val PICKLE = "🥒"

    /** 이름을 모를 때 돌려주는 색 8가지(바탕, 글자). 이름 해시로 고른다. */
    private val PALETTE = arrayOf(
        intArrayOf(0xFFDBEAFE.toInt(), 0xFF1D4ED8.toInt()),
        intArrayOf(0xFFFEF3C7.toInt(), 0xFFB45309.toInt()),
        intArrayOf(0xFFDCFCE7.toInt(), 0xFF15803D.toInt()),
        intArrayOf(0xFFFEE2E2.toInt(), 0xFFB91C1C.toInt()),
        intArrayOf(0xFFEDE9FE.toInt(), 0xFF6D28D9.toInt()),
        intArrayOf(0xFFCFFAFE.toInt(), 0xFF0E7490.toInt()),
        intArrayOf(0xFFFFE4E6.toInt(), 0xFFBE123C.toInt()),
        intArrayOf(0xFFE2E8F0.toInt(), 0xFF334155.toInt())
    )

    /** 이름 하나의 아바타. [mine]이면 이름과 상관없이 `나`. */
    fun of(who: String, mine: Boolean = false, role: String = ""): DeskSpeaker {
        if (mine) return DeskSpeaker("🧑‍💻", SLATE, 0xFFE2E8F0.toInt(), "나", true)
        val n = who.trim()
        val low = n.lowercase()
        if (n.isEmpty()) return DeskSpeaker("⚙️", GREY, 0xFFF1F5F9.toInt(), "", false)
        // 이름이 겹칠 수 있으니 좁은 이름(태콩)부터 — `태경`과 `태콩`은 다른 사람이다.
        return when {
            n.contains("금콩") -> DeskSpeaker(PICKLE, GREEN, 0xFFDCFCE7.toInt(), n)
            n.contains("태콩") -> DeskSpeaker(PICKLE, SKY, 0xFFE0F2FE.toInt(), n)
            n.contains("귤콩") -> DeskSpeaker(PICKLE, PINK, 0xFFFCE7F3.toInt(), n)
            n.contains("병석") || n == "닷" || n.startsWith("닷") || low == "dot" ->
                DeskSpeaker("🤖", BLUE, 0xFFDBEAFE.toInt(), n)
            n.contains("키링") || low == "keyring" -> DeskSpeaker("🔑", AMBER, 0xFFFEF3C7.toInt(), n)
            role.equals("system", true) || n.contains("시스템") || low == "system" ->
                DeskSpeaker("⚙️", GREY, 0xFFF1F5F9.toInt(), n)
            else -> {
                val p = PALETTE[(n.hashCode() and 0x7FFFFFFF) % PALETTE.size]
                DeskSpeaker(n.take(1), p[1], p[0], n)
            }
        }
    }

    /** 말풍선 머리: `금콩 · 02:46`. 이름이 없으면 시간만. */
    fun head(speaker: DeskSpeaker, hhmm: String): String = when {
        speaker.name.isEmpty() -> hhmm
        hhmm.isEmpty() -> speaker.name
        else -> speaker.name + " · " + hhmm
    }
}

/**
 * `avatar_url` → 실제로 열어도 되는 주소 (v4.4.3).
 *
 * 방 API는 상대 경로(`/api/media/…`)를 준다. 방 주소와 결합해 절대 주소로
 * 만들되 **https만** 돌려준다 — `http://`, `javascript:`, `data:`, `file:`은
 * null이다. 아바타는 남이 올린 파일이라, 스킴 하나로 WebView·파일 접근이 열리면
 * 안 된다.
 */
object DeskAvatar {

    /** [raw]를 [baseUrl] 기준 절대 https 주소로. 안전하지 않거나 비면 null. */
    fun resolve(baseUrl: String, raw: String): String? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        if (t.any { it.isWhitespace() }) return null
        val base = baseUrl.trim().trimEnd('/')
        val absolute = when {
            t.startsWith("https://") -> t
            t.startsWith("//") -> "https:$t"
            t.startsWith("/") -> if (base.startsWith("https://")) base + t else return null
            // `http:`, `javascript:`, `data:`, `file:`, `mailto:` — 다른 스킴은 열지 않는다.
            t.contains(':') -> return null
            else -> if (base.startsWith("https://")) "$base/$t" else return null
        }
        if (!absolute.startsWith("https://")) return null
        val host = absolute.removePrefix("https://")
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
        if (host.isEmpty() || host.startsWith(":")) return null
        return absolute
    }
}

/** 글자 크기 — 도구 모음 `가 -` · `가 +` (v4.4.3). */
object DeskFont {

    /** 처음 열었을 때의 본문 크기(sp). */
    const val DEFAULT = 15

    /** 저장값이 망가져도 이 밖으로는 나가지 않는다. */
    const val MIN = 12
    const val MAX = 22

    /** 버튼으로 실제로 오갈 수 있는 범위 — 14~20. */
    const val STEP_MIN = 14
    const val STEP_MAX = 20

    fun clamp(value: Int): Int = value.coerceIn(MIN, MAX)

    /** 한 단계. 14~20 사이에서만 움직인다. */
    fun step(value: Int, delta: Int): Int = (clamp(value) + delta).coerceIn(STEP_MIN, STEP_MAX)

    fun canDown(value: Int): Boolean = clamp(value) > STEP_MIN

    fun canUp(value: Int): Boolean = clamp(value) < STEP_MAX

    fun label(value: Int): String = clamp(value).toString()
}

/**
 * 열 수 선택 — `자동` / `1열` / `2열` / `3열` (v4.4.3).
 *
 * 자동이면 v4.4.0의 너비 규칙([WorkspaceLayout.columnsFor]) 그대로이고, 손으로
 * 고르면 그 값이 규칙을 이긴다(방이 하나여도 2열을 고를 수 있다).
 */
object DeskColumns {

    const val AUTO = "auto"

    val KEYS = listOf(AUTO, "1", "2", "3")

    fun normalize(value: String): String {
        val v = value.trim()
        return if (v in KEYS) v else AUTO
    }

    fun label(value: String): String = when (normalize(value)) {
        "1" -> "1열"
        "2" -> "2열"
        "3" -> "3열"
        else -> "자동"
    }

    /** 손으로 고른 열 수. 자동이면 null. */
    fun manual(value: String): Int? = when (normalize(value)) {
        "1" -> 1
        "2" -> 2
        "3" -> 3
        else -> null
    }

    fun count(value: String, widthDp: Int, roomCount: Int): Int =
        manual(value) ?: WorkspaceLayout.columnsFor(widthDp, roomCount)
}

/** 방 하나의 지금 상태 — 목록 점·필터가 쓴다. */
enum class RoomStatus { ACTIVE, WAITING }

/**
 * 상태 필터 — `전체` / `진행 중` / `대기` (v4.4.3).
 *
 * `진행 중`은 **읽지 않은 글이 있거나 10분 안에 글이 오간 방**이다. 서버가
 * 주는 `unread`와 `lastAt`만 보므로, 화면이 스스로 지어낸 상태는 없다.
 */
object DeskFilter {

    const val ALL = "전체"
    const val ACTIVE = "진행 중"
    const val WAITING = "대기"

    val CHOICES = listOf(ALL, ACTIVE, WAITING)

    /** 이 시간 안에 글이 오갔으면 진행 중으로 본다. */
    const val FRESH_MS = 10 * 60 * 1000L

    fun normalize(value: String): String {
        val v = value.trim()
        return if (v in CHOICES) v else ALL
    }

    /** [unread]가 있으면 진행 중, 없으면 [lastAt]이 최근인지로 가른다. */
    fun status(unread: Int, lastAt: Long?, now: Long): RoomStatus {
        if (unread > 0) return RoomStatus.ACTIVE
        if (lastAt != null && lastAt > 0L && now - lastAt <= FRESH_MS) return RoomStatus.ACTIVE
        return RoomStatus.WAITING
    }

    fun matches(filter: String, status: RoomStatus): Boolean = when (normalize(filter)) {
        ACTIVE -> status == RoomStatus.ACTIVE
        WAITING -> status == RoomStatus.WAITING
        else -> true
    }

    fun dotColor(status: RoomStatus): Int =
        if (status == RoomStatus.ACTIVE) 0xFF16A34A.toInt() else 0xFF94A3B8.toInt()

    fun label(status: RoomStatus): String =
        if (status == RoomStatus.ACTIVE) ACTIVE else WAITING
}

/**
 * 카드 머리의 **에이전트 연결 배지** (v4.4.3).
 *
 * 바깥 계정(Pickle·부이·GPT)의 사용률은 이 폰이 알 수 없다 — 그런 `36%` 같은
 * 숫자는 지어낸 값이므로 절대 쓰지 않는다. 여기서는 방을 마지막으로 읽은
 * 결과([error])와 최근 글에 **한도 소진 보고가 있는지**만 배지로 만든다.
 */
class DeskBadge(val text: String, val color: Int, val bg: Int)

object DeskAgent {

    private val QUOTA_HINT = listOf("한도", "쿼터", "quota", "rate limit", "사용량 초과")
    private val QUOTA_END = listOf("소진", "초과", "다 썼", "남지 않", "닿았", "reached", "exceeded", "429")

    /** 이 글들이 한도 소진을 보고하는가. */
    fun reportsQuota(texts: List<String>): Boolean = texts.any { text ->
        val low = text.lowercase()
        QUOTA_HINT.any { low.contains(it) } && QUOTA_END.any { low.contains(it) }
    }

    /**
     * 카드 머리의 상태 — 연결 오류 / 연결됨 / 확인 중.
     *
     * 방 카드에는 사용량·한도를 달지 않는다(워크스페이스 홈에서 한 번에 본다).
     * 카드는 **이 방이 지금 읽히는가**만 말한다.
     */
    fun badge(error: String?, lines: Int): DeskBadge = when {
        error != null && error.isNotBlank() ->
            DeskBadge("연결 오류", 0xFFB91C1C.toInt(), 0xFFFEE2E2.toInt())
        lines > 0 ->
            DeskBadge("연결됨", 0xFF15803D.toInt(), 0xFFDCFCE7.toInt())
        else ->
            DeskBadge("확인 중", 0xFF64748B.toInt(), 0xFFF1F5F9.toInt())
    }
}

/**
 * 워크스페이스 **홈**의 사용량·한도 요약 (v4.4.3).
 *
 * 방마다 따로 달지 않고, 왼쪽 사이드바·상단 바 한 곳에서 오늘의 Gemini 사용량을
 * 한눈에 본다. 이 폰이 아는 것은 자기 키로 받은 응답의 토큰 수뿐이라, 남은
 * 한도(쿼터)는 조회할 길이 없다 — `36%`처럼 지어낸 숫자 대신 `한도 조회 미지원`
 * 이라고 적는다. 무료 티어면 실제 청구는 0원이라는 것도 같이 말한다.
 */
object DeskUsage {

    const val NO_QUOTA = "한도 조회 미지원"

    /** 사이드바 계정 카드의 둘째 줄 — `예상 1,234원 · 무료 티어면 0원`. */
    fun costLine(microUsd: Long): String =
        "예상 " + Usage.krwText(microUsd.coerceAtLeast(0L)) + " · 무료 티어면 0원"

    /** 첫째 줄 — `Gemini 오늘 12,345 토큰`. */
    fun tokensLine(inTokens: Long, outTokens: Long): String {
        val tokens = inTokens.coerceAtLeast(0L) + outTokens.coerceAtLeast(0L)
        return "Gemini 오늘 " + Usage.tokensText(tokens) + "토큰"
    }

    /**
     * 셋째 줄. 방에서 한도 소진 보고가 보이면 그 수도 같이 적고(방 이름 없이),
     * 아니면 조회 미지원만.
     */
    fun quotaLine(quotaRooms: Int): String =
        if (quotaRooms > 0) NO_QUOTA + " · 한도 소진 보고 " + quotaRooms + "곳"
        else NO_QUOTA
}

/** 서버 시각 문자열 → 밀리초. 알아볼 수 없으면 null. */
object DeskTime {

    fun epochOf(raw: String, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        val attempts = arrayOf<() -> Long>(
            { Instant.parse(t).toEpochMilli() },
            { OffsetDateTime.parse(t).toInstant().toEpochMilli() },
            { LocalDateTime.parse(t).atZone(zone).toInstant().toEpochMilli() },
            { LocalDateTime.parse(t.replace(' ', 'T')).atZone(zone).toInstant().toEpochMilli() }
        )
        for (attempt in attempts) {
            try {
                return attempt()
            } catch (ignored: Exception) {
                // 다음 모양으로
            }
        }
        return null
    }
}

/** 카드·대화방이 한 번에 그리는 대화 줄 수 (v4.4.3). */
object DeskChat {

    /** 카드 대화창 — 최근 15줄을 담고 그 안에서 스크롤한다. */
    const val CARD_LINES = 15

    /** 카드 대화창의 높이(dp) — 12~15줄이 보이고 나머지는 스크롤. */
    const val CARD_HEIGHT_DP = 208
}

/** 사이드바가 설 화면 너비 — 넓은 화면(폰 펼침·태블릿)에서만. */
object DeskSidebar {

    const val MIN_WIDTH_DP = 600
    const val WIDTH_DP = 178

    fun shows(widthDp: Int): Boolean = widthDp >= MIN_WIDTH_DP
}
