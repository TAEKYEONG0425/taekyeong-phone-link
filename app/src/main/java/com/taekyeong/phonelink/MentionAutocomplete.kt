package com.taekyeong.phonelink

/**
 * `@이름` 자동완성 (v5.0.8) — NORR 웹(TAEKYEONG0425/aigit PR #38, `01f272d`)의
 * 규칙을 「금콩」 앱의 네이티브 방 입력창(`etDetailDraft`·`etRoomDraft`)에 그대로
 * 옮긴 순수 로직이다.
 *
 * 안드로이드 클래스를 쓰지 않으므로 `app/src/test`의 JUnit 테스트가 기기 없이
 * 그대로 부를 수 있다. 화면을 그리는 쪽은 [MentionCandidate]를 받아 목록으로
 * 그리고, 고르면 [insert]의 결과로 입력칸을 바꾼다.
 *
 * 규칙(웹과 같음):
 *  - `@`는 문장 첫머리·공백·여는 괄호 바로 뒤에만 부른다.
 *  - 후보 순서: 이 방 참가자(짧은 이름, 중복 없이) → 전체·피클·all·모두 → 태경.
 *  - 치는 대로 걸러진다 — 부분 일치와 한글 초성(ㅌ → 태콩·태경, ㄱ → 금콩·귤콩·태경).
 *  - 이미 부른 이름은 초안의 나머지에서 빠지고, 군집 태그(전체 등)는 자기만 빠진다.
 *  - 고르면 `@<이름> ` — 뒤에 공백이 이미 있으면 겹쳐 넣지 않고 커서는 그 뒤.
 */
data class MentionCandidate(
    val handle: String,
    val shown: String = handle,
    /** 오른쪽에 작게 보여 줄 설명 — 군집 태그에만 있다. */
    val note: String = "",
    /** 전체·피클·all·모두·태경처럼 사람이 아닌 군집 이름. */
    val group: Boolean = false
)

/** 커서 앞의 `@질의` — [start]는 `@`의 자리, [end]는 커서. */
data class MentionQuery(
    val start: Int,
    val end: Int,
    val query: String
)

/** 이름을 넣은 결과 — 바뀐 글과 커서 자리. */
data class MentionInsert(
    val text: String,
    val cursor: Int
)

object MentionAutocomplete {

    /** 모두 부르기 — aigit 서버 `called()`가 all·모두·전체를 모두로 본다. */
    val GROUPS: List<String> = listOf("전체", "피클", "all", "모두")

    /** 방 주인(나)을 부르는 이름. */
    const val OWNER = "태경"

    /** 초성 19자 — 호환 자모(한글 키보드의 초성). */
    private const val JAMO = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"

    /** 입력 중 `@질의` — 문장 첫머리·공백·여는 괄호 바로 뒤의 `@` 하나. */
    private val TRIGGER = Regex("(^|[\\s(])@([^\\s@]*)\\z")

    /** 참가자 이름에서 짧은 이름만 — `병석 - Dot 브라우저` → `병석` (웹 `handle()`). */
    fun shortName(fullName: String): String =
        fullName.trim().substringBefore(" - ").trim()

    /**
     * `GET /api/rooms/{id}`의 `people[]`에서 부를 수 있는 참가자의 짧은 이름만
     * 남긴다 — 들어왔거나(`joined`) 초대된(`invited`) 사람. 나갔거나 응답 없는
     * 사람은 목록에서 뺀다(웹 `mnItems`와 같음).
     */
    fun participantNames(people: List<RoomPerson>): List<String> {
        val out = ArrayList<String>()
        for (p in people) {
            val state = p.state.trim().lowercase()
            if (state != "joined" && state != "invited") continue
            val h = shortName(p.name)
            if (h.isNotEmpty()) out.add(h)
        }
        return out
    }

    /** 군집 태그 오른쪽 설명 — 웹 `mnNote()`. */
    fun noteFor(handle: String): String = when (handle) {
        "피클" -> "피클 모두"
        OWNER -> "방 주인"
        else -> "모두 부르기"
    }

    /** 한 글자의 초성 — 한글 음절이 아니면 빈 문자열. */
    fun initialOf(ch: Char): String {
        val c = ch.code
        if (c < 0xAC00 || c > 0xD7A3) return ""
        return JAMO[((c - 0xAC00) / 588)].toString()
    }

    /**
     * 질의가 이름과 맞는가 — 대소문자 무시, 부분 일치, 단어 첫머리, 그리고
     * 한글 초성 첫 자모(ㅌ → 태콩·태경). 웹 `match()`와 같은 규칙.
     */
    fun matches(query: String, handle: String, shown: String = handle): Boolean {
        val q = query.lowercase()
        if (q.isEmpty()) return true
        val lo = handle.lowercase()
        val sh = shown.lowercase()
        val joined = "$lo $sh"
        val words = joined.split(Regex("[\\s\\-_.]+")).filter { it.isNotEmpty() }
        if (lo.startsWith(q) || sh.startsWith(q) || words.any { it.startsWith(q) } || joined.contains(q)) {
            return true
        }
        if (q[0].toString() in JAMO) {
            val all = handle + " " + shown
            return all.any { initialOf(it) == q[0].toString() }
        }
        return false
    }

    /**
     * 초안 나머지에 이미 `@이름`으로 부른 이름인가. 이름 뒤에 조사(님·에게·한테)
     * 나 문장부호·공백·끝이 올 때만 같은 이름으로 본다(웹 `used()`).
     */
    fun alreadyMentioned(handle: String, rest: String): Boolean {
        if (handle.isEmpty()) return false
        val escaped = Regex.escape(handle)
        val pattern = Regex("(^|[\\s(])@$escaped(?=\\z|[\\s.,!?:;)]|님|에게|한테)", RegexOption.IGNORE_CASE)
        return pattern.containsMatchIn(rest)
    }

    /**
     * 지금 질의와 초안 나머지로 후보 목록을 만든다.
     *
     * [participants]는 참가자의 짧거나 긴 이름이 모두 될 수 있다([shortName]을
     * 거친다). 순서는 웹과 같이 참가자 먼저, 그다음 `전체·피클·all·모두·태경`.
     * 이름이 겹치면(참가자에 `태경`이 있거나 `금콩 - 둘째`가 있을 때) 한 번만 넣는다.
     */
    fun candidates(query: String, participants: List<String>, rest: String): List<MentionCandidate> {
        val used = HashSet<String>()
        val out = ArrayList<MentionCandidate>()
        for (full in participants) {
            val h = shortName(full)
            if (h.isEmpty()) continue
            val key = h.lowercase()
            if (!used.add(key)) continue
            if (alreadyMentioned(h, rest)) continue
            if (!matches(query, h, h)) continue
            out.add(MentionCandidate(handle = h, shown = h, note = "", group = false))
        }
        for (h in GROUPS + OWNER) {
            val key = h.lowercase()
            if (used.contains(key)) continue
            if (alreadyMentioned(h, rest)) continue
            if (!matches(query, h, h)) continue
            out.add(MentionCandidate(handle = h, shown = h, note = noteFor(h), group = true))
        }
        return out
    }

    /**
     * 커서 앞 텍스트에서 `@질의`를 찾는다. 커서가 글 끝·중간 어디든 자리 기준으로
     * 본다. `@`가 낱말 가운데(`abc@`)이거나 질의 뒤에 공백이 들어오면 null —
     * 그때 팝업이 닫힌다.
     */
    fun detect(text: String, cursor: Int): MentionQuery? {
        val c = cursor.coerceIn(0, text.length)
        val before = text.substring(0, c)
        val m = TRIGGER.find(before) ?: return null
        val q = m.groupValues[2]
        val start = c - q.length - 1
        if (start < 0) return null
        return MentionQuery(start, c, q)
    }

    /**
     * 이미 부른 이름을 찾을 초안 나머지 — 웹 `mnItems`가 받는 `rest`와 같다.
     * 지금 치고 있는 `@질의` 자리를 공백 하나로 갈아 끼운 나머지 전체다.
     */
    fun restOf(text: String, start: Int, end: Int): String {
        val s = start.coerceIn(0, text.length)
        val e = end.coerceIn(s, text.length)
        return text.substring(0, s) + " " + text.substring(e)
    }

    /**
     * 이름을 넣은 결과. `[start, end)`의 `@질의`를 `@<handle> `로 바꾸고, 커서
     * 뒤에 공백이 이미 있으면 그 공백을 하나 지워 공백이 겹치지 않게 한다.
     * 커서는 넣은 글자 바로 뒤(공백 다음).
     */
    fun insert(text: String, start: Int, end: Int, handle: String): MentionInsert {
        val s = start.coerceIn(0, text.length)
        val e = end.coerceIn(s, text.length)
        val after = text.substring(e)
        val tail = if (after.startsWith(" ")) after.substring(1) else after
        val ins = "@" + handle + " "
        val out = text.substring(0, s) + ins + tail
        return MentionInsert(out, s + ins.length)
    }

    /**
     * 입력칸에 적용할 조각 — `[start, replaceEnd)`를 [replacement]로 갈아 끼우면
     * [insert]와 같은 글이 된다. IME 조합 구간을 통째로 다시 쓰지 않고 필요한
     * 자리만 바꾸기 위해 나눠 둔다.
     */
    fun replacement(text: String, start: Int, end: Int, handle: String): Triple<Int, Int, String> {
        val s = start.coerceIn(0, text.length)
        val e = end.coerceIn(s, text.length)
        val after = text.substring(e)
        val replaceEnd = if (after.startsWith(" ")) e + 1 else e
        return Triple(s, replaceEnd, "@" + handle + " ")
    }
}
