package com.taekyeong.phonelink

import android.content.Context
import android.graphics.Rect
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.Locale

/**
 * 금콩 내장 원탭 **쿠팡 빈 리뷰 채우기** 보조 레시피 (v5.1.0 → v5.1.1).
 *
 * 어머니 계정의 쿠팡 `작성한 리뷰` 목록에는 **별점만 찍히고 본문이 비어 있는 리뷰**가
 * 섞여 있다. 서버·LLM 왕복 없이 이 폰 안에서 바로, 한 건씩:
 * `편집하기 → 입력칸 → 담백한 문구 → (확인) → 다음단계 → 상품평 편집완료` 를 실행한다.
 *
 * 조건과 안전:
 * - 지금 앞 앱이 `com.coupang.mobile` 이고, 화면이 **`작성한 리뷰` 목록**일 때만 돈다.
 * - 이미 본문이 있거나(5자 이상) 사진이 붙은 리뷰는 건드리지 않는다(50자 이상은 당연히 패스).
 * - 문구는 상품명 기반 — 한 줄 요약은 **30자 이하·쉼표 사용·가운뎃점 금지**, 본문은 허위
 *   실사용을 쓰지 않는 담백한 구매·배송 만족 문구다([phrase]).
 * - **v5.1.1 맞춤 문구 배치** — 상품명 키워드별로 미리 만들어 둔 `{summary, body}` JSON
 *   ([customDrafts], [parseDrafts])이 있으면 기본 정형 문구 대신 그것을 쓴다. 없거나 규칙을
 *   어기면 기본 정형 문구([phraseFor] → [phrase])로 조용히 돌아간다. 폰에 캐시해 둔
 *   [Prefs.coupangRecipeDrafts]를 「시작」 때 읽고, [start] 로 직접 넘길 수도 있다.
 * - **v5.1.1 `맨위로` 회피** — 커버 화면(1080×2379) 우하단에 떠 있는 `맨위로` 플로팅 버튼이
 *   맨 아래 카드의 `편집하기`를 가려 탭이 `맨위로`로 들어갔다. 화면 아래 가장자리·`맨위로`
 *   노드 사각형(안전 여백 포함)과 겹치는 `편집하기`는 **탭하지 않고**([overlapsFloating]),
 *   화면을 위로 올리는 스크롤(`scrollBy("down")`)로 카드를 올린 뒤 다시 찾는다.
 * - **v5.1.1 0.5초 간격** — 고정 1.5초 대기 대신 0.5초마다 화면을 다시 읽어 다음 동작으로 넘어간다.
 * - 금융 앱([FinanceGuard])·비밀 화면(`[PROTECTED]`)·알 수 없는 화면·일시정지·다른 작업이
 *   보이거나 주인이 **중지**를 누르면 즉시 안전하게 멈춘다.
 *
 * 순수한 부분(문구 생성·맞춤 문구 매칭·겹침 회피·후보 탐지·화면 판정)은
 * [CoupangReviewRecipeTest] 가 기기 없이 검증하고, 안드로이드·접근성 호출은 [runLoop] 에만 있다.
 */
object CoupangReviewRecipe {

    /** 이 레시피가 손대는 앱. */
    const val PACKAGE = "com.coupang.mobile"

    /** 목록 화면에서 리뷰를 여는 버튼 이름. */
    const val EDIT_BUTTON = "편집하기"

    /** 입력 뒤 저장 화면으로 넘어가는 버튼 이름. */
    const val NEXT_BUTTON = "다음단계"

    /** 편집 화면에서 저장을 마치는 버튼 이름(예: `상품평 편집완료`). */
    const val SAVE_BUTTON = "편집완료"

    /** 우하단에 떠서 맨 아래 카드를 가리는 플로팅 버튼 이름. */
    const val TOP_BUTTON = "맨위로"

    /** 한 줄 요약 길이 상한. */
    const val SUMMARY_MAX = 30

    /** 이 길이 이상의 본문 글은 이미 쓴 리뷰로 보고 건드리지 않는다. */
    const val MIN_BODY_CHARS = 5

    /** 화면 아래 가장자리 안전 여백(px) — 이 안쪽에 걸린 `편집하기`는 탭하지 않는다. */
    const val BOTTOM_SAFE_PX = 400

    /** `맨위로` 플로팅 버튼과 겹침을 판정할 때 사방으로 더하는 안전 여백(px). */
    const val FLOAT_MARGIN_PX = 48

    /** `맨위로` 노드의 크기를 못 읽었을 때 가정하는 버튼 지름(px — 커버 1080×2379 실측 기준). */
    const val TOP_BUTTON_SIZE_PX = 140

    /** `맨위로` 노드가 목록에 없어도 화면 크기를 알면 피하는 우하단 모서리 안전 구역(px). */
    const val CORNER_SAFE_W_PX = 240
    const val CORNER_SAFE_H_PX = 260

    /** v5.1.1 연속 입력·저장 간격 — AI 왕복 없이 0.5초마다 다음 동작. */
    const val STEP_GAP_MS = 500L

    /** 화면이 바뀌길 기다리며 다시 읽는 간격·한도. */
    private const val POLL_MS = 500L
    private const val SETTLE_MS = 3_000L

    /** 쉼표 뒤에 붙는 짧은 꼬리 — 가운뎃점을 쓰지 않는다. */
    private const val SUMMARY_TAIL = "배송 빠르고 만족해요"

    /** 안전하게 멈추는 기준 — 목록을 이만큼 내려도 빈 리뷰가 없으면 끝낸다. */
    private const val MAX_SCROLLS = 12

    private val DATE_RE = Regex("^\\d{4}\\.\\d{2}\\.\\d{2}$")
    private val RATING_RE = Regex("^[★☆ ]*\\d+(\\.\\d+)?(점)?$")
    private val WS_RE = Regex("\\s+")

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
            .replace(WS_RE, " ")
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

    // ----------------------------------------------------- 맞춤 문구 배치 (v5.1.1)

    /** 비교용 정규화 — 소문자·공백 제거(대소문자·띄어쓰기 차이를 넘긴다). */
    private fun norm(s: String): String = s.lowercase(Locale.ROOT).replace(WS_RE, "")

    /**
     * 맞춤 문구가 규칙을 지키는가 — 한 줄 요약 1~[SUMMARY_MAX]자, **쉼표 포함**, 줄바꿈 없음,
     * 요약·본문에 **가운뎃점(`·`) 없음**, 본문 1자 이상. 기본 정형 문구와 같은 규칙이다.
     */
    fun validPhrase(p: Phrase): Boolean {
        val sum = p.summary
        val body = p.body
        if (sum.isEmpty() || sum.length > SUMMARY_MAX) return false
        if (!sum.contains(',')) return false
        if (sum.contains('·') || body.contains('·')) return false
        if (sum.contains('\n') || sum.contains('\r')) return false
        if (body.isBlank()) return false
        return true
    }

    /**
     * 상품명에 맞는 맞춤 문구 — 키워드가 상품명(대소문자·공백 무시)에 들어 있는 것 중
     * **가장 긴 키워드**의 문구를 고른다. 규칙([validPhrase])을 어긴 문구는 쓰지 않는다(null).
     */
    fun matchDraft(productTitle: String, customDrafts: Map<String, Phrase>): Phrase? {
        if (customDrafts.isEmpty()) return null
        val title = norm(productTitle)
        if (title.isEmpty()) return null
        var best: Phrase? = null
        var bestLen = 0
        for ((key, phrase) in customDrafts) {
            val k = norm(key)
            if (k.isEmpty() || !title.contains(k)) continue
            if (!validPhrase(phrase)) continue
            if (k.length > bestLen) {
                bestLen = k.length
                best = phrase
            }
        }
        return best
    }

    /**
     * 상품명 하나로 한 건의 문구를 고른다 — 맞춤 문구가 맞으면 그것을, 없거나 규칙을
     * 어기면 기본 정형 문구([phrase])를 쓴다. 어느 쪽이든 요약 30자 이하·쉼표·가운뎃점 금지.
     */
    fun phraseFor(productTitle: String, customDrafts: Map<String, Phrase> = emptyMap()): Phrase =
        matchDraft(productTitle, customDrafts) ?: phrase(productTitle)

    /**
     * 맞춤 문구 JSON을 읽는다 ([customDrafts]).
     *
     * 받는 꼴:
     * - 맵: `{"곰곰 대란": {"summary": "…", "body": "…"}, …}`
     * - 배열: `[{"keyword": "곰곰 대란", "summary": "…", "body": "…"}, …]`
     * - 한 겹 감싼 꼴: `{"customDrafts": {...}}` · `{"drafts": {...}}` · `{"drafts": [...]}`
     * - 값이 글 하나면: `{"키워드": "한 줄 요약\n본문"}`
     *
     * 키워드·요약·본문이 비었거나 요약 규칙(30자 이하·쉼표·가운뎃점 금지)을 어긴 항목은 조용히
     * 버린다 — 그 상품은 기본 정형 문구로 채워진다. 깨진 JSON이면 빈 맵(기본 문구).
     */
    fun parseDrafts(json: String): Map<String, Phrase> {
        val out = LinkedHashMap<String, Phrase>()
        val text = json.trim()
        if (text.isEmpty()) return out
        val root = try {
            JSONTokener(text).nextValue()
        } catch (e: Exception) {
            return out
        }
        collectDrafts(root, out)
        return out
    }

    private fun collectDrafts(node: Any?, out: MutableMap<String, Phrase>) {
        when (node) {
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val o = node.optJSONObject(i) ?: continue
                    val key = firstText(o, "keyword", "key", "product", "title", "match")
                    if (key.isEmpty()) continue
                    val p = phraseOf(o) ?: continue
                    out[key] = p
                }
            }
            is JSONObject -> {
                val wrap = node.opt("customDrafts") ?: node.opt("drafts")
                if (wrap is JSONObject || wrap is JSONArray) {
                    collectDrafts(wrap, out)
                    return
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next().trim()
                    if (key.isEmpty()) continue
                    when (val v = node.opt(key)) {
                        is JSONObject -> {
                            val p = phraseOf(v) ?: continue
                            out[key] = p
                        }
                        is String -> {
                            val nl = v.indexOf('\n')
                            if (nl <= 0) continue
                            val p = Phrase(v.substring(0, nl).trim(), v.substring(nl + 1).trim())
                            if (!validPhrase(p)) continue
                            out[key] = p
                        }
                    }
                }
            }
        }
    }

    private fun phraseOf(o: JSONObject): Phrase? {
        val summary = firstText(o, "summary", "title", "oneLine", "line")
        val body = firstText(o, "body", "content", "text")
        if (summary.isEmpty() || body.isEmpty()) return null
        val p = Phrase(summary, body)
        return if (validPhrase(p)) p else null
    }

    private fun firstText(o: JSONObject, vararg names: String): String {
        for (n in names) {
            val v = o.optString(n, "").trim()
            if (v.isNotEmpty()) return v
        }
        return ""
    }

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

    /** 입력을 마친 편집 화면의 `다음단계` 버튼 항목 번호 — 누르면 `상품평 편집완료` 화면이 온다. */
    fun nextStepIndex(items: List<Item>): Int? {
        val i = items.indexOfFirst {
            val t = clean(it.text)
            t.contains(NEXT_BUTTON) && !t.contains(SAVE_BUTTON)
        }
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

    // --------------------------------------------------- `맨위로` 겹침 회피 (v5.1.1)

    /** 우하단 `맨위로` 플로팅 버튼 항목 — 글자에 `맨위로`가 들었고 화면 아래쪽에 있는 것. */
    fun topButton(items: List<Item>, screenH: Int = 0): Item? {
        val hits = items.filter { it.text.contains(TOP_BUTTON) }
        if (hits.isEmpty()) return null
        if (screenH > 0) return hits.firstOrNull { it.y >= screenH / 2 } ?: hits.first()
        return hits.first()
    }

    private fun boxesOverlap(
        ax1: Int, ay1: Int, ax2: Int, ay2: Int,
        bx1: Int, by1: Int, bx2: Int, by2: Int
    ): Boolean = ax1 <= bx2 && ax2 >= bx1 && ay1 <= by2 && ay2 >= by1

    /**
     * 이 `편집하기` 항목이 우하단 `맨위로` 플로팅 버튼·화면 아래 가장자리와 겹치는가.
     *
     * 커버 화면(1080×2379)에서 오른 아래에 떠 있는 `맨위로` 버튼이 맨 아래 카드의 `편집하기`를
     * 가려 탭이 `맨위로`로 들어갔다. 그래서 겹치면 **탭하지 않는다**:
     *  1. `screenH > 0` 이고 중심 y 가 화면 아래 [BOTTOM_SAFE_PX] 안이면 겹침.
     *  2. 화면에 `맨위로` 노드가 있으면 그 사각형(중심 ± 크기/2, 크기 0이면 [TOP_BUTTON_SIZE_PX])을
     *     [FLOAT_MARGIN_PX] 만큼 넓힌 영역과 겹치면 겹침.
     *  3. `맨위로` 노드가 없어도 화면 크기를 알면 우하단 모서리([CORNER_SAFE_W_PX] ×
     *     [CORNER_SAFE_H_PX]) 안이면 겹침.
     *
     * 항목의 크기(w·h)가 0이면 그 중심점 하나로 판정한다.
     */
    fun overlapsFloating(item: Item, items: List<Item>, screenW: Int = 0, screenH: Int = 0): Boolean {
        if (screenH > 0 && item.y > screenH - BOTTOM_SAFE_PX) return true
        val hw = item.w.coerceAtLeast(0) / 2
        val hh = item.h.coerceAtLeast(0) / 2
        val ax1 = item.x - hw
        val ay1 = item.y - hh
        val ax2 = item.x + hw
        val ay2 = item.y + hh
        val top = topButton(items, screenH)
        if (top != null) {
            val tw = if (top.w > 0) top.w / 2 else TOP_BUTTON_SIZE_PX / 2
            val th = if (top.h > 0) top.h / 2 else TOP_BUTTON_SIZE_PX / 2
            val bx1 = top.x - tw - FLOAT_MARGIN_PX
            val by1 = top.y - th - FLOAT_MARGIN_PX
            val bx2 = top.x + tw + FLOAT_MARGIN_PX
            val by2 = top.y + th + FLOAT_MARGIN_PX
            if (boxesOverlap(ax1, ay1, ax2, ay2, bx1, by1, bx2, by2)) return true
        }
        if (screenW > 0 && screenH > 0) {
            val cx1 = screenW - CORNER_SAFE_W_PX
            val cy1 = screenH - CORNER_SAFE_H_PX
            if (boxesOverlap(ax1, ay1, ax2, ay2, cx1, cy1, screenW, screenH)) return true
        }
        return false
    }

    /**
     * 본문이 비어 있는(별점만 있는) 리뷰 카드들 — 화면에 보이는 순서대로.
     *
     * 카드 경계는 이전 `편집하기` 버튼의 다음 항목부터다. 카드 안의 날짜(`2026.12.27`)
     * 아래 · `편집하기` 위 사이에 본문 글([MIN_BODY_CHARS]자 이상, 잡음 제외)이나 사진
     * (큰 ImageView, `사진` 표시)이 있으면 이미 쓴 리뷰로 보고 건너뛴다.
     * 날짜가 없는 카드는 리뷰 카드가 아니라고 보고 건너뛴다.
     * [overlapsFloating] 과 겹치는(맨위로·화면 아래 가장자리) 버튼은 [candidates] 에서 빠지고
     * [blockedCandidates] 에 들어온다 — 탭하지 않고 스크롤로 올린 뒤 다시 찾는다.
     */
    private fun scanCandidates(
        items: List<Item>,
        screenH: Int,
        screenW: Int
    ): Pair<List<Candidate>, List<Candidate>> {
        val safe = ArrayList<Candidate>()
        val blocked = ArrayList<Candidate>()
        val editIdx = items.indices.filter { clean(items[it].text) == EDIT_BUTTON }
        for ((n, i) in editIdx.withIndex()) {
            val boundary = if (n == 0) 0 else editIdx[n - 1] + 1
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
            val c = Candidate(i, title)
            if (overlapsFloating(items[i], items, screenW, screenH)) blocked.add(c) else safe.add(c)
        }
        return safe to blocked
    }

    /** 지금 탭해도 되는 빈 리뷰 후보 — `맨위로`·화면 아래 가장자리와 겹치는 버튼은 뺀다. */
    fun candidates(items: List<Item>, screenH: Int = 0, screenW: Int = 0): List<Candidate> =
        scanCandidates(items, screenH, screenW).first

    /** 빈 리뷰지만 `맨위로`·화면 아래 가장자리와 겹쳐 지금은 탭하지 않고 스크롤로 올릴 후보. */
    fun blockedCandidates(items: List<Item>, screenH: Int = 0, screenW: Int = 0): List<Candidate> =
        scanCandidates(items, screenH, screenW).second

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

    /**
     * 주인이 「시작」을 눌렀다 — 조건(접근성·일시정지)을 확인하고 백그라운드에서 돌린다.
     * 폰에 캐시해 둔 맞춤 문구([Prefs.coupangRecipeDrafts])가 있으면 그것으로, 없으면 기본 문구로.
     */
    fun start(ctx: Context) {
        start(ctx, parseDrafts(Prefs.coupangRecipeDrafts(ctx)))
    }

    /**
     * 맞춤 문구([customDrafts])를 직접 넘겨 시작한다 (v5.1.1) — 상품명 키워드별 `{summary, body}`.
     * 규칙([validPhrase])을 어긴 문구는 버리고, 남는 게 없으면 기본 정형 문구로 채운다.
     * AI 왕복 없이 폰 안에서 0.5초 간격으로 연속 입력·저장한다.
     */
    fun start(ctx: Context, customDrafts: Map<String, Phrase>) {
        if (running) return
        if (PhoneLinkAccessibilityService.instance == null) {
            status = "꺼짐 · 접근성 서비스를 먼저 켜 주세요."
            return
        }
        if (Prefs.isPaused(ctx)) {
            status = "꺼짐 · 일시정지 중입니다. ▶ 재개 뒤 다시 시작해 주세요."
            return
        }
        val valid = customDrafts.filterValues { validPhrase(it) }
        stopped = false
        running = true
        status = if (valid.isEmpty()) "실행 중 · 화면을 확인합니다…"
        else "실행 중 · 맞춤 문구 ${valid.size}건으로 채웁니다…"
        worker = Bg.start("coupang-recipe") { runLoop(ctx.applicationContext, valid) }
    }

    /**
     * 맞춤 문구 JSON을 폰에 캐시한다 (v5.1.1) — 다음 「시작」부터 기본 정형 문구 대신 이 문구를
     * 쓴다. 규칙에 맞는 문구 개수를 돌려주고, 하나도 없으면 캐시를 비운다.
     */
    fun cacheDrafts(ctx: Context, json: String): Int {
        val drafts = parseDrafts(json)
        Prefs.setCoupangRecipeDrafts(ctx, if (drafts.isEmpty()) "" else json.trim())
        return drafts.size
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

    private fun stopOrFinish(filled: Int, why: String) {
        if (!running || stopped) finish("중지됨 · ${filled}건 채움")
        else finish("멈춤 · $why · ${filled}건 채움")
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

    private fun screenSize(screenJson: String): Pair<Int, Int> = try {
        val arr: JSONArray? = JSONObject(screenJson.trim()).optJSONArray("screen")
        if (arr != null && arr.length() >= 2) Pair(arr.optInt(0, 0), arr.optInt(1, 0)) else Pair(0, 0)
    } catch (e: Exception) {
        Pair(0, 0)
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

    /** 화면 한 장 — JSON·노드 참조·기기 없는 [Item] 목록. */
    private class Shot(val screen: String, val refs: List<NodeRef>, val items: List<Item>)

    private fun shot(svc: PhoneLinkAccessibilityService): Shot {
        val read = svc.readScreen()
        return Shot(read.first, read.second, itemsOf(read.second))
    }

    /**
     * 화면이 조건을 만족할 때까지 [POLL_MS](0.5초)마다 다시 읽는다 — 고정 1.5초 대기 대신
     * 상태가 바뀌는 대로 다음 동작으로 넘어간다. [SETTLE_MS] 안에 못 보면 null.
     */
    private fun awaitScreen(
        svc: PhoneLinkAccessibilityService,
        cond: (Shot) -> Boolean
    ): Shot? {
        val end = System.currentTimeMillis() + SETTLE_MS
        while (true) {
            val s = shot(svc)
            if (cond(s)) return s
            if (System.currentTimeMillis() >= end) return null
            if (!sleepWhileRunning(POLL_MS)) return null
        }
    }

    private fun runLoop(ctx: Context, customDrafts: Map<String, Phrase>) {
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
                val cur0 = shot(svc)
                val screen = cur0.screen
                if (!screenOk(screen)) {
                    finish("멈춤 · 화면을 읽지 못했습니다 · ${filled}건 채움")
                    return
                }
                if (PhoneUseRelay.isProtectedScreen(screen)) {
                    finish("멈춤 · 비밀번호·OTP 화면입니다 · ${filled}건 채움")
                    return
                }
                val items = cur0.items
                if (!isWrittenReviewList(items)) {
                    finish("멈춤 · `작성한 리뷰` 목록이 아닙니다 · ${filled}건 채움")
                    return
                }
                val (screenW, screenH) = screenSize(screen)
                val found = candidates(items, screenH, screenW)
                if (found.isEmpty()) {
                    val blocked = blockedCandidates(items, screenH, screenW)
                    val sig = items.joinToString("|") { it.text.take(20) }
                    if (sig == lastSig || scrolls >= MAX_SCROLLS) {
                        finish(
                            if (blocked.isNotEmpty())
                                "끝 · `맨위로` 버튼과 겹쳐 남긴 빈 리뷰 ${blocked.size}건 · ${filled}건 채움"
                            else "끝 · 더 채울 빈 리뷰가 없습니다 · ${filled}건 채움"
                        )
                        return
                    }
                    lastSig = sig
                    scrolls++
                    status = if (blocked.isNotEmpty())
                        "실행 중 · `맨위로` 버튼 피해 화면 올리는 중 · ${filled}건 완료"
                    else
                        "실행 중 · 빈 리뷰 찾는 중 · ${filled}건 완료"
                    // 아래 카드를 화면 위쪽으로 올려 `맨위로` 플로팅 버튼에서 떨어뜨린다.
                    svc.scrollBy("down")
                    if (!sleepWhileRunning(STEP_GAP_MS)) {
                        finish("중지됨 · ${filled}건 채움")
                        return
                    }
                    continue
                }
                val cand = found[0]
                val editRef = cur0.refs.getOrNull(cand.index)
                if (editRef == null) {
                    finish("멈춤 · `편집하기` 항목을 찾지 못했습니다 · ${filled}건 채움")
                    return
                }
                val phrase = phraseFor(cand.title, customDrafts)
                val name = cand.title.ifEmpty { "리뷰" }.take(18)
                status = "실행 중 · $name 편집 · ${filled}건 완료"
                if (!svc.clickNode(editRef)) {
                    finish("멈춤 · `편집하기`를 누르지 못했습니다 · ${filled}건 채움")
                    return
                }
                val form = awaitScreen(svc) { editFieldIndex(it.items) != null }
                if (form == null) {
                    stopOrFinish(filled, "리뷰 입력칸을 찾지 못했습니다")
                    return
                }
                val fieldIdx = editFieldIndex(form.items)
                val fieldRef = fieldIdx?.let { form.refs.getOrNull(it) }
                if (fieldRef == null) {
                    finish("멈춤 · 리뷰 입력칸을 찾지 못했습니다 · ${filled}건 채움")
                    return
                }
                if (!svc.setTextAt(fieldRef.id, phrase.text)) {
                    finish("멈춤 · 입력칸에 글을 넣지 못했습니다 · ${filled}건 채움")
                    return
                }
                if (!sleepWhileRunning(STEP_GAP_MS)) {
                    finish("중지됨 · ${filled}건 채움")
                    return
                }
                // 편집 화면 위쪽 확인 체크(있으면) → `다음단계` → `상품평 편집완료`
                var cur = shot(svc)
                val checkIdx = confirmIndex(cur.items, screenSize(cur.screen).second)
                if (checkIdx != null) {
                    cur.refs.getOrNull(checkIdx)?.let { svc.clickNode(it) }
                    if (!sleepWhileRunning(STEP_GAP_MS)) {
                        finish("중지됨 · ${filled}건 채움")
                        return
                    }
                    cur = shot(svc)
                }
                val nextIdx = nextStepIndex(cur.items)
                if (nextIdx != null) {
                    cur.refs.getOrNull(nextIdx)?.let { svc.clickNode(it) }
                    val saveView = awaitScreen(svc) {
                        saveIndex(it.items) != null && nextStepIndex(it.items) == null
                    }
                    if (saveView == null) {
                        stopOrFinish(filled, "`편집완료` 버튼을 찾지 못했습니다")
                        return
                    }
                    cur = saveView
                }
                val saveIdx = saveIndex(cur.items)
                val saveRef = saveIdx?.let { cur.refs.getOrNull(it) }
                if (saveRef == null) {
                    finish("멈춤 · `편집완료` 버튼을 찾지 못했습니다 · ${filled}건 채움")
                    return
                }
                if (!svc.clickNode(saveRef)) {
                    finish("멈춤 · `편집완료`를 누르지 못했습니다 · ${filled}건 채움")
                    return
                }
                if (!sleepWhileRunning(STEP_GAP_MS)) {
                    finish("중지됨 · ${filled}건 채움")
                    return
                }
                val back = awaitScreen(svc) { s ->
                    !isEditForm(s.items) && isWrittenReviewList(s.items) &&
                        s.items.any { it.text.contains(phrase.summary.take(10)) }
                }
                if (back == null) {
                    stopOrFinish(filled, "저장을 확인하지 못했습니다")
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
