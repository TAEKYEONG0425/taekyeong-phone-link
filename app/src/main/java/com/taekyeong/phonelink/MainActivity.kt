package com.taekyeong.phonelink

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    companion object {
        private const val CUSTOM_MODEL = "직접 입력"
    }

    /** Offered first; the owner can also fetch the live list or type a name. */
    private val modelPresets = Prefs.MODEL_CHOICES.toMutableList()
    private val models: MutableList<String> = ArrayList(modelPresets)

    /**
     * The unlock windows the owner can pick. Half an hour is the default; 0 is
     * "keep it until I lock", which ends at the stop button, the bubble-off
     * gesture or the screen going dark.
     */
    private val minutes = listOf(30, 60, 180, 0)

    private fun minuteLabel(v: Int): String = when (v) {
        0 -> "계속 유지 (직접 잠글 때까지)"
        180 -> "3시간"
        else -> "${v}분"
    }

    private val micPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            refresh()
            Toast.makeText(
                this,
                if (granted) "🎤 마이크를 허용했습니다 · 패널의 🎤로 말해 주세요"
                else "마이크를 허용하지 않았습니다 · 글자로 입력할 수 있습니다",
                Toast.LENGTH_LONG
            ).show()
        }

    private lateinit var tvStatus: TextView
    private lateinit var tvGuard: TextView
    private lateinit var tvGuardLog: TextView
    private lateinit var tvUsage: TextView
    private lateinit var etApiKey: EditText
    private lateinit var spModel: Spinner
    private lateinit var etModelCustom: EditText
    private lateinit var btnModels: Button
    private lateinit var spMinutes: Spinner
    private lateinit var swEye: Switch
    private lateinit var swControl: Switch
    private lateinit var btnBubble: Button
    private lateinit var btnMic: Button

    private lateinit var etOfficeBase: EditText
    private lateinit var etOfficeRoom: EditText
    private lateinit var etOfficeKey: EditText
    private lateinit var btnOfficeTest: Button

    private lateinit var modelAdapter: ArrayAdapter<String>

    private val ticker = Handler(Looper.getMainLooper())
    private var binding = false

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            ticker.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // A build older than this one saved "gemini-2.5-flash", which the API
        // now answers with 404. Move that value before anything is shown.
        Prefs.migrate(this)

        tvStatus = findViewById(R.id.tvStatus)
        tvGuard = findViewById(R.id.tvGuard)
        tvGuardLog = findViewById(R.id.tvGuardLog)
        tvUsage = findViewById(R.id.tvUsage)
        etApiKey = findViewById(R.id.etApiKey)
        spModel = findViewById(R.id.spModel)
        etModelCustom = findViewById(R.id.etModelCustom)
        btnModels = findViewById(R.id.btnModels)
        spMinutes = findViewById(R.id.spMinutes)
        swEye = findViewById(R.id.swEye)
        swControl = findViewById(R.id.swControl)
        btnBubble = findViewById(R.id.btnBubble)
        btnMic = findViewById(R.id.btnMic)

        etOfficeBase = findViewById(R.id.etOfficeBase)
        etOfficeRoom = findViewById(R.id.etOfficeRoom)
        etOfficeKey = findViewById(R.id.etOfficeKey)
        btnOfficeTest = findViewById(R.id.btnOfficeTest)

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
        spMinutes.adapter = simpleAdapter(minutes.map { minuteLabel(it) })

        loadPrefs()

        findViewById<Button>(R.id.btnSave).setOnClickListener {
            val chosen = selectedModel()
            if (chosen.isEmpty()) {
                Toast.makeText(this, "모델명을 입력해 주세요", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            Prefs.setApiKey(this, etApiKey.text?.toString().orEmpty())
            Prefs.setModel(this, chosen)
            Prefs.setUnlockMinutes(this, minutes[spMinutes.selectedItemPosition.coerceIn(0, minutes.size - 1)])
            Toast.makeText(this, "저장했습니다 · 모델 $chosen", Toast.LENGTH_SHORT).show()
            loadPrefs()
            refresh()
        }

        btnModels.setOnClickListener { fetchModels() }

        findViewById<Button>(R.id.btnOfficeSave).setOnClickListener { saveOffice() }
        btnOfficeTest.setOnClickListener { testOffice() }

        findViewById<Button>(R.id.btnUnlock).setOnClickListener { requestUnlock() }

        findViewById<Button>(R.id.btnStop).setOnClickListener {
            Gate.stop(this)
            AgentEngine.stop()
            PhoneLinkAccessibilityService.instance?.overlayController()
                ?.addLine("⏹ 정지 — 재개는 생체 해제로만")
            Toast.makeText(this, "정지했습니다. 재개는 생체 해제로만 가능합니다.", Toast.LENGTH_LONG).show()
            refresh()
        }

        findViewById<Button>(R.id.btnUsageReset).setOnClickListener {
            Prefs.resetUsage(this)
            refresh()
            Toast.makeText(this, "사용량 기록을 0으로 초기화했습니다", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnOverlay).setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        btnBubble.setOnClickListener {
            val ov = PhoneLinkAccessibilityService.instance?.overlayController()
            if (ov == null) {
                Toast.makeText(this, "접근성 서비스를 먼저 켜 주세요", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (Prefs.bubbleOn(this)) {
                ov.showBubble(false)
                Toast.makeText(this, "버블을 껐습니다", Toast.LENGTH_SHORT).show()
            } else {
                ov.showBubble(true)
            }
            refresh()
        }

        btnMic.setOnClickListener {
            if (VoiceInput.permitted(this)) {
                Toast.makeText(
                    this,
                    if (VoiceInput.available(this)) "🎤 이미 허용됨 · 오버레이 채팅의 🎤를 누르면 말할 수 있어요"
                    else "이 기기에는 음성 인식 서비스가 없습니다",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
            }
        }

        swEye.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            if (checked && !Gate.isUnlocked(this)) {
                Toast.makeText(this, "먼저 생체 해제가 필요합니다", Toast.LENGTH_SHORT).show()
                loadPrefs()
                return@setOnCheckedChangeListener
            }
            Prefs.setEyeOn(this, checked)
            if (!checked) Prefs.setControlOn(this, false)
            loadPrefs()
            refresh()
        }

        swControl.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            if (checked && !Gate.isUnlocked(this)) {
                Toast.makeText(this, "먼저 생체 해제가 필요합니다", Toast.LENGTH_SHORT).show()
                loadPrefs()
                return@setOnCheckedChangeListener
            }
            if (checked) {
                Prefs.setEyeOn(this, true)
                Prefs.setControlOn(this, true)
            } else {
                Prefs.setControlOn(this, false)
            }
            loadPrefs()
            refresh()
        }
    }

    private fun simpleAdapter(items: List<String>): ArrayAdapter<String> {
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, items)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        return adapter
    }

    /** Keeps "직접 입력" as the last entry, wherever the list came from. */
    private fun ensureCustomOption() {
        models.remove(CUSTOM_MODEL)
        models.add(CUSTOM_MODEL)
    }

    /** The spinner value, or whatever the owner typed in the custom field. */
    private fun selectedModel(): String {
        val picked = models.getOrNull(spModel.selectedItemPosition).orEmpty()
        return if (picked == CUSTOM_MODEL) {
            etModelCustom.text?.toString()?.trim().orEmpty()
                .removePrefix("models/")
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
        val minIdx = minutes.indexOf(Prefs.unlockMinutes(this))
        spMinutes.setSelection(if (minIdx >= 0) minIdx else 0)
        swEye.isChecked = Prefs.eyeOn(this)
        swControl.isChecked = Prefs.controlOn(this)

        etOfficeBase.setText(Prefs.officeBase(this))
        etOfficeRoom.setText(Prefs.officeRoom(this))
        // The saved key never goes back onto the screen: the field stays empty
        // and says a key is already on this phone, until the owner pastes one.
        val savedKey = Prefs.officeKey(this)
        // A key already typed into the box is left alone; only the hint follows
        // what is stored, so nothing the owner pasted disappears mid-edit.
        etOfficeKey.hint = if (savedKey.isEmpty()) {
            "방 열쇠 amk_… 또는 초대링크(#k=…)"
        } else {
            "저장됨 (${OfficeKey.tail(savedKey)}) · 바꿀 때만 새로 붙여넣기"
        }
        binding = false
    }

    /**
     * Stores the room address, code and key. A pasted invite link is reduced to
     * the key alone; an empty key field keeps the key already on this phone.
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
        Prefs.setOfficeBase(this, etOfficeBase.text?.toString().orEmpty())
        Prefs.setOfficeRoom(this, etOfficeRoom.text?.toString().orEmpty())
        loadPrefs()
        refresh()
        Toast.makeText(
            this,
            if (Prefs.officeKey(this).isEmpty()) "저장했습니다 · 방 열쇠는 아직 없습니다" else "태경비서방 연동을 저장했습니다",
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
                if (idx >= 0 && current != CUSTOM_MODEL) {
                    spModel.setSelection(idx)
                }
                Toast.makeText(
                    this,
                    "${result.names.size}개 모델을 받았습니다",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }.start()
    }

    private fun refresh() {
        val accessOn = PhoneLinkAccessibilityService.instance != null
        val overlayOn = Settings.canDrawOverlays(this)
        val bubbleOn = Prefs.bubbleOn(this)
        btnBubble.text = if (bubbleOn) "버블 끄기" else "버블 띄우기"
        btnMic.text = if (VoiceInput.permitted(this)) "🎤 마이크 허용됨" else "🎤 마이크 권한 (음성 입력)"
        val sb = StringBuilder()
        sb.append(Gate.statusText(this))
        sb.append("\n접근성: ").append(if (accessOn) "켜짐" else "꺼짐 — 설정에서 켜세요")
        sb.append(" · 다른 앱 위 표시: ").append(if (overlayOn) "허용" else "필요")
        sb.append("\n모델: ").append(Prefs.model(this))
        sb.append("\n태경비서방: ").append(
            if (Prefs.officeKey(this).isEmpty()) "열쇠 없음 — 4번에서 넣으세요" else "연동됨"
        )
        sb.append("\n음성 입력: ").append(VoiceInput.stateText(this))
        tvStatus.text = sb.toString()

        // Gemini usage: the API's own token counts for this phone's key, plus a
        // price estimated from public rates. Nothing is billed from here.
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

        // The guard's own card: it is always on, and every moment it stopped
        // something is written here for the owner to read.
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

    private fun requestUnlock() {
        val manager = BiometricManager.from(this)
        val strong = BiometricManager.Authenticators.BIOMETRIC_STRONG
        val credential = BiometricManager.Authenticators.DEVICE_CREDENTIAL
        val canBio = manager.canAuthenticate(strong) == BiometricManager.BIOMETRIC_SUCCESS
        val allowed = if (canBio) strong or credential else credential

        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(
            this,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(
                    result: BiometricPrompt.AuthenticationResult
                ) {
                    val mins = Prefs.unlockMinutes(this@MainActivity)
                    Gate.unlock(this@MainActivity, mins)
                    loadPrefs()
                    refresh()
                    Toast.makeText(
                        this@MainActivity,
                        if (mins <= 0) "해제되었습니다 · 직접 잠글 때까지 계속 유지"
                        else "해제되었습니다 · $mins 분 동안 보기+제어",
                        Toast.LENGTH_SHORT
                    ).show()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    Toast.makeText(
                        this@MainActivity,
                        "인증되지 않았습니다: $errString",
                        Toast.LENGTH_SHORT
                    ).show()
                    refresh()
                }
            }
        )

        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("금콩 링크 해제")
            .setSubtitle(
                if (Prefs.unlockMinutes(this) <= 0) "직접 잠글 때까지 열려 있습니다"
                else "${Prefs.unlockMinutes(this)}분 동안만 화면 보기·조작이 열립니다"
            )
            .setAllowedAuthenticators(allowed)
            .build()

        try {
            prompt.authenticate(info)
        } catch (e: Exception) {
            Toast.makeText(this, "생체 인증을 열 수 없습니다: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        loadPrefs()
        refresh()
        ticker.removeCallbacks(tick)
        ticker.post(tick)
    }

    override fun onPause() {
        super.onPause()
        ticker.removeCallbacks(tick)
    }
}
