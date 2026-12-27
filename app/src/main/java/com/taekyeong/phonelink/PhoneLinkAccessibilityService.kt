package com.taekyeong.phonelink

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The hands and eyes. It answers only through the methods below, each of which
 * is reachable from ToolExecutor after the gate and the finance guard passed.
 */
class PhoneLinkAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: PhoneLinkAccessibilityService? = null
            private set

        /**
         * The package of the app the owner is actually on. Our own floating
         * panel is skipped: while it holds the focus, this still answers with
         * the app underneath it, so a read or a press is never refused just
         * because the chat is open.
         */
        fun currentPackage(): String? = instance?.frontApp()?.pkg
    }

    private val main = Handler(Looper.getMainLooper())
    private var overlay: OverlayController? = null
    private var lastRefs: List<NodeRef> = emptyList()

    override fun onServiceConnected() {
        super.onServiceConnected()
        // Nothing in this method may throw: an exception here closes the whole
        // process — the settings screen the owner may be looking at included —
        // and the system then restarts the service, so the app would die again
        // and again a second after it opens. Each step stands alone.
        try {
            Prefs.migrate(this)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "서비스 설정 이전", t)
        }
        instance = this
        try {
            if (overlay == null) overlay = OverlayController(this)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "오버레이 준비", t)
            overlay = null
        }
        try {
            overlay?.attach()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "오버레이 붙이기", t)
        }
        try {
            AgentEngine.attach(this)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "AI 연결", t)
        }
        // 홈허브 릴레이 (v4.3.0): 명령을 3~5초마다 가져와 이 서비스의 손으로 실행하고
        // 결과를 돌려준다. 주소·키·스위치가 없으면 스레드는 조용히 잠자기만 한다.
        try {
            HomeHubRelayClient.start(this)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "홈허브 릴레이", t)
        }
        // 원격 폰유즈 (v5.0.14): 금콩 채팅이 넣어 둔 폰 조작 단계를 4초마다 가져와
        // 기존 도구로 실행한다. 스위치가 꺼져 있으면(기본) 조용히 잠자기만 한다.
        try {
            PhoneUseClient.start(this)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "원격 폰유즈", t)
        }
        try {
            registerScreenOff()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "화면 꺼짐 감시", t)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Events are not used for decisions; the AI reads on demand.
    }

    override fun onInterrupt() {
        // nothing to interrupt: gestures are short lived
    }

    override fun onUnbind(intent: Intent?): Boolean {
        shutdown()
        return try {
            super.onUnbind(intent)
        } catch (t: Throwable) {
            false
        }
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    /** Lets go of every window and job exactly once, and never throws. */
    private fun shutdown() {
        try {
            unregisterScreenOff()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "감시 해제", t)
        }
        try {
            overlay?.detach()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "오버레이 정리", t)
        }
        overlay = null
        try {
            HomeHubRelayClient.stop()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "홈허브 릴레이 정리", t)
        }
        try {
            PhoneUseClient.stop()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "원격 폰유즈 정리", t)
        }
        try {
            AgentEngine.detach()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "AI 정리", t)
        }
        if (instance === this) instance = null
    }

    // ------------------------------------------------------ screen going dark

    /**
     * The screen going dark rests the pet animation and the room watch to save
     * battery; the control permission itself stays as the owner left it. On the
     * Fold's cover screen this is the usual state while the phone sits in a
     * pocket, and v4 does not take the assistant away for it.
     */
    private val screenPower = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> overlay?.onScreenOff()
                Intent.ACTION_SCREEN_ON -> overlay?.onScreenOn()
            }
        }
    }

    private var screenOffOn = false

    private fun registerScreenOff() {
        if (screenOffOn) return
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
            // Android 13/14 ask every receiver to declare whether other apps
            // may reach it. These two actions are the system's own, and saying
            // "not exported" explicitly is what a targetSdk 34 service does.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenPower, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(screenPower, filter)
            }
            screenOffOn = true
        } catch (e: Throwable) {
            // the service is going away; nothing to watch
            CrashCatcher.note(this, "화면 꺼짐 수신 등록", e)
        }
    }

    private fun unregisterScreenOff() {
        if (!screenOffOn) return
        try {
            unregisterReceiver(screenPower)
        } catch (e: Throwable) {
            // already unregistered
        }
        screenOffOn = false
    }

    fun overlayController(): OverlayController? = overlay

    // ------------------------------------------------------- what is in front

    /** A screen worth reading: the root it hangs from and the package that owns it. */
    class Front(val root: AccessibilityNodeInfo?, val pkg: String?)

    private fun ownPackage(): String = applicationContext.packageName

    /**
     * The app window under our own overlay.
     *
     * The badge, the bubble and the chat panel float over the screen, and
     * whichever of them holds the focus is what the service reports as
     * `rootInActiveWindow`. That is not what the owner is looking at, and it is
     * not what the AI must press. So when the root belongs to this app, the
     * window list is searched for a visible application window of another
     * package — the app the panel was opened over — and its root is used
     * instead. Only when no other app is visible (the settings screen alone in
     * front) does the answer stay our own window.
     */
    /**
     * The window the owner is actually looking at while our own window is the
     * active one.
     *
     * Our badge, bubble and chat panel are `TYPE_APPLICATION_OVERLAY` windows
     * of this package, and the settings screen is this package's activity; both
     * are skipped. So is the keyboard, and systemui's own chrome: the AI works
     * on the app, not on the keys it is typing with. What is left, in window
     * order from the top, is the app itself or whatever sits on top of it — a
     * permission dialog of `com.android.permissioncontroller`, the share sheet,
     * a dialog of another app — and that is what is read and pressed. The old
     * version only looked at `TYPE_APPLICATION`, so a permission popup or a
     * share sheet was invisible to it and the press underneath did nothing.
     *
     * When this app's own activity (the settings screen) is the active window,
     * no app of the owner's is underneath it, and the answer stays as it was:
     * the caller sees our own package and says so.
     */
    private fun appWindowBelow(): Front? {
        val ws = try {
            windows
        } catch (e: Throwable) {
            null
        } ?: return null

        // The settings screen in front: there is no app of the owner's under it.
        for (w in ws) {
            try {
                if (!w.isActive) continue
                if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val r = w.root ?: continue
                if (r.packageName?.toString() == ownPackage()) return null
            } catch (e: Throwable) {
                // A window can vanish between being listed and being read.
            }
        }

        for (w in ws) {
            try {
                val r = w.root ?: continue
                val p = r.packageName?.toString().orEmpty()
                if (p.isEmpty() || p == ownPackage()) continue
                if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue
                if (w.type == AccessibilityWindowInfo.TYPE_SYSTEM && p.startsWith("com.android.systemui")) continue
                if (!r.isVisibleToUser) continue
                return Front(r, p)
            } catch (e: Throwable) {
                // A window can vanish between being listed and being read.
            }
        }
        return null
    }

    /**
     * The screen the owner is on, with our own window used only as the last
     * resort.
     */
    fun frontApp(): Front {
        val root = try {
            rootInActiveWindow
        } catch (e: Throwable) {
            null
        }
        val pkg = try {
            root?.packageName?.toString()
        } catch (e: Throwable) {
            null
        }
        if (!pkg.isNullOrBlank() && pkg != ownPackage()) return Front(root, pkg)
        appWindowBelow()?.let { return it }
        return Front(root, pkg)
    }

    // ---------------------------------------------------------------- reading

    fun readScreen(): Pair<String, List<NodeRef>> {
        val front = frontApp()
        val pkg = front.pkg
        if (FinanceGuard.gate(this, pkg)) {
            lastRefs = emptyList()
            return Pair("""{"ok":false,"error":"금융 앱이라 열 수 없습니다"}""", emptyList())
        }
        val dm = resources.displayMetrics
        val result = ScreenReader.collect(front.root, pkg, dm.widthPixels, dm.heightPixels)
        lastRefs = result.second
        return result
    }

    /**
     * A frame of what the owner sees right now, for the model's eyes.
     *
     * Nothing is captured unless every gate is open: the owner unlocked with
     * biometrics, the eye switch is on, no stop is in force, and the app in
     * front is not a finance app — the guard comes before the lens, so a bank
     * screen is never turned into an image. Our own overlay is hidden for the
     * instant of the capture so the panel cannot cover the thing being read,
     * and it comes back exactly as it was.
     */
    fun captureForVision(): ScreenShot? {
        if (!Gate.canRead(this)) return null
        if (FinanceGuard.gate(this, currentPackage())) return null
        val ov = overlay
        ov?.hideForCapture()
        return try {
            // One frame is enough for the INVISIBLE windows to finish drawing
            // out of the composition before the display is captured.
            Thread.sleep(20L)
            ScreenShotter.capture(this)
        } catch (e: Throwable) {
            null
        } finally {
            ov?.showAfterCapture()
        }
    }

    fun nodeById(id: Int): NodeRef? = lastRefs.firstOrNull { it.id == id }

    fun findRefsByText(text: String, exact: Boolean): List<NodeRef> {
        val t = text.trim()
        if (t.isEmpty()) return emptyList()
        if (lastRefs.isEmpty()) readScreen()
        return lastRefs.filter {
            it.label.equals(t, ignoreCase = true) ||
                (!exact && it.label.contains(t, ignoreCase = true))
        }
    }

    // ---------------------------------------------------------------- gestures

    private fun gesture(path: Path, durationMs: Long): Boolean {
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs.coerceIn(30L, 3000L))
        val description = GestureDescription.Builder().addStroke(stroke).build()
        val latch = CountDownLatch(1)
        var done = false
        val ok = dispatchGesture(
            description,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    done = true
                    latch.countDown()
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    done = false
                    latch.countDown()
                }
            },
            main
        )
        if (!ok) return false
        try {
            latch.await(2500, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        return done
    }

    fun tap(x: Int, y: Int): Boolean = withOverlayOutOfTheWay {
        overlay?.petWorkAt(x, y)
        val path = Path()
        path.moveTo(x.toFloat(), y.toFloat())
        gesture(path, 60L)
    }

    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean =
        withOverlayOutOfTheWay {
            val path = Path()
            path.moveTo(x1.toFloat(), y1.toFloat())
            path.lineTo(x2.toFloat(), y2.toFloat())
            gesture(path, durationMs)
        }

    fun drag(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean =
        swipe(x1, y1, x2, y2, durationMs)

    /**
     * Runs a touch gesture with our own windows out of its way.
     *
     * The panel floats over the app, and a tap or swipe whose point lands on it
     * is taken by the panel — the app underneath never sees it, so the AI's
     * press does nothing at all. For the length of the gesture the badge, the
     * bubble and the panel are made not-touchable, and each is put back with
     * the flags it had before.
     */
    private fun <T> withOverlayOutOfTheWay(block: () -> T): T {
        val ov = overlay ?: return block()
        // Neither half of this may keep the gesture from going out or leave a
        // window unable to be touched; the overlay also queues its own restore.
        try {
            ov.hideForTouch()
        } catch (e: Throwable) {
            // the gesture still goes out
        }
        return try {
            block()
        } finally {
            try {
                ov.showAfterTouch()
            } catch (e: Throwable) {
                // the queued safety restore puts the flags back
            }
        }
    }

    fun clickNode(ref: NodeRef): Boolean {
        var node: AccessibilityNodeInfo? = ref.node
        var guard = 0
        while (node != null && guard < 6) {
            if (node.isClickable) {
                if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            }
            node = try {
                node.parent
            } catch (e: Throwable) {
                null
            }
            guard++
        }
        val r = Rect()
        ref.node.getBoundsInScreen(r)
        if (r.width() <= 0 || r.height() <= 0) return false
        overlay?.petWorkAt(r.centerX(), r.centerY())
        return tap(r.centerX(), r.centerY())
    }

    fun setTextAt(id: Int, text: String): Boolean {
        var ref = nodeById(id)
        if (ref == null) {
            readScreen()
            ref = nodeById(id)
        }
        val node = ref?.node ?: return false
        val target = if (node.isEditable) node else findEditableIn(node) ?: node
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle()
        args.putCharSequence(
            AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
            text
        )
        try {
            if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true
        } catch (e: Throwable) {
            // the node went away; the clipboard path cannot do worse
        }
        // Web views and some custom boxes answer false to ACTION_SET_TEXT. The
        // platform's own paste then does the same job. A password or OTP field
        // never goes through the clipboard.
        if (ScreenReader.isSecretField(target)) return false
        return pasteInto(target, text)
    }

    /**
     * Types by pasting: the text is put on the clipboard, the field is told to
     * paste, and the owner's own clipboard is put back a moment later — only if
     * the app left it as it was.
     */
    private fun pasteInto(target: AccessibilityNodeInfo, text: String): Boolean {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        val previous = try {
            cm.primaryClip
        } catch (e: Throwable) {
            null
        }
        try {
            cm.setPrimaryClip(ClipData.newPlainText("금콩 입력", text))
        } catch (e: Throwable) {
            return false
        }
        val pasted = try {
            target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        } catch (e: Throwable) {
            false
        }
        if (previous != null) {
            main.postDelayed({
                try {
                    val now = cm.primaryClip?.takeIf { it.itemCount > 0 }
                        ?.getItemAt(0)?.text?.toString()
                    if (now == text) cm.setPrimaryClip(previous)
                } catch (e: Throwable) {
                    // the clipboard already changed or is gone; leave it alone
                }
            }, 1200L)
        }
        return pasted
    }

    private fun findEditableIn(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findEditableIn(child)
            if (found != null) return found
        }
        return null
    }

    fun findScrollable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isScrollable) return node
        for (i in 0 until node.childCount) {
            val found = findScrollable(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    /**
     * Scrolls the screen the way a finger would.
     *
     * A page often keeps several scrollable views, and the tree offers the one
     * nearest the top first — a banner strip or a category chip row. Scrolling
     * that one does nothing the owner can see, which is why a page used to sit
     * still while the AI reported it had scrolled. So for up/down only a
     * scrollable that covers a real part of the screen (30% of its height) is
     * used, the tallest first; when there is none, the screen is swiped. Left
     * and right are the same rule on width.
     */
    fun scrollBy(direction: String): Boolean {
        val dm = resources.displayMetrics
        val screenW = dm.widthPixels
        val screenH = dm.heightPixels
        val cx = screenW / 2
        val cy = screenH / 2
        val dx = (screenW * 0.35f).toInt()
        val dy = (screenH * 0.35f).toInt()
        val vertical = direction == "up" || direction == "down"

        val root = try {
            rootInActiveWindow
        } catch (e: Throwable) {
            null
        }
        val candidates = ArrayList<Pair<AccessibilityNodeInfo, Rect>>()
        collectScrollables(root, Rect(0, 0, screenW, screenH), candidates, 0)

        val target = if (vertical) {
            candidates
                .filter { it.second.height() >= screenH * 0.30f }
                .maxByOrNull { it.second.height() }
        } else {
            candidates
                .filter { it.second.width() >= screenW * 0.30f }
                .maxByOrNull { it.second.width() }
        }

        if (target != null) {
            val action = when (direction) {
                "up", "left" -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                else -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            }
            try {
                if (target.first.performAction(action)) return true
                // Some lists only advertise the other direction.
                val other = if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) {
                    AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                } else {
                    AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                }
                if (target.first.performAction(other)) return true
            } catch (e: Throwable) {
                // the view went away; the gesture below still works
            }
        }

        return when (direction) {
            // "down" reveals the content below: the finger moves up.
            "down" -> swipe(cx, cy + dy, cx, cy - dy, 300L)
            "up" -> swipe(cx, cy - dy, cx, cy + dy, 300L)
            "left" -> swipe(cx + dx, cy, cx - dx, cy, 300L)
            "right" -> swipe(cx - dx, cy, cx + dx, cy, 300L)
            else -> false
        }
    }

    /** Every scrollable view on screen, with the box it covers. */
    private fun collectScrollables(
        node: AccessibilityNodeInfo?,
        screen: Rect,
        out: MutableList<Pair<AccessibilityNodeInfo, Rect>>,
        depth: Int
    ) {
        if (node == null || depth > 60 || out.size >= 40) return
        try {
            if (node.isScrollable) {
                val r = Rect()
                node.getBoundsInScreen(r)
                if (!r.isEmpty && Rect.intersects(r, screen)) out.add(node to r)
            }
        } catch (e: Throwable) {
            return
        }
        val count = try {
            node.childCount
        } catch (e: Throwable) {
            0
        }
        for (i in 0 until count) {
            collectScrollables(node.getChild(i), screen, out, depth + 1)
        }
    }

    fun goBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    fun goHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    // ---------------------------------------------------------------- badge

    fun flashBadge() {
        overlay?.flashBadge()
    }
}
