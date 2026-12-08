package com.taekyeong.phonelink

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/**
 * 링콩 v4.0.0 — the app is the 태경 비서실 first: a full WebView of the office
 * under a thin white header (active dot, today's API cost, ⏸/▶, ⚙️). Settings
 * open over it with the accessibility state, the Gemini key and model, the
 * office address and room key, the pet's stroll switch and the usage card.
 *
 * There is no clock and no fingerprint any more: the assistant is awake while
 * the accessibility service is on, and the only rest is the owner's ⏸.
 */
class MainActivity : AppCompatActivity() {

    companion object {
        private const val CUSTOM_MODEL = "직접 입력"
        private const val HOME_URL = Prefs.OFFICE_BASE_DEFAULT
    }

    private val models: MutableList<String> = ArrayList(Prefs.MODEL_CHOICES)

    private val micPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            refresh()
            Toast.makeText(
                this,
                if (granted) "🎤 마이크를 허용했습니다 · 채팅의 🎤로 말해 주세요"
                else "마이크를 허용하지 않았습니다 · 글자로 입력할 수 있습니다",
                Toast.LENGTH_LONG
            ).show()
        }

    private lateinit var web: WebView
    private lateinit var headerDot: View
    private lateinit var tvTitle: TextView
    private lateinit var tvCost: TextView
    private lateinit var btnPause: TextView
    private lateinit var settingsPanel: View

    private lateinit var tvStatus: TextView
    private lateinit var tvGuard: TextView
    private lateinit var tvGuardLog: TextView
    private lateinit var tvUsage: TextView
    private lateinit var etApiKey: EditText
    private lateinit var spModel: Spinner
    private lateinit var etModelCustom: EditText
    private lateinit var btnModels: Button
    private lateinit var btnBubble: Button
    private lateinit var btnMic: Button
    private lateinit var swPetWalk: Switch

    private lateinit var etOfficeLink: EditText
    private lateinit var etOfficeRoom: EditText
    private lateinit var etOfficeKey: EditText
    private lateinit var btnOfficeTest: Button

    private lateinit var modelAdapter: ArrayAdapter<String>

    private val ticker = Handler(Looper.getMainLooper())
    private var binding = false
    private var loadedUrl: String = ""

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            ticker.postDelayed(this, 2_000L)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // A build older than this one saved "gemini-2.5-flash", which the API
        // now answers with 404. Move that value before anything is shown.
        Prefs.migrate(this)

        web = findViewById(R.id.webMain)
        headerDot = findViewById(R.id.headerDot)
        tvTitle = findViewById(R.id.tvTitle)
        tvCost = findViewById(R.id.tvCost)
        btnPause = findViewById(R.id.btnPause)
        settingsPanel = findViewById(R.id.settingsPanel)

        tvStatus = findViewById(R.id.tvStatus)
        tvGuard = findViewById(R.id.tvGuard)
        tvGuardLog = findViewById(R.id.tvGuardLog)
        tvUsage = findViewById(R.id.tvUsage)
        etApiKey = findViewById(R.id.etApiKey)
        spModel = findViewById(R.id.spModel)
        etModelCustom = findViewById(R.id.etModelCustom)
        btnModels = findViewById(R.id.btnModels)
        btnBubble = findViewById(R.id.btnBubble)
        btnMic = findViewById(R.id.btnMic)
        swPetWalk = findViewById(R.id.swPetWalk)
        etOfficeLink = findViewById(R.id.etOfficeLink)
        etOfficeRoom = findViewById(R.id.etOfficeRoom)
        etOfficeKey = findViewById(R.id.etOfficeKey)
        btnOfficeTest = findViewById(R.id.btnOfficeTest)

        setupWeb()
        setupSettings()
        loadOffice()

        findViewById<View>(R.id.btnSettings).setOnClickListener { openSettings() }
        findViewById<View>(R.id.btnSettingsClose).setOnClickListener { closeSettings() }
        findViewById<View>(R.id.btnPause).setOnClickListener { togglePause() }
        tvTitle.setOnClickListener { loadOffice() }
        tvTitle.setOnLongClickListener {
            openSettings()
            true
        }

    }

    // ------------------------------------------------------------------ web

    private fun officeUrl(): String {
        val link = Prefs.officeLink(this).trim()
        if (link.startsWith("http://") || link.startsWith("https://")) return link
        return Prefs.officeBase(this)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWeb() {
        val s = web.settings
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
        s.userAgentString = s.userAgentString + " Linkong/4.0.0"
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)

        web.setBackgroundColor(0xFFFFFFFF.toInt())
        web.isVerticalScrollBarEnabled = true
        web.webViewClient = object : WebViewClient() {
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
                if (request?.isForMainFrame == true) {
                    tvTitle.text = "링콩 · 연결 안 됨"
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                tvTitle.text = "링콩 · 태경 비서실"
            }
        }
        web.setDownloadListener { url, _, _, _, _ ->
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (e: Throwable) {
                Toast.makeText(this, "이 파일을 열 수 없습니다", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadOffice() {
        val url = officeUrl()
        if (url == loadedUrl && web.url != null && web.url != "about:blank") return
        loadedUrl = url
        web.loadUrl(url)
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
            Toast.makeText(
                this,
                if (checked) "루미가 빈 곳으로 천천히 산책합니다" else "루미가 한자리에 머뭅니다",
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
    }

    private fun openSettings() {
        settingsPanel.visibility = View.VISIBLE
        loadPrefs()
        refresh()
    }

    private fun closeSettings() {
        settingsPanel.visibility = View.GONE
        loadOffice()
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
        swPetWalk.isChecked = Prefs.petWalk(this)

        etOfficeLink.setText(Prefs.officeLink(this))
        etOfficeRoom.setText(Prefs.officeRoom(this))
        // The saved key never goes back onto the screen: the field stays empty
        // and says a key is already on this phone, until the owner pastes one.
        val savedKey = Prefs.officeKey(this)
        etOfficeKey.hint = if (savedKey.isEmpty()) {
            "방 열쇠 amk_… 또는 초대링크(#k=…)"
        } else {
            "저장됨 (${OfficeKey.tail(savedKey)}) · 바꿀 때만 새로 붙여넣기"
        }
        binding = false
    }

    /**
     * Stores the office address, room code, link and key. A pasted invite link
     * is reduced to the key alone; an empty key field keeps the key already on
     * this phone.
     */
    private fun saveOffice() {
        val typedKey = etOfficeKey.text?.toString().orEmpty().trim()
        if (typedKey.isNotEmpty()) {
            val parsed = OfficeKey.parse(typedKey)
            if (parsed.startsWith("ams_")) {
                Toast.makeText(
                    this,
                    "공간 관리 열쇠(ams_)가 아닌 태경비서 방 참여자 열쇠(amk_...)를 넣어 주세요.",
                    Toast.LENGTH_LONG
                ).show()
                return
            }
            if (!OfficeKey.looksValid(parsed)) {
                Toast.makeText(
                    this,
                    "열쇠 형식이 아닙니다. amk_… 열쇠나 #k=… 가 들어간 초대링크를 붙여넣어 주세요",
                    Toast.LENGTH_LONG
                ).show()
                return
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
                if (OfficeKey.looksValid(fromLink)) Prefs.setOfficeKey(this, fromLink)
            }
        }
        Prefs.setOfficeLink(this, link)
        Prefs.setOfficeRoom(this, etOfficeRoom.text?.toString().orEmpty())
        loadPrefs()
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

    /** Asks the room for its own name, without reading or consuming any message. */
    private fun testOffice() {
        btnOfficeTest.isEnabled = false
        btnOfficeTest.text = "확인 중…"
        Thread {
            val result = OfficeClient.ping(applicationContext)
            runOnUiThread {
                btnOfficeTest.isEnabled = true
                btnOfficeTest.text = "연결 확인"
                Toast.makeText(this, result.short, Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    /** Asks Gemini which models this key can call and offers them in the spinner. */
    private fun fetchModels() {
        Prefs.setApiKey(this, etApiKey.text?.toString().orEmpty())
        if (Prefs.apiKey(this).isBlank()) {
            Toast.makeText(this, "API 키를 먼저 입력해 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        btnModels.isEnabled = false
        btnModels.text = "불러오는 중…"
        Thread {
            val result = GeminiClient.listModels(applicationContext)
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
        }.start()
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
        PhoneLinkAccessibilityService.instance?.overlayController()
            ?.setPetState(if (nowPaused) "paused" else "idle")
        refresh()
        Toast.makeText(
            this,
            if (nowPaused) "일시정지 — ▶를 누르면 바로 다시 해요" else "다시 시작합니다",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun refresh() {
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

        btnBubble.text = if (Prefs.bubbleOn(this)) "루미 숨기기" else "루미 띄우기"
        btnMic.text = if (VoiceInput.permitted(this)) "🎤 마이크 허용됨" else "🎤 마이크 권한"

        val sb = StringBuilder()
        sb.append(if (paused) "⏸ 일시정지 — 헤더의 ▶로 다시 시작" else "● 활성 — 접근성이 켜져 있는 동안 계속 동작")
        sb.append("\n접근성: ").append(if (accessOn) "켜짐" else "꺼짐 — 설정에서 켜세요")
        sb.append(" · 다른 앱 위 표시: ").append(if (overlayOn) "허용" else "필요")
        sb.append("\n모델: ").append(Prefs.model(this))
        sb.append("\n태경비서실: ").append(
            if (Prefs.officeKey(this).isEmpty()) "열쇠 없음 — 3번에서 넣으세요" else "연동됨"
        )
        sb.append("\n음성 입력: ").append(VoiceInput.stateText(this))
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
    }

    // ------------------------------------------------------------------ life

    override fun onResume() {
        super.onResume()
        refresh()
        ticker.removeCallbacks(tick)
        ticker.post(tick)
    }

    override fun onPause() {
        super.onPause()
        ticker.removeCallbacks(tick)
    }

    @Deprecated("The office is a WebView, so back must walk its history first.")
    override fun onBackPressed() {
        if (settingsPanel.visibility == View.VISIBLE) {
            closeSettings()
            return
        }
        if (web.canGoBack()) {
            web.goBack()
            return
        }
        super.onBackPressed()
    }
}
