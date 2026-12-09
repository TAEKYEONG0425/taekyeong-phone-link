package com.taekyeong.phonelink

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/**
 * 링콩 v4.2.2 — the app is the 태경 비서실 first: a full WebView of the office
 * under a thin white header (active dot, today's API cost, ⏸/▶, ⚙️). Settings
 * open over it with the accessibility state, the Gemini key and model, the
 * office address and room key, the pet's stroll and 3D switch, the usage card,
 * and — at the very bottom — the last crash this phone recorded.
 *
 * There is no clock and no fingerprint any more: the assistant is awake while
 * the accessibility service is on, and the only rest is the owner's ⏸.
 *
 * v4.2.0 adds the 「금콩아」 wake word ([WakeWordService], the switch below) and
 * the home-screen widget ([LinkongWidgetProvider]). The widget's 🎤 opens this
 * activity with [EXTRA_LISTEN_ONCE] when the phone refuses a background
 * foreground-service start, so a tap always ends in a listening mic.
 *
 * v4.2.1 fixes two switches that did not say what they meant: a denied mic
 * permission no longer leaves the wake request armed (a later 🎤 grant in the
 * chat would have switched the wake word on by itself), and 「펫 산책」 now
 * shows whether Lumi is actually walking — a pet left where it was dragged
 * shows the switch off, so one tap brings the stroll back ([MainSwitches]).
 *
 * v4.2.2 finishes the first of those: the 「금콩아」 switch itself now follows
 * what is really saved ([MainSwitches.wake]), so a denied permission (or a
 * service that stopped itself) turns the switch off at once instead of leaving
 * it lit until the settings screen is closed and opened again.
 *
 * v4.3.0 adds the 홈허브 릴레이 card (4번): the home hub's address and relay key
 * stay on this phone only, and the switch lets the home hub queue work for this
 * phone ([HomeHubRelayClient], started by the accessibility service).
 *
 * Everything that builds a screen is wrapped: a failure leaves a readable
 * message and a record in [CrashCatcher] instead of closing the app. The office
 * WebView is not in the layout — it is built here, and left out entirely when
 * the last two starts died at once (안전 모드), because a native WebView crash
 * cannot be caught and the app still has to open.
 */
class MainActivity : AppCompatActivity() {

    companion object {
        private const val CUSTOM_MODEL = "직접 입력"
        private const val HOME_URL = Prefs.OFFICE_BASE_DEFAULT

        /** 위젯 🎤의 대체 경로: 백그라운드에서 서비스를 못 열었을 때 앱이 대신 듣는다. */
        const val EXTRA_LISTEN_ONCE = "listen_once"

        /** 위젯이 마이크 권한이 없어 앱을 열었을 때 — 권한 창을 바로 띄운다. */
        const val EXTRA_ASK_MIC = "ask_mic"
    }

    private val models: MutableList<String> = ArrayList(Prefs.MODEL_CHOICES)

    private val micPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            refresh()
            // 결과가 무엇이든 대기 요청은 여기서 한 번 쓰고 지운다 — 거절을 남겨 두면
            // 나중에 채팅의 🎤로 권한을 허용했을 때 호출어 대기까지 저절로 켜진다.
            val mic = MainSwitches.afterMicPermission(granted, pendingWake)
            pendingWake = mic.pending
            if (mic.startWake) {
                // 호출어 스위치를 누른 뒤 권한을 물은 경우 — 허용되면 바로 이어서 켠다.
                setWakeOn(true)
                return@registerForActivityResult
            }
            // 거절이면 스위치도 곧바로 끈다 — 대기 요청만 지우고 스위치를 켜 둔 채로
            // 두면, 주인은 설정 화면을 닫았다 열기 전까지 "켜진" 스위치를 보게 된다.
            // (위 refresh()는 pendingWake를 지우기 **전**에 돌아 아직 켜진 값을 그린다.)
            syncWakeSwitch()
            Toast.makeText(
                this,
                if (granted) "🎤 마이크를 허용했습니다 · 채팅의 🎤로 말해 주세요"
                else "마이크를 허용하지 않았습니다 · 글자로 입력할 수 있습니다",
                Toast.LENGTH_LONG
            ).show()
        }

    /**
     * Android 13+ 알림 권한. 거절해도 호출어 대기는 돈다 — 다만 "듣고 있다"는
     * 상시 알림이 보이지 않으므로, 켜는 순간 한 번만 요청한다.
     */
    private val notifyPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                toastLong("알림을 허용하지 않아 '듣는 중' 표시가 보이지 않습니다 · 대기는 계속됩니다")
            }
        }

    /** 마이크 권한을 기다리는 중인 호출어 켜기 요청. */
    private var pendingWake = false

    private var web: WebView? = null
    private var webFailure: String = ""

    private lateinit var webHost: ViewGroup
    private lateinit var safePanel: View
    private lateinit var tvSafe: TextView
    private lateinit var headerDot: View
    private lateinit var tvTitle: TextView
    private lateinit var tvCost: TextView
    private lateinit var btnPause: TextView
    private lateinit var settingsPanel: View

    private lateinit var tvStatus: TextView
    private lateinit var tvGuard: TextView
    private lateinit var tvGuardLog: TextView
    private lateinit var tvUsage: TextView
    private lateinit var tvCrash: TextView
    private lateinit var etApiKey: EditText
    private lateinit var spModel: Spinner
    private lateinit var etModelCustom: EditText
    private lateinit var btnModels: Button
    private lateinit var btnBubble: Button
    private lateinit var btnMic: Button
    private lateinit var swPetWalk: Switch
    private lateinit var swPetWeb: Switch
    private lateinit var swWake: Switch

    private lateinit var etOfficeLink: EditText
    private lateinit var etOfficeRoom: EditText
    private lateinit var etOfficeKey: EditText
    private lateinit var btnOfficeTest: Button
    private lateinit var btnOfficeRooms: Button
    private lateinit var btnOfficeWeb: Button

    private lateinit var etHomehubUrl: EditText
    private lateinit var etHomehubKey: EditText
    private lateinit var swHomehubRelay: Switch
    private lateinit var tvHomehubStatus: TextView
    private lateinit var btnHomehubTest: Button
    private lateinit var btnHomehubSave: Button

    private lateinit var modelAdapter: ArrayAdapter<String>

    private val ticker = Handler(Looper.getMainLooper())
    private var binding = false
    private var loadedUrl: String = ""
    private var viewsReady = false

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            ticker.postDelayed(this, 2_000L)
        }
    }

    // ------------------------------------------------------------- 시작

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Idempotent: the Application already did this, but the settings screen
        // must never run without a black box even if it started some other way.
        try {
            CrashCatcher.install(applicationContext)
        } catch (ignored: Throwable) {
            // nothing to do
        }

        try {
            setContentView(R.layout.activity_main)
            bindViews()
            viewsReady = true
        } catch (t: Throwable) {
            CrashCatcher.note(this, "activity_main 펼치기", t)
            viewsReady = false
            showFallback(t)
            return
        }

        // A build older than this one saved "gemini-2.5-flash", which the API
        // now answers with 404. Move that value before anything is shown.
        step("설정 이전") { Prefs.migrate(this) }

        step("웹 화면") { ensureWeb() }
        step("설정 화면") { setupSettings() }
        step("비서실 열기") { loadOffice() }
        step("버튼 연결") { wireTopBar() }
        step("호출어 연결") { handleIntent(intent) }

        if (CrashCatcher.isUnseen(this)) announceLastCrash()
    }

    /** Runs one startup step; a failure is recorded and the next step still runs. */
    private inline fun step(name: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            CrashCatcher.note(this, name, t)
            if (name == "웹 화면") {
                webFailure = t.javaClass.simpleName + ": " + (t.message ?: "")
                showSafePanel()
            }
        }
    }

    private fun bindViews() {
        webHost = findViewById(R.id.webHost)
        safePanel = findViewById(R.id.safePanel)
        tvSafe = findViewById(R.id.tvSafe)

        headerDot = findViewById(R.id.headerDot)
        tvTitle = findViewById(R.id.tvTitle)
        tvCost = findViewById(R.id.tvCost)
        btnPause = findViewById(R.id.btnPause)
        settingsPanel = findViewById(R.id.settingsPanel)

        tvStatus = findViewById(R.id.tvStatus)
        tvGuard = findViewById(R.id.tvGuard)
        tvGuardLog = findViewById(R.id.tvGuardLog)
        tvUsage = findViewById(R.id.tvUsage)
        tvCrash = findViewById(R.id.tvCrash)
        etApiKey = findViewById(R.id.etApiKey)
        spModel = findViewById(R.id.spModel)
        etModelCustom = findViewById(R.id.etModelCustom)
        btnModels = findViewById(R.id.btnModels)
        btnBubble = findViewById(R.id.btnBubble)
        btnMic = findViewById(R.id.btnMic)
        swPetWalk = findViewById(R.id.swPetWalk)
        swPetWeb = findViewById(R.id.swPetWeb)
        swWake = findViewById(R.id.swWake)
        etOfficeLink = findViewById(R.id.etOfficeLink)
        etOfficeRoom = findViewById(R.id.etOfficeRoom)
        etOfficeKey = findViewById(R.id.etOfficeKey)
        btnOfficeTest = findViewById(R.id.btnOfficeTest)
        btnOfficeRooms = findViewById(R.id.btnOfficeRooms)
        btnOfficeWeb = findViewById(R.id.btnOfficeWeb)
        etHomehubUrl = findViewById(R.id.etHomehubUrl)
        etHomehubKey = findViewById(R.id.etHomehubKey)
        swHomehubRelay = findViewById(R.id.swHomehubRelay)
        tvHomehubStatus = findViewById(R.id.tvHomehubStatus)
        btnHomehubTest = findViewById(R.id.btnHomehubTest)
        btnHomehubSave = findViewById(R.id.btnHomehubSave)
    }

    private fun wireTopBar() {
        findViewById<View>(R.id.btnSettings).setOnClickListener { openSettings() }
        findViewById<View>(R.id.btnSettingsClose).setOnClickListener { closeSettings() }
        findViewById<View>(R.id.btnPause).setOnClickListener { togglePause() }
        findViewById<View>(R.id.btnSafeRetry).setOnClickListener { retryWeb() }
        findViewById<View>(R.id.btnSafeSettings).setOnClickListener { openSettings() }
        tvTitle.setOnClickListener { loadOffice() }
        tvTitle.setOnLongClickListener {
            openSettings()
            true
        }
    }

    /**
     * The last start died before the owner could read anything. Lumi says so in
     * one line and the whole trace waits in settings, so a repeat never has to
     * be described from memory.
     */
    private fun announceLastCrash() {
        try {
            CrashCatcher.markSeen(this)
            val head = CrashCatcher.headline(this)
            Toast.makeText(
                this,
                "지난 실행에서 앱이 튕겼습니다\n$head\n(⚙️ 설정 맨 아래 '마지막 크래시'에 전체 기록)",
                Toast.LENGTH_LONG
            ).show()
            if (CrashCatcher.safeMode(this)) showSafePanel()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "크래시 안내", t)
        }
    }

    /** Nothing could be inflated: still show why, on a screen built by hand. */
    private fun showFallback(t: Throwable) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        val title = TextView(this).apply {
            text = "링콩을 여는 중 문제가 생겼습니다"
            setTextColor(0xFF0F172A.toInt())
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val detail = TextView(this).apply {
            text = t.javaClass.name + ": " + (t.message ?: "") +
                "\n\n설정 맨 아래의 '마지막 크래시'와 같은 내용이 폰에 저장되어 있습니다. " +
                "이 화면을 캡처해 주시면 바로 고칠 수 있습니다."
            setTextColor(0xFF334155.toInt())
            textSize = 12.5f
            setPadding(0, 28, 0, 0)
        }
        val clear = Button(this).apply {
            text = "기록 지우고 다시 열기"
            setOnClickListener {
                CrashCatcher.clear(this@MainActivity)
                recreate()
            }
        }
        box.addView(title)
        box.addView(detail)
        box.addView(clear)
        setContentView(ScrollView(this).apply { addView(box) })
    }

    // ------------------------------------------------------------------ web

    private fun officeUrl(): String {
        val link = Prefs.officeLink(this).trim()
        if (link.startsWith("http://") || link.startsWith("https://")) return link
        return Prefs.officeBase(this)
    }

    /**
     * Builds the office WebView — the only place one is ever created for this
     * screen, so the two ways it can go wrong (no WebView on the device, and a
     * start that already died here twice) end in the safe panel instead of a
     * closed app.
     */
    private fun ensureWeb(): WebView? {
        web?.let { return it }
        if (!Prefs.officeWeb(this) || CrashCatcher.safeMode(this)) {
            showSafePanel()
            return null
        }
        val made = try {
            WebView(this)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "WebView 만들기", t)
            webFailure = t.javaClass.simpleName + ": " + (t.message ?: "")
            showSafePanel()
            return null
        }
        return try {
            configureWeb(made)
            webHost.addView(
                made,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            web = made
            safePanel.visibility = View.GONE
            made
        } catch (t: Throwable) {
            CrashCatcher.note(this, "WebView 설정", t)
            webFailure = t.javaClass.simpleName + ": " + (t.message ?: "")
            try {
                (made.parent as? ViewGroup)?.removeView(made)
                made.destroy()
            } catch (ignored: Throwable) {
                // already gone
            }
            showSafePanel()
            null
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWeb(w: WebView) {
        val s = w.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.databaseEnabled = true
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        s.builtInZoomControls = false
        s.displayZoomControls = false
        s.mediaPlaybackRequiresUserGesture = false
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        try {
            s.userAgentString = s.userAgentString + " Linkong/4.2.2"
        } catch (t: Throwable) {
            CrashCatcher.note(this, "User-Agent", t)
        }
        try {
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "쿠키 설정", t)
        }

        w.setBackgroundColor(0xFFFFFFFF.toInt())
        w.isVerticalScrollBarEnabled = true
        w.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                val u = request.url.toString()
                // tel:, mailto: and the like leave for the system; everything
                // else stays in the office WebView so the session holds.
                if (u.startsWith("http://") || u.startsWith("https://")) return false
                return try {
                    startActivity(Intent(Intent.ACTION_VIEW, request.url))
                    true
                } catch (e: Throwable) {
                    false
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: android.webkit.WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true && viewsReady) {
                    tvTitle.text = "링콩 · 연결 안 됨"
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (viewsReady) tvTitle.text = "링콩 · 태경 비서실"
            }
        }
        w.setDownloadListener { url, _, _, _, _ ->
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (e: Throwable) {
                Toast.makeText(this, "이 파일을 열 수 없습니다", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showSafePanel() {
        if (!viewsReady) return
        try {
            safePanel.visibility = View.VISIBLE
            val why = when {
                CrashCatcher.safeMode(this) ->
                    "이전 실행에서 앱이 두 번 연속 켜지자마자 종료되어, 이번에는 웹 화면(태경비서실)과 " +
                        "루미 3D를 빼고 열었습니다. 아래는 그때 남은 원인입니다."
                webFailure.isNotEmpty() -> "웹 화면을 만들지 못했습니다: $webFailure"
                !Prefs.officeWeb(this) -> "웹 화면이 꺼져 있습니다(설정에서 다시 켤 수 있습니다)."
                else -> "웹 화면이 꺼져 있습니다."
            }
            tvSafe.text = why + "\n\n" + CrashCatcher.headline(this)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "안전 모드 화면", t)
        }
    }

    /** 안전 모드의 '웹 화면 다시 켜기': the reason is cleared and the office is tried once more. */
    private fun retryWeb() {
        CrashCatcher.setSafeMode(this, false)
        Prefs.setOfficeWeb(this, true)
        webFailure = ""
        loadedUrl = ""
        try {
            safePanel.visibility = View.GONE
        } catch (ignored: Throwable) {
            // nothing to restore
        }
        val w = ensureWeb()
        if (w != null) {
            loadOffice()
            Toast.makeText(this, "웹 화면을 다시 켰습니다", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "이번에도 웹 화면을 만들지 못했습니다", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * 웹 화면 끄기/켜기 — the one-press way for the owner (and for us) to see
     * whether the office WebView is what closes the app. Everything else —
     * 접근성, 루미, 설정, AI — keeps working with it off.
     */
    private fun toggleOfficeWeb() {
        val now = !Prefs.officeWeb(this)
        Prefs.setOfficeWeb(this, now)
        if (!now) {
            val w = web
            web = null
            loadedUrl = ""
            if (w != null) {
                try {
                    webHost.removeView(w)
                    w.stopLoading()
                    w.loadUrl("about:blank")
                    w.destroy()
                } catch (t: Throwable) {
                    CrashCatcher.note(this, "웹 화면 정리", t)
                }
            }
            showSafePanel()
            Toast.makeText(this, "웹 화면을 껐습니다 · 이 상태로도 설정은 다 됩니다", Toast.LENGTH_LONG).show()
        } else {
            CrashCatcher.setSafeMode(this, false)
            webFailure = ""
            try {
                safePanel.visibility = View.GONE
            } catch (ignored: Throwable) {
                // nothing to restore
            }
            if (ensureWeb() != null) {
                loadOffice()
                Toast.makeText(this, "웹 화면을 켰습니다", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "이번에도 웹 화면을 만들지 못했습니다", Toast.LENGTH_LONG).show()
            }
        }
        refresh()
    }

    private fun loadOffice() {
        val w = web ?: return
        val url = officeUrl()
        if (url == loadedUrl && w.url != null && w.url != "about:blank") return
        loadedUrl = url
        try {
            w.loadUrl(url)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "비서실 주소 열기", t)
            tvTitle.text = "링콩 · 연결 안 됨"
        }
    }

    // ------------------------------------------------------------- settings

    private fun setupSettings() {
        ensureCustomOption()
        modelAdapter = simpleAdapter(models)
        spModel.adapter = modelAdapter
        spModel.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: android.widget.AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                val custom = models.getOrNull(position) == CUSTOM_MODEL
                etModelCustom.visibility = if (custom) View.VISIBLE else View.GONE
                if (custom && etModelCustom.text.isNullOrBlank()) {
                    etModelCustom.setText(Prefs.model(this@MainActivity))
                }
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }

        loadPrefs()

        findViewById<Button>(R.id.btnSave).setOnClickListener {
            val chosen = selectedModel()
            if (chosen.isEmpty()) {
                Toast.makeText(this, "모델명을 입력해 주세요", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            Prefs.setApiKey(this, etApiKey.text?.toString().orEmpty())
            Prefs.setModel(this, chosen)
            Toast.makeText(this, "저장했습니다 · 모델 $chosen", Toast.LENGTH_SHORT).show()
            loadPrefs()
            refresh()
        }

        btnModels.setOnClickListener { fetchModels() }
        findViewById<Button>(R.id.btnOfficeSave).setOnClickListener { saveOffice() }
        btnOfficeTest.setOnClickListener { testOffice() }
        btnOfficeRooms.setOnClickListener { pickRoom() }
        btnOfficeWeb.setOnClickListener { toggleOfficeWeb() }

        btnHomehubSave.setOnClickListener { saveHomehub() }
        btnHomehubTest.setOnClickListener { testHomehub() }

        /**
         * 홈허브 릴레이 스위치.
         *
         * 켜 두고 주소·키가 비어 아무것도 안 하는 상태가 가장 나쁘다 — 그러면
         * 홈허브에 명령이 쌓여도 이 폰은 영영 가져가지 않는다. 그래서 설정이
         * 덜 된 채로 켜려 하면 스위치를 도로 내리고 무엇을 먼저 넣어야 하는지 말한다.
         */
        swHomehubRelay.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            if (checked && !homehubReady()) {
                val wasBinding = binding
                binding = true
                try {
                    swHomehubRelay.isChecked = false
                } finally {
                    binding = wasBinding
                }
                Toast.makeText(
                    this,
                    "홈허브 주소와 릴레이 키를 먼저 넣고 「릴레이 저장」을 눌러 주세요",
                    Toast.LENGTH_LONG
                ).show()
                refresh()
                return@setOnCheckedChangeListener
            }
            Prefs.setHomehubRelayOn(this, checked)
            Toast.makeText(
                this,
                if (checked) "홈허브 릴레이를 켰습니다 · 3~5초마다 명령을 확인합니다"
                else "홈허브 릴레이를 껐습니다",
                Toast.LENGTH_SHORT
            ).show()
            refresh()
        }

        btnBubble.setOnClickListener {
            val ov = PhoneLinkAccessibilityService.instance?.overlayController()
            if (ov == null) {
                Toast.makeText(this, "접근성 서비스를 먼저 켜 주세요", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (Prefs.bubbleOn(this)) ov.showBubble(false) else ov.showBubble(true)
            refresh()
        }

        btnMic.setOnClickListener {
            if (VoiceInput.permitted(this)) {
                Toast.makeText(
                    this,
                    if (VoiceInput.available(this)) "🎤 이미 허용됨 · 채팅의 🎤를 누르면 말할 수 있어요"
                    else "이 기기에는 음성 인식 서비스가 없습니다",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
            }
        }

        swPetWalk.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            Prefs.setPetWalk(this, checked)
            // 산책을 다시 켜는 것은 "주인이 놓아둔 자리에 계속 두지 말고 돌아다녀라"는 뜻이다.
            if (checked) Prefs.setPetPinned(this, false)
            Toast.makeText(
                this,
                if (checked) "루미가 빈 곳으로 천천히 산책합니다" else "루미가 한자리에 머뭅니다",
                Toast.LENGTH_SHORT
            ).show()
        }

        swWake.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            setWakeOn(checked)
        }

        swPetWeb.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            Prefs.setPetWeb(this, checked)
            // Turning it back on is also the owner saying "try the 3D again",
            // so the earlier failed attempt is forgotten.
            if (checked) Prefs.clearPetWebMarks(this)
            val ov = PhoneLinkAccessibilityService.instance?.overlayController()
            if (ov != null) {
                ov.showBubble(false)
                ov.showBubble(true)
            }
            Toast.makeText(
                this,
                if (checked) "루미 3D를 켰습니다 · 잠시 뒤 다시 나타납니다"
                else "루미를 그림 펫으로 바꿨습니다 (가볍고 안전)",
                Toast.LENGTH_SHORT
            ).show()
        }

        findViewById<Button>(R.id.btnAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnOverlay).setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        }

        findViewById<Button>(R.id.btnUsageReset).setOnClickListener {
            Prefs.resetUsage(this)
            refresh()
            Toast.makeText(this, "사용량 기록을 0으로 초기화했습니다", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnCrashCopy).setOnClickListener { copyCrash() }

        findViewById<Button>(R.id.btnCrashClear).setOnClickListener {
            CrashCatcher.clear(this)
            CrashCatcher.setSafeMode(this, false)
            refresh()
            Toast.makeText(this, "크래시 기록을 지웠습니다", Toast.LENGTH_SHORT).show()
        }
    }

    private fun copyCrash() {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("링콩 크래시", CrashCatcher.text(this)))
            Toast.makeText(this, "크래시 내용을 복사했습니다 · 채팅에 붙여넣어 주세요", Toast.LENGTH_LONG).show()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "크래시 복사", t)
            Toast.makeText(this, "복사하지 못했습니다 · 화면을 캡처해 주세요", Toast.LENGTH_LONG).show()
        }
    }

    private fun openSettings() {
        step("설정 열기") {
            settingsPanel.visibility = View.VISIBLE
            loadPrefs()
            refresh()
        }
    }

    private fun closeSettings() {
        step("설정 닫기") {
            settingsPanel.visibility = View.GONE
            loadOffice()
        }
    }

    private fun simpleAdapter(items: List<String>): ArrayAdapter<String> {
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, items)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        return adapter
    }

    private fun ensureCustomOption() {
        models.remove(CUSTOM_MODEL)
        models.add(CUSTOM_MODEL)
    }

    private fun selectedModel(): String {
        val picked = models.getOrNull(spModel.selectedItemPosition).orEmpty()
        return if (picked == CUSTOM_MODEL) {
            etModelCustom.text?.toString()?.trim().orEmpty().removePrefix("models/")
        } else {
            picked
        }
    }

    private fun loadPrefs() {
        binding = true
        try {
            etApiKey.setText(Prefs.apiKey(this))
            val saved = Prefs.model(this)
            val idx = models.indexOf(saved)
            if (idx >= 0 && saved != CUSTOM_MODEL) {
                spModel.setSelection(idx)
                etModelCustom.visibility = View.GONE
            } else {
                val customIdx = models.indexOf(CUSTOM_MODEL)
                spModel.setSelection(if (customIdx >= 0) customIdx else 0)
                etModelCustom.setText(saved)
                etModelCustom.visibility = View.VISIBLE
            }
            // 꾹 눌러 놓아 둔 자리에 있으면 산책을 켜 두었어도 스위치는 꺼진다 —
            // 한 번 탭으로 산책이 돌아오게 한다([MainSwitches.petWalk]).
            swPetWalk.isChecked = MainSwitches.petWalk(Prefs.petWalk(this), Prefs.petPinned(this))
            swPetWeb.isChecked = Prefs.petWeb(this)
            swWake.isChecked = Prefs.wakeOn(this)

            etOfficeLink.setText(Prefs.officeLink(this))
            etOfficeRoom.setText(Prefs.officeRoom(this))
            // The saved key never goes back onto the screen: the field stays empty
            // and says a key is already on this phone, until the owner pastes one.
            val savedKey = Prefs.officeKey(this)
            etOfficeKey.hint = if (savedKey.isEmpty()) {
                "방 주인 열쇠 48자(hex) · amk_… · 초대링크(#k=…)"
            } else {
                "저장됨 (${OfficeKey.tail(savedKey)}) · 바꿀 때만 새로 붙여넣기"
            }

            // 홈허브 릴레이 — 키는 방 열쇠와 같이 화면에 되돌려 그리지 않는다.
            etHomehubUrl.setText(Prefs.homehubUrl(this))
            val hubKey = Prefs.homehubRelayKey(this)
            etHomehubKey.setText("")
            etHomehubKey.hint = if (hubKey.isEmpty()) {
                getString(R.string.homehub_key_hint)
            } else {
                "저장됨 · 바꿀 때만 새로 붙여넣기"
            }
            swHomehubRelay.isChecked = Prefs.homehubRelayOn(this)
            tvHomehubStatus.text = homehubStatusText()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "설정값 채우기", t)
        } finally {
            binding = false
        }
    }

    /**
     * 저장 버튼: 입력칸을 저장하고 화면을 다시 연다.
     */
    private fun saveOffice() {
        if (!saveOfficeInputs()) return
        refresh()
        loadedUrl = ""
        loadOffice()
        Toast.makeText(
            this,
            if (Prefs.officeKey(this).isEmpty()) "저장했습니다 · 방 열쇠는 아직 없습니다"
            else "태경비서실 연동을 저장했습니다",
            Toast.LENGTH_SHORT
        ).show()
    }

    /**
     * Stores the office address, room code, link and key. A pasted invite link
     * is reduced to the key alone; an empty key field keeps the key already on
     * this phone. Returns false (with a toast) when the key cannot be used.
     */
    private fun saveOfficeInputs(): Boolean {
        val typedKey = etOfficeKey.text?.toString().orEmpty().trim()
        if (typedKey.isNotEmpty()) {
            val parsed = OfficeKey.parse(typedKey)
            val problem = OfficeKey.problem(parsed)
            if (problem != null) {
                Toast.makeText(this, problem, Toast.LENGTH_LONG).show()
                return false
            }
            Prefs.setOfficeKey(this, parsed)
            etOfficeKey.setText("")
        }
        val link = etOfficeLink.text?.toString().orEmpty().trim()
        // A pasted invite link carries the room and the key inside it, so the
        // two fields fill themselves instead of being retyped by hand.
        if (link.isNotEmpty()) {
            Regex("/r/([^/?#]+)").find(link)?.groupValues?.getOrNull(1)?.let { room ->
                if (room.isNotBlank() && etOfficeRoom.text.isNullOrBlank()) {
                    etOfficeRoom.setText(room)
                }
            }
            if (typedKey.isEmpty()) {
                val fromLink = OfficeKey.parse(link)
                if (OfficeKey.problem(fromLink) == null) Prefs.setOfficeKey(this, fromLink)
            }
        }
        Prefs.setOfficeLink(this, link)
        Prefs.setOfficeRoom(this, etOfficeRoom.text?.toString().orEmpty())
        loadPrefs()
        return true
    }

    /**
     * 「방 고르기」 — 방 주인 열쇠로 `GET /api/rooms`를 불러, 방 이름과 코드 중에서
     * 고르게 한다. 고른 방은 방 코드 칸에 들어가고 그대로 저장된다.
     */
    private fun pickRoom() {
        if (!saveOfficeInputs()) return
        if (Prefs.officeKey(this).isEmpty()) {
            Toast.makeText(this, "먼저 방 주인 열쇠를 넣고 저장해 주세요", Toast.LENGTH_LONG).show()
            return
        }
        btnOfficeRooms.isEnabled = false
        btnOfficeRooms.text = "불러오는 중…"
        Bg.start("office-rooms") {
            val rooms = try {
                OfficeClient.listRooms(applicationContext)
            } catch (t: Throwable) {
                CrashCatcher.note(applicationContext, "방 목록", t)
                null
            }
            runOnUiThread {
                btnOfficeRooms.isEnabled = true
                btnOfficeRooms.text = getString(R.string.office_rooms)
                when {
                    rooms == null -> toastLong("방 목록을 받지 못했습니다")
                    !rooms.ok -> toastLong(rooms.error ?: "방 목록을 받지 못했습니다")
                    rooms.list.isEmpty() -> toastLong("이 열쇠로 볼 수 있는 방이 없습니다")
                    else -> showRoomChooser(rooms.list)
                }
            }
        }
    }

    private fun showRoomChooser(rooms: List<RoomInfo>) {
        try {
            val labels = rooms.map { r -> r.label + "  ·  " + r.id }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("방 고르기")
                .setItems(labels) { _, index ->
                    val room = rooms.getOrNull(index) ?: return@setItems
                    etOfficeRoom.setText(room.id)
                    if (!saveOfficeInputs()) return@setItems
                    refresh()
                    loadedUrl = ""
                    loadOffice()
                    toastLong("방을 골랐습니다: " + room.label + " (" + room.id + ")")
                }
                .setNegativeButton("취소", null)
                .show()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "방 고르기", t)
            toastLong("방 목록을 보여 주지 못했습니다")
        }
    }

    private fun toastLong(message: String) {
        try {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        } catch (t: Throwable) {
            // 화면이 이미 닫혔을 수 있다.
        }
    }

    // ------------------------------------------------------------- 호출어 대기

    /**
     * 「금콩아」 스위치.
     *
     * 켜는 순서가 중요하다: 마이크 권한 → (Android 13+) 알림 권한 안내 → 서비스.
     * 권한이 없는데 스위치만 켜 두면 서비스가 즉시 죽어 "켜진 줄 알았는데 아닌"
     * 상태가 되므로, 권한이 허용된 뒤에야 [Prefs.setWakeOn]을 참으로 쓴다.
     */
    private fun setWakeOn(on: Boolean) {
        if (!on) {
            Prefs.setWakeOn(this, false)
            WakeWordService.stop(this)
            toastLong("호출어 대기를 껐습니다 · 마이크도 닫았습니다")
            refresh()
            return
        }
        if (!VoiceInput.available(this)) {
            Prefs.setWakeOn(this, false)
            toastLong("이 기기에는 음성 인식 서비스가 없습니다")
            refresh()
            return
        }
        if (!VoiceInput.permitted(this)) {
            pendingWake = true
            toastLong("마이크를 허용하면 바로 「금콩아」 대기가 시작됩니다")
            micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
            refresh()
            return
        }
        askNotifyOnce()
        if (WakeWordService.start(this)) {
            Prefs.setWakeOn(this, true)
            toastLong("「금콩아」라고 부르면 듣습니다 · 알림에서 끌 수 있습니다")
        } else {
            Prefs.setWakeOn(this, false)
            toastLong("지금은 마이크 서비스를 열 수 없습니다 · 앱을 화면에 두고 다시 켜 주세요")
        }
        refresh()
    }

    /** Android 13+에서 한 번만 묻는다(거절해도 대기는 계속된다). */
    private fun askNotifyOnce() {
        try {
            if (android.os.Build.VERSION.SDK_INT < 33) return
            val granted = checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            if (granted) return
            if (Prefs.wakeOn(this)) return
            notifyPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "알림 권한", t)
        }
    }

    /**
     * 위젯·알림에서 이 화면으로 넘어온 요청.
     *
     * - [EXTRA_ASK_MIC]: 마이크 권한 창을 바로 띄운다.
     * - [EXTRA_LISTEN_ONCE]: 위젯 🎤가 백그라운드에서 서비스를 못 열었을 때 —
     *   앱이 화면에 있으니 여기서는 반드시 열린다.
     *
     * 어느 쪽이든 요청은 한 번만 처리되도록 인텐트에서 지운다(회전·재개 때 반복 방지).
     */
    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        val askMic = intent.getBooleanExtra(EXTRA_ASK_MIC, false)
        val listenOnce = intent.getBooleanExtra(EXTRA_LISTEN_ONCE, false)
        intent.removeExtra(EXTRA_ASK_MIC)
        intent.removeExtra(EXTRA_LISTEN_ONCE)

        if (askMic && !VoiceInput.permitted(this)) {
            micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
            return
        }
        if (listenOnce) {
            if (!VoiceInput.permitted(this)) {
                toastLong("마이크 권한이 없습니다 · 🎤 마이크 권한을 눌러 허용해 주세요")
                return
            }
            if (!WakeWordService.command(this)) {
                toastLong("음성 인식을 열지 못했습니다 · 채팅의 🎤를 눌러 주세요")
            }
            return
        }
        // 앱을 열 때마다 주인이 켜 둔 대기를 되살린다(재부팅·서비스 종료 뒤 복구 경로).
        if (Prefs.wakeOn(this) && !WakeWordService.isRunning() && VoiceInput.permitted(this)) {
            WakeWordService.start(this)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        try {
            setIntent(intent)
            handleIntent(intent)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "위젯 요청", t)
        }
    }

    /** Asks the room for its own name, without reading or consuming any message. */
    private fun testOffice() {
        btnOfficeTest.isEnabled = false
        btnOfficeTest.text = "확인 중…"
        Bg.start("office-ping") {
            val result = try {
                OfficeClient.ping(applicationContext)
            } catch (t: Throwable) {
                CrashCatcher.note(applicationContext, "연결 확인", t)
                OfficeClient.Out("{}", "연결 확인 중 오류: " + t.javaClass.simpleName, false)
            }
            runOnUiThread {
                btnOfficeTest.isEnabled = true
                btnOfficeTest.text = "연결 확인"
                Toast.makeText(this, result.short, Toast.LENGTH_LONG).show()
            }
        }
    }

    // ------------------------------------------------------------- 홈허브 릴레이

    /** 주소와 키가 모두 갖춰졌는가 — 스위치를 켜도 되는 상태. */
    private fun homehubReady(): Boolean =
        Prefs.homehubUrl(this).isNotBlank() && Prefs.homehubRelayKey(this).isNotEmpty()

    /**
     * 「릴레이 저장」 — 주소는 다듬어 저장하고, 키는 새로 적었을 때만 바꾼다
     * (빈 칸은 "지금 폰에 있는 키 그대로"라는 뜻 — 방 열쇠 칸과 같은 방식).
     */
    private fun saveHomehub() {
        val typedKey = etHomehubKey.text?.toString().orEmpty().trim()
        val raw = etHomehubUrl.text?.toString().orEmpty().trim()
        val base = HomeHubRelay.normalizeUrl(raw)
        if (base.isNotEmpty()) {
            val problem = HomeHubRelay.urlProblem(base)
            if (problem != null) {
                Toast.makeText(this, problem, Toast.LENGTH_LONG).show()
                return
            }
        }
        if (typedKey.isNotEmpty()) {
            Prefs.setHomehubRelayKey(this, typedKey)
            etHomehubKey.setText("")
        }
        Prefs.setHomehubUrl(this, base)
        loadPrefs()
        refresh()
        val hasKey = Prefs.homehubRelayKey(this).isNotEmpty()
        Toast.makeText(
            this,
            when {
                base.isEmpty() -> "저장했습니다 · 홈허브 주소는 아직 비어 있습니다"
                !hasKey -> "저장했습니다 · 릴레이 키는 아직 없습니다"
                else -> "홈허브 릴레이 설정을 저장했습니다"
            },
            Toast.LENGTH_SHORT
        ).show()
    }

    /** 「연결 확인」 — `?peek=1`로 명령을 가져가지 않고 주소·키만 확인한다. */
    private fun testHomehub() {
        saveHomehub()
        if (Prefs.homehubUrl(this).isBlank() || Prefs.homehubRelayKey(this).isEmpty()) return
        btnHomehubTest.isEnabled = false
        btnHomehubTest.text = "확인 중…"
        Bg.start("homehub-probe") {
            val line = try {
                HomeHubRelayClient.probe(applicationContext)
            } catch (t: Throwable) {
                CrashCatcher.note(applicationContext, "홈허브 연결 확인", t)
                "연결 확인 중 오류: " + t.javaClass.simpleName
            }
            runOnUiThread {
                btnHomehubTest.isEnabled = true
                btnHomehubTest.text = "연결 확인"
                toastLong(line)
                refresh()
            }
        }
    }

    /** 설정 화면의 「최근 릴레이 상태」 — 왜 돌거나 왜 안 도는지 한 줄. */
    private fun homehubStatusText(): String = HomeHubRelay.statusText(
        HomeHubRelay.View(
            on = Prefs.homehubRelayOn(this),
            url = HomeHubRelay.normalizeUrl(Prefs.homehubUrl(this)),
            hasKey = Prefs.homehubRelayKey(this).isNotEmpty(),
            accessOn = PhoneLinkAccessibilityService.instance != null,
            paused = Prefs.isPaused(this),
            last = Prefs.homehubRelayStatus(this)
        )
    )

    /** Asks Gemini which models this key can call and offers them in the spinner. */
    private fun fetchModels() {
        Prefs.setApiKey(this, etApiKey.text?.toString().orEmpty())
        if (Prefs.apiKey(this).isBlank()) {
            Toast.makeText(this, "API 키를 먼저 입력해 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        btnModels.isEnabled = false
        btnModels.text = "불러오는 중…"
        Bg.start("models") {
            val result = try {
                GeminiClient.listModels(applicationContext)
            } catch (t: Throwable) {
                CrashCatcher.note(applicationContext, "모델 목록", t)
                GeminiClient.ModelList(emptyList(), t.javaClass.simpleName + ": " + (t.message ?: ""))
            }
            runOnUiThread {
                btnModels.isEnabled = true
                btnModels.text = getString(R.string.load_models)
                if (result.error != null || result.names.isEmpty()) {
                    Toast.makeText(
                        this,
                        "모델 목록을 받지 못했습니다: " + (result.error ?: "빈 목록"),
                        Toast.LENGTH_LONG
                    ).show()
                    return@runOnUiThread
                }
                val current = Prefs.model(this)
                models.clear()
                models.addAll(result.names)
                ensureCustomOption()
                modelAdapter.notifyDataSetChanged()
                val idx = models.indexOf(current)
                if (idx >= 0 && current != CUSTOM_MODEL) spModel.setSelection(idx)
                Toast.makeText(this, "${result.names.size}개 모델을 받았습니다", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ------------------------------------------------------------------ refresh

    private fun togglePause() {
        val nowPaused = !Prefs.isPaused(this)
        if (nowPaused) {
            Gate.pause(this)
            AgentEngine.stop("주인이 일시정지")
        } else {
            Gate.resume(this)
        }
        try {
            PhoneLinkAccessibilityService.instance?.overlayController()
                ?.setPetState(if (nowPaused) "paused" else "idle")
        } catch (t: Throwable) {
            CrashCatcher.note(this, "루미 상태", t)
        }
        refresh()
        Toast.makeText(
            this,
            if (nowPaused) "일시정지 — ▶를 누르면 바로 다시 해요" else "다시 시작합니다",
            Toast.LENGTH_SHORT
        ).show()
    }

    /** Never a reason to close the app: a broken read is recorded and skipped. */
    private fun refresh() {
        if (!viewsReady) return
        try {
            refreshNow()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "화면 갱신", t)
        }
    }

    private fun refreshNow() {
        val accessOn = PhoneLinkAccessibilityService.instance != null
        val overlayOn = Settings.canDrawOverlays(this)
        val paused = Prefs.isPaused(this)

        headerDot.setBackgroundResource(
            when {
                paused -> R.drawable.bg_dot_amber
                accessOn && overlayOn -> R.drawable.bg_dot_green
                else -> R.drawable.bg_dot_grey
            }
        )
        tvTitle.text = "링콩 · 태경 비서실"
        btnPause.text = if (paused) "▶" else "⏸"
        btnPause.setTextColor(
            ContextCompat.getColor(this, if (paused) R.color.primary else R.color.text)
        )
        btnPause.setBackgroundResource(if (paused) R.drawable.bg_pill_blue else R.drawable.bg_pill_soft)

        val cost = Usage.krwText(Prefs.usageTodayMicroUsd(this))
        tvCost.text = "오늘 $cost"

        // 펫을 꾹 눌러 놓아 둔 채 앱으로 돌아오면(틱마다·onResume마다) 「펫 산책」
        // 스위치를 실제 상태에 맞춘다.
        syncWalkSwitch()
        // 「금콩아」 스위치도 마찬가지다 — 권한을 거절했거나 서비스가 스스로 멈춰
        // 저장값이 꺼졌는데 스위치만 켜져 있는 어긋남을 여기서 바로 잡는다.
        syncWakeSwitch()

        btnBubble.text = if (Prefs.bubbleOn(this)) "루미 숨기기" else "루미 띄우기"
        btnMic.text = if (VoiceInput.permitted(this)) "🎤 마이크 허용됨" else "🎤 마이크 권한"
        btnOfficeWeb.text = if (Prefs.officeWeb(this)) "웹 화면 끄기 (문제 확인용)" else "웹 화면 켜기"
        tvHomehubStatus.text = homehubStatusText()

        val sb = StringBuilder()
        sb.append(if (paused) "⏸ 일시정지 — 헤더의 ▶로 다시 시작" else "● 활성 — 접근성이 켜져 있는 동안 계속 동작")
        sb.append("\n접근성: ").append(if (accessOn) "켜짐" else "꺼짐 — 설정에서 켜세요")
        sb.append(" · 다른 앱 위 표시: ").append(if (overlayOn) "허용" else "필요")
        sb.append("\n모델: ").append(Prefs.model(this))
        sb.append("\n태경비서실: ").append(
            if (Prefs.officeKey(this).isEmpty()) "열쇠 없음 — 3번에서 넣으세요" else "연동됨"
        )
        sb.append("\n홈허브 릴레이: ").append(
            when {
                !Prefs.homehubRelayOn(this) -> "꺼짐 — 4번에서 켜면 명령을 받습니다"
                Prefs.homehubUrl(this).isBlank() || Prefs.homehubRelayKey(this).isEmpty() ->
                    "설정 부족 — 4번에서 주소·키를 넣으세요"
                else -> "켜짐 · " + Prefs.homehubRelayStatus(this).ifBlank { "곧 확인합니다" }
            }
        )
        sb.append("\n음성 입력: ").append(VoiceInput.stateText(this))
        val wakeState = when {
            !Prefs.wakeOn(this) -> "꺼짐"
            WakeWordService.isRunning() -> "「금콩아」 듣는 중"
            else -> "켜는 중… (앱을 열어 두면 바로 붙습니다)"
        }
        sb.append("\n호출어 대기: ").append(wakeState)
        sb.append(" · 홈 위젯 🎤는 스위치와 상관없이 한 번 듣습니다")
        if (CrashCatcher.safeMode(this)) sb.append("\n🛟 안전 모드 — 웹 화면을 빼고 열었습니다")
        tvStatus.text = sb.toString()

        val todayIn = Prefs.usageTodayIn(this)
        val todayOut = Prefs.usageTodayOut(this)
        val todayUsd = Prefs.usageTodayMicroUsd(this)
        val totalIn = Prefs.usageTotalIn(this)
        val totalOut = Prefs.usageTotalOut(this)
        val totalUsd = Prefs.usageTotalMicroUsd(this)
        tvUsage.text = "📊 Gemini API 사용량 · 예상 금액\n" +
            "오늘 · 입력 ${Usage.tokensText(todayIn)} · 출력 ${Usage.tokensText(todayOut)} 토큰\n" +
            "      ${Usage.usdText(todayUsd)} (약 ${Usage.krwText(todayUsd)})\n" +
            "누적 · 입력 ${Usage.tokensText(totalIn)} · 출력 ${Usage.tokensText(totalOut)} 토큰\n" +
            "      ${Usage.usdText(totalUsd)} (약 ${Usage.krwText(totalUsd)})\n" +
            "표시 금액은 공식 단가 기반 추정치(환율 1,400원/$) · 무료 티어라면 실제 과금은 0원입니다."

        val hist = FinanceGuard.history(this)
        tvGuard.text = "🛡 금융 가드 작동 중" +
            (if (FinanceGuard.recentlyBlocked()) " · 방금 차단됨" else "") +
            " · 은행·증권·카드·페이 앱은 읽지도 누르지도 않습니다"
        tvGuard.setTextColor(
            ContextCompat.getColor(
                this,
                if (FinanceGuard.recentlyBlocked()) R.color.danger else R.color.primary
            )
        )
        tvGuardLog.text = if (hist.isEmpty()) {
            "아직 차단한 기록이 없습니다. (최근 20건까지 이 폰에 저장)"
        } else {
            val head = "최근 차단 ${hist.size}건 · 최근 20건까지 저장\n"
            head + hist.take(10).joinToString("\n") { e -> "· " + e.line() }
        }

        // Only while the settings screen is open: the trace is long and the
        // owner may be selecting part of it.
        if (settingsPanel.visibility == View.VISIBLE) {
            tvCrash.text = CrashCatcher.text(this)
        }
    }

    /**
     * 「펫 산책」 스위치를 지금 실제로 걷는 상태에 맞춘다.
     *
     * 펫을 꾹 눌러 옮겨 두면 [Prefs.petPinned]가 서고 산책은 그 자리를 건드리지
     * 않는다. 그런데 스위치는 `petWalk`만 보여 주었기 때문에 켜진 채로 남았고,
     * 주인은 껐다 켜는 두 번의 손짓을 해야 산책이 돌아오는 것을 알 수 없었다.
     * 이제 스위치는 실제 상태([MainSwitches.petWalk])를 보여 주므로, 펫을 옮겨
     * 두고 돌아오면 꺼진 스위치를 한 번 탭하는 것으로 산책이 돌아온다.
     *
     * 스위치를 프로그램으로 바꾸는 동안에는 [binding]을 세워, 저장 리스너가 그
     * 값을 주인의 선택으로 오해하지 않게 한다(설정값 채우기와 같은 방식).
     */
    private fun syncWalkSwitch() {
        try {
            if (!viewsReady) return
            val walking = MainSwitches.petWalk(Prefs.petWalk(this), Prefs.petPinned(this))
            if (swPetWalk.isChecked == walking) return
            val wasBinding = binding
            binding = true
            try {
                swPetWalk.isChecked = walking
            } finally {
                binding = wasBinding
            }
        } catch (t: Throwable) {
            CrashCatcher.note(this, "산책 스위치 맞추기", t)
        }
    }

    /**
     * 「금콩아」 호출어 스위치를 지금 실제 상태([Prefs.wakeOn])에 맞춘다 (v4.2.2).
     *
     * 스위치를 켜 놓고 마이크 권한을 거절하면 `pendingWake`만 꺼져 스위치는 켜진
     * 채로 남았다 — 설정 화면을 닫았다 다시 열기 전까지, 주인은 듣고 있다고 믿는
     * 상태였다. 서비스가 연속 오류·권한 회수로 스스로 멈출 때도 같은 어긋남이 난다.
     * 이제 스위치는 저장값 하나만 따르므로([MainSwitches.wake]), 거절·자체 중지
     * 어느 쪽이든 다음 갱신(2초 틱·onResume·권한 콜백)에서 바로 꺼진다.
     *
     * 스위치를 프로그램으로 바꾸는 동안에는 [binding]을 세워, 저장 리스너가 그
     * 값을 주인의 선택으로 오해하지 않게 한다(산책 스위치·설정값 채우기와 같은 방식).
     */
    private fun syncWakeSwitch() {
        try {
            if (!viewsReady) return
            val on = MainSwitches.wake(Prefs.wakeOn(this), pendingWake)
            if (swWake.isChecked == on) return
            val wasBinding = binding
            binding = true
            try {
                swWake.isChecked = on
            } finally {
                binding = wasBinding
            }
        } catch (t: Throwable) {
            CrashCatcher.note(this, "호출어 스위치 맞추기", t)
        }
    }

    // ------------------------------------------------------------------ life

    override fun onResume() {
        super.onResume()
        CrashCatcher.noteHealthy(this)
        refresh()
        ticker.removeCallbacks(tick)
        ticker.post(tick)
    }

    override fun onPause() {
        super.onPause()
        ticker.removeCallbacks(tick)
    }

    override fun onDestroy() {
        ticker.removeCallbacks(tick)
        try {
            val w = web
            web = null
            if (w != null) {
                try {
                    webHost.removeView(w)
                } catch (ignored: Throwable) {
                    // already detached
                }
                try {
                    w.stopLoading()
                    w.loadUrl("about:blank")
                    w.destroy()
                } catch (ignored: Throwable) {
                    // the renderer is already gone
                }
            }
        } catch (ignored: Throwable) {
            // nothing to clean
        }
        super.onDestroy()
    }

    @Deprecated("The office is a WebView, so back must walk its history first.")
    override fun onBackPressed() {
        try {
            if (viewsReady && settingsPanel.visibility == View.VISIBLE) {
                closeSettings()
                return
            }
            val w = web
            if (w != null && w.canGoBack()) {
                w.goBack()
                return
            }
        } catch (t: Throwable) {
            CrashCatcher.note(this, "뒤로 가기", t)
        }
        super.onBackPressed()
    }
}
