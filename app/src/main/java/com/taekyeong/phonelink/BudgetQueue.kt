package com.taekyeong.phonelink

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** 아직 서버로 못 보낸 가계부 알림 한 건. */
data class BudgetPendingItem(
    val id: String,
    val payload: String,
    val createdAt: Long,
    val attempts: Int = 0,
    val lastError: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("payload", payload)
        .put("createdAt", createdAt)
        .put("attempts", attempts)
        .put("lastError", lastError)

    companion object {
        fun fromJson(json: JSONObject): BudgetPendingItem = BudgetPendingItem(
            id = json.optString("id", ""),
            payload = json.optString("payload", ""),
            createdAt = json.optLong("createdAt", 0L),
            attempts = json.optInt("attempts", 0),
            lastError = json.optString("lastError", ""),
        )
    }
}

/**
 * 오프라인·서버 장애 때 알림을 잃지 않도록 [BudgetKeyValueStore]에 쌓아 두는 큐.
 * 최대 [limit]건까지만 남기고 가장 오래된 것부터 버린다.
 */
class BudgetPendingQueue(
    private val store: BudgetKeyValueStore,
    private val limit: Int = 100,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    fun items(): List<BudgetPendingItem> {
        val raw = store.getString(KEY, "")
        if (raw.isBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val parsed = BudgetPendingItem.fromJson(item)
                    if (parsed.payload.isNotBlank()) add(parsed)
                }
            }
        } catch (e: Exception) {
            // 저장된 값이 깨졌으면 비우고 새로 시작한다(알림 한 건 때문에 앱이 막히지 않도록).
            store.remove(KEY)
            emptyList()
        }
    }

    fun size(): Int = items().size

    fun add(payload: String, id: String = UUID.randomUUID().toString()): BudgetPendingItem {
        val current = items().toMutableList()
        val item = BudgetPendingItem(id = id, payload = payload, createdAt = clock())
        current.add(item)
        val trimmed = if (current.size > limit) current.subList(current.size - limit, current.size).toList() else current
        save(trimmed)
        return trimmed.last()
    }

    fun remove(id: String) {
        val remaining = items().filterNot { it.id == id }
        save(remaining)
    }

    fun markFailed(id: String, error: String) {
        val updated = items().map {
            if (it.id == id) it.copy(attempts = it.attempts + 1, lastError = error.take(200)) else it
        }
        save(updated)
    }

    fun clear() {
        store.remove(KEY)
    }

    private fun save(items: List<BudgetPendingItem>) {
        val array = JSONArray()
        items.forEach { array.put(it.toJson()) }
        store.putString(KEY, array.toString())
    }

    companion object {
        const val KEY = "budget_pending_queue"
    }
}
