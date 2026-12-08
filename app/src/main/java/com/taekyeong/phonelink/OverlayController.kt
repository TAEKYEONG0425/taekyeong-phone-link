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
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Everything the owner sees floating over other apps:
 *  - the "금콩 보는 중 👀" badge while the screen is being read,
 *  - the minimi bubble (the SD robot) that opens the chat,
 *  - the chat panel itself: mode switch, progress, the room, the command input
 *    and the 🎤 voice button.
 *
 * The bubble is also the quick-lock gesture: drag it to the bottom of the
 * screen and the app locks immediately. Its corner dot says at a glance what
 * the app is doing — green = eye on / unlocking, grey = idle, red = blocked.
 *
 * The panel speaks to one of two places:
 *  - 🤖 제미나이: the phone-controlling AI ([AgentEngine]), as before.
 *  - 🏢 태경비서방: the room, read through [OfficeClient]. A line is posted only
 *    when the owner types it and presses 보내기 — the room's send confirmation
 *    stays inside [OfficeClient]'s memory and no tool call can reach it.
 */
class OverlayController(private val svc: AccessibilityService) {

    private val ctx: Context = svc.applicationContext
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())

    private var badge: TextView? = null
    private var bubble: FrameLayout? = null
    private var bubbleDot: View? = null
    private var panel: LinearLayout? = null
    private var logView: TextView? = null
    private var statusView: TextView? = null
    private var inputView: EditText? = null
    private var scrollRef: ScrollView? = null
    private var scrollParams: LinearLayout.LayoutParams? = null
    private var chipsRow: HorizontalScrollView? = null
    private var geminiChip: TextView? = null
    private var officeChip: TextView? = null
    private var eyeBtn: TextView? = null
    private var micBtn: TextView? = null
    private var alphaLabel: TextView? = null
    private var seek: SeekBar? = null
    private var sendBtn: TextView? = null

    /** AI conversation lines, kept across panel sessions. */
    private val lines = ArrayList<String>()

    /** Room lines as shown in 🏢 mode: message id → rendered bubble. */
    private val officeItems = ArrayList<Pair<Long, String>>()
    private var officeNote: String = ""
    private var roomName: String = ""
    private var mode: String = "gemini"

    private var polling = false
    private var expandedLogDp = 0
    private var collapsed = false

    /**
     * What the assistant is doing right now, shown in the status bar only. The
     * chat is kept for the owner's words and the assistant's answers, so this
     * line is where `화면 보는 중…` or `'체험단' 누르는 중…` appears and expires.
     */
    @Volatile private var progressText: String? = null

    private val progressClear = Runnable {
        progressText = null
        refreshNow()
    }

    /** Views hidden for the instant of a screenshot, with the state to put back. */
    private val captureHidden = LinkedHashMap<View, Int>()

    /** Window flags saved for the instant of a gesture, keyed by view. */
    private val touchHidden = LinkedHashMap<View, Int>()

    private fun dp(v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    private val COLOR_BG = "#F20B1220"
    private val COLOR_CARD = "#FF141F33"
    private val COLOR_TEXT = "#E7EEF8"
    private val COLOR_DIM = "#93A4BF"
    private val COLOR_TEAL = "#2DD4BF"
    private val COLOR_YELLOW = "#FFD54A"
    private val COLOR_DANGER = "#FF6B6B"
    private val COLOR_GREEN = "#3DDC84"
    private val COLOR_GREY = "#8A97AD"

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

    private fun roundRect(fill: String, stroke: Int, strokeColor: String?, radiusDp: Int): GradientDrawable {
        val r = dp(radiusDp).toFloat()
        return GradientDrawable().apply {
            cornerRadii = floatArrayOf(r, r, r, r, r, r, r, r)
            setColor(Color.parseColor(fill))
            if (strokeColor != null) setStroke(stroke, Color.parseColor(strokeColor))
        }
    }

    // ------------------------------------------------------------------ setup

    fun attach() {
        if (!Settings.canDrawOverlays(ctx)) return
        if (Prefs.bubbleOn(ctx)) showBubble(true)
    }

    fun detach() {
        main.post {
            stopPolling()
            VoiceInput.stop()
            removeView(bubble).also { bubble = null }
            removeView(panel).also { panel = null }
            removeView(badge).also { badge = null }
            logView = null
            statusView = null
            inputView = null
            scrollRef = null
            scrollParams = null
            main.removeCallbacks(dotTick)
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

    // -------------------------------------------------------- gesture hiding

    /**
     * Makes our windows not-touchable for the instant of a tap, swipe or drag.
     *
     * The panel floats above the app, so a gesture whose point lands on it is
     * delivered to the panel and never reaches the app underneath — the AI
     * presses and nothing happens. For the length of the gesture the badge, the
     * bubble and the panel are flagged `FLAG_NOT_TOUCHABLE`; touches then fall
     * straight through to whatever is below. Nothing is hidden visually and
     * nothing is removed, so the owner sees no flicker.
     */
    fun hideForTouch() {
        onMainNow {
            touchHidden.clear()
            for (v in listOfNotNull(badge, bubble, panel)) {
                try {
                    val lp = v.layoutParams as? WindowManager.LayoutParams ?: continue
                    touchHidden[v] = lp.flags
                    lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    wm.updateViewLayout(v, lp)
                } catch (e: Throwable) {
                    // the view may be gone; the gesture still goes out
                }
            }
            // A restore that never arrives — an interrupted gesture, a main
            // thread that was busy — must not leave the windows permanently
            // untouchable, so the safety restore is always queued.
            main.removeCallbacks(touchSafety)
            main.postDelayed(touchSafety, 5_000L)
        }
    }

    /** Gives each window its own touchability back, exactly as it was. */
    fun showAfterTouch() {
        onMainNow { restoreTouchNow() }
    }

    private val touchSafety = Runnable { restoreTouchNow() }

    /**
     * Puts the NOT_TOUCHABLE bit of every window back to what it was before
     * [hideForTouch]. Only that bit is touched, so a focus change made in the
     * meantime survives. Runs on the main thread and cannot fail out of itself.
     */
    private fun restoreTouchNow() {
        main.removeCallbacks(touchSafety)
        if (touchHidden.isEmpty()) return
        val saved = LinkedHashMap(touchHidden)
        touchHidden.clear()
        val notTouchable = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        for ((v, flags) in saved) {
            try {
                val lp = v.layoutParams as? WindowManager.LayoutParams ?: continue
                lp.flags = (lp.flags and notTouchable.inv()) or (flags and notTouchable)
                wm.updateViewLayout(v, lp)
            } catch (e: Throwable) {
                // already gone
            }
        }
    }

    // ---------------------------------------------------------- input focus

    /**
     * Hands the keyboard and the input focus back to the app underneath, and
     * then stops the panel from taking them again by itself: the window stays on
     * screen and stays touchable, but is `FLAG_NOT_FOCUSABLE` until the owner
     * taps the box again. Without this the panel keeps the focus after a send,
     * and the app being worked on is reported behind our own window.
     */
    fun releasePanelFocus() {
        onMainNow {
            val f = inputView
            if (f != null) {
                if (f.hasFocus()) f.clearFocus()
                hideKeyboard(f)
            }
            setPanelFocusable(false)
        }
    }

    /** Lets the panel's window take the focus again, so the box can be typed in. */
    fun acquirePanelFocus() {
        onMainNow { setPanelFocusable(true) }
    }

    private fun setPanelFocusable(on: Boolean) {
        val root = panel ?: return
        try {
            val lp = root.layoutParams as? WindowManager.LayoutParams ?: return
            val notFocusable = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            val next = if (on) lp.flags and notFocusable.inv() else lp.flags or notFocusable
            if (next == lp.flags) return
            lp.flags = next
            wm.updateViewLayout(root, lp)
        } catch (e: Throwable) {
            // the panel is closing; nothing to restore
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
                    background = roundRect("#E6111827", dp(1), "#802DD4BF", 14)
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

    /** Which colour the corner dot should be right now. */
    private fun dotColor(): String = when {
        Prefs.stopped(ctx) || FinanceGuard.recentlyBlocked() -> COLOR_DANGER
        Prefs.eyeOn(ctx) && Gate.isUnlocked(ctx) -> COLOR_GREEN
        else -> COLOR_GREY
    }

    private val dotTick = object : Runnable {
        override fun run() {
            updateBubbleDot()
            if (bubble != null) main.postDelayed(this, 2_000L)
        }
    }

    private fun updateBubbleDot() {
        val dot = bubbleDot ?: return
        val color = dotColor()
        dot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(color))
            setStroke(dp(2), Color.parseColor("#CC0B1220"))
        }
        val what = when {
            Prefs.stopped(ctx) -> "차단됨 — 정지 상태"
            FinanceGuard.recentlyBlocked() -> "차단됨 — 금융 가드가 막았습니다"
            Prefs.eyeOn(ctx) && Gate.isUnlocked(ctx) -> "눈 켜짐 · 해제 중"
            else -> "대기 — 눈 꺼짐 또는 잠김"
        }
        bubble?.contentDescription = "금콩 · $what"
    }

    fun showBubble(on: Boolean) {
        main.post {
            if (!on) {
                removeView(bubble)
                bubble = null
                bubbleDot = null
                main.removeCallbacks(dotTick)
                Prefs.setBubbleOn(ctx, false)
                return@post
            }
            if (bubble != null) return@post
            if (!Settings.canDrawOverlays(ctx)) {
                toast("'다른 앱 위에 표시' 권한이 필요합니다.")
                return@post
            }
            Prefs.setBubbleOn(ctx, true)

            val host = FrameLayout(ctx)
            val size = dp(76)
            val img = ImageView(ctx).apply {
                setImageResource(R.drawable.minimi_robot)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = "금콩"
            }
            host.addView(img, FrameLayout.LayoutParams(dp(68), dp(68), Gravity.CENTER))
            val dot = View(ctx)
            host.addView(dot, FrameLayout.LayoutParams(dp(13), dp(13), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(4)
                rightMargin = dp(4)
            })
            bubbleDot = dot

            val lp = WindowManager.LayoutParams(
                size,
                size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP or Gravity.START
            lp.x = dp(2)
            lp.y = dp(240)
            attachBubbleTouch(host, lp)
            try {
                wm.addView(host, lp)
                bubble = host
            } catch (e: Throwable) {
                toast("버블을 띄울 수 없습니다: ${e.message}")
                return@post
            }
            updateBubbleDot()
            main.removeCallbacks(dotTick)
            main.postDelayed(dotTick, 2_000L)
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
                        AgentEngine.stop("버블을 꺼서 자동 잠금")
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

            mode = Prefs.chatMode(ctx)
            officeNote = ""
            expandedLogDp = Prefs.panelLogDp(ctx)

            val root = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(8))
                background = roundRect(COLOR_BG, dp(1), "#662DD4BF", 16)
            }

            val screenH = screenHeight()
            val sideMargin = dp(8)
            val baseLogHeight = (screenH * 0.26f).toInt().coerceIn(dp(110), dp(230))
            val startLogHeight = when {
                expandedLogDp > 0 -> dp(expandedLogDp).coerceIn(dp(54), (screenH * 0.55f).toInt())
                else -> baseLogHeight
            }
            if (expandedLogDp <= 0) expandedLogDp = (startLogHeight / ctx.resources.displayMetrics.density).toInt()

            // ---------------------------------------------------------- header
            val header = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val icon = ImageView(ctx).apply {
                setImageResource(R.drawable.minimi_robot)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
            }
            val title = TextView(ctx).apply {
                text = "금콩"
                setTextColor(Color.parseColor(COLOR_TEAL))
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(dp(6), 0, 0, 0)
            }
            val st = TextView(ctx).apply {
                setTextColor(Color.parseColor(COLOR_DIM))
                textSize = 11f
                setPadding(dp(8), 0, 0, 0)
                maxLines = 1
            }
            statusView = st
            val closeBtn = headerButton("닫기", COLOR_DIM)
            closeBtn.setOnClickListener { closePanel() }

            header.addView(icon, LinearLayout.LayoutParams(dp(24), dp(24)))
            header.addView(title, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            header.addView(st, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            header.addView(closeBtn)
            root.addView(header, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))

            // ---------------------------------------------- mode + eye toggle
            val modeRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(7), 0, 0)
            }
            val gc = modeChip("🤖 제미나이") { setMode("gemini") }
            val oc = modeChip("🏢 태경비서방") { setMode("office") }
            geminiChip = gc
            officeChip = oc
            modeRow.addView(gc, modeChipParams())
            modeRow.addView(oc, modeChipParams())
            val eye = headerButton(if (Prefs.eyeOn(ctx)) "눈 끄기" else "눈 켜기", COLOR_YELLOW)
            eyeBtn = eye
            eye.setOnClickListener { toggleEye() }
            val modeSpacer = View(ctx)
            modeRow.addView(modeSpacer, LinearLayout.LayoutParams(0, dp(1), 1f))
            modeRow.addView(eye)
            root.addView(modeRow, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))

            // ---------------------------------------------------- transparency
            val alphaRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(2), 0, 0)
            }
            val alphaTitle = TextView(ctx).apply {
                text = "투명도"
                setTextColor(Color.parseColor(COLOR_DIM))
                textSize = 10.5f
            }
            val bar = SeekBar(ctx).apply {
                max = 70
                progress = ((Prefs.panelAlpha(ctx) - 0.30f) * 100f).toInt().coerceIn(0, 70)
                progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor(COLOR_TEAL))
                thumbTintList = android.content.res.ColorStateList.valueOf(Color.parseColor(COLOR_TEAL))
            }
            val alphaNow = TextView(ctx).apply {
                setTextColor(Color.parseColor(COLOR_DIM))
                textSize = 10.5f
                setPadding(dp(4), 0, 0, 0)
                text = "${100 - bar.progress}%"
            }
            seek = bar
            alphaLabel = alphaNow
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val a = 1f - progress / 100f
                    root.alpha = a
                    alphaNow.text = "${100 - progress}%"
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}

                override fun onStopTrackingTouch(sb: SeekBar?) {
                    val p = sb?.progress ?: return
                    Prefs.setPanelAlpha(ctx, 1f - p / 100f)
                }
            })
            alphaRow.addView(alphaTitle, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            alphaRow.addView(bar, LinearLayout.LayoutParams(0, dp(30), 1f))
            alphaRow.addView(alphaNow, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            root.addView(alphaRow, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))

            // ------------------------------------------------------------ log
            val log = TextView(ctx).apply {
                setTextColor(Color.parseColor(COLOR_TEXT))
                textSize = 12f
                setLineSpacing(dp(2).toFloat(), 1f)
                setPadding(dp(8), dp(6), dp(8), dp(6))
            }
            logView = log
            val scroll = ScrollView(ctx).apply {
                isFillViewport = false
                addView(log)
                background = roundRect("#66111827", 0, null, 10)
            }
            scrollRef = scroll
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                startLogHeight
            )
            scrollParams = lp
            root.addView(scroll, lp)

            // --------------------------------------------------------- presets
            val chipScroll = HorizontalScrollView(ctx).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, dp(6), 0, 0)
            }
            val chipRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            for ((label, prompt) in presetChips) {
                val chip = TextView(ctx).apply {
                    text = label
                    setTextColor(Color.parseColor(COLOR_YELLOW))
                    textSize = 11.5f
                    maxLines = 1
                    setPadding(dp(9), dp(5), dp(9), dp(5))
                    background = roundRect("#1AFFD54A", dp(1), "#66FFD54A", 11)
                    isClickable = true
                    isLongClickable = true
                    setOnClickListener {
                        AgentEngine.ownerTyping = false
                        inputView?.setText("")
                        addLine("🗣 " + prompt.take(26) + "…")
                        AgentEngine.submit(prompt)
                    }
                    setOnLongClickListener {
                        inputView?.setText(prompt)
                        inputView?.setSelection(prompt.length)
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
            chipsRow = chipScroll
            root.addView(chipScroll, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))

            // ----------------------------------------------------------- input
            val inputRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(7), 0, 0)
            }
            val input = EditText(ctx).apply {
                hint = "금콩에게 시킬 일"
                setHintTextColor(Color.parseColor("#667F93B3"))
                setTextColor(Color.parseColor(COLOR_TEXT))
                textSize = 13f
                minHeight = dp(40)
                maxLines = 3
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = roundRect(COLOR_CARD, 0, null, 12)
                setOnFocusChangeListener { _, hasFocus ->
                    AgentEngine.ownerTyping = hasFocus
                }
                // The panel gives up its focus after every send; a touch on the
                // box takes it back before the caret is placed.
                setOnTouchListener { _, event ->
                    if (event.action == MotionEvent.ACTION_DOWN) acquirePanelFocus()
                    false
                }
            }
            inputView = input

            val mic = headerButton("🎤", COLOR_TEAL)
            micBtn = mic
            mic.setOnClickListener { startVoice() }

            val send = headerButton("보내기", COLOR_TEAL)
            send.setTextColor(Color.parseColor("#0B1220"))
            sendBtn = send
            send.setOnClickListener { sendCurrent() }

            inputRow.addView(mic, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            inputRow.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
                marginEnd = dp(6)
            })
            inputRow.addView(send, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            root.addView(inputRow, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))

            // ---------------------------------------------------- resize handle
            val handleRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
            }
            val handle = TextView(ctx).apply {
                text = "⤡ 크기"
                setTextColor(Color.parseColor(COLOR_DIM))
                textSize = 10.5f
                setPadding(dp(8), dp(4), dp(6), dp(2))
                isClickable = true
            }
            attachResizeTouch(handle, scroll, screenH)
            handleRow.addView(handle)
            root.addView(handleRow, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))

            val wlp = WindowManager.LayoutParams(
                (screenWidth() - sideMargin * 2).coerceAtLeast(dp(260)),
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            wlp.gravity = Gravity.TOP or Gravity.START
            wlp.x = sideMargin
            wlp.y = statusBarHeight() + dp(6)
            wlp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED

            root.alpha = Prefs.panelAlpha(ctx)
            try {
                wm.addView(root, wlp)
                panel = root
            } catch (e: Throwable) {
                toast("채팅창을 띄울 수 없습니다: ${e.message}")
                return@post
            }

            // The panel covers the bubble's spot while it is open.
            removeView(bubble)
            bubble = null
            bubbleDot = null
            main.removeCallbacks(dotTick)

            // If the system reports the keyboard, squeeze the log so the input
            // row and 보내기 stay above it on tall screens (Fold7 unfolded) too.
            root.setOnApplyWindowInsetsListener { _, insets ->
                try {
                    val imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom
                    val params = scrollParams
                    if (params != null) {
                        val full = if (expandedLogDp > 0) dp(expandedLogDp) else baseLogHeight
                        val wanted = if (imeBottom > 0) {
                            val visibleAboveKeyboard = screenH - imeBottom
                            val chrome = dp(268) // header + mode + slider + chips + input + handle
                            (visibleAboveKeyboard - wlp.y - chrome)
                                .coerceAtLeast(dp(48))
                                .coerceAtMost(full)
                        } else {
                            full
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

            applyMode()
            renderLog()
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            refreshStatus()
        }
    }

    private fun modeChip(label: String, onTap: () -> Unit): TextView =
        TextView(ctx).apply {
            text = label
            textSize = 11.5f
            maxLines = 1
            setPadding(dp(9), dp(5), dp(9), dp(5))
            isClickable = true
            setOnClickListener { onTap() }
        }

    private fun modeChipParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = dp(6) }

    private fun styleModeChips() {
        val on = mode == "office"
        geminiChip?.apply {
            if (on) {
                setTextColor(Color.parseColor(COLOR_DIM))
                background = roundRect(COLOR_CARD, 0, null, 11)
            } else {
                setTextColor(Color.parseColor(COLOR_TEAL))
                background = roundRect("#1A2DD4BF", dp(1), "#662DD4BF", 11)
            }
        }
        officeChip?.apply {
            if (on) {
                setTextColor(Color.parseColor(COLOR_TEAL))
                background = roundRect("#1A2DD4BF", dp(1), "#662DD4BF", 11)
            } else {
                setTextColor(Color.parseColor(COLOR_DIM))
                background = roundRect(COLOR_CARD, 0, null, 11)
            }
        }
    }

    /** Everything that follows from the current mode, applied to the open panel. */
    private fun applyMode() {
        main.post {
            styleModeChips()
            inputView?.hint =
                if (mode == "office") "태경비서방에 보낼 글 (보내기를 눌러야 전송)" else "금콩에게 시킬 일"
            chipsRow?.visibility = if (mode == "office") View.GONE else View.VISIBLE
            micBtn?.text = if (VoiceInput.listening) "●" else "🎤"
            if (mode == "office") {
                officeNote = ""
                refreshOffice()
                startPolling()
            } else {
                stopPolling()
            }
            refreshStatus()
        }
    }

    private fun setMode(next: String) {
        if (mode == next) return
        mode = next
        Prefs.setChatMode(ctx, next)
        applyMode()
        renderLog()
    }

    private fun toggleEye() {
        if (Prefs.eyeOn(ctx)) {
            Prefs.setEyeOn(ctx, false)
            Prefs.setControlOn(ctx, false)
            toast("눈(보기)을 껐습니다")
        } else {
            if (!Gate.isUnlocked(ctx)) {
                toast("먼저 생체 해제가 필요합니다 · 앱의 '생체 해제'를 눌러 주세요")
                refreshStatus()
                return
            }
            Prefs.setEyeOn(ctx, true)
            toast("눈(보기)을 켰습니다")
        }
        refreshStatus()
    }

    // ------------------------------------------------------------- voice

    private fun startVoice() {
        val field = inputView ?: return
        AgentEngine.ownerTyping = false
        micBtn?.text = "●"
        micBtn?.setTextColor(Color.parseColor(COLOR_DANGER))
        VoiceInput.listen(
            ctx,
            onText = { text ->
                main.post {
                    micBtn?.text = "🎤"
                    micBtn?.setTextColor(Color.parseColor(COLOR_TEAL))
                    field.setText(text)
                    field.setSelection(text.length)
                    acquirePanelFocus()
                    field.requestFocus()
                    toast(if (mode == "office") "음성 인식 완료 · 보내기를 누르면 방에 전송" else "음성 인식 완료 · 보내기를 누르면 시작")
                }
            },
            onError = { msg ->
                main.post {
                    micBtn?.text = "🎤"
                    micBtn?.setTextColor(Color.parseColor(COLOR_TEAL))
                    toast(msg)
                    if (mode == "gemini") addLine("🎤 $msg")
                }
            }
        )
    }

    // ------------------------------------------------------------- sending

    private fun sendCurrent() {
        val field = inputView ?: return
        val text = field.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            toast("보낼 내용을 적어 주세요")
            return
        }
        if (mode == "office") {
            officeSend(field, text)
        } else {
            field.setText("")
            AgentEngine.ownerTyping = false
            addLine("🗣 $text")
            AgentEngine.submit(text)
            // The keyboard goes down and the focus goes back to the app being
            // worked on while the AI works, so the progress lines are visible
            // and the panel never stands in front as the focused window.
            releasePanelFocus()
        }
    }

    private fun hideKeyboard(field: View) {
        try {
            val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(field.windowToken, 0)
        } catch (e: Throwable) {
            // keyboard already gone
        }
    }

    /**
     * The owner's own press, and the only path to the room. The text is posted
     * with the confirmation [OfficeClient] kept from the last read; nothing the
     * model can call reaches this.
     */
    private fun officeSend(field: EditText, text: String) {
        if (AgentEngine.isRunning()) {
            toast("AI가 일하는 중입니다. 끝난 뒤에 보내 주세요")
            return
        }
        field.setText("")
        releasePanelFocus()
        officeNote = "⏳ 방에 보내는 중…"
        renderLog()
        Thread {
            val sent = OfficeClient.send(ctx, text)
            main.post {
                officeNote = if (sent.ok) {
                    "✅ 방에 보냈습니다" + if (sent.id > 0) " (#${sent.id})" else ""
                } else {
                    // Nothing was posted, so the owner's words go back into the
                    // box instead of being lost.
                    field.setText(text)
                    field.setSelection(text.length)
                    "⚠️ " + (sent.error ?: "보내지 못했습니다")
                }
                refreshOffice()
            }
        }.start()
    }

    // -------------------------------------------------------------- office

    private fun formatOfficeLine(line: OfficeClient.ChatLine): String {
        val head = if (line.mine) "🗣 나(태경) · ${line.time}" else "💬 ${line.sender} · ${line.time}"
        return head + "\n" + line.text
    }

    private fun refreshOffice() {
        if (mode != "office") return
        if (polling) return
        polling = true
        Thread {
            val result = OfficeClient.chat(ctx, 30)
            main.post {
                polling = false
                if (mode != "office") return@post
                if (!result.ok) {
                    officeNote = "⚠️ " + result.short
                    renderLog()
                    return@post
                }
                if (result.room.isNotEmpty()) roomName = result.room
                var added = 0
                for (line in result.lines) {
                    if (officeItems.any { it.first == line.id }) continue
                    officeItems.add(line.id to formatOfficeLine(line))
                    added++
                }
                while (officeItems.size > 80) officeItems.removeAt(0)
                if (added > 0) {
                    renderLog()
                    scrollRef?.post { scrollRef?.fullScroll(View.FOCUS_DOWN) }
                } else {
                    renderLog()
                }
                refreshStatus()
            }
        }.start()
    }

    private val officePoll = object : Runnable {
        override fun run() {
            if (panel == null || mode != "office") return
            refreshOffice()
            main.postDelayed(this, 20_000L)
        }
    }

    private fun startPolling() {
        main.removeCallbacks(officePoll)
        main.postDelayed(officePoll, 20_000L)
    }

    private fun stopPolling() {
        main.removeCallbacks(officePoll)
    }

    // -------------------------------------------------------------- resize

    private fun attachResizeTouch(handle: TextView, scroll: ScrollView, screenH: Int) {
        var downY = 0f
        var startH = 0
        var moved = false
        handle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downY = event.rawY
                    startH = scrollParams?.height ?: scroll.height
                    moved = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dy = event.rawY - downY
                    if (Math.abs(dy) > dp(4)) moved = true
                    val params = scrollParams ?: return@setOnTouchListener true
                    val wanted = (startH + dy).toInt()
                        .coerceIn(dp(48), (screenH * 0.62f).toInt())
                    params.height = wanted
                    scroll.layoutParams = params
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        val h = scrollParams?.height ?: startH
                        collapsed = h <= dp(56)
                        if (!collapsed) expandedLogDp = (h / ctx.resources.displayMetrics.density).toInt()
                        Prefs.setPanelLogDp(ctx, expandedLogDp)
                    } else {
                        // A tap collapses to one line, another tap opens it back.
                        val params = scrollParams
                        if (params != null) {
                            collapsed = !collapsed
                            val h = if (collapsed) dp(48)
                            else dp(if (expandedLogDp > 0) expandedLogDp else 150)
                                .coerceAtMost((screenH * 0.55f).toInt())
                            params.height = h
                            scroll.layoutParams = params
                            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
                        }
                    }
                    true
                }

                else -> false
            }
        }
    }

    // -------------------------------------------------------------- render

    private fun renderLog() {
        val tv = logView ?: return
        if (mode == "office") {
            val b = StringBuilder()
            val room = roomName.ifEmpty { "태경비서방" }
            b.append("🏢 ").append(room)
            if (officeItems.isNotEmpty()) b.append(" · 글 ").append(officeItems.size).append("건")
            b.append("\n\n")
            if (officeItems.isEmpty()) {
                b.append("아직 불러온 글이 없습니다.\n")
            } else {
                for ((_, text) in officeItems) b.append(text).append("\n\n")
            }
            if (officeNote.isNotEmpty()) b.append(officeNote).append('\n')
            tv.text = b.toString().trimEnd()
        } else {
            tv.text = if (lines.isEmpty()) "버블을 눌러 열었습니다. 시킬 일을 말하거나 🎤로 말해 주세요." else lines.joinToString("\n")
        }
    }

    private fun scrollToBottom() {
        scrollRef?.post { scrollRef?.fullScroll(View.FOCUS_DOWN) }
    }

    fun closePanel() {
        main.post {
            AgentEngine.ownerTyping = false
            VoiceInput.stop()
            stopPolling()
            val field = inputView
            removeView(panel)
            panel = null
            logView = null
            statusView = null
            inputView = null
            scrollRef = null
            scrollParams = null
            chipsRow = null
            geminiChip = null
            officeChip = null
            eyeBtn = null
            micBtn = null
            alphaLabel = null
            seek = null
            sendBtn = null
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
            background = roundRect(COLOR_CARD, 0, null, 10)
            isClickable = true
        }
        return tv
    }

    // ------------------------------------------------------------------- text

    fun addLine(text: String) {
        main.post {
            if (lines.size > 80) lines.removeAt(0)
            lines.add(text)
            if (mode == "gemini") {
                renderLog()
                scrollToBottom()
            }
            refreshStatus()
        }
    }

    fun refreshStatus() {
        main.post { refreshNow() }
    }

    /** The status bar's one line: what it is doing, else the connection state. */
    private fun refreshNow() {
        val st = statusView
        if (st != null) {
            st.text = if (mode == "office") {
                when {
                    officeNote.startsWith("⏳") -> "방에 보내는 중…"
                    roomName.isNotEmpty() -> "$roomName · 20초마다 확인"
                    Prefs.officeKey(ctx).isEmpty() -> "방 열쇠 없음 — 앱 설정 4번"
                    else -> "방 연결 중…"
                }
            } else {
                progressText ?: shortStatus()
            }
        }
        eyeBtn?.text = if (Prefs.eyeOn(ctx)) "눈 끄기" else "눈 켜기"
        updateBubbleDot()
    }

    /**
     * Shows one short line of what is being done, e.g. "화면 보는 중…". It
     * clears itself so a finished step does not leave a stale label behind.
     */
    fun progress(text: String) {
        main.post {
            progressText = text
            main.removeCallbacks(progressClear)
            main.postDelayed(progressClear, 6_000L)
            refreshNow()
        }
    }

    /** The run ended: let the connection state come back in a moment. */
    fun progressDone() {
        main.post {
            main.removeCallbacks(progressClear)
            main.postDelayed(progressClear, 900L)
        }
    }

    private fun shortStatus(): String = when {
        Prefs.stopped(ctx) -> "차단됨 — 정지"
        !Prefs.eyeOn(ctx) -> "눈 꺼짐"
        !Gate.isUnlocked(ctx) -> "잠김 — 생체 해제"
        Gate.isUnlimited(ctx) -> "연결됨 · 계속 유지"
        else -> {
            val sec = Gate.remainMs(ctx) / 1000
            "연결됨 · " + String.format(java.util.Locale.KOREA, "%d:%02d 남음", sec / 60, sec % 60)
        }
    }
}
