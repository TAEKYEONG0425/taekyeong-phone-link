package com.taekyeong.phonelink

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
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

        fun currentPackage(): String? {
            val s = instance ?: return null
            val rootPkg = try {
                s.rootInActiveWindow?.packageName?.toString()
            } catch (e: Throwable) {
                null
            }
            if (!rootPkg.isNullOrBlank()) return rootPkg
            return try {
                s.windows
                    .firstOrNull { it.isActive && it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                    ?.root?.packageName?.toString()
            } catch (e: Throwable) {
                null
            }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var overlay: OverlayController? = null
    private var lastRefs: List<NodeRef> = emptyList()

    override fun onServiceConnected() {
        super.onServiceConnected()
        Prefs.migrate(this)
        instance = this
        if (overlay == null) overlay = OverlayController(this)
        overlay?.attach()
        AgentEngine.attach(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Events are not used for decisions; the AI reads on demand.
    }

    override fun onInterrupt() {
        // nothing to interrupt: gestures are short lived
    }

    override fun onUnbind(intent: Intent?): Boolean {
        overlay?.detach()
        overlay = null
        AgentEngine.detach()
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        overlay?.detach()
        overlay = null
        AgentEngine.detach()
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun overlayController(): OverlayController? = overlay

    // ---------------------------------------------------------------- reading

    fun readScreen(): Pair<String, List<NodeRef>> {
        val root = try {
            rootInActiveWindow
        } catch (e: Throwable) {
            null
        }
        val pkg = root?.packageName?.toString() ?: currentPackage()
        if (FinanceGuard.gate(this, pkg)) {
            lastRefs = emptyList()
            return Pair("""{"ok":false,"error":"금융 앱이라 열 수 없습니다"}""", emptyList())
        }
        val dm = resources.displayMetrics
        val result = ScreenReader.collect(root, pkg, dm.widthPixels, dm.heightPixels)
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
            Thread.sleep(120L)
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

    fun tap(x: Int, y: Int): Boolean {
        val path = Path()
        path.moveTo(x.toFloat(), y.toFloat())
        return gesture(path, 60L)
    }

    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean {
        val path = Path()
        path.moveTo(x1.toFloat(), y1.toFloat())
        path.lineTo(x2.toFloat(), y2.toFloat())
        return gesture(path, durationMs)
    }

    fun drag(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean =
        swipe(x1, y1, x2, y2, durationMs)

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
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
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

    fun scrollBy(direction: String): Boolean {
        val dm = resources.displayMetrics
        val cx = dm.widthPixels / 2
        val cy = dm.heightPixels / 2
        val dx = (dm.widthPixels * 0.35f).toInt()
        val dy = (dm.heightPixels * 0.35f).toInt()

        val scrollable = try {
            findScrollable(rootInActiveWindow)
        } catch (e: Throwable) {
            null
        }
        if (scrollable != null) {
            val action = when (direction) {
                "up", "left" -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                else -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            }
            if (scrollable.performAction(action)) return true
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

    fun goBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    fun goHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    // ---------------------------------------------------------------- badge

    fun flashBadge() {
        overlay?.flashBadge()
    }
}
