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
 * 업무판 방 카드 AI 오피스 미리보기 배치 시험 (v5.0.6).
 *
 * 카드 가운데 대화 미리보기(`roomScroll`)가 AI 오피스 WebView 컨테이너
 * (`roomOfficeHost`, 폭에 따라 높이가 바뀐다)로 바뀌면서도 머리(`↻`·`↗`)와 아래 입력창(`보내기 ↑`)은
 * 그대로 남았는지 XML에서 확인한다.
 */
class OfficeCardLayoutTest {

    private val ns = "http://schemas.android.com/apk/res/android"

    private fun layoutFile(name: String): File {
        val candidates = listOf(
            File("src/main/res/layout/$name"),
            File("app/src/main/res/layout/$name"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("$name 을 찾지 못했습니다: ${candidates.map { it.absolutePath }}")
    }

    private fun load(name: String): Element {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        return factory.newDocumentBuilder().parse(layoutFile(name)).documentElement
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
    fun `방 카드 가운데는 폭에 맞춰 키가 바뀌는 AI 오피스 WebView 컨테이너다`() {
        val root = load("item_room_card.xml")
        val host = findById(root, "roomOfficeHost")
        assertNotNull("roomOfficeHost 가 있어야 합니다", host)
        assertEquals("match_parent", attr(host!!, "layout_width"))
        // v5.0.11: 첫 레이아웃 전 기본값은 최소 높이 220dp — 실제 폭이 정해지면
        // MainActivity.bindCardOfficeHeight 가 OfficeWeb.cardHeightDp(폭) 로 다시 맞춘다.
        assertEquals("220dp", attr(host, "layout_height"))
        assertEquals("기본 높이는 OfficeWeb.MIN_HEIGHT_DP 와 같아야 합니다", "${OfficeWeb.MIN_HEIGHT_DP}dp", attr(host, "layout_height"))
        assertEquals("roomOfficeHost 는 cardRoot 바로 아래에 있어야 합니다", root, parentOf(root, host))

        val fallback = findById(root, "tvOfficeFallback")
        assertNotNull("불러오는 중·실패 안내(tvOfficeFallback)가 있어야 합니다", fallback)
        assertEquals("안내 문구는 roomOfficeHost 안에 있어야 합니다", host, parentOf(root, fallback!!))

        assertNull("기존 대화 미리보기 roomScroll 은 남아 있지 않아야 합니다", findById(root, "roomScroll"))
        assertNull("기존 대화 미리보기 roomChat 은 남아 있지 않아야 합니다", findById(root, "roomChat"))
    }

    @Test
    fun `기존 카드 요소는 그대로 남는다 - 머리·전체화면 진입·입력창`() {
        val root = load("item_room_card.xml")
        for (id in listOf(
            "roomHeader", "tvRoomAvatar", "tvRoomName", "btnRoomRefresh", "btnRoomOpen",
            "tvRoomTask", "roomBadges", "etRoomDraft", "btnRoomSend"
        )) {
            assertNotNull("$id 가 있어야 합니다", findById(root, id))
        }
        assertEquals("보내기 ↑", attr(findById(root, "btnRoomSend")!!, "text"))
        assertEquals("↗", attr(findById(root, "btnRoomOpen")!!, "text"))

        // 미리보기(roomOfficeHost)는 머리 뒤, 입력창 앞에 있다.
        val kids = childElements(root)
        val hostIndex = kids.indexOfFirst { idOf(it) == "@+id/roomOfficeHost" }
        val headerIndex = kids.indexOfFirst { idOf(it) == "@+id/roomHeader" }
        assertTrue("roomOfficeHost 가 roomHeader 뒤에 있어야 합니다", hostIndex > headerIndex)
        val inputIndex = kids.indexOfFirst { c -> findById(c, "etRoomDraft") != null }
        assertTrue("roomOfficeHost 가 입력창 앞에 있어야 합니다", hostIndex < inputIndex)
    }

    @Test
    fun `설정 화면 하단 표기는 v5_0_12 이고 버전 코드는 64다`() {
        val root = load("activity_main.xml")
        val found = StringBuilder()
        fun walk(e: Element) {
            if (idOf(e).isEmpty() && attr(e, "text").contains("taekyeong-phone-link")) {
                found.append(attr(e, "text"))
            }
            for (c in childElements(e)) walk(c)
        }
        walk(root)
        assertTrue("v5.0.12 · taekyeong-phone-link 표기가 있어야 합니다: $found", found.contains("v5.0.12 · taekyeong-phone-link"))
        assertEquals(64, LinkongVersion.CODE)
        assertEquals("5.0.12", LinkongVersion.NAME)
    }
}
