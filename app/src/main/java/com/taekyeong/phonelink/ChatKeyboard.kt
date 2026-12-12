package com.taekyeong.phonelink

/**
 * 키보드가 올라올 때 대화창이 어떻게 따라올지 — 순수한 셈 (v4.4.10).
 *
 * 대표님 보고(2026-12-10): "워크스페이스 대화창에 키보드가 올라가면 대화도 그에
 * 맞춰 올라가야 되는데 키보드만 올라가고 최근 대화는 채팅창에 가려져".
 *
 * 원인이 둘이었다.
 *
 * 1. **창이 안 줄었다.** `AndroidManifest.xml`에 `windowSoftInputMode`가 없어
 *    시스템이 `adjustUnspecified`로 정했고, 이 화면(위는 머리·아래는 입력창,
 *    가운데만 스크롤)에서는 `adjustPan`으로 풀렸다. 창이 줄지 않으니 입력창과
 *    최근 글이 그대로 키보드 밑에 남았다 → v4.4.10은 `adjustResize`를 적었다.
 * 2. **줄어도 안 따라왔다.** `adjustResize`로 창이 줄면 `ScrollView`는 높이만
 *    작아지고 `scrollY`는 그대로라, 보던 아래쪽(최근 글)이 입력창 밑으로
 *    밀려난다. 그래서 높이가 줄어든 순간 맨 아래를 보고 있었으면(또는 입력창에
 *    커서가 있었으면) 맨 아래로 다시 붙여 준다 — [MainActivity.onDetailResized].
 *
 * 여기서는 화면·안드로이드 클래스를 쓰지 않고 **숫자로만** 판단한다. 그래서
 * 기기 없이 `gradle test`로 검증한다([ChatKeyboardTest]).
 */
object ChatKeyboard {

    /**
     * 키보드가 올라온 것으로 볼 최소 높이 차이(dp).
     *
     * 화면이 96dp 넘게 줄면 키보드다. 회전·여백 변화처럼 작은 차이와 갈라 두는
     * 문턱이고, 위쪽 둘째 줄을 접어 생기는 20dp 남짓의 변화도 여기서 걸러진다
     * (접었다 펴는 것이 다시 "키보드가 내려왔다"로 읽혀 깜빡이지 않게).
     */
    const val IME_MIN_DP = 96

    /** 이만큼 아래에 있으면 "맨 아래를 보고 있다"로 본다 — 손가락 스크롤의 오차. */
    const val BOTTOM_SLOP_DP = 24

    /**
     * 대화 목록이 맨 아래(최근 글)를 보여 주고 있는가.
     *
     * 내용이 화면보다 짧으면 볼 것이 다 보이는 것이므로 참이다. 높이를 아직
     * 모르면(0) 참 — 새 글을 따라가는 쪽이 안전하다.
     */
    fun atBottom(scrollY: Int, viewport: Int, content: Int, slop: Int): Boolean {
        if (viewport <= 0 || content <= 0) return true
        if (content <= viewport) return true
        return scrollY + viewport >= content - slop.coerceAtLeast(0)
    }

    /**
     * 높이 변화를 보고 키보드가 올라와 있는지 정한다.
     *
     * [oldHeight]보다 [newHeight]가 [minDelta] 넘게 작으면 올라온 것, 넘게 크면
     * 내려간 것이다. 그 사이(작은 변화)면 [previous]를 그대로 둔다 — 작은 변화로
     * 머리를 접었다 펴면 대화가 깜빡인다.
     */
    fun keyboardUp(previous: Boolean, oldHeight: Int, newHeight: Int, minDelta: Int): Boolean {
        if (oldHeight <= 0 || newHeight <= 0 || minDelta <= 0) return previous
        val shrunk = oldHeight - newHeight
        return when {
            shrunk >= minDelta -> true
            -shrunk >= minDelta -> false
            else -> previous
        }
    }

    /**
     * 높이가 줄어들 때 대화를 맨 아래로 따라 올릴까.
     *
     * 맨 아래를 보고 있었으면 그대로 따라간다. 위로 올려 지난 글을 읽는 중이면
     * 읽던 자리를 지킨다 — 다만 입력창에 커서를 두고 키보드를 올린 것이면
     * 지금 쓰려는 것이므로 따라간다.
     */
    fun follow(atBottom: Boolean, draftFocused: Boolean): Boolean = atBottom || draftFocused

    /**
     * 하단 탭 바의 높이(dp) — 레이아웃(`@id/tabBar`)과 같은 값 (v4.5.0).
     *
     * 대표님 보고(12-12): "키보드가 있으면 보이는 양이 너무 작다". 키보드가
     * 올라온 워크스페이스·대화방에서는 이 58dp를 대화에 내준다.
     */
    const val TAB_BAR_DP = 58

    /**
     * 하단 탭 바를 숨길까 (v4.5.0).
     *
     * **워크스페이스(방 목록·대화방)** 에서 키보드가 올라와 있으면 숨긴다 —
     * 대화가 그만큼 더 보이고, 탭을 옮길 일은 키보드를 내린 뒤의 일이다.
     * 홈허브·설정에서는 주소를 적거나 값을 넣는 중에도 화면을 옮길 수 있어야
     * 하므로 그대로 둔다. 키보드가 내려가면 [imeUp]이 거짓이 되어 다시 보인다.
     */
    fun hideTabBar(workspace: Boolean, imeUp: Boolean): Boolean = workspace && imeUp
}
