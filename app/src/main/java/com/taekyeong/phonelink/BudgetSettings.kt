package com.taekyeong.phonelink

import android.content.Context
import android.content.SharedPreferences

/**
 * 「태리 가계부」 결제 알림 수집의 저장소와 설정 (v5.0.0).
 *
 * `TAEKYEONG0425/Taeri_budget` 의 안드로이드 앱(`com.taekyeong.taeribudget`)에서
 * 옮겨 온 코드다. 기존 앱과 같은 키 이름을 쓰되, 이 앱(`com.taekyeong.phonelink`)의
 * `phone_link_prefs` 파일에 `budget_` 접두사로 저장해 링콩 설정과 섞이지 않게 한다.
 * 토큰은 폰에만 저장하고 저장소·로그에는 남기지 않는다.
 */
interface BudgetKeyValueStore {
    fun getString(key: String, fallback: String = ""): String
    fun putString(key: String, value: String)
    fun remove(key: String)
}

/** 실제 저장소 — [Prefs] 와 같은 SharedPreferences 파일(`phone_link_prefs`). */
class BudgetPrefsStore(context: Context) : BudgetKeyValueStore {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)

    override fun getString(key: String, fallback: String): String = prefs.getString(key, fallback) ?: fallback

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }
}

/** 단위 테스트용 메모리 저장소. */
class BudgetMemoryStore : BudgetKeyValueStore {
    private val map = LinkedHashMap<String, String>()

    override fun getString(key: String, fallback: String): String = map[key] ?: fallback

    override fun putString(key: String, value: String) {
        map[key] = value
    }

    override fun remove(key: String) {
        map.remove(key)
    }
}

/**
 * 가계부 설정 — 서버 주소, 인증 토큰(BUDGET_TOKEN), 기본 소유자.
 * 화면 PIN은 가계부 웹 화면에서 직접 입력하므로 여기서는 다루지 않는다(쿠키로 기억).
 * 서버 주소가 비어 있으면 기본 주소([BudgetWeb.DEFAULT_BASE])를 쓴다.
 */
data class BudgetSettings(
    val serverUrl: String = BudgetWeb.DEFAULT_BASE,
    val token: String = "",
    val owner: String = DEFAULT_OWNER,
) {
    /** 실제로 쓰는 서버 주소(비어 있으면 기본값). */
    val baseUrl: String get() = BudgetWeb.normalize(serverUrl).ifEmpty { BudgetWeb.DEFAULT_BASE }

    val isConfigured: Boolean get() = baseUrl.isNotEmpty()

    fun ingestEndpoint(): String = "${baseUrl}/api/ingest/notification"

    fun healthEndpoint(): String = "${baseUrl}/api/health"

    fun save(store: BudgetKeyValueStore) {
        store.putString(KEY_SERVER_URL, BudgetWeb.normalize(serverUrl))
        store.putString(KEY_TOKEN, token.trim())
        store.putString(KEY_OWNER, if (owner in ALLOWED_OWNERS) owner else DEFAULT_OWNER)
    }

    companion object {
        const val DEFAULT_OWNER = "태경"
        val ALLOWED_OWNERS = listOf("태경", "규리", "공동")

        const val KEY_SERVER_URL = "budget_server_url"
        const val KEY_TOKEN = "budget_token"
        const val KEY_OWNER = "budget_owner"

        fun load(store: BudgetKeyValueStore): BudgetSettings {
            val owner = store.getString(KEY_OWNER, DEFAULT_OWNER)
            val rawUrl = store.getString(KEY_SERVER_URL, "")
            val url = BudgetWeb.normalize(rawUrl).ifEmpty { BudgetWeb.DEFAULT_BASE }
            return BudgetSettings(
                serverUrl = url,
                token = store.getString(KEY_TOKEN, ""),
                owner = if (owner in ALLOWED_OWNERS) owner else DEFAULT_OWNER,
            )
        }
    }
}
