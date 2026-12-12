package com.taekyeong.phonelink

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * 「@태경님」 호출을 **알림 창**에 남기는 쪽 (v4.5.0).
 *
 * 셈은 [MentionNotice]가 하고(기기 없이 테스트), 여기서는 그 결과를 안드로이드
 * 알림으로 옮기기만 한다:
 *
 * 1. 방마다 마지막으로 알린 글 번호([Prefs.mentionSeen])보다 큰 글 중 나를 부른
 *    것만 새 것으로 본다 — 같은 글을 두 번 알리지 않고, 앱을 껐다 켜도 마찬가지다.
 * 2. 처음 보는 방은 조용히 경계만 적는다(지난 글이 우르르 오지 않게).
 * 3. 알림을 누르면 그 방이 바로 열린다(`MainActivity.EXTRA_ROOM`).
 * 4. 채널([MentionNotice.CHANNEL])은 따로 둔다 — 주인이 알림 설정에서 이 알림만
 *    끌 수 있고, 호출어 대기 알림과 섞이지 않는다.
 *
 * 알림은 조용하지 않게(소리·진동) 띄운다. 주인이 부름을 놓치지 않는 것이 이
 * 알림의 목적이고, 대신 한 글에 한 번만 뜬다.
 */
class MentionNotifier(private val ctx: Context) {

    /**
     * 방 하나를 본 결과를 반영한다.
     *
     * [notify]가 거짓이면 **경계만 옮기고** 알리지 않는다 — 주인이 그 방을 지금
     * 보고 있는 경우(대화방을 열어 둔 경우)에 알림이 겹치지 않게.
     */
    fun observe(
        roomId: String,
        roomLabel: String,
        lines: List<MentionNotice.Line>,
        notify: Boolean
    ) {
        val id = roomId.trim()
        if (id.isEmpty() || lines.isEmpty()) return
        try {
            val me = Prefs.officeMe(ctx)
            val seen = Prefs.mentionSeen(ctx, id)
            val fresh = MentionNotice.fresh(lines, me, seen)
            val high = MentionNotice.highWater(lines, seen)
            if (high > seen) Prefs.setMentionSeen(ctx, id, high)
            if (!notify || fresh.isEmpty()) return
            post(id, roomLabel, fresh.last(), fresh.size)
        } catch (t: Throwable) {
            CrashCatcher.note(ctx, "멘션 알림", t)
        }
    }

    /** [OfficeClient]가 읽은 방 글을 그대로 넘기는 길. */
    fun observeChat(
        roomId: String,
        roomLabel: String,
        lines: List<OfficeClient.ChatLine>,
        notify: Boolean
    ) {
        observe(
            roomId,
            roomLabel,
            lines.map { MentionNotice.Line(it.id, it.who, it.text, it.mine) },
            notify
        )
    }

    @SuppressLint("MissingPermission") // Android 13+ 알림 권한은 allowed()가 먼저 확인한다
    private fun post(roomId: String, roomLabel: String, line: MentionNotice.Line, count: Int) {
        if (!allowed()) return
        createChannel()
        val n = NotificationCompat.Builder(ctx, MentionNotice.CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_linkong)
            .setContentTitle(MentionNotice.title(roomLabel))
            .setContentText(MentionNotice.body(line))
            .setStyle(NotificationCompat.BigTextStyle().bigText(MentionNotice.body(line)))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setWhen(System.currentTimeMillis())
            .setNumber(count.coerceAtLeast(1))
            .setAutoCancel(true)
            .setContentIntent(openRoom(roomId))
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(MentionNotice.notiId(roomId), n)
        } catch (t: Throwable) {
            // Android 13+에서 알림 권한이 없으면 조용히 지나간다(앱은 그대로).
        }
    }

    /** Android 13+는 알림 권한이 있어야 한다 — 없으면 알림 창에 아무것도 못 넣는다. */
    private fun allowed(): Boolean = try {
        ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) {
        true // 12 이하에는 이 권한이 없다
    }

    private fun createChannel() {
        try {
            val mgr = ctx.getSystemService(NotificationManager::class.java) ?: return
            if (mgr.getNotificationChannel(MentionNotice.CHANNEL) != null) return
            val ch = NotificationChannel(
                MentionNotice.CHANNEL,
                "링콩 · 나를 부름",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "업무방에서 「@${MentionNotice.OWNER_ALIAS}님」이라고 부르면 알립니다. 눌러서 그 방을 엽니다."
                setShowBadge(true)
            }
            mgr.createNotificationChannel(ch)
        } catch (t: Throwable) {
            CrashCatcher.note(ctx, "멘션 알림 채널", t)
        }
    }

    /** 알림을 누르면 그 방이 열린다 — 워크스페이스 탭의 대화방으로 바로. */
    private fun openRoom(roomId: String): PendingIntent = PendingIntent.getActivity(
        ctx,
        MentionNotice.notiId(roomId),
        Intent(ctx, MainActivity::class.java)
            .setAction("com.taekyeong.phonelink.MENTION")
            .putExtra(MainActivity.EXTRA_ROOM, roomId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}
