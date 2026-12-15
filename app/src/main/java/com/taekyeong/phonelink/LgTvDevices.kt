package com.taekyeong.phonelink

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.Base64

/**
 * LG TV 와 실제로 주고받는 소켓 (v4.7.4).
 *
 * [LgTvLan] 이 정한 글을 그대로 보낸다 — 여기에는 **전송 수단**만 있다.
 *
 * - UDP: 매직 패킷 한 번([UdpSink]). 브로드캐스트를 위해 `broadcast = true`.
 * - WebSocket: webOS SSAP 는 `ws://TV_IP:3000` 의 WebSocket 이다. 이 앱에는 WebSocket
 *   라이브러리가 없고(의존성을 늘리지 않는다), 필요한 것은 텍스트 한 줄 주고받기뿐이라
 *   RFC 6455 의 최소한만 직접 구현했다 — 클라이언트 핸드셰이크, 마스킹된 텍스트
 *   프레임 보내기, 받은 프레임 풀기(연속 프레임·ping/pong·close).
 *
 * 시험은 [LgTvLan.TextSocket] 인터페이스에 가짜를 넣어 돌고([LgTvLanTest]), 이 파일은
 * 기기에서만 쓰인다.
 */
object LgTvDevices {

    /** 매직 패킷을 [LgTvLan.Plan.Wake.hosts] 로 차례로 보낸다. 하나라도 나갔으면 성공. */
    fun sendMagic(packet: ByteArray, hosts: List<String>, port: Int): Boolean {
        var sent = false
        for (host in hosts) {
            try {
                DatagramSocket().use { socket ->
                    socket.broadcast = true
                    val address = InetAddress.getByName(host)
                    socket.send(DatagramPacket(packet, packet.size, address, port))
                    sent = true
                }
            } catch (t: Throwable) {
                // 다음 주소로 — 하나가 막혀도 나머지 길이 있다.
            }
        }
        return sent
    }

    /**
     * 한 줄짜리 WebSocket 클라이언트. `ws://` 만(집 LAN 이라 TLS 없음).
     */
    class TextSocket : LgTvLan.TextSocket {

        private var socket: Socket? = null
        private var input: InputStream? = null
        private var output: java.io.OutputStream? = null

        /** 조각난 프레임을 이어 붙이는 곳. */
        private val pending = StringBuilder()

        override fun open(host: String, port: Int, timeoutMs: Int): Boolean {
            return try {
                val s = Socket()
                s.connect(InetSocketAddress(host, port), timeoutMs)
                s.soTimeout = timeoutMs
                socket = s
                input = s.getInputStream()
                output = s.getOutputStream()
                handshake(host, port)
            } catch (t: Throwable) {
                close()
                false
            }
        }

        /** `GET / HTTP/1.1` + `Upgrade: websocket` — 101 이 아니면 실패. */
        private fun handshake(host: String, port: Int): Boolean {
            val key = Base64.getEncoder().encodeToString(ByteArray(16).also { SecureRandom().nextBytes(it) })
            val request = buildString {
                append("GET / HTTP/1.1\r\n")
                append("Host: ").append(host).append(':').append(port).append("\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Key: ").append(key).append("\r\n")
                append("Sec-WebSocket-Version: 13\r\n")
                append("Origin: http://").append(host).append(':').append(port).append("\r\n")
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

        override fun send(text: String): Boolean {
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

        override fun receive(timeoutMs: Int): String? {
            val s = socket ?: return null
            try {
                s.soTimeout = timeoutMs
                while (true) {
                    val frame = readFrame() ?: return null
                    when (frame.opcode) {
                        OP_TEXT, OP_CONT -> {
                            pending.append(String(frame.payload, Charsets.UTF_8))
                            if (frame.fin) {
                                val text = pending.toString()
                                pending.setLength(0)
                                if (text.isNotEmpty()) return text
                            }
                        }
                        OP_PING -> writeFrame(OP_PONG, frame.payload)
                        OP_PONG -> Unit
                        OP_CLOSE -> {
                            close()
                            return null
                        }
                        else -> Unit
                    }
                }
            } catch (t: Throwable) {
                return null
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

        override fun close() {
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
        }
    }
}
