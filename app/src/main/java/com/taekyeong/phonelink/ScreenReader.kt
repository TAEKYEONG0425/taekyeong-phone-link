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
     * Words that name a secret inside an input field: a password/OTP/card field
     * is protected even when it doesn't carry `isPassword` (web login forms and
     * custom fields often don't). They only count on an editable field, so a
     * chat message or a shop's "비밀번호 찾기" link never closes the lens.
     */
    private val secretHints = listOf(
        "비밀번호", "패스워드", "password", "passwd",
        "인증번호", "인증 코드", "인증코드", "보안코드", "보안 코드",
        "otp", "one time password", "일회용 비밀번호",
        "주민등록번호", "주민번호", "카드번호", "카드 번호",
        "cvc", "cvv", "핀번호", "pin 번호", "공동인증서 비밀번호"
    )

    /**
     * A security keypad drawn by the app itself (banking and card apps do this)
     * makes the whole screen a secret screen, wherever its name appears.
     */
    private val keypadHints = listOf(
        "보안키패드", "보안 키패드", "안전키패드", "안전 키패드",
        "보안 키보드", "보안키보드", "보안 자판", "security keypad", "secure keypad"
    )

    /** What the last [collect] found: true while a secret screen was in front. */
    @Volatile
    var lastProtected: Boolean = false
        private set

    private fun hintIn(text: String, words: List<String> = secretHints): Boolean {
        if (text.isBlank()) return false
        val t = text.lowercase()
        return words.any { t.contains(it) }
    }

    /** The platform's own word for a password field: its class says so. */
    private fun classIsPassword(node: AccessibilityNodeInfo): Boolean {
        val cls = try {
            node.className?.toString().orEmpty().lowercase()
        } catch (e: Throwable) {
            ""
        }
        return cls.contains("password")
    }

    /** The node's own words: what it shows, what it is called, what it hints. */
    private fun textOf(node: AccessibilityNodeInfo): String = try {
        node.text?.toString().orEmpty() + " " +
            node.contentDescription?.toString().orEmpty() + " " +
            node.hintText?.toString().orEmpty()
    } catch (e: Throwable) {
        ""
    }

    /**
     * True when this one field holds a secret: the platform flags it, its class
     * is a password field, or it is an editable box whose own name says
     * password/OTP/card/CVC.
     */
    fun isSecretField(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false
        return try {
            when {
                node.isPassword -> true
                classIsPassword(node) -> true
                node.isEditable -> hintIn(textOf(node))
                else -> false
            }
        } catch (e: Throwable) {
            false
        }
    }

    /**
     * True when this node is a reason to treat the whole screen as secret.
     * Ordinary guidance text ("비밀번호 찾기", "인증번호 다시 받기", a chat line
     * about a password) is not: only an input field that names a secret, a
     * platform password field, or an on-screen security keypad counts.
     */
    private fun nodeIsSecret(node: AccessibilityNodeInfo): Boolean {
        try {
            if (node.isPassword) return true
            if (classIsPassword(node)) return true
            // A custom keypad is a keyboard drawn by the app; its name is the
            // only thing that gives it away, and it is never an input field.
            if (hintIn(textOf(node), keypadHints)) return true
            if (node.isEditable && hintIn(textOf(node))) return true
        } catch (e: Throwable) {
            return false
        }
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
        // A label already listed at the same rectangle (a text view and the
        // wrapper that repeats it) is not listed twice.
        val seenBoxes = HashSet<String>()

        fun consider(node: AccessibilityNodeInfo) {
            if (id >= MAX_NODES) return
            if (!node.isVisibleToUser) return
            val secret = node.isPassword || (protectedScreen && node.isEditable)
            val rawText = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val text = if (secret && rawText.isNotEmpty()) PROTECTED else rawText
            val shownDesc = if (secret && desc.isNotEmpty()) PROTECTED else desc
            // An empty layout that can be neither pressed, typed into, scrolled
            // nor checked says nothing to the model; listing it only makes the
            // screen JSON longer to build, send and read. Only a node with a
            // word of its own or one of those handles is worth a line.
            val meaningful = text.isNotEmpty() || shownDesc.isNotEmpty()
            val interactive = node.isClickable || node.isEditable ||
                node.isScrollable || node.isCheckable
            if (!meaningful && !interactive) return
            node.getBoundsInScreen(rect)
            // A node whose rectangle lies entirely outside the screen is not
            // something the owner is looking at, and a sliver is not a target.
            if (rect.isEmpty || !Rect.intersects(rect, screen)) return
            if (rect.width() < 2 || rect.height() < 2) return
            val label = if (text.isNotEmpty()) text else shownDesc
            val boxKey = label + "|" + rect.left + "," + rect.top + "," +
                rect.right + "," + rect.bottom
            if (label.isNotEmpty() && !seenBoxes.add(boxKey)) return
            id += 1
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
