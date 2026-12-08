package com.taekyeong.phonelink

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.util.LruCache
import android.widget.ImageView
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 방 아바타 그림(`GET /api/media/<이름>`)을 열쇠와 함께 받아 캐시한다.
 *
 * 방 API와 같은 열쇠(`X-Mailbox-Key`)가 필요하므로 앱이 직접 받는다. 받은 그림은
 * 메모리(LRU, 16장)와 폰 안(`filesDir/office-media/`)에 두므로, 같은 사람의 말풍선이
 * 다시 그려질 때 네트워크를 쓰지 않는다.
 *
 * 한 번 실패한 주소는 기억해 두고 다시 묻지 않는다 — 방이 아바타를 지웠거나
 * 키가 바뀌었을 때 매 프레임 재시도로 배터리를 쓰지 않는다.
 */
object OfficeMedia {

    private const val MAX_BYTES = 2 * 1024 * 1024
    private const val MAX_EDGE_PX = 96
    private const val DIR = "office-media"
    private const val CONNECT_TIMEOUT_MS = 6_000
    private const val READ_TIMEOUT_MS = 8_000

    private val memory = LruCache<String, Bitmap>(16)
    private val failed = HashSet<String>()
    private val inflight = HashSet<String>()
    private val lock = Any()

    /**
     * [view]에 아바타를 채운다. 메모리에 있으면 곧바로, 아니면 배경 스레드에서
     * 받아 온 뒤 채운다. 그림이 없으면 둥근 회색 자리만 남는다.
     *
     * 화면을 다시 그리는 중에 뷰가 사라질 수 있으므로 채우기 전에 아직 붙어 있는지
     * 확인한다(사라진 뷰에 그림을 넣어도 아무 일도 일어나지 않아야 한다).
     */
    fun into(ctx: Context, avatarUrl: String, view: ImageView) {
        view.background = placeholder(ctx)
        val url = avatarUrl.trim()
        if (url.isEmpty()) return

        memory.get(url)?.let { bmp ->
            view.setImageDrawable(rounded(ctx, bmp))
            return
        }
        synchronized(lock) {
            if (url in failed || url in inflight) return
            inflight.add(url)
        }
        Bg.start("office-avatar") {
            val bmp = try {
                load(ctx, url)
            } catch (t: Throwable) {
                null
            }
            synchronized(lock) { inflight.remove(url) }
            if (bmp == null) {
                synchronized(lock) { if (failed.size < 200) failed.add(url) }
                return@start
            }
            memory.put(url, bmp)
            view.post {
                if (view.parent != null) view.setImageDrawable(rounded(ctx, bmp))
            }
        }
    }

    /** 이 폰에 캐시된 아바타를 모두 지운다(설정에서 열쇠·방을 바꿨을 때). */
    fun clear(ctx: Context) {
        memory.evictAll()
        synchronized(lock) {
            failed.clear()
            inflight.clear()
        }
        try {
            File(ctx.filesDir, DIR).listFiles()?.forEach { it.delete() }
        } catch (t: Throwable) {
            // 캐시는 지워지지 않아도 동작에 지장이 없다.
        }
    }

    // ---------------------------------------------------------------- 받기

    private fun load(ctx: Context, url: String): Bitmap? {
        val absolute = if (url.startsWith("http://") || url.startsWith("https://")) {
            url
        } else {
            Prefs.officeBase(ctx).trim().trimEnd('/') + "/" + url.trimStart('/')
        }
        val file = File(File(ctx.filesDir, DIR), fileName(absolute))

        // 폰에 있으면 그것부터. 깨졌으면 지우고 새로 받는다.
        if (file.isFile && file.length() > 0L) {
            val cached = decode(file.readBytes())
            if (cached != null) return cached
            try {
                file.delete()
            } catch (t: Throwable) {
                // 다음에 다시 시도한다.
            }
        }

        val bytes = httpGet(ctx, absolute) ?: return null
        val bmp = decode(bytes) ?: return null
        try {
            file.parentFile?.mkdirs()
            file.writeBytes(bytes)
        } catch (t: Throwable) {
            // 디스크 캐시는 없어도 된다.
        }
        return bmp
    }

    private fun httpGet(ctx: Context, absolute: String): ByteArray? {
        val key = Prefs.officeKey(ctx).trim()
        if (key.isEmpty()) return null
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(absolute).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                useCaches = false
                setRequestProperty("User-Agent", "Linkong/4.1.0 (Android)")
                setRequestProperty("Accept", "image/*")
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("X-Mailbox-Key", key)
            }
            if (conn.responseCode !in 200..299) return null
            val input: InputStream = conn.inputStream ?: return null
            val buf = ByteArrayOutputStream()
            val chunk = ByteArray(8 * 1024)
            var total = 0
            input.use { stream ->
                while (total < MAX_BYTES) {
                    val n = stream.read(chunk)
                    if (n <= 0) break
                    val take = minOf(n, MAX_BYTES - total)
                    buf.write(chunk, 0, take)
                    total += take
                }
            }
            return buf.toByteArray()
        } catch (t: Throwable) {
            return null
        } finally {
            try {
                conn?.disconnect()
            } catch (t: Throwable) {
                // already gone
            }
        }
    }

    /** 긴 변 [MAX_EDGE_PX]px로 줄여 디코드한다 — 말풍선 아바타는 26dp다. */
    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_EDGE_PX) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (t: Throwable) {
            null
        }
    }

    // --------------------------------------------------------------- 모양

    private fun rounded(ctx: Context, bmp: Bitmap) =
        RoundedBitmapDrawableFactory.create(ctx.resources, bmp).apply {
            isCircular = false
            cornerRadius = 8f * ctx.resources.displayMetrics.density
            setAntiAlias(true)
        }

    private fun placeholder(ctx: Context) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 8f * ctx.resources.displayMetrics.density
        setColor(0xFFE2E8F0.toInt())
    }

    /** 디스크 캐시 이름: 주소에서 뽑은 안전한 파일 이름. */
    private fun fileName(url: String): String {
        val raw = url.substringAfterLast('/').ifEmpty { url }
        val safe = raw.filter { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' }
            .takeLast(80)
        return if (safe.isEmpty()) "avatar.png" else safe
    }
}
