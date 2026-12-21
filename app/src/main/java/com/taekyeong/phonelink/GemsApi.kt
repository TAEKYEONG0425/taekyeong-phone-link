package com.taekyeong.phonelink

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.URL
import javax.net.ssl.SSLException

/**
 * GEMS 게이트웨이(`gems-quant` `mobile_gateway/`) **읽기 전용** 클라이언트 (v4.6.0).
 *
 *   GET {base}/api/v1/{...}      Authorization: Bearer <토큰>
 *
 * 게이트웨이는 GET 만 노출한다(`app.py`: "금지: POST/PUT/PATCH/DELETE, 주문, Control").
 * 그래서 이 객체에도 GET 하나뿐이고, 주문·정지 같은 제어는 [GemsControl] 자리에
 * 따로 두었다 — 지금은 '열리지 않음'만 돌려준다.
 *
 * 토큰은 폰의 SharedPreferences 에만 두고 로그·크래시 기록에 남기지 않는다
 * ([CrashCatcher]에 넘기는 것은 경로와 오류 종류뿐).
 */
object GemsApi {

    private const val UA = LinkongVersion.UA
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 15_000

    /** 한 번에 읽는 최대 크기. 뉴스 200건·주문 100건이면 넉넉하다. */
    private const val MAX_BYTES = 4 * 1024 * 1024

    class Res(
        val ok: Boolean,
        val code: Int,
        val body: String,
        val error: String?
    )

    /** 저장된 게이트웨이 주소. 잘못된 값이면 기본 주소로 돌아간다. */
    fun base(ctx: Context): String =
        GemsJson.normalizeBase(Prefs.gemsBase(ctx)) ?: GemsJson.GEMS_BASE_DEFAULT

    fun token(ctx: Context): String = Prefs.gemsToken(ctx)

    /** 주소·토큰이 비어 있는지 — 화면 안내에 쓴다. */
    fun configured(ctx: Context): Boolean = token(ctx).isNotBlank()

    fun get(ctx: Context, path: String): Res = getWith(ctx, base(ctx), token(ctx), path)

    /**
     * 저장된 설정 대신 넘겨받은 주소·토큰으로 GET(v4.7.0). 오라클 중계와 PC 게이트웨이를
     * 한 화면에서 오가며 확인해야 해서, 연결 검사([GemsPanel])가 직접 주소를 넘긴다.
     */
    fun getWith(ctx: Context, base: String, token: String, path: String): Res {
        val url = try {
            URL(base + normalizePath(path))
        } catch (t: Throwable) {
            return Res(false, 0, "", "주소 형식이 올바르지 않습니다")
        }
        var connection: HttpURLConnection? = null
        return try {
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                // v5.0.4 — ↻ 새로고침이 HTTP 캐시에 묶여 예전 응답을 보여 주지 않게 한다.
                useCaches = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("Pragma", "no-cache")
                setRequestProperty("User-Agent", UA)
                val bearer = token.trim()
                if (bearer.isNotBlank()) setRequestProperty("Authorization", "Bearer $bearer")
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.let { read(it) } ?: ""
            if (code in 200..299) Res(true, code, body, null) else Res(false, code, body, httpError(code))
        } catch (e: UnknownHostException) {
            Res(false, 0, "", "주소를 찾지 못했습니다 · 주소와 인터넷 연결을 확인하세요")
        } catch (e: ConnectException) {
            Res(false, 0, "", "서버에 닿지 않습니다 · 주소와 연결을 확인하세요")
        } catch (e: SocketTimeoutException) {
            Res(false, 0, "", "응답이 없습니다 · 잠시 뒤 다시 시도하세요")
        } catch (e: SSLException) {
            Res(false, 0, "", "보안 연결(https)이 실패했습니다 · 주소를 확인하세요")
        } catch (e: Throwable) {
            Res(false, 0, "", e.javaClass.simpleName + ": " + (e.message ?: ""))
        } finally {
            try {
                connection?.disconnect()
            } catch (t: Throwable) {
                // 연결 정리 실패는 결과를 바꾸지 않는다.
            }
        }
    }

    fun httpError(code: Int): String = when (code) {
        401, 403 -> "인증 실패(HTTP $code) · GEMS 설정에서 Bearer 토큰을 확인하세요"
        404 -> "주소를 찾지 못했습니다(HTTP 404) · 게이트웨이 버전을 확인하세요"
        409 -> "서버 상태가 바뀌었습니다(HTTP 409) · 다시 시도하세요"
        in 500..599 -> "게이트웨이 오류(HTTP $code)"
        else -> "요청 실패(HTTP $code)"
    }

    private fun normalizePath(path: String): String =
        if (path.startsWith("/")) path else "/$path"

    private fun read(input: InputStream): String {
        input.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val n = stream.read(buffer)
                if (n <= 0) break
                total += n
                if (total > MAX_BYTES) break
                out.write(buffer, 0, n)
            }
            return out.toString("UTF-8")
        }
    }

    // ------------------------------------------------------------ 자주 쓰는 경로

    const val HEALTH = "/api/v1/health"
    const val ACCOUNT = "/api/v1/account"
    const val CAPITAL = "/api/v1/capital"
    const val POSITIONS = "/api/v1/positions"
    const val UNITS = "/api/v1/units"
    const val CANDIDATES = "/api/v1/candidates"
    const val NEWS = "/api/v1/news?limit=20"
    const val ORDERS = "/api/v1/orders?limit=50"
    const val FILLS = "/api/v1/fills?limit=50"
    const val STOP = "/api/v1/stop-only/status"

    fun evidencePath(ref: String): String = "/api/v1/evidence/" + encode(ref)
    fun aiPath(symbol: String): String = "/api/v1/ai/" + encode(symbol)
    fun consensusPath(symbol: String): String = "/api/v1/consensus/" + encode(symbol)

    /** 경로 한 칸에 들어가는 값 — 종목코드/후보 ID. `..`·`/`·공백을 그대로 보내지 않는다. */
    fun encode(raw: String): String {
        val safe = raw.trim()
        val out = StringBuilder()
        for (ch in safe) {
            if (ch.isLetterOrDigit() || ch == '-' || ch == '_' || ch == '.') out.append(ch)
            else out.append('%').append(String.format(java.util.Locale.US, "%02X", ch.code and 0xFF))
        }
        return out.toString()
    }
}
