package com.taekyeong.phonelink

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** 대화 한 줄의 화면 요소 (v4.4.3). */
class DeskRow(
    val root: View,
    val badge: TextView,
    val photo: ImageView,
    val who: TextView,
    val whenText: TextView,
    val body: TextView
)

/**
 * 워크스페이스의 대화 행 그리기 (v4.4.3).
 *
 * v4.4.2까지는 방의 글을 `이름 · 본문` 한 줄씩 이어 붙인 TextView 하나로 그렸다.
 * 그래서 누가 쓴 글인지 읽기 어려웠고, 서버가 주는 `avatar_url`도 쓰이지 않았다.
 * 이제 글마다 **[원형 아바타] [이름(고유색) · 시각] [말풍선]** 행으로 그린다:
 *
 * - `avatar_url`이 있으면 원형 사진을 비동기로 올린다(https만, 메모리 캐시).
 * - 사진이 없거나 오기 전에는 참여자 고유 색 원형 배지에 이모지/초성
 *   ([DeskSpeakers])이 남아 있어, 사진이 없어도 누가 쓴 글인지 읽힌다.
 * - 내 글은 다른 바탕색([R.drawable.bg_bubble_mine])과 `나` 이름으로 갈린다.
 *
 * 화면 요소만 만든다 — 방 API·저장은 부르지 않는다.
 */
object DeskUi {

    fun inflateRow(parent: ViewGroup): DeskRow {
        val root = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_message_row, parent, false)
        return DeskRow(
            root = root,
            badge = root.findViewById(R.id.badgeAvatar),
            photo = root.findViewById(R.id.imgAvatar),
            who = root.findViewById(R.id.tvWho),
            whenText = root.findViewById(R.id.tvWhen),
            body = root.findViewById(R.id.tvBody)
        )
    }

    /**
     * 글 하나를 [row]에 채운다. [textSizeSp]는 도구 모음의 `가 -`/`가 +` 값이고,
     * [avatarUrl]은 이미 https 절대 주소로 해결된 값([DeskAvatar.resolve])이다.
     */
    fun bindRow(row: DeskRow, line: OfficeClient.ChatLine, textSizeSp: Int, avatarUrl: String?) {
        val speaker = DeskSpeakers.of(line.who, line.mine, line.role)
        row.badge.text = speaker.label
        row.badge.background = circle(speaker.color)
        row.who.text = speaker.name
        row.who.setTextColor(speaker.color)
        row.whenText.text = RoomDetail.clock(line.time)
        row.body.text = RoomDetail.clean(line.text).ifEmpty { " " }
        row.body.textSize = DeskFont.clamp(textSizeSp).toFloat()
        row.body.setBackgroundResource(
            if (line.mine) R.drawable.bg_bubble_mine else R.drawable.bg_bubble_other
        )
        // 사진이 없으면 색 배지가 그대로 남는다.
        row.photo.visibility = View.GONE
        if (avatarUrl != null) {
            row.badge.visibility = View.VISIBLE
            Avatars.load(row.photo, avatarUrl) {
                row.badge.visibility = if (it) View.GONE else View.VISIBLE
            }
        } else {
            row.badge.visibility = View.VISIBLE
        }
    }

    /**
     * 대화 [lines]의 마지막 [limit]줄을 [container]에 그린다. 그린 줄 수를 돌려준다.
     * 컨테이너를 비우고 새로 그리므로 호출한 쪽이 스크롤만 맞추면 된다.
     */
    fun renderChat(
        container: LinearLayout,
        lines: List<OfficeClient.ChatLine>,
        limit: Int,
        textSizeSp: Int,
        baseUrl: String
    ): Int {
        container.removeAllViews()
        if (lines.isEmpty()) return 0
        val shown = lines.takeLast(limit.coerceAtLeast(1))
        val ctx: Context = container.context
        for (line in shown) {
            try {
                val row = inflateRow(container)
                bindRow(row, line, textSizeSp, DeskAvatar.resolve(baseUrl, line.avatarUrl))
                container.addView(
                    row.root,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
            } catch (t: Throwable) {
                CrashCatcher.note(ctx, "대화 한 줄 그리기", t)
            }
        }
        return shown.size
    }

    /** 참여자 색 원형. */
    fun circle(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    /** 카드 머리의 방 아바타 — 방 이름 첫 글자. */
    fun bindRoomAvatar(view: TextView, label: String) {
        val speaker = DeskSpeakers.of(label)
        view.text = speaker.label
        view.background = circle(speaker.color)
        view.setTextColor(ContextCompat.getColor(view.context, android.R.color.white))
    }
}

/**
 * 말풍선 아바타 사진 (v4.4.3).
 *
 * 서버가 주는 `avatar_url`을 원형으로 잘라 **메모리 캐시**에 둔다. 방을 여러 개
 * 띄워도 같은 사진을 다시 받지 않고, 사진이 없거나 실패하면 화면은 색 배지를
 * 그대로 둔다(빈 자리 없음). 네트워크는 https만 — [DeskAvatar.resolve]가 이미
 * 걸러 주지만, 리다이렉트로 http로 내려가는 것도 막는다.
 */
object Avatars {

    private const val MAX_PX = 128
    private const val UA = "Linkong/4.4.3 (Android)"

    private val cache = LruCache<String, Bitmap>(64)
    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    private val loading = HashSet<String>()

    /**
     * [view]에 [url]의 원형 사진을 올린다. 성공 여부를 [done]으로 알린다
     * (성공하면 색 배지를 숨기고, 실패하면 그대로 둔다).
     */
    fun load(view: ImageView, url: String, done: (Boolean) -> Unit) {
        val tag = url
        view.tag = tag
        cache.get(url)?.let {
            view.setImageBitmap(it)
            view.visibility = View.VISIBLE
            done(true)
            return
        }
        synchronized(loading) {
            if (!loading.add(url)) return
        }
        pool.execute {
            val bitmap = fetch(url)
            val round = bitmap?.let { circular(it) }
            main.post {
                synchronized(loading) { loading.remove(url) }
                if (round != null) cache.put(url, round)
                val same = view.tag == tag
                if (same && round != null) {
                    view.setImageBitmap(round)
                    view.visibility = View.VISIBLE
                }
                if (same) done(round != null)
            }
        }
    }

    private fun fetch(url: String): Bitmap? {
        var conn: HttpURLConnection? = null
        return try {
            val parsed = URL(url)
            if (!parsed.protocol.equals("https", true)) return null
            conn = parsed.openConnection() as HttpURLConnection
            conn.connectTimeout = 6_000
            conn.readTimeout = 8_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", UA)
            conn.inputStream.use { BitmapFactory.decodeStream(it) }
        } catch (t: Throwable) {
            null
        } finally {
            try {
                conn?.disconnect()
            } catch (ignored: Throwable) {
                // nothing to close
            }
        }
    }

    /** 원형으로 잘라 [MAX_PX] 이하로 줄인다. */
    fun circular(source: Bitmap): Bitmap {
        val size = minOf(source.width, source.height).coerceAtMost(MAX_PX).coerceAtLeast(1)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        return out
    }
}
