package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 하단 탭과 패널의 배치 시험 (v5.0.1).
 *
 * v5.0.0은 가계부 패널(`budgetPanel`)을 `contentHost` 바깥, 즉 `mainRoot` 세로
 * LinearLayout 의 자식으로 두었다. 그런데 `budgetPanel` 은 `layout_height=match_parent`
 * 라서 헤더 아래 창 끝까지 높이를 다 차지했고, 그 뒤에 놓인 `tabBar`(58dp)가 화면 밖으로
 * 밀려 가계부 탭에서만 하단 탭 다섯(홈허브·업무판·GEMS·가계부·설정)이 보이지 않았다.
 * WebView 도 창 끝을 넘어가 웹의 하단 탭바(요약·내역·고정비·목표·메뉴)가 시스템 제스처
 * 바에 걸려 잘렸다.
 *
 * 그래서 다섯 패널 모두 `contentHost`(weight 1) 안에 들어가고 `tabBar` 는 그 아래
 * 형제로 남아야 한다. 이 시험이 레이아웃 XML 에서 그 구조를 지킨다.
 */
class LayoutStructureTest {

    private val ns = "http://schemas.android.com/apk/res/android"

    private fun layoutFile(): File {
        val candidates = listOf(
            File("src/main/res/layout/activity_main.xml"),
            File("app/src/main/res/layout/activity_main.xml"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("activity_main.xml 을 찾지 못했습니다: ${candidates.map { it.absolutePath }}")
    }

    private fun loadRoot(): Element {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        val doc = factory.newDocumentBuilder().parse(layoutFile())
        return doc.documentElement
    }

    private fun idOf(e: Element): String = e.getAttributeNS(ns, "id")

    private fun childElements(e: Element): List<Element> {
        val out = ArrayList<Element>()
        val nodes = e.childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n is Element) out.add(n)
        }
        return out
    }

    private fun directChild(parent: Element, id: String): Element? =
        childElements(parent).firstOrNull { idOf(it) == "@+id/$id" }

    private fun findById(e: Element, id: String): Element? {
        if (idOf(e) == "@+id/$id") return e
        for (c in childElements(e)) {
            val hit = findById(c, id)
            if (hit != null) return hit
        }
        return null
    }

    private fun parentOf(root: Element, target: Element): Element? {
        for (c in childElements(root)) {
            if (c === target) return root
            val hit = parentOf(c, target)
            if (hit != null) return hit
        }
        return null
    }

    private fun attr(e: Element, name: String): String = e.getAttributeNS(ns, name)

    @Test
    fun `다섯 패널은 모두 contentHost 안에 있다`() {
        val root = loadRoot()
        val found = findById(root, "contentHost")
        assertNotNull("contentHost 가 없습니다", found)
        val contentHost = found!!
        val panels = listOf("webHost", "workspacePanel", "gemsPanel", "budgetPanel", "settingsPanel")
        for (id in panels) {
            val panel = findById(root, id)
            assertNotNull("$id 패널이 없습니다", panel)
            val p = panel!!
            assertEquals("$id 는 contentHost 의 바로 아래 자식이어야 합니다", contentHost, parentOf(root, p))
            assertEquals("$id 는 contentHost 높이를 꽉 채워야 합니다", "match_parent", attr(p, "layout_height"))
        }
    }

    @Test
    fun `budgetPanel 은 mainRoot 가 아니라 contentHost 안에 있다`() {
        val root = loadRoot()
        val mainRoot = findById(root, "mainRoot")!!
        val budgetPanel = findById(root, "budgetPanel")!!
        assertNull("budgetPanel 이 mainRoot 바로 아래에 있으면 tabBar 가 화면 밖으로 밀립니다", directChild(mainRoot, "budgetPanel"))
        assertNotNull("budgetPanel 이 contentHost 바로 아래에 있어야 합니다", directChild(findById(root, "contentHost")!!, "budgetPanel"))
        assertEquals("budgetPanel 의 부모는 contentHost 여야 합니다", "@+id/contentHost",
            idOf(parentOf(root, budgetPanel) ?: error("부모가 없습니다")))
    }

    @Test
    fun `tabBar 는 contentHost 아래 형제로 남고 패널보다 뒤에 있다`() {
        val root = loadRoot()
        val mainRoot = findById(root, "mainRoot")!!
        val kids = childElements(mainRoot)
        val contentIndex = kids.indexOfFirst { idOf(it) == "@+id/contentHost" }
        val tabIndex = kids.indexOfFirst { idOf(it) == "@+id/tabBar" }
        assertTrue("contentHost 가 mainRoot 바로 아래에 있어야 합니다", contentIndex >= 0)
        assertTrue("tabBar 가 mainRoot 바로 아래에 있어야 합니다", tabIndex >= 0)
        assertTrue("tabBar 는 contentHost 뒤에 그려져야 합니다", tabIndex > contentIndex)
        val contentHost = kids[contentIndex]
        assertEquals("contentHost 는 weight 1 로 남는 높이를 받아야 합니다", "1", attr(contentHost, "layout_weight"))
        assertNull("tabBar 는 contentHost 안이 아니라 형제여야 합니다", directChild(contentHost, "tabBar"))
    }

    @Test
    fun `budgetPanel 안에는 40dp 상태 줄과 weight 1 인 budgetWebHost 가 있다`() {
        val root = loadRoot()
        val budgetPanel = findById(root, "budgetPanel")!!
        val host = directChild(budgetPanel, "budgetWebHost")
        assertNotNull("budgetWebHost 가 budgetPanel 바로 아래에 있어야 합니다", host)
        assertEquals("0dp", attr(host!!, "layout_height"))
        assertEquals("1", attr(host, "layout_weight"))
        assertEquals("budgetWebHost 는 budgetPanel 의 마지막 자식이어야 합니다", host, childElements(budgetPanel).last())
    }
}
