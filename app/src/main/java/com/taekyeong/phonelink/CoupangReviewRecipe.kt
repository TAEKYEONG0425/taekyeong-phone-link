package com.taekyeong.phonelink

import android.content.Context
import android.graphics.Rect
import org.json.JSONArray
import org.json.JSONObject

/**
 * 금콩 내장 원탭 **쿠팡 빈 리뷰 채우기** 보조 레시피 (v5.1.0).
 *
 * 어머니 계정의 쿠팡 `작성한 리뷰` 목록에는 **별점만 찍히고 본문이 비어 있는 리뷰**가
 * 섞여 있다. 서버·LLM 왕복 없이 이 폰 안에서 바로, 한 건씩:
 * `편집하기 → 입력칸 → 담백한 기본 구매·배송 만족 문구 → 확인 → 편집완료` 를 실행한다.
 *
 * 조건과 안전:
 * - 지금 앞 앱이 `com.coupang.mobile` 이고, 화면이 **`작성한 리뷰` 목록**일 때만 돈다.
 * - 이미 본문이 있거나(5자 이상) 사진이 붙은 리뷰는 건드리지 않는다(50자 이상은 당연히 패스).
 * - 문구는 상품명 기반 — 한 줄 요약은 **30자 이하·쉼표 사용·가운뎃점 금지**, 본문은 허위
 *   실사용을 쓰지 않는 담백한 구매·배송 만족 문구다([phrase]).
 * - 금융 앱([FinanceGuard])·비밀 화면(`[PROTECTED]`)·알 수 없는 화면·일시정지·다른 작업이
 *   보이거나 주인이 **중지**를 누르면 즉시 안전하게 멈춘다.
 *
 * 순수한 부분(문구 생성·후보 탐지·화면 판정)은 [CoupangReviewRecipeTest] 가 기기 없이
 * 검증하고, 안드로이드·접근성 호출은 [runLoop] 에만 있다.
 */
object CoupangReviewRecipe {

    /** 이 레시피가 손대는 앱. */
    const val PACKAGE = "com.coupang.mobile"

    /** 목록 화면에서 리뷰를 여는 버튼 이름. */
    const val EDIT_BUTTON = "편집하기"

    /** 편집 화면에서 저장을 마치는 버튼 이름(예: `상품평 편집완료`). */
    const val SAVE_BUTTON = "편집완료"

    /** 한 줄 요약 길이 상한. */
    const val SUMMARY_MAX = 30

    /** 이 길이 이상의 본문 글은 이미 쓴 리뷰로 보고 건드리지 않는다. */
    const val MIN_BODY_CHARS = 5

    /** 쉼표 뒤에 붙는 짧은 꼬리 — 가운뎃점을 쓰지 않는다. */
    private const val SUMMARY_TAIL = "배송 빠르고 만족해요"

    /** 안전하게 멈추는 기준 — 목록을 이만큼 내려도 빈 리뷰가 없으면 끝낸다. */
    private const val MAX_SCROLLS = 12

    private val DATE_RE = Regex("^\\d{4}\\.\\d{2}\\.\\d{2}$")
    private val RATING_RE = Regex("^[★☆ ]*\\d+(\\.\\d+)?(점)?$")

    private val NOISE_WORDS = setOf(
        "편집하기", "삭제", "신고", "도움돼요", "사진", "동영상", "더보기", "접기", "맨위로",
        "리뷰", "상품평", "구매평", "쿠팡", "확인", "취소", "저장", "수정", "리뷰 관리", "상품 리뷰"
    )
    private val NOISE_PREFIXES = listOf("판매자", "별점", "★", "도움", "신고", "사진", "동영상")

    /** 화면에 보인 항목 하나 — 접근성 노드에서 기기 없이 다룰 수 있는 만큼만 옮긴 것. */
    data class Item(
        val text: String,
        val cls: String = "",
        val clickable: Boolean = false,
        val editable: Boolean = false,
        val checkable: Boolean = false,
        val checked: Boolean = false,
        val w: Int = 0,
        val h: Int = 0,
        val x: Int = 0,
        val y: Int = 0
    )

    /** 본문이 비어 있는(별점만 있는) 리뷰 카드 — [index] 는 그 카드의 `편집하기` 항목 번호. */
    data class Candidate(val index: Int, val title: String)

    /** 한 건에 넣을 글 — 한 줄 요약 + 본문. */
    data class Phrase(val summary: String, val body: String) {
        val text: String get() = summary + "\n" + body
    }

    // ------------------------------------------------------------- 문구 생성

    /** 상품명에서 문구에 넣을 짧은 이름 — 괄호·가운뎃점·줄바꿈을 걷어낸다. */
    fun shortName(productTitle: String): String {
        var s = productTitle
            .replace(Regex("\\([^)]*\\)"), " ")
            .replace('·', ' ')
            .replace('•', ' ')
            .replace('[', ' ')
            .replace(']', ' ')
            .replace('|', ' ')
            .replace(',', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
        s = s.trim { !it.isLetterOrDigit() && it != ' ' }
        if (s.length > 16) s = s.take(16).trim()
        return s
    }

    /**
     * 한 줄 요약 — `상품명, 배송 빠르고 만족해요`.
     * 쉼표를 쓰고 가운뎃점은 쓰지 않으며 **30자 이하**다([SUMMARY_MAX]).
     */
    fun summaryOf(productTitle: String): String {
        val tail = SUMMARY_TAIL
        var name = shortName(productTitle).ifEmpty { "주문 상품" }
        val room = SUMMARY_MAX - (", ".length + tail.length)
        if (name.length > room) name = name.take(room).trim()
        if (name.isEmpty()) return tail
        return "$name, $tail".take(SUMMARY_MAX).trim()
    }

    /** 본문 — 담백하고 정직한 구매·배송 만족 문구. 실사용을 지어내지 않고 가운뎃점을 쓰지 않는다. */
    fun bodyOf(productTitle: String): String {
        val name = shortName(productTitle).ifEmpty { "주문 상품" }
        return "주문한 $name 상품이 꼼꼼하게 포장되어 깔끔하게 도착했습니다. " +
            "가격 대비 구성도 알차고 배송도 빨라 만족스럽습니다. " +
            "다음에 필요하면 다시 구매할 생각입니다."
    }

    /** 상품명 하나로 한 건의 문구(요약+본문)를 만든다. */
    fun phrase(productTitle: String): Phrase = Phrase(summaryOf(productTitle), bodyOf(productTitle))

    // ------------------------------------------------------------- 화면 판정

    private fun clean(text: String): String = text.trim()

    private fun isNoise(text: String): Boolean {
        val t = clean(text)
        if (t.isEmpty()) return true
        if (DATE_RE.matches(t)) return true
        if (t in NOISE_WORDS) return true
        if (NOISE_PREFIXES.any { t.startsWith(it) }) return true
        if (RATING_RE.matches(t)) return true
        return false
    }

    /** `작성한 리뷰` 목록 화면인가 — 탭 이름이 화면에 있어야 한다. */
    fun isWrittenReviewList(items: List<Item>): Boolean =
        items.any { it.text.replace(" ", "").contains("작성한리뷰") }

    /** 리뷰 편집 화면인가 — 입력칸이나 `편집완료` 버튼이 있다. */
    fun isEditForm(items: List<Item>): Boolean =
        editFieldIndex(items) != null || saveIndex(items) != null

    /** 편집 화면의 본문 입력칸 — 넓이(면적)가 가장 큰 editable. */
    fun editFieldIndex(items: List<Item>): Int? {
        var best = -1
        var bestArea = -1
        for (i in items.indices) {
            val it = items[i]
            if (!it.editable) continue
            val area = it.w.coerceAtLeast(0) * it.h.coerceAtLeast(0)
            if (area > bestArea) {
                bestArea = area
                best = i
            }
        }
        return if (best >= 0) best else null
    }

    /** `편집완료` 저장 버튼 항목 번호. */
    fun saveIndex(items: List<Item>): Int? {
        val i = items.indexOfFirst { it.text.contains(SAVE_BUTTON) }
        return if (i >= 0) i else null
    }

    /**
     * 편집 화면 위쪽의 확인 체크(✓/확인, 있으면 누른다) 항목 번호.
     * 화면 위 20% 안의 clickable 한 항목만 — 다른 `확인` 단추를 잘못 누르지 않게.
     */
    fun confirmIndex(items: List<Item>, screenH: Int): Int? {
        val limit = if (screenH > 0) screenH / 5 else Int.MAX_VALUE
        val i = items.indexOfFirst { it ->
            val t = clean(it.text)
            it.clickable && (t == "확인" || t == "✓") && it.y in 1..limit
        }
        return if (i >= 0) i else null
    }

    /**
     * 본문이 비어 있는(별점만 있는) 리뷰 카드들 — 화면에 보이는 순서대로.
     *
     * 카드 경계는 이전 `편집하기` 버튼의 다음 항목부터다. 카드 안의 날짜(`2026.12.27`)
     * 아래 · `편집하기` 위 사이에 본문 글([MIN_BODY_CHARS]자 이상, 잡음 제외)이나 사진
     * (큰 ImageView, `사진` 표시)이 있으면 이미 쓴 리뷰로 보고 건너뛴다.
     * 날짜가 없는 카드는 리뷰 카드가 아니라고 보고 건너뛴다.
     * [screenH] 가 있으면 화면 맨 아래(400px)에 걸린 버튼은 건너뛴다 — 가려졌거나 자리가 바뀐다.
     */
    fun candidates(items: List<Item>, screenH: Int = 0): List<Candidate> {
        val out = ArrayList<Candidate>()
        val editIdx = items.indices.filter { clean(items[it].text) == EDIT_BUTTON }
        for ((n, i) in editIdx.withIndex()) {
            val boundary = if (n == 0) 0 else editIdx[n - 1] + 1
            if (screenH > 0 && items[i].y > screenH - 400) continue
            var dateIdx = -1
            for (j in i - 1 downTo boundary) {
                if (DATE_RE.matches(clean(items[j].text))) {
                    dateIdx = j
                    break
                }
            }
            if (dateIdx < 0) continue
            // 제목: 날짜 바로 위에서 가장 가까운, 긴 상품명
            var title = ""
            var looked = 0
            for (j in dateIdx - 1 downTo boundary) {
                if (looked >= 5) break
                looked++
                val t = clean(items[j].text)
                if (t.length >= 6 && !isNoise(t)) {
                    title = t
                    break
                }
            }
            var hasBody = false
            var hasPhoto = false
            for (j in dateIdx + 1 until i) {
                val it = items[j]
                val t = clean(it.text)
                if (!isNoise(t) && t.length >= MIN_BODY_CHARS) hasBody = true
                val photoText = t == "사진" || t == "포토리뷰"
                val photoView = it.cls.contains("Image", ignoreCase = true) && it.w >= 100 && it.h >= 100
                if (photoText || photoView) hasPhoto = true
            }
            if (hasBody || hasPhoto) continue
            out.add(Candidate(i, title))
        }
        return out
    }

    // ------------------------------------------------------------- 실행 (기기)

    @Volatile
    private var running = false

    @Volatile
    private var stopped = true

    @Volatile
    private var status: String = "꺼짐 · 쿠팡 작성한 리뷰 목록에서 별점만 있는 빈 리뷰를 앱 안에서 채웁니다."

    private var worker: Thread? = null

    /** 지금 돌고 있는가 — 버튼 표시에 쓴다. */
    fun isRunning(): Boolean = running

    /** 설정의 짧은 상태 표시줄 글. */
    fun statusLine(): String = status

    /** 주인이 「시작」을 눌렀다 — 조건(접근성·일시정지)을 확인하고 백그라운드에서 돌린다. */
    fun start(ctx: Context) {
        if (running) return
        if (PhoneLinkAccessibilityService.instance == null) {
            status = "꺼짐 · 접근성 서비스를 먼저 켜 주세요."
            return
        }
        if (Prefs.isPaused(ctx)) {
            status = "꺼짐 · 일시정지 중입니다. ▶ 재개 뒤 다시 시작해 주세요."
            return
        }
        stopped = false
        running = true
        status = "실행 중 · 화면을 확인합니다…"
        worker = Bg.start("coupang-recipe") { runLoop(ctx.applicationContext) }
    }

    /** 주인이 「중지」를 눌렀거나 안전하게 멈출 때. 다음 확인(50ms) 안에 멈춘다. */
    fun stop(why: String = "중지됨 · 사용자가 멈췄습니다.") {
        stopped = true
        running = false
        status = why
        try {
            worker?.interrupt()
        } catch (t: Throwable) {
            // already gone
        }
        worker = null
    }

    private fun finish(why: String) {
        stopped = true
        running = false
        status = why
    }

    private fun sleepWhileRunning(ms: Long): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            if (!running || stopped) return false
            try {
                Thread.sleep(50L)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
        return running && !stopped
    }

    private fun screenOk(screenJson: String): Boolean = try {
        JSONObject(screenJson.trim()).optBoolean("ok", false)
    } catch (e: Exception) {
        false
    }

    private fun screenHeight(screenJson: String): Int = try {
        val arr: JSONArray? = JSONObject(screenJson.trim()).optJSONArray("screen")
        if (arr != null && arr.length() >= 2) arr.optInt(1, 0) else 0
    } catch (e: Exception) {
        0
    }

    private fun itemsOf(refs: List<NodeRef>): List<Item> {
        val out = ArrayList<Item>(refs.size)
        val r = Rect()
        for (ref in refs) {
            val n = ref.node
            var cls = ""
            var checkable = false
            var checked = false
            var w = 0
            var h = 0
            var cx = 0
            var cy = 0
            try {
                cls = n.className?.toString().orEmpty().substringAfterLast('.')
                checkable = n.isCheckable
                checked = n.isChecked
                n.getBoundsInScreen(r)
                w = r.width()
                h = r.height()
                cx = r.centerX()
                cy = r.centerY()
            } catch (t: Throwable) {
                // 사라진 노드는 빈 값으로 둔다
            }
            out.add(
                Item(
                    text = ref.label,
                    cls = cls,
                    clickable = ref.clickable,
                    editable = ref.editable,
                    checkable = checkable,
                    checked = checked,
                    w = w,
                    h = h,
                    x = cx,
                    y = cy
                )
            )
        }
        return out
    }

    private fun runLoop(ctx: Context) {
        var filled = 0
        var lastSig = ""
        var scrolls = 0
        try {
            while (running && !stopped) {
                if (Prefs.isPaused(ctx) || AgentEngine.isRunning()) {
                    finish("멈춤 · 일시정지·다른 작업 중입니다 · ${filled}건 채움")
                    return
                }
                val svc = PhoneLinkAccessibilityService.instance
                if (svc == null) {
                    finish("멈춤 · 접근성 연결이 끊겼습니다 · ${filled}건 채움")
                    return
                }
                val pkg = PhoneLinkAccessibilityService.currentPackage()
                if (FinanceGuard.isBlocked(pkg)) {
                    finish("멈춤 · 금융 앱이 감지되었습니다 · ${filled}건 채움")
                    return
                }
                if (pkg != PACKAGE) {
                    finish("멈춤 · 쿠팡 화면이 아닙니다 · ${filled}건 채움")
                    return
                }
                val read = svc.readScreen()
                val screen = read.first
                if (!screenOk(screen)) {
                    finish("멈춤 · 화면을 읽지 못했습니다 · ${filled}건 채움")
                    return
                }
                if (PhoneUseRelay.isProtectedScreen(screen)) {
                    finish("멈춤 · 비밀번호·OTP 화면입니다 · ${filled}건 채움")
                    return
                }
                val refs = read.second
                val items = itemsOf(refs)
                if (!isWrittenReviewList(items)) {
                    finish("멈춤 · `작성한 리뷰` 목록이 아닙니다 · ${filled}건 채움")
                    return
                }
                val screenH = screenHeight(screen)
                val found = candidates(items, screenH)
                if (found.isEmpty()) {
                    val sig = items.joinToString("|") { it.text.take(20) }
                    if (sig == lastSig || scrolls >= MAX_SCROLLS) {
                        finish("끝 · 더 채울 빈 리뷰가 없습니다 · ${filled}건 채움")
                        return
                    }
                    lastSig = sig
                    scrolls++
                    status = "실행 중 · 빈 리뷰 찾는 중 · ${filled}건 채움"
                    svc.scrollBy("down")
                    if (!sleepWhileRunning(1_200L)) {
                        finish("중지됨 · ${filled}건 채움")
                        return
                    }
                    continue
                }
                val cand = found[0]
                val editRef = refs.getOrNull(cand.index)
                if (editRef == null) {
                    finish("멈춤 · `편집하기` 항목을 찾지 못했습니다 · ${filled}건 채움")
                    return
                }
                val phrase = phrase(cand.title)
                val name = cand.title.ifEmpty { "리뷰" }.take(18)
                status = "실행 중 · $name 편집 · ${filled}건 완료"
                if (!svc.clickNode(editRef)) {
                    finish("멈춤 · `편집하기`를 누르지 못했습니다 · ${filled}건 채움")
                    return
                }
                if (!sleepWhileRunning(1_500L)) {
                    finish("중지됨 · ${filled}건 채움")
                    return
                }
                val r1 = svc.readScreen()
                val e1 = r1.second
                val i1 = itemsOf(e1)
                val fieldIdx = editFieldIndex(i1)
                val fieldRef = fieldIdx?.let { e1.getOrNull(it) }
                if (fieldRef == null) {
                    finish("멈춤 · 리뷰 입력칸을 찾지 못했습니다 · ${filled}건 채움")
                    return
                }
                if (!svc.setTextAt(fieldRef.id, phrase.text)) {
                    finish("멈춤 · 입력칸에 글을 넣지 못했습니다 · ${filled}건 채움")
                    return
                }
                if (!sleepWhileRunning(500L)) {
                    finish("중지됨 · ${filled}건 채움")
                    return
                }
                // 편집 화면 위쪽 확인 체크(있으면) → `편집완료`
                var r2 = svc.readScreen()
                var i2 = itemsOf(r2.second)
                val checkIdx = confirmIndex(i2, screenHeight(r2.first))
                if (checkIdx != null) {
                    r2.second.getOrNull(checkIdx)?.let { svc.clickNode(it) }
                    if (!sleepWhileRunning(500L)) {
                        finish("중지됨 · ${filled}건 채움")
                        return
                    }
                    r2 = svc.readScreen()
                    i2 = itemsOf(r2.second)
                }
                val saveIdx = saveIndex(i2)
                val saveRef = saveIdx?.let { r2.second.getOrNull(it) }
                if (saveRef == null) {
                    finish("멈춤 · `편집완료` 버튼을 찾지 못했습니다 · ${filled}건 채움")
                    return
                }
                if (!svc.clickNode(saveRef)) {
                    finish("멈춤 · `편집완료`를 누르지 못했습니다 · ${filled}건 채움")
                    return
                }
                if (!sleepWhileRunning(1_500L)) {
                    finish("중지됨 · ${filled}건 채움")
                    return
                }
                val r3 = svc.readScreen()
                val i3 = itemsOf(r3.second)
                val verified = !isEditForm(i3) && isWrittenReviewList(i3) &&
                    i3.any { it.text.contains(phrase.summary.take(10)) }
                if (!verified) {
                    finish("멈춤 · 저장을 확인하지 못했습니다 · ${filled}건 채움")
                    return
                }
                filled++
                scrolls = 0
                lastSig = ""
                status = "실행 중 · 저장 완료 · ${filled}건 채움"
            }
        } catch (t: Throwable) {
            CrashCatcher.noteGlobal("쿠팡 빈 리뷰 채우기", t)
            finish("멈춤 · 오류 · ${filled}건 채움")
        }
    }
}
