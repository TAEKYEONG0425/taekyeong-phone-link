package com.taekyeong.phonelink

/**
 * 설정 화면의 스위치가 **보여야 하는 값**과, 권한 창이 닫힌 뒤의 처리 (v4.2.1).
 *
 * 안드로이드 클래스를 쓰지 않는 순수 Kotlin이라 기기 없이 `gradle test`로 그대로
 * 시험한다([MainSwitchesTest]). 안드로이드 쪽(스위치·권한 창)은
 * [MainActivity]가 맡고, "무엇이 참이어야 하는가"만 여기에 모아 둔다.
 *
 * 둘 다 같은 모양의 증상에서 나왔다 — **스위치가 주인의 뜻과 다르게 보이는 것**과,
 * **주인이 부탁하지 않은 대기가 저절로 서는 것**.
 */
object MainSwitches {

    /**
     * 「펫 산책」 스위치.
     *
     * 산책을 켜 두었어도(`petWalk`) 펫을 꾹 눌러 어떤 자리에 놓아 두었으면
     * (`petPinned`) 루미는 그 자리에 머문다 — "여기 둬"라는 손짓의 뜻이기 때문이다
     * ([OverlayController]의 `roam`·`petWorkAt`·패널 이동이 모두 `petPinned`를
     * 존중한다). 문제는 그때도 스위치가 켜진 채로 보인다는 것이었다: 주인은 루미가
     * 걷지 않는 이유를 알 수 없고, 껐다 켜는 두 번의 손짓을 해야 산책이 돌아온다.
     *
     * 그래서 스위치는 "산책을 켜 두었는가"가 아니라 **"지금 실제로 걸어 다니는가"**를
     * 보여 준다. 꺼져 있으면 한 번 탭하는 것으로 끝난다 — 스위치가 다시 켜지면서
     * `petPinned`가 풀리고 산책이 돌아온다([MainActivity]의 `swPetWalk` 리스너).
     */
    fun petWalk(petWalk: Boolean, petPinned: Boolean): Boolean = petWalk && !petPinned

    /**
     * 마이크 권한 창의 결과 → (지금 호출어를 켤지, 대기 요청을 남길지).
     *
     * 호출어 스위치를 눌렀는데 마이크 권한이 없으면 [MainActivity]는 권한을 묻고
     * 그동안 `pendingWake`를 세워 둔다. 결과는 두 가지다.
     *
     * - **허용**: 대기 요청이 서 있었으면 바로 이어서 호출어를 켠다(`startWake`).
     * - **거절**: 아무것도 켜지 않고, 대기 요청도 **지운다**(`pending`은 언제나 false).
     *
     * 지우는 쪽이 핵심이다. 요청을 남겨 두면 며칠 뒤 주인이 채팅의 🎤를 눌러
     * 마이크를 허용하는 순간, 그와 아무 상관 없는 호출어 대기까지 함께 켜진다 —
     * 마이크가 열린 채로 도는 줄 모르는 상태이고, 주인이 부탁한 일도 아니다.
     * 대기 요청은 한 번 쓰면 반드시 지운다.
     */
    data class MicResult(
        /** 지금 호출어 대기를 켜야 하는가. */
        val startWake: Boolean,
        /** 다음 결과를 기다릴 대기 요청이 남았는가 — 언제나 false다. */
        val pending: Boolean
    )

    fun afterMicPermission(granted: Boolean, pending: Boolean): MicResult =
        MicResult(startWake = granted && pending, pending = false)

    /**
     * 「금콩아」 호출어 스위치가 보여야 하는 값 (v4.2.2).
     *
     * 스위치를 켰는데 마이크 권한이 없으면 [MainActivity]는 권한 창을 띄우고
     * `pendingWake`를 세운다. 그런데 스위치 그림은 주인이 누른 그대로 켜져 있어서,
     * 권한 창에서 **거절**하면 `pendingWake`만 꺼지고 스위치는 켜진 채로 남았다 —
     * 설정 화면을 닫았다 다시 열어 `Prefs.wakeOn`을 읽기 전까지 그대로다. 주인은
     * "켜 뒀는데 왜 안 듣지"를 보게 되고, 서비스가 스스로 멈춘 경우(연속 오류·권한
     * 회수)에도 같은 어긋남이 생긴다.
     *
     * 그래서 스위치는 언제나 저장된 값(`wakeOn`)을 따른다. 다만 권한 창이 떠 있는
     * 동안(`pending`)은 주인이 방금 한 손짓을 그대로 보여 준다 — 창이 닫히는 순간
     * [MainActivity]의 권한 콜백이 결과를 반영하므로(허용 → `startWake`, 거절 →
     * `pending`을 지우고 이 값이 곧바로 꺼짐), 켜진 채 남는 일은 없다. 이 한 줄이
     * 없으면 권한 창이 뜨는 사이에 스위치가 혼자 꺼져, 주인은 누른 것이 먹히지
     * 않은 줄 안다.
     *
     * 대기 요청은 한 번 쓰면 반드시 지워지므로([afterMicPermission]), `pending`이
     * 참인 채로 남아 스위치가 켜져 있는 상태도 오래가지 않는다.
     */
    fun wake(wakeOn: Boolean, pending: Boolean): Boolean = wakeOn || pending
}
