package com.taekyeong.phonelink

import org.json.JSONArray
import org.json.JSONObject

data class BudgetIngestLogEntry(
    val at: Long,
    val status: String,
    val summary: String,
    val detail: String = "",
) {
    val isSent: Boolean get() = status == BudgetIngestLog.STATUS_SENT
    val isFailed: Boolean get() = status == BudgetIngestLog.STATUS_FAILED

    fun toJson(): JSONObject = JSONObject()
        .put("at", at)
        .put("status", status)
        .put("summary", summary)
        .put("detail", detail)

    companion object {
        fun fromJson(json: JSONObject): BudgetIngestLogEntry = BudgetIngestLogEntry(
            at = json.optLong("at", 0L),
            status = json.optString("status", BudgetIngestLog.STATUS_SENT),
            summary = json.optString("summary", ""),
            detail = json.optString("detail", ""),
        )
    }
}

/** 가계부 결제 알림의 최근 감지·전송 기록 10건 — 가계부 설정 화면에서 바로 본다. */
class BudgetIngestLog(
    private val store: BudgetKeyValueStore,
    private val limit: Int = 10,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    fun entries(): List<BudgetIngestLogEntry> {
        val raw = store.getString(KEY, "")
        if (raw.isBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    array.optJSONObject(index)?.let { add(BudgetIngestLogEntry.fromJson(it)) }
                }
            }
        } catch (e: Exception) {
            store.remove(KEY)
            emptyList()
        }
    }

    fun add(status: String, summary: String, detail: String = "") {
        val entry = BudgetIngestLogEntry(at = clock(), status = status, summary = summary, detail = detail)
        val next = (listOf(entry) + entries()).take(limit)
        save(next)
    }

    fun clear() {
        store.remove(KEY)
    }

    /** 설정 화면에 그대로 넣는 여러 줄 문자열 */
    fun displayText(timeZone: java.util.TimeZone = java.util.TimeZone.getDefault()): String {
        val list = entries()
        if (list.isEmpty()) return "아직 기록이 없습니다."
        return list.joinToString("\n") { entry ->
            val icon = when (entry.status) {
                STATUS_SENT -> "✔"
                STATUS_WAITING -> "⏳"
                else -> "⚠"
            }
            val time = BudgetTime.clockLabel(entry.at, timeZone)
            val tail = when {
                entry.isFailed && entry.detail.isNotBlank() -> " · ${entry.detail}"
                entry.status == STATUS_WAITING && entry.detail.isNotBlank() -> " · ${entry.detail}"
                else -> ""
            }
            "$icon $time  ${entry.summary}$tail"
        }
    }

    private fun save(items: List<BudgetIngestLogEntry>) {
        val array = JSONArray()
        items.forEach { array.put(it.toJson()) }
        store.putString(KEY, array.toString())
    }

    companion object {
        const val KEY = "budget_ingest_log"
        const val STATUS_SENT = "sent"
        const val STATUS_WAITING = "waiting"
        const val STATUS_FAILED = "failed"
    }
}
