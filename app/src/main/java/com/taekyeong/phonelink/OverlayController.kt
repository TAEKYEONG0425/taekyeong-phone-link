package com.taekyeong.phonelink

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Everything the owner sees floating over other apps, in the v4.0.0 look
 * (후보 A · 모던 클린 미니멀):
 *
 *  - 루미(Lumi Orb): a transparent WebView drawn with WebGL2 — a glass marble
 *    with an aurora core, two light rings and glowing eyes. It bobs when idle,
 *    wanders to empty parts of the screen, spins up while the AI works, and
 *    dims to a slow breath when the owner pauses.
 *  - a white pet note above it when a new room post, a finished errand, an
 *    error or a stop needs saying while the chat is closed.
 *  - the chat panel: 🤖 AI | 🏢 비서실 segmented switch, ⏸ 일시정지, ×, and
 *    clean message bubbles. No command chips.
 *
 * The panel talks to one of two places:
 *  - 🤖 AI: [AgentEngine], the phone-controlling assistant.
 *  - 🏢 비서실: the room, read through [OfficeClient]. A line is posted only
 *    when the owner types it and presses 보내기.
 */
class OverlayController(private val svc: AccessibilityService) {

    /**
     * The service itself, not `svc.applicationContext`.
     *
     * A window and a WebView belong to the context that owns them: an
     * application context carries no window token and no service theme, and on
     * some devices and OS versions `addView` with one answers
     * `BadTokenException` or fails to build the WebView at all — which kills
     * the whole process, chat panel included, a second after the accessibility
     * service reconnects. Using [svc] is what the platform documents for a
     * service's own overlay windows, and it is what every window below uses.
     */
    private val ctx: Context = svc
    private val wm: WindowManager =
        svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())
    private val random = Random()

    // ------------------------------------------------------------------ views

    private var badge: TextView? = null

    private var bubble: FrameLayout? = null
    private var petWeb: WebView? = null
    private var petParams: WindowManager.LayoutParams? = null

    // ---------------------------------------------------- 펫 제스처 (v4.2.0)

    /** 톡·꾹·끌기를 가르는 상태 기계 ([PetDrag], 순수 Kotlin · 테스트 대상). */
    private val petDrag = PetDrag(
        longPressMs = ViewConfiguration.getLongPressTimeout().toLong(),
        slopPx = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()
    )

    /** 누르기 시작한 순간 펫 창이 있던 자리 — 끌 때 여기에 손가락 이동량을 더한다. */
    private var petGrabX = 0
    private var petGrabY = 0

    /** 지금 손가락이 펫을 들고 있는가(이동 모드). */
    private var petHeld = false

    /** 롱프레스 타이머의 주인. 취소는 언제나 이 뷰 기준으로 한다. */
    private var petPressView: View? = null

    /**
     * 꾹 누르기 타이머. 이 시간이 지나도록 손가락이 slop 안쪽에 있으면 이동
     * 모드로 바꾸고 짧게 울린다. 손가락이 먼저 움직이면(ACTION_MOVE에서) 취소된다.
     */
    private val petPress = Runnable { beginPetHold() }

    /**
     * 움직이는 중인 글라이드에 붙는 번호. 새 글라이드나 손가락이 들어오면
     * 올라가고, 옛 글라이드는 자기 번호가 달라진 것을 보고 스스로 멈춘다 —
     * 산책 중인 펫을 잡았을 때 두 힘이 창 위치를 다투지 않게.
     */
    private var glideSeq = 0

    private var toastView: LinearLayout? = null
    private var toastParams: WindowManager.LayoutParams? = null

    private var panel: LinearLayout? = null
    private var messagesBox: LinearLayout? = null
    private var scrollRef: ScrollView? = null
    private var statusView: TextView? = null
    private var inputView: EditText? = null
    private var pauseBtn: TextView? = null
    private var aiTab: TextView? = null
    private var officeTab: TextView? = null

    /** AI conversation lines, kept across panel sessions. */
    private class Line(
        val kind: Int,
        val who: String,
        val text: String,
        /** 방 역할(`owner`·`guest`·`agent`·`system`…). AI 대화 줄은 빈 값. */
        val role: String = "",
        /** 방 아바타 주소(`/api/media/…`). 없으면 빈 값. */
        val avatarUrl: String = ""
    )

    private val lines = ArrayList<Line>()

    /** Room lines as shown in 🏢 mode: message id → rendered bubble. */
    private val officeItems = ArrayList<Pair<Long, Line>>()
    private var officeNote: String = ""
    private var roomName: String = ""
    private var mode: String = "gemini"

    private var polling = false
    private var screenOn = true
    private var petState: String = "idle"

    /** How often the pet glances at the room: one read a minute is plenty. */
    private val watchEveryMs = 60_000L

    /**
     * How often the open panel looks at the room. The look itself is a long poll
     * (`wait=25`), so this only decides how soon a finished poll starts again.
     */
    private val officePollMs = 1_500L

    /** What the assistant is doing right now, shown in the status bar only. */
    @Volatile private var progressText: String? = null

    private val progressClear = Runnable {
        progressText = null
        refreshNow()
    }

    /** Views hidden for the instant of a screenshot, with the state to put back. */
    private val captureHidden = LinkedHashMap<View, Int>()

    /** Window flags saved for the instant of a gesture, keyed by view. */
    private val touchHidden = LinkedHashMap<View, Int>()

    // ------------------------------------------------------------- 후보 A 색

    private val C_BG = "#FFFFFF"
    private val C_SOFT = "#F8FAFC"
    private val C_LINE = "#E2E8F0"
    private val C_INK = "#0F172A"
    private val C_MUTED = "#64748B"
    private val C_BLUE = "#3B82F6"
    private val C_BLUE_SOFT = "#EFF6FF"
    private val C_PILL = "#F1F5F9"
    private val C_GREEN = "#22C55E"
    private val C_AMBER = "#F59E0B"
    private val C_RED = "#EF4444"

    private fun dp(v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    private fun screenWidth(): Int = ctx.resources.displayMetrics.widthPixels

    private fun screenHeight(): Int = ctx.resources.displayMetrics.heightPixels

    /** Real status-bar height, so the top-anchored panel never sits under it. */
    private fun statusBarHeight(): Int {
        val id = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        val h = if (id > 0) ctx.resources.getDimensionPixelSize(id) else 0
        return if (h > 0) h else dp(24)
    }

    /** Height of the navigation bar, so the pet never wanders under it. */
    private fun navBarHeight(): Int {
        val id = ctx.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val h = if (id > 0) ctx.resources.getDimensionPixelSize(id) else 0
        return if (h > 0) h else dp(20)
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

    private fun pill(fill: String, radiusDp: Int): GradientDrawable {
        val r = dp(radiusDp).toFloat()
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(
            Color.parseColor(fill), Color.parseColor(fill)
        )).apply {
            cornerRadii = floatArrayOf(r, r, r, r, r, r, r, r)
        }
    }

    // ------------------------------------------------------------------ setup

    fun attach() {
        // Every step is optional and none of it may take the service, or the
        // app it lives in, down: a missing permission or a refused window just
        // means no pet this time.
        try {
            if (!Settings.canDrawOverlays(ctx)) return
        } catch (t: Throwable) {
            return
        }
        try {
            if (Prefs.bubbleOn(ctx)) showBubble(true)
        } catch (t: Throwable) {
            CrashCatcher.note(ctx, "루미 띄우기", t)
        }
        try {
            startRoomWatch()
        } catch (t: Throwable) {
            CrashCatcher.note(ctx, "방 확인 시작", t)
        }
    }

    fun detach() {
        main.post {
            try {
                stopPolling()
                main.removeCallbacks(roomWatch)
                main.removeCallbacks(roam)
                main.removeCallbacks(petPress)
                main.removeCallbacks(touchSafety)
                main.removeCallbacks(progressClear)
                main.removeCallbacks(toastFade)
                VoiceInput.stop()
                // The pet's WebView is destroyed here, on the main thread,
                // before its window goes: a live WebView kept past its service
                // is a leak that ends in an OutOfMemoryError later.
                try {
                    petWeb?.let { w ->
                        w.stopLoading()
                        w.loadUrl("about:blank")
                        w.destroy()
                    }
                } catch (t: Throwable) {
                    // the renderer is already gone
                }
                removeView(bubble)
                bubble = null
                removeView(panel)
                panel = null
                removeView(badge)
                badge = null
                removeView(toastView)
                toastView = null
                petWeb = null
                petParams = null
                messagesBox = null
                statusView = null
                inputView = null
                scrollRef = null
                captureHidden.clear()
                touchHidden.clear()
            } catch (t: Throwable) {
                CrashCatcher.note(ctx, "오버레이 정리", t)
            }
        }
    }

    private fun removeView(v: View?) {
        if (v == null) return
        try {
            if (!v.isAttachedToWindow && v.parent == null) return
            wm.removeViewImmediate(v)
        } catch (e: Throwable) {
            // already detached
        }
    }

    /**
     * Moves a window that is actually on screen.
     *
     * `updateViewLayout` on a view that is not attached (a bubble being removed
     * while a glide is still ticking, a panel closed under a restore) throws
     * `IllegalArgumentException: View not attached to window manager`, and that
     * exception on the main thread closes the app. Every layout change in this
     * file goes through here.
     */
    private fun moveView(v: View?, lp: WindowManager.LayoutParams?) {
        if (v == null || lp == null) return
        // Only a window's own root belongs to the WindowManager; it is the one
        // view with no View parent. A child (the pet's WebView, its picture)
        // must never be handed to updateViewLayout: that call does
        // `view.setLayoutParams(windowParams)` *before* it fails, and
        // WindowManager.LayoutParams is not a MarginLayoutParams — the next
        // FrameLayout measure then dies with
        // `ClassCastException: WindowManager$LayoutParams cannot be cast to
        // ViewGroup$MarginLayoutParams` (the v4.0.0~v4.0.1 crash).
        if (v.parent != null) {
            CrashCatcher.note(
                ctx, "창 루트가 아닌 뷰를 움직이려 함",
                IllegalStateException("moveView: " + v.javaClass.name)
            )
            return
        }
        try {
            if (!v.isAttachedToWindow) return
            wm.updateViewLayout(v, lp)
        } catch (e: Throwable) {
            // the view went away between the check and the call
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

    /** Takes the pet, its note and the panel out of the picture for a capture. */
    fun hideForCapture() {
        onMainNow {
            captureHidden.clear()
            for (v in listOfNotNull(badge, bubble, panel, toastView)) {
                captureHidden[v] = v.visibility
                v.visibility = View.INVISIBLE
            }
        }
    }

    fun showAfterCapture() {
        if (captureHidden.isEmpty()) return
        onMainNow {
            for ((v, vis) in captureHidden) v.visibility = vis
            captureHidden.clear()
        }
    }

    // -------------------------------------------------------- gesture hiding

    /**
     * Makes our windows not-touchable for the instant of a tap, swipe or drag,
     * so the press reaches the app underneath instead of the floating pet.
     * Each window is put back exactly as it was, and a safety restore is queued
     * so an interrupted gesture can never leave them untouchable.
     */
    fun hideForTouch() {
        onMainNow {
            touchHidden.clear()
            for (v in listOfNotNull(badge, bubble, panel, toastView)) {
                try {
                    val lp = v.layoutParams as? WindowManager.LayoutParams ?: continue
                    touchHidden[v] = lp.flags
                    lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    moveView(v, lp)
                } catch (e: Throwable) {
                    // the view may be gone; the gesture still goes out
                }
            }
            main.removeCallbacks(touchSafety)
            main.postDelayed(touchSafety, 5_000L)
        }
    }

    fun showAfterTouch() {
        onMainNow { restoreTouchNow() }
    }

    private val touchSafety = Runnable { restoreTouchNow() }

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
                moveView(v, lp)
            } catch (e: Throwable) {
                // already gone
            }
        }
    }

    // ---------------------------------------------------------- input focus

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
            moveView(root, lp)
        } catch (e: Throwable) {
            // the panel is closing; nothing to restore
        }
    }

    // ------------------------------------------------------------------ badge

    fun showBadge(on: Boolean) {
        main.post {
            try {
            if (on) {
                if (badge != null) return@post
                if (!Settings.canDrawOverlays(ctx)) return@post
                val tv = TextView(ctx).apply {
                    text = "링콩 보는 중 👀"
                    setTextColor(Color.WHITE)
                    textSize = 11.5f
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(5), dp(12), dp(5))
                    background = roundRect("#E60F172A", dp(1), "#803B82F6", 14)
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
            } catch (t: Throwable) {
                CrashCatcher.note(ctx, "배지", t)
            }
        }
    }

    fun flashBadge() {
        showBadge(true)
        main.postDelayed({ showBadge(false) }, 1400L)
    }

    // ------------------------------------------------------------------- pet

    private val petSize: Int get() = dp(132)

    fun showBubble(on: Boolean) {
        main.post {
            try {
            if (!on) {
                main.removeCallbacks(roam)
                main.removeCallbacks(petPress)
                petDrag.cancel()
                petHeld = false
                petPressView = null
                removeView(toastView)
                toastView = null
                removeView(bubble)
                bubble = null
                try {
                    petWeb?.let { w ->
                        w.stopLoading()
                        w.loadUrl("about:blank")
                        w.destroy()
                    }
                } catch (e: Throwable) {
                    // the renderer is already gone
                }
                petWeb = null
                petParams = null
                Prefs.setBubbleOn(ctx, false)
                return@post
            }
            if (bubble != null) return@post
            if (!Settings.canDrawOverlays(ctx)) {
                toast("'다른 앱 위에 표시' 권한이 필요합니다.")
                return@post
            }
            Prefs.setBubbleOn(ctx, true)

            val host = WindowHost(ctx)
            host.contentDescription = "루미 · 링콩"

            // The 3D pet is the app's heaviest window (a WebView drawing with
            // WebGL over every other app). It is skipped when the owner turned
            // it off, when the app is in 안전 모드, and when an earlier attempt
            // never finished loading — in each case the old picture is drawn
            // instead, which cannot crash anything.
            val wantWeb = Prefs.petWeb(ctx) &&
                !CrashCatcher.safeMode(ctx) &&
                !(Prefs.petWebAttempted(ctx) && !Prefs.petWebOk(ctx))

            var webOk = false
            if (wantWeb) {
                try {
                    // The service context, not the application context: the
                    // WebView is created for this service's own overlay window.
                    val web = WebView(svc)
                    web.setBackgroundColor(Color.TRANSPARENT)
                    web.isVerticalScrollBarEnabled = false
                    web.isHorizontalScrollBarEnabled = false
                    web.isLongClickable = false
                    web.setOnLongClickListener { true }
                    web.isClickable = true
                    web.isFocusable = false
                    web.isHapticFeedbackEnabled = false
                    val s = web.settings
                    s.javaScriptEnabled = true
                    s.domStorageEnabled = false
                    s.allowContentAccess = false
                    s.allowFileAccess = true
                    s.allowFileAccessFromFileURLs = false
                    s.allowUniversalAccessFromFileURLs = false
                    s.mediaPlaybackRequiresUserGesture = false
                    s.setSupportZoom(false)
                    s.builtInZoomControls = false
                    s.cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
                    // Written before the page is asked for: if this process
                    // dies building it, the next start draws the picture and
                    // never tries this again on its own.
                    Prefs.setPetWebAttempted(ctx, true)
                    web.webViewClient = object : android.webkit.WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            Prefs.setPetWebOk(ctx, true)
                        }
                    }
                    host.addView(web, FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    ))
                    petWeb = web
                    web.loadUrl("file:///android_asset/lumi.html")
                    webOk = true
                } catch (e: Throwable) {
                    CrashCatcher.note(ctx, "루미 3D 웹뷰", e)
                    webOk = false
                    try {
                        petWeb?.let { bad ->
                            host.removeView(bad)
                            bad.destroy()
                        }
                    } catch (ignored: Throwable) {
                        // nothing left to clean
                    }
                    petWeb = null
                }
            }
            if (!webOk) {
                // A device without a usable WebView still keeps the chat
                // usable; the pet falls back to the old portrait.
                try {
                    val dot = ImageView(ctx).apply {
                        setImageResource(R.drawable.minimi_robot)
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                        alpha = 0.9f
                    }
                    host.addView(dot, FrameLayout.LayoutParams(dp(72), dp(72), Gravity.CENTER))
                } catch (e: Throwable) {
                    CrashCatcher.note(ctx, "루미 그림 펫", e)
                }
            }

            val size = petSize
            val lp = WindowManager.LayoutParams(
                size, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP or Gravity.START
            // 주인이 마지막에 놓아둔 자리 — 없으면 화면 아래 왼쪽(v4.0부터의 자리).
            val home = petHome(size)
            lp.x = home.x
            lp.y = home.y
            petParams = lp
            attachPetTouch(host)
            // The WebView fills the pet, so it is the child that actually
            // receives the finger; the host would never see the touch. Each
            // child only reports the gesture — what moves is always the
            // window root (see attachPetTouch / moveView).
            for (i in 0 until host.childCount) {
                val child = host.getChildAt(i) ?: continue
                if (child is WebView) {
                    child.isClickable = true
                }
                attachPetTouch(child)
            }
            try {
                wm.addView(host, lp)
                bubble = host
            } catch (e: Throwable) {
                toast("루미를 띄울 수 없습니다: ${e.message}")
                return@post
            }
            applyPetState(petState)
            scheduleRoam(1_200L)
            } catch (t: Throwable) {
                CrashCatcher.note(ctx, "루미 화면", t)
            }
        }
    }

    /**
     * 톡 누르기·꾹 눌러 옮기기를 읽는 리스너 (v4.2.0).
     *
     * 어느 뷰에 붙든(WebView 또는 그림) 손가락이 실제로 닿는 곳은 자식이고,
     * 움직이는 것은 언제나 창 루트다: [moveView]에 창 루트(`bubble`)와 창의
     * params(`petParams`)만 건넨다. 자식에게 그 params를 넘기면 v4.0.0~v4.0.1의
     * ClassCastException이 돌아온다.
     *
     * - DOWN: 아직 아무것도 정하지 않는다([PetDrag.down]). 롱프레스 타이머를 건다.
     * - 타이머가 울리면: slop 안쪽이면 진동과 함께 이동 모드([beginPetHold]).
     * - MOVE: 이동 모드일 때만 손가락 이동량을 창 좌표에 더하고, 화면 안으로
     *   가둔([PetPlacement.clamp]) 뒤 창을 옮긴다.
     * - UP: TAP이면 채팅을 열고, DRAGGED면 자리를 저장하고 채팅은 열지 않는다.
     */
    private fun attachPetTouch(v: View) {
        v.setOnTouchListener { _, event ->
            val lp = petParams
            val win = bubble
            if (lp == null || win == null) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    petDrag.down(event.rawX, event.rawY, SystemClock.uptimeMillis())
                    petGrabX = lp.x
                    petGrabY = lp.y
                    petHeld = false
                    petPressView = v
                    // 산책·글라이드 중이어도 잡은 순간부터는 손이 주인이 된다.
                    glideSeq++
                    main.removeCallbacks(petPress)
                    main.postDelayed(petPress, petDrag.longPressMs)
                    v.alpha = 0.94f
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val m = petDrag.move(event.rawX, event.rawY)
                    if (m.moving) {
                        if (!petHeld) {
                            // slop을 넘겨 바로 끄는 손: 롱프레스를 더 기다리지 않는다.
                            petHeld = true
                            main.removeCallbacks(petPress)
                            main.removeCallbacks(roam)
                        }
                        val spot = PetPlacement.clamp(
                            petGrabX + m.dx.toInt(),
                            petGrabY + m.dy.toInt(),
                            petSize,
                            screenWidth(),
                            screenHeight(),
                            statusBarHeight(),
                            navBarHeight()
                        )
                        lp.x = spot.x
                        lp.y = spot.y
                        // The window moves; the child that took the finger does not.
                        moveView(win, lp)
                        // The eyes follow the finger.
                        val cx = petSize / 2f
                        val cy = petSize / 2f
                        petLook(((event.rawX - lp.x) - cx) / cx, ((event.rawY - lp.y) - cy) / cy)
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    main.removeCallbacks(petPress)
                    v.alpha = 1f
                    petLook(0f, 0f)
                    val release = petDrag.up()
                    val moved = lp.x != petGrabX || lp.y != petGrabY
                    petHeld = false
                    petPressView = null
                    when (release) {
                        PetDrag.Release.TAP -> openPanel()
                        // 옮겼을 때만 기억한다: 제자리에서 꾹 눌렀다 뗀 것은 취소다.
                        PetDrag.Release.DRAGGED ->
                            if (moved) rememberPetSpot(lp) else scheduleRoam(4_000L)
                        PetDrag.Release.NONE -> scheduleRoam(4_000L)
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(petPress)
                    petDrag.cancel()
                    petHeld = false
                    petPressView = null
                    v.alpha = 1f
                    scheduleRoam(4_000L)
                    true
                }

                // 제스처가 진행 중이면 나머지 손가락·포인터 이벤트도 계속 받는다.
                else -> petDrag.phase != PetDrag.Phase.IDLE
            }
        }
    }

    /**
     * 주인이 끌어다 놓은 자리를 기억한다. 다음에 펫을 띄울 때([petHome]) 그 자리에
     * 뜨고, 산책([roam])은 이 자리를 건드리지 않는다.
     */
    private fun rememberPetSpot(lp: WindowManager.LayoutParams) {
        try {
            Prefs.setPetSpot(ctx, lp.x, lp.y)
            Prefs.setPetPinned(ctx, true)
            toast("여기에 둘게요 · 설정에서 「산책」을 다시 켜면 돌아다닙니다")
        } catch (t: Throwable) {
            CrashCatcher.note(ctx, "펫 자리 저장", t)
        }
    }

    /**
     * 펫이 나타날 자리: 주인이 마지막으로 놓아둔 곳(이 화면 기준으로 다시 가둔
     * 값) — 없으면 예전처럼 화면 아래쪽 왼편.
     */
    private fun petHome(size: Int): PetPlacement.Spot {
        val saved = PetPlacement.restore(
            Prefs.petSpotX(ctx),
            Prefs.petSpotY(ctx),
            size,
            screenWidth(),
            screenHeight(),
            statusBarHeight(),
            navBarHeight()
        )
        if (saved != null) return saved
        return PetPlacement.clamp(
            dp(8),
            (screenHeight() * 0.62f).toInt(),
            size,
            screenWidth(),
            screenHeight(),
            statusBarHeight(),
            navBarHeight()
        )
    }

    /**
     * 롱프레스가 찼다: 손가락이 아직 slop 안쪽이면 펫을 손에 쥔 것으로 바꾸고
     * 짧게 울린다. 여기서부터 ACTION_MOVE가 창을 옮긴다.
     *
     * `postDelayed`는 밀리초 단위라 타이머가 `longPressMs`보다 **한두 밀리초
     * 일찍** 울릴 수 있다. 그때 그냥 돌아가면 꾹 누른 손이 한 번에 이동 모드로
     * 가지 못하고, 주인은 펫이 잡히지 않는다고 느낀다. 아직 누르고 있는 중이면
     * 조금 있다 한 번 더 부른다(움직여서 이미 이동 모드가 됐으면 위상이 달라 재시도가 없다).
     */
    private fun beginPetHold() {
        val host = bubble ?: return
        if (petDrag.longPress(SystemClock.uptimeMillis())) {
            petHeld = true
            // 잡은 펫은 산책을 멈춘다(손을 떼면 아래에서 다시 정한다).
            main.removeCallbacks(roam)
            haptic(petPressView ?: host)
            return
        }
        if (petDrag.phase == PetDrag.Phase.PRESS && bubble != null) {
            main.removeCallbacks(petPress)
            main.postDelayed(petPress, 20L)
        }
    }

    /**
     * 꾹 눌러 잡았다는 것을 손으로 먼저 알린다.
     *
     * [View.performHapticFeedback]은 기기 설정(진동 꺼짐·무음 모드)에 따라 조용히
     * false를 돌려줄 수 있다. 그때는 진동기로 짧게 한 번 더 친다 — 잡았다는 감이
     * 없으면 주인은 펫이 안 잡힌 줄 알고 계속 톡톡 누르게 된다.
     */
    private fun haptic(v: View) {
        try {
            v.isHapticFeedbackEnabled = true
            if (v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)) return
        } catch (t: Throwable) {
            CrashCatcher.note(ctx, "펫 햅틱", t)
        }
        try {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)
                    ?.defaultVibrator
            } else {
                ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vib?.vibrate(VibrationEffect.createOneShot(35, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (t: Throwable) {
            // 진동이 막힌 기기 — 알림 없이 넘어간다
        }
    }

    private fun petLook(x: Float, y: Float) {
        val w = petWeb ?: return
        try {
            w.evaluateJavascript(
                "if(window.setPetLook)window.setPetLook(${x.coerceIn(-1f, 1f)},${y.coerceIn(-1f, 1f)});",
                null
            )
        } catch (e: Throwable) {
            // the page is not ready yet
        }
    }

    /** idle | work | alert | paused — passed straight to the 3D scene. */
    fun setPetState(state: String) {
        petState = state
        main.post { applyPetState(state) }
        if (state == "idle") main.postDelayed({ scheduleRoam(5_000L) }, 3_000L)
    }

    private fun applyPetState(state: String) {
        val w = petWeb ?: return
        try {
            w.evaluateJavascript("if(window.setPetState)window.setPetState('$state');", null)
        } catch (e: Throwable) {
            // page not ready; the next state call will land
        }
        val touchable = state != "work"
        val lp = petParams ?: return
        val host = bubble ?: return
        try {
            val notTouchable = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            if (!touchable) {
                if (lp.flags and notTouchable == 0) {
                    lp.flags = lp.flags or notTouchable
                    moveView(host, lp)
                }
            } else if (lp.flags and notTouchable != 0) {
                lp.flags = lp.flags and notTouchable.inv()
                moveView(host, lp)
            }
        } catch (e: Throwable) {
            // window is going away
        }
    }

    /** While the AI works, Lumi rushes to the spot it is about to press. */
    fun petWorkAt(x: Int, y: Int) {
        main.post {
            if (petWeb == null) return@post
            if (panel == null && Prefs.petWalk(ctx) && !Prefs.petPinned(ctx)) {
                val size = petSize
                val left = (x - size * 0.78f).toInt().coerceIn(0, screenWidth() - size)
                val top = (y - size * 0.9f).toInt().coerceIn(statusBarHeight(), screenHeight() - size - navBarHeight())
                glideTo(left, top, 220L)
            }
            applyPetState("work")
        }
    }

    // ------------------------------------------------------------- roaming

    private val roam = object : Runnable {
        override fun run() {
            if (bubble == null) return
            if (!screenOn || panel != null || !Prefs.petWalk(ctx) || petState != "idle" || petHeld) {
                scheduleRoam(6_000L)
                return
            }
            // 주인이 끌어다 놓은 자리는 산책이 건드리지 않는다 — 옮겨 놓은 자리에
            // 그대로 있는 것이 그 손짓의 뜻이다. 산책을 다시 켜면(설정) 풀린다.
            if (Prefs.petPinned(ctx)) {
                scheduleRoam(6_000L)
                return
            }
            val size = petSize
            val topMin = statusBarHeight() + dp(10)
            val topMax = screenHeight() - size - navBarHeight() - dp(10)
            val spot = pickSpot(size, topMin, topMax)
            glideTo(spot.first, spot.second, 700L)
            scheduleRoam(5_000L + random.nextInt(3_000))
        }
    }

    /** A free spot that is not on top of the chat panel, when one is open. */
    private fun pickSpot(size: Int, topMin: Int, topMax: Int): Pair<Int, Int> {
        var x = 0
        var y = 0
        for (attempt in 0 until 6) {
            x = random.nextInt((screenWidth() - size).coerceAtLeast(1))
            y = if (topMax > topMin) topMin + random.nextInt(topMax - topMin) else topMin
            if (!isNearPanel(x, y, size)) return Pair(x, y)
            if (attempt == 5) return Pair(x, y)
        }
        return Pair(x, y)
    }

    private fun isNearPanel(x: Int, y: Int, size: Int): Boolean {
        val p = panel ?: return false
        val lp = p.layoutParams as? WindowManager.LayoutParams ?: return false
        val px = lp.x
        val py = lp.y
        val pw = if (lp.width > 0) lp.width else screenWidth() - dp(24)
        val ph = p.height
        return x < px + pw + dp(8) && x + size > px - dp(8) &&
            y < py + ph + dp(8) && y + size > py - dp(8)
    }

    private fun scheduleRoam(delayMs: Long) {
        main.removeCallbacks(roam)
        main.postDelayed(roam, delayMs)
    }

    /** Moves the pet window in small steps so it glides instead of jumping. */
    private fun glideTo(targetX: Int, targetY: Int, durationMs: Long) {
        val lp = petParams ?: return
        val host = bubble ?: return
        val fromX = lp.x
        val fromY = lp.y
        if (fromX == targetX && fromY == targetY) return
        val steps = (durationMs / 16L).coerceAtLeast(1L)
        var i = 0L
        // A newer glide or a finger on the pet takes over: this one stops at once.
        val seq = ++glideSeq
        val tick = object : Runnable {
            override fun run() {
                if (seq != glideSeq) return
                i++
                val k = i.toFloat() / steps
                val e = 1f - (1f - k) * (1f - k)
                lp.x = (fromX + (targetX - fromX) * e).toInt()
                lp.y = (fromY + (targetY - fromY) * e).toInt()
                if (bubble !== host || seq != glideSeq) return
                try {
                    if (!host.isAttachedToWindow) return
                    wm.updateViewLayout(host, lp)
                } catch (e2: Throwable) {
                    return
                }
                if (i < steps) main.postDelayed(this, 16L)
            }
        }
        main.post(tick)
    }

    // ------------------------------------------------------------ pet note

    /**
     * A message from Lumi while the chat is closed: a new room post, an errand
     * that finished, an error or a stop. It sits above the pet, fades after six
     * seconds, and opens the chat in [targetMode] when tapped.
     */
    fun petNote(message: String, targetMode: String = "gemini") {
        main.post {
            try {
            if (panel != null) return@post
            if (bubble == null) return@post
            dismissToast()

            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(11), dp(8), dp(8), dp(8))
                background = roundRect(C_BG, dp(1), C_LINE, 14)
            }
            val label = TextView(ctx).apply {
                text = message
                setTextColor(Color.parseColor(C_INK))
                textSize = 11.5f
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setLineSpacing(dp(2).toFloat(), 1f)
                maxWidth = dp(212)
            }
            val close = TextView(ctx).apply {
                text = "×"
                setTextColor(Color.parseColor(C_MUTED))
                textSize = 15f
                gravity = Gravity.CENTER
                setPadding(dp(8), 0, dp(4), 0)
                isClickable = true
                setOnClickListener { dismissToast() }
            }
            box.addView(label, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            box.addView(close, LinearLayout.LayoutParams(dp(26), dp(26)))
            box.isClickable = true
            box.setOnClickListener {
                dismissToast()
                openPanel(targetMode)
            }

            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP or Gravity.START
            val pet = petParams
            lp.x = ((pet?.x ?: dp(8)) + petSize / 2 - dp(90)).coerceAtLeast(dp(4))
            lp.y = ((pet?.y ?: dp(400)) - dp(52)).coerceAtLeast(statusBarHeight())
            lp.alpha = 0f
            try {
                wm.addView(box, lp)
                toastView = box
                toastParams = lp
            } catch (e: Throwable) {
                return@post
            }
            box.animate().alpha(1f).setDuration(180L).start()
            box.post {
                try {
                    val petNow = petParams
                    if (petNow != null) {
                        lp.x = (petNow.x + petSize / 2 - box.width / 2)
                            .coerceIn(dp(2), (screenWidth() - box.width - dp(2)).coerceAtLeast(dp(2)))
                        lp.y = (petNow.y - box.height - dp(6)).coerceAtLeast(statusBarHeight())
                        moveView(box, lp)
                    }
                } catch (e: Throwable) {
                    // the window is going away
                }
            }
            main.removeCallbacks(toastFade)
            main.postDelayed(toastFade, 6_000L)
            } catch (t: Throwable) {
                CrashCatcher.note(ctx, "루미 말풍선", t)
            }
        }
    }

    private val toastFade = Runnable {
        val v = toastView ?: return@Runnable
        v.animate().alpha(0f).setDuration(320L).withEndAction { dismissToast() }.start()
    }

    private fun dismissToast() {
        main.removeCallbacks(toastFade)
        val v = toastView ?: return
        removeView(v)
        toastView = null
        toastParams = null
    }

    // ------------------------------------------------------ screen on / off

    /**
     * Screen off only rests the pet animation and the room watch — the control
     * permission itself is never taken away in v4.
     */
    fun onScreenOff() {
        main.post {
            screenOn = false
            main.removeCallbacks(roam)
            dismissToast()
            try {
                petWeb?.onPause()
                petWeb?.evaluateJavascript("if(window.setPetPaused)window.setPetPaused(true);", null)
            } catch (e: Throwable) {
                // page already gone
            }
        }
    }

    fun onScreenOn() {
        main.post {
            screenOn = true
            try {
                petWeb?.onResume()
                petWeb?.evaluateJavascript("if(window.setPetPaused)window.setPetPaused(false);", null)
            } catch (e: Throwable) {
                // page already gone
            }
            applyPetState(petState)
            scheduleRoam(1_500L)
            if (mode == "office" && panel != null) startPolling()
        }
    }

    // ---------------------------------------------------------- room watch

    /**
     * While the chat is closed and the screen is on, the room is checked once a
     * minute; a post from someone else raises Lumi's note. The owner's own
     * lines never trigger a note. It used to be every fifteen seconds, which on
     * its own kept the room's read limit tripped for every participant.
     */
    private val roomWatch = object : Runnable {
        override fun run() {
            watchRoom()
            main.postDelayed(this, watchEveryMs)
        }
    }

    private fun startRoomWatch() {
        main.removeCallbacks(roomWatch)
        main.postDelayed(roomWatch, watchEveryMs)
    }

    private fun watchRoom() {
        if (!screenOn || panel != null || bubble == null) return
        if (Prefs.officeKey(ctx).isEmpty()) return
        if (Prefs.isPaused(ctx)) return
        // The AI is working, or the room was read a moment ago: another glance
        // now only spends the shared request budget and can trip a 429 on it.
        if (AgentEngine.isRunning()) return
        if (OfficeClient.readRecently(5_000L)) return
        Bg.start("room-watch") {
            val posts = OfficeClient.newPosts(ctx)
            if (posts != null && posts.count > 0) {
                val where = posts.room.ifEmpty { "비서실" }
                val preview = posts.preview.take(48)
                main.post {
                    if (panel == null) {
                        val head = if (posts.mention) "🏢 $where · 나를 부름" else "🏢 $where · 새 글 ${posts.count}건"
                        petNote("$head\n$preview", "office")
                        // 「@태경님」 부름은 알림 창에도 남긴다(v4.5.0) — 말풍선은 6초면
                        // 사라지고, 주인이 다른 앱을 보고 있을 때가 바로 이 알림의 차례다.
                        // 글 번호를 모르면 알리지 않는다(같은 글을 두 번 알릴 수 없게).
                        if (posts.mention && posts.id > 0L) {
                            MentionNotifier(ctx).observe(
                                posts.roomId,
                                where,
                                listOf(MentionNotice.Line(posts.id, posts.who, posts.text)),
                                notify = true
                            )
                        }
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ panel

    fun openPanel(targetMode: String? = null) {
        main.post {
            try {
            if (panel != null) {
                if (targetMode != null && targetMode != mode) setMode(targetMode)
                refreshStatus()
                return@post
            }
            if (!Settings.canDrawOverlays(ctx)) {
                toast("'다른 앱 위에 표시' 권한이 필요합니다.")
                return@post
            }

            mode = targetMode ?: Prefs.chatMode(ctx)
            officeNote = ""
            dismissToast()

            val pw = screenWidth() - dp(24)
            val root = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = roundRect(C_BG, dp(1), C_LINE, 20)
            }

            // ------------------------------------------------------- header
            val header = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val seg = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                background = roundRect(C_PILL, 0, null, 12)
                setPadding(dp(3), dp(3), dp(3), dp(3))
            }
            val ai = segTab("🤖 AI", "gemini")
            val office = segTab("🏢 비서실", "office")
            aiTab = ai
            officeTab = office
            seg.addView(ai, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            seg.addView(office, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(2) })

            val spacer = View(ctx)
            val pause = roundIconButton("⏸")
            pauseBtn = pause
            pause.setOnClickListener { togglePause() }
            val close = roundIconButton("×")
            close.setOnClickListener { closePanel() }

            header.addView(seg)
            header.addView(spacer, LinearLayout.LayoutParams(0, dp(1), 1f))
            header.addView(pause, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(6) })
            header.addView(close, LinearLayout.LayoutParams(dp(30), dp(30)))
            root.addView(header, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))

            // ------------------------------------------------------- status
            val st = TextView(ctx).apply {
                setTextColor(Color.parseColor(C_MUTED))
                textSize = 10.5f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(4), dp(8), dp(4), dp(6))
            }
            statusView = st
            root.addView(st, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))

            // ----------------------------------------------------- messages
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(10), dp(10), dp(10))
            }
            messagesBox = box
            val scroll = ScrollView(ctx).apply {
                isFillViewport = false
                addView(box)
                background = roundRect(C_SOFT, dp(1), C_LINE, 16)
                clipToPadding = false
            }
            scrollRef = scroll
            val logHeight = (screenHeight() * 0.40f).toInt().coerceIn(dp(150), dp(430))
            root.addView(scroll, LinearLayout.LayoutParams(pw - dp(28), logHeight))

            // -------------------------------------------------------- input
            val inputRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, 0)
            }
            val input = EditText(ctx).apply {
                hint = "링콩에게 시킬 일"
                setHintTextColor(Color.parseColor("#94A3B8"))
                setTextColor(Color.parseColor(C_INK))
                textSize = 13.5f
                minHeight = dp(44)
                maxLines = 3
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background = roundRect(C_SOFT, dp(1), C_LINE, 16)
                setOnFocusChangeListener { _, hasFocus ->
                    AgentEngine.ownerTyping = hasFocus
                }
                setOnTouchListener { _, event ->
                    if (event.action == MotionEvent.ACTION_DOWN) acquirePanelFocus()
                    false
                }
            }
            inputView = input

            val mic = roundIconButton("🎤")
            mic.textSize = 14f
            mic.setOnClickListener { startVoice() }

            val send = TextView(ctx).apply {
                text = "보내기"
                setTextColor(Color.WHITE)
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(11), dp(14), dp(11))
                background = roundRect(C_BLUE, 0, null, 12)
                isClickable = true
                setOnClickListener { sendCurrent() }
            }

            inputRow.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            inputRow.addView(mic, LinearLayout.LayoutParams(dp(38), dp(38)).apply {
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

            val wlp = WindowManager.LayoutParams(
                pw,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            )
            wlp.gravity = Gravity.TOP or Gravity.START
            wlp.x = dp(12)
            wlp.y = statusBarHeight() + dp(8)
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

            styleTabs()
            pauseBtn?.text = if (Prefs.isPaused(ctx)) "▶" else "⏸"
            pauseBtn?.setTextColor(Color.parseColor(if (Prefs.isPaused(ctx)) C_BLUE else C_INK))
            pauseBtn?.background = roundRect(if (Prefs.isPaused(ctx)) C_BLUE_SOFT else C_PILL, 0, null, 12)

            // The keyboard pushes the message area up rather than covering 보내기.
            root.setOnApplyWindowInsetsListener { _, insets ->
                try {
                    val imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom
                    val lp = scrollRef?.layoutParams
                    if (lp != null) {
                        val wanted = if (imeBottom > 0) {
                            (screenHeight() - imeBottom - wlp.y - dp(190))
                                .coerceIn(dp(80), logHeight)
                        } else logHeight
                        if (lp.height != wanted) {
                            lp.height = wanted
                            scrollRef?.layoutParams = lp
                            scrollRef?.post { scrollRef?.fullScroll(View.FOCUS_DOWN) }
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
            renderMessages()
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            refreshStatus()

            // The chat sits at the top; the pet moves below it so it never
            // covers a bubble or the input row.
            root.post {
                val ph = root.height
                // 주인이 놓아둔 자리는 채팅창이 밀지 않는다(패널이 펫 위에 그려진다).
                if (bubble != null && !Prefs.petPinned(ctx)) {
                    val want = (wlp.y + ph + dp(10))
                        .coerceAtMost(screenHeight() - petSize - navBarHeight() - dp(8))
                    glideTo(dp(10), want, 260L)
                }
            }
            } catch (t: Throwable) {
                CrashCatcher.note(ctx, "채팅창 열기", t)
            }
        }
    }

    private fun segTab(label: String, which: String): TextView =
        TextView(ctx).apply {
            text = label
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(7), dp(11), dp(7))
            isClickable = true
            setOnClickListener { setMode(which) }
        }

    private fun roundIconButton(label: String): TextView =
        TextView(ctx).apply {
            text = label
            setTextColor(Color.parseColor(C_INK))
            textSize = 13f
            gravity = Gravity.CENTER
            background = roundRect(C_PILL, 0, null, 12)
            isClickable = true
        }

    private fun styleTabs() {
        val aiOn = mode != "office"
        aiTab?.apply {
            setTextColor(Color.parseColor(if (aiOn) C_BLUE else C_MUTED))
            background = if (aiOn) roundRect(C_BG, 0, null, 10) else roundRect("#00000000", 0, null, 10)
            setTypeface(typeface, if (aiOn) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
        officeTab?.apply {
            setTextColor(Color.parseColor(if (aiOn) C_MUTED else C_BLUE))
            background = if (aiOn) roundRect("#00000000", 0, null, 10) else roundRect(C_BG, 0, null, 10)
            setTypeface(typeface, if (aiOn) android.graphics.Typeface.NORMAL else android.graphics.Typeface.BOLD)
        }
    }

    private fun applyMode() {
        main.post {
            try {
            styleTabs()
            inputView?.hint = if (mode == "office") "비서실에 보낼 글 (보내기를 눌러야 전송)"
            else "링콩에게 시킬 일"
            if (mode == "office") {
                officeNote = ""
                // 지난번에 읽어 둔 방 이름을 바로 보여 준다(새 응답이 오면 그것으로 바뀐다).
                if (roomName.isEmpty()) roomName = Prefs.officeRoomName(ctx)
                refreshOffice()
                startPolling()
            } else {
                stopPolling()
            }
            renderMessages()
            refreshStatus()
            } catch (t: Throwable) {
                CrashCatcher.note(ctx, "모드 전환", t)
            }
        }
    }

    private fun setMode(next: String) {
        if (mode == next) return
        mode = next
        Prefs.setChatMode(ctx, next)
        applyMode()
    }

    /** ⏸ / ▶ — the owner's one switch. The pet answers it at once too. */
    fun togglePause() {
        main.post {
            try {
            val nowPaused = !Prefs.isPaused(ctx)
            if (nowPaused) {
                Gate.pause(ctx)
                AgentEngine.stop("주인이 일시정지")
                setPetState("paused")
            } else {
                Gate.resume(ctx)
                setPetState("idle")
            }
            pauseBtn?.text = if (nowPaused) "▶" else "⏸"
            pauseBtn?.setTextColor(Color.parseColor(if (nowPaused) C_BLUE else C_INK))
            pauseBtn?.background = roundRect(if (nowPaused) C_BLUE_SOFT else C_PILL, 0, null, 12)
            refreshStatus()
            toast(if (nowPaused) "일시정지 — ▶를 누르면 바로 다시 해요" else "다시 시작합니다")
            } catch (t: Throwable) {
                CrashCatcher.note(ctx, "일시정지 버튼", t)
            }
        }
    }

    // ------------------------------------------------------------- voice

    private fun startVoice() {
        val field = inputView ?: return
        AgentEngine.ownerTyping = false
        VoiceInput.listen(
            ctx,
            onText = { text ->
                main.post {
                    field.setText(text)
                    field.setSelection(text.length)
                    acquirePanelFocus()
                    field.requestFocus()
                    toast(if (mode == "office") "음성 인식 완료 · 보내기를 누르면 방에 전송" else "음성 인식 완료 · 보내기를 누르면 시작")
                }
            },
            onError = { msg ->
                main.post {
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
            addMine(text)
            AgentEngine.submit(text)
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

    private fun officeSend(field: EditText, text: String) {
        if (AgentEngine.isRunning()) {
            toast("AI가 일하는 중입니다. 끝난 뒤에 보내 주세요")
            return
        }
        field.setText("")
        releasePanelFocus()
        officeNote = "⏳ 방에 보내는 중…"
        renderMessages()
        Bg.start("office-send") {
            val sent = OfficeClient.send(ctx, text)
            main.post {
                officeNote = if (sent.ok) {
                    "✅ 방에 보냈습니다" + if (sent.id > 0) " (#${sent.id})" else ""
                } else {
                    field.setText(text)
                    field.setSelection(text.length)
                    "⚠️ " + (sent.error ?: "보내지 못했습니다")
                }
                refreshOffice(0)
            }
        }
    }

    // -------------------------------------------------------------- office

    /**
     * 방을 한 번 읽는다. [waitSec]가 0보다 크면 롱폴이라, 새 글이 없으면 그만큼
     * 기다렸다가 돌아온다(그동안 다른 요청은 없다). 받은 줄은 id 순서로 합치고,
     * 방 주인 글은 오른쪽, 손님·에이전트는 왼쪽, 안내(`system`)는 회색 한 줄로 그린다.
     */
    private fun refreshOffice(waitSec: Int = 25) {
        if (mode != "office") return
        if (polling) return
        polling = true
        // 첫 화면은 기다리지 않는다. 채운 뒤의 조회만 롱폴로 새 글을 기다린다.
        val wait = if (officeItems.isEmpty()) 0 else waitSec
        Bg.start("office-chat") {
            val result = try {
                OfficeClient.chat(ctx, 40, wait)
            } catch (t: Throwable) {
                CrashCatcher.note(ctx, "방 읽기", t)
                null
            }
            if (result == null) {
                main.post {
                    polling = false
                    officeNote = "⚠️ 방을 읽지 못했습니다"
                    renderMessages()
                }
                return@start
            }
            main.post {
                polling = false
                if (mode != "office") return@post
                if (!result.ok) {
                    officeNote = "⚠️ " + result.short
                    renderMessages()
                    refreshStatus()
                    return@post
                }
                if (result.room.isNotEmpty()) roomName = result.room
                var added = addLines(result.lines)
                // 앱을 다시 켠 뒤 처음 열었을 때: 이 폰이 마지막으로 읽은 목록으로 채운다.
                if (officeItems.isEmpty()) added += addLines(OfficeClient.cachedLines(ctx))
                if (officeItems.size > 1) officeItems.sortBy { it.first }
                while (officeItems.size > 120) officeItems.removeAt(0)
                renderMessages()
                if (added > 0) scrollRef?.post { scrollRef?.fullScroll(View.FOCUS_DOWN) }
                refreshStatus()
            }
        }
    }

    /** 새 줄만 officeItems에 더한다. 이미 있는 id는 건너뛴다. */
    private fun addLines(lines: List<OfficeClient.ChatLine>): Int {
        var added = 0
        for (line in lines) {
            if (officeItems.any { it.first == line.id }) continue
            officeItems.add(
                line.id to Line(
                    kind = if (line.mine) 1 else RoomJson.side(line.role),
                    who = if (line.mine) "나" else line.who,
                    text = line.text,
                    role = line.role,
                    avatarUrl = line.avatarUrl
                )
            )
            added++
        }
        return added
    }

    private val officePoll = object : Runnable {
        override fun run() {
            if (panel == null || mode != "office") return
            if (!screenOn) {
                main.postDelayed(this, officePollMs)
                return
            }
            refreshOffice(25)
            main.postDelayed(this, officePollMs)
        }
    }

    private fun startPolling() {
        main.removeCallbacks(officePoll)
        main.postDelayed(officePoll, officePollMs)
    }

    private fun stopPolling() {
        main.removeCallbacks(officePoll)
    }

    // -------------------------------------------------------------- render

    /** Rebuilds the chat as clean bubbles: mine blue, the assistant's white. */
    private fun renderMessages() {
        val box = messagesBox ?: return
        box.removeAllViews()

        if (mode == "office") {
            if (officeItems.isEmpty()) {
                box.addView(noteView("아직 불러온 글이 없습니다."))
            }
            for ((_, line) in officeItems) addBubble(box, line)
            if (officeNote.isNotEmpty()) box.addView(noteView(officeNote))
        } else {
            if (lines.isEmpty()) {
                box.addView(noteView("루미를 눌러 열었습니다. 시킬 일을 말하거나 🎤로 말해 주세요."))
            }
            for (line in lines) addBubble(box, line)
        }
    }

    private fun addBubble(box: LinearLayout, line: Line) {
        if (line.kind == 2) {
            box.addView(noteView(line.text))
            return
        }
        val mine = line.kind == 1
        val bubbleText = if (!mine && line.who.isNotEmpty()) line.who + " · " + line.text else line.text
        val tv = TextView(ctx).apply {
            text = bubbleText
            textSize = 12.5f
            setLineSpacing(dp(2).toFloat(), 1f)
            setTextColor(if (mine) Color.WHITE else Color.parseColor(C_INK))
            setPadding(dp(12), dp(9), dp(12), dp(9))
            maxWidth = (screenWidth() * 0.66f).toInt()
            background = if (mine) {
                roundRect(C_BLUE, 0, null, 16)
            } else {
                roundRect(C_BG, dp(1), C_LINE, 16)
            }
        }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (mine) Gravity.END else Gravity.START
        }
        // 방 줄에만 아바타를 붙인다(역할이 있는 줄). AI 대화 줄은 지금처럼 글자만.
        if (!mine && line.role.isNotEmpty()) {
            val side = dp(26)
            val avatar = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = line.who
            }
            row.addView(avatar, LinearLayout.LayoutParams(side, side).apply {
                gravity = Gravity.TOP
                topMargin = dp(2)
                marginEnd = dp(6)
            })
            OfficeMedia.into(ctx, line.avatarUrl, avatar)
        }
        row.addView(tv, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        box.addView(row, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) })
    }

    private fun noteView(text: String): TextView =
        TextView(ctx).apply {
            this.text = text
            textSize = 11.5f
            setTextColor(Color.parseColor(C_MUTED))
            setPadding(dp(4), dp(4), dp(4), dp(4))
            setLineSpacing(dp(2).toFloat(), 1f)
            maxLines = 6
            ellipsize = android.text.TextUtils.TruncateAt.END
        }

    fun closePanel() {
        main.post {
            try {
            AgentEngine.ownerTyping = false
            VoiceInput.stop()
            stopPolling()
            val field = inputView
            removeView(panel)
            panel = null
            messagesBox = null
            statusView = null
            inputView = null
            scrollRef = null
            aiTab = null
            officeTab = null
            pauseBtn = null
            try {
                if (field != null) {
                    val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                    imm.hideSoftInputFromWindow(field.windowToken, 0)
                }
            } catch (e: Throwable) {
                // keyboard already gone
            }
            if (Prefs.bubbleOn(ctx) && bubble == null) showBubble(true)
            scheduleRoam(1_500L)
            } catch (t: Throwable) {
                CrashCatcher.note(ctx, "채팅창 닫기", t)
            }
        }
    }

    fun isPanelOpen(): Boolean = panel != null

    // ------------------------------------------------------------------- text

    /** Adds one line from the assistant loop, keeping its own prefix meaning. */
    fun addLine(text: String) {
        when {
            text.startsWith("🗣") -> addMine(text.removePrefix("🗣").trim())
            text.startsWith("💬") -> addAi(text.removePrefix("💬").trim())
            else -> addNote(text)
        }
    }

    fun addMine(text: String) = append(Line(1, "", text))

    fun addAi(text: String) = append(Line(0, "", text))

    fun addNote(text: String) = append(Line(2, "", text))

    private fun append(line: Line) {
        main.post {
            try {
            if (lines.size > 80) lines.removeAt(0)
            lines.add(line)
            if (mode == "gemini") {
                renderMessages()
                scrollRef?.post { scrollRef?.fullScroll(View.FOCUS_DOWN) }
            }
            refreshStatus()
            // While the chat is closed the pet carries the last word instead.
            if (panel == null && line.kind != 1 && line.text.isNotBlank()) {
                val t = line.text.trim()
                if (t.length > 4 && !t.startsWith("🗣")) petNote(t.take(90))
            }
            } catch (t: Throwable) {
                CrashCatcher.note(ctx, "채팅줄 추가", t)
            }
        }
    }

    fun refreshStatus() {
        main.post { refreshNow() }
    }

    private fun refreshNow() {
        val st = statusView
        if (st != null) {
            st.text = when {
                Prefs.isPaused(ctx) -> "⏸ 일시정지 — ▶를 누르면 바로 동작"
                mode == "office" -> when {
                    officeNote.startsWith("⏳") -> "방에 보내는 중…"
                    roomName.isNotEmpty() -> "$roomName · 새 글 기다리는 중"
                    Prefs.officeKey(ctx).isEmpty() -> "방 열쇠 없음 — 설정에서 넣어 주세요"
                    else -> "방 연결 중…"
                }
                else -> progressText ?: if (AgentEngine.isRunning()) "일하는 중…" else "루미 대기 중"
            }
        }
    }

    /** Shows one short line of what is being done, e.g. "화면 보는 중…". */
    fun progress(text: String) {
        main.post {
            progressText = text
            main.removeCallbacks(progressClear)
            main.postDelayed(progressClear, 6_000L)
            refreshNow()
        }
    }

    fun progressDone() {
        main.post {
            main.removeCallbacks(progressClear)
            main.postDelayed(progressClear, 900L)
        }
    }
}

/**
 * The top view of a window added by `WindowManager.addView`.
 *
 * Its own layout params are WindowManager.LayoutParams, which extends
 * ViewGroup.LayoutParams but **not** ViewGroup.MarginLayoutParams. A child that
 * ever carries those params (because someone called `updateViewLayout` on it,
 * or a future edit copies the root's params down) makes the next
 * `FrameLayout.measureChildWithMargins` throw
 * `ClassCastException: WindowManager$LayoutParams cannot be cast to
 * ViewGroup$MarginLayoutParams`, which kills the process on the spot and cannot
 * be caught in app code. Before measuring, this host puts every child back on
 * params its parent understands, so that crash can never come back from any
 * direction.
 */
private class WindowHost(context: Context) : FrameLayout(context) {

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        repair(this, 0)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    /**
     * Puts any child that somehow holds WindowManager.LayoutParams back on
     * params its own parent can measure. Only that one case is touched: a child
     * with the right params is left exactly as it is, so this is silent in a
     * healthy layout.
     */
    private fun repair(group: ViewGroup, depth: Int) {
        if (depth > 8) return
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i) ?: continue
            try {
                val lp = child.layoutParams
                if (lp is WindowManager.LayoutParams) {
                    val w = if (lp.width > 0) lp.width else ViewGroup.LayoutParams.MATCH_PARENT
                    val h = if (lp.height > 0) lp.height else ViewGroup.LayoutParams.WRAP_CONTENT
                    val next: ViewGroup.LayoutParams? = when (group) {
                        is LinearLayout -> LinearLayout.LayoutParams(w, h)
                        is FrameLayout -> FrameLayout.LayoutParams(w, h)
                        else -> null
                    }
                    if (next != null) {
                        child.layoutParams = next
                        CrashCatcher.note(
                            context, "창 자식의 레이아웃 파라미터 복구",
                            IllegalStateException(child.javaClass.name)
                        )
                    }
                }
            } catch (t: Throwable) {
                CrashCatcher.note(context, "레이아웃 파라미터 복구", t)
            }
            if (child is ViewGroup) repair(child, depth + 1)
        }
    }
}
