package com.taekyeong.phonelink

import android.content.Context

/**
 * LG TV 직접 제어를 릴레이에 붙이는 자리 (v4.7.4).
 *
 * [HomeHubRelayClient] 가 홈허브 명령을 받으면, 앱을 눌러 처리하기 **전에** 여기에
 * 물어본다. TV 명령이고 설정이 갖춰져 있으면 이 폰이 집 LAN 에서 직접 켜고(WOL)
 * 조종하고(SSAP), 아니면 `null` 을 돌려주어 예전 길(ThinQ 앱 누르기)로 넘어간다 —
 * TV 설정을 안 한 폰에서는 아무것도 달라지지 않는다.
 *
 * 페어링 키는 처음 한 번 TV 화면의 「허용」을 받아 TV 가 준 값을 [Prefs] 에 저장한다.
 * 그 뒤로는 저장된 키로 등록하므로 TV 가 다시 묻지 않는다.
 */
object LgTvControl {

    /** 폰에 저장된 TV 설정. */
    fun settings(ctx: Context): LgTvLan.Settings = LgTvLan.Settings(
        host = Prefs.lgTvHost(ctx),
        mac = Prefs.lgTvMac(ctx),
        clientKey = Prefs.lgTvClientKey(ctx)
    )

    /**
     * 이 명령을 TV 직접 제어로 처리한다.
     *
     * @return `null` 이면 TV 명령이 아니다(기존 길로). 그 밖에는 (성공 여부, 보고할 말).
     */
    fun handle(ctx: Context, command: HomeHubRelay.Command): Pair<Boolean, String>? {
        if (!Prefs.lgTvLanOn(ctx)) return null
        return when (val plan = LgTvLan.plan(command, settings(ctx))) {
            is LgTvLan.Plan.NotLan -> null
            is LgTvLan.Plan.Unavailable -> false to plan.message
            is LgTvLan.Plan.Wake -> wake(plan)
            is LgTvLan.Plan.Remote -> remote(ctx, plan)
        }
    }

    private fun wake(plan: LgTvLan.Plan.Wake): Pair<Boolean, String> {
        val packet = LgTvLan.magicPacket(plan.mac)
            ?: return false to "TV의 MAC 주소를 읽지 못했어요: ${plan.mac}"
        val sent = LgTvDevices.sendMagic(packet, plan.hosts, plan.port)
        return if (sent) {
            true to LgTvLan.wakeText(plan.mac)
        } else {
            false to "TV에 전원 켜기 신호를 보내지 못했어요. 같은 Wi-Fi인지 확인해 주세요."
        }
    }

    private fun remote(ctx: Context, plan: LgTvLan.Plan.Remote): Pair<Boolean, String> {
        val outcome = LgTvLan.Session(LgTvDevices.TextSocket())
            .run(plan.endpoint, plan.uri, plan.payload, plan.clientKey)
        return when (outcome) {
            is LgTvLan.Outcome.Failed -> false to outcome.message
            is LgTvLan.Outcome.Done -> {
                val key = outcome.clientKey
                if (!key.isNullOrBlank() && key != Prefs.lgTvClientKey(ctx)) {
                    Prefs.setLgTvClientKey(ctx, key)
                }
                true to outcome.message
            }
        }
    }

    /**
     * 설정 화면의 TV 한 줄 — 왜 안 되는지가 보이게. 주소·MAC 이 비었으면 무엇을
     * 넣어야 하는지 말한다.
     */
    fun statusText(ctx: Context): String {
        if (!Prefs.lgTvLanOn(ctx)) return "꺼짐 · 켜면 홈허브의 TV 명령을 앱 누르기 없이 직접 처리합니다."
        val host = Prefs.lgTvHost(ctx)
        val mac = Prefs.lgTvMac(ctx)
        val paired = Prefs.lgTvClientKey(ctx).isNotEmpty()
        if (host.isEmpty() && mac.isEmpty()) {
            return "주소·MAC 없음 · 지금은 예전처럼 LG ThinQ 앱을 눌러 처리합니다."
        }
        val parts = ArrayList<String>()
        parts.add(if (host.isEmpty()) "주소 없음" else "주소 $host")
        parts.add(if (mac.isEmpty()) "MAC 없음(WOL 불가)" else "MAC $mac")
        parts.add(if (paired) "페어링됨" else "페어링 전(TV 화면에서 한 번 허용)")
        return parts.joinToString(" · ")
    }
}
