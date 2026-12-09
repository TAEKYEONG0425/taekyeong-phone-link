package com.taekyeong.phonelink

import org.json.JSONObject

/**
 * 멀티 AI 워크스페이스의 **순수한 부분** (v4.4.0).
 *
 * 방 카드의 열 수, 방별 초안, 방별 요청 간격, 카드에 쓰는 한 줄 문구 — 안드로이드
 * 화면·네트워크를 빼고도 셈할 수 있는 것만 모아 두었다. 그래서 기기 없이
 * `gradle test`로 검증한다([WorkspaceTest]).
 *
 * 방마다 따로 두는 이유는 하나다: 여러 방을 한 화면에서 동시에 읽고 쓰므로,
 * 한 방의 초안·커서·쿨다운이 다른 방으로 새면 주인의 글이 엉뚱한 방에 올라가거나
 * 화면이 4초 전역 쿨다운에 막힌다.
 */
object WorkspaceLayout {

    /** 폴드7 펼침처럼 600dp를 넘으면 방 두 개를 나란히. */
    const val TWO_COLUMN_MIN_DP = 600

    /** 태블릿처럼 1000dp를 넘으면 세 개. */
    const val THREE_COLUMN_MIN_DP = 1000

    /** 화면 너비(dp) → 열 수. 1열은 접힌 폰, 2열은 펼친 폴드, 3열은 태블릿. */
    fun columnsFor(widthDp: Int): Int = when {
        widthDp >= THREE_COLUMN_MIN_DP -> 3
        widthDp >= TWO_COLUMN_MIN_DP -> 2
        else -> 1
    }

    /**
     * 방 개수까지 본 열 수 (v4.4.2).
     *
     * 방이 **하나뿐**이면 화면이 아무리 넓어도 1열이다. 폴드7을 펼치면 2열이 되어
     * 카드 한 장이 왼쪽 반만 차지하고 오른쪽이 비었는데, 채울 방이 없으니 그 한
     * 칸이 화면 폭을 다 쓰는 편이 읽기 좋다. 방이 둘 이상이면 너비 규칙 그대로다.
     */
    fun columnsFor(widthDp: Int, roomCount: Int): Int =
        if (roomCount == 1) 1 else columnsFor(widthDp)

    /**
     * 카드를 열에 나눠 담는다. 읽는 순서가 화면 순서(왼쪽 위 → 오른쪽 아래)와
     * 같도록 위에서 아래로 채운다. 2열·방 5개면 1열에 3개, 2열에 2개다.
     */
    fun distribute(roomIds: List<String>, columns: Int): List<List<String>> {
        val n = columns.coerceIn(1, 3)
        if (n == 1) return listOf(roomIds)
        if (roomIds.isEmpty()) return List(n) { emptyList() }
        val per = (roomIds.size + n - 1) / n
        return (0 until n).map { i -> roomIds.drop(i * per).take(per) }
    }
}

/**
 * 방별로 따로 보관하는 글 한 벌 — 입력 초안(`drafts`)과 담당 업무 한 줄(`tasks`)이
 * 같은 모양을 쓴다. 방을 바꾸거나 스크롤·새로고침·회전해도 다른 방의 글이 섞이지
 * 않게 `roomId` 하나에 글 하나만 둔다.
 *
 * 빈 글은 항목을 지운다(빈 문자열을 쌓아 두지 않는다). 저장은 [encode] 한 줄로
 * 폰의 SharedPreferences에 넣고, 앱이 다시 켜질 때 [decode]로 되살린다.
 */
class RoomDrafts(initial: Map<String, String> = emptyMap()) {

    private val map = LinkedHashMap<String, String>()

    init {
        for ((roomId, text) in initial) {
            val key = WorkspaceText.safeKey(roomId)
            if (key.isNotEmpty() && text.isNotEmpty()) map[key] = text
        }
    }

    fun get(roomId: String): String = map[WorkspaceText.safeKey(roomId)] ?: ""

    fun put(roomId: String, text: String) {
        val key = WorkspaceText.safeKey(roomId)
        if (key.isEmpty()) return
        if (text.isEmpty()) map.remove(key) else map[key] = text.take(MAX_TEXT)
    }

    fun clear(roomId: String) = map.remove(WorkspaceText.safeKey(roomId))

    fun ids(): Set<String> = map.keys.toSet()

    fun isEmpty(): Boolean = map.isEmpty()

    /** 폰에 남길 한 줄. 빈 벌이면 `{}`. */
    fun encode(): String {
        val o = JSONObject()
        for ((roomId, text) in map) o.put(roomId, text)
        return o.toString()
    }

    companion object {
        /** 한 방의 초안 상한 — 방 API의 글 길이(8,000자)보다 넉넉히 작게. */
        const val MAX_TEXT = 4_000

        fun decode(json: String?): RoomDrafts {
            val map = LinkedHashMap<String, String>()
            if (!json.isNullOrBlank()) {
                try {
                    val o = JSONObject(json)
                    val keys = o.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = o.optString(k, "")
                        if (k.isNotEmpty() && v.isNotEmpty()) map[k] = v
                    }
                } catch (e: Exception) {
                    // 깨진 저장값은 빈 벌로 — 초안을 잃는 편이 앱을 못 여는 것보다 낫다.
                }
            }
            return RoomDrafts(map)
        }
    }
}

/**
 * 방 상세(대화방) 화면이 그리는 한 줄 (v4.4.2).
 *
 * [OfficeClient.ChatLine]을 그대로 받지 않고 옮겨 담는 이유는, 상세 화면의 글
 * 모양을 안드로이드·네트워크 없이 [gradle test][RoomDetail]로 검증하기 위해서다.
 */
class RoomLineView(
    val who: String,
    val time: String,
    val text: String,
    val mine: Boolean = false
)

/**
 * 방에 들어갔을 때의 대화방 화면 — 순수한 부분 (v4.4.2).
 *
 * 카드가 최근 세 줄만 잘라 보여 주는 것과 달리, 방 상세는 최근 30~50줄을 스크롤해
 * 읽고 하단 입력창으로 바로 답한다. 여기에는 화면 없이도 셈할 수 있는 것만 둔다:
 * 몇 줄을 남길지([MAX_LINES]), 한 글의 머리(시간·이름)를 어떻게 쓰는지([head]),
 * 마크다운 기호를 어떻게 지우는지([clean]).
 */
object RoomDetail {

    /** 상세 화면이 남기는 대화 줄 수 — 30~50줄. */
    const val MAX_LINES = 50

    /** 한 글의 본문 상한. 방 글 8,000자를 다 그리면 화면이 무거워진다. */
    const val MAX_TEXT = 1_500

    private val CLOCK = Regex("(\\d{1,2}):(\\d{2})")
    private val HEADING = Regex("^\\s{0,3}#{1,6}\\s+")
    private val QUOTE = Regex("^\\s{0,3}>\\s?")
    private val BULLET = Regex("^\\s{0,3}[-*+]\\s+")

    /**
     * 서버가 주는 시각에서 `02:46`만. `2026-12-10T02:46:02`·`12-10 02:46`·
     * `2026-12-10 02:46:02` 어느 모양이어도 같게 나오고, 알아볼 수 없으면 빈 값이다.
     * (원문을 그대로 쓰면 한 줄이 길어져 대화가 읽히지 않는다.)
     */
    fun clock(time: String): String {
        val t = time.trim()
        if (t.isEmpty()) return ""
        val at = t.indexOf('T')
        val tail = if (at >= 0) t.substring(at + 1) else t.substringAfterLast(' ')
        val m = CLOCK.find(tail) ?: CLOCK.find(t)
        if (m == null) return ""
        return (m.groupValues[1].toIntOrNull()?.toString() ?: m.groupValues[1]).padStart(2, '0') +
            ":" + m.groupValues[2]
    }

    /** 한 글의 머리: `금콩 · 02:46`. 내 글은 이름 대신 `나`. */
    fun head(who: String, time: String, mine: Boolean): String {
        val name = if (mine) "나" else who.trim()
        val hhmm = clock(time)
        return when {
            name.isEmpty() && hhmm.isEmpty() -> ""
            hhmm.isEmpty() -> name
            name.isEmpty() -> hhmm
            else -> "$name · $hhmm"
        }
    }

    /**
     * 마크다운 기호를 지운다. 굵게·기울임·인라인 코드 표시와 제목(`#`)·인용(`>`)
     * 기호, 목록 기호(`- `, `* `)만 정리하고 **줄바꿈은 그대로 둔다**: 방에서
     * 코드 조각을 주고받으므로 줄이 붙으면 읽을 수 없다. 코드펜스 줄(\`\`\`)은
     * 지우고 그 안의 글은 남긴다.
     */
    fun clean(text: String): String {
        if (text.isEmpty()) return ""
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val out = ArrayList<String>(lines.size)
        var blanks = 0
        for (raw in lines) {
            if (raw.trimStart().startsWith("```")) continue
            var line = HEADING.replace(raw, "")
            line = QUOTE.replace(line, "")
            line = BULLET.replace(line, "· ")
            line = line.replace("**", "").replace("__", "").replace("~~", "").replace("`", "")
            line = line.trimEnd()
            if (line.isBlank()) {
                blanks++
                if (blanks > 1) continue
            } else {
                blanks = 0
            }
            out.add(line)
        }
        val joined = out.joinToString("\n").trim()
        return if (joined.length > MAX_TEXT) joined.take(MAX_TEXT) + " …" else joined
    }

    /** 최근 [limit]줄만 — 최대 [MAX_LINES]줄. */
    fun tail(lines: List<RoomLineView>, limit: Int = MAX_LINES): List<RoomLineView> =
        lines.takeLast(limit.coerceIn(1, MAX_LINES))

    /**
     * 상세 화면에 그릴 글 한 덩이. 글마다 `이름 · 시각` 머리를 쓰고 본문을 그
     * 아래에, 글 사이에는 빈 줄 하나를 둔다. 본문이 빈 입장/퇴장 글은 머리만 남긴다.
     */
    fun render(lines: List<RoomLineView>, limit: Int = MAX_LINES): String {
        val sb = StringBuilder()
        for (line in tail(lines, limit)) {
            val body = clean(line.text)
            val head = head(line.who, line.time, line.mine)
            if (head.isEmpty() && body.isEmpty()) continue
            if (sb.isNotEmpty()) sb.append("\n\n")
            if (head.isNotEmpty()) sb.append(head)
            if (body.isNotEmpty()) {
                if (head.isNotEmpty()) sb.append('\n')
                sb.append(body)
            }
        }
        return sb.toString()
    }
}

/**
 * 방별 요청 간격·429 쿨다운.
 *
 * 예전 [OfficeClient]는 전역으로 4초에 한 번만 요청했다. 한 화면에서 여러 방을
 * 읽으면 두 번째 방부터 "방금 읽었다"며 캐시만 보여 주고, 한 방이 429를 맞으면
 * 모든 방이 45초 동안 멈췄다. 이제 방마다 따로 센다.
 *
 * 시계를 밖에서 받으므로 테스트가 시간을 마음대로 흘려보낼 수 있다.
 */
class RoomGate(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val minGapMs: Long = 4_000L,
    private val retryCooldownMs: Long = 45_000L
) {

    private val lastAt = HashMap<String, Long>()
    private val throttledUntil = HashMap<String, Long>()
    private val lock = Any()

    private fun key(roomId: String): String = WorkspaceText.safeKey(roomId)

    /** 이 방에 지금 요청을 보내려면 기다릴 시간(0 = 바로 보내도 된다). */
    fun waitMs(roomId: String): Long = synchronized(lock) {
        val k = key(roomId)
        val now = clock()
        val until = maxOf(throttledUntil[k] ?: 0L, (lastAt[k] ?: 0L) + minGapMs)
        (until - now).coerceAtLeast(0L)
    }

    /** 요청 한 번이 이 방에서 나갔다. */
    fun markRead(roomId: String) {
        synchronized(lock) { lastAt[key(roomId)] = clock() }
    }

    /**
     * 429. `Retry-After`가 있으면 그 초만큼, 없으면 45초. 5초~120초로 자른다
     * (서버가 0을 주거나 너무 긴 값을 줘도 화면이 영영 멈추지 않게).
     */
    fun noteThrottled(roomId: String, retryAfterSec: Long) {
        val wait = if (retryAfterSec > 0L) retryAfterSec * 1_000L else retryCooldownMs
        val capped = wait.coerceIn(5_000L, 120_000L)
        synchronized(lock) {
            val k = key(roomId)
            throttledUntil[k] = maxOf(throttledUntil[k] ?: 0L, clock() + capped)
        }
    }

    fun isThrottled(roomId: String): Boolean = synchronized(lock) {
        clock() < (throttledUntil[key(roomId)] ?: 0L)
    }

    fun readRecently(roomId: String, withinMs: Long): Boolean = synchronized(lock) {
        val at = lastAt[key(roomId)] ?: 0L
        at > 0L && clock() - at <= withinMs
    }

    /** 방이 사라졌을 때 그 방의 기록만 지운다(다른 방은 그대로). */
    fun forget(roomId: String) {
        synchronized(lock) {
            val k = key(roomId)
            lastAt.remove(k)
            throttledUntil.remove(k)
        }
    }
}

/** 워크스페이스 카드·머리말의 문구. 화면 없이도 같은 글자인지 시험할 수 있게 뺐다. */
object WorkspaceText {

    /**
     * 방 코드를 저장 키로 쓸 수 있는 모양으로. 방 코드는 서버가 주는 4~8자
     * 영숫자지만, 손으로 넣은 값이 섞여도 `.`·`/`·공백이 키에 들어가지 않게 한다.
     */
    fun safeKey(roomId: String): String =
        roomId.trim().filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(40)

    /**
     * 워크스페이스 오른쪽 위 — **링콩이 실제로 센 Gemini 사용량만**.
     * 피클·부이·닷 같은 바깥 계정의 사용률은 이 폰이 알 수 없으므로 표시하지 않는다.
     */
    fun usageLine(inTokens: Long, outTokens: Long, microUsd: Long): String {
        val tokens = (inTokens.coerceAtLeast(0L) + outTokens.coerceAtLeast(0L))
        val cost = Usage.krwText(microUsd.coerceAtLeast(0L))
        return "Gemini 오늘 ${Usage.tokensText(tokens)}토큰 · $cost"
    }

    /** 카드의 최근 대화 한 줄: `이름 · 앞부분`. */
    fun preview(who: String, text: String, limit: Int = 70): String {
        val clean = text.replace('\n', ' ').trim()
        val cut = if (clean.length > limit) clean.take(limit) + "…" else clean
        val name = who.trim()
        return if (name.isEmpty()) cut else "$name · $cut"
    }

    /** 참여자 배지: 이름(또는 하네스 이름) 몇 개 + 남은 수. */
    fun badges(names: List<String>, count: Int, max: Int = 4): List<String> {
        val seen = LinkedHashSet<String>()
        for (n in names) {
            val v = n.trim()
            if (v.isNotEmpty()) seen.add(v)
        }
        val roomCount = count.coerceAtLeast(seen.size)
        if (seen.isEmpty()) {
            return if (roomCount > 0) listOf("${roomCount}명") else emptyList()
        }
        val list = seen.take(max.coerceAtLeast(0)).toMutableList()
        if (roomCount > list.size) list.add("+${roomCount - list.size}")
        return list
    }

    /** 카드의 담당 업무 칸. 비었으면 무엇을 하면 되는지 알려 준다. */
    fun taskText(task: String): String {
        val t = task.trim()
        return if (t.isEmpty()) "담당 업무를 눌러 적어 두세요" else "담당 · $t"
    }

    /** 방 목록을 못 볼 때의 안내 — 무엇을 하면 되는지 한 줄. */
    fun roomsProblem(message: String): String = when {
        message.isBlank() -> "방 목록을 받지 못했습니다. 잠시 뒤 ↻를 눌러 주세요."
        message.contains("열쇠") || message.contains("403") ->
            "방 목록을 볼 수 없습니다 · 방 주인 열쇠(48자)가 필요합니다.\n$message"
        else -> message
    }
}
