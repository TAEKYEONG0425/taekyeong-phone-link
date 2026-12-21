package com.taekyeong.phonelink

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat

/**
 * 가계부 설정 시트 (v5.0.0) — `Taeri_budget/android/SettingsDialog.kt` 를 이 앱의
 * 색·모양으로 옮긴 것이다.
 *
 * 서버 주소 · BUDGET_TOKEN · 기본 소유자 · 결제 알림 접근 권한 · 서버 연결 확인 ·
 * 테스트 알림 · 전송 대기 재전송 · 최근 감지·전송 기록 10건을 한 화면에서 다룬다.
 */
class BudgetSettingsDialog(
    private val activity: Activity,
    private val onSaved: () -> Unit,
) {
    private val store = BudgetPrefsStore(activity)
    private val dialog = Dialog(activity)
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var urlInput: EditText
    private lateinit var tokenInput: EditText
    private lateinit var ownerSpinner: Spinner
    private lateinit var accessValue: TextView
    private lateinit var queueLabel: TextView
    private lateinit var logView: TextView

    private val refreshLoop = object : Runnable {
        override fun run() {
            refreshState()
            handler.postDelayed(this, 2500)
        }
    }

    fun show() {
        val settings = BudgetSettings.load(store)
        build(settings)
        dialog.setOnDismissListener { handler.removeCallbacks(refreshLoop) }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val metrics = activity.resources.displayMetrics
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, (metrics.heightPixels * 0.9).toInt())
            setGravity(Gravity.BOTTOM)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        refreshState()
        handler.postDelayed(refreshLoop, 2500)
    }

    // ------------------------------------------------------------------ 화면

    private fun build(settings: BudgetSettings) {
        val scroll = ScrollView(activity).apply { isFillViewport = true }
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(20))
            background = ContextCompat.getDrawable(activity, R.drawable.bg_card)
        }
        scroll.addView(
            card,
            ViewGroup.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        scroll.setPadding(dp(10), dp(10), dp(10), dp(10))

        // 제목 + 닫기
        val titleRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(
            TextView(activity).apply {
                text = activity.getString(R.string.budget_settings_title)
                textSize = 18f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(INK)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        titleRow.addView(
            TextView(activity).apply {
                text = "✕"
                textSize = 16f
                setTextColor(FAINT)
                setPadding(dp(10), dp(4), dp(4), dp(4))
                setOnClickListener { dialog.dismiss() }
            },
        )
        card.addView(titleRow)
        card.addView(
            smallText(
                "「태리 가계부」 서버 주소와 결제 알림 자동 수집을 정합니다. 화면 PIN은 가계부 웹 화면에서 한 번만 입력하면 쿠키로 기억되고, BUDGET_TOKEN은 결제 알림 전송·서버 확인에 Bearer 헤더로 쓰입니다.",
                top = dp(6),
            ),
        )

        // 서버 주소
        card.addView(label("서버 주소"))
        urlInput = EditText(activity).apply {
            setText(settings.serverUrl)
            hint = activity.getString(R.string.budget_server_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_NEXT
            textSize = 15f
            setTextColor(INK)
            setHintTextColor(FAINT)
            setBackgroundResource(R.drawable.bg_input)
            setPadding(dp(12), dp(11), dp(12), dp(11))
        }
        card.addView(urlInput, matchWidth(top = dp(6)))
        card.addView(
            smallText(
                "기본값: ${BudgetWeb.DEFAULT_BASE} · 집 안 서버(192.168.x.x:3000)는 http:// 를 붙여 적어도 됩니다.",
                top = dp(5),
            ),
        )

        // 인증 토큰
        card.addView(label("BUDGET_TOKEN (인증 토큰)"))
        tokenInput = EditText(activity).apply {
            setText(settings.token)
            hint = activity.getString(R.string.budget_token_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            isSingleLine = true
            textSize = 15f
            setTextColor(INK)
            setHintTextColor(FAINT)
            setBackgroundResource(R.drawable.bg_input)
            setPadding(dp(12), dp(11), dp(12), dp(11))
        }
        card.addView(tokenInput, matchWidth(top = dp(6)))
        card.addView(
            smallText(
                "서버를 BUDGET_TOKEN으로 잠갔다면 같은 값을 넣으세요. 토큰은 이 폰의 설정에만 저장되고 로그·화면·저장소에는 나가지 않습니다.",
                top = dp(5),
            ),
        )

        // 기본 소유자
        card.addView(label("기본 소유자"))
        ownerSpinner = Spinner(activity).apply {
            adapter = ArrayAdapter(
                activity,
                android.R.layout.simple_spinner_dropdown_item,
                BudgetSettings.ALLOWED_OWNERS,
            )
            setSelection(BudgetSettings.ALLOWED_OWNERS.indexOf(settings.owner).coerceAtLeast(0))
            background = ContextCompat.getDrawable(activity, R.drawable.bg_input)
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        card.addView(ownerSpinner, matchWidth(top = dp(6)))
        card.addView(smallText("알림으로 들어온 내역의 주인입니다. 가계부 웹에서 바꿀 수 있어요.", top = dp(5)))

        card.addView(divider(top = dp(18)))

        // 결제 알림 접근
        val accessRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val accessTexts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        accessTexts.addView(
            TextView(activity).apply {
                text = "결제 알림 접근"
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(INK)
            },
        )
        accessValue = TextView(activity).apply {
            textSize = 12f
            setTextColor(SOFT)
        }
        accessTexts.addView(accessValue)
        accessRow.addView(accessTexts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        accessRow.addView(
            actionButton("권한 설정", R.drawable.bg_pill_soft, INK) {
                BudgetNotificationAccess.openSettings(activity)
            },
        )
        card.addView(accessRow, matchWidth(top = dp(4)))

        // 서버 연결 확인 / 테스트 알림
        val testRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val healthButton = actionButton("서버 연결 확인", R.drawable.bg_pill_soft, INK) {
            checkServer()
        }
        val testButton = actionButton("테스트 알림", R.drawable.bg_pill_soft, INK) {
            sendTestNotification()
        }
        testRow.addView(healthButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        testRow.addView(testButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(6) })
        card.addView(testRow, matchWidth(top = dp(12)))

        // 전송 대기
        val queueRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        queueLabel = TextView(activity).apply {
            textSize = 12.5f
            setTextColor(SOFT)
        }
        queueRow.addView(queueLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        queueRow.addView(
            actionButton("지금 재전송", R.drawable.bg_pill_soft, INK) { flushQueue(withToast = true) },
        )
        card.addView(queueRow, matchWidth(top = dp(10)))

        // 최근 기록
        card.addView(label("최근 기록 (최대 10건)"))
        logView = TextView(activity).apply {
            textSize = 12f
            setTextColor(SOFT)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = ContextCompat.getDrawable(activity, R.drawable.bg_input)
            setTextIsSelectable(true)
        }
        card.addView(logView, matchWidth(top = dp(6)))

        // 저장 / 닫기
        card.addView(
            actionButton("저장", R.drawable.bg_pill_blue, BLUE) { save() },
            matchWidth(top = dp(18), height = dp(48)),
        )
        card.addView(
            actionButton("닫기", R.drawable.bg_pill_soft, INK) { dialog.dismiss() },
            matchWidth(top = dp(8), height = dp(46)),
        )

        dialog.setContentView(scroll)
    }

    private fun refreshState() {
        if (!::accessValue.isInitialized) return
        val granted = BudgetNotificationAccess.isGranted(activity)
        accessValue.text = if (granted) "허용됨 · 결제 알림을 받고 있어요" else "꺼짐 · 위 버튼에서 허용해 주세요"
        accessValue.setTextColor(if (granted) GREEN else RED)

        val pending = BudgetPendingQueue(store).size()
        queueLabel.text = if (pending > 0) "전송 대기 ${pending}건" else "전송 대기 없음"
        queueLabel.setTextColor(if (pending > 0) RED else FAINT)

        logView.text = BudgetIngestLog(store).displayText()
    }

    // ------------------------------------------------------------------ 동작

    private fun currentSettings(): BudgetSettings {
        val owner = BudgetSettings.ALLOWED_OWNERS.getOrElse(ownerSpinner.selectedItemPosition) {
            BudgetSettings.DEFAULT_OWNER
        }
        return BudgetSettings(
            serverUrl = BudgetWeb.normalize(urlInput.text.toString()),
            token = tokenInput.text.toString().trim(),
            owner = owner,
        )
    }

    private fun save() {
        val settings = currentSettings()
        if (settings.serverUrl.isBlank()) {
            urlInput.error = "서버 주소를 넣어 주세요"
            return
        }
        if (!BudgetWeb.isValidUrl(settings.serverUrl)) {
            urlInput.error = "https://budget.168-110-12-217.sslip.io 같은 주소인지 확인해 주세요"
            return
        }
        settings.save(store)
        toast("저장했어요")
        onSaved()
        dialog.dismiss()
    }

    private fun checkServer() {
        val settings = currentSettings()
        if (!BudgetWeb.isValidUrl(settings.serverUrl)) {
            toast("서버 주소를 먼저 확인해 주세요")
            return
        }
        toast("서버를 확인하는 중…")
        Thread {
            val result = BudgetIngestClient().health(settings.healthEndpoint(), settings.token)
            activity.runOnUiThread {
                val message = if (result.ok) {
                    val version = result.preview.trim()
                    "서버 연결 OK" + if (version.isNotBlank()) " · $version" else ""
                } else {
                    "연결 실패: ${result.message}"
                }
                toast(message)
            }
        }.start()
    }

    /**
     * 테스트 알림: 서버에서 파싱만 하고 저장하지 않는다(dryRun).
     * 미리보기를 모르는 옛 서버가 실제로 저장해 버리면 그 내역을 바로 지운다.
     */
    private fun sendTestNotification() {
        val settings = currentSettings()
        if (!BudgetWeb.isValidUrl(settings.serverUrl)) {
            toast("서버 주소를 먼저 확인해 주세요")
            return
        }
        toast("테스트 알림을 보내는 중…")
        Thread {
            val client = BudgetIngestClient()
            val payload = BudgetPayloads.test(settings.owner)
            val result = client.post(settings.ingestEndpoint(), settings.token, payload)
            var message: String
            if (result.ok) {
                val amountText = result.preview.takeIf { it.isNotBlank() } ?: "알림"
                message = if (result.duplicate) {
                    "같은 알림이 이미 저장되어 있어요"
                } else {
                    "테스트 성공: $amountText 로 읽혔어요"
                }
                if (result.code == 201 && result.transactionId.isNotBlank()) {
                    val deleted = client.delete("${settings.baseUrl}/api/transactions/${result.transactionId}", settings.token)
                    message += if (deleted.ok) " (테스트 내역은 지웠습니다)" else " (테스트 내역을 지우지 못했어요 — 가계부에서 삭제해 주세요)"
                }
                BudgetIngestLog(store).add(BudgetIngestLog.STATUS_SENT, "설정 · 테스트 알림", message)
            } else {
                message = "테스트 실패: ${result.message}"
                BudgetIngestLog(store).add(BudgetIngestLog.STATUS_FAILED, "설정 · 테스트 알림", result.message)
            }
            activity.runOnUiThread {
                toast(message)
                refreshState()
            }
        }.start()
    }

    private fun flushQueue(withToast: Boolean) {
        Thread {
            val report = BudgetPipeline.flush(activity.applicationContext)
            activity.runOnUiThread {
                refreshState()
                if (!withToast) return@runOnUiThread
                val message = when {
                    report.sent > 0 -> "${report.sent}건 보냈어요 · 남은 대기 ${report.remaining}건"
                    report.remaining == 0 -> "보낼 알림이 없어요"
                    else -> "보내지 못했어요: ${report.lastError.ifBlank { "서버를 확인해 주세요" }}"
                }
                toast(message)
            }
        }.start()
    }

    // ------------------------------------------------------------------ 작은 도우미

    private fun toast(message: String) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()

    private fun matchWidth(top: Int = 0, height: Int = ViewGroup.LayoutParams.WRAP_CONTENT): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height).apply { topMargin = top }

    private fun label(text: String): TextView = TextView(activity).apply {
        this.text = text
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(SOFT)
        setPadding(0, dp(16), 0, 0)
    }

    private fun smallText(text: String, top: Int = 0): TextView = TextView(activity).apply {
        this.text = text
        textSize = 11.5f
        setTextColor(FAINT)
        setLineSpacing(dp(2).toFloat(), 1f)
        setPadding(0, top, 0, 0)
    }

    private fun divider(top: Int = 0): View = View(activity).apply {
        setBackgroundColor(LINE)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            topMargin = top
        }
    }

    private fun actionButton(
        text: String,
        backgroundRes: Int,
        textColor: Int,
        onClick: () -> Unit,
    ): TextView = TextView(activity).apply {
        this.text = text
        textSize = 13.5f
        gravity = Gravity.CENTER
        setTextColor(textColor)
        setBackgroundResource(backgroundRes)
        setPadding(dp(14), dp(11), dp(14), dp(11))
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    companion object {
        private const val MATCH_PARENT = ViewGroup.LayoutParams.MATCH_PARENT
        private val INK = 0xFF0F172A.toInt()
        private val SOFT = 0xFF475569.toInt()
        private val FAINT = 0xFF64748B.toInt()
        private val LINE = 0xFFE2E8F0.toInt()
        private val GREEN = 0xFF16A34A.toInt()
        private val RED = 0xFFDC2626.toInt()
        private val BLUE = 0xFF2563EB.toInt()
    }
}
