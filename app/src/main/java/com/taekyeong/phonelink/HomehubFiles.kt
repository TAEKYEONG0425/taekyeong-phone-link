package com.taekyeong.phonelink

/**
 * 홈허브 WebView의 **파일 고르기** 규칙 (v4.4.6).
 *
 * 홈허브 화면에는 `<input type="file">`이 둘 있다 — 사진 액자의 「사진 올리기」
 * (`accept="image/jpeg,image/png,image/webp" multiple`)와 타임트리 일정 가져오기
 * (`.ics,text/calendar`). 그런데 v4.4.5까지 이 WebView의 `WebChromeClient`에는
 * `onShowFileChooser`가 없었다. 그 자리가 없으면 안드로이드 WebView는 페이지가
 * 파일 창을 부를 때 **아무 일도 하지 않는다**: 버튼을 눌러도 고르기 창이 열리지
 * 않고 사진도 일정도 올라가지 않는다. 아이패드·사파이에서는 되던 일이 폰의
 * 홈허브 탭에서만 조용히 막혀 있던 셈이다.
 *
 * 이 파일에는 기기 없이 판단할 수 있는 것만 둔다([HomehubFilesTest]가 확인한다):
 *
 * - `accept` 문자열 → 안드로이드가 알아듣는 **MIME 형식**. `".ics"`는 MIME이 아니라
 *   확장자다. 그대로 `type=`에 넣으면 DocumentsUI가 아무 파일도 보여 주지 않으므로
 *   `text/calendar`로 옮긴다. "모든 파일"이라는 별표 하나짜리 표기는 "가리지
 *   않는다"는 뜻이라 빈 목록이 된다.
 * - 여러 장 고르기(`MODE_OPEN_MULTIPLE`)인지.
 * - 파일 창을 열어도 되는 페이지인지 — 이 WebView는 홈허브 로그인 세션을 들고
 *   있으므로, 홈허브(와 그 하위 도메인)가 아닌 페이지가 주인 몫의 파일 창을
 *   띄우게 두지 않는다([HomehubAuth.trustedOrigin]).
 */
object HomehubFiles {

    /** 아무 파일이나(accept가 "모든 파일"일 때). `type=`에 그대로 쓴다. */
    const val ANY = "*/*"

    /**
     * `WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE`과 **같은 값**.
     * 안드로이드 클래스를 부르지 않아야 단위 테스트에서 쓸 수 있다.
     */
    const val MODE_OPEN_MULTIPLE = 1

    /** 홈허브가 실제로 쓰는 확장자 — MIME으로 옮길 수 있는 것만 적는다. */
    private val EXT_MIME = mapOf(
        "ics" to "text/calendar",
        "jpeg" to "image/jpeg",
        "jpg" to "image/jpeg",
        "png" to "image/png",
        "webp" to "image/webp",
        "gif" to "image/gif",
        "heic" to "image/heic",
        "heif" to "image/heif",
        "pdf" to "application/pdf",
        "txt" to "text/plain",
        "csv" to "text/csv",
        "json" to "application/json"
    )

    /**
     * `<input accept="…">` 값들 → 고르기 창에 넘길 MIME 목록.
     *
     * - "모든 파일" 별표 표기가 하나라도 있으면 **빈 목록** — 아무거나 고를 수 있다는 뜻이다.
     * - `image/` 뒤에 별표를 붙인 와일드카드도 MIME이므로 그대로 둔다.
     * - 확장자(`".ics"`·`"*.ics"`·`"ics"`)는 [EXT_MIME]으로 옮긴다. 모르는
     *   확장자는 버린다 — 엉뚱한 `type=`을 넘기면 창이 비어 보인다.
     * - 같은 MIME이 여러 번 와도 한 번만, 처음 순서를 지킨다.
     */
    fun mimeTypes(accept: Array<String>?): List<String> {
        if (accept == null) return emptyList()
        val out = ArrayList<String>(accept.size)
        for (raw in accept) {
            val v = raw.trim().lowercase()
            if (v.isEmpty()) continue
            if (v == ANY) return emptyList()
            val mime = when {
                v.contains('/') -> if (validMime(v)) v else continue
                else -> EXT_MIME[v.trimStart('*', '.')] ?: continue
            }
            if (!out.contains(mime)) out.add(mime)
        }
        return out
    }

    /** `type/subtype` 꼴인가 — 공백·경로·빈 조각은 MIME이 아니다. */
    private fun validMime(v: String): Boolean {
        if (v.count { it == '/' } != 1) return false
        if (v.startsWith('/') || v.endsWith('/')) return false
        return v.all { it.isLetterOrDigit() || it == '/' || it == '.' || it == '+' || it == '-' || it == '*' }
    }

    /**
     * 고르기 창의 `type=`. 한 가지만 고르면 그 MIME을, 여럿이면 "모든 파일"을 쓰고
     * 실제 목록은 `Intent.EXTRA_MIME_TYPES`로 넘긴다([needsExtraTypes]).
     */
    fun intentType(types: List<String>): String =
        if (types.size == 1) types[0] else ANY

    /** `EXTRA_MIME_TYPES`를 함께 넘겨야 하는가(둘 이상일 때). */
    fun needsExtraTypes(types: List<String>): Boolean = types.size > 1

    /** 여러 장 고르기 창인가. `MODE_SAVE`(3) 등 다른 모드는 한 개로 본다. */
    fun multiple(mode: Int): Boolean = mode == MODE_OPEN_MULTIPLE

    /**
     * 이 페이지가 파일 창을 열어도 되는가 — **https이고 홈허브(또는 하위 도메인)**.
     *
     * 페이지 주소가 아직 없거나(`null`) `about:blank` 같은 스킴이면 열지 않는다.
     */
    fun trustedPage(pageUrl: String?, base: String): Boolean =
        HomehubAuth.trustedOrigin(pageUrl, base)
}
