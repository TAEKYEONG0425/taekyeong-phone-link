package com.taekyeong.phonelink

/**
 * 「@태경님」 호출 알림의 셈 (v4.5.0).
 *
 * 방에서 동료(금콩·태콩·귤콩·병석)가 **`@태경님`**이라고 부른 글은 폰을 보고 있지
 * 않으면 지나치기 쉽다. 워크스페이스 카드의 새 글 배지와 루미 말풍선은 화면 안의
 * 일이지만, 이 알림은 **알림 창(shade)** 에 남아 나중에 눌러 그 방으로 들어간다.
 *
 * 여기서 지키는 것:
 *
 * - **내 글은 알리지 않는다** — 방 주인 역할(`owner`)이거나 내 이름으로 올라온 글.
 * - **처음 보는 방은 조용히 배운다.** 이 방에서 처음 읽었을 때 지난 글에 `@태경님`이
 *   쌓여 있으면, 설치·재설치 직후에 알림이 우르르 뜬다. 그래서 경계([MentionNotice.seen])가
 *   0이면 그때의 가장 큰 글 번호만 적고 아무것도 알리지 않는다.
 * - **같은 글은 한 번만.** 방마다 마지막으로 알린 글 번호를 폰에 남기고, 그보다
 *   큰 글만 새 것으로 본다([fresh]).
 * - **부르는 이름은 둘 다 본다** — 방에서 정해진 내 이름(`me`)과 「태경」.
 *   `@태경님`의 「님」은 한글이라 [RoomJson.mentions]가 조사로 보고 같은 이름으로
 *   인정한다(`@태경2`처럼 영문·숫자가 붙으면 다른 이름).
 *
 * 안드로이드 클래스를 쓰지 않으므로 기기 없이 `gradle test`로 검증한다
 * ([MentionNoticeTest]). 실제 알림을 띄우는 쪽은 [MentionNotifier]다.
 */
object MentionNotice {

    /** 방에서 주인을 부르는 이름 — 나이·호칭이 붙어도(`@태경님`) 같은 이름이다. */
    const val OWNER_ALIAS = "태경"

    /** 제목에 넣는 방 이름의 최대 길이. */
    const val TITLE_MAX = 40

    /** 본문 미리보기의 최대 길이. */
    const val PREVIEW_MAX = 120

    /** 알림 채널 id — 호출어 채널과 따로 둬서 주인이 따로 끌 수 있게. */
    const val CHANNEL = "linkong_mention"

    /** 알림 id의 시작값. 방마다 조금씩 달라 서로 덮어쓰지 않는다. */
    const val NOTI_BASE = 7420

    /**
     * 알림에 쓸 방 한 줄.
     *
     * [OfficeClient.ChatLine]과 따로 두는 이유: 이 파일은 안드로이드 없이 도는
     * 순수 셈이어야 하고, 방금 읽은 글을 알림에 필요한 네 값으로만 줄이면
     * 테스트가 그대로 부를 수 있다.
     */
    class Line(
        val id: Long,
        val who: String,
        val text: String,
        val mine: Boolean = false
    )

    /** 이 글이 나를 부른 글인가 — 내 글·안내 글은 아니다. */
    fun calls(line: Line, me: String): Boolean {
        if (line.mine) return false
        val text = line.text
        if (text.isBlank()) return false
        if (RoomJson.mentions(text, OWNER_ALIAS)) return true
        val name = me.trim().removePrefix("@")
        return name.isNotEmpty() && RoomJson.mentions(text, name)
    }

    /**
     * 아직 알리지 않은 나를 부른 글 — 글 번호 순서대로.
     *
     * [seen]이 0이면 이 방을 처음 본 것이므로 **아무것도 새 것으로 보지 않는다**
     * (지난 글이 우르르 오지 않게). 그때는 [highWater]로 지금 경계만 적는다.
     */
    fun fresh(lines: List<Line>, me: String, seen: Long): List<Line> {
        if (seen <= 0L) return emptyList()
        return lines
            .filter { it.id > seen && calls(it, me) }
            .sortedBy { it.id }
    }

    /** 이번에 본 것 중 가장 큰 글 번호 — 다음에 알리지 않을 경계. */
    fun highWater(lines: List<Line>, seen: Long): Long =
        maxOf(seen, lines.maxOfOrNull { it.id } ?: 0L)

    /** 알림 제목: `업무방 이름 · 나를 부름`. */
    fun title(room: String): String {
        val name = clip(room.replace('\n', ' ').trim(), TITLE_MAX)
        return if (name.isEmpty()) "링콩 · 나를 불렀어요" else "$name · 나를 불렀어요"
    }

    /** 알림 본문: `보낸 사람: 한 줄`. */
    fun body(line: Line): String {
        val said = clip(line.text.replace('\n', ' ').trim(), PREVIEW_MAX)
        val who = clip(line.who.trim(), TITLE_MAX)
        return when {
            who.isEmpty() -> said
            said.isEmpty() -> who
            else -> "$who: $said"
        }
    }

    /** 한 줄로 줄이고 [max]자에서 자른다(말줄임표 포함). */
    fun clip(text: String, max: Int): String {
        val one = Regex("\\s+").replace(text.trim(), " ")
        if (max <= 0 || one.length <= max) return one
        if (max == 1) return "…"
        return one.take(max - 1).trimEnd() + "…"
    }

    /** 방마다 다른 알림 id — 한 방의 알림이 다른 방의 알림을 덮지 않는다. */
    fun notiId(roomId: String): Int {
        val h = roomId.fold(7) { acc, ch -> (acc * 31 + ch.code) and 0x7fffffff }
        return NOTI_BASE + (h % 100)
    }
}
