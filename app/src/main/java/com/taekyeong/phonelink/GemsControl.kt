package com.taekyeong.phonelink

/**
 * GEMS 원격 제어(주문·긴급정지) 어댑터 자리 (v4.6.0).
 *
 * 지금 `gems-quant` `mobile_gateway/` 는 **읽기 전용**이다 (`app.py`:
 * "금지: POST/PUT/PATCH/DELETE, 주문, Control"). 읽기 토큰은 STOP 등록도
 * 승인하지 못한다(`stop_registration.py`: `READ_TOKEN_CANNOT_AUTHORIZE_STOP`).
 * 그래서 앱도 제어 요청을 보내지 않는다 — **보낸 것처럼 보이는 화면도 만들지 않는다**.
 *
 * 이 객체는 PC 쪽에 제어 API 가 열렸을 때 붙일 자리를 미리 정해 둔다:
 *
 *  - 경로: 주문 `POST /api/v1/orders`, 정지 `POST /api/v1/stop` (제안)
 *  - 자격: 읽기 토큰과 **다른** 제어 토큰([Prefs.gemsControlToken]) — 읽기 토큰으로는
 *    제어할 수 없다는 것이 서버 계약이다.
 *  - 스위치: [Prefs.gemsControlOn] (기본 꺼짐). 꺼져 있으면 버튼은 안내만 한다.
 *
 * 어댑터를 실제로 구현할 때는 [send] 한 곳만 채우면 되고, 화면은 [status] 만 본다.
 */
object GemsControl {

    const val ORDER_PATH = "/api/v1/orders"
    const val STOP_PATH = "/api/v1/stop"

    /** 지금 어댑터가 할 수 있는 일. */
    enum class Kind { READ_ONLY, CONTROL_READY }

    class Status(val kind: Kind, val reason: String) {
        val canControl: Boolean get() = kind == KIND_READY
        val label: String
            get() = when (kind) {
                Kind.CONTROL_READY -> "제어 API 연결됨"
                Kind.READ_ONLY -> "읽기 전용 · 제어 API 아직 열리지 않음"
            }
    }

    private val KIND_READY = Kind.CONTROL_READY
    private val KIND_READ_ONLY = Kind.READ_ONLY

    /**
     * 화면이 보는 상태. [enabled] 는 설정 스위치, [hasControlToken] 은 제어 토큰 저장 여부다.
     * 둘 다 갖춰져도 서버가 아직 제어 경로를 열지 않았으므로 [READ_ONLY] 다 —
     * 서버가 열리면 이 함수 한 곳만 바꾼다.
     */
    fun status(enabled: Boolean, hasControlToken: Boolean): Status = when {
        !enabled -> Status(KIND_READ_ONLY, "CONTROL_API_DISABLED_IN_SETTINGS")
        !hasControlToken -> Status(KIND_READ_ONLY, "CONTROL_TOKEN_NOT_SET")
        else -> Status(KIND_READ_ONLY, "GATEWAY_CONTROL_API_NOT_OPEN")
    }

    fun status(ctx: android.content.Context): Status =
        status(Prefs.gemsControlOn(ctx), Prefs.gemsControlToken(ctx).isNotBlank())

    /** 제어 버튼을 눌렀을 때 보여줄 설명 — 무엇이 막고 있는지, 무엇을 준비했는지. */
    fun explain(status: Status): String = buildString {
        append("GEMS 게이트웨이는 지금 읽기 전용입니다.\n")
        append("· 주문·긴급정지 요청은 보내지 않았습니다 (앱은 GET 만 합니다).\n")
        append("· 막는 사유: ").append(status.reason).append('\n')
        append("· 준비된 자리: 주문 ").append(ORDER_PATH).append(", 정지 ").append(STOP_PATH).append('\n')
        append("· 읽기 토큰은 제어 권한이 없습니다(서버가 403 READ_TOKEN_CANNOT_AUTHORIZE_STOP).\n")
        append("PC의 mobile_gateway 에 제어 API 가 열리면 이 버튼이 그 경로로 연결됩니다.")
    }

    /**
     * 나중에 보낼 요청 본문 모양(지금은 보내지 않는다). 화면 확인과 계약 문서용.
     * 값을 만들지 않는다 — 인자로 받은 것만 담는다.
     */
    fun stopIntent(reason: String, owner: String?): String = buildString {
        append('{')
        append("\"action\":\"FULL_STOP\"")
        append(",\"reason\":\"").append(escape(reason)).append('"')
        if (!owner.isNullOrBlank()) append(",\"requested_by\":\"").append(escape(owner)).append('"')
        append(",\"authority\":\"CONTROL_TOKEN_REQUIRED\"")
        append('}')
    }

    fun orderIntent(symbol: String, side: String, quantity: Long, price: Long?): String = buildString {
        append('{')
        append("\"symbol\":\"").append(escape(symbol)).append('"')
        append(",\"side\":\"").append(escape(side)).append('"')
        append(",\"quantity\":").append(quantity)
        if (price != null) append(",\"price\":").append(price)
        append(",\"authority\":\"CONTROL_TOKEN_REQUIRED\"")
        append('}')
    }

    private fun escape(raw: String): String = raw
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", " ")
}
