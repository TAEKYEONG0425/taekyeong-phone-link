package com.taekyeong.phonelink

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject

/** A node the AI saw on the last screen read, addressed by its visible id. */
data class NodeRef(
    val id: Int,
    val label: String,
    val clickable: Boolean,
    val editable: Boolean,
    val node: AccessibilityNodeInfo
)

/**
 * Turns the accessibility node tree into a compact, addressable listing.
 * Only what is visibly on screen is reported, so the AI cannot act on
 * something the owner cannot see.
 *
 * Every entry carries both its centre `xy` and its full `b` =
 * [left, top, right, bottom] in real screen pixels, plus the screen size at the
 * root. A button drawn as an image with no name still gets a rectangle, so the
 * model can tap it either by `click_node` or by `tap_xy` at a point that is
 * certainly inside it.
 *
 * Secrets never leave the phone. A field the platform marks as a password
 * (`isPassword`), and every free-text field on a screen that is about
 * passwords, OTP codes, card numbers or a security keypad, is reported as
 * `[PROTECTED]` — the model learns that a field is there and where it is, never
 * what the owner typed into it. The same detection makes [ScreenShotter] refuse
 * to photograph the screen at all.
 */
object ScreenReader {
    private const val MAX_NODES = 350

    /** Shown in place of anything secret. */
    const val PROTECTED = "[PROTECTED]"

    /**
     * Words that make a whole screen a secret screen: a password/OTP/keypad
     * screen is protected even when its fields don't carry `isPassword` (custom
     * keypads and web login forms often don't).
     */
    private val secretHints = listOf(
        "비밀번호", "패스워드", "password", "passwd",
        "인증번호", "인증 코드", "인증코드", "보안코드", "보안 코드",
        "otp", "one time password", "일회용 비밀번호",
        "보안키패드", "보안 키패드", "보안 키보드", "안전키패드",
        "주민등록번호", "주민번호", "카드번호", "카드 번호",
        "cvc", "cvv", "핀번호", "pin 번호", "공동인증서 비밀번호"
    )

    /** What the last [collect] found: true while a secret screen was in front. */
    @Volatile
    var lastProtected: Boolean = false
        private set

    private fun hintIn(text: String): Boolean {
        if (text.isBlank()) return false
        val t = text.lowercase()
        return secretHints.any { t.contains(it) }
    }

    private fun nodeIsSecret(node: AccessibilityNodeInfo): Boolean {
        // `isPassword` is the platform's own word for "this holds a secret".
        if (node.isPassword) return true
        val cls = node.className?.toString().orEmpty().lowercase()
        if (cls.contains("password")) return true
        if (hintIn(node.text?.toString().orEmpty())) return true
        if (hintIn(node.contentDescription?.toString().orEmpty())) return true
        if (hintIn(node.hintText?.toString().orEmpty())) return true
        return false
    }

    /**
     * True when the screen in front is a password/OTP/keypad screen. Walking
     * stops at the first hit, so this is cheap enough to run before every
     * screenshot.
     */
    fun isSensitive(root: AccessibilityNodeInfo?): Boolean {
        if (root == null) return false
        var seen = 0

        fun walk(node: AccessibilityNodeInfo?): Boolean {
            if (node == null || seen >= MAX_NODES) return false
            seen++
            if (node.isVisibleToUser && nodeIsSecret(node)) return true
            for (i in 0 until node.childCount) {
                if (walk(node.getChild(i))) return true
            }
            return false
        }

        val hit = try {
            walk(root)
        } catch (e: Throwable) {
            false
        }
        return hit
    }

    fun collect(
        root: AccessibilityNodeInfo?,
        pkg: String?,
        screenW: Int,
        screenH: Int
    ): Pair<String, List<NodeRef>> {
        val refs = ArrayList<NodeRef>()
        val nodes = JSONArray()

        if (root == null) {
            lastProtected = false
            val o = JSONObject()
            o.put("ok", false)
            o.put("error", "화면을 읽을 수 없습니다 (잠금 또는 접근성 연결 끊김)")
            return Pair(o.toString(), refs)
        }

        val protectedScreen = isSensitive(root)
        lastProtected = protectedScreen

        val rect = Rect()
        val screen = Rect(0, 0, screenW, screenH)
        var id = 0

        fun consider(node: AccessibilityNodeInfo) {
            if (id >= MAX_NODES) return
            if (!node.isVisibleToUser) return
            val secret = node.isPassword || (protectedScreen && node.isEditable)
            val rawText = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val text = if (secret && rawText.isNotEmpty()) PROTECTED else rawText
            val shownDesc = if (secret && desc.isNotEmpty()) PROTECTED else desc
            val interesting = text.isNotEmpty() || shownDesc.isNotEmpty() ||
                node.isClickable || node.isEditable || node.isScrollable || node.isCheckable
            if (!interesting) return
            node.getBoundsInScreen(rect)
            // A node whose rectangle lies entirely outside the screen is not
            // something the owner is looking at.
            if (rect.isEmpty || !Rect.intersects(rect, screen)) return
            id += 1
            val label = if (text.isNotEmpty()) text else shownDesc
            val o = JSONObject()
            o.put("id", id)
            if (label.isNotEmpty()) o.put("text", label.take(120))
            o.put("cls", (node.className?.toString() ?: "").substringAfterLast('.'))
            if (node.isClickable) o.put("clickable", true)
            if (node.isEditable) o.put("editable", true)
            if (secret) o.put("protected", true)
            if (node.isScrollable) o.put("scrollable", true)
            if (node.isCheckable) o.put("checked", node.isChecked)
            o.put("b", JSONArray().put(rect.left).put(rect.top).put(rect.right).put(rect.bottom))
            o.put("xy", JSONArray().put(rect.centerX()).put(rect.centerY()))
            nodes.put(o)
            refs.add(NodeRef(id, label, node.isClickable, node.isEditable, node))
        }

        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || id >= MAX_NODES) return
            consider(node)
            val count = node.childCount
            for (i in 0 until count) {
                if (id >= MAX_NODES) return
                walk(node.getChild(i))
            }
        }

        walk(root)

        val out = JSONObject()
        out.put("ok", true)
        out.put("package", pkg ?: "")
        out.put("screen", JSONArray().put(screenW).put(screenH))
        out.put("count", refs.size)
        if (protectedScreen) {
            out.put("protected", true)
            out.put(
                "protected_note",
                "비밀번호·OTP·보안키패드 화면입니다. 입력값은 ${PROTECTED}로 가려지고 " +
                    "이 화면의 스크린샷은 찍지 않습니다. 주인이 직접 입력해야 하는 단계입니다."
            )
        }
        if (refs.size >= MAX_NODES) out.put("truncated", true)
        out.put("nodes", nodes)
        return Pair(out.toString(), refs)
    }
}
