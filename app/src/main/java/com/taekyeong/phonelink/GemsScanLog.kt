package com.taekyeong.phonelink

import android.content.Context

/**
 * 날짜별 검색 이력 조회 (v4.8.1) — **읽기 전용 GET 두 개**.
 *
 * `docs/GEMS_SEARCH_LOG_KO.md` 는 두 길을 말한다.
 *
 *  - **오라클 중계**: `GET /api/gems/scan-days` · `GET /api/gems/scan-log/{day}`(그룹 지정).
 *    여러 날짜를 보려면 중계가 날짜별 스냅샷을 보관해야 하고, 아직 배포 전이면 404 다.
 *  - **PC 사설 API**(`mobile_gateway/swing_app.py`): `GET /api/v1/swing/scan-days` ·
 *    `GET /api/v1/swing/scan-log/{day}/{group}?offset=&limit=` (페이지 최대 250).
 *
 * 그래서 앱은 **오라클을 먼저, 사설 API 를 다음으로** 시도하고, 둘 다 없으면 그 사실을
 * 그대로 보여 준다 — 목록을 지어내지 않는다. 주문·취소로 이어지는 경로는 두지 않는다.
 */
object GemsScanLog {

    /** 페이지 최대 — 서버가 `limit` 을 250 으로 제한한다. */
    const val MAX_LIMIT = 250

    const val RELAY_DAYS = "/api/gems/scan-days"
    const val PRIVATE_DAYS = "/api/v1/swing/scan-days"

    fun limit(raw: Int): Int = raw.coerceIn(1, MAX_LIMIT)

    /** 오라클 조회 경로 — `group` 을 경로에 붙이는 모양과 질의로 보내는 모양을 둘 다 만든다. */
    fun relayPath(day: String, group: String, offset: Int = 0, limit: Int = 100): String =
        "/api/gems/scan-log/$day/$group?offset=${offset.coerceAtLeast(0)}&limit=${limit(limit)}"

    fun relayPathQuery(day: String, group: String, offset: Int = 0, limit: Int = 100): String =
        "/api/gems/scan-log/$day?group=$group&offset=${offset.coerceAtLeast(0)}&limit=${limit(limit)}"

    /** 사설 조회 경로 — `swing_app.py` 의 `@router.get("/scan-log/{day}/{group}")`. */
    fun privatePath(day: String, group: String, offset: Int = 0, limit: Int = 100): String =
        PRIVATE_DAYS.substringBefore("/scan-days") + "/scan-log/$day/$group" +
            "?offset=${offset.coerceAtLeast(0)}&limit=${limit(limit)}"

    /** 날짜·그룹 형식 — 서버에 그대로 넣기 전에 앱에서 먼저 막는다. */
    fun valid(day: String, group: String): Boolean =
        GemsScan.DATE.matches(day.trim()) && group.trim() in GemsScan.GROUPS

    class DaysResult(val ok: Boolean, val via: String, val days: List<String>, val error: String?)

    class PageResult(val ok: Boolean, val via: String, val page: GemsScan.Page?, val error: String?)

    /** 어느 길로 읽었는지 — 화면에 `오라클` / `PC` 로 표시한다. */
    const val VIA_RELAY = "오라클 중계"
    const val VIA_PRIVATE = "PC 사설 API"
    const val VIA_NONE = "없음"

    /**
     * 조회할 수 있는 날짜 — 오라클이 없으면 PC 사설 API 로 한 번 더.
     * 둘 다 실패하면 [DaysResult.ok] 가 false 이고 [DaysResult.error] 에 사유가 남는다.
     */
    fun days(ctx: Context): DaysResult {
        val tried = ArrayList<String>()
        var empty: DaysResult? = null
        for (base in bases(ctx)) {
            val res = GemsApi.getWith(ctx, base.first, base.second, RELAY_DAYS)
            if (res.ok) {
                val list = GemsScan.days(res.body)
                if (list.isNotEmpty()) return DaysResult(true, base.third, list, null)
                // 서버가 살아 있고 "아직 보관한 날짜가 없다"고 답한 경우 — 실패가 아니라 빈 목록이다.
                if (empty == null) empty = DaysResult(true, base.third, emptyList(), null)
                tried.add(base.third + ": 보관한 날짜 없음")
            } else {
                tried.add(base.third + ": " + (res.error ?: "HTTP ${res.code}"))
            }
        }
        return empty ?: DaysResult(false, VIA_NONE, emptyList(), tried.joinToString(" · "))
    }

    /**
     * 한 날짜·그룹의 페이지. 오라클이 그룹을 경로로 받는 모양과 질의로 받는 모양을 둘 다
     * 시도하고, 그래도 없으면 사설 API 를 부른다.
     */
    fun page(ctx: Context, day: String, group: String, offset: Int = 0, limit: Int = 100): PageResult {
        val date = day.trim()
        val kind = group.trim()
        if (!valid(date, kind)) {
            return PageResult(false, VIA_NONE, null, "날짜·그룹 형식이 올바르지 않습니다($date/$kind)")
        }
        val tried = ArrayList<String>()
        val bases = bases(ctx)
        val relay = bases.firstOrNull { it.third == VIA_RELAY }
        if (relay != null) {
            for (path in listOf(relayPath(date, kind, offset, limit), relayPathQuery(date, kind, offset, limit))) {
                val res = GemsApi.getWith(ctx, relay.first, relay.second, path)
                val page = if (res.ok) GemsScan.page(res.body) else null
                if (page != null && page.readable && page.items != null) {
                    return PageResult(true, VIA_RELAY, page, null)
                }
                tried.add(VIA_RELAY + ": " + (if (res.ok) "항목 없음" else res.error ?: "HTTP ${res.code}"))
            }
        }
        val priv = bases.firstOrNull { it.third == VIA_PRIVATE }
        if (priv != null) {
            val res = GemsApi.getWith(ctx, priv.first, priv.second, privatePath(date, kind, offset, limit))
            val page = if (res.ok) GemsScan.page(res.body) else null
            if (page != null && page.readable && page.items != null) {
                return PageResult(true, VIA_PRIVATE, page, null)
            }
            tried.add(VIA_PRIVATE + ": " + (if (res.ok) "항목 없음" else res.error ?: "HTTP ${res.code}"))
        }
        return PageResult(
            false, VIA_NONE, null,
            if (tried.isEmpty()) "조회할 서버가 설정되지 않았습니다" else tried.joinToString(" · ")
        )
    }

    /**
     * 시도할 서버 목록 — 설정에 저장된 **오라클 중계**(주소·열쇠)와 **PC 게이트웨이**를 그대로 쓴다.
     * 토큰이 비어 있는 쪽은 부르지 않는다(인증 없이 두드려 401 만 쌓지 않게).
     */
    private fun bases(ctx: Context): List<Triple<String, String, String>> {
        val out = ArrayList<Triple<String, String, String>>()
        val relayBase = GemsRelay.base(ctx)
        val relayToken = GemsRelay.token(ctx)
        if (relayToken.isNotBlank()) out.add(Triple(relayBase, relayToken, VIA_RELAY))
        val base = GemsApi.base(ctx)
        val token = GemsApi.token(ctx)
        if (token.isNotBlank()) out.add(Triple(base, token, VIA_PRIVATE))
        return out
    }
}
