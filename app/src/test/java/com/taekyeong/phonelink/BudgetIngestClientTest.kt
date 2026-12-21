package com.taekyeong.phonelink

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.ServerSocket as JdkServerSocket

class BudgetIngestClientTest {

    private var stub: StubServer? = null

    @After
    fun tearDown() {
        stub?.close()
        stub = null
    }

    private fun startServer(status: Int, body: String): String {
        val server = StubServer(status, body)
        stub = server
        return "http://127.0.0.1:${server.port}"
    }

    @Test
    fun `알림을 보내면 토큰과 JSON 본문이 그대로 도착한다`() {
        val base = startServer(
            201,
            """{"ok":true,"duplicate":false,"transaction":{"id":"tx-1"},"parsed":{"amount":5600,"memo":"스타벅스"}}""",
        )
        val payload = BudgetPayloads.build(
            appName = "삼성카드",
            title = "삼성카드",
            text = "12/13 09:12 스타벅스 5,600원 승인",
            owner = "태경",
            paidAt = "2026-12-13T09:12:00+09:00",
            packageName = "com.samsungcard.mpocket",
        )

        val result = BudgetIngestClient(timeoutMs = 5_000).post(
            "$base/api/ingest/notification",
            "tok_taeri_2026",
            payload,
        )

        val server = stub!!
        assertTrue(result.ok)
        assertEquals(201, result.code)
        assertEquals("tx-1", result.transactionId)
        assertTrue(result.preview.contains("스타벅스"))
        assertTrue(result.preview.contains("5,600원"))
        assertEquals("POST", server.method)
        assertEquals("/api/ingest/notification", server.path)
        assertEquals("Bearer tok_taeri_2026", server.authorization)
        assertTrue(server.body.contains("android-notification"))
        assertTrue(server.body.contains("삼성카드"))
    }

    @Test
    fun `이미 저장된 알림은 중복으로 알려 준다`() {
        val base = startServer(200, """{"ok":true,"duplicate":true,"transaction":null}""")

        val result = BudgetIngestClient().post(
            "$base/api/ingest/notification",
            "",
            """{"source":"android-notification","text":"5,600원 승인"}""",
        )

        assertTrue(result.ok)
        assertTrue(result.duplicate)
        assertEquals("이미 저장된 알림", result.message)
        assertEquals("", stub!!.authorization)
    }

    @Test
    fun `인증 실패는 서버가 준 문구를 그대로 보여 준다`() {
        val base = startServer(401, """{"ok":false,"error":{"code":"unauthorized","message":"로그인이 필요합니다."}}""")

        val result = BudgetIngestClient().post(
            "$base/api/ingest/notification",
            "wrong",
            """{"source":"android-notification","text":"5,600원 승인"}""",
        )

        assertFalse(result.ok)
        assertEquals(401, result.code)
        assertEquals("로그인이 필요합니다.", result.message)
    }

    @Test
    fun `서버가 꺼져 있으면 전송 실패로 남는다`() {
        val port = JdkServerSocket(0).use { it.localPort }
        val result = BudgetIngestClient(timeoutMs = 1_500).post(
            "http://127.0.0.1:$port/api/ingest/notification",
            "",
            """{"source":"android-notification","text":"5,600원 승인"}""",
        )

        assertFalse(result.ok)
        assertEquals(0, result.code)
        assertTrue(result.message.startsWith("전송 실패"))
    }

    @Test
    fun `서버 주소가 없으면 보내지 않는다`() {
        val result = BudgetIngestClient().post("", "", "{}")
        assertFalse(result.ok)
        assertEquals("서버 주소가 설정되지 않았습니다.", result.message)
    }

    /**
     * 테스트용 최소 HTTP 서버 — 한 번의 요청을 받아 정해진 응답을 돌려준다.
     * (jdk.httpserver 모듈을 쓰지 않고 소켓만으로 처리해 어느 JVM에서든 돌아간다.)
     */
    private class StubServer(private val status: Int, private val responseBody: String) {
        private val socket = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        var method: String = ""
        var path: String = ""
        var authorization: String = ""
        var body: String = ""
        private val thread = Thread {
            while (!socket.isClosed) {
                try {
                    socket.accept().use { client -> handle(client.getInputStream(), client.getOutputStream()) }
                } catch (e: Exception) {
                    // 소켓이 닫히면 조용히 끝난다
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        private fun handle(input: InputStream, output: java.io.OutputStream) {
            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(" ")
            method = parts.getOrElse(0) { "" }
            path = parts.getOrElse(1) { "" }
            var contentLength = 0
            var chunked = false
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon <= 0) continue
                val name = line.substring(0, colon).trim()
                val value = line.substring(colon + 1).trim()
                when {
                    name.equals("Authorization", ignoreCase = true) -> authorization = value
                    name.equals("Content-Length", ignoreCase = true) -> contentLength = value.toIntOrNull() ?: 0
                    name.equals("Transfer-Encoding", ignoreCase = true) -> chunked = value.contains("chunked", true)
                }
            }
            body = when {
                chunked -> readChunked(input)
                contentLength > 0 -> String(readExactly(input, contentLength), Charsets.UTF_8)
                else -> ""
            }
            val bytes = responseBody.toByteArray(Charsets.UTF_8)
            val head = "HTTP/1.1 $status ${if (status in 200..299) "OK" else "ERROR"}\r\n" +
                "Content-Type: application/json; charset=utf-8\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n\r\n"
            output.write(head.toByteArray(Charsets.US_ASCII))
            output.write(bytes)
            output.flush()
        }

        private fun readLine(input: InputStream): String? {
            val buffer = ByteArrayOutputStream()
            while (true) {
                val byte = input.read()
                if (byte == -1) return if (buffer.size() == 0) null else buffer.toString("UTF-8")
                if (byte == '\n'.code) {
                    val bytes = buffer.toByteArray()
                    val length = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
                    return String(bytes, 0, length, Charsets.UTF_8)
                }
                buffer.write(byte)
            }
        }

        private fun readExactly(input: InputStream, length: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val chunk = ByteArray(4096)
            var remaining = length
            while (remaining > 0) {
                val read = input.read(chunk, 0, minOf(chunk.size, remaining))
                if (read <= 0) break
                out.write(chunk, 0, read)
                remaining -= read
            }
            return out.toByteArray()
        }

        private fun readChunked(input: InputStream): String {
            val out = ByteArrayOutputStream()
            while (true) {
                val sizeLine = readLine(input) ?: break
                val size = sizeLine.trim().substringBefore(';').toIntOrNull(16) ?: break
                if (size == 0) {
                    readLine(input)
                    break
                }
                out.write(readExactly(input, size))
                readLine(input) // 청크 뒤 CRLF
            }
            return out.toString("UTF-8")
        }

        fun close() {
            runCatching { socket.close() }
        }
    }
}
