package com.taekyeong.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v5.0.4 — GEMS·가계부 `↻` 새로고침 시험.
 *
 * 화면(Activity) 코드는 기기 없는 JUnit 에서 직접 돌리지 못하므로, 두 가지를 잠근다.
 *  1. 수동 새로고침 결과 문구([GemsPanel.refreshFeedback]) — 성공·실패를 사용자가 바로 안다.
 *  2. HTTP 캐시를 끄는 설정(`useCaches=false`·`Cache-Control: no-cache`·`Pragma: no-cache`),
 *     진행 중 누른 ↻ 를 버리지 않는 재시도 표시(`pendingForceRefresh`), 가계부 캐시 비우기
 *     (`clearCache(false)` + `reload()`) 가 소스에 실제로 들어 있는지.
 */
class GemsRefreshTest {

    private fun source(relative: String): String {
        val candidates = listOf(
            File("src/main/java/com/taekyeong/phonelink/$relative"),
            File("app/src/main/java/com/taekyeong/phonelink/$relative"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("소스를 찾지 못했습니다: ${candidates.map { it.absolutePath }}")
        return file.readText(Charsets.UTF_8)
    }

    @Test
    fun `수동 새로고침 성공은 최신 상태를 불러왔습니다로 안내한다`() {
        assertEquals("GEMS 최신 상태를 불러왔습니다", GemsPanel.refreshFeedback(true, null))
        assertEquals("GEMS 최신 상태를 불러왔습니다", GemsPanel.refreshFeedback(true, "무시됨"))
    }

    @Test
    fun `수동 새로고침 실패는 사유를 함께 보여 준다`() {
        assertEquals("GEMS 새로고침 실패 · 응답이 없습니다", GemsPanel.refreshFeedback(false, "응답이 없습니다"))
        assertEquals("GEMS 새로고침 실패 · 사유 미수신", GemsPanel.refreshFeedback(false, null))
        assertEquals("GEMS 새로고침 실패 · 사유 미수신", GemsPanel.refreshFeedback(false, "   "))
    }

    @Test
    fun `GemsApi 는 HTTP 캐시를 쓰지 않고 no-cache 헤더를 보낸다`() {
        val api = source("GemsApi.kt")
        assertTrue(api.contains("useCaches = false"))
        assertTrue(api.contains("setRequestProperty(\"Cache-Control\", \"no-cache\")"))
        assertTrue(api.contains("setRequestProperty(\"Pragma\", \"no-cache\")"))
    }

    @Test
    fun `GEMS 새로고침은 진행 중 요청을 버리지 않고 끝난 뒤 한 번 더 읽는다`() {
        val panel = source("GemsPanel.kt")
        assertTrue(panel.contains("@Volatile\n    private var loading"))
        assertTrue(panel.contains("pendingForceRefresh"))
        assertTrue(panel.contains("if (force) pendingForceRefresh = true"))
        assertTrue(panel.contains("if (again)"))
        assertTrue(panel.contains("\"GEMS 새로고침 중…\""))
        assertTrue(panel.contains("host.gemsToast(refreshFeedback("))
        assertTrue(panel.contains("R.id.btnGemsRefresh"))
    }

    @Test
    fun `가계부 새로고침 버튼은 WebView 캐시를 비우고 현재 주소를 다시 불러온다`() {
        val tab = source("BudgetTab.kt")
        assertTrue(tab.contains("fun refreshFromButton()"))
        assertTrue(tab.contains("w.clearCache(false)"))
        assertTrue(tab.contains("w.reload()"))
        assertTrue(tab.contains("가계부를 새로고침합니다"))
        val main = source("MainActivity.kt")
        assertTrue(main.contains("budgetTab?.refreshFromButton()"))
    }
}
