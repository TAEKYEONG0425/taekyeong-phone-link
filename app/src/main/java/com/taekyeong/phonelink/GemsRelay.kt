package com.taekyeong.phonelink

import android.content.Context

/**
 * 오라클 중계(`GET /api/gems/snapshot`) **읽기 전용** 클라이언트 (v4.7.0).
 *
 * 집 PC 는 GEMS 를 그대로 돌리고(검색기·AI 점수·주문 실행), 현황 JSON 만 오라클 서버에
 * 올려 둔다. 폰은 **Tailscale 을 켜지 않고** 오라클 주소만으로 그 현황을 읽는다.
 *
 *   GET {relay}/api/gems/snapshot      Authorization: Bearer <중계 열쇠>
 *
 * 지키는 것
 *  - 중계에는 주문·정지 요청을 보내지 않는다. 이 객체에는 GET 하나뿐이다.
 *  - 열쇠는 폰의 SharedPreferences 에만 두고 로그·크래시 기록에 남기지 않는다
 *    ([CrashCatcher]에 넘기는 것은 상태 코드와 오류 종류뿐).
 *  - 서버가 거절하면 서버가 준 문구를 그대로 보여 준다(앱이 지어내지 않는다).
 */
object GemsRelay {

    /** 저장된 중계 주소. 잘못된 값이면 기본 오라클 주소로 돌아간다. */
    fun base(ctx: Context): String = baseFrom(Prefs.gemsRelayBase(ctx))

    /** 설정 값이 비었거나 틀리면 오라클 기본 주소로 — 게이트웨이 기본값(Tailscale)과 섞이지 않게. */
    fun baseFrom(raw: String?): String =
        GemsJson.normalizeBase(raw, GemsJson.GEMS_RELAY_DEFAULT) ?: GemsJson.GEMS_RELAY_DEFAULT

    fun token(ctx: Context): String = Prefs.gemsRelayToken(ctx)

    /** 중계 열쇠가 비어 있는지 — 화면 안내에 쓴다. */
    fun configured(ctx: Context): Boolean = token(ctx).isNotBlank()

    /** 연결 확인용 — 중계 상태만(`meta.sections`) 확인하는 같은 스냅샷 경로를 읽는다. */
    const val SNAPSHOT = GemsJson.RELAY_SNAPSHOT

    class Res(
        val ok: Boolean,
        val code: Int,
        val body: String,
        val error: String?,
        val relay: GemsJson.Relay?
    )

    fun fetch(ctx: Context): Res = fetch(ctx, base(ctx), token(ctx))

    fun fetch(ctx: Context, base: String, token: String): Res {
        val res = GemsApi.getWith(ctx, base, token, SNAPSHOT)
        val relay = GemsJson.relay(res.body)
        if (!res.ok) {
            return Res(false, res.code, res.body, message(res.code, relay, res.error), relay)
        }
        if (relay == null) {
            return Res(false, res.code, res.body, "중계 응답을 해석하지 못했습니다(JSON 이 아님)", null)
        }
        if (!relay.ok) {
            return Res(false, res.code, res.body, relay.error ?: relay.code ?: "중계가 요청을 거절했습니다", relay)
        }
        return Res(true, res.code, res.body, null, relay)
    }

    /**
     * 실패를 사람 말로. 중계가 `{ok:false, code, error}` 를 200 으로 돌려주는 경우와
     * 오라클의 인증 관문(401)이 먼저 막는 경우가 있어 둘을 함께 본다.
     */
    private fun message(code: Int, relay: GemsJson.Relay?, fallback: String?): String {
        val server = relay?.error?.trim()?.ifEmpty { null }
        return when {
            code == 401 || code == 403 ->
                "중계 열쇠가 필요합니다 · 설정에서 GEMS 중계 토큰을 넣어 주세요" +
                    (server?.let { " (서버: $it)" } ?: "")
            code == 404 -> "중계 주소를 찾지 못했습니다 · 주소를 확인하세요"
            code == 503 -> server ?: "오라클 중계가 꺼져 있습니다 · 서버에 GEMS_RELAY_TOKEN 이 필요합니다"
            code == 413 -> server ?: "중계 스냅샷이 상한을 넘었습니다"
            code in 500..599 -> "오라클 중계 오류(HTTP $code)"
            else -> server ?: fallback ?: "중계 요청 실패(HTTP $code)"
        }
    }

    /** 설정 화면의 '연결 확인' — 주소·열쇠를 저장하기 전에 그 값으로 한 번 읽어 본다. */
    fun check(ctx: Context, base: String?, token: String?): String {
        val address = GemsJson.normalizeBase(base ?: "", GemsJson.GEMS_RELAY_DEFAULT)
            ?: return "https:// 로 시작하는 주소를 넣어 주세요"
        val res = fetch(ctx, address, token ?: "")
        return if (res.ok) {
            val relay = res.relay!!
            val sections = relay.sections.keys.toList()
            buildString {
                append("중계 응답 OK")
                relay.version?.let { append(" · ").append(it) }
                relay.updatedAt?.let { at -> GemsJson.clock(at)?.let { append(" · 최신 ").append(it) } }
                append("\n받은 메뉴: ")
                append(if (sections.isEmpty()) "없음(집 PC가 아직 올리지 않았습니다)" else sections.joinToString(", "))
                relay.missing.takeIf { it.isNotEmpty() }?.let { append("\n아직 안 온 메뉴: ").append(it.joinToString(", ")) }
            }
        } else {
            res.error ?: "응답이 없습니다"
        }
    }

    // ------------------------------------------------------------ 직전 스냅샷 캐시 (v4.9.0)

    /**
     * 마지막으로 성공한 중계 스냅샷을 앱 저장소에 남길 때 쓰는 파일.
     *
     * 집 PC 가 일부 섹션만 올리거나 앱을 다시 켰을 때, 오지 않은 섹션을 직전 값으로 채우기 위해서다.
     * 중계 열쇠는 담지 않는다(서버가 준 본문만). 상한을 넘으면 저장하지 않는다.
     */
    private const val CACHE = "gems-relay-cache.json"
    private const val CACHE_LIMIT = 3_000_000

    fun cached(ctx: Context): GemsJson.Relay? = try {
        val file = java.io.File(ctx.filesDir, CACHE)
        if (!file.isFile || file.length() > CACHE_LIMIT) null
        else GemsJson.relay(file.readText(Charsets.UTF_8))?.takeIf { it.sections.isNotEmpty() }
    } catch (t: Throwable) {
        CrashCatcher.note(ctx, "GEMS 캐시 읽기", t)
        null
    }

    fun store(ctx: Context, relay: GemsJson.Relay) {
        try {
            val body = GemsMerge.encode(relay)
            if (body.length > CACHE_LIMIT) return
            // 15초마다 화면을 다시 그려도 같은 내용을 계속 쓰지 않는다(내용이 바뀌면 바로, 아니면 1분에 한 번).
            val stamp = System.currentTimeMillis()
            if (body.hashCode() == lastBody && stamp - lastWrite < 60_000L) return
            lastBody = body.hashCode()
            lastWrite = stamp
            val file = java.io.File(ctx.filesDir, CACHE)
            val temp = java.io.File(ctx.filesDir, CACHE + ".tmp")
            temp.writeText(body, Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                file.writeText(body, Charsets.UTF_8)
                temp.delete()
            }
        } catch (t: Throwable) {
            CrashCatcher.note(ctx, "GEMS 캐시 저장", t)
        }
    }

    private var lastBody: Int = 0
    private var lastWrite: Long = 0L
}
