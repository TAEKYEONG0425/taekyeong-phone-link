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
