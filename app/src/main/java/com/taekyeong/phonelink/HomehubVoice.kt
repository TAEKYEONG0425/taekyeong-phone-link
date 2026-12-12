package com.taekyeong.phonelink

/**
 * 홈허브·NORR 웹 화면이 폰의 **음성**을 쓰는 다리 (`LinkongVoice`) — 순수한 부분
 * (v4.5.0).
 *
 * 지금까지 웹에서는 말을 **듣기만** 했다(마이크 권한을 `onPermissionRequest`로
 * 넘겨 주는 것, v4.4.4). 반대 방향이 없어서, 홈허브 화면은 폰의 음성 응답(TTS)을
 * 쓸 수 없고 호출어 대기와 마이크를 나눠 쓸 신호도 보낼 수 없었다.
 *
 * v4.5.0은 WebView마다 `window.LinkongVoice` 하나를 심는다:
 *
 *   LinkongVoice.available()        → true (다리가 있는지 — 페이지가 먼저 확인)
 *   LinkongVoice.version()          → "4.5.0"
 *   LinkongVoice.speak("문장")      → 폰의 TTS로 말한다
 *   LinkongVoice.stop()             → 하던 말을 멈춘다
 *   LinkongVoice.listen()           → 한 번 듣기(위젯 🎤와 같은 길)
 *   LinkongVoice.micStart()         → "내가 마이크를 쓴다" — 호출어 대기가 비켜 준다
 *   LinkongVoice.micStop()          → "이제 놓는다" — 호출어 대기가 다시 듣는다
 *
 * 지키는 선:
 *
 * - **홈허브와 같은 사이트의 페이지만** 다리를 쓴다([trusted]). 다른 사이트는 이
 *   WebView에 머물지 않고(외부 브라우저로 나간다) 다리도 닿지 않는다.
 * - 웹이 보낸 글은 다듬어([speech]) [MAX_TEXT]자까지만 말한다 — 페이지 하나가
 *   폰에게 끝없는 말을 시키지 못하게.
 * - 다리는 **기존 길을 건드리지 않는다**: 비서실 HTTP 연동([HomeHubRelay]·
 *   [HomeHubRelayClient])과 네이티브 대화 그리기([DeskUi])는 그대로다. 웹이
 *   없다고 앱이 달라지는 것도 없다.
 *
 * 안드로이드 클래스를 쓰지 않으므로 기기 없이 `gradle test`로 검증한다
 * ([HomehubVoiceTest]). 실제 `@JavascriptInterface`는 [MainActivity] 안에 있다.
 */
object HomehubVoice {

    /** 페이지가 부르는 이름 — `window.LinkongVoice`. */
    const val NAME = "LinkongVoice"

    /** 이 빌드의 버전. 페이지가 기능을 나눠 쓸 때 본다. */
    const val VERSION = "4.5.0"

    /** 한 번에 말할 수 있는 글자 수 — 페이지가 긴 글을 통째로 읽히지 않게. */
    const val MAX_TEXT = 300

    /**
     * 웹이 보낸 글을 TTS에 넘길 모양으로 다듬는다: 줄바꿈·연속 공백을 한 칸으로,
     * 앞뒤 공백 제거, [MAX_TEXT]자에서 자른다(말줄임표 포함).
     */
    fun speech(text: String?): String {
        val one = Regex("\\s+").replace(text?.trim().orEmpty(), " ").trim()
        if (one.length <= MAX_TEXT) return one
        return one.take(MAX_TEXT - 1).trimEnd() + "…"
    }

    /** 페이지가 부른 명령 — 빈 말은 null(아무것도 하지 않는다). */
    fun command(text: String?): String? = speech(text).ifEmpty { null }

    /** 이 페이지가 다리를 써도 되는가 — 홈허브와 같은 사이트(또는 그 하위 도메인)만. */
    fun trusted(pageUrl: String?, base: String): Boolean {
        val url = pageUrl?.trim().orEmpty()
        if (url.isEmpty()) return false
        return HomehubWeb.sameSite(url, base)
    }

    /**
     * 페이지가 다리를 알아보게 하는 한 줄 — `window.LinkongVoiceInfo`를 남기고
     * `linkongvoice` 이벤트를 쏜다. 페이지가 없거나 오류가 나도 조용히 지나간다.
     */
    fun announceScript(version: String = VERSION): String {
        val v = Regex("[^0-9A-Za-z._-]").replace(version, "")
        return "(function(){try{" +
            "window.LinkongVoiceInfo={name:'$NAME',version:'$v',speak:true,listen:true,mic:true};" +
            "window.dispatchEvent(new Event('linkongvoice'));" +
            "}catch(e){}})();"
    }
}
