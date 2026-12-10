package com.taekyeong.phonelink

import org.json.JSONArray
import org.json.JSONObject

/**
 * 오라클 방 JSON API의 응답을 앱이 쓰는 모양으로 옮기는 순수 함수 모음.
 *
 * 안드로이드 클래스에 기대지 않으므로 `app/src/test`의 JUnit 테스트가 안드로이드
 * 기기 없이 그대로 부를 수 있다. 규격: aigit `docs/webguest-api.md` 5절.
 *
 *   GET  /api/rooms/{room}/messages?after={커서}&limit=100[&wait=25]
 *   POST /api/rooms/{room}/messages   {"text": "..."}
 *   GET  /api/rooms
 *
 * 모두 `X-Mailbox-Key: <방 주인 열쇠>` 헤더를 쓴다.
 */
class RoomMsg(
    val id: Long,
    val time: String,
    val sender: String,
    val name: String,
    val role: String,
    val kind: String,
    val avatarUrl: String,
    val text: String
) {
    /** 사람을 알아보는 이름: 방에 저장된 전체 이름이 있으면 그것, 없으면 짧은 이름. */
    val who: String get() = name.ifEmpty { sender }
}

/** 한 번의 조회 결과. [error]가 있으면 나머지 값은 뜻이 없다. */
class RoomPage(
    val room: String = "",
    val roomName: String = "",
    val meName: String = "",
    val meRole: String = "",
    val next: Long = 0L,
    val more: Boolean = false,
    val messages: List<RoomMsg> = emptyList(),
    val error: String? = null
)

/** `GET /api/rooms`의 한 줄 — 설정의 「방 고르기」와 워크스페이스 카드가 쓴다. */
class RoomInfo(
    val id: String,
    val title: String,
    val topic: String,
    val unread: Int,
    val count: Long,
    val lastAt: String,
    val archived: Boolean,
    /** 참여자 로고(하네스 이름: claude·pickle·codex…). 방 목록이 주는 `hs[]`. */
    val people: List<String> = emptyList()
) {
    /** 고르는 목록에 보여 줄 이름. 제목이 비었으면 방 코드를 그대로 쓴다. */
    val label: String get() = title.ifEmpty { topic.ifEmpty { id } }
}

/**
 * `GET /api/peers?v=2`의 세션 한 줄 — 「+ 새 방」이 초대할 대상을 고르는 데 쓴다.
 * `key`와 `machine`을 그대로 `POST /api/rooms`의 `who[]`에 넣는다.
 *
 * v4.4.7: 피클 세션에는 남은 한도(`quota` / `quotaRemainingPct`)와 다리 상태
 * (`status`, aigit 12-10)가 함께 온다. v4.4.9: 뮤즈 참가자(`쿵`·`콩`)처럼
 * `machine`이 `pickle`이 아닌 세션도 한도를 실어 오므로, 한도는 기계 종류와
 * 상관없이 모든 세션에서 읽는다 — 피클이 아닌 세션에 이 필드가 없으면 [quotaPct]는 null.
 */
class PeerInfo(
    val name: String,
    val machine: String,
    val key: String,
    val mux: String,
    /** 피클 ID(`p3f9a2c1`). 피클이 아니면 빈 값. */
    val pickleId: String = "",
    /** `idle`(다리 살아 있음) / `resting`. 모르면 빈 값. */
    val status: String = "",
    /** 남은 한도 0~100, 한 번도 못 받았으면 null. */
    val quotaPct: Int? = null,
    val quotaExhausted: Boolean = false,
    val quotaTickets: Int? = null
) {
    /** 고르는 목록의 한 줄: `이름 · 종류`. */
    val label: String get() = if (mux.isEmpty()) name else "$name · $mux"

    /** 피클인가 — 초대 목록에서 피클만 골라 한도 상태바로 보낸다. */
    val isPickle: Boolean get() = machine.trim().lowercase() == "pickle" || pickleId.isNotEmpty()
}

object RoomJson {

    /** 말풍선이 갈 자리: 1 = 내 쪽(오른쪽, 파랑), 0 = 남의 쪽(왼쪽, 흰색), 2 = 회색 안내. */
    const val SIDE_MINE = 1
    const val SIDE_OTHER = 0
    const val SIDE_NOTE = 2

    /**
     * `{room, room_name, me{name,role}, messages[], count, next, more}` 응답을
     * 모델로 옮긴다. JSON이 아니면 [RoomPage.error]만 채워 돌려준다.
     */
    fun parse(body: String): RoomPage {
        val o = try {
            JSONObject(body)
        } catch (e: Exception) {
            return RoomPage(error = "방 응답을 알아보지 못했습니다. 앱 설정의 주소를 확인해 주세요.")
        }
        val me = o.optJSONObject("me")
        val arr = o.optJSONArray("messages") ?: JSONArray()
        val list = ArrayList<RoomMsg>(arr.length())
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            list.add(message(m))
        }
        return RoomPage(
            room = o.optString("room", ""),
            roomName = o.optString("room_name", ""),
            meName = me?.optString("name", "").orEmpty(),
            meRole = me?.optString("role", "").orEmpty(),
            next = o.optLong("next", 0L),
            // 규격은 more, 예전 응답은 hasMore를 쓴다 — 둘 다 받는다.
            more = o.optBoolean("more", false) || o.optBoolean("hasMore", false),
            messages = list
        )
    }

    /** 한 글. `avatar_url`이 없으면 `avatar`(파일 이름)로 `/api/media/<이름>`을 만든다. */
    private fun message(m: JSONObject): RoomMsg {
        val avatarFile = m.optString("avatar", "")
        val url = m.optString("avatar_url", "").ifEmpty {
            if (avatarFile.isEmpty()) "" else "/api/media/$avatarFile"
        }
        return RoomMsg(
            // id와 n은 같은 커서다. 규격은 둘 다 주므로 어느 쪽이 와도 받는다.
            id = m.optLong("id", m.optLong("n", 0L)),
            time = m.optString("time", ""),
            sender = m.optString("sender", ""),
            name = m.optString("name", ""),
            role = m.optString("role", ""),
            kind = m.optString("kind", "talk"),
            avatarUrl = url,
            text = m.optString("text", "")
        )
    }

    /** `GET /api/rooms`의 `rooms[]`. 형식이 다르면 빈 목록. */
    fun parseRooms(body: String): List<RoomInfo> {
        val o = try {
            JSONObject(body)
        } catch (e: Exception) {
            return emptyList()
        }
        val arr = o.optJSONArray("rooms") ?: return emptyList()
        val out = ArrayList<RoomInfo>(arr.length())
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            val id = r.optString("id", "")
            if (id.isEmpty()) continue
            val hs = r.optJSONArray("hs")
            val people = ArrayList<String>(hs?.length() ?: 0)
            if (hs != null) {
                for (j in 0 until hs.length()) {
                    val name = hs.optString(j, "").trim()
                    if (name.isNotEmpty()) people.add(name)
                }
            }
            out.add(
                RoomInfo(
                    id = id,
                    title = r.optString("title", ""),
                    topic = r.optString("topic", ""),
                    unread = r.optInt("unread", 0),
                    count = r.optLong("count", 0L),
                    lastAt = r.optString("lastAt", ""),
                    archived = r.optBoolean("archived", false),
                    people = people
                )
            )
        }
        return out
    }

    /**
     * `GET /api/peers?v=2`의 `machines[].sessions[]`. 초대에 쓸 수 있는 것만
     * (key·machine이 있는 것) 남긴다. 형식이 다르면 빈 목록.
     */
    fun parsePeers(body: String): List<PeerInfo> {
        val o = try {
            JSONObject(body)
        } catch (e: Exception) {
            return emptyList()
        }
        val machines = o.optJSONArray("machines") ?: return emptyList()
        val out = ArrayList<PeerInfo>()
        for (i in 0 until machines.length()) {
            val m = machines.optJSONObject(i) ?: continue
            val sessions = m.optJSONArray("sessions") ?: continue
            for (j in 0 until sessions.length()) {
                val s = sessions.optJSONObject(j) ?: continue
                val key = s.optString("key", "").trim()
                val machine = s.optString("machine", "").trim()
                if (key.isEmpty() || machine.isEmpty()) continue
                val name = s.optString("name", "").trim().ifEmpty { "이름 없는 세션" }
                val mux = s.optString("mux", "").trim()
                // 피클이면 한도·다리 상태가 함께 온다(모르면 null — 지어내지 않는다).
                // v4.4.9: 뮤즈(`muse`) 같은 다른 기계도 한도를 실어 오므로 기계를 가리지 않고 읽는다.
                val quota = QuotaJson.parse(s.optJSONObject("quota"))
                val pct = quota?.remainingPct
                    ?: QuotaJson.intOrNull(s, "quotaRemainingPct")?.coerceIn(0, 100)
                out.add(
                    PeerInfo(
                        name = name,
                        machine = machine,
                        key = key,
                        mux = mux,
                        pickleId = if (machine.equals("pickle", true)) {
                            s.optString("pickleId", "").trim().ifEmpty { s.optString("id", "").trim() }
                        } else "",
                        status = s.optString("status", "").trim(),
                        quotaPct = if (quota?.exhausted == true) 0 else pct,
                        quotaExhausted = quota?.exhausted == true,
                        quotaTickets = quota?.tickets
                    )
                )
            }
        }
        return out
    }

    /**
     * 말풍선 자리. 방 주인 글은 오른쪽, 손님·플러그인·에이전트는 왼쪽,
     * 안내(`system`)와 메모(`kind: note`)는 회색 한 줄이다.
     */
    fun side(role: String, kind: String = "talk"): Int = when (role.lowercase()) {
        "owner" -> SIDE_MINE
        "system" -> SIDE_NOTE
        else -> if (kind.equals("note", ignoreCase = true)) SIDE_NOTE else SIDE_OTHER
    }

    /** 이 폰 주인의 글인가: 방 주인 역할이거나 내 이름으로 올라온 글. */
    fun mine(m: RoomMsg, myName: String): Boolean {
        if (m.role.equals("owner", ignoreCase = true)) return true
        val me = myName.trim()
        return me.isNotEmpty() && m.who == me
    }

    /**
     * `@내이름` 멘션. 이름 뒤에 곧바로 영문·숫자가 붙으면 다른 이름으로 보고
     * 넘긴다(`@tae` vs `@tae2`). 한글 조사는 붙어도 같은 이름이다(`@태콩아`).
     */
    fun mentions(text: String, name: String): Boolean {
        val n = name.trim().removePrefix("@")
        if (n.isEmpty()) return false
        var from = 0
        while (from <= text.length) {
            val at = text.indexOf("@", from, ignoreCase = true)
            if (at < 0) return false
            if (text.regionMatches(at + 1, n, 0, n.length, ignoreCase = true)) {
                val after = at + 1 + n.length
                if (after >= text.length) return true
                val next = text[after]
                val extendsName = if (next.code in 0xAC00..0xD7A3 || next.code in 0x3131..0x318F) {
                    false // 한글 음절·자모는 조사로 붙는다
                } else {
                    next.isLetterOrDigit()
                }
                if (!extendsName) return true
            }
            from = at + 1
        }
        return false
    }

    /**
     * 규격 5.4의 오류표를 사람이 읽을 한국어로. 서버가 준 `{"error": …}`가 있으면
     * 뒤에 덧붙인다(규격의 "권한 없음"·"없는 방" 같은 문구).
     */
    fun codeError(code: Int, body: String): String {
        val head = when (code) {
            400 -> "방에 보낼 수 없는 요청입니다(400). 글 내용을 확인해 주세요."
            401 -> "열쇠가 확인되지 않았습니다(401). 앱 설정에서 방 주인 열쇠를 다시 붙여넣어 주세요."
            403 -> "이 열쇠로는 이 방을 볼 수 없습니다(403). 방 주인 열쇠(48자)인지, " +
                "설정의 주소가 그 방의 서버 주소인지 확인해 주세요."
            404 -> "없는 방입니다(404). 방 코드를 확인하거나 「방 고르기」로 다시 골라 주세요."
            409 -> "보관한 방입니다(409). 보관을 풀거나 다른 방을 골라 주세요."
            413 -> "글이 너무 깁니다(413). 8,000자까지 보낼 수 있습니다."
            429 -> "요청이 잠시 제한되었습니다(429). 잠시 뒤 다시 시도합니다."
            in 500..599 -> "비서실 서버가 지금 응답하지 않습니다(HTTP $code). 잠시 뒤 다시 시도해 주세요."
            else -> "방 응답 오류입니다(HTTP $code)."
        }
        val said = serverSaid(body)
        return if (said.isEmpty()) head else "$head · 서버: $said"
    }

    /** 오류 본문의 `{"error": "…"}` 한 줄. 없으면 빈 문자열. */
    private fun serverSaid(body: String): String = try {
        JSONObject(body).optString("error", "").trim()
    } catch (e: Exception) {
        ""
    }
}
