package com.taekyeong.phonelink

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.media.ToneGenerator
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.Locale

/**
 * 「링콩아」 호출어 대기 — 포그라운드 서비스(`microphone`).
 *
 * 두 가지를 한다.
 *  1. **상시 대기**([ACTION_START]): 음성 인식을 계속 다시 걸어 두고, 결과 후보
 *     목록에서 "링콩아"(와 흔한 오인식)가 보이면 짧게 울리고(진동+삑) 그다음 말을
 *     명령으로 받아 [AgentEngine]에 넘긴다. 한숨에 "링콩아 유튜브 틀어줘"라고 하면
 *     같은 인식 안에서 명령까지 받는다.
 *     - **"링콩아"만 불렀을 때**는 `"네, 말씀하세요"`를 TTS로 먼저 들려주고, 그 말이
 *       **끝난 뒤에** 명령 듣기를 건다(v4.4.8). 말하는 동안에는 인식기를 닫아 두어
 *       마이크가 자기 목소리를 명령으로 받지 않게 한다.
 *  2. **한 번 듣기**([ACTION_ONCE]): 홈 화면 위젯의 🎤가 부르는 길. 대기 토글이
 *     꺼져 있어도 이때만 마이크를 열고, 명령 하나를 받고 스스로 끝난다.
 *
 * 안드로이드 12+는 앱이 포그라운드일 때만 `SpeechRecognizer`를 허용하므로 이 서비스는
 * 반드시 `startForeground(..., FOREGROUND_SERVICE_TYPE_MICROPHONE)`으로 산다.
 * Android 14+는 그 타입에 `FOREGROUND_SERVICE_MICROPHONE` 권한과 시작 시점의
 * `RECORD_AUDIO` 허용을 요구하고, 백그라운드에서 시작하면 막을 수 있으므로 모든
 * 시작·정지·해제를 try/catch로 감싸고 실패하면 조용히 false를 돌려준다(위젯은
 * 그러면 앱을 연다).
 *
 * 인식기는 **매번 새로 만들고 반드시 destroy**한다. 플랫폼 인식기는 앱 하나에
 * 붙는 세션 수가 제한돼 있어, 재사용하거나 남겨 두면 몇 시간 뒤 조용히 죽는다
 * (ERROR_CLIENT만 돌아온다). 연속 실패가 [MAX_FAILS]번 이어지면 스스로 멈추고
 * 토글이 꺼졌음을 알린다 — 주인이 "켜져 있는 줄 알았는데 아닌" 상태를 만들지 않는다.
 *
 * v4.5.0 — **마이크 양보**([MODE_YIELD]): 홈허브 탭의 웹이 마이크를 잡으면
 * ([MicYield]) 이 서비스는 인식기를 닫고 물러난다. 마이크는 하나뿐이라, 둘이 같이
 * 잡으면 웹의 음성 인식과 호출어가 번갈아 `ERROR_RECOGNIZER_BUSY`로 죽는다.
 * 웹이 끝나면(또는 임차 시간이 지나면) 스스로 다시 듣는다 — 주인이 토글을 다시
 * 켜야 하는 일은 없다.
 */
class WakeWordService : Service() {

    companion object {
        const val ACTION_START = "com.taekyeong.phonelink.wake.START"
        const val ACTION_ONCE = "com.taekyeong.phonelink.wake.ONCE"
        const val ACTION_STOP = "com.taekyeong.phonelink.wake.STOP"

        private const val CHANNEL = "linkong_wake"
        private const val NOTI_ID = 7410

        /** 호출어를 한 번 기다리는 시간. 말이 없으면 조용히 다시 건다. */
        private const val WAKE_LISTEN_MS = 20_000L

        /** 호출어를 들은 뒤 명령을 기다리는 시간. */
        private const val COMMAND_LISTEN_MS = 12_000L

        /** 말이 없을 때 다시 거는 간격 — 짧게 유지해 반응을 빠르게. */
        private const val RETRY_MS = 420L

        /** 한 번 인식에 받을 후보 수 — 1순위가 틀려도 다음 후보에서 호출어를 찾는다. */
        private const val MAX_RESULTS = 5

        /** 연속 실패(권한·서버·인식기 오류) 허용 횟수. */
        private const val MAX_FAILS = 6

        /** 일시적 실패(다른 앱이 마이크를 잡음)를 참는 횟수. */
        private const val SOFT_MAX = 20

        /** 일시적 실패를 다시 걸기까지의 간격. */
        private const val SOFT_RETRY_MS = 650L

        /** 지금 무엇을 기다리는가. */
        private const val MODE_NONE = 0
        private const val MODE_WAKE = 1
        private const val MODE_COMMAND = 2

        /** 주인이 ⏸를 눌렀다 — 마이크를 닫고 ▶를 기다리는 상태. */
        private const val MODE_PAUSED = 3

        /** 다른 앱(홈허브 웹)이 마이크를 쓰는 중 — 인식기를 닫고 비켜 준다(v4.5.0). */
        private const val MODE_YIELD = 4

        /** 양보 중에 마이크가 풀렸는지 보는 간격. */
        private const val YIELD_WATCH_MS = 600L

        /** 호출어만 들었을 때의 음성 응답. */
        private const val REPLY_TEXT = "네, 말씀하세요"

        /**
         * 응답이 끝났다는 콜백이 오지 않아도(멈춘 TTS 엔진) 이만큼 지나면 명령
         * 듣기를 건다 — 응답 하나 때문에 호출어가 먹통이 되면 안 된다.
         */
        private const val REPLY_TIMEOUT_MS = 2_500L

        /** 응답 한 줄의 발화 id — 늦게 도착한 다른 발화의 콜백을 걸러 낸다. */
        private const val REPLY_UTTERANCE = "linkong-wake-reply"

        /** TTS 상태: 아직 안 만듦 / 만드는 중 / 쓸 수 있음 / 이 기기에서는 못 씀. */
        private const val TTS_NONE = 0
        private const val TTS_INIT = 1
        private const val TTS_READY = 2
        private const val TTS_BROKEN = 3

        /** 일시정지 동안 ▶가 눌렸는지 보는 간격. */
        private const val PAUSE_WATCH_MS = 3_000L

        @Volatile
        private var live: WakeWordService? = null

        /** 상시 대기 루프가 실제로 돌고 있는가(토글·위젯 상태 표시용). */
        fun isRunning(): Boolean = live?.armed == true

        /** 상시 대기 시작. 마이크 권한이 없거나 폰이 막으면 false. */
        fun start(ctx: Context): Boolean = launch(ctx, ACTION_START)

        /** 위젯의 🎤 — 한 번만 듣는다. 시작하지 못하면 false. */
        fun command(ctx: Context): Boolean = launch(ctx, ACTION_ONCE)

        /** 토글 끄기 / 앱 종료 — 서비스를 정리한다. */
        fun stop(ctx: Context) {
            val app = ctx.applicationContext
            try {
                app.stopService(Intent(app, WakeWordService::class.java))
            } catch (t: Throwable) {
                CrashCatcher.note(app, "호출어 서비스 정지", t)
            }
        }

        private fun launch(ctx: Context, action: String): Boolean {
            val app = ctx.applicationContext
            if (!VoiceInput.permitted(app)) return false
            if (!VoiceInput.available(app)) return false
            val intent = Intent(app, WakeWordService::class.java).setAction(action)
            return try {
                app.startForegroundService(intent)
                true
            } catch (t: Throwable) {
                // Android 12+가 백그라운드 시작을 막은 경우가 여기로 온다.
                CrashCatcher.note(app, "호출어 서비스 시작", t)
                false
            }
        }
    }

    private val main = Handler(Looper.getMainLooper())

    /** 상시 대기 요청이 살아 있는가. 위젯의 한 번 듣기는 여기에 영향이 없다. */
    @Volatile
    private var armed = false

    private var mode = MODE_NONE
    private var wakeHeard = false
    private var fails = 0

    /**
     * "지금 다른 앱·다른 인식기가 마이크를 잡고 있다" 같은 **일시적인** 실패 횟수.
     * 채팅의 🎤와 이 서비스가 겹치면 ERROR_RECOGNIZER_BUSY가 오는데, 그걸로 대기를
     * 영영 끄면 주인은 이유를 모른 채 호출어가 죽는다. 잠깐 기다렸다 다시 걸고,
     * 오래 계속될 때만([SOFT_MAX]) 진짜 실패로 센다.
     */
    private var softFails = 0
    private var destroyed = false
    private var rec: SpeechRecognizer? = null
    private var gen = 0
    private var tone: ToneGenerator? = null

    /** "네, 말씀하세요"를 말하는 TTS. 처음 필요할 때 만들고, 서비스가 끝나면 정리한다. */
    private var tts: TextToSpeech? = null
    private var ttsState = TTS_NONE

    /** TTS가 준비되는 동안 기다리는 응답 글. */
    private var pendingReply: String? = null

    /** 응답이 끝나면 할 일(명령 듣기 시작). null이면 기다리는 응답이 없다. */
    private var replyDone: (() -> Unit)? = null

    private val replyTimeout = Runnable { finishReply() }

    private val timeout = Runnable { onTimeout() }
    private val retry = Runnable { if (!destroyed && mode == MODE_WAKE) listen() }

    /**
     * 일시정지 감시. ⏸는 앱·오버레이 어디서 눌러도 `Prefs.paused` 하나만 바뀌므로,
     * 이 서비스는 그 값을 짧게 확인해 **마이크를 닫아 두었다가** ▶가 눌리면 스스로
     * 다시 건다. 일시정지 중에 마이크가 열려 있는 상태를 만들지 않는다.
     */
    private val pauseWatch: Runnable = Runnable { watchPause() }

    /** 양보 중에 마이크가 풀렸는지 보는 감시(v4.5.0). */
    private val yieldWatch = Runnable { watchYield() }

    /** 홈허브 웹이 마이크를 잡았다/놓았다는 신호 — [MicYield]가 부른다. */
    private val micListener = object : MicYield.Listener {
        override fun onMicYield(held: Boolean) {
            main.post { onMicYieldChange(held) }
        }
    }

    /** 양보가 끝나면 돌아갈 곳 — MODE_WAKE 또는 MODE_COMMAND. */
    private var yieldResume = MODE_WAKE

    private fun watchPause() {
        if (destroyed || !armed) return
        if (Prefs.isPaused(this)) {
            main.postDelayed(pauseWatch, PAUSE_WATCH_MS)
            return
        }
        beginWake()
    }

    // ------------------------------------------------------------- lifecycle

    override fun onCreate() {
        super.onCreate()
        live = this
        createChannel()
        MicYield.addListener(micListener)
        startAsForeground(notificationText())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP) {
            Prefs.setWakeOn(this, false)
            armed = false
            shutdown()
            return START_NOT_STICKY
        }
        // 서비스가 이미 살아 있다면 포그라운드 고지를 새로 걸지 않는다.
        startAsForeground(notificationText())

        when (action) {
            ACTION_ONCE -> {
                // 위젯의 🎤: 상시 대기는 그대로 두고, 이번 한 번만 명령을 받는다.
                beginCommand()
            }
            ACTION_START -> {
                if (!armed) {
                    armed = true
                    beginWake()
                }
            }
            null -> {
                // 시스템이 죽였다가 되살린 경우(START_STICKY) — 주인이 켜 둔 상태에서만 잇는다.
                if (Prefs.wakeOn(this) && !armed) {
                    armed = true
                    beginWake()
                } else if (!armed) {
                    shutdown()
                    return START_NOT_STICKY
                }
            }
        }
        return if (armed) START_STICKY else START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        destroyed = true
        live = null
        MicYield.removeListener(micListener)
        main.removeCallbacksAndMessages(null)
        releaseRecognizer()
        releaseTts()
        releaseTone()
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (t: Throwable) {
            // 이미 내려간 뒤
        }
        super.onDestroy()
    }

    // ------------------------------------------------------------- listening

    private fun beginWake() {
        if (destroyed) return
        mode = MODE_WAKE
        wakeHeard = false
        fails = 0
        updateNotification()
        listen()
    }

    private fun beginCommand() {
        if (destroyed) return
        mode = MODE_COMMAND
        wakeHeard = false
        updateNotification()
        listen()
    }

    /** ⏸ 상태: 마이크를 닫고 ▶를 기다린다(그동안 리소스는 아무것도 잡지 않는다). */
    private fun holdForPause() {
        if (!armed) {
            // 위젯의 한 번 듣기는 기다릴 대상이 없다 — 채팅에 이유 한 줄만 남기고 끝난다.
            say("⏸ 지금은 일시정지 상태예요. ▶를 누르면 다시 들을 수 있어요.")
            shutdown()
            return
        }
        mode = MODE_PAUSED
        main.removeCallbacks(timeout)
        main.removeCallbacks(retry)
        releaseRecognizer()
        updateNotification()
        main.removeCallbacks(pauseWatch)
        main.postDelayed(pauseWatch, PAUSE_WATCH_MS)
    }

    /**
     * 다른 앱이 마이크를 쓰는 동안 — 인식기를 닫고 조용히 기다린다 (v4.5.0).
     *
     * 홈허브 웹의 🎤가 마이크를 잡으면 그쪽이 먼저다. 이 서비스는 인식기를
     * release하고 [MODE_YIELD]로 물러서며, [YIELD_WATCH_MS]마다 풀렸는지 본다.
     * 웹 페이지가 `LinkongVoice.micStop()`을 부르거나 임차 시간([MicYield.LEASE_MS])이
     * 지나면 [yieldResume]이 가리키던 곳(상시 대기 / 한 번 듣기)으로 돌아간다.
     */
    private fun holdForMic() {
        if (destroyed) return
        if (mode != MODE_YIELD) {
            // 돌아갈 곳을 기억해 둔다 — 한 번 듣기(위젯 🎤)였으면 그 길로 돌아간다.
            yieldResume = if (mode == MODE_COMMAND) MODE_COMMAND else MODE_WAKE
        }
        mode = MODE_YIELD
        main.removeCallbacks(timeout)
        main.removeCallbacks(retry)
        main.removeCallbacks(yieldWatch)
        releaseRecognizer()
        updateNotification()
        main.postDelayed(yieldWatch, YIELD_WATCH_MS)
    }

    /** 양보 중 감시 — 마이크가 풀렸으면 원래 하던 일로 돌아간다. */
    private fun watchYield() {
        if (destroyed || mode != MODE_YIELD) return
        if (Prefs.isPaused(this)) {
            holdForPause()
            return
        }
        if (MicYield.isHeld()) {
            main.postDelayed(yieldWatch, YIELD_WATCH_MS)
            return
        }
        if (yieldResume == MODE_COMMAND) beginCommand() else beginWake()
    }

    /** [MicYield]의 신호 — 잡히면 즉시 비켜 주고, 놓이면 다시 듣는다. */
    private fun onMicYieldChange(held: Boolean) {
        if (destroyed) return
        if (held) {
            // 한 번 듣기(armed=false)도 양보한다 — 그 순간 웹이 마이크를 쓰고 있다.
            if (mode == MODE_PAUSED || mode == MODE_YIELD || mode == MODE_NONE) return
            holdForMic()
            return
        }
        if (mode != MODE_YIELD) return
        if (Prefs.isPaused(this)) {
            holdForPause()
            return
        }
        if (yieldResume == MODE_COMMAND) beginCommand() else beginWake()
    }

    /**
     * 인식기를 새로 만들어 한 번 건다. [gen]이 이 인식기의 세대 번호라서, 늦게
     * 도착한 이전 콜백은 전부 버려진다(정지 뒤 onError가 와서 루프가 꼬이는 것을
     * 막는 장치).
     */
    private fun listen() {
        if (destroyed) return
        main.removeCallbacks(timeout)
        releaseRecognizer()
        val mine = ++gen

        if (Prefs.isPaused(this)) {
            holdForPause()
            return
        }

        // 다른 앱(홈허브 웹)이 마이크를 쓰는 중이면 먼저 비켜 준다 — 여기서 인식기를
        // 열면 웹의 인식과 서로를 죽인다(v4.5.0).
        if (MicYield.isHeld()) {
            holdForMic()
            return
        }

        if (!VoiceInput.permitted(this)) {
            stopForGood("마이크 권한이 없습니다")
            return
        }
        if (!VoiceInput.available(this)) {
            stopForGood("이 기기에 음성 인식이 없습니다")
            return
        }

        val r = try {
            SpeechRecognizer.createSpeechRecognizer(applicationContext)
        } catch (t: Throwable) {
            failed("음성 인식을 열지 못했습니다", t)
            return
        }
        rec = r
        r.setRecognitionListener(listenerFor(mine))

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, mode == MODE_WAKE)
            // 후보를 여러 개 받아 1순위가 틀려도 2·3순위에서 호출어를 찾는다.
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, MAX_RESULTS)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        }
        try {
            r.startListening(intent)
        } catch (t: Throwable) {
            failed("음성 인식을 시작하지 못했습니다", t)
            return
        }
        main.postDelayed(timeout, if (mode == MODE_WAKE) WAKE_LISTEN_MS else COMMAND_LISTEN_MS)
    }

    private fun listenerFor(mine: Int) = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            if (mine != gen || mode != MODE_WAKE || wakeHeard) return
            // 후보 전체를 본다 — 1순위를 틀려도 2·3순위에서 호출어를 찾는다.
            // "링콩아"가 보이는 순간 바로 알려 준다 — 말이 끝날 때까지 기다리면
            // 주인은 자기가 불린 게 들렸는지 모른 채 다시 부른다.
            if (WakeWord.calledIn(texts(partialResults))) {
                wakeHeard = true
                feedback()
                updateNotification()
            }
        }

        override fun onResults(results: Bundle?) {
            if (mine != gen) return
            when (mode) {
                MODE_WAKE -> onWakeResults(results)
                MODE_COMMAND -> onCommandResults(results)
                else -> Unit
            }
        }

        override fun onError(error: Int) {
            if (mine != gen) return
            onRecognitionError(error)
        }
    }

    /** 상시 대기 중에 들린 결과 — 후보 목록 전체에서 호출어를 찾는다. */
    private fun onWakeResults(results: Bundle?) {
        main.removeCallbacks(timeout)
        val hit = firstHit(results)
        val heard = wakeHeard
        wakeHeard = false
        when {
            // 한숨에 "링콩아 유튜브 틀어줘" — 같은 인식 안에서 명령까지 받았다.
            hit != null && hit.hasCommand -> {
                if (!heard) feedback()
                fails = 0
                softFails = 0
                submit(hit.command)
                afterCommand()
            }
            // "링콩아"만 — "네, 말씀하세요"로 답한 뒤 이어서 명령을 받는다.
            hit != null || heard -> {
                if (!heard) feedback()
                fails = 0
                softFails = 0
                replyThenCommand()
            }
            else -> idle()
        }
    }

    /** 호출어 뒤에 이어진 명령 — 후보 중 처음 호출어가 걸리는 것을 쓴다. */
    private fun onCommandResults(results: Bundle?) {
        main.removeCallbacks(timeout)
        val candidates = texts(results)
        // "링콩아"를 다시 붙여 말해도 명령만 남긴다.
        val command = WakeWord.firstMatch(candidates)?.command
            ?: candidates.firstOrNull().orEmpty()
        if (command.isEmpty()) {
            note("무슨 말인지 못 알아들었어요")
        } else {
            fails = 0
            softFails = 0
            submit(command)
        }
        afterCommand()
    }

    /**
     * "링콩아"만 불렀을 때 — 마이크를 닫고 `"네, 말씀하세요"`를 말한 뒤, **말이
     * 끝난 다음** 명령을 듣는다. TTS가 자기 목소리를 명령으로 받지 않게 하는
     * 지점이 여기다: 말하는 동안 인식기는 destroy 되어 있다.
     */
    private fun replyThenCommand() {
        if (destroyed) return
        main.removeCallbacks(timeout)
        releaseRecognizer()
        mode = MODE_COMMAND
        wakeHeard = false
        updateNotification(REPLY_TEXT)
        speakReply(REPLY_TEXT) {
            if (destroyed || mode != MODE_COMMAND) return@speakReply
            updateNotification() // "듣고 있습니다 · 말씀하세요"
            listen()
        }
    }

    private fun onRecognitionError(error: Int) {
        main.removeCallbacks(timeout)
        when (error) {
            // 침묵은 오류가 아니다 — 조용히 다시 건다.
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                if (mode == MODE_COMMAND) {
                    note("말소리를 듣지 못했어요")
                    afterCommand()
                } else {
                    idle()
                }
            }
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> stopForGood("마이크 권한이 없습니다")
            SpeechRecognizer.ERROR_SERVER -> failed("음성 인식 서버가 응답하지 않아요", null)
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                failed("음성 인식 서버에 연결하지 못했어요", null)
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT ->
                soft("음성 인식이 잠시 잡혀 있어요")
            SpeechRecognizer.ERROR_AUDIO -> failed("마이크를 열지 못했어요", null)
            else -> failed("음성 인식을 쓰지 못했어요 (오류 $error)", null)
        }
    }

    private fun onTimeout() {
        if (destroyed) return
        if (mode == MODE_COMMAND) {
            note("말소리를 듣지 못했어요")
            afterCommand()
        } else {
            // 부르기만 하고 말이 없었으면 이어서 명령을 기다린다.
            if (wakeHeard) beginCommand() else idle()
        }
    }

    // ------------------------------------------------------------- flow

    private fun afterCommand() {
        if (armed) {
            beginWake()
        } else {
            shutdown()
        }
    }

    private fun idle() {
        if (destroyed || mode != MODE_WAKE) return
        main.removeCallbacks(retry)
        main.postDelayed(retry, RETRY_MS)
    }

    /**
     * 명령을 기존 파이프라인으로 넘긴다 — 오버레이 채팅에 내 말로 한 줄 남기고
     * [AgentEngine](오라클 비서방/에이전트)에 보낸다. 접근성 서비스가 꺼져 있으면
     * 아무 일도 일어나지 않으므로 그 사실을 소리 없이 알린다.
     */
    private fun submit(command: String) {
        val cmd = command.trim()
        if (cmd.isEmpty()) return
        val svc = PhoneLinkAccessibilityService.instance
        if (svc == null) {
            note("접근성 서비스가 꺼져 있어 명령을 실행할 수 없어요")
            return
        }
        try {
            val ov = svc.overlayController()
            ov?.openPanel("gemini")
            ov?.addMine(cmd)
            WidgetState.setSlot(this, "🗣 $cmd")
            AgentEngine.submit(cmd)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "호출어 명령 실행", t)
        }
    }

    /**
     * 일시적 실패 — 잠깐 기다렸다 다시 건다. 계속되면([SOFT_MAX]) 그때는 진짜
     * 실패로 넘겨 대기를 멈춘다.
     */
    private fun soft(why: String) {
        softFails++
        if (softFails >= SOFT_MAX) {
            softFails = 0
            failed(why, null)
            return
        }
        if (mode == MODE_COMMAND) {
            note(why)
            afterCommand()
            return
        }
        main.removeCallbacks(retry)
        main.postDelayed(retry, SOFT_RETRY_MS)
    }

    /** 오버레이 채팅에 한 줄만 남긴다(알림이 곧 사라지는 자리에서 쓰는 안내). */
    private fun say(line: String) {
        try {
            val svc = PhoneLinkAccessibilityService.instance ?: return
            svc.overlayController()?.openPanel("gemini")
            svc.overlayController()?.addLine("💬 $line")
        } catch (t: Throwable) {
            CrashCatcher.note(this, "호출어 안내", t)
        }
    }

    private fun failed(why: String, t: Throwable?) {
        if (t != null) CrashCatcher.note(this, why, t)
        fails++
        if (fails >= MAX_FAILS) {
            stopForGood(why)
            return
        }
        if (mode == MODE_COMMAND) {
            note(why)
            afterCommand()
        } else {
            main.removeCallbacks(retry)
            main.postDelayed(retry, minOf(3_000L, RETRY_MS * fails))
        }
    }

    /** 스스로 멈춘다: 실패한 이유를 한 줄로 남기고 토글을 꺼진 상태로 맞춘다. */
    @SuppressLint("MissingPermission") // Android 13+ 알림 권한이 없으면 notify가 조용히 무시된다
    private fun stopForGood(reason: String) {
        armed = false
        Prefs.setWakeOn(this, false)
        try {
            val n = NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_linkong)
                .setContentTitle("링콩 · 호출어 대기 멈춤")
                .setContentText(reason)
                .setStyle(NotificationCompat.BigTextStyle().bigText("$reason\n앱 설정에서 다시 켜 주세요."))
                .setContentIntent(openApp())
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(this).notify(NOTI_ID + 1, n)
        } catch (t: Throwable) {
            // 알림 권한이 없으면 조용히 끝난다.
        }
        shutdown()
    }

    private fun shutdown() {
        armed = false
        mode = MODE_NONE
        main.removeCallbacksAndMessages(null)
        releaseRecognizer()
        destroyed = true
        releaseTts()
        releaseTone()
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (t: Throwable) {
            // 이미 내려간 뒤
        }
        stopSelf()
    }

    private fun releaseRecognizer() {
        val r = rec
        rec = null
        gen++
        if (r == null) return
        try {
            r.cancel()
        } catch (t: Throwable) {
            // 이미 끝남
        }
        try {
            r.destroy()
        } catch (t: Throwable) {
            // 이미 끝남
        }
    }

    // ------------------------------------------------------------- feedback

    /** 호출어를 들었다는 짧은 신호 — 진동 한 번과 낮은 삑. */
    private fun feedback() {
        try {
            val v = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                getSystemService(VIBRATOR_SERVICE) as? Vibrator
            }
            v?.vibrate(VibrationEffect.createOneShot(45, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (t: Throwable) {
            // 진동이 막힌 기기
        }
        try {
            val t = tone ?: ToneGenerator(AudioManager.STREAM_MUSIC, 80).also { tone = it }
            t.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
        } catch (t: Throwable) {
            // 소리가 막힌 기기 — 알림 고지는 남아 있다
        }
    }

    // ------------------------------------------------------------- 음성 응답(TTS)

    /**
     * 짧은 음성 응답([REPLY_TEXT])을 말하고, **말이 끝난 뒤에** [onDone]을 부른다.
     *
     * TTS가 없거나 초기화에 실패한 기기에서는 기다리지 않고 바로 [onDone] — 응답
     * 하나 때문에 명령 듣기가 늦어지는 일은 없다. 말이 끝났다는 콜백이 오지 않는
     * 경우까지 대비해 [REPLY_TIMEOUT_MS] 안전 타임아웃을 함께 건다.
     */
    private fun speakReply(text: String, onDone: () -> Unit) {
        if (destroyed) return
        replyDone = onDone
        main.removeCallbacks(replyTimeout)
        main.postDelayed(replyTimeout, REPLY_TIMEOUT_MS)
        when (ttsState) {
            TTS_READY -> utter(text)
            TTS_BROKEN -> finishReply()
            else -> {
                pendingReply = text
                if (ttsState == TTS_NONE) startTts()
            }
        }
    }

    private fun utter(text: String) {
        pendingReply = null
        val t = tts
        val started = try {
            t != null && t.speak(text, TextToSpeech.QUEUE_FLUSH, null, REPLY_UTTERANCE) ==
                TextToSpeech.SUCCESS
        } catch (e: Throwable) {
            false
        }
        if (!started) finishReply()
    }

    private fun startTts() {
        ttsState = TTS_INIT
        try {
            tts = TextToSpeech(applicationContext) { status -> onTtsInit(status) }
        } catch (t: Throwable) {
            ttsState = TTS_BROKEN
            CrashCatcher.note(this, "음성 응답 준비", t)
            finishReply()
        }
    }

    private fun onTtsInit(status: Int) {
        if (destroyed) {
            releaseTts()
            return
        }
        if (status != TextToSpeech.SUCCESS) {
            ttsState = TTS_BROKEN
            finishReply()
            return
        }
        val t = tts
        val lang = try {
            t?.setLanguage(Locale.KOREA)
        } catch (e: Throwable) {
            null
        }
        if (t == null || lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
            ttsState = TTS_BROKEN
            finishReply()
            return
        }
        t.setOnUtteranceProgressListener(ttsListener)
        ttsState = TTS_READY
        pendingReply?.let { utter(it) }
    }

    private val ttsListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {}

        override fun onDone(utteranceId: String?) {
            if (utteranceId != REPLY_UTTERANCE) return
            main.post { finishReply() }
        }

        @Deprecated("TTS 엔진의 옛 콜백") // 인터페이스가 요구한다 — onError(id, code)와 함께 온다.
        override fun onError(utteranceId: String?) {
            if (utteranceId != REPLY_UTTERANCE) return
            main.post { finishReply() }
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            if (utteranceId != REPLY_UTTERANCE) return
            main.post { finishReply() }
        }
    }

    /** 기다리던 응답을 끝내고 다음 할 일(명령 듣기)로 넘어간다 — 두 번 불러도 한 번만. */
    private fun finishReply() {
        main.removeCallbacks(replyTimeout)
        val done = replyDone
        replyDone = null
        if (done == null || destroyed) return
        done()
    }

    /** TTS를 반납한다 — 서비스가 끝나거나 인식이 꺼질 때 반드시 부른다. */
    private fun releaseTts() {
        main.removeCallbacks(replyTimeout)
        pendingReply = null
        replyDone = null
        ttsState = TTS_NONE
        val t = tts
        tts = null
        if (t == null) return
        try {
            t.stop()
        } catch (e: Throwable) {
            // 이미 멈춤
        }
        try {
            t.shutdown()
        } catch (e: Throwable) {
            // 이미 반납
        }
    }

    private fun releaseTone() {
        try {
            tone?.release()
        } catch (t: Throwable) {
            // 이미 해제
        }
        tone = null
    }

    /** 짧은 안내 — 알림 본문을 바꾸고 토스트는 쓰지 않는다(백그라운드 토스트는 막힌다). */
    private fun note(line: String) {
        try {
            updateNotification(line)
            main.postDelayed({ if (!destroyed) updateNotification() }, 2_500L)
        } catch (t: Throwable) {
            // 알림이 막혀도 루프는 계속
        }
    }

    // ------------------------------------------------------------- notification

    private fun notificationText(): String = when {
        Prefs.isPaused(this) -> "일시정지 — ▶를 누르면 다시 들어요"
        mode == MODE_YIELD -> "홈허브가 마이크를 쓰는 중 · 끝나면 다시 들어요"
        mode == MODE_COMMAND -> "듣고 있습니다 · 말씀하세요"
        armed -> "「${WakeWord.DISPLAY}」 부르면 듣습니다"
        else -> "한 번 듣는 중…"
    }

    private fun createChannel() {
        try {
            val mgr = getSystemService(NotificationManager::class.java) ?: return
            if (mgr.getNotificationChannel(CHANNEL) != null) return
            val ch = NotificationChannel(
                CHANNEL,
                "링콩 호출어 대기",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "「${WakeWord.DISPLAY}」라고 부르면 명령을 듣습니다. 마이크는 이 서비스가 켜져 있는 동안만 열립니다."
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
            mgr.createNotificationChannel(ch)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "호출어 알림 채널", t)
        }
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this,
        7411,
        Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun buildNotification(text: String): Notification {
        val stop = PendingIntent.getService(
            this,
            7412,
            Intent(this, WakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_linkong)
            .setContentTitle("링콩 · ${WakeWord.DISPLAY}")
            .setContentText(text)
            .setContentIntent(openApp())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, "끄기", stop)
            .build()
    }

    private fun updateNotification(extra: String? = null) {
        if (destroyed) return
        val text = extra?.takeIf { it.isNotBlank() } ?: notificationText()
        try {
            startAsForeground(text)
        } catch (t: Throwable) {
            // 고지 갱신 실패는 서비스 수명에 영향이 없다
        }
    }

    /**
     * 포그라운드 고지. Android 14+는 `microphone` 타입을 명시해야 하고, 그 타입은
     * 시작 시점에 `RECORD_AUDIO`가 허용돼 있어야 한다(이미 검사했다). 실패하면
     * 서비스를 계속 살려 두지 않는다 — 마이크 없이 도는 유령 서비스가 되기 때문.
     */
    private fun startAsForeground(text: String) {
        val n = buildNotification(text)
        try {
            // minSdk 30이라 타입 인자가 있는 오버로드가 항상 있다.
            startForeground(NOTI_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "호출어 포그라운드", t)
            armed = false
            Prefs.setWakeOn(this, false)
            stopSelf()
        }
    }

    // ------------------------------------------------------------- helpers

    /** 인식 결과 번들의 후보들 — 빈 문자열은 버리고 순서는 인식기가 준 그대로 둔다. */
    private fun texts(bundle: Bundle?): List<String> = try {
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: emptyList()
    } catch (t: Throwable) {
        emptyList()
    }

    /** 후보들 중 호출어가 처음 걸리는 것. */
    private fun firstHit(bundle: Bundle?): WakeWord.Hit? = WakeWord.firstMatch(texts(bundle))
}
