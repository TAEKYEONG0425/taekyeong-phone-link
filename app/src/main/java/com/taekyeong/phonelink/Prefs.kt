package com.taekyeong.phonelink

import android.content.Context
import android.content.SharedPreferences

/**
 * All local settings. The Gemini API key never leaves the device except in
 * requests to the Gemini endpoint the owner configured.
 *
 * v4.0.0 has no clocks and no fingerprints: the assistant stays awake as long
 * as the accessibility service is on, and the only switch that stops it is the
 * owner's own ⏸ 일시정지. The keys of the old unlock window are gone.
 */
object Prefs {
    /** 설정 저장 파일 이름 — 가계부(BudgetPrefsStore)도 같은 파일을 쓴다 (v5.0.0). */
    const val FILE = "phone_link_prefs"

    /**
     * The model tried first. The Gemini 4 line is what this device's key serves
     * today, and hydrogen is the one that keeps high thinking on for free and
     * paid tiers alike — the quality that makes a several-step 신청 flow land.
     * A key that may not call it answers 404/403 and [FALLBACK_MODELS] takes
     * over automatically.
     */
    const val DEFAULT_MODEL = "gemini-4-hydrogen"

    /** Every model offered in the app's own picker, best first. */
    val MODEL_CHOICES = listOf(
        "gemini-4-neon",
        "gemini-4-hydrogen",
        "gemini-4-carbon",
        "gemini-3.5-flash-lite",
        "gemini-2.5-pro"
    )

    /**
     * Tried in order when the name before it answers 404 or 403 (a model this
     * key cannot call). The owner's own pick is never overwritten unless it
     * fails; then the safe pair below carries the work.
     */
    val FALLBACK_MODELS = listOf("gemini-4-hydrogen", "gemini-3.5-flash-lite")

    /** Models the API has retired for new callers; a saved value is moved on. */
    private val retiredModels = setOf("gemini-2.5-flash", "gemini-2.0-flash")

    /** Screenshot placement that last worked; -1 means it was never decided. */
    const val VISION_UNSET = -1

    /** Image inside `functionResponse.parts` — the documented shape. */
    const val VISION_IN_RESPONSE = 0

    /** Image beside `functionResponse`, in the same user turn. */
    const val VISION_SIBLING = 1

    /** No images at all: the API refused both shapes. */
    const val VISION_TEXT = 2

    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun apiKey(c: Context): String = sp(c).getString("api_key", "") ?: ""
    fun setApiKey(c: Context, v: String) = sp(c).edit().putString("api_key", v.trim()).apply()

    /**
     * Moves a saved model name that the API no longer serves, or the old
     * speed-first default, to the current default. Runs once per install;
     * after that the owner's own choice stands.
     */
    fun migrate(c: Context) {
        migrateModels(c)
        migrateUnlock(c)
        migrateOffice(c)
        migrateOfficeBase(c)
    }

    /**
     * v4.1.0은 방을 워커의 텍스트 프로토콜(`/r/{room}/read`)에서 오라클 방 JSON
     * API로 옮겼다. 예전 커서는 텍스트 응답의 글 번호라 JSON 커서와 단위가 다르고,
     * 예전 캐시는 JSON이 아니라 줄 목록이다. 한 번만 지워 첫 읽기가 방의 최근
     * 글에서 시작하게 한다 — 지금 보던 커서로 JSON을 물으면 어긋난 값이 온다.
     */
    private fun migrateOffice(c: Context) {
        val s = sp(c)
        if (s.getBoolean("office_json_v2", false)) return
        s.edit()
            .remove("office_since")
            .remove("office_peek_since")
            .remove("office_cache")
            .remove("office_cache_at")
            .putBoolean("office_json_v2", true)
            .apply()
    }

    /**
     * v4.4.1: 링크는 저장했지만 주소(`office_base`)는 예전 워커에 머물러 있던 폰을
     * 한 번 맞춰 둔다. 다시 입력하지 않아도 다음 요청부터 오라클로 간다.
     * [officeBase]가 읽을 때도 같은 값을 내므로 이 쓰기는 화면에 보이는 값을 저장값과
     * 맞추는 일이다 — 실패해도 요청은 이미 옳은 주소로 나간다.
     */
    private fun migrateOfficeBase(c: Context) {
        val s = sp(c)
        val saved = s.getString("office_base", "") ?: ""
        val link = s.getString("office_link", "") ?: ""
        val fixed = OfficeAddress.effectiveBase(saved, link, OFFICE_BASE_DEFAULT)
        if (fixed != saved.trim().trimEnd('/')) {
            s.edit().putString("office_base", fixed).apply()
        }
    }

    private fun migrateModels(c: Context) {
        val s = sp(c)
        if (!s.getBoolean("model_migrated_v3", false)) {
            val saved = s.getString("model", null)?.trim().orEmpty()
            val legacyDefault = saved.equals("gemini-3.5-flash-lite", ignoreCase = true)
            val target = if (saved.isEmpty() || legacyDefault || saved.lowercase() in retiredModels) {
                DEFAULT_MODEL
            } else {
                saved
            }
            s.edit()
                .putString("model", target)
                .putBoolean("model_migrated_v2", true)
                .putBoolean("model_migrated_v3", true)
                .apply()
            return
        }
        if (!s.getBoolean("model_migrated_v2", false)) {
            val saved = s.getString("model", null)?.trim().orEmpty()
            val target = if (saved.isEmpty() || saved.lowercase() in retiredModels) {
                DEFAULT_MODEL
            } else {
                saved
            }
            s.edit().putString("model", target).putBoolean("model_migrated_v2", true).apply()
        }
    }

    /**
     * v4 dropped the unlock timer and the fingerprint gate entirely. A phone
     * that was stopped or left locked by the old version starts awake, because
     * the owner's everyday state is "always on"; the ⏸ button is the only way
     * it sleeps now. The old timing keys are removed so nothing can read them.
     */
    private fun migrateUnlock(c: Context) {
        val s = sp(c)
        if (s.getBoolean("paused_migrated_v5", false)) return
        s.edit()
            .putBoolean("paused", false)
            .putBoolean("paused_migrated_v5", true)
            .remove("unlock_minutes")
            .remove("unlock_until")
            .remove("stopped")
            .remove("eye_on")
            .remove("control_on")
            .apply()
    }

    fun model(c: Context): String {
        val v = sp(c).getString("model", DEFAULT_MODEL)?.trim().orEmpty()
        return if (v.isEmpty()) DEFAULT_MODEL else v
    }

    fun setModel(c: Context, v: String) =
        sp(c).edit().putString("model", v.trim()).putBoolean("model_migrated_v2", true).apply()

    /**
     * Where a screenshot rides in the request: 0 = inside
     * `functionResponse.parts`, 1 = beside `functionResponse`, 2 = no images.
     * Learned from the API's own answers, so a model that refuses one shape is
     * never asked for it again.
     */
    fun visionMode(c: Context): Int = sp(c).getInt("vision_mode", VISION_UNSET)

    fun setVisionMode(c: Context, v: Int) = sp(c).edit().putInt("vision_mode", v).apply()

    // ------------------------------------------------------------- 일시정지

    /** True only while the owner pressed ⏸. There is no timer behind this. */
    fun isPaused(c: Context): Boolean = sp(c).getBoolean("paused", false)
    fun setPaused(c: Context, v: Boolean) = sp(c).edit().putBoolean("paused", v).apply()

    // ------------------------------------------------------------- 펫

    fun bubbleOn(c: Context): Boolean = sp(c).getBoolean("bubble_on", true)
    fun setBubbleOn(c: Context, v: Boolean) = sp(c).edit().putBoolean("bubble_on", v).apply()

    /** Whether Lumi wanders to empty parts of the screen while idle. */
    fun petWalk(c: Context): Boolean = sp(c).getBoolean("pet_walk", true)
    fun setPetWalk(c: Context, v: Boolean) = sp(c).edit().putBoolean("pet_walk", v).apply()

    // ------------------------------------------------- 펫 자리 (v4.2.0)

    /**
     * 주인이 펫을 꾹 눌러 끌어다 놓은 자리, 화면 왼쪽 위 기준 픽셀. -1은 "놓아 둔
     * 적 없다"는 뜻이라 [OverlayController.petHome]이 기본 자리를 쓴다.
     */
    fun petSpotX(c: Context): Int = sp(c).getInt("pet_x", -1)

    fun petSpotY(c: Context): Int = sp(c).getInt("pet_y", -1)

    fun setPetSpot(c: Context, x: Int, y: Int) =
        sp(c).edit().putInt("pet_x", x).putInt("pet_y", y).apply()

    /**
     * True once the owner has dragged Lumi somewhere: 그 자리를 그대로 두고 산책을
     * 멈춘다. 설정의 「펫 걸어 다니기」를 다시 켜면 풀려서 산책이 돌아온다.
     */
    fun petPinned(c: Context): Boolean = sp(c).getBoolean("pet_pinned", false)
    fun setPetPinned(c: Context, v: Boolean) = sp(c).edit().putBoolean("pet_pinned", v).apply()

    // ------------------------------------------------------- 「금콩아」 호출어

    /**
     * True while the 「금콩아」 wake-word loop should be listening. It is the
     * owner's switch, not a record of whether the service happens to be alive:
     * a phone that reboots or a service the system kills finds this still true
     * and arms itself again (see WakeWordService / MainActivity).
     */
    fun wakeOn(c: Context): Boolean = sp(c).getBoolean("wake_on", false)
    fun setWakeOn(c: Context, v: Boolean) = sp(c).edit().putBoolean("wake_on", v).apply()

    /**
     * Whether Lumi is drawn by the 3D WebView. Off means the old still picture,
     * which is also what an install that died while the WebView was being built
     * falls back to — see [petWebAttempted] / [petWebOk].
     */
    fun petWeb(c: Context): Boolean = sp(c).getBoolean("pet_web", true)
    fun setPetWeb(c: Context, v: Boolean) = sp(c).edit().putBoolean("pet_web", v).apply()

    /**
     * `tried` is written just before a pet WebView is created and `ok` once its
     * page has loaded. Finding `tried` without `ok` on the next start means the
     * last attempt never finished — the one honest signal that this device
     * cannot draw the 3D pet, and the reason to draw the picture instead.
     */
    fun petWebAttempted(c: Context): Boolean = sp(c).getBoolean("pet_web_tried", false)
    fun setPetWebAttempted(c: Context, v: Boolean) =
        sp(c).edit().putBoolean("pet_web_tried", v).commit()

    fun petWebOk(c: Context): Boolean = sp(c).getBoolean("pet_web_ok", false)
    fun setPetWebOk(c: Context, v: Boolean) = sp(c).edit().putBoolean("pet_web_ok", v).apply()

    /** Cleared by the owner's own "3D 다시 켜기": the next pet tries the WebView again. */
    fun clearPetWebMarks(c: Context) =
        sp(c).edit().remove("pet_web_tried").remove("pet_web_ok").apply()

    // ------------------------------------------------------- 태경비서실 연동

    /**
     * The office this app opens. The address is an ordinary coordinate and
     * stays here as a default; the room key is a credential and never appears
     * in the source of this public repository — the owner pastes it into the
     * settings screen, where it lands in SharedPreferences on this phone only.
     */
    const val OFFICE_BASE_DEFAULT = "https://taekyeong-office.xorud8584000.workers.dev"
    const val OFFICE_ROOM_DEFAULT = "nzUwvAgFXRMC"

    /**
     * 방 요청이 쓸 주소. 저장값이 기본 워커 그대로면 설정의 링크 쪽 주소가 이긴다
     * ([OfficeAddress.effectiveBase]) — v4.4.0에서 링크만 넣어 둔 폰도 오라클로 간다.
     * 열쇠·방 코드와 달리 주소는 좌표일 뿐이라 기본값을 둔다.
     */
    fun officeBase(c: Context): String = OfficeAddress.effectiveBase(
        sp(c).getString("office_base", "") ?: "",
        officeLink(c),
        OFFICE_BASE_DEFAULT
    )

    fun setOfficeBase(c: Context, v: String) = sp(c).edit()
        .putString("office_base", v.trim().ifEmpty { OFFICE_BASE_DEFAULT })
        .apply()

    fun officeRoom(c: Context): String =
        sp(c).getString("office_room", OFFICE_ROOM_DEFAULT)?.trim().orEmpty()
            .ifEmpty { OFFICE_ROOM_DEFAULT }

    fun setOfficeRoom(c: Context, v: String) = sp(c).edit()
        .putString("office_room", v.trim().ifEmpty { OFFICE_ROOM_DEFAULT })
        .apply()

    /** A full link the owner typed in settings, opened as-is in the main WebView. */
    fun officeLink(c: Context): String = sp(c).getString("office_link", "") ?: ""

    fun setOfficeLink(c: Context, v: String) =
        sp(c).edit().putString("office_link", v.trim()).apply()

    /** Only the room key is stored (48자 hex or `amk_…`), never the pasted link around it. */
    fun officeKey(c: Context): String = sp(c).getString("office_key", "") ?: ""

    /**
     * 앱 내장 WebView 세션 표식(v5.0.10) — 기기마다 한 번 만드는 무작위 16자.
     * 서버가 `app-webview:<표식>` 세션을 하나만 남기도록 정리하는 데만 쓴다(비밀값 아니다).
     */
    fun officeWebClientId(c: Context): String {
        val cur = sp(c).getString("office_web_client", "") ?: ""
        if (cur.length >= 8) return cur
        val fresh = OfficeWeb.newClientId()
        sp(c).edit().putString("office_web_client", fresh).apply()
        return fresh
    }

    fun setOfficeKey(c: Context, v: String) =
        sp(c).edit().putString("office_key", OfficeKey.parse(v)).apply()

    fun clearOfficeKey(c: Context) = sp(c).edit().remove("office_key").apply()

    /** 방 이름 — 방 JSON의 `room_name`. 패널 상태줕·연결 확인에 보여 준다. */
    fun officeRoomName(c: Context): String =
        sp(c).getString("office_room_name", "") ?: ""

    fun setOfficeRoomName(c: Context, v: String) =
        sp(c).edit().putString("office_room_name", v.trim()).apply()

    /** Where this phone stopped reading the room; 0 means it never read it. */
    fun officeSince(c: Context): Long = sp(c).getLong("office_since", 0L)
    fun setOfficeSince(c: Context, v: Long) = sp(c).edit().putLong("office_since", v).apply()

    /** The pet's own cursor for new room posts; it never moves the AI's one. */
    fun officePeekSince(c: Context): Long = sp(c).getLong("office_peek_since", 0L)
    fun setOfficePeekSince(c: Context, v: Long) = sp(c).edit().putLong("office_peek_since", v).apply()

    /**
     * The panel's own cursor. It is separate from the AI's on purpose: the panel
     * shows the conversation on the owner's screen, and the AI's reading place
     * must not decide what the owner has already seen.
     */
    fun officePanelSince(c: Context): Long = sp(c).getLong("office_panel_since", 0L)
    fun setOfficePanelSince(c: Context, v: Long) =
        sp(c).edit().putLong("office_panel_since", v).apply()

    /** This participant's own name in the room, so the panel can mark its lines. */
    fun officeMe(c: Context): String = sp(c).getString("office_me", "") ?: ""
    fun setOfficeMe(c: Context, v: String) = sp(c).edit().putString("office_me", v).apply()

    /** Whether the office WebView may be built at all (see CrashCatcher.safeMode). */
    fun officeWeb(c: Context): Boolean = sp(c).getBoolean("office_web", true)
    fun setOfficeWeb(c: Context, v: Boolean) =
        sp(c).edit().putBoolean("office_web", v).apply()

    /**
     * The last message list this phone read, as the room JSON API gives it. The
     * `_v2` key keeps what the old text protocol cached out of the JSON parser.
     */
    fun officeCache(c: Context): String = sp(c).getString("office_cache_v2", "") ?: ""
    fun setOfficeCache(c: Context, v: String) = sp(c).edit().putString("office_cache_v2", v).apply()

    fun officeCacheAt(c: Context): Long = sp(c).getLong("office_cache_v2_at", 0L)
    fun setOfficeCacheAt(c: Context, v: Long) = sp(c).edit().putLong("office_cache_v2_at", v).apply()

    // ------------------------------------------- 멀티 AI 워크스페이스 (v4.4.0)

    /**
     * 방마다 따로 두는 이름·커서·캐시·초안·담당 업무.
     *
     * 워크스페이스는 여러 방을 한 화면에서 동시에 읽고 쓰므로, 한 방의 커서나
     * 초안이 다른 방으로 새면 글이 엉뚱한 방에 올라간다. 그래서 저장 키에도
     * 방 코드를 넣어(`ws_cursor_<방>`) 방끼리 완전히 갈라 둔다. 방 코드는
     * [WorkspaceText.safeKey]로 다듬어 키에 쓰인다.
     */
    private fun roomKey(roomId: String): String = WorkspaceText.safeKey(roomId)

    fun roomName(c: Context, roomId: String): String =
        sp(c).getString("ws_name_" + roomKey(roomId), "") ?: ""

    fun setRoomName(c: Context, roomId: String, v: String) {
        val k = roomKey(roomId)
        if (k.isEmpty()) return
        sp(c).edit().putString("ws_name_$k", v.trim().take(200)).apply()
    }

    /** 이 폰이 이 방에서 마지막으로 읽은 글 번호. 0이면 아직 읽은 적 없다. */
    fun roomCursor(c: Context, roomId: String): Long =
        sp(c).getLong("ws_cursor_" + roomKey(roomId), 0L)

    fun setRoomCursor(c: Context, roomId: String, v: Long) {
        val k = roomKey(roomId)
        if (k.isEmpty()) return
        sp(c).edit().putLong("ws_cursor_$k", v.coerceAtLeast(0L)).apply()
    }

    /** 방 하나의 최근 글 40개(JSON). 카드가 처음 그려질 때 바로 채운다. */
    fun roomCache(c: Context, roomId: String): String =
        sp(c).getString("ws_cache_" + roomKey(roomId), "") ?: ""

    fun setRoomCache(c: Context, roomId: String, v: String) {
        val k = roomKey(roomId)
        if (k.isEmpty()) return
        sp(c).edit().putString("ws_cache_$k", v.take(200 * 1024)).apply()
    }

    /**
     * 이 방에서 「@태경님」 알림으로 본 마지막 글 번호 (v4.5.0).
     *
     * [MentionNotice]가 이 값보다 큰 글만 새 것으로 보고 알린다 — 같은 글을 두 번
     * 알리지 않고, 앱을 껐다 켜도 마찬가지다. 0이면 이 방을 아직 모른다는 뜻이라
     * 처음 읽을 때는 알리지 않고 경계만 적는다.
     */
    fun mentionSeen(c: Context, roomId: String): Long =
        sp(c).getLong("ws_mention_" + roomKey(roomId), 0L)

    fun setMentionSeen(c: Context, roomId: String, v: Long) {
        val k = roomKey(roomId)
        if (k.isEmpty()) return
        sp(c).edit().putLong("ws_mention_$k", v.coerceAtLeast(0L)).apply()
    }

    /** 방별 입력 초안 한 벌([RoomDrafts.encode]). */
    fun roomDrafts(c: Context): String = sp(c).getString("ws_drafts", "{}") ?: "{}"

    fun setRoomDrafts(c: Context, v: String) =
        sp(c).edit().putString("ws_drafts", v.take(400 * 1024)).apply()

    /** 방별 담당 업무 한 줄 한 벌([RoomDrafts.encode]와 같은 모양). */
    fun roomTasks(c: Context): String = sp(c).getString("ws_tasks", "{}") ?: "{}"

    fun setRoomTasks(c: Context, v: String) =
        sp(c).edit().putString("ws_tasks", v.take(64 * 1024)).apply()

    // ------------------------------------- Pickle Desk 도구 모음 (v4.4.3)

    /** 대화 본문 글자 크기(sp). 저장값이 망가져도 [DeskFont.clamp]가 자른다. */
    fun messageFontSize(c: Context): Int =
        DeskFont.clamp(sp(c).getInt("ws_font", DeskFont.DEFAULT))

    fun setMessageFontSize(c: Context, v: Int) =
        sp(c).edit().putInt("ws_font", DeskFont.clamp(v)).apply()

    /** 열 수 선택 — `auto` / `1` / `2` / `3` ([DeskColumns]). */
    fun workspaceColumns(c: Context): String =
        DeskColumns.normalize(sp(c).getString("ws_columns", DeskColumns.AUTO) ?: DeskColumns.AUTO)

    fun setWorkspaceColumns(c: Context, v: String) =
        sp(c).edit().putString("ws_columns", DeskColumns.normalize(v)).apply()

    /** 상태 필터 — `전체` / `진행 중` / `대기` ([DeskFilter]). */
    fun workspaceFilter(c: Context): String =
        DeskFilter.normalize(sp(c).getString("ws_filter", DeskFilter.ALL) ?: DeskFilter.ALL)

    fun setWorkspaceFilter(c: Context, v: String) =
        sp(c).edit().putString("ws_filter", DeskFilter.normalize(v)).apply()

    // ------------------------------------- 피클 한도·참가자 (v4.4.7)

    /**
     * 사이드바 피클 한도 상태바의 마지막 값([PickleBars.encode]).
     *
     * 서버에 묻기 전에 이 값을 먼저 그려 "아직 못 받음"으로 깜박이지 않게 한다.
     * 값은 피클 앱이 알려 준 마지막 한도라 오래됐을 수 있다 — 화면은 숫자만 쓰고
     * "지금"이라고 말하지 않는다.
     */
    fun pickleQuotaCache(c: Context): String = sp(c).getString("ws_pickle_quota", "") ?: ""

    fun setPickleQuotaCache(c: Context, v: String) =
        sp(c).edit().putString("ws_pickle_quota", v.take(32 * 1024)).apply()

    /** 방 하나의 참가자 목록([RoomPeopleJson.encode]) — 팝업을 바로 채운다. */
    fun roomPeople(c: Context, roomId: String): String =
        sp(c).getString("ws_people_" + roomKey(roomId), "") ?: ""

    fun setRoomPeople(c: Context, roomId: String, v: String) {
        val k = roomKey(roomId)
        if (k.isEmpty()) return
        sp(c).edit().putString("ws_people_$k", v.take(64 * 1024)).apply()
    }

    /**
     * Whether the model accepts `thinkingConfig.thinkingLevel`. Learned from the
     * API itself: a 400 on a request that carried it turns it off for good, so
     * a model that refuses it is never slowed down by the retry again.
     */
    fun thinkingOk(c: Context): Boolean = sp(c).getBoolean("thinking_ok", true)
    fun setThinkingOk(c: Context, v: Boolean) = sp(c).edit().putBoolean("thinking_ok", v).apply()

    // ------------------------------------------------------- 금융 가드 기록

    /**
     * The last 20 moments the finance guard stopped something, newest first, as
     * one JSON array. Each item is `{at, why, pkg, app}`; this is a log for the
     * owner to read, never an input to the model.
     */
    fun guardLog(c: Context): String = sp(c).getString("guard_log", "[]") ?: "[]"
    fun setGuardLog(c: Context, v: String) = sp(c).edit().putString("guard_log", v).apply()

    // -------------------------------------------------- 홈허브 릴레이 (v4.3.0)

    /**
     * 홈허브 탭이 여는 웹 화면 주소. 릴레이 주소([homehubUrl])와 따로 둔다 —
     * 릴레이는 집 안 http 주소일 수 있지만 이 WebView는 https만 연다.
     * 주소 자체는 좌표일 뿐이라 기본값을 두고, 설정에서 바꿀 수 있다.
     */
    fun homehubWebUrl(c: Context): String =
        sp(c).getString("homehub_web_url", HomehubWeb.DEFAULT_BASE)?.trim().orEmpty()
            .ifEmpty { HomehubWeb.DEFAULT_BASE }

    fun setHomehubWebUrl(c: Context, v: String) = sp(c).edit()
        .putString("homehub_web_url", HomehubWeb.normalize(v).ifEmpty { HomehubWeb.DEFAULT_BASE })
        .apply()

    /**
     * 홈허브(`Taekyeong_Homehub`)의 주소. 집 안이면 `http://192.168.0.7:8787`,
     * 바깥이면 `https://…` — 어느 쪽이든 릴레이 API가 있는 서버다.
     * 주소는 좌표일 뿐이라 기본값 없이 비워 두고, 주인이 직접 넣는다.
     */
    fun homehubUrl(c: Context): String = sp(c).getString("homehub_url", "") ?: ""

    fun setHomehubUrl(c: Context, v: String) = sp(c).edit()
        .putString("homehub_url", HomeHubRelay.normalizeUrl(v))
        .apply()

    /**
     * 릴레이 키(`HOMEHUB_RELAY_KEY`). 방 열쇠와 마찬가지로 **폰에만** 저장하고
     * 화면에도 되돌려 그리지 않는다 — 설정 칸은 늘 비어 있고 힌트만 "저장됨"이다.
     */
    fun homehubRelayKey(c: Context): String =
        sp(c).getString("homehub_relay_key", "")?.trim().orEmpty()

    fun setHomehubRelayKey(c: Context, v: String) =
        sp(c).edit().putString("homehub_relay_key", v.trim()).apply()

    fun clearHomehubRelayKey(c: Context) = sp(c).edit().remove("homehub_relay_key").apply()

    /** 주인이 켜 둔 릴레이. 꺼져 있으면 확인 요청조차 보내지 않는다. */
    fun homehubRelayOn(c: Context): Boolean = sp(c).getBoolean("homehub_relay_on", false)
    fun setHomehubRelayOn(c: Context, v: Boolean) =
        sp(c).edit().putBoolean("homehub_relay_on", v).apply()

    /** 설정 화면에 보여 줄 마지막 확인 결과(예: "● 연결됨 · 대기 0건 · 14:03"). */
    fun homehubRelayStatus(c: Context): String =
        sp(c).getString("homehub_relay_status", "") ?: ""

    fun setHomehubRelayStatus(c: Context, v: String) =
        sp(c).edit().putString("homehub_relay_status", v.take(200)).apply()

    // -------------------------------------------------- 원격 폰유즈 (v5.0.14)

    /** 주인이 켜 둔 원격 폰유즈. **기본은 꺼짐** — 켜야만 서버에 단계를 물어본다. */
    fun phoneUseOn(c: Context): Boolean = sp(c).getBoolean("phone_use_on", false)
    fun setPhoneUseOn(c: Context, v: Boolean) =
        sp(c).edit().putBoolean("phone_use_on", v).apply()

    /**
     * 폰유즈 토큰(`X-Phone-Use-Token`). 방 열쇠·릴레이 키와 마찬가지로 **폰에만**
     * 저장하고 화면에도 로그에도 되돌려 그리지 않는다 — 설정 칸은 늘 비어 있고
     * 힌트만 "저장됨"이다.
     */
    fun phoneUseToken(c: Context): String =
        sp(c).getString("phone_use_token", "")?.trim().orEmpty()

    fun setPhoneUseToken(c: Context, v: String) =
        sp(c).edit().putString("phone_use_token", v.trim()).apply()

    fun clearPhoneUseToken(c: Context) = sp(c).edit().remove("phone_use_token").apply()

    /** 설정 화면에 보여 줄 마지막 확인 결과(예: "● 연결됨 · 대기 0건 · 14:03"). */
    fun phoneUseStatus(c: Context): String =
        sp(c).getString("phone_use_status", "") ?: ""

    fun setPhoneUseStatus(c: Context, v: String) =
        sp(c).edit().putString("phone_use_status", v.take(200)).apply()

    // ------------------------------ 쿠팡 빈 리뷰 맞춤 문구 캐시 (v5.1.1)

    /**
     * 「쿠팡 빈 리뷰 채우기」가 쓸 상품명 키워드별 맞춤 문구 JSON(`{keyword:{summary,body}}`).
     * 비어 있으면 기본 정형 문구로 채운다. AI 왕복 없이 폰 안에서 이 문구를 그대로 쓴다.
     */
    fun coupangRecipeDrafts(c: Context): String =
        sp(c).getString("coupang_recipe_drafts", "")?.trim().orEmpty()

    fun setCoupangRecipeDrafts(c: Context, v: String) =
        sp(c).edit().putString("coupang_recipe_drafts", v.trim()).apply()

    fun clearCoupangRecipeDrafts(c: Context) =
        sp(c).edit().remove("coupang_recipe_drafts").apply()

    // ------------------------------------------- LG TV (v4.7.4)

    /**
     * 집 LAN 의 LG TV. 릴레이가 `wol`·`ssap` 명령을 앱 누르기 대신 직접 처리할 때 쓴다.
     * 주소는 `192.168.0.20` 처럼 적고(집 안 주소만), MAC 은 전원 켜기(WOL)에만 쓴다.
     * TV 가 준 페어링 키([lgTvClientKey])도 폰에만 둔다 — 화면에는 저장 여부만 보인다.
     */
    fun lgTvHost(c: Context): String = sp(c).getString("lg_tv_host", "")?.trim().orEmpty()

    fun setLgTvHost(c: Context, v: String) = sp(c).edit()
        .putString("lg_tv_host", LgTvLan.endpoint(v)?.host.orEmpty())
        .apply()

    fun lgTvMac(c: Context): String = sp(c).getString("lg_tv_mac", "")?.trim().orEmpty()

    fun setLgTvMac(c: Context, v: String) = sp(c).edit()
        .putString("lg_tv_mac", LgTvLan.normalizeMac(v).orEmpty())
        .apply()

    /** TV 가 처음 페어링에서 준 `client-key`. */
    fun lgTvClientKey(c: Context): String =
        sp(c).getString("lg_tv_client_key", "")?.trim().orEmpty()

    fun setLgTvClientKey(c: Context, v: String) =
        sp(c).edit().putString("lg_tv_client_key", v.trim()).apply()

    fun clearLgTvClientKey(c: Context) = sp(c).edit().remove("lg_tv_client_key").apply()

    /** TV 직접 제어 스위치. 꺼 두면 예전처럼 ThinQ 앱을 눌러 처리한다. */
    fun lgTvLanOn(c: Context): Boolean = sp(c).getBoolean("lg_tv_lan_on", true)

    fun setLgTvLanOn(c: Context, v: Boolean) =
        sp(c).edit().putBoolean("lg_tv_lan_on", v).apply()

    // ------------------------------------------- 홈허브 로그인 (v4.4.4)

    /**
     * 홈허브의 HTTP Basic 자격증명. 방 열쇠·릴레이 키와 같은 자리에 두고 **폰에만**
     * 저장한다(`allowBackup="false"`, 앱 전용 저장소) — 화면에도 되돌려 그리지 않는다.
     * host+realm마다 따로 두므로, 다른 서버가 같은 아이디를 물어도 섞이지 않는다.
     */
    private fun authKey(host: String, realm: String, tail: String): String =
        "homehub_auth_" + HomehubAuth.storageId(host, realm) + "_" + tail

    /** 저장된 아이디·비밀번호. 없으면 null(부르는 쪽이 로그인 창을 띄운다). */
    fun homehubAuth(c: Context, host: String, realm: String): Pair<String, String>? {
        val user = sp(c).getString(authKey(host, realm, "u"), "") ?: ""
        val pass = sp(c).getString(authKey(host, realm, "p"), "") ?: ""
        return if (user.isNotBlank() && pass.isNotEmpty()) user to pass else null
    }

    fun setHomehubAuth(c: Context, host: String, realm: String, user: String, pass: String) =
        sp(c).edit()
            .putString(authKey(host, realm, "u"), user.trim())
            .putString(authKey(host, realm, "p"), pass)
            .apply()

    /** 「홈허브 로그인 초기화」 — 저장된 자격증명을 모두 지운다. 지운 개수를 돌려준다. */
    fun clearHomehubAuth(c: Context): Int {
        val s = sp(c)
        val keys = s.all.keys.filter { it.startsWith("homehub_auth_") }
        if (keys.isEmpty()) return 0
        val edit = s.edit()
        for (k in keys) edit.remove(k)
        edit.apply()
        return keys.count { it.endsWith("_u") }
    }

    // --------------------------------------------------------- 패널 표시 설정

    /** Chat panel opacity, 0.55–1.00, applied live and kept between opens. */
    fun panelAlpha(c: Context): Float = sp(c).getFloat("panel_alpha", 1f).coerceIn(0.55f, 1f)
    fun setPanelAlpha(c: Context, v: Float) =
        sp(c).edit().putFloat("panel_alpha", v.coerceIn(0.55f, 1f)).apply()

    /** Height of the message area in dp; 0 means "use the screen-ratio default". */
    fun panelLogDp(c: Context): Int = sp(c).getInt("panel_log_dp", 0).coerceIn(0, 900)
    fun setPanelLogDp(c: Context, v: Int) =
        sp(c).edit().putInt("panel_log_dp", v.coerceIn(0, 900)).apply()

    /** Which side the panel is talking to: "gemini" or "office". */
    fun chatMode(c: Context): String = sp(c).getString("chat_mode", "gemini") ?: "gemini"
    fun setChatMode(c: Context, v: String) =
        sp(c).edit().putString("chat_mode", if (v == "office") "office" else "gemini").apply()

    // -------------------------------------------------- Gemini 사용량 (표시용)

    /** Local calendar day of the counters below, `YYYY-MM-DD`. */
    fun usageDay(c: Context): String = sp(c).getString("usage_day", "") ?: ""

    /** Input tokens spent today; 0 once the local date has moved on. */
    fun usageTodayIn(c: Context): Long =
        if (usageDay(c) == Usage.today()) sp(c).getLong("usage_today_in", 0L) else 0L

    /** Output tokens (answer + thoughts) spent today. */
    fun usageTodayOut(c: Context): Long =
        if (usageDay(c) == Usage.today()) sp(c).getLong("usage_today_out", 0L) else 0L

    fun usageTodayMicroUsd(c: Context): Long =
        if (usageDay(c) == Usage.today()) sp(c).getLong("usage_today_usd", 0L) else 0L

    fun usageTotalIn(c: Context): Long = sp(c).getLong("usage_total_in", 0L)
    fun usageTotalOut(c: Context): Long = sp(c).getLong("usage_total_out", 0L)
    fun usageTotalMicroUsd(c: Context): Long = sp(c).getLong("usage_total_usd", 0L)

    /**
     * Adds one answer's usage to today's and to the running total. The day is
     * rolled over here, so the first answer after midnight starts today at zero
     * while the total keeps growing.
     */
    fun addUsage(c: Context, inTokens: Long, outTokens: Long, microUsd: Long) {
        val s = sp(c)
        val today = Usage.today()
        val sameDay = s.getString("usage_day", "") == today
        val todayIn = (if (sameDay) s.getLong("usage_today_in", 0L) else 0L) + inTokens
        val todayOut = (if (sameDay) s.getLong("usage_today_out", 0L) else 0L) + outTokens
        val todayUsd = (if (sameDay) s.getLong("usage_today_usd", 0L) else 0L) + microUsd
        s.edit()
            .putString("usage_day", today)
            .putLong("usage_today_in", todayIn)
            .putLong("usage_today_out", todayOut)
            .putLong("usage_today_usd", todayUsd)
            .putLong("usage_total_in", s.getLong("usage_total_in", 0L) + inTokens)
            .putLong("usage_total_out", s.getLong("usage_total_out", 0L) + outTokens)
            .putLong("usage_total_usd", s.getLong("usage_total_usd", 0L) + microUsd)
            .apply()
    }

    /** The reset button: today and the running total both start again at zero. */
    fun resetUsage(c: Context) {
        sp(c).edit()
            .putString("usage_day", Usage.today())
            .putLong("usage_today_in", 0L)
            .putLong("usage_today_out", 0L)
            .putLong("usage_today_usd", 0L)
            .putLong("usage_total_in", 0L)
            .putLong("usage_total_out", 0L)
            .putLong("usage_total_usd", 0L)
            .apply()
    }

    // ------------------------------------------------------------- GEMS (v4.6.0 → v4.7.0)

    /**
     * GEMS 현황을 어디서 읽을지. 기본은 **오라클 중계**([GemsJson.SOURCE_RELAY]) — 폰에서
     * Tailscale 을 켜지 않아도 되고, 집 PC 는 현황만 올린다. PC 게이트웨이를 직접 읽던
     * 쓰던 사람은 설정에서 [GemsJson.SOURCE_GATEWAY] 로 바꾸면 주소만으로 그대로 된다.
     */
    fun gemsSource(c: Context): String =
        sp(c).getString("gems_source", GemsJson.SOURCE_RELAY) ?: GemsJson.SOURCE_RELAY

    fun setGemsSource(c: Context, v: String) =
        sp(c).edit().putString("gems_source", GemsJson.sourceOf(v)).apply()

    /** 오라클 중계 주소. 비어 있으면 [GemsJson.GEMS_RELAY_DEFAULT] 를 쓴다. */
    fun gemsRelayBase(c: Context): String = sp(c).getString("gems_relay_base", "") ?: ""

    fun setGemsRelayBase(c: Context, v: String) =
        sp(c).edit().putString("gems_relay_base", v.trim().trimEnd('/')).apply()

    /** 오라클 GEMS 중계 열쇠(`GEMS_RELAY_TOKEN`). 폰에만 저장한다. */
    fun gemsRelayToken(c: Context): String = sp(c).getString("gems_relay_token", "") ?: ""

    fun setGemsRelayToken(c: Context, v: String) =
        sp(c).edit().putString("gems_relay_token", v.trim()).apply()

    /**
     * 오라클 경유 한 종목 AI 분석 요청 전용 토큰(`GEMS_SINGLE_REVIEW_TOKEN`, v4.8.6).
     * 조회 열쇠(`gems_relay_token`)와 **따로** 저장한다 — 읽기 권한을 분석 요청에 섞지 않는다.
     */
    fun gemsSingleReviewToken(c: Context): String = sp(c).getString("gems_single_review_token", "") ?: ""

    fun setGemsSingleReviewToken(c: Context, v: String) =
        sp(c).edit().putString("gems_single_review_token", v.trim()).apply()

    /**
     * GEMS 게이트웨이 주소. 저장값이 비었거나 형식이 틀리면 기본 PC 주소를 쓴다
     * ([GemsJson.normalizeBase]). 토큰과 함께 이 파일에만 있고 저장소에는 없다.
     */
    fun gemsBase(c: Context): String = sp(c).getString("gems_base", "") ?: ""

    fun setGemsBase(c: Context, v: String) =
        sp(c).edit().putString("gems_base", v.trim().trimEnd('/')).apply()

    fun gemsToken(c: Context): String = sp(c).getString("gems_token", "") ?: ""

    fun setGemsToken(c: Context, v: String) =
        sp(c).edit().putString("gems_token", v.trim()).apply()

    /** 마지막으로 GEMS 전체를 읽은 시각 — 화면이 '언제 것인지'를 보여준다. */
    fun gemsSyncAt(c: Context): Long = sp(c).getLong("gems_sync_at", 0L)

    fun setGemsSyncAt(c: Context, v: Long) = sp(c).edit().putLong("gems_sync_at", v).apply()

    /** v4.9.4 — 오라클 중계를 마지막으로 정상 읽은 시각(ms). 실패해도 지우지 않는다. */
    fun gemsLastOkAt(c: Context): Long = sp(c).getLong("gems_last_ok_at", 0L)

    fun setGemsLastOkAt(c: Context, v: Long) = sp(c).edit().putLong("gems_last_ok_at", v).apply()

    /**
     * v4.9.4 — 마지막 실거래 제어 요청 결과(JSON: ok·http·code·message·at).
     * 토큰 값은 담지 않는다. 원격 제어 인증 상태를 지어내지 않고 실제 응답으로만 보여 준다.
     */
    fun gemsLastControl(c: Context): String = sp(c).getString("gems_last_control", "") ?: ""

    fun setGemsLastControl(c: Context, v: String) = sp(c).edit().putString("gems_last_control", v).apply()

    /**
     * 실거래 켜기/끄기 전용 제어 토큰(`GEMS_CONTROL_TOKEN`, v4.9.1).
     * 조회 열쇠(`gems_relay_token`)·분석 요청 토큰(`gems_single_review_token`)·게이트웨이 토큰과
     * **따로** 저장한다 — 같은 값이면 [GemsControl.controlToken] 이 거절하고 요청을 보내지 않는다.
     */
    fun gemsControlToken(c: Context): String = sp(c).getString("gems_control_token", "") ?: ""

    fun setGemsControlToken(c: Context, v: String) =
        sp(c).edit().putString("gems_control_token", v.trim()).apply()

    /** 예전(v4.6.0) 제어 스위치 자리 — 지금은 실거래 스위치가 서버 `live` 상태를 따르므로 쓰지 않는다. */
    fun gemsControlOn(c: Context): Boolean = sp(c).getBoolean("gems_control_on", false)

    fun setGemsControlOn(c: Context, v: Boolean) =
        sp(c).edit().putBoolean("gems_control_on", v).apply()

    /** GEMS 탭에서 마지막으로 고른 「금콩에 넘길 방」 — 비어 있으면 기본 방을 쓴다. */
    fun gemsRoom(c: Context): String = sp(c).getString("gems_room", "") ?: ""

    fun setGemsRoom(c: Context, v: String) = sp(c).edit().putString("gems_room", v.trim()).apply()
}
