package com.taekyeong.phonelink

import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * 폰에 이미 있는 **무료 한국어 TTS** 를 쓰는 자리 (v4.7.4).
 *
 * 지금까지 TTS 를 만드는 코드가 두 곳(호출어 응답 [WakeWordService]·웹 음성
 * [MainActivity])에 따로 있었고, 둘 다 `Locale.KOREA` 지정과 오류 확인만 했다.
 * 그래서 기기에 한국어 **오프라인 음성**이 있어도 네트워크 음성이 잡히기도 했고,
 * 긴 글은 중간에서 끊기거나 쉼 없이 이어졌다.
 *
 * 여기서 한 번만 정한다.
 *
 * - **엔진은 기기 기본 안드로이드 TTS** — 유료 API 도, 새 의존성도 없다. 음성은
 *   기기에 이미 설치된 한국어 음성(오프라인 우선)을 고른다.
 * - **말투는 기본값(속도 1.0·높이 1.0)** — 기기 음성마다 기본 속도가 달라 임의로
 *   바꾸지 않는다.
 * - **글은 [KoreanSpeech] 가 다듬고 문장 단위로 나눠** 차례로 말한다. Android TTS 는
 *   한 번에 넣은 긴 글을 중간에서 자르기도 하는데, 조각으로 넣으면 쉼이 생기고
 *   끊겨도 다음 조각부터 이어진다.
 *
 * 호출부는 `speak` 가 돌려주는 **마지막 조각의 utteranceId** 를 기억해 두고, 완료
 * 콜백에서 그 id 를 확인한다(여러 조각이면 마지막 것만이 "말이 끝났다"는 뜻이다).
 */
object KoreanTts {

    /** 한국어 지원 여부·언어 설정. 실패하면 false(부르는 쪽이 조용히 넘어간다). */
    fun configure(engine: TextToSpeech): Boolean {
        val korean = Locale.KOREAN
        val status = try {
            engine.isLanguageAvailable(korean)
        } catch (t: Throwable) {
            TextToSpeech.LANG_NOT_SUPPORTED
        }
        val supported = status == TextToSpeech.LANG_AVAILABLE ||
            status == TextToSpeech.LANG_COUNTRY_AVAILABLE ||
            status == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE
        if (!supported) return false
        val chosen = try {
            engine.setLanguage(korean)
        } catch (t: Throwable) {
            TextToSpeech.LANG_NOT_SUPPORTED
        }
        if (chosen == TextToSpeech.LANG_MISSING_DATA || chosen == TextToSpeech.LANG_NOT_SUPPORTED) {
            return false
        }
        pickKoreanVoice(engine)?.let { voice ->
            try {
                engine.voice = voice
            } catch (t: Throwable) {
                // 음성을 못 바꿔도 언어는 한국어다 — 그대로 쓴다.
            }
        }
        try {
            engine.setSpeechRate(1.0f)
            engine.setPitch(1.0f)
        } catch (t: Throwable) {
            // 기본값을 못 넣어도 말은 한다.
        }
        return true
    }

    /**
     * 기기에 있는 한국어 음성 중 **인터넷이 필요 없는 것**을 먼저 고른다. 없으면
     * 인터넷 음성, 그것도 없으면 null(엔진 기본).
     */
    private fun pickKoreanVoice(engine: TextToSpeech): android.speech.tts.Voice? {
        val voices = try {
            engine.voices
        } catch (t: Throwable) {
            null
        } ?: return null
        val korean = voices.filter { it.locale.language.equals("ko", ignoreCase = true) }
        if (korean.isEmpty()) return null
        return korean.firstOrNull { !it.isNetworkConnectionRequired }
            ?: korean.firstOrNull()
    }

    /**
     * [text] 를 다듬어 조각으로 말한다.
     *
     * @param prefix 조각 id 의 앞부분 — 완료 콜백에서 어느 말인지 알아보는 데 쓴다.
     * @return 마지막 조각의 utteranceId. 말할 글이 없거나 첫 조각을 걸지 못하면 null.
     */
    fun speak(engine: TextToSpeech, text: String?, prefix: String, flush: Boolean = true): String? {
        val pieces = KoreanSpeech.chunks(text)
        if (pieces.isEmpty()) return null
        var last: String? = null
        try {
            engine.stop()
        } catch (t: Throwable) {
            // 아직 말이 없었을 수 있다.
        }
        pieces.forEachIndexed { index, piece ->
            val id = "$prefix#$index"
            val mode = if (flush && index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val queued = try {
                engine.speak(piece, mode, null, id) == TextToSpeech.SUCCESS
            } catch (t: Throwable) {
                false
            }
            if (!queued) return if (index == 0) null else last
            last = id
        }
        return last
    }

    /** 완료 콜백의 id 가 [last] 인가 — 여러 조각 중 마지막 조각일 때만 참. */
    fun isFinal(utteranceId: String?, last: String?): Boolean =
        utteranceId != null && last != null && utteranceId == last

    /** 오류·완료를 한 곳에서 받는 리스너. [onDone] 은 말이 끝났을 때 한 번. */
    fun listener(onDone: () -> Unit, expected: () -> String?): UtteranceProgressListener =
        object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}

            override fun onDone(utteranceId: String?) {
                if (isFinal(utteranceId, expected())) onDone()
            }

            @Deprecated("TTS 엔진의 옛 콜백") // 인터페이스가 요구한다 — onError(id, code)와 함께 온다.
            override fun onError(utteranceId: String?) {
                if (isFinal(utteranceId, expected())) onDone()
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                if (isFinal(utteranceId, expected())) onDone()
            }
        }
}
