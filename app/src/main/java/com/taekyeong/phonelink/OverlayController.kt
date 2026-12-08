package com.taekyeong.phonelink

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Everything the owner sees floating over other apps:
 *  - the "금콩 보는 중 👀" badge while the screen is being read,
 *  - the yellow bubble that opens the mini chat,
 *  - the mini chat panel itself (progress + command input).
 *
 * The bubble is also the quick-lock gesture: drag it to the bottom of the
 * screen and the app locks immediately.
 */
class OverlayController(private val svc: AccessibilityService) {

    private val ctx: Context = svc.applicationContext
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())

    private var badge: TextView? = null
    private var bubble: View? = null
    private var panel: View? = null
    private var logView: TextView? = null
    private var statusView: TextView? = null
    private var inputView: EditText? = null
    private val lines = ArrayList<String>()

    /** Views hidden for the instant of a screenshot, with the state to put back. */
    private val captureHidden = LinkedHashMap<View, Int>()

    private fun dp(v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    /**
     * The owner's everyday work, one press away. Each chip sends its sentence
     * straight to the AI; a long press only fills the input box so it can be
     * edited before sending.
     */
    private val presetChips: List<Pair<String, String>> = listOf(
        "📋 방 목록 신청" to
            "먼저 fetch_office_messages로 태경비서방의 최근 미신청 목록을 읽어와. 거기 적힌 상품들(카카오 선물하기 또는 무신사)을 확인해서, 지금 열린 앱에서 그 목록에 있는 미신청 상품들만 골라 차례대로 신청해 줘. 유료 결제는 멈춰.",
        "🎁 카톡 체험단" to
            "지금 화면에서 아직 신청 안 한 체험단 상품 하나 눌러서 들어가. 옵션 첫 번째 거 고르고 기본 배송지로 신청 완료까지 진행해. 0원이 아니면 멈춰. 끝나면 다음 상품도 이어서 해.",
        "👕 무신사 체험단" to
            "지금 화면에서 신청 가능한 무신사 체험단 상품 눌러서 옵션(상의 110/2XL 또는 가장 큰 사이즈, 하의 34/XL, 신발 285/280, 화장품 21호, 기타 첫 옵션) 고르고 기본 배송지로 신청 완료해. 끝나면 다음 상품 이어서 해.",
        "✅ 이 상품 신청" to
            "지금 보이는 상품 화면에서 신청하기 누르고 옵션 선택 후 기본 배송지로 신청 완료해. 돈 나가는 결제면 멈춰."
    )

    private fun screenWidth(): Int = ctx.resources.displayMetrics.widthPixels

    private fun screenHeight(): Int = ctx.resources.displayMetrics.heightPixels

    /** Real status-bar height, so the top-anchored panel never sits under it. */
    private fun statusBarHeight(): Int {
        val id = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        val h = if (id > 0) ctx.resources.getDimensionPixelSize(id) else 0
        return if (h > 0) h else dp(24)
    }

    private fun toast(msg: String) {
        main.post { Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show() }
    }

    // ------------------------------------------------------------------ setup

    fun attach() {
        if (!Settings.canDrawOverlays(ctx)) return
        if (Prefs.bubbleOn(ctx)) showBubble(true)
    }

    fun detach() {
        main.post {
            removeView(bubble).also { bubble = null }
            removeView(panel).also { panel = null }
            removeView(badge).also { badge = null }
            logView = null
            statusView = null
            inputView = null
        }
    }

    private fun removeView(v: View?) {
        if (v == null) return
        try {
            wm.removeViewImmediate(v)
        } catch (e: Throwable) {
            // already detached
        }
    }

    // ------------------------------------------------------- capture hiding

    /** Runs [block] on the main thread and does not return until it has run. */
    private fun onMainNow(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
            return
        }
        val latch = CountDownLatch(1)
        main.post {
            try {
                block()
            } finally {
                latch.countDown()
            }
        }
        try {
            latch.await(1500, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    /**
     * Takes the badge, the bubble and the chat panel out of the picture just
     * before the screen is captured, so the AI reads the app underneath and not
     * our own window. Each view's own visibility is remembered.
     */
    fun hideForCapture() {
        onMainNow {
            captureHidden.clear()
            for (v in listOfNotNull(badge, bubble, panel)) {
                captureHidden[v] = v.visibility
                v.visibility = View.INVISIBLE
            }
        }
    }

    /** Puts every hidden view back the way the owner left it. */
    fun showAfterCapture() {
        if (captureHidden.isEmpty()) return
        onMainNow {
            for ((v, vis) in captureHidden) v.visibility = vis
            captureHidden.clear()
        }
    }

    // ------------------------------------------------------------------ badge

    fun showBadge(on: Boolean) {
        main.post {
            if (on) {
                if (badge != null) return@post
                if (!Settings.canDrawOverlays(ctx)) return@post
                val tv = TextView(ctx).apply {
                    text = "금콩 보는 중 👀"
                    setTextColor(Color.WHITE)
                    textSize = 11.5f
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(5), dp(12), dp(5))
                    background = GradientDrawable().apply {
                        cornerRadii = floatArrayOf(
                            dp(14).toFloat(), dp(14).toFloat(),
                            dp(14).toFloat(), dp(14).toFloat(),
                            dp(14).toFloat(), dp(14).toFloat(),
                            dp(14).toFloat(), dp(14).toFloat()
                        )
                        setColor(Color.parseColor("#E6111827"))
                        setStroke(dp(1), Color.parseColor("#802DD4BF"))
                    }
                }
                val lp = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                )
                lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                lp.y = dp(6)
                try {
                    wm.addView(tv, lp)
                    badge = tv
                } catch (e: Throwable) {
                    // ignore: badge is a courtesy, not a requirement
                }
            } else {
                removeView(badge)
                badge = null
            }
        }
    }

    fun flashBadge() {
        showBadge(true)
        main.postDelayed({ showBadge(false) }, 1400L)
    }

    // ----------------------------------------------------------------- bubble

    fun showBubble(on: Boolean) {
        main.post {
            if (!on) {
                removeView(bubble)
                bubble = null
                Prefs.setBubbleOn(ctx, false)
                return@post
            }
            if (bubble != null) return@post
            if (!Settings.canDrawOverlays(ctx)) {
                toast("'다른 앱 위에 표시' 권한이 필요합니다.")
                return@post
            }
            Prefs.setBubbleOn(ctx, true)
            val size = dp(52)
            val v = TextView(ctx).apply {
                text = "🙈"
                textSize = 20f
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#F2FFD54A"))
                    setStroke(dp(2), Color.parseColor("#B3111827"))
                }
            }
            val lp = WindowManager.LayoutParams(
                size,
                size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP or Gravity.START
            lp.x = dp(6)
            lp.y = dp(260)
            attachBubbleTouch(v, lp)
            try {
                wm.addView(v, lp)
                bubble = v
            } catch (e: Throwable) {
                toast("버블을 띄울 수 없습니다: ${e.message}")
            }
        }
    }

    private fun attachBubbleTouch(v: View, lp: WindowManager.LayoutParams) {
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false

        v.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    moved = false
                    v.alpha = 1f
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) moved = true
                    lp.x = startX + dx.toInt()
                    lp.y = startY + dy.toInt()
                    v.alpha = 0.8f
                    try {
                        wm.updateViewLayout(v, lp)
                    } catch (e: Throwable) {
                        // view may be gone
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    v.alpha = 1f
                    val screenH = ctx.resources.displayMetrics.heightPixels
                    if (lp.y > screenH - dp(180)) {
                        // Dragging the bubble off the bottom = hang up and lock.
                        Gate.stop(ctx)
                        Gate.lock(ctx)
                        AgentEngine.stop()
                        showBubble(false)
                        closePanel()
                        toast("버블을 껐습니다 · 잠금")
                    } else if (!moved) {
                        openPanel()
                    }
                    true
                }

                else -> false
            }
        }
    }

    // ------------------------------------------------------------------ panel

    fun openPanel() {
        main.post {
            if (panel != null) {
                refreshStatus()
                return@post
            }
            if (!Settings.canDrawOverlays(ctx)) {
                toast("'다른 앱 위에 표시' 권한이 필요합니다.")
                return@post
            }

            val root = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable().apply {
                    cornerRadii = floatArrayOf(
                        dp(16).toFloat(), dp(16).toFloat(),
                        dp(16).toFloat(), dp(16).toFloat(),
                        dp(16).toFloat(), dp(16).toFloat(),
                        dp(16).toFloat(), dp(16).toFloat()
                    )
                    setColor(Color.parseColor("#F20B1220"))
                    setStroke(dp(1), Color.parseColor("#662DD4BF"))
                }
            }

            // The panel hangs from the top, so the keyboard rises underneath it
            // instead of over the input row.
            val screenH = screenHeight()
            val sideMargin = dp(8)
            val baseLogHeight = (screenH * 0.26f).toInt().coerceIn(dp(110), dp(230))
            var logParams: LinearLayout.LayoutParams? = null

            val header = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val title = TextView(ctx).apply {
                text = "금콩"
                setTextColor(Color.parseColor("#2DD4BF"))
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            val st = TextView(ctx).apply {
                setTextColor(Color.parseColor("#93A4BF"))
                textSize = 11f
                setPadding(dp(8), 0, 0, 0)
                maxLines = 1
            }
            statusView = st

            val spacer = View(ctx)
            val stopBtn = headerButton("정지", "#FF6B6B")
            stopBtn.setOnClickListener {
                Gate.stop(ctx)
                AgentEngine.stop()
                refreshStatus()
                addLine("⏹ 정지 — 재개는 생체 해제로만 가능합니다")
            }
            val closeBtn = headerButton("닫기", "#93A4BF")
            closeBtn.setOnClickListener { closePanel() }

            header.addView(title, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            header.addView(st, LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ))
            header.addView(stopBtn)
            header.addView(closeBtn)
            root.addView(header, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            root.addView(spacer, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(6)
            ))

            val log = TextView(ctx).apply {
                setTextColor(Color.parseColor("#E7EEF8"))
                textSize = 12f
                setLineSpacing(dp(2).toFloat(), 1f)
                setPadding(dp(2), dp(2), dp(2), dp(2))
            }
            logView = log
            val scroll = ScrollView(ctx).apply {
                isFillViewport = false
                addView(log)
                background = GradientDrawable().apply {
                    cornerRadii = floatArrayOf(
                        dp(10).toFloat(), dp(10).toFloat(),
                        dp(10).toFloat(), dp(10).toFloat(),
                        dp(10).toFloat(), dp(10).toFloat(),
                        dp(10).toFloat(), dp(10).toFloat()
                    )
                    setColor(Color.parseColor("#66111827"))
                }
                setPadding(dp(8), dp(6), dp(8), dp(6))
            }
            root.addView(scroll, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                baseLogHeight
            ).also { logParams = it })

            val inputRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, 0)
            }
            val input = EditText(ctx).apply {
                hint = "금콩에게 시킬 일"
                setHintTextColor(Color.parseColor("#667F93B3"))
                setTextColor(Color.parseColor("#E7EEF8"))
                textSize = 13f
                minHeight = dp(40)
                maxLines = 3
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = GradientDrawable().apply {
                    cornerRadii = floatArrayOf(
                        dp(12).toFloat(), dp(12).toFloat(),
                        dp(12).toFloat(), dp(12).toFloat(),
                        dp(12).toFloat(), dp(12).toFloat(),
                        dp(12).toFloat(), dp(12).toFloat()
                    )
                    setColor(Color.parseColor("#FF141F33"))
                }
                setOnFocusChangeListener { _, hasFocus ->
                    AgentEngine.ownerTyping = hasFocus
                }
            }
            inputView = input

            // One-press presets, on their own scrollable row above the input.
            val chipScroll = HorizontalScrollView(ctx).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, dp(7), 0, 0)
            }
            val chipRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            for ((label, prompt) in presetChips) {
                val chip = TextView(ctx).apply {
                    text = label
                    setTextColor(Color.parseColor("#FFD54A"))
                    textSize = 11.5f
                    maxLines = 1
                    setPadding(dp(9), dp(5), dp(9), dp(5))
                    background = GradientDrawable().apply {
                        cornerRadii = floatArrayOf(
                            dp(11).toFloat(), dp(11).toFloat(),
                            dp(11).toFloat(), dp(11).toFloat(),
                            dp(11).toFloat(), dp(11).toFloat(),
                            dp(11).toFloat(), dp(11).toFloat()
                        )
                        setColor(Color.parseColor("#1AFFD54A"))
                        setStroke(dp(1), Color.parseColor("#66FFD54A"))
                    }
                    isClickable = true
                    isLongClickable = true
                    setOnClickListener {
                        AgentEngine.ownerTyping = false
                        input.setText("")
                        addLine("🗣 " + prompt.take(26) + "…")
                        AgentEngine.submit(prompt)
                    }
                    setOnLongClickListener {
                        input.setText(prompt)
                        input.setSelection(prompt.length)
                        toast("입력칸에 넣었습니다 · 보내기를 누르면 시작")
                        true
                    }
                }
                val chipParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                chipParams.rightMargin = dp(6)
                chipRow.addView(chip, chipParams)
            }
            chipScroll.addView(chipRow)
            root.addView(chipScroll, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))

            val send = headerButton("보내기", "#2DD4BF")
            send.setTextColor(Color.parseColor("#0B1220"))
            send.setOnClickListener {
                val text = input.text?.toString()?.trim().orEmpty()
                if (text.isEmpty()) {
                    toast("시킬 일을 적어 주세요")
                    return@setOnClickListener
                }
                input.setText("")
                AgentEngine.ownerTyping = false
                addLine("🗣 $text")
                AgentEngine.submit(text)
            }

            inputRow.addView(input, LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ))
            inputRow.addView(send, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            root.addView(inputRow, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))

            val lp = WindowManager.LayoutParams(
                (screenWidth() - sideMargin * 2).coerceAtLeast(dp(260)),
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP or Gravity.START
            lp.x = sideMargin
            lp.y = statusBarHeight() + dp(6)
            lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
            try {
                wm.addView(root, lp)
                panel = root
            } catch (e: Throwable) {
                toast("채팅창을 띄울 수 없습니다: ${e.message}")
                return@post
            }

            // The panel covers the bubble's spot while it is open.
            removeView(bubble)
            bubble = null

            // If the system reports the keyboard, squeeze the log so the input
            // row and 보내기 stay above it on tall screens (Fold7 unfolded) too.
            root.setOnApplyWindowInsetsListener { _, insets ->
                try {
                    val imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom
                    val params = logParams
                    if (params != null) {
                        val wanted = if (imeBottom > 0) {
                            val visibleAboveKeyboard = screenH - imeBottom
                            val chrome = dp(196) // header + chips + input row + paddings
                            (visibleAboveKeyboard - lp.y - chrome)
                                .coerceAtLeast(dp(54))
                                .coerceAtMost(baseLogHeight)
                        } else {
                            baseLogHeight
                        }
                        if (params.height != wanted) {
                            params.height = wanted
                            scroll.layoutParams = params
                            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
                        }
                    }
                } catch (e: Throwable) {
                    // insets are a refinement; the fixed layout already clears the keyboard
                }
                insets
            }
            root.requestApplyInsets()

            input.setOnFocusChangeListener { _, hasFocus ->
                AgentEngine.ownerTyping = hasFocus
                if (hasFocus) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            }

            for (l in lines) log.append(l + "\n")
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            refreshStatus()
        }
    }

    fun closePanel() {
        main.post {
            AgentEngine.ownerTyping = false
            val field = inputView
            removeView(panel)
            panel = null
            logView = null
            statusView = null
            inputView = null
            try {
                if (field != null) {
                    val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                    imm.hideSoftInputFromWindow(field.windowToken, 0)
                }
            } catch (e: Throwable) {
                // keyboard already gone
            }
            if (Prefs.bubbleOn(ctx) && bubble == null) showBubble(true)
        }
    }

    fun isPanelOpen(): Boolean = panel != null

    private fun headerButton(label: String, colorHex: String): TextView {
        val tv = TextView(ctx).apply {
            text = label
            setTextColor(Color.parseColor(colorHex))
            textSize = 12f
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                cornerRadii = floatArrayOf(
                    dp(10).toFloat(), dp(10).toFloat(),
                    dp(10).toFloat(), dp(10).toFloat(),
                    dp(10).toFloat(), dp(10).toFloat(),
                    dp(10).toFloat(), dp(10).toFloat()
                )
                setColor(Color.parseColor("#FF141F33"))
            }
            isClickable = true
        }
        return tv
    }

    // ------------------------------------------------------------------- text

    fun addLine(text: String) {
        main.post {
            if (lines.size > 80) lines.removeAt(0)
            lines.add(text)
            logView?.append(text + "\n")
            if (logView != null) {
                (logView?.parent as? ScrollView)?.post {
                    (logView?.parent as? ScrollView)?.fullScroll(View.FOCUS_DOWN)
                }
            }
            refreshStatus()
        }
    }

    fun refreshStatus() {
        main.post {
            val st = Gate.statusText(ctx)
            statusView?.text = st
        }
    }
}
