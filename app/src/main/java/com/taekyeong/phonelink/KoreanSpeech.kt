package com.taekyeong.phonelink

/**
 * 폰이 말할 글을 다듬는 규칙 (v4.7.4) — 안드로이드 없이 시험한다.
 *
 * 응답은 AI 가 쓴 **화면용 글**이라 그대로 읽으면 말이 되지 않는다: `**굵게**`의
 * 별표, `-` 목록 기호, 백틱, 이모지, 길다란 URL 이 소리로 나온다. 또 안드로이드
 * TTS 에 긴 글을 한 번에 넘기면 중간에서 끊기거나 쉼이 없어 답답하다.
 *
 * 해 주는 일은 둘이다.
 *
 * - [prepare] — 별표·백틱·목록 기호·이모지·URL 을 지우고 공백을 한 칸으로. 문장
 *   부호는 남긴다(쉼의 근거다).
 * - [chunks] — 문장 단위로 [DEFAULT_CHUNK]자 이하로 나눈다. 나눈 조각을 차례로
 *   말하면 쉼이 생겨 훨씬 자연스럽고, 한 조각이 실패해도 나머지는 들린다.
 *
 * 실제 엔진 연결은 [KoreanTts] 가 한다.
 */
object KoreanSpeech {

    /** 한 조각의 기본 길이 — 한 호흡에 읽기 좋은 정도. */
    const val DEFAULT_CHUNK = 120

    /** 이보다 긴 글은 말하지 않는다(페이지·릴레이가 끝없는 말을 시키지 못하게). */
    const val MAX_TEXT = 1200

    /** 화면용 장식 — 굵게·기울임·취소선·인라인 코드의 기호. */
    private val DECORATION = Regex("(\\*\\*|__|~~|`{1,3})")

    /** 줄머리의 목록 기호·제목 기호·인용. */
    private val BULLET = Regex("(?m)^\\s*(?:[-*+•·>]+|#{1,6})\\s*")

    /** 소리로 읽을 이유가 없는 주소. */
    private val URL = Regex("(?:https?://|www\\.)\\S+")

    /** 이모지·그림 문자·결합용 문자. */
    private val SYMBOL = Regex("[\\uD800-\\uDBFF\\uDC00-\\uDFFF\\uFE0F\\u200D\\u2600-\\u27BF]")

    /** 괄호 안의 영문 표기처럼 소리 내면 어색한 덧붙임은 남기되, 대괄호 링크는 글자만. */
    private val MD_LINK = Regex("\\[([^\\]]+)]\\([^)]*\\)")

    /**
     * 말할 수 있는 글로 다듬는다. 빈 글은 빈 문자열.
     */
    fun prepare(text: String?): String {
        var t = text?.trim().orEmpty()
        if (t.isEmpty()) return ""
        t = MD_LINK.replace(t, "$1")
        t = URL.replace(t, " ")
        t = DECORATION.replace(t, "")
        t = BULLET.replace(t, "")
        t = SYMBOL.replace(t, "")
        t = t.replace('\u00A0', ' ')
        t = Regex("[ \\t\\x0B\\f\\r]+").replace(t, " ")
        t = Regex("\\n{3,}").replace(t, "\n\n")
        t = t.lines().joinToString("\n") { it.trim() }.trim()
        if (t.length > MAX_TEXT) {
            t = t.take(MAX_TEXT - 1).trimEnd() + "…"
        }
        return t
    }

    /**
     * 문장 단위 조각들. 한 문장이 [maxLen]보다 길면 쉼표·공백에서, 그것도 없으면
     * 글자 수로 자른다(말이 끊기더라도 침묵보다 낫다).
     */
    fun chunks(text: String?, maxLen: Int = DEFAULT_CHUNK): List<String> {
        val prepared = prepare(text)
        if (prepared.isEmpty()) return emptyList()
        val limit = maxLen.coerceAtLeast(20)
        val out = ArrayList<String>()
        val sentence = StringBuilder()
        for (piece in splitSentences(prepared)) {
            if (piece.length > limit) {
                if (sentence.isNotEmpty()) {
                    out.add(sentence.toString().trim())
                    sentence.setLength(0)
                }
                out.addAll(hardSplit(piece, limit))
                continue
            }
            if (sentence.isEmpty()) {
                sentence.append(piece)
            } else if (sentence.length + 1 + piece.length <= limit) {
                sentence.append(' ').append(piece)
            } else {
                out.add(sentence.toString().trim())
                sentence.setLength(0)
                sentence.append(piece)
            }
        }
        if (sentence.isNotEmpty()) out.add(sentence.toString().trim())
        return out.filter { it.isNotEmpty() }
    }

    /** 문장 부호·줄바꿈 뒤에서 나눈다. 부호는 앞 문장에 붙여 둔다. */
    private fun splitSentences(text: String): List<String> {
        val out = ArrayList<String>()
        val current = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            current.append(c)
            val end = when (c) {
                '.', '!', '?', '。', '！', '？' -> true
                '\n' -> true
                else -> false
            }
            if (end) {
                // 소수점(3.5)·줄임표(…)는 문장 끝이 아니다.
                val decimal = c == '.' && i > 0 && i + 1 < text.length &&
                    text[i - 1].isDigit() && text[i + 1].isDigit()
                if (!decimal) {
                    val s = current.toString().trim()
                    if (s.isNotEmpty()) out.add(s)
                    current.setLength(0)
                }
            }
            i++
        }
        val tail = current.toString().trim()
        if (tail.isNotEmpty()) out.add(tail)
        return out
    }

    /** 긴 문장 하나를 [limit] 이하로 — 쉼표·공백을 우선한다. */
    private fun hardSplit(sentence: String, limit: Int): List<String> {
        var rest = sentence.trim()
        val out = ArrayList<String>()
        while (rest.length > limit) {
            var cut = rest.lastIndexOfAny(charArrayOf(',', ' ', '·', '/', ')'), limit)
            if (cut < limit / 2) cut = limit
            out.add(rest.substring(0, cut).trim())
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) out.add(rest)
        return out
    }
}
