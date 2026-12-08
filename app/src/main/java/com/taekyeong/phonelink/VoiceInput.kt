package com.taekyeong.phonelink

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * The 🎤 button: the phone's own speech recogniser, in Korean, with the result
 * dropped into the chat input for the owner to read before it is sent.
 *
 * Nothing is recorded by this app. The recogniser is the platform's (the
 * phone's speech service); it listens while `listening` is true, hands back one
 * line of plain text, and is released straight away. A missing permission, a
 * device without a recogniser, or silence all come back as a plain sentence the
 * panel can show — voice is a convenience, never the only way in.
 */
object VoiceInput {
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var timeout: Runnable? = null

    /** True between startListening and the answer, so the button can say so. */
    @Volatile
    var listening: Boolean = false
        private set

    fun permitted(ctx: Context): Boolean = try {
        ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    } catch (e: Throwable) {
        false
    }

    fun available(ctx: Context): Boolean = try {
        SpeechRecognizer.isRecognitionAvailable(ctx)
    } catch (e: Throwable) {
        false
    }

    /** A short line for the settings screen and the panel's hint. */
    fun stateText(ctx: Context): String = when {
        !available(ctx) -> "이 기기에 음성 인식이 없음"
        !permitted(ctx) -> "마이크 권한 필요"
        else -> "🎤 사용 가능"
    }

    fun listen(ctx: Context, onText: (String) -> Unit, onError: (String) -> Unit) {
        if (listening) {
            stop()
            return
        }
        if (!permitted(ctx)) {
            onError("마이크 권한이 없습니다. 금콩 링크 앱 설정에서 '마이크 권한'을 눌러 허용해 주세요.")
            return
        }
        if (!available(ctx)) {
            onError("이 기기에서는 음성 인식을 쓸 수 없습니다. 글자로 입력해 주세요.")
            return
        }

        stop()
        val app = ctx.applicationContext
        val r = try {
            SpeechRecognizer.createSpeechRecognizer(app)
        } catch (e: Throwable) {
            onError("음성 인식을 열지 못했습니다: ${e.message}")
            return
        }
        recognizer = r
        listening = true

        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}

            override fun onError(error: Int) {
                if (!listening) return
                finish()
                onError(errorText(error))
            }

            override fun onResults(results: Bundle?) {
                if (!listening) return
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull { it.isNotBlank() }
                    ?.trim()
                    .orEmpty()
                finish()
                if (text.isEmpty()) {
                    onError("무슨 말인지 못 알아들었어요. 다시 눌러 주세요.")
                } else {
                    onText(text)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        try {
            r.startListening(intent)
        } catch (e: Throwable) {
            finish()
            onError("음성 인식을 시작하지 못했습니다: ${e.message}")
            return
        }

        // The platform's own silence timeout is slow on some phones; this keeps
        // the button from looking stuck.
        val t = Runnable {
            if (listening) {
                finish()
                onError("말소리를 듣지 못했어요. 다시 눌러 주세요.")
            }
        }
        timeout = t
        main.postDelayed(t, 15_000L)
    }

    fun stop() {
        timeout?.let { main.removeCallbacks(it) }
        timeout = null
        val r = recognizer
        recognizer = null
        listening = false
        if (r != null) {
            try {
                r.cancel()
            } catch (e: Throwable) {
                // already gone
            }
            try {
                r.destroy()
            } catch (e: Throwable) {
                // already gone
            }
        }
    }

    private fun finish() {
        timeout?.let { main.removeCallbacks(it) }
        timeout = null
        listening = false
        val r = recognizer
        recognizer = null
        if (r != null) {
            try {
                r.destroy()
            } catch (e: Throwable) {
                // already gone
            }
        }
    }

    private fun errorText(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "마이크를 열지 못했어요. 다른 앱이 쓰고 있는지 확인해 주세요."
        SpeechRecognizer.ERROR_CLIENT -> "음성 인식이 중간에 끊겼어요. 다시 눌러 주세요."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "마이크 권한이 없습니다. 앱 설정에서 허용해 주세요."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            "음성 인식 서버에 연결하지 못했어요. 잠시 뒤 다시 눌러 주세요."
        SpeechRecognizer.ERROR_NO_MATCH -> "무슨 말인지 못 알아들었어요. 다시 눌러 주세요."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "음성 인식이 아직 끝나지 않았어요. 잠깐 뒤 다시 눌러 주세요."
        SpeechRecognizer.ERROR_SERVER -> "음성 인식 서버가 응답하지 않아요. 잠시 뒤 다시 눌러 주세요."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "말소리를 듣지 못했어요. 다시 눌러 주세요."
        else -> "음성 인식을 쓰지 못했어요 (오류 $code)."
    }
}
