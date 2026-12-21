package com.taekyeong.phonelink

import android.app.Notification
import android.content.pm.PackageManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * 「태리 가계부」 결제 알림 수집 서비스 (v5.0.0).
 *
 * 카드·페이·은행 앱의 **알림**만 골라 가계부 서버로 보낸다. v5.0.2부터는 카카오톡
 * (`com.kakao.talk`)의 **공식 알림톡**(공과금 → v5.0.3 카드·은행·간편결제)도 예외로
 * 골라 보내고, v5.0.3부터는 삼성·구글 메시지 앱의 **공식 금융 결제·입금 SMS**도 예외로
 * 골라 보내며, 발신자 이름(`title`)과 본문(`text`)을 그대로 payload 에 담는다. 앱 화면을
 * 읽고 누르는 접근성 서비스([PhoneLinkAccessibilityService])와는 완전히 따로 동작하므로,
 * [FinanceGuard] 의 금융 앱 화면 조작 차단은 그대로 유지된다.
 * 가계부 설정의 "결제 알림 접근"을 허용해야 동작한다.
 */
class BudgetNotificationListener : NotificationListenerService() {

    private val recent = BudgetRecentGuard()

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn ?: return
        try {
            handle(notification)
        } catch (e: Throwable) {
            Log.w(TAG, "가계부 알림 처리 실패: ${e.message}")
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        // 연결되는 순간 밀린 큐를 한 번 비워 본다.
        Thread { BudgetPipeline.flush(applicationContext) }.start()
    }

    private fun handle(sbn: StatusBarNotification) {
        val packageName = sbn.packageName ?: return
        if (packageName == applicationContext.packageName) return
        val extras = sbn.notification?.extras ?: return

        val title = textOf(extras, Notification.EXTRA_TITLE)
        val text = listOf(
            textOf(extras, Notification.EXTRA_TEXT),
            textOf(extras, Notification.EXTRA_BIG_TEXT),
            textOf(extras, Notification.EXTRA_SUB_TEXT),
        ).filter { it.isNotBlank() }.distinct().joinToString(" ").trim()

        if (!BudgetFilter.shouldCapture(packageName, title, text)) return

        val postedAt = if (sbn.postTime > 0L) sbn.postTime else System.currentTimeMillis()
        if (!recent.accept(BudgetFilter.dedupeKey(packageName, title, text), postedAt)) return

        val appName = resolveAppName(packageName)
        BudgetPipeline.capture(applicationContext, packageName, appName, title, text, postedAt)

        val settings = BudgetSettings.load(BudgetPrefsStore(applicationContext))
        if (!settings.isConfigured) return
        Thread { BudgetPipeline.flush(applicationContext) }.start()
    }

    private fun textOf(extras: android.os.Bundle, key: String): String =
        extras.getCharSequence(key)?.toString()?.trim().orEmpty()

    private fun resolveAppName(packageName: String): String {
        BudgetFilter.KNOWN_APPS[packageName]?.let { return it }
        // v5.0.2 — 공식 카카오톡 알림톡은 appName 을 "카카오톡"으로 보낸다(앱 라벨과 같은 이름).
        // v5.0.3 — 삼성·구글 메시지 앱의 공식 금융 SMS 는 "삼성 메시지"·"구글 메시지"로 보낸다.
        BudgetFilter.ALERT_ONLY_APPS[packageName]?.let { return it }
        return try {
            val info = packageManager.getApplicationInfo(packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            packageName
        }
    }

    companion object {
        private const val TAG = "GeumkongBudgetNotification"
    }
}
