package com.taekyeong.phonelink

import java.net.URI

/**
 * 비서실 주소의 **순수한 부분** (v4.4.1).
 *
 * v4.4.0까지 설정 화면은 주인이 붙여 넣은 링크를 `office_link`에만 저장했다.
 * 정작 방 요청이 쓰는 `office_base`는 저장되지 않아 기본 워커 주소 그대로였고,
 * 오라클(`https://168-110-12-217.sslip.io`) 링크를 넣어도 요청은 워커로 가서
 * `403`이 떨어졌다. 이제 링크 하나가 곧 주소다 — 링크에서 스킴+호스트(+포트)만
 * 떼어 `office_base`로 함께 저장하고, 이미 저장된 폰도 다시 입력하지 않아도
 * 되도록 [effectiveBase]가 링크 쪽 주소를 먼저 본다.
 *
 * 안드로이드 클래스를 쓰지 않으므로 기기 없이 `gradle test`로 검증한다
 * ([OfficeAddressTest]).
 */
object OfficeAddress {

    /**
     * 링크에서 `스킴://호스트[:포트]`만 남긴다. 경로·쿼리·프래그먼트·사용자 정보는
     * 버린다 — 방 코드나 열쇠가 주소에 섞여 들어가지 않게.
     *
     * `http`·`https`만 받는다. 스킴이 없거나(`host/r/x`) 알 수 없는 스킴(`ftp://`)이거나
     * 호스트가 비어 있으면(`https://`, `https:///r/x`) null이다. 기본 포트(80/443)는
     * 적지 않는다(`https://a.com:443` → `https://a.com`).
     */
    fun origin(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val uri = try {
            URI(text)
        } catch (e: Exception) {
            // 공백·역슬래시·한글 호스트처럼 URI가 읽지 못하는 글자.
            return null
        }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.trim()?.lowercase().orEmpty()
        if (host.isEmpty()) return null
        val port = uri.port
        val defaultPort = if (scheme == "https") 443 else 80
        return if (port in 1..65535 && port != defaultPort) "$scheme://$host:$port"
        else "$scheme://$host"
    }

    /**
     * 방 요청이 실제로 쓸 주소.
     *
     * 저장된 `office_base`가 없거나 **기본 워커 그대로**면 링크의 주소를 쓴다. 그래야
     * v4.4.0에서 링크만 넣어 둔 폰이 앱을 다시 켜는 것만으로 오라클을 본다.
     * 주소를 손으로 다르게 잡아 둔 폰(저장값이 기본과 다름)은 그 값을 지키고,
     * 링크에 쓸 수 있는 주소가 없으면 저장값을 그대로 돌려준다.
     */
    fun effectiveBase(savedBase: String, officeLink: String, defaultBase: String): String {
        val fallback = origin(defaultBase) ?: defaultBase.trim().trimEnd('/')
        val saved = origin(savedBase) ?: savedBase.trim().trimEnd('/')
        val linked = origin(officeLink)
        if (linked != null && (saved.isEmpty() || saved == fallback)) return linked
        return if (saved.isEmpty()) fallback else saved
    }
}
