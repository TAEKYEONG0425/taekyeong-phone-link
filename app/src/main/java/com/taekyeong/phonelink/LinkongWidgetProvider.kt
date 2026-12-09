package com.taekyeong.phonelink

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast

/**
 * 홈 화면 위젯의 틀 — 4×2 카드.
 *
 * 위에는 `링콩` 상태 헤더, 가운데는 **커스텀 슬롯**([WidgetState.setSlot]이 채우는
 * 자리, 지금은 AI의 최근 요약), 아래는 빠른 실행 세 개(`🎤 음성명령` · `🔄 새로고침`
 * · 앱 열기)다. 4×2는 "한눈에 상태 + 한 번에 말 걸기"에 맞춘 크기이고, 위아래로
 * 늘이면 가운데 슬롯이 늘어난다(리사이즈 가능).
 *
 * 위젯은 앱 프로세스 밖(런처)에서 그려지므로 여기서 하는 일은 세 가지뿐이다:
 * 저장된 값 읽기 → RemoteViews 만들기 → 버튼에 PendingIntent 걸기. 무거운 일은
 * 전부 [WakeWordService]와 [AgentEngine]이 한다.
 */
class LinkongWidgetProvider : AppWidgetProvider() {

    companion object {
        /** 위젯의 🎤 — 한 번만 듣고 명령을 실행한다. */
        const val ACTION_VOICE = "com.taekyeong.phonelink.widget.VOICE"

        /** 위젯의 🔄 — 값을 다시 그리고 갱신 시각을 남긴다. */
        const val ACTION_REFRESH = "com.taekyeong.phonelink.widget.REFRESH"

        /** 배치된 위젯 전부를 지금 값으로 다시 그린다. */
        fun updateAll(ctx: Context) {
            val app = ctx.applicationContext
            val mgr = AppWidgetManager.getInstance(app) ?: return
            val ids = mgr.getAppWidgetIds(ComponentName(app, LinkongWidgetProvider::class.java))
                ?: return
            if (ids.isEmpty()) return
            val views = build(app)
            for (id in ids) {
                try {
                    mgr.updateAppWidget(id, views)
                } catch (t: Throwable) {
                    // 런처가 위젯을 지우는 중일 수 있다 — 한 장이 실패해도 나머지는 그린다.
                }
            }
        }

        /** 위젯 한 장. 어떤 크기로 잘려도 읽히도록 글자를 짧게 유지한다. */
        fun build(ctx: Context): RemoteViews {
            val views = RemoteViews(ctx.packageName, R.layout.widget_linkong)
            val snap = try {
                WidgetState.snapshot(ctx)
            } catch (t: Throwable) {
                WidgetState.Snapshot("대기 중", WidgetState.EMPTY_LINE, "", "🎤를 누르면 바로 듣습니다")
            }

            views.setTextViewText(R.id.widgetSlot, snap.line)
            views.setTextViewText(R.id.widgetStatus, snap.status)
            views.setTextViewText(R.id.widgetTime, snap.whenText)
            views.setTextViewText(R.id.widgetHint, snap.voiceHint)
            views.setViewVisibility(
                R.id.widgetTime,
                if (snap.whenText.isBlank()) View.GONE else View.VISIBLE
            )

            // 상태 점 색: 일시정지=주황, 호출어 대기=초록, 그 외=회색.
            val dot = when {
                snap.status == "일시정지" -> R.drawable.bg_dot_amber
                snap.status.contains("대기") && snap.status.contains("「") -> R.drawable.bg_dot_green
                snap.status == "일하는 중…" -> R.drawable.bg_dot_green
                else -> R.drawable.bg_dot_grey
            }
            views.setInt(R.id.widgetDot, "setBackgroundResource", dot)

            views.setOnClickPendingIntent(R.id.widgetVoice, pending(ctx, ACTION_VOICE, 1))
            views.setOnClickPendingIntent(R.id.widgetRefresh, pending(ctx, ACTION_REFRESH, 2))
            views.setOnClickPendingIntent(R.id.widgetOpen, openApp(ctx))
            return views
        }

        /** 위젯 버튼 → 이 리시버로 오는 브로드캐스트(명시적 인텐트, 다른 앱은 못 보낸다). */
        private fun pending(ctx: Context, action: String, code: Int): PendingIntent {
            val intent = Intent(ctx, LinkongWidgetProvider::class.java).setAction(action)
            return PendingIntent.getBroadcast(
                ctx,
                code,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        /** 앱 열기 — 런처에서 한 번에 메인으로. */
        private fun openApp(ctx: Context): PendingIntent {
            val intent = Intent(ctx, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            return PendingIntent.getActivity(
                ctx,
                3,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val views = try {
            build(context.applicationContext)
        } catch (t: Throwable) {
            CrashCatcher.note(context, "위젯 그리기", t)
            return
        }
        for (id in appWidgetIds) {
            try {
                appWidgetManager.updateAppWidget(id, views)
            } catch (t: Throwable) {
                // 한 장이 실패해도 나머지는 그린다.
            }
        }
    }

    /** 크기를 바꾸면 다시 그린다(지금은 같은 내용이지만, 나중에 크기별 배치를 넣을 자리). */
    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        try {
            appWidgetManager.updateAppWidget(appWidgetId, build(context.applicationContext))
        } catch (t: Throwable) {
            CrashCatcher.note(context, "위젯 크기 변경", t)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        try {
            when (intent.action) {
                ACTION_VOICE -> onVoice(app)
                ACTION_REFRESH -> onRefresh(app)
            }
        } catch (t: Throwable) {
            CrashCatcher.note(app, "위젯 버튼", t)
        }
        super.onReceive(context, intent)
    }

    /**
     * 🎤 — 위젯에서 바로 말한다.
     *
     * 서비스(포그라운드, microphone)로 한 번만 듣는다. 백그라운드에서 포그라운드
     * 서비스를 못 열게 하는 폰(Android 12+ 제한)에서는 앱을 열어 같은 일을 한다 —
     * 위젯 버튼이 아무 반응 없이 끝나는 일은 만들지 않는다.
     */
    private fun onVoice(ctx: Context) {
        if (!VoiceInput.permitted(ctx)) {
            toast(ctx, "마이크 권한이 없습니다 · 앱 설정에서 허용해 주세요")
            openMain(ctx, MainActivity.EXTRA_ASK_MIC)
            return
        }
        if (WakeWordService.command(ctx)) return
        toast(ctx, "앱을 열어 🎤로 말해 주세요")
        openMain(ctx, MainActivity.EXTRA_LISTEN_ONCE)
    }

    /** 🔄 — 값은 앱이 쓰는 것을 그대로 읽으므로, 갱신 시각을 남기고 다시 그린다. */
    private fun onRefresh(ctx: Context) {
        WidgetState.refresh(ctx)
    }

    private fun openMain(ctx: Context, extra: String) {
        try {
            ctx.startActivity(
                Intent(ctx, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(extra, true)
            )
        } catch (t: Throwable) {
            CrashCatcher.note(ctx, "위젯에서 앱 열기", t)
        }
    }

    private fun toast(ctx: Context, message: String) {
        try {
            Toast.makeText(ctx, message, Toast.LENGTH_LONG).show()
        } catch (t: Throwable) {
            // 백그라운드 토스트는 막힐 수 있다 — 위젯은 그대로 둔다.
        }
    }
}
