package com.taekyeong.phonelink

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private val models = listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash")
    private val minutes = listOf(5, 10, 15)

    private lateinit var tvStatus: TextView
    private lateinit var etApiKey: EditText
    private lateinit var spModel: Spinner
    private lateinit var spMinutes: Spinner
    private lateinit var swEye: Switch
    private lateinit var swControl: Switch
    private lateinit var btnBubble: Button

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

        tvStatus = findViewById(R.id.tvStatus)
        etApiKey = findViewById(R.id.etApiKey)
        spModel = findViewById(R.id.spModel)
        spMinutes = findViewById(R.id.spMinutes)
        swEye = findViewById(R.id.swEye)
        swControl = findViewById(R.id.swControl)
        btnBubble = findViewById(R.id.btnBubble)

        spModel.adapter = simpleAdapter(models)
        spMinutes.adapter = simpleAdapter(minutes.map { "${it}분" })

        loadPrefs()

        findViewById<Button>(R.id.btnSave).setOnClickListener {
            Prefs.setApiKey(this, etApiKey.text?.toString().orEmpty())
            Prefs.setModel(this, models[spModel.selectedItemPosition.coerceIn(0, models.size - 1)])
            Prefs.setUnlockMinutes(this, minutes[spMinutes.selectedItemPosition.coerceIn(0, minutes.size - 1)])
            Toast.makeText(this, "저장했습니다", Toast.LENGTH_SHORT).show()
            refresh()
        }

        findViewById<Button>(R.id.btnUnlock).setOnClickListener { requestUnlock() }

        findViewById<Button>(R.id.btnStop).setOnClickListener {
            Gate.stop(this)
            AgentEngine.stop()
            PhoneLinkAccessibilityService.instance?.overlayController()?.addLine("⏹ 정지 — 재개는 생체 해제로만")
            Toast.makeText(this, "정지했습니다. 재개는 생체 해제로만 가능합니다.", Toast.LENGTH_LONG).show()
            refresh()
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

    private fun loadPrefs() {
        binding = true
        etApiKey.setText(Prefs.apiKey(this))
        val modelIdx = models.indexOf(Prefs.model(this))
        spModel.setSelection(if (modelIdx >= 0) modelIdx else 0)
        val minIdx = minutes.indexOf(Prefs.unlockMinutes(this))
        spMinutes.setSelection(if (minIdx >= 0) minIdx else 0)
        swEye.isChecked = Prefs.eyeOn(this)
        swControl.isChecked = Prefs.controlOn(this)
        binding = false
    }

    private fun refresh() {
        val accessOn = PhoneLinkAccessibilityService.instance != null
        val overlayOn = Settings.canDrawOverlays(this)
        val bubbleOn = Prefs.bubbleOn(this)
        btnBubble.text = if (bubbleOn) "버블 끄기" else "버블 띄우기"
        val sb = StringBuilder()
        sb.append(Gate.statusText(this))
        sb.append("\n접근성: ").append(if (accessOn) "켜짐" else "꺼짐 — 설정에서 켜세요")
        sb.append(" · 다른 앱 위 표시: ").append(if (overlayOn) "허용" else "필요")
        sb.append("\n모델: ").append(Prefs.model(this))
        tvStatus.text = sb.toString()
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
                        "해제되었습니다 · $mins 분 동안만",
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
            .setSubtitle("${Prefs.unlockMinutes(this)}분 동안만 화면 보기·조작이 열립니다")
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
