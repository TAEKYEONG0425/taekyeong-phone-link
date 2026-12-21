package com.taekyeong.phonelink

/**
 * 「금콩아」 호출어 판별 (v5.0.0).
 *
 * 순수 Kotlin — 안드로이드 클래스를 쓰지 않으므로 기기 없이 테스트한다
 * (`WakeWordTest`). 음성 인식은 띄어쓰기와 조사를 제멋대로 붙여 주기 때문에,
 * 글자를 그대로 비교하지 않고 **음절 사이의 공백을 무시한** 비교를 한다:
 * "금콩아", "금 콩 아", "금콩 아!"는 모두 같은 호출어다.
 *
 * v5.0.0: 앱 이름을 「금콩」으로 바꾸면서 부르는 이름도 **「금콩아」**로 돌아왔다.
 * v4.5.0~v4.9.4의 「링콩…」 계열은 더 이상 깨우지 않는다 — 앱이 링콩이 아니고,
 * 옛 이름으로 부르는 말에 폰이 대답하면 오작동이기 때문이다.
 *
 * 같은 말을 잘못 받아 적는 경우는 여전히 인정한다. "금"과 "김", 받침 ㅇ과 ㅇ
 * 없는 "공"은 한국어 음성 인식에서 가장 흔한 혼동이라, 이걸 막으면 주인이 두세
 * 번 불러야 하는 쪽이 더 잦은 실패가 된다. 대신 "콩" 하나만으로는 절대 깨우지
 * 않고, "금콩"이라는 두 음절이 붙어 있을 때만 인정해 TV 소리 같은 오작동을 줄인다.
 *
 * v4.4.8: 실기기에서 "금콩아"가 "김공아"·"금고아"·"긍콩아"·"금광아"처럼 받아
 * 적히는 일이 잦아, 첫 음절(금/김/긍/궁/근)과 둘째 음절(콩/공/고/코/광)의
 * 흔한 혼동 조합을 모두 후보에 넣었다.
 */
object WakeWord {

    /** 화면과 알림에 보여 주는 이름. */
    const val DISPLAY = "금콩아"

    /**
     * 인정하는 발음. **긴 것부터** 검사한다 — "금콩아"를 "금콩"으로 먼저 자르면
     * 뒤에 남는 "아"가 명령어에 붙어 버린다.
     *
     * 첫 음절: 금 / 김 / 긍 / 궁 / 근 (받침 ㅁ·ㅇ·ㄴ 혼동)
     * 둘째 음절: 콩 / 공 / 고 / 코 / 광
     */
    private val WORDS = listOf(
        "금콩아야", "금콩이야", "금콩아", "금콩이", "금콩야",
        "금공아", "금공이", "금공야", "금공",
        "김콩아", "김콩이", "김콩",
        "김공아", "김공이", "김공",
        "금고아", "금코아", "긍콩아", "궁콩아", "근콩아", "금광아",
        "금콩"
    )

    /** 호출어를 찾은 결과. [command]는 호출어 뒤에 남은 말(없으면 빈 문자열). */
    data class Hit(val word: String, val command: String) {
        val hasCommand: Boolean get() = command.isNotEmpty()
    }

    /**
     * 말 한 줄에서 호출어를 찾는다. 없으면 null.
     *
     * 부분 결과(partial)에서도 같은 함수를 쓴다 — "금콩아 유튜브"처럼 한숨에
     * 말하면 부분 결과에서 이미 호출어가 보이고, 최종 결과에서 명령까지 받는다.
     */
    fun match(text: String): Hit? {
        val line = text.trim()
        if (line.isEmpty()) return null
        for (word in WORDS) {
            val found = regexOf(word).find(line) ?: continue
            return Hit(word, clean(line.substring(found.range.last + 1)))
        }
        return null
    }

    /**
     * 인식기가 돌려준 **후보 목록**에서 처음 호출어가 걸리는 후보.
     *
     * 안드로이드 음성 인식은 1순위 후보를 자주 틀리고, 맞는 말을 2·3순위에 넣어
     * 준다. 첫 문자열만 보면 "김공아"가 1순위에 온 순간 호출어를 놓치므로,
     * 목록을 순서대로 보며 처음 걸리는 후보를 쓴다(후보가 비면 null).
     */
    fun firstMatch(candidates: List<String>): Hit? {
        for (candidate in candidates) {
            match(candidate)?.let { return it }
        }
        return null
    }

    /** 후보 목록 어딘가에 호출어가 있는가(부분 결과 확인용). */
    fun calledIn(candidates: List<String>): Boolean = firstMatch(candidates) != null

    /** 호출어만 있는지 — "금콩아!"처럼 부르기만 한 경우. */
    fun isCallOnly(text: String): Boolean = match(text)?.hasCommand == false

    /** 호출어가 들어 있는지만 본다(부분 결과 확인용). */
    fun called(text: String): Boolean = match(text) != null

    /**
     * 호출어 뒤에 남은 말을 다듬는다: 앞뒤 공백과 leading/trailing 문장부호,
     * 그리고 "아"/"야" 같은 호출 조사를 하나만 떼어 낸다.
     */
    fun clean(raw: String): String {
        var s = raw.trim().trim(',', '.', '!', '?', '~', '…', '·', ':', ';', '"', '\'', '”', '’', '(', ')')
        s = s.trim()
        if (s.startsWith("아 ") || s.startsWith("야 ") || s.startsWith("이 ")) {
            s = s.substring(2).trim()
        }
        return s.trim(',', '.', '!', '?', '~', '…', '·', ':', ';').trim()
    }

    /** 음절 사이의 공백을 허용하는 정규식 — "금 콩 아"도 "금콩아"로 본다. */
    private fun regexOf(word: String): Regex =
        Regex(word.map { Regex.escape(it.toString()) }.joinToString("\\s*"))
}
