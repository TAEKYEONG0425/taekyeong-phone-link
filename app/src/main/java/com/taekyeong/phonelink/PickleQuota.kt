package com.taekyeong.phonelink

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * 피클 남은 한도(`quota`)와 방 참가자 목록을 읽는 **순수한 부분** (v4.4.7).
 *
 * aigit `main`(`e6b986e`, 12-10)이 세 응답에 같은 모양의 한도를 싣는다:
 *
 *   GET /api/peers?v=2        → machines[].sessions[] (`machine=="pickle"`에만)
 *   GET /api/setup/pickle     → pickles[]
 *   GET /api/rooms/{id}       → people[]  (이 파일은 이 둘을 읽는다)
 *
 *   "quota": {"remainingPct":72,"usedPct":28,"remaining":144,"allowance":200,
 *             "used":56,"tickets":3,"ticketCredits":60,"exhausted":false,
 *             "resetAt":"…","updatedAt":"…"},
 *   "quotaRemainingPct": 72
 *
 * **숫자를 지어내지 않는다** — 한 번도 받은 적이 없으면 서버도 `null`을 주고,
 * 여기서도 `null`로 남겨 화면이 `—`(회색 트랙만)로 그린다. `exhausted`는
 * 서버가 `remainingPct`를 0으로 만들지 않을 수 있으므로(검수에서 확인),
 * 이쪽에서 `한도 소진` + 0%로 확정한다.
 *
 * 안드로이드 클래스에 기대지 않으므로 `gradle test`가 기기 없이 그대로 부른다
 * ([PickleQuotaTest]).
 */
class PickleQuotaInfo(
    /** 남은 한도 0~100. 모르면 null. */
    val remainingPct: Int?,
    val usedPct: Int?,
    val remaining: Int?,
    val allowance: Int?,
    val used: Int?,
    val tickets: Int?,
    val ticketCredits: Int?,
    val exhausted: Boolean,
    val resetAt: String?,
    val updatedAt: String?
) {
    /** 서버가 값을 준 적이 있는가. */
    val known: Boolean get() = remainingPct != null
}

/** `quota` 객체·`quotaRemainingPct` 읽기 — 숫자가 아니면 조용히 null. */
object QuotaJson {

    /** [o]의 이름 필드를 정수로. 숫자 문자는 받고, NaN·무한·참거짓·빈 값은 null. */
    fun intOrNull(o: JSONObject?, name: String): Int? {
        val raw = o?.opt(name) ?: return null
        if (raw == JSONObject.NULL || raw is Boolean) return null
        val d = when (raw) {
            is Number -> raw.toDouble()
            is String -> raw.trim().toDoubleOrNull() ?: return null
            else -> return null
        }
        if (d.isNaN() || d.isInfinite()) return null
        // 큰 수는 Int 범위로 자른다 — 100을 넘는 값은 어차피 clamp된다.
        return when {
            d > Int.MAX_VALUE -> Int.MAX_VALUE
            d < Int.MIN_VALUE -> Int.MIN_VALUE
            else -> d.roundToInt()
        }
    }

    /**
     * `quota` 객체 하나. 객체가 없으면 null(값을 못 받은 피클).
     * `remainingPct`가 없고 `allowance`가 있으면 `remaining/allowance`로 셈한다
     * (0으로 나누지 않는다 — `allowance`가 없거나 0이면 null).
     */
    fun parse(o: JSONObject?): PickleQuotaInfo? {
        if (o == null) return null
        val exhausted = o.optBoolean("exhausted", false)
        val allowance = intOrNull(o, "allowance")?.coerceAtLeast(0)
        val used = intOrNull(o, "used")?.coerceAtLeast(0)
        val remaining = intOrNull(o, "remaining")?.coerceAtLeast(0)
        var pct = intOrNull(o, "remainingPct")?.coerceIn(0, 100)
        if (pct == null && allowance != null && allowance > 0) {
            val rem = remaining ?: (allowance - (used ?: 0)).coerceAtLeast(0)
            pct = ((rem.toDouble() / allowance) * 100).roundToInt().coerceIn(0, 100)
        }
        // 한도를 다 썼으면 남은 %는 0이다 — 서버가 4%를 그대로 줘도 여기서 확정한다.
        if (exhausted) pct = 0
        val usedPct = intOrNull(o, "usedPct")?.coerceIn(0, 100)
            ?: pct?.let { (100 - it).coerceIn(0, 100) }
        return PickleQuotaInfo(
            remainingPct = pct,
            usedPct = usedPct,
            remaining = remaining,
            allowance = allowance,
            used = used,
            tickets = intOrNull(o, "tickets")?.coerceAtLeast(0),
            ticketCredits = intOrNull(o, "ticketCredits")?.coerceAtLeast(0),
            exhausted = exhausted,
            resetAt = o.optString("resetAt", "").trim().ifEmpty { null },
            updatedAt = o.optString("updatedAt", "").trim().ifEmpty { null }
        )
    }

    /**
     * 한 항목의 남은 %. `quota.remainingPct`를 먼저 보고, 없으면 편의 필드
     * `quotaRemainingPct`를 본다. `exhausted`면 0.
     */
    fun pctOf(o: JSONObject?): Int? {
        if (o == null) return null
        val info = parse(o.optJSONObject("quota"))
        if (o.optBoolean("exhausted", false)) return 0
        info?.remainingPct?.let { return it }
        return intOrNull(o, "quotaRemainingPct")?.coerceIn(0, 100)
    }

    /** 그 항목이 피클인가 — `machine == "pickle"`이거나 피클 ID가 있으면. */
    fun isPickle(o: JSONObject): Boolean {
        val machine = o.optString("machine", "").trim()
        val harness = o.optString("harness", "").trim()
        val id = o.optString("pickleId", "").trim().ifEmpty { o.optString("pickle", "").trim() }
        return machine.equals("pickle", true) || harness.equals("pickle", true) || id.isNotEmpty() ||
            o.has("quotaRemainingPct") || o.has("quota")
    }
}

/**
 * 사이드바 상태바 한 줄 — 피클 하나.
 *
 * [pct]가 null이면 아직 값을 못 받은 것이다(회색 트랙만, `—`). [exhausted]면
 * 0%로 닳은 바로 `한도 소진`.
 */
class PickleBar(
    val name: String,
    /** 0~100, 모르면 null. */
    val pct: Int?,
    val exhausted: Boolean,
    /** `GET /api/peers?v=2`의 `status` — `idle`(다리 살아 있음) / `resting`. */
    val status: String = "",
    val pickleId: String = ""
) {
    val color: Int get() = PickleBars.colorOf(name)
    val text: String get() = PickleBars.text(pct, exhausted)
    /** 채울 비율 0f~1f. null이면 채우지 않는다(트랙만). */
    val fill: Float? get() = PickleBars.fill(pct, exhausted)
    val stateText: String get() = PickleBars.stateText(status)
}

/** 피클 한도 상태바의 색·문구·정렬 규칙 (v4.4.7). */
object PickleBars {

    /** 대표님이 정한 셋. */
    const val GREEN = 0xFF22C55E.toInt()
    const val SKY = 0xFF38BDF8.toInt()
    const val PINK = 0xFFF472B6.toInt()

    /** 새로 연결된 피클에 순환 배정하는 색 — 이름 해시로 늘 같은 색을 받는다. */
    private val CYCLE = intArrayOf(
        0xFFA78BFA.toInt(), // 보라
        0xFFFBBF24.toInt(), // 노랑
        0xFF34D399.toInt(), // 청록
        0xFFF87171.toInt(), // 빨강
        0xFF60A5FA.toInt(), // 파랑
        0xFFC084FC.toInt(), // 연보라
        0xFFFB923C.toInt(), // 주황
        0xFF2DD4BF.toInt()  // 민트
    )

    fun colorOf(name: String): Int {
        val n = name.trim()
        // 이름이 겹칠 수 있으니 좁은 이름부터 — `태경`과 `태콩`은 다른 사람이다.
        return when {
            n.contains("금콩") -> GREEN
            n.contains("태콩") -> SKY
            n.contains("귤콩") -> PINK
            else -> CYCLE[(n.hashCode() and 0x7FFFFFFF) % CYCLE.size]
        }
    }

    /** 목록 순서 — 금콩·태콩·귤콩이 먼저, 나머지는 이름순. */
    fun rankOf(name: String): Int {
        val n = name.trim()
        return when {
            n.contains("금콩") -> 0
            n.contains("태콩") -> 1
            n.contains("귤콩") -> 2
            else -> 3
        }
    }

    /** 오른쪽 글자: `72%` · `한도 소진` · `—`(아직 못 받음). */
    fun text(pct: Int?, exhausted: Boolean): String = when {
        exhausted -> "한도 소진"
        pct == null -> "—"
        else -> "${pct.coerceIn(0, 100)}%"
    }

    /** 채울 비율. 아직 못 받았으면 null — 0%나 100%를 지어내지 않는다. */
    fun fill(pct: Int?, exhausted: Boolean): Float? = when {
        exhausted -> 0f
        pct == null -> null
        else -> pct.coerceIn(0, 100) / 100f
    }

    /** 피클 다리 상태(`idle`/`resting`)를 사람 말로. */
    fun stateText(status: String): String = when (status.trim().lowercase()) {
        "idle" -> "연결됨"
        "resting" -> "멈춤"
        else -> ""
    }

    /**
     * `GET /api/peers?v=2`의 세션 목록에서 한도 상태바 목록을 만든다 (v4.4.9).
     *
     * - `machine == "pickle"`인 세션은 한도를 못 받았어도(`null`) 늘 들어간다 — `—`로 표시.
     * - 그 밖의 세션(`muse`·`tool` 등)은 한도가 있는 것만 들어간다
     *   (`quotaPct != null || quotaExhausted`). 뮤즈 참가자(`쿵`·`콩`)가 이 길로 붙는다.
     *   한도가 없는 크루·오르카·웹 손님은 예전처럼 빠진다.
     */
    fun fromPeers(sessions: List<PeerInfo>): List<PickleBar> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<PickleBar>()
        for (s in sessions) {
            val isPickle = s.machine.trim().equals("pickle", ignoreCase = true)
            // 피클은 늘, 피클이 아니면 한도를 받은 것만 — 참가자 목록에 뮤즈가 섞여 와도 된다.
            if (!isPickle && s.quotaPct == null && !s.quotaExhausted) continue
            val name = s.name.trim()
            if (name.isEmpty()) continue
            val key = s.pickleId.trim().ifEmpty { name }
            if (!seen.add(key)) continue
            out.add(
                PickleBar(
                    name = name,
                    pct = s.quotaPct,
                    exhausted = s.quotaExhausted,
                    status = s.status,
                    pickleId = s.pickleId
                )
            )
        }
        return out.sortedWith(compareBy({ rankOf(it.name) }, { it.name }))
    }

    /** 저장해 둔 목록(`Prefs.pickleQuotaCache`) → 상태바 목록. 망가졌으면 빈 목록. */
    fun decode(raw: String): List<PickleBar> {
        val t = raw.trim()
        if (t.isEmpty()) return emptyList()
        val arr = try {
            JSONArray(t)
        } catch (e: Exception) {
            return emptyList()
        }
        val out = ArrayList<PickleBar>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name", "").trim()
            if (name.isEmpty()) continue
            out.add(
                PickleBar(
                    name = name,
                    pct = if (o.has("pct") && !o.isNull("pct")) {
                        o.optInt("pct", 0).coerceIn(0, 100)
                    } else null,
                    exhausted = o.optBoolean("exhausted", false),
                    status = o.optString("status", ""),
                    pickleId = o.optString("pickleId", "")
                )
            )
        }
        return out
    }

    /** 상태바 목록 → 저장용 JSON. */
    fun encode(bars: List<PickleBar>): String {
        val arr = JSONArray()
        for (b in bars) {
            val o = JSONObject()
            o.put("name", b.name)
            if (b.pct == null) o.put("pct", JSONObject.NULL) else o.put("pct", b.pct)
            o.put("exhausted", b.exhausted)
            o.put("status", b.status)
            o.put("pickleId", b.pickleId)
            arr.put(o)
        }
        return arr.toString()
    }
}

/**
 * 방 참가자 한 명 — `GET /api/rooms/{id}`의 `people[]` (v4.4.7).
 *
 * `state`는 서버가 주는 그대로다: `joined`(들어옴) · `invited`(초대만 됨) ·
 * `absent`(답이 없음) · `left`(나감). `typing`(지금 답하는 중)이면 `돌고 있음`.
 */
class RoomPerson(
    val id: String,
    val name: String,
    val machine: String,
    val mux: String,
    val harness: String,
    val pickleId: String,
    val state: String,
    val error: String,
    val avatarUrl: String,
    val quotaPct: Int?,
    val exhausted: Boolean,
    val typing: Boolean
) {
    val isPickle: Boolean
        get() = machine.trim().lowercase() == "pickle" || pickleId.isNotEmpty()

    /** 종류 — `pickle` · `dots` · `플러그인` 등. 이름에 이미 들어 있으면 겹쳐도 한 줄이다. */
    val typeLabel: String
        get() = when {
            isPickle -> "pickle"
            mux.isNotBlank() -> mux.trim()
            harness.isNotBlank() -> harness.trim()
            else -> machine.trim()
        }

    /** 지금 무엇을 하는가 — `돌고 있음` · `연결됨` · `초대 대기` · `나감`. */
    val stateLabel: String
        get() = when {
            state.trim().equals("left", true) -> "나감"
            typing -> "돌고 있음"
            state.trim().equals("joined", true) -> "연결됨"
            state.trim().equals("invited", true) -> "초대 대기"
            state.trim().equals("absent", true) ->
                if (error.isNotBlank()) "응답 없음 · " + error.trim() else "응답 없음"
            error.isNotBlank() -> error.trim()
            else -> "연결 안 됨"
        }

    /** 피클이면 `남음 72%` / `한도 소진` / `남음 —`. 피클이 아니면 null. */
    val quotaText: String?
        get() = when {
            !isPickle -> null
            exhausted -> "한도 소진"
            quotaPct != null -> "남음 ${quotaPct.coerceIn(0, 100)}%"
            else -> "남음 —"
        }
}

/** `GET /api/rooms/{id}` 응답 → 참가자 목록 (+ 저장·복원). */
object RoomPeopleJson {

    /**
     * `{…, people:[{id,name,machine,mux,harness,pickleId,state,error,avatar,
     * quota,quotaRemainingPct}], typing:[참가자 id…]}`. 방 조회가 아니거나
     * `people`가 없으면 빈 목록.
     */
    fun parse(body: String): List<RoomPerson> {
        val o = try {
            JSONObject(body)
        } catch (e: Exception) {
            return emptyList()
        }
        val arr = o.optJSONArray("people") ?: return emptyList()
        val typing = HashSet<String>()
        val typingArr = o.optJSONArray("typing")
        if (typingArr != null) {
            for (i in 0 until typingArr.length()) {
                val v = forwardingId(typingArr.opt(i))
                if (v.isNotEmpty()) typing.add(v)
            }
        }
        val out = ArrayList<RoomPerson>(arr.length())
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val id = p.optString("id", "").trim()
            val name = p.optString("name", "").trim()
            if (id.isEmpty() && name.isEmpty()) continue
            val quota = QuotaJson.parse(p.optJSONObject("quota"))
            val pct = quota?.remainingPct ?: QuotaJson.intOrNull(p, "quotaRemainingPct")
                ?.coerceIn(0, 100)
            val exhausted = quota?.exhausted ?: p.optBoolean("exhausted", false)
            out.add(
                RoomPerson(
                    id = id,
                    name = name.ifEmpty { id },
                    machine = p.optString("machine", "").trim(),
                    mux = p.optString("mux", "").trim(),
                    harness = p.optString("harness", "").trim(),
                    pickleId = p.optString("pickleId", "").trim()
                        .ifEmpty { p.optString("pickle", "").trim() },
                    state = p.optString("state", "").trim(),
                    error = p.optString("error", "").trim(),
                    avatarUrl = p.optString("avatar", "").trim()
                        .ifEmpty { p.optString("avatar_url", "").trim() },
                    quotaPct = if (exhausted) 0 else pct,
                    exhausted = exhausted,
                    typing = id.isNotEmpty() && typing.contains(id)
                )
            )
        }
        return out
    }

    /** `typing` 배열은 참가자 id 문자열이다(딕셔너리 키). 모르는 모양은 버린다. */
    private fun forwardingId(raw: Any?): String = when (raw) {
        is String -> raw.trim()
        is JSONObject -> raw.optString("id", "").trim()
        is Number -> raw.toString()
        else -> ""
    }

    /** 저장해 둔 참가자 목록(`Prefs.roomPeople`) → 목록. 망가졌으면 빈 목록. */
    fun decode(raw: String): List<RoomPerson> {
        val t = raw.trim()
        if (t.isEmpty()) return emptyList()
        val arr = try {
            JSONArray(t)
        } catch (e: Exception) {
            return emptyList()
        }
        val out = ArrayList<RoomPerson>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name", "").trim()
            if (name.isEmpty()) continue
            out.add(
                RoomPerson(
                    id = o.optString("id", ""),
                    name = name,
                    machine = o.optString("machine", ""),
                    mux = o.optString("mux", ""),
                    harness = o.optString("harness", ""),
                    pickleId = o.optString("pickleId", ""),
                    state = o.optString("state", ""),
                    error = o.optString("error", ""),
                    avatarUrl = o.optString("avatarUrl", ""),
                    quotaPct = if (o.has("quotaPct") && !o.isNull("quotaPct")) {
                        o.optInt("quotaPct", 0).coerceIn(0, 100)
                    } else null,
                    exhausted = o.optBoolean("exhausted", false),
                    typing = o.optBoolean("typing", false)
                )
            )
        }
        return out
    }

    /** 참가자 목록 → 저장용 JSON. */
    fun encode(people: List<RoomPerson>): String {
        val arr = JSONArray()
        for (p in people) {
            val o = JSONObject()
            o.put("id", p.id)
            o.put("name", p.name)
            o.put("machine", p.machine)
            o.put("mux", p.mux)
            o.put("harness", p.harness)
            o.put("pickleId", p.pickleId)
            o.put("state", p.state)
            o.put("error", p.error)
            o.put("avatarUrl", p.avatarUrl)
            if (p.quotaPct == null) o.put("quotaPct", JSONObject.NULL) else o.put("quotaPct", p.quotaPct)
            o.put("exhausted", p.exhausted)
            o.put("typing", p.typing)
            arr.put(o)
        }
        return arr.toString()
    }
}
