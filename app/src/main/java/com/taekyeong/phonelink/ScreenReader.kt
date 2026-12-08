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
 */
object ScreenReader {
    private const val MAX_NODES = 350

    fun collect(
        root: AccessibilityNodeInfo?,
        pkg: String?,
        screenW: Int,
        screenH: Int
    ): Pair<String, List<NodeRef>> {
        val refs = ArrayList<NodeRef>()
        val nodes = JSONArray()

        if (root == null) {
            val o = JSONObject()
            o.put("ok", false)
            o.put("error", "화면을 읽을 수 없습니다 (잠금 또는 접근성 연결 끊김)")
            return Pair(o.toString(), refs)
        }

        val rect = Rect()
        val screen = Rect(0, 0, screenW, screenH)
        var id = 0

        fun consider(node: AccessibilityNodeInfo) {
            if (id >= MAX_NODES) return
            if (!node.isVisibleToUser) return
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val interesting = text.isNotEmpty() || desc.isNotEmpty() ||
                node.isClickable || node.isEditable || node.isScrollable || node.isCheckable
            if (!interesting) return
            node.getBoundsInScreen(rect)
            // A node whose rectangle lies entirely outside the screen is not
            // something the owner is looking at.
            if (rect.isEmpty || !Rect.intersects(rect, screen)) return
            id += 1
            val label = if (text.isNotEmpty()) text else desc
            val o = JSONObject()
            o.put("id", id)
            if (label.isNotEmpty()) o.put("text", label.take(120))
            o.put("cls", (node.className?.toString() ?: "").substringAfterLast('.'))
            if (node.isClickable) o.put("clickable", true)
            if (node.isEditable) o.put("editable", true)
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
        if (refs.size >= MAX_NODES) out.put("truncated", true)
        out.put("nodes", nodes)
        return Pair(out.toString(), refs)
    }
}
