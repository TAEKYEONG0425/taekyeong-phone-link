package com.taekyeong.phonelink

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.security.SecureRandom
import java.util.Base64
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * 원격 폰유즈 실시간 Push 수신용 최소 WebSocket 클라이언트 (v5.1.0).
 *
 * 이 앱에는 WebSocket 라이브러리가 없고(의존성을 늘리지 않는다 — [LgTvDevices.TextSocket] 과
 * 같은 방침), 필요한 것은 `wss://{host}/api/phone-use/ws` 에 `Authorization: Bearer` 헤더로
 * 붙어 텍스트 한 줄을 받고 `{"type":"pong"}` 을 보내는 일뿐이라 RFC 6455 의 그만큼만
 * 직접 구현했다 — TLS(wss) 연결, 클라이언트 핸드셰이크(101 확인), 마스킹된 텍스트
 * 프레임 보내기, 받은 프레임 풀기(연속 프레임·ping/pong·close).
 *
 * 서버 메시지의 뜻과 재연결 간격은 순수한 부분([PhoneUseRelay.parseWsEvent]·
 * [PhoneUseRelay.wsBackoffMs], [PhoneUseRelay.wsUrl])에 있고 여기에는 소켓만 둔다.
 */
class PhoneUseWs {

    private var socket: Socket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    /** 조각난 프레임을 이어 붙이는 곳. */
    private val pending = StringBuilder()

    @Volatile
    private var closed = false

    /**
     * [url] (`wss://host/path` 또는 `ws://host/path`)에 [token] 을 Bearer 헤더로 붙어 붙는다.
     * 101 Switching Protocols 로 답하지 않으면 닫고 false.
     */
    fun connect(url: String, token: String, timeoutMs: Int = CONNECT_MS): Boolean {
        closed = false
        return try {
            val uri = URI(url)
            val secure = uri.scheme.equals("https", true) || uri.scheme.equals("wss", true)
            val host = uri.host ?: return false
            val port = if (uri.port > 0) uri.port else if (secure) 443 else 80
            val path = (uri.rawPath ?: "/") + (if (uri.rawQuery != null) "?" + uri.rawQuery else "")
            val raw: Socket = if (secure) {
                val s = SSLSocketFactory.getDefault().createSocket() as SSLSocket
                try {
                    // HTTPS 와 같은 호스트 이름 검증 — 인증서가 이 호스트의 것이어야 한다.
                    val params = s.sslParameters
                    params.endpointIdentificationAlgorithm = "HTTPS"
                    s.sslParameters = params
                } catch (t: Throwable) {
                    // 옛 플랫폼은 파라미터를 못 받는다 — 핸드셰이크는 그대로 맺는다
                }
                s
            } else {
                Socket()
            }
            raw.connect(InetSocketAddress(host, port), timeoutMs)
            if (raw is SSLSocket) raw.startHandshake()
            raw.soTimeout = timeoutMs
            socket = raw
            input = raw.getInputStream()
            output = raw.getOutputStream()
            handshake(host, port, path, secure, token)
        } catch (t: Throwable) {
            close()
            false
        }
    }

    /** `GET {path} HTTP/1.1` + `Upgrade: websocket` + `Authorization: Bearer …` — 101 이 아니면 실패. */
    private fun handshake(host: String, port: Int, path: String, secure: Boolean, token: String): Boolean {
        val key = Base64.getEncoder().encodeToString(ByteArray(16).also { SecureRandom().nextBytes(it) })
        val defaultPort = (secure && port == 443) || (!secure && port == 80)
        val hostHeader = if (defaultPort) host else "$host:$port"
        val safeToken = HomeHubRelay.headerValue(token)
        val request = buildString {
            append("GET ").append(path).append(" HTTP/1.1\r\n")
            append("Host: ").append(hostHeader).append("\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Key: ").append(key).append("\r\n")
            append("Sec-WebSocket-Version: 13\r\n")
            append("Authorization: Bearer ").append(safeToken).append("\r\n")
            append("User-Agent: ").append(LinkongVersion.UA).append("\r\n")
            append("\r\n")
        }
        output?.write(request.toByteArray(Charsets.UTF_8))
        output?.flush()
        val header = readHeaders() ?: return false
        val status = header.lineSequence().firstOrNull().orEmpty()
        return status.contains(" 101")
    }

    /** 헤더가 끝나는 빈 줄까지. */
    private fun readHeaders(): String? {
        val stream = input ?: return null
        val buf = ByteArrayOutputStream()
        var last4 = 0
        while (buf.size() < MAX_HEADER) {
            val b = stream.read()
            if (b < 0) return null
            buf.write(b)
            last4 = (last4 shl 8) or (b and 0xFF)
            if (last4 == 0x0D0A0D0A) return buf.toString("UTF-8")
        }
        return null
    }

    /** 텍스트 한 줄을 보낸다(마스킹). */
    fun send(text: String): Boolean {
        return try {
            writeFrame(OP_TEXT, text.toByteArray(Charsets.UTF_8))
            true
        } catch (t: Throwable) {
            false
        }
    }

    private fun writeFrame(opcode: Int, payload: ByteArray) {
        val out = output ?: throw IllegalStateException("closed")
        val header = ByteArrayOutputStream()
        header.write(0x80 or opcode) // FIN + opcode
        val len = payload.size
        when {
            len < 126 -> header.write(0x80 or len)
            len < 65536 -> {
                header.write(0x80 or 126)
                header.write((len shr 8) and 0xFF)
                header.write(len and 0xFF)
            }
            else -> {
                header.write(0x80 or 127)
                for (i in 7 downTo 0) header.write(((len.toLong() shr (8 * i)) and 0xFF).toInt())
            }
        }
        // 클라이언트 → 서버 프레임은 반드시 마스킹한다(RFC 6455 5.3).
        val mask = ByteArray(4).also { SecureRandom().nextBytes(it) }
        header.write(mask)
        val masked = ByteArray(len) { i -> (payload[i].toInt() xor mask[i % 4].toInt()).toByte() }
        synchronized(this) {
            out.write(header.toByteArray())
            out.write(masked)
            out.flush()
        }
    }

    /**
     * 받은 텍스트 메시지 한 건마다 [onText] 를 부른다. 연결이 끊기거나
     * [keepGoing] 이 거짓이 되면 돌아온다. 읽기 시간 초과는 살아 있는 것으로 보고 계속 듣는다.
     */
    fun readLoop(onText: (String) -> Unit, keepGoing: () -> Boolean) {
        val s = socket ?: return
        while (!closed) {
            if (!keepGoing()) return
            val frame = try {
                s.soTimeout = READ_TIMEOUT_MS
                readFrame()
            } catch (e: SocketTimeoutException) {
                continue
            } catch (t: Throwable) {
                return
            } ?: return
            when (frame.opcode) {
                OP_TEXT, OP_CONT -> {
                    pending.append(String(frame.payload, Charsets.UTF_8))
                    if (frame.fin) {
                        val text = pending.toString()
                        pending.setLength(0)
                        if (text.isNotEmpty()) onText(text)
                    }
                }
                OP_PING -> try {
                    writeFrame(OP_PONG, frame.payload)
                } catch (t: Throwable) {
                    return
                }
                OP_PONG -> Unit
                OP_CLOSE -> {
                    close()
                    return
                }
                else -> Unit
            }
        }
    }

    private class Frame(val fin: Boolean, val opcode: Int, val payload: ByteArray)

    private fun readFrame(): Frame? {
        val stream = input ?: return null
        val b0 = stream.read()
        if (b0 < 0) return null
        val b1 = stream.read()
        if (b1 < 0) return null
        val fin = (b0 and 0x80) != 0
        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        var len = (b1 and 0x7F).toLong()
        if (len == 126L) {
            len = ((stream.read().toLong() and 0xFF) shl 8) or (stream.read().toLong() and 0xFF)
        } else if (len == 127L) {
            var v = 0L
            for (i in 0 until 8) v = (v shl 8) or (stream.read().toLong() and 0xFF)
            len = v
        }
        if (len < 0 || len > MAX_FRAME) return null
        val mask = if (masked) ByteArray(4).also { m ->
            for (i in 0 until 4) m[i] = stream.read().toByte()
        } else null
        val payload = ByteArray(len.toInt())
        var read = 0
        while (read < payload.size) {
            val n = stream.read(payload, read, payload.size - read)
            if (n <= 0) return null
            read += n
        }
        if (mask != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
            }
        }
        return Frame(fin, opcode, payload)
    }

    fun close() {
        closed = true
        try {
            socket?.close()
        } catch (t: Throwable) {
            // 이미 닫힘
        }
        socket = null
        input = null
        output = null
        pending.setLength(0)
    }

    private companion object {
        const val OP_CONT = 0x0
        const val OP_TEXT = 0x1
        const val OP_CLOSE = 0x8
        const val OP_PING = 0x9
        const val OP_PONG = 0xA
        const val MAX_HEADER = 16 * 1024
        const val MAX_FRAME = 1024 * 1024
        const val CONNECT_MS = 8_000
        const val READ_TIMEOUT_MS = 20_000
    }
}
