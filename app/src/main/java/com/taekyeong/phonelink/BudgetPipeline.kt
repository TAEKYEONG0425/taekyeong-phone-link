package com.taekyeong.phonelink

import android.content.Context
import org.json.JSONObject

/**
 * 가계부 알림 감지 → 로컬 큐 → 서버 전송을 한 곳에서 처리한다 (v5.0.0).
 * (NotificationListenerService 와 앱 화면이 같은 코드를 쓴다.)
 */
object BudgetPipeline {

    data class CaptureResult(val queued: Boolean, val reason: String = "", val summary: String = "")
    data class FlushReport(val sent: Int, val remaining: Int, val lastError: String = "")

    /** 감지한 알림을 큐에 넣는다. 서버에 닿지 못해도 잃지 않도록 먼저 저장한다. */
    fun capture(
        context: Context,
        packageName: String,
        appName: String,
        title: String,
        text: String,
        postedAt: Long = System.currentTimeMillis(),
    ): CaptureResult {
        val store = BudgetPrefsStore(context)
        val settings = BudgetSettings.load(store)
        val summary = BudgetFilter.summary(title, text)
        val payload = BudgetPayloads.build(
            appName = appName,
            title = title,
            text = text,
            owner = settings.owner,
            paidAt = BudgetTime.isoNow(postedAt),
            packageName = packageName,
        )
        BudgetPendingQueue(store).add(payload)
        val log = BudgetIngestLog(store)
        return if (settings.isConfigured) {
            CaptureResult(true, "", summary)
        } else {
            log.add(BudgetIngestLog.STATUS_WAITING, summary, "서버 주소 미설정")
            CaptureResult(true, "서버 주소가 아직 없습니다", summary)
        }
    }

    /** 대기 중인 알림을 오래된 것부터 차례로 보낸다. 하나 실패하면 거기서 멈춘다. */
    @Synchronized
    fun flush(context: Context): FlushReport {
        val store = BudgetPrefsStore(context)
        val settings = BudgetSettings.load(store)
        val queue = BudgetPendingQueue(store)
        val log = BudgetIngestLog(store)
        val waiting = queue.items()
        if (waiting.isEmpty()) return FlushReport(0, 0)
        if (!settings.isConfigured) return FlushReport(0, waiting.size, "서버 주소가 아직 없습니다")

        val endpoint = settings.ingestEndpoint()
        val client = BudgetIngestClient()
        var sent = 0
        var lastError = ""
        for (item in waiting) {
            val summary = summaryOf(item.payload)
            val result = client.post(endpoint, settings.token, item.payload)
            if (result.ok) {
                queue.remove(item.id)
                sent += 1
                log.add(
                    BudgetIngestLog.STATUS_SENT,
                    summary,
                    if (result.duplicate) "이미 저장된 알림" else result.preview,
                )
            } else {
                queue.markFailed(item.id, result.message)
                log.add(BudgetIngestLog.STATUS_FAILED, summary, result.message)
                lastError = result.message
                break
            }
        }
        return FlushReport(sent, queue.size(), lastError)
    }

    fun summaryOf(payload: String): String = try {
        val json = JSONObject(payload)
        BudgetFilter.summary(json.optString("appName", ""), json.optString("text", ""))
    } catch (e: Exception) {
        "알림"
    }
}

/**
 * 같은 알림이 알림 창에서 갱신될 때 여러 번 보내지 않도록 짧은 시간 기억한다.
 * (서버의 중복 해시는 시각까지 보므로, 갱신된 postTime은 다른 건으로 보인다.)
 */
class BudgetRecentGuard(
    private val windowMs: Long = 120_000L,
    private val limit: Int = 200,
) {
    private val seen = LinkedHashMap<String, Long>()

    @Synchronized
    fun accept(key: String, now: Long = System.currentTimeMillis()): Boolean {
        val last = seen[key]
        if (last != null && now - last < windowMs) return false
        seen[key] = now
        if (seen.size > limit) {
            val cutoff = now - windowMs
            seen.entries.removeAll { it.value < cutoff }
            while (seen.size > limit) {
                val oldest = seen.keys.firstOrNull() ?: break
                seen.remove(oldest)
            }
        }
        return true
    }

    @Synchronized
    fun clear() {
        seen.clear()
    }
}
