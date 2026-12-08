package com.taekyeong.phonelink

import java.net.URLDecoder

/**
 * 주인이 붙여넣은 것에서 방 열쇠만 뽑는다: 열쇠 자체(48자 hex 또는 `amk_…`),
 * 초대 URL(`https://…/r/ROOM#k=…`), `?k=`가 붙은 URL. 붙여넣은 글의 나머지는
 * 버리고 열쇠만 남긴다.
 *
 * 안드로이드에 기대지 않으므로 단위 테스트가 그대로 부른다.
 */
object OfficeKey {

    /** 방 주인 열쇠: `~/.agenttalk/owner.token` — hex 48자. */
    private val OWNER = Regex("""[0-9a-fA-F]{48}""")

    /** 예전 워커의 방 참여자 열쇠. */
    private val AMK = Regex("""amk_[A-Za-z0-9_-]{20,}""")

    private val PARAM = Regex("""[#?&]k=([^&\s]+)""")

    fun parse(raw: String): String {
        val text = raw.trim()
        if (text.isEmpty()) return ""
        AMK.find(text)?.let { return it.value }
        PARAM.find(text)?.groupValues?.get(1)?.let { encoded ->
            val decoded = try {
                URLDecoder.decode(encoded, "UTF-8")
            } catch (e: Exception) {
                encoded
            }
            val fromUrl = decodeKey(decoded)
            if (fromUrl.isNotEmpty()) return fromUrl
        }
        OWNER.find(text)?.let { return it.value }
        return text
    }

    /** `#k=` 안의 값이 URL 인코딩됐거나 다른 형식이어도 열쇠만 남긴다. */
    private fun decodeKey(value: String): String {
        val v = value.trim()
        AMK.find(v)?.let { return it.value }
        OWNER.find(v)?.let { return it.value }
        return v
    }

    fun tail(key: String): String = if (key.length <= 4) "…" else "…" + key.takeLast(4)

    /** 방 주인 열쇠(48자 hex) 또는 `amk_` 열쇠. */
    fun looksValid(key: String): Boolean {
        val k = key.trim()
        return OWNER.matches(k) || AMK.matches(k)
    }

    /**
     * 받을 수 없는 열쇠면 그 이유 한 줄, 받을 수 있으면 null.
     * 설정 화면과 `OfficeClient`가 같은 문구를 쓴다.
     */
    fun problem(key: String): String? {
        val k = key.trim()
        return when {
            k.isEmpty() ->
                "방 열쇠가 없습니다. 앱 설정 > 태경비서실에 방 주인 열쇠(48자)나 초대링크(#k=…)를 " +
                    "붙여넣으면 이 폰에만 저장됩니다."
            // 공간 관리 열쇠는 방의 글 목록을 열지 못한다.
            k.startsWith("ams_") ->
                "공간 관리 열쇠(ams_)가 아닌 방 주인 열쇠(48자 hex)를 넣어 주세요."
            // 보내기 확인값은 예전 텍스트 프로토콜의 한 글짜리 티켓이다.
            k.startsWith("amt_") ->
                "보내기 확인값(amt_)은 이제 쓰지 않습니다. 방 주인 열쇠(48자 hex)를 넣어 주세요."
            !looksValid(k) ->
                "열쇠 형식이 아닙니다. 방 주인 열쇠(48자 hex)나 amk_ 열쇠, #k=… 가 든 초대링크를 " +
                    "붙여넣어 주세요."
            else -> null
        }
    }
}
