package com.taekyeong.phonelink

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.BaseInputConnection
import android.webkit.CookieManager
import android.webkit.HttpAuthHandler
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/**
 * 금콩 v4.4.2 — 워크스페이스 **방 들어가기**.
 *
 * 카드에 세 줄만 잘려 보이던 방을 **진짜 그 방 안으로 들어가** 워크스페이스 영역
 * 전체(가로 꽉 참 + 세로 전체 높이)를 대화방으로 쓰는 빌드다. 목록↔대화방은
 * `activeRoomId` 하나로 갈리고(워크스페이스 탭 안의 두 상태), `← 방 목록`·
 * Android 뒤로가기로 목록에 돌아온다([enterRoom]·[closeRoom]·[setupBackToRoomList]).
 *
 * 대화방은 최근 30~50줄([RoomDetail.MAX_LINES])을 스크롤해 읽고, 하단 입력창으로
 * 바로 답한다. 입력 초안·담당 업무·전송 중 상태는 목록 카드와 **같은 자리**
 * ([RoomDrafts]·[sending])를 쓰므로, 어디서 쓰다 들어가거나 나와도 글이 유실되거나
 * 다른 방과 섞이지 않는다. 방이 하나뿐이면 화면이 넓어도 1열로 꽉 채운다
 * ([WorkspaceLayout.columnsFor]).
 *
 * v4.4.1의 긴급 수정 — 링크에서 비서실 주소(`office_base`)를 함께 저장하고 기존
 * 폰도 링크 쪽 주소를 먼저 보며, 워크스페이스 오류에는 `3. 태경비서실`로 바로
 * 내려가는 CTA([openOfficeSettings])를 둔다 — 도 그대로다.
 *
 * **홈허브**: 오라클 홈허브(`https://home.168-110-12-217.sslip.io`, 설정에서
 * 바꿀 수 있다)를 WebView로 바로 띄워 집 안을 제어한다. 이 WebView는 https만
 * 열고, 홈허브와 같은 호스트(와 그 하위 도메인) 안에만 머문다 — `file://`·
 * `javascript:`·`data:`와 다른 사이트는 열지 않는다([HomehubWeb]).
 *
 * **워크스페이스**: 오라클 방 JSON API의 방들을 카드로 늘어놓은 멀티 AI 업무판.
 * 1열(접힌 폰)/2열(펼친 폴드)/3열(태블릿)로 너비에 따라 바뀌고, 방마다 이름·
 * 참여자 배지·담당 업무 한 줄·최근 대화 3개·독립 입력창이 있다. 초안·전송 중
 * 상태·커서·요청 간격은 모두 `roomId`별로 갈라 둔다([RoomDrafts], [RoomGate]).
 *
 * **설정**: 접근성·Gemini 키·모델·비서실 주소·열쇠, 홈허브(웹 주소·릴레이),
 * 루미·호출어, 사용량 카드, 마지막 크래시 — v4.3.0의 설정 그대로다.
 *
 * v4.3.0의 펫 오버레이·짧은 클릭/꾹 눌러 이동·「금콩아」 호출어·홈 위젯·홈허브
 * 릴레이는 그대로 동작한다. 오버레이 루트의 `layoutParams`는 여전히 건드리지
 * 않는다([OverlayController]의 `WindowManager.LayoutParams` 크래시 방지).
 *
 * Everything that builds a screen is wrapped: a failure leaves a readable
 * message and a record in [CrashCatcher] instead of closing the app. The office
 * WebView is not in the layout — it is built here, and left out entirely when
 * the last two starts died at once (안전 모드), because a native WebView crash
 * cannot be caught and the app still has to open.
 */
class MainActivity : AppCompatActivity() {

    companion object {
        private const val CUSTOM_MODEL = "직접 입력"

        /** 위젯 🎤의 대체 경로: 백그라운드에서 서비스를 못 열었을 때 앱이 대신 듣는다. */
        const val EXTRA_LISTEN_ONCE = "listen_once"

        /** 위젯이 마이크 권한이 없어 앱을 열었을 때 — 권한 창을 바로 띄운다. */
        const val EXTRA_ASK_MIC = "ask_mic"

        /** 「@태경님」 알림을 눌렀을 때 — 그 방을 바로 연다(v4.5.0). */
        const val EXTRA_ROOM = "room"

        /** 워크스페이스가 방의 새 글을 다시 물어보는 간격. */
        private const val ROOM_REFRESH_MS = 20_000L

        /** 방 목록을 다시 부르는 최소 간격(탭을 오갈 때 매번 부르지 않게). */
        private const val ROOM_LIST_GAP_MS = 5_000L

        /** 피클 한도를 다시 물어보는 간격 — 피클 앱이 알려 주는 마지막 값이다(v4.4.7). */
        private const val PICKLE_QUOTA_GAP_MS = 60_000L

        /** 참가자 목록을 다시 읽는 최소 간격(칩을 여러 번 눌러도 방 API를 쏟지 않게). */
        private const val PEOPLE_GAP_MS = 8_000L

        /** 웹이 시킨 말의 발화 id — 다른 발화와 섞이지 않게(v4.5.0). */
        private const val WEB_UTTERANCE = "linkong-web-speech"
    }

    /** 하단 탭 다섯. 모든 화면은 같은 자리(contentHost)를 나눠 쓴다 (가계부는 v5.0.0). */
    private enum class Tab { HOMEHUB, WORKSPACE, GEMS, BUDGET, SETTINGS }

    private val models: MutableList<String> = ArrayList(Prefs.MODEL_CHOICES)

    private val micPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            refresh()
            // 결과가 무엇이든 대기 요청은 여기서 한 번 쓰고 지운다 — 거절을 남겨 두면
            // 나중에 채팅의 🎤로 권한을 허용했을 때 호출어 대기까지 저절로 켜진다.
            val mic = MainSwitches.afterMicPermission(granted, pendingWake)
            pendingWake = mic.pending
            if (mic.startWake) {
                // 호출어 스위치를 누른 뒤 권한을 물은 경우 — 허용되면 바로 이어서 켠다.
                setWakeOn(true)
                return@registerForActivityResult
            }
            // 거절이면 스위치도 곧바로 끈다 — 대기 요청만 지우고 스위치를 켜 둔 채로
            // 두면, 주인은 설정 화면을 닫았다 열기 전까지 "켜진" 스위치를 보게 된다.
            // (위 refresh()는 pendingWake를 지우기 **전**에 돌아 아직 켜진 값을 그린다.)
            syncWakeSwitch()
            Toast.makeText(
                this,
                if (granted) "🎤 마이크를 허용했습니다 · 채팅의 🎤로 말해 주세요"
                else "마이크를 허용하지 않았습니다 · 글자로 입력할 수 있습니다",
                Toast.LENGTH_LONG
            ).show()
        }

    /**
     * 홈허브 웹 화면의 🎤가 기다리는 **런타임 마이크 권한** 결과 (v4.4.4).
     *
     * 웹은 `RECORD_AUDIO`를 물을 수 없으므로 앱이 대신 묻고, 결과에 따라 잡아 둔
     * [PermissionRequest]를 `grant` 또는 `deny`로 닫는다. 채팅 🎤([micPermission])와
     * 따로 둬야 웹의 마이크 허용이 호출어 대기 스위치를 건드리지 않는다.
     */
    private val webMicPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val request = pendingWebAudio
            pendingWebAudio = null
            if (request == null) return@registerForActivityResult
            try {
                if (granted) {
                    request.grant(HomehubAuth.audioOnly(request.resources))
                    // 웹이 마이크를 잡았다 — 호출어 대기가 비켜 준다(v4.5.0).
                    MicYield.acquire(MicYield.OWNER_HOMEHUB)
                    toastLong("홈허브 화면의 마이크를 허용했습니다")
                } else {
                    request.deny()
                    toastLong("홈허브 화면에서 말하려면 마이크를 허용해 주세요")
                }
            } catch (t: Throwable) {
                CrashCatcher.note(this, "홈허브 마이크 권한", t)
            }
        }

    /**
     * Android 13+ 알림 권한. 거절해도 호출어 대기는 돈다 — 다만 "듣고 있다"는
     * 상시 알림이 보이지 않으므로, 켜는 순간 한 번만 요청한다.
     */
    private val notifyPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                toastLong("알림을 허용하지 않아 '듣는 중' 표시가 보이지 않습니다 · 대기는 계속됩니다")
            }
        }

    /**
     * 홈허브 웹의 **파일 고르기** 결과 (v4.4.6).
     *
     * `<input type="file">`(사진 액자 「사진 올리기」·타임트리 `.ics`)을 누르면
     * WebView가 [WebChromeClient.onShowFileChooser]로 이 앱에 창을 부탁한다. 그
     * 요청을 잡아 두고 시스템 파일 창을 띄운 뒤, 고른 파일을 웹에 돌려준다.
     * 고르지 않고 닫으면 `null`을 보내야 한다 — 답하지 않으면 웹의 파일 칸이
     * 그대로 멈춰 다음에 또 눌러도 창이 열리지 않는다.
     */
    private val homehubFileChooser =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val callback = pendingFileChooser
            pendingFileChooser = null
            if (callback == null) return@registerForActivityResult
            val picked = result.resultCode == Activity.RESULT_OK
            val uris = if (picked) chosenFiles(result.data) else null
            try {
                callback.onReceiveValue(uris)
            } catch (t: Throwable) {
                CrashCatcher.note(this, "홈허브 파일 돌려주기", t)
            }
            // 그냥 닫은 것(취소)에는 아무 말도 하지 않는다.
            if (picked && uris == null) toastLong("고른 파일이 없습니다")
        }

    /** 파일 창을 기다리는 웹의 요청(한 번 쓰고 지운다). */
    private var pendingFileChooser: ValueCallback<Array<Uri>>? = null

    /**
     * 잡아 둔 파일 요청을 `null`로 답하고 지운다 (v4.4.6).
     *
     * 답하지 않은 요청을 남기면 웹의 파일 칸이 그대로 멈춰 다음에 또 눌러도 창이
     * 열리지 않는다. 그래서 요청이 사라지는 자리 — 새 요청이 덮어쓸 때, 웹 화면을
     * 끌 때([toggleOfficeWeb]), 화면이 닫힐 때([onDestroy]) — 는 모두 이 함수를 지난다.
     */
    private fun closePendingFileChooser() {
        val callback = pendingFileChooser
        pendingFileChooser = null
        if (callback == null) return
        try {
            callback.onReceiveValue(null)
        } catch (ignored: Throwable) {
            // already answered
        }
    }

    /** 마이크 권한을 기다리는 중인 호출어 켜기 요청. */
    private var pendingWake = false

    /** 홈허브 웹의 🎤가 권한 창을 기다리는 동안 잡아 둔 요청(한 번 쓰고 지운다). */
    private var pendingWebAudio: PermissionRequest? = null

    /** 같은 host+realm에서 로그인 창을 몇 번 띄웠는지 — 401 무한 루프를 막는다. */
    private val authPrompts = HomehubAuth.Prompts()

    /** 떠 있는 홈허브 로그인 창. 화면이 닫힐 때 답하지 않은 요청을 정리한다. */
    private var authDialog: AlertDialog? = null
    private var authHandler: HttpAuthHandler? = null

    private var web: WebView? = null
    private var webFailure: String = ""

    private lateinit var webHost: ViewGroup
    private lateinit var safePanel: View
    private lateinit var tvSafe: TextView
    private lateinit var headerDot: View
    private lateinit var tvTitle: TextView
    private lateinit var tvCost: TextView
    private lateinit var btnPause: TextView
    private lateinit var settingsPanel: View

    private lateinit var tvStatus: TextView
    private lateinit var tvGuard: TextView
    private lateinit var tvGuardLog: TextView
    private lateinit var tvUsage: TextView
    private lateinit var tvCrash: TextView
    private lateinit var etApiKey: EditText
    private lateinit var spModel: Spinner
    private lateinit var etModelCustom: EditText
    private lateinit var btnModels: Button
    private lateinit var btnBubble: Button
    private lateinit var btnMic: Button
    private lateinit var swPetWalk: Switch
    private lateinit var swPetWeb: Switch
    private lateinit var swWake: Switch

    private lateinit var etOfficeLink: EditText
    private lateinit var etOfficeRoom: EditText
    private lateinit var etOfficeKey: EditText
    private lateinit var btnOfficeTest: Button
    private lateinit var btnOfficeRooms: Button
    private lateinit var btnOfficeWeb: Button

    private lateinit var etHomehubUrl: EditText
    private lateinit var etHomehubWeb: EditText
    private lateinit var etHomehubKey: EditText
    private lateinit var swHomehubRelay: Switch
    private lateinit var tvHomehubStatus: TextView
    private lateinit var btnHomehubTest: Button
    private lateinit var btnHomehubSave: Button
    private lateinit var btnHomehubAuthReset: Button

    /** LG TV 직접 제어 칸 (v4.7.4) — 주소·MAC. 페어링 키는 화면에 그리지 않는다. */
    private lateinit var etLgTvHost: EditText
    private lateinit var etLgTvMac: EditText
    private lateinit var tvLgTvStatus: TextView
    private lateinit var etPhoneUseToken: EditText
    private lateinit var swPhoneUse: Switch
    private lateinit var btnPhoneUseSave: Button
    private lateinit var tvPhoneUseStatus: TextView

    /** 금콩 내장 쿠팡 빈 리뷰 채우기 (v5.1.0) — 온디바이스 원탭 보조 레시피. */
    private lateinit var btnCoupangRecipeStart: Button
    private lateinit var btnCoupangRecipeStop: Button
    private lateinit var tvCoupangRecipeStatus: TextView

    private lateinit var tabHomehub: TextView
    private lateinit var tabWorkspace: TextView
    private lateinit var tabGems: TextView
    private lateinit var tabBudget: TextView
    private lateinit var tabSettings: TextView
    /** 하단 탭 다섯을 담은 58dp 줄 — 키보드가 올라오면 숨긴다(v4.5.0). */
    private lateinit var tabBar: LinearLayout

    /** 가계부 탭 (v5.0.0) — 「태리 가계부」 웹 화면 · 결제 알림 수집 상태. */
    private lateinit var budgetPanel: View
    private lateinit var budgetWebHost: FrameLayout
    private lateinit var tvBudgetStatus: TextView
    private lateinit var btnBudgetRefresh: TextView
    private lateinit var btnBudgetSettings: TextView
    private var budgetTab: BudgetTab? = null

    /**
     * GEMS 탭 (v4.7.0). 오라클 중계 또는 PC 게이트웨이를 **읽기만** 하고,
     * 종목·근거를 금콩 워크스페이스 방으로 넘기는 다리까지 맡는다([GemsPanel]).
     */
    private lateinit var gemsPanel: LinearLayout
    private lateinit var tvGemsHeader: TextView
    private val gems = GemsPanel(object : GemsPanel.GemsHost {
        override fun gemsToast(text: String) {
            runOnUiThread { toastLong(text) }
        }

        override fun gemsHandoff(text: String) {
            runOnUiThread { sendGemsHandoff(text) }
        }
    })
    /** 화면 전체 높이를 가진 뿌리 — 창이 키보드만큼 줄었는지 여기서 본다(v4.5.0). */
    private lateinit var mainRoot: View
    private lateinit var workspacePanel: View
    private lateinit var tvWorkspaceUsage: TextView
    private lateinit var tvWorkspaceHint: TextView
    private lateinit var btnWorkspaceFix: TextView

    /** 설정 탭의 `3. 태경비서실` 제목 — 워크스페이스 오류에서 여기로 스크롤한다. */
    private lateinit var tvOfficeSection: TextView
    private lateinit var btnNewRoom: TextView
    private lateinit var workspaceColumns: LinearLayout

    // ---- Pickle Desk 도구 모음·사이드바 (v4.4.3)
    private lateinit var workspaceBody: View
    private lateinit var workspaceSidebar: View
    private lateinit var btnSidebarToggle: TextView
    private lateinit var sidebarRooms: LinearLayout
    private lateinit var tvSidebarRoomCount: TextView
    private lateinit var btnSidebarNew: TextView
    private lateinit var btnSidebarHome: TextView
    private lateinit var dotSidebarOffice: View
    private lateinit var dotSidebarGemini: View
    private lateinit var tvSidebarOffice: TextView
    private lateinit var tvSidebarGemini: TextView
    private lateinit var tvSidebarUsageTokens: TextView
    private lateinit var tvSidebarUsageCost: TextView
    private lateinit var tvSidebarQuota: TextView

    // ---- 피클 한도 상태바·참가자 팝업 (v4.4.7)
    private lateinit var pickleQuotaBox: View
    private lateinit var pickleQuotaBars: LinearLayout
    private lateinit var btnPickleQuotaRefresh: TextView
    private lateinit var pickleQuotaStrip: View
    private lateinit var pickleQuotaChips: LinearLayout
    private lateinit var workspaceChipScroll: View
    private lateinit var workspaceChipBar: LinearLayout
    private lateinit var workspaceScroll: ScrollView
    private lateinit var btnFilterAll: TextView
    private lateinit var btnFilterActive: TextView
    private lateinit var btnFilterWaiting: TextView
    private lateinit var btnFontMinus: TextView
    private lateinit var btnFontPlus: TextView
    private lateinit var tvFontSize: TextView
    private lateinit var btnColAuto: TextView
    private lateinit var btnCol1: TextView
    private lateinit var btnCol2: TextView
    private lateinit var btnCol3: TextView
    private lateinit var btnRefreshAll: TextView

    // ---- 워크스페이스의 두 상태: 방 목록 / 방 상세(대화방) (v4.4.2)
    private lateinit var workspaceList: View
    private lateinit var roomDetail: View
    private lateinit var tvDetailName: TextView
    private lateinit var tvDetailState: TextView
    private lateinit var tvDetailTask: TextView
    private lateinit var roomDetailBadges: LinearLayout
    /** 참가자 칩 + 담당 업무 한 줄 — 키보드가 올라와 있는 동안 접는다 (v4.4.10). */
    private lateinit var detailSubRow: View
    private lateinit var detailScroll: ScrollView
    private lateinit var detailMessages: LinearLayout
    private lateinit var tvDetailEmpty: TextView
    private lateinit var etDetailDraft: EditText
    private lateinit var btnDetailSend: Button
    private lateinit var btnDetailRefresh: TextView
    private lateinit var btnRoomBack: TextView

    private var tab = Tab.HOMEHUB

    /** 키보드가 올라와 있는가 — [mainRoot]의 높이 변화로 판단한다(v4.5.0). */
    private var imeUp = false

    /** 「@태경님」을 부른 글을 알림 창에 남기는 쪽 — 방 하나가 한 번만(v4.5.0). */
    private val mentionNotifier by lazy { MentionNotifier(this) }

    /** 홈허브·NORR 웹이 부르는 음성 다리 `window.LinkongVoice` (v4.5.0). */
    private val voiceBridge by lazy { VoiceBridge() }

    /** 웹이 시킨 말을 하는 TTS — 상태는 0 없음 / 1 만드는 중 / 2 쓸 수 있음 / 3 이 기기에서 못 씀. */
    private var webTts: TextToSpeech? = null
    private var webTtsState = 0
    private var pendingWebSpeech: String? = null

    /** 방 카드의 열 수·순서. 너비가 바뀌면 [applyColumns]가 다시 나눈다. */
    private var currentColumns = 0
    private var layoutSignature = ""
    private val roomOrder = ArrayList<String>()
    private val roomCards = HashMap<String, RoomCard>()

    /** 방별 입력 초안·담당 업무. 방 키 하나에 글 하나라 다른 방과 섞이지 않는다. */
    private var drafts = RoomDrafts()
    private var tasks = RoomDrafts()

    /** 지금 보내는 중인 방들 — 방별로 따로 센다. */
    private val sending = HashSet<String>()

    // ---- @이름 자동완성 (v5.0.8) — 방 상세·방 카드 입력창이 함께 쓰는 팝업 하나
    private var mentionPopup: PopupWindow? = null
    private var mentionPopupScroll: ScrollView? = null
    private var mentionPopupRows: LinearLayout? = null
    private var mentionAnchor: EditText? = null
    private var mentionRoomId: String = ""
    private var mentionStart: Int = 0
    private var mentionEnd: Int = 0
    private var mentionQueryKey: String = ""
    private var mentionItems: List<MentionCandidate> = emptyList()
    private var mentionIndex: Int = 0
    private var mentionPicking: Boolean = false
    private val mentionPeopleLoading = HashSet<String>()
    private val mentionPeopleTriedAt = HashMap<String, Long>()

    private var roomListBusy = false
    private var lastRoomListAt = 0L
    private var lastRoomMessagesAt = 0L

    /**
     * 지금 들어가 있는 방(v4.4.2). null이면 방 목록 — 워크스페이스 탭은 이 값
     * 하나로 두 화면을 가른다. 목록 카드와 상세 화면이 같은 방을 가리킬 때
     * 초안·전송 중 상태가 저절로 한 곳으로 모인다.
     */
    private var activeRoomId: String? = null

    /** 방 목록이 마지막으로 준 방 정보 — 들어간 방의 이름·배지·인원을 다시 그린다. */
    private val roomInfos = HashMap<String, RoomInfo>()

    /** 방별 마지막 읽기 결과 — 카드의 `연결됨/연결 오류` 배지 (v4.4.3). */
    private class RoomRead(val error: String?, val lines: Int)
    private val roomReads = HashMap<String, RoomRead>()

    /** 방별 한도 소진 보고 여부 — 사이드바·홈 요약에만 쓴다(카드에는 %도 한도도 없다). */
    private val roomQuota = HashMap<String, Boolean>()
    private var quotaRooms = 0

    /** 피클별 남은 한도 — 마지막으로 받은 값(v4.4.7). 비어 있으면 상태바를 숨긴다. */
    private var pickleBars: List<PickleBar> = emptyList()
    private var pickleQuotaBusy = false
    private var lastPickleQuotaAt = 0L

    /** 방별 참가자 목록을 마지막으로 읽은 때(방 코드 → ms). */
    private val lastPeopleAt = HashMap<String, Long>()

    /** 한도 상태바를 마지막으로 그린 모양 — 같은 내용이면 다시 그리지 않는다. */
    private var pickleQuotaSignature = ""

    /** 도구 모음 상태 — 글자 크기·열 수·상태 필터 (v4.4.3). */
    private var fontSp = DeskFont.DEFAULT
    private var columnChoice = DeskColumns.AUTO
    private var filterChoice = DeskFilter.ALL

    /** 넓은 화면에서 왼쪽 사이드바를 접었는가 (v4.4.3). */
    private var sidebarCollapsed = false

    private var detailBusy = false
    private var lastDetailAt = 0L

    /**
     * 대화방이 맨 아래(최근 글)를 보고 있는가 — 키보드가 올라와 창이 줄어도
     * 최근 글을 따라갈지 정한다 (v4.4.10). 위로 올려 지난 글을 읽는 중이면
     * 거짓이 되어 읽던 자리를 지킨다.
     */
    private var detailFollowing = true

    /** 키보드가 올라와 있는가 — 올라와 있는 동안 상단 둘째 줄을 접는다 (v4.4.10). */
    private var detailImeUp = false

    /** 초안 저장을 잠깐 미루는 일 — 글자를 칠 때마다 폰에 쓰지 않게. */
    private val saveDraftsSoon = Runnable { persistDrafts() }

    /** 카드 하나의 화면 요소. 카드는 방마다 한 번만 만들어 두고 열만 옮긴다. */
    private class RoomCard(
        val roomId: String,
        val root: View,
        val tvRoomAvatar: TextView,
        val tvRoomName: TextView,
        val tvAgentBadge: TextView,
        val tvRoomState: TextView,
        val tvRoomTask: TextView,
        val roomBadges: LinearLayout,
        /** 카드 가운데 AI 오피스 미리보기 상자 — 폭에 맞춰 높이가 바뀐다(v5.0.11), WebView 는 코드가 만든다 (v5.0.6). */
        val officeHost: FrameLayout,
        val officeFallback: TextView,
        val etRoomDraft: EditText,
        val btnRoomSend: Button,
        val btnRoomOpen: TextView,
        val btnRoomRefresh: TextView
    ) {
        /** 이 카드에 붙인 AI 오피스 WebView. null이면 아직 안 만들었거나 안전 모드다. */
        var officeWeb: WebView? = null
        /** 마지막으로 loadUrl 한 주소 — 같으면 다시 불러오지 않는다. */
        var officeUrl: String = ""
        /** SSL·HTTP 오류로 안내 문구를 보여 주는 중인가. */
        var officeFailed: Boolean = false
        /** 마지막으로 높이를 맞춘 상자 폭(dp). 같으면 다시 계산하지 않는다(v5.0.11). */
        var officeWidthDp: Int = -1
        /** 폭에 따른 높이 리스너를 이미 달았는가. */
        var officeHeightBound: Boolean = false
    }

    private lateinit var modelAdapter: ArrayAdapter<String>

    private val ticker = Handler(Looper.getMainLooper())
    private var binding = false
    private var loadedUrl: String = ""
    private var viewsReady = false

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            ticker.postDelayed(this, 2_000L)
        }
    }

    // ------------------------------------------------------------- 시작

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Idempotent: the Application already did this, but the settings screen
        // must never run without a black box even if it started some other way.
        try {
            CrashCatcher.install(applicationContext)
        } catch (ignored: Throwable) {
            // nothing to do
        }

        try {
            setContentView(R.layout.activity_main)
            bindViews()
            viewsReady = true
        } catch (t: Throwable) {
            CrashCatcher.note(this, "activity_main 펼치기", t)
            viewsReady = false
            showFallback(t)
            return
        }

        // A build older than this one saved "gemini-2.5-flash", which the API
        // now answers with 404. Move that value before anything is shown.
        step("설정 이전") { Prefs.migrate(this) }
        step("워크스페이스 저장값") { restoreWorkspaceState() }

        step("가계부 화면") {
            budgetTab = BudgetTab(this, budgetWebHost, tvBudgetStatus) { title ->
                if (viewsReady && tab == Tab.BUDGET) tvTitle.text = title
            }
        }
        step("웹 화면") { ensureWeb() }
        step("설정 화면") { setupSettings() }
        step("워크스페이스 화면") { setupWorkspace() }
        step("탭 열기") { selectTab(Tab.HOMEHUB) }
        step("뒤로가기") { setupBackToRoomList() }
        step("버튼 연결") { wireTopBar() }
        step("호출어 연결") { handleIntent(intent) }

        if (CrashCatcher.isUnseen(this)) announceLastCrash()
    }

    /** Runs one startup step; a failure is recorded and the next step still runs. */
    private inline fun step(name: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            CrashCatcher.note(this, name, t)
            if (name == "웹 화면") {
                webFailure = t.javaClass.simpleName + ": " + (t.message ?: "")
                showSafePanel()
            }
        }
    }

    private fun bindViews() {
        webHost = findViewById(R.id.webHost)
        safePanel = findViewById(R.id.safePanel)
        tvSafe = findViewById(R.id.tvSafe)

        headerDot = findViewById(R.id.headerDot)
        tvTitle = findViewById(R.id.tvTitle)
        tvCost = findViewById(R.id.tvCost)
        btnPause = findViewById(R.id.btnPause)
        settingsPanel = findViewById(R.id.settingsPanel)

        tabHomehub = findViewById(R.id.tabHomehub)
        tabWorkspace = findViewById(R.id.tabWorkspace)
        tabGems = findViewById(R.id.tabGems)
        tabBudget = findViewById(R.id.tabBudget)
        tabSettings = findViewById(R.id.tabSettings)
        tabBar = findViewById(R.id.tabBar)
        budgetPanel = findViewById(R.id.budgetPanel)
        budgetWebHost = findViewById(R.id.budgetWebHost)
        tvBudgetStatus = findViewById(R.id.tvBudgetStatus)
        btnBudgetRefresh = findViewById(R.id.btnBudgetRefresh)
        btnBudgetSettings = findViewById(R.id.btnBudgetSettings)
        gemsPanel = findViewById(R.id.gemsPanel)
        tvGemsHeader = findViewById(R.id.tvGemsHeader)
        gems.bind(
            findViewById(R.id.tvGemsStatus),
            findViewById(R.id.gemsBody),
            findViewById(R.id.gemsNav),
            findViewById(R.id.gemsGroups),
            findViewById(R.id.gemsLiveRow),
            findViewById(R.id.btnGemsLive),
            findViewById(R.id.btnGemsStop)
        )
        mainRoot = findViewById(R.id.mainRoot)
        workspacePanel = findViewById(R.id.workspacePanel)
        tvWorkspaceUsage = findViewById(R.id.tvWorkspaceUsage)
        tvWorkspaceHint = findViewById(R.id.tvWorkspaceHint)
        btnWorkspaceFix = findViewById(R.id.btnWorkspaceFix)
        tvOfficeSection = findViewById(R.id.tvOfficeSection)
        btnNewRoom = findViewById(R.id.btnNewRoom)
        workspaceColumns = findViewById(R.id.workspaceColumns)

        workspaceList = findViewById(R.id.workspaceList)
        roomDetail = findViewById(R.id.roomDetail)
        tvDetailName = findViewById(R.id.tvDetailName)
        tvDetailState = findViewById(R.id.tvDetailState)
        tvDetailTask = findViewById(R.id.tvDetailTask)
        roomDetailBadges = findViewById(R.id.roomDetailBadges)
        detailSubRow = findViewById(R.id.detailSubRow)
        detailScroll = findViewById(R.id.detailScroll)
        detailMessages = findViewById(R.id.detailMessages)
        tvDetailEmpty = findViewById(R.id.tvDetailEmpty)
        etDetailDraft = findViewById(R.id.etDetailDraft)
        btnDetailSend = findViewById(R.id.btnDetailSend)
        btnDetailRefresh = findViewById(R.id.btnDetailRefresh)
        btnRoomBack = findViewById(R.id.btnRoomBack)

        // ---- Pickle Desk 도구 모음·사이드바 (v4.4.3)
        workspaceBody = findViewById(R.id.workspaceBody)
        workspaceSidebar = findViewById(R.id.workspaceSidebar)
        btnSidebarToggle = findViewById(R.id.btnSidebarToggle)
        sidebarRooms = findViewById(R.id.sidebarRooms)
        tvSidebarRoomCount = findViewById(R.id.tvSidebarRoomCount)
        btnSidebarNew = findViewById(R.id.btnSidebarNew)
        btnSidebarHome = findViewById(R.id.btnSidebarHome)
        dotSidebarOffice = findViewById(R.id.dotSidebarOffice)
        dotSidebarGemini = findViewById(R.id.dotSidebarGemini)
        tvSidebarOffice = findViewById(R.id.tvSidebarOffice)
        tvSidebarGemini = findViewById(R.id.tvSidebarGemini)
        tvSidebarUsageTokens = findViewById(R.id.tvSidebarUsageTokens)
        tvSidebarUsageCost = findViewById(R.id.tvSidebarUsageCost)
        tvSidebarQuota = findViewById(R.id.tvSidebarQuota)
        pickleQuotaBox = findViewById(R.id.pickleQuotaBox)
        pickleQuotaBars = findViewById(R.id.pickleQuotaBars)
        btnPickleQuotaRefresh = findViewById(R.id.btnPickleQuotaRefresh)
        pickleQuotaStrip = findViewById(R.id.pickleQuotaStrip)
        pickleQuotaChips = findViewById(R.id.pickleQuotaChips)
        workspaceChipScroll = findViewById(R.id.workspaceChipScroll)
        workspaceChipBar = findViewById(R.id.workspaceChipBar)
        workspaceScroll = findViewById(R.id.workspaceScroll)
        btnFilterAll = findViewById(R.id.btnFilterAll)
        btnFilterActive = findViewById(R.id.btnFilterActive)
        btnFilterWaiting = findViewById(R.id.btnFilterWaiting)
        btnFontMinus = findViewById(R.id.btnFontMinus)
        btnFontPlus = findViewById(R.id.btnFontPlus)
        tvFontSize = findViewById(R.id.tvFontSize)
        btnColAuto = findViewById(R.id.btnColAuto)
        btnCol1 = findViewById(R.id.btnCol1)
        btnCol2 = findViewById(R.id.btnCol2)
        btnCol3 = findViewById(R.id.btnCol3)
        btnRefreshAll = findViewById(R.id.btnRefreshAll)

        tvStatus = findViewById(R.id.tvStatus)
        tvGuard = findViewById(R.id.tvGuard)
        tvGuardLog = findViewById(R.id.tvGuardLog)
        tvUsage = findViewById(R.id.tvUsage)
        tvCrash = findViewById(R.id.tvCrash)
        etApiKey = findViewById(R.id.etApiKey)
        spModel = findViewById(R.id.spModel)
        etModelCustom = findViewById(R.id.etModelCustom)
        btnModels = findViewById(R.id.btnModels)
        btnBubble = findViewById(R.id.btnBubble)
        btnMic = findViewById(R.id.btnMic)
        swPetWalk = findViewById(R.id.swPetWalk)
        swPetWeb = findViewById(R.id.swPetWeb)
        swWake = findViewById(R.id.swWake)
        etOfficeLink = findViewById(R.id.etOfficeLink)
        etOfficeRoom = findViewById(R.id.etOfficeRoom)
        etOfficeKey = findViewById(R.id.etOfficeKey)
        btnOfficeTest = findViewById(R.id.btnOfficeTest)
        btnOfficeRooms = findViewById(R.id.btnOfficeRooms)
        btnOfficeWeb = findViewById(R.id.btnOfficeWeb)
        etHomehubUrl = findViewById(R.id.etHomehubUrl)
        etHomehubWeb = findViewById(R.id.etHomehubWeb)
        etHomehubKey = findViewById(R.id.etHomehubKey)
        swHomehubRelay = findViewById(R.id.swHomehubRelay)
        tvHomehubStatus = findViewById(R.id.tvHomehubStatus)
        btnHomehubTest = findViewById(R.id.btnHomehubTest)
        btnHomehubSave = findViewById(R.id.btnHomehubSave)
        btnHomehubAuthReset = findViewById(R.id.btnHomehubAuthReset)
        etLgTvHost = findViewById(R.id.etLgTvHost)
        etLgTvMac = findViewById(R.id.etLgTvMac)
        tvLgTvStatus = findViewById(R.id.tvLgTvStatus)
        etPhoneUseToken = findViewById(R.id.etPhoneUseToken)
        swPhoneUse = findViewById(R.id.swPhoneUse)
        btnPhoneUseSave = findViewById(R.id.btnPhoneUseSave)
        tvPhoneUseStatus = findViewById(R.id.tvPhoneUseStatus)
        btnCoupangRecipeStart = findViewById(R.id.btnCoupangRecipeStart)
        btnCoupangRecipeStop = findViewById(R.id.btnCoupangRecipeStop)
        tvCoupangRecipeStatus = findViewById(R.id.tvCoupangRecipeStatus)
    }

    private fun wireTopBar() {
        findViewById<View>(R.id.btnSettings).setOnClickListener { selectTab(Tab.SETTINGS) }
        findViewById<View>(R.id.btnSettingsClose).setOnClickListener { selectTab(Tab.HOMEHUB) }
        findViewById<View>(R.id.btnPause).setOnClickListener { togglePause() }
        findViewById<View>(R.id.btnSafeRetry).setOnClickListener { retryWeb() }
        findViewById<View>(R.id.btnSafeSettings).setOnClickListener { selectTab(Tab.SETTINGS) }
        tabHomehub.setOnClickListener { selectTab(Tab.HOMEHUB) }
        tabWorkspace.setOnClickListener { selectTab(Tab.WORKSPACE) }
        tabGems.setOnClickListener { selectTab(Tab.GEMS) }
        tabBudget.setOnClickListener { selectTab(Tab.BUDGET) }
        tabSettings.setOnClickListener { selectTab(Tab.SETTINGS) }
        btnBudgetRefresh.setOnClickListener {
            try {
                // v5.0.4 — WebView 캐시를 비우고 현재 주소를 다시 불러온다.
                budgetTab?.refreshFromButton()
            } catch (t: Throwable) {
                CrashCatcher.note(this, "가계부 새로 고침 버튼", t)
                toastLong("가계부를 새로고침하지 못했습니다")
            }
        }
        btnBudgetSettings.setOnClickListener { budgetTab?.openSettings() }
        findViewById<View>(R.id.btnGemsRefresh).setOnClickListener {
            try {
                gems.refresh(this, force = true)
            } catch (t: Throwable) {
                CrashCatcher.note(this, "GEMS 새로 고침 버튼", t)
            }
        }
        findViewById<View>(R.id.btnGemsSettings).setOnClickListener { gems.openSettings(this) }
        tvTitle.setOnClickListener {
            when (tab) {
                Tab.HOMEHUB -> loadHomehub()
                Tab.WORKSPACE -> {
                    lastRoomListAt = 0L
                    loadWorkspace()
                }
                Tab.GEMS -> try {
                    gems.refresh(this, force = true)
                } catch (t: Throwable) {
                    CrashCatcher.note(this, "GEMS 제목 눌러 새로 고침", t)
                }
                Tab.BUDGET -> budgetTab?.open(force = true)
                Tab.SETTINGS -> Unit
            }
        }
        tvTitle.setOnLongClickListener {
            selectTab(Tab.SETTINGS)
            true
        }
    }

    // ------------------------------------------------------------- 탭

    /** 셋 중 하나만 보이게 하고, 아래 탭과 헤더 제목을 그 상태에 맞춘다. */
    private fun selectTab(t: Tab) {
        if (!viewsReady) return
        dismissMention()
        tab = t
        try {
            webHost.visibility = if (t == Tab.HOMEHUB) View.VISIBLE else View.GONE
            workspacePanel.visibility = if (t == Tab.WORKSPACE) View.VISIBLE else View.GONE
            gemsPanel.visibility = if (t == Tab.GEMS) View.VISIBLE else View.GONE
            budgetPanel.visibility = if (t == Tab.BUDGET) View.VISIBLE else View.GONE
            settingsPanel.visibility = if (t == Tab.SETTINGS) View.VISIBLE else View.GONE
            styleTab(tabHomehub, t == Tab.HOMEHUB)
            styleTab(tabWorkspace, t == Tab.WORKSPACE)
            styleTab(tabGems, t == Tab.GEMS)
            styleTab(tabBudget, t == Tab.BUDGET)
            styleTab(tabSettings, t == Tab.SETTINGS)
            tvTitle.text = titleFor(t)
            if (t == Tab.GEMS) applyGemsHeader()
            // 카드 AI 오피스 WebView 는 워크스페이스 목록이 보일 때만 깨운다(v5.0.6).
            setCardOfficeActive(t == Tab.WORKSPACE && activeRoomId == null)
        } catch (th: Throwable) {
            CrashCatcher.note(this, "탭 바꾸기", th)
            return
        }
        // 탭이 바뀌면 아래 탭 줄도 다시 정한다 — 워크스페이스에서만 키보드에 비켜 준다(v4.5.0).
        applyTabBar()
        when (t) {
            Tab.HOMEHUB -> {
                if (ensureWeb() != null) loadHomehub()
            }
            Tab.WORKSPACE -> {
                updateWorkspaceUsage()
                applySidebarVisibility()
                renderSidebar()
                if (System.currentTimeMillis() - lastRoomListAt > ROOM_LIST_GAP_MS) loadWorkspace()
            }
            Tab.GEMS -> {
                // GEMS 화면은 읽기·그리기 어느 쪽이 터져도 앱을 죽이지 않는다(v4.7.2).
                try {
                    gems.refresh(this)
                } catch (t: Throwable) {
                    CrashCatcher.note(this, "GEMS 탭 열기", t)
                    toastLong("GEMS 화면을 열지 못했습니다 · 설정 맨 아래 '마지막 크래시'에 기록했습니다")
                }
            }
            Tab.BUDGET -> {
                // 가계부 탭 — 웹 화면을 열고 밀린 결제 알림을 다시 보낸다(v5.0.0).
                try {
                    budgetTab?.open()
                    budgetTab?.onResume()
                } catch (t: Throwable) {
                    CrashCatcher.note(this, "가계부 탭 열기", t)
                    toastLong("가계부 화면을 열지 못했습니다 · 설정 맨 아래 '마지막 크래시'에 기록했습니다")
                }
            }
            Tab.SETTINGS -> {
                loadPrefs()
                refresh()
            }
        }
    }

    private fun onConfigurationChangedGems() {
        try {
            if (::tvGemsHeader.isInitialized) applyGemsHeader()
            gems.render(this)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "GEMS 화면 너비 바뀜", t)
        }
    }

    /**
     * GEMS 탭 머리 — 지금 읽는 경로(오라클 중계/PC 게이트웨이)와 메뉴 이름을 함께 보여 준다.
     *
     * 머리 한 줄 때문에 탭 진입이 막히면 안 되므로 실패하면 기본 제목으로 되돌린다(v4.7.2).
     */
    private fun applyGemsHeader() {
        try {
            // v4.8.5 D안 — 금콩 · GEMS 브랜드 머리. 읽는 경로(오라클 중계/PC 게이트웨이)는 상태줄에 남는다.
            tvGemsHeader.text = "금콩 · GEMS"
        } catch (t: Throwable) {
            CrashCatcher.note(this, "GEMS 머리말", t)
            try {
                tvGemsHeader.text = "금콩 · GEMS"
            } catch (ignored: Throwable) {
                // 머리말조차 못 바꿔도 탭은 계속 연다.
            }
        }
    }

    private fun styleTab(view: TextView, on: Boolean) {
        view.setBackgroundResource(if (on) R.drawable.bg_pill_blue else R.drawable.bg_pill_soft)
        view.setTextColor(ContextCompat.getColor(this, if (on) R.color.primary else R.color.text_dim))
        view.setTypeface(view.typeface, if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
    }

    private fun titleFor(t: Tab): String = when (t) {
        Tab.HOMEHUB -> "금콩 · 홈허브"
        Tab.WORKSPACE -> "금콩 · 워크스페이스"
        Tab.GEMS -> "금콩 · GEMS"
        Tab.BUDGET -> getString(R.string.budget_title)
        Tab.SETTINGS -> "금콩 · 설정"
    }
    /**
     * The last start died before the owner could read anything. Lumi says so in
     * one line and the whole trace waits in settings, so a repeat never has to
     * be described from memory.
     */
    private fun announceLastCrash() {
        try {
            CrashCatcher.markSeen(this)
            val head = CrashCatcher.headline(this)
            Toast.makeText(
                this,
                "지난 실행에서 앱이 튕겼습니다\n$head\n(⚙️ 설정 맨 아래 '마지막 크래시'에 전체 기록)",
                Toast.LENGTH_LONG
            ).show()
            if (CrashCatcher.safeMode(this)) showSafePanel()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "크래시 안내", t)
        }
    }

    /** Nothing could be inflated: still show why, on a screen built by hand. */
    private fun showFallback(t: Throwable) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        val title = TextView(this).apply {
            text = "금콩을 여는 중 문제가 생겼습니다"
            setTextColor(0xFF0F172A.toInt())
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val detail = TextView(this).apply {
            text = t.javaClass.name + ": " + (t.message ?: "") +
                "\n\n설정 맨 아래의 '마지막 크래시'와 같은 내용이 폰에 저장되어 있습니다. " +
                "이 화면을 캡처해 주시면 바로 고칠 수 있습니다."
            setTextColor(0xFF334155.toInt())
            textSize = 12.5f
            setPadding(0, 28, 0, 0)
        }
        val clear = Button(this).apply {
            text = "기록 지우고 다시 열기"
            setOnClickListener {
                CrashCatcher.clear(this@MainActivity)
                recreate()
            }
        }
        box.addView(title)
        box.addView(detail)
        box.addView(clear)
        setContentView(ScrollView(this).apply { addView(box) })
    }

    // ------------------------------------------------------------------ web

    /** 홈허브 탭이 여는 주소. 설정에서 바꿀 수 있고, https만 쓴다. */
    private fun homehubUrl(): String = Prefs.homehubWebUrl(this)

    /**
     * Builds the home hub WebView — the only place one is ever created for this
     * screen, so the two ways it can go wrong (no WebView on the device, and a
     * start that already died here twice) end in the safe panel instead of a
     * closed app.
     */
    private fun ensureWeb(): WebView? {
        web?.let { return it }
        if (!Prefs.officeWeb(this) || CrashCatcher.safeMode(this)) {
            showSafePanel()
            return null
        }
        val made = try {
            WebView(this)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "WebView 만들기", t)
            webFailure = t.javaClass.simpleName + ": " + (t.message ?: "")
            showSafePanel()
            return null
        }
        return try {
            configureWeb(made)
            webHost.addView(
                made,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            web = made
            safePanel.visibility = View.GONE
            made
        } catch (t: Throwable) {
            CrashCatcher.note(this, "WebView 설정", t)
            webFailure = t.javaClass.simpleName + ": " + (t.message ?: "")
            try {
                (made.parent as? ViewGroup)?.removeView(made)
                made.destroy()
            } catch (ignored: Throwable) {
                // already gone
            }
            showSafePanel()
            null
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWeb(w: WebView) {
        val s = w.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.databaseEnabled = true
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        s.builtInZoomControls = false
        s.displayZoomControls = false
        s.mediaPlaybackRequiresUserGesture = false
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        // 홈허브는 집 안 웹 화면이다. 이 WebView는 로그인 쿠키를 들고 있으므로
        // 로컬 파일은 열지 않고, 새 창도 만들지 않는다.
        s.allowFileAccess = false
        // 다만 **콘텐츠(content://)는 연다** (v4.4.6). 주인이 「사진 올리기」에서
        // 시스템 파일 창으로 고른 사진은 content:// 주소로 웹에 건네지는데,
        // 이 값이 꺼져 있으면 페이지가 그 파일을 읽지 못해 업로드가 실패한다.
        // 이 앱은 저장소 권한(READ_MEDIA_*/READ_EXTERNAL_STORAGE)을 갖지 않으므로
        // 열리는 것은 방금 주인이 고른 파일(임시 허용)뿐이다.
        s.allowContentAccess = true
        s.javaScriptCanOpenWindowsAutomatically = false
        s.setSupportMultipleWindows(false)
        try {
            s.userAgentString = s.userAgentString + " " + LinkongVersion.UA
        } catch (t: Throwable) {
            CrashCatcher.note(this, "User-Agent", t)
        }
        try {
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "쿠키 설정", t)
        }

        w.setBackgroundColor(0xFFFFFFFF.toInt())
        w.isVerticalScrollBarEnabled = true
        // 음성 다리 (v4.5.0): 페이지는 `window.LinkongVoice`로 폰의 TTS·한 번 듣기를
        // 쓰고, 마이크를 쓸 때는 `micStart()/micStop()`으로 호출어 대기에 알린다.
        // 다리는 같은 사이트의 페이지만 쓸 수 있다([HomehubVoice.trusted]).
        try {
            w.addJavascriptInterface(voiceBridge, HomehubVoice.NAME)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "음성 다리 연결", t)
        }
        w.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                // 다른 화면으로 넘어갔다 — 그 페이지가 잡고 있던 마이크는 끝났다(v4.5.0).
                MicYield.release(MicYield.OWNER_HOMEHUB)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                val u = request.url.toString()
                // javascript:·file://·data: 등은 이 화면에서도, 바깥 앱으로도 열지 않는다.
                if (HomehubWeb.blockedScheme(u)) {
                    toastLong("이 주소는 홈허브 화면에서 열지 않습니다")
                    return true
                }
                // 홈허브와 같은 호스트(와 그 하위 도메인)만 WebView 안에 머물러
                // 쿠키를 들고 다니게 한다.
                if (HomehubWeb.sameSite(u, Prefs.homehubWebUrl(this@MainActivity))) return false
                if (!HomehubWeb.safeToOpen(u)) return true
                // 다른 https 사이트는 외부 브라우저로 — 이 WebView의 세션은 가지 않는다.
                return try {
                    startActivity(Intent(Intent.ACTION_VIEW, request.url))
                    true
                } catch (e: Throwable) {
                    false
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: android.webkit.WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true && viewsReady) {
                    tvTitle.text = "금콩 · 홈허브 연결 안 됨"
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (viewsReady) tvTitle.text = titleFor(Tab.HOMEHUB)
                // 페이지가 다리를 알아보게 이름표를 남긴다(v4.5.0). 실패해도 그만이다.
                try {
                    view?.evaluateJavascript(HomehubVoice.announceScript(), null)
                } catch (t: Throwable) {
                    CrashCatcher.note(this@MainActivity, "음성 다리 알림", t)
                }
            }

            /**
             * 홈허브의 Caddy `basic_auth`가 돌려준 `401`을 받는 자리 (v4.4.4).
             *
             * v4.4.3에는 이 함수가 없어서 401이 그대로 지나갔고 화면은 데모 모드로
             * 떨어졌다. 지금은:
             *
             * 1. **첫 시도**(`useHttpAuthUsernamePassword()` == true)이고 저장된
             *    자격증명이 있으면 묻지 않고 바로 로그인한다.
             * 2. 없거나, 이미 한 번 실패해 다시 물은 경우에는 아이디·비밀번호 창을
             *    띄운다. 확인하면 이 폰에 저장하고 로그인, 취소하면 `cancel()`.
             * 3. 같은 요청이 몇 번씩 돌아오면(비밀번호가 틀린 경우) 창을
             *    [HomehubAuth.PROMPT_LIMIT]번까지만 띄우고 그 뒤엔 `cancel()`로 끊는다.
             *
             * 홈허브가 아닌 host에는 아무것도 넣지 않는다 — 그 창에 주인 모르는
             * 비밀번호를 대신 적을 수는 없다.
             */
            override fun onReceivedHttpAuthRequest(
                view: WebView?,
                handler: HttpAuthHandler?,
                host: String?,
                realm: String?
            ) {
                if (handler == null) return
                val h = host?.trim().orEmpty()
                val base = Prefs.homehubWebUrl(this@MainActivity)
                if (!HomehubAuth.trustedHost(h, base) || isFinishing || isDestroyed) {
                    cancelAuth(handler)
                    return
                }
                val key = HomehubAuth.key(h, realm ?: "")
                val saved = Prefs.homehubAuth(this@MainActivity, h, realm ?: "")
                val first = try {
                    handler.useHttpAuthUsernamePassword()
                } catch (t: Throwable) {
                    CrashCatcher.note(this@MainActivity, "홈허브 로그인 시도", t)
                    false
                }
                if (saved != null && HomehubAuth.canAutoLogin(first, saved.first, saved.second)) {
                    try {
                        handler.proceed(saved.first, saved.second)
                        return
                    } catch (t: Throwable) {
                        CrashCatcher.note(this@MainActivity, "홈허브 자동 로그인", t)
                        cancelAuth(handler)
                        return
                    }
                }
                if (!authPrompts.allow(key)) {
                    cancelAuth(handler)
                    toastLong("홈허브 로그인에 실패했습니다 · 설정의 「홈허브 로그인 초기화」 뒤 다시 시도해 주세요")
                    return
                }
                authPrompts.note(key)
                askHomehubLogin(h, realm ?: "", saved?.first.orEmpty(), handler)
            }
        }
        /**
         * 웹의 **마이크 요청**을 받는 자리 (v4.4.4). 없으면 화면은
         * `"마이크 권한이 필요해요"`로 막힌다.
         *
         * 신뢰된 홈허브 origin의 오디오 캡처만 내준다(카메라·화면 공유는 거절).
         * 앱에 `RECORD_AUDIO`가 이미 허용돼 있으면 곧바로 `grant`, 아니면 한 번
         * 물어보고 결과에 따라 [webMicPermission]이 `grant`/`deny`를 부른다.
         */
        w.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                val origin = try {
                    request.origin?.toString().orEmpty()
                } catch (t: Throwable) {
                    ""
                }
                val base = Prefs.homehubWebUrl(this@MainActivity)
                val audio = try {
                    HomehubAuth.audioOnly(request.resources)
                } catch (t: Throwable) {
                    emptyArray()
                }
                if (audio.isEmpty() || !HomehubAuth.trustedOrigin(origin, base)) {
                    denyWebPermission(request)
                    return
                }
                val granted = ContextCompat.checkSelfPermission(
                    this@MainActivity,
                    android.Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    try {
                        request.grant(audio)
                        // 웹이 마이크를 잡았다 — 호출어 대기가 비켜 준다(v4.5.0).
                        MicYield.acquire(MicYield.OWNER_HOMEHUB)
                    } catch (t: Throwable) {
                        CrashCatcher.note(this@MainActivity, "홈허브 마이크 허용", t)
                    }
                    return
                }
                // 권한 창이 떠 있는 동안 다른 요청이 오면 먼저 것을 닫아 둔다.
                pendingWebAudio?.let { denyWebPermission(it) }
                pendingWebAudio = request
                try {
                    webMicPermission.launch(android.Manifest.permission.RECORD_AUDIO)
                } catch (t: Throwable) {
                    pendingWebAudio = null
                    denyWebPermission(request)
                    CrashCatcher.note(this@MainActivity, "홈허브 마이크 권한 요청", t)
                }
            }

            /** 페이지가 이동해 요청이 사라졌으면 잡아 둔 것도 버린다(누수 방지). */
            override fun onPermissionRequestCanceled(request: PermissionRequest?) {
                if (request != null && pendingWebAudio === request) pendingWebAudio = null
                // 취소된 요청이 마이크를 쥐고 있던 것이면 호출어가 다시 들어도 된다(v4.5.0).
                MicYield.release(MicYield.OWNER_HOMEHUB)
            }

            /**
             * 웹의 **파일 고르기**를 받는 자리 (v4.4.6).
             *
             * v4.4.5까지 이 함수가 없어서, 홈허브의 「사진 올리기」(사진 액자)와
             * 타임트리 일정(`.ics`) 가져오기가 폰에서는 **눌러도 아무 일도 일어나지
             * 않았다** — 안드로이드 WebView는 이 자리가 없으면 파일 창을 열지 않는다.
             *
             * 1. 신뢰된 홈허브 페이지일 때만 연다([HomehubFiles.trustedPage]) —
             *    이 WebView는 로그인 세션을 들고 있다.
             * 2. `accept`를 MIME으로 옮겨([HomehubFiles.mimeTypes]) 시스템 파일
             *    창을 띄운다. `multiple`이면 여러 장을 받는다.
             * 3. 고른 파일은 `content://` 주소 그대로 웹에 돌려준다(웹은 바로 읽어
             *    줄이고 올린다). 취소·실패는 반드시 `null`로 답한다 — 답하지 않은
             *    요청은 웹의 파일 칸을 멈춰 세운다.
             */
            override fun onShowFileChooser(
                view: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: WebChromeClient.FileChooserParams?
            ): Boolean {
                if (filePathCallback == null) return false
                // 앞선 요청이 남아 있으면 먼저 닫는다(웹이 그대로 멈추지 않게).
                closePendingFileChooser()
                val base = Prefs.homehubWebUrl(this@MainActivity)
                val page = try {
                    view?.url ?: view?.originalUrl
                } catch (t: Throwable) {
                    null
                }
                if (isFinishing || isDestroyed || !HomehubFiles.trustedPage(page, base)) {
                    try {
                        filePathCallback.onReceiveValue(null)
                    } catch (t: Throwable) {
                        // already answered
                    }
                    return true
                }
                val types = try {
                    HomehubFiles.mimeTypes(fileChooserParams?.acceptTypes)
                } catch (t: Throwable) {
                    emptyList()
                }
                val multiple = try {
                    HomehubFiles.multiple(fileChooserParams?.mode ?: 0)
                } catch (t: Throwable) {
                    false
                }
                pendingFileChooser = filePathCallback
                if (!launchFilePicker(types, multiple)) {
                    pendingFileChooser = null
                    try {
                        filePathCallback.onReceiveValue(null)
                    } catch (t: Throwable) {
                        // already answered
                    }
                    toastLong("이 폰에서 파일 고르기 창을 열지 못했습니다")
                }
                return true
            }
        }
        w.setDownloadListener { url, _, _, _, _ ->
            // 다운로드도 https만 바깥으로 넘긴다.
            if (!HomehubWeb.safeToOpen(url)) {
                Toast.makeText(this, "이 파일은 열지 않습니다", Toast.LENGTH_SHORT).show()
                return@setDownloadListener
            }
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (e: Throwable) {
                Toast.makeText(this, "이 파일을 열 수 없습니다", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // --------------------------------------------------- 웹 음성 다리 (v4.5.0)

    /**
     * 홈허브·NORR 웹 페이지가 부르는 음성 다리 — `window.LinkongVoice` (v4.5.0).
     *
     * 웹에서는 지금까지 마이크 권한만 받아 쓸 수 있었다. 이 다리는 반대 방향을
     * 연다: 폰의 TTS로 말하기(`speak`/`stop`), 위젯 🎤와 같은 한 번 듣기(`listen`),
     * 그리고 마이크를 잡고 있다는 신호(`micStart`/`micStop`) — 그 신호로 호출어
     * 대기가 비켜 준다([MicYield]).
     *
     * 지키는 선:
     * - **같은 사이트의 페이지만** ([HomehubVoice.trusted]) — 이 WebView는 로그인
     *   쿠키를 들고 있고, 다른 사이트는 여기 머물지 않는다.
     * - 웹이 보낸 글은 다듬어 300자까지만 말한다([HomehubVoice.speech]). 페이지 하나가
     *   폰에게 끝없는 말을 시키지 못하게.
     * - `@JavascriptInterface`는 **UI 스레드가 아닌 곳**에서 불린다. 화면·WebView를
     *   건드리는 일은 모두 `runOnUiThread`로 넘긴다.
     */
    inner class VoiceBridge {

        /** 이 페이지가 다리를 써도 되는가 — 홈허브와 같은 사이트(또는 그 하위 도메인)만. */
        private fun trusted(): Boolean = try {
            val url = web?.url ?: web?.originalUrl
            HomehubVoice.trusted(url, Prefs.homehubWebUrl(this@MainActivity))
        } catch (t: Throwable) {
            false
        }

        /** 다리가 있는지 — 페이지가 먼저 확인하고 없으면 예전처럼 동작하게. */
        @JavascriptInterface
        fun available(): Boolean = true

        @JavascriptInterface
        fun version(): String = HomehubVoice.VERSION

        /** 폰의 TTS로 말한다. 빈 말·너무 긴 말은 다듬어지고 잘린다. */
        @JavascriptInterface
        fun speak(text: String?) {
            val line = HomehubVoice.speech(text)
            if (line.isEmpty()) return
            runOnUiThread {
                if (trusted()) speakWeb(line)
            }
        }

        /** 하던 말을 멈춘다. */
        @JavascriptInterface
        fun stop() {
            runOnUiThread { stopWebSpeech() }
        }

        /** 위젯 🎤와 같은 한 번 듣기 — 대기 토글과 상관없이 이번 한 번만. */
        @JavascriptInterface
        fun listen() {
            runOnUiThread {
                if (!trusted()) return@runOnUiThread
                if (!VoiceInput.permitted(this@MainActivity)) {
                    toastLong("마이크 권한이 없습니다 · 설정의 🎤로 허용해 주세요")
                    return@runOnUiThread
                }
                if (!WakeWordService.command(this@MainActivity)) {
                    toastLong("음성 인식을 열지 못했습니다")
                }
            }
        }

        /** "내가 마이크를 쓴다" — 호출어 대기가 인식기를 닫고 비켜 준다. */
        @JavascriptInterface
        fun micStart() {
            runOnUiThread {
                if (trusted()) MicYield.acquire(MicYield.OWNER_HOMEHUB)
            }
        }

        /** "이제 마이크를 놓는다" — 호출어 대기가 다시 듣는다. */
        @JavascriptInterface
        fun micStop() {
            // 놓는 신호는 페이지를 가리지 않고 받아들인다 — 덜 잡고 있는 편이 안전하다.
            MicYield.release(MicYield.OWNER_HOMEHUB)
        }
    }

    /** 웹이 시킨 한 줄을 말한다 — TTS는 처음 필요할 때 만들고 화면이 끝나면 정리한다. */
    private fun speakWeb(line: String) {
        when (webTtsState) {
            2 -> utterWeb(line)
            3 -> Unit // 이 기기에서는 TTS를 못 쓴다 — 조용히 넘어간다
            else -> {
                pendingWebSpeech = line
                if (webTtsState == 0) startWebTts()
            }
        }
    }

    /**
     * 웹이 시킨 글을 말한다 (v4.7.4).
     *
     * [KoreanSpeech] 가 별표·이모지·URL 을 지우고 문장 단위로 나눠, 기기 기본
     * 한국어 음성으로 차례로 읽는다 — 유료 API 없이, 쉼이 있는 자연스러운 응답.
     */
    private fun utterWeb(line: String) {
        pendingWebSpeech = null
        val t = webTts
        if (t == null) return
        try {
            KoreanTts.speak(t, line, WEB_UTTERANCE)
        } catch (e: Throwable) {
            CrashCatcher.note(this, "웹 음성 응답", e)
        }
    }

    private fun startWebTts() {
        webTtsState = 1
        try {
            webTts = TextToSpeech(this) { status ->
                if (isFinishing || isDestroyed) {
                    releaseWebTts()
                    return@TextToSpeech
                }
                if (status != TextToSpeech.SUCCESS) {
                    webTtsState = 3
                    pendingWebSpeech = null
                    return@TextToSpeech
                }
                val t = webTts
                // 기기 기본 한국어 음성(오프라인 우선)으로 — 유료 API 없이(v4.7.4).
                val ready = try {
                    t != null && KoreanTts.configure(t)
                } catch (e: Throwable) {
                    false
                }
                if (t == null || !ready) {
                    webTtsState = 3
                    pendingWebSpeech = null
                    return@TextToSpeech
                }
                webTtsState = 2
                pendingWebSpeech?.let { utterWeb(it) }
            }
        } catch (t: Throwable) {
            webTtsState = 3
            pendingWebSpeech = null
            CrashCatcher.note(this, "웹 음성 응답 준비", t)
        }
    }

    private fun stopWebSpeech() {
        pendingWebSpeech = null
        try {
            webTts?.stop()
        } catch (t: Throwable) {
            // already stopped
        }
    }

    private fun releaseWebTts() {
        pendingWebSpeech = null
        webTtsState = 0
        val t = webTts
        webTts = null
        if (t == null) return
        try {
            t.stop()
        } catch (ignored: Throwable) {
            // already stopped
        }
        try {
            t.shutdown()
        } catch (ignored: Throwable) {
            // already released
        }
    }

    /**
     * 시스템 파일 창을 띄운다 (v4.4.6). 열렸으면 true.
     *
     * `ACTION_OPEN_DOCUMENT`를 먼저 쓰고(문서·사진·다운로드를 한 창에서), 이 폰에
     * 그것을 받는 앱이 없으면 예전 방식(`ACTION_GET_CONTENT`)으로 한 번 더 시도한다.
     * 둘 다 없으면 false — 부르는 쪽이 웹에 `null`로 답하고 한 줄 안내를 띄운다.
     */
    private fun launchFilePicker(types: List<String>, multiple: Boolean): Boolean {
        for (action in listOf(Intent.ACTION_OPEN_DOCUMENT, Intent.ACTION_GET_CONTENT)) {
            val intent = try {
                Intent(action).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = HomehubFiles.intentType(types)
                    if (HomehubFiles.needsExtraTypes(types)) {
                        putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray())
                    }
                    if (multiple) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            } catch (t: Throwable) {
                CrashCatcher.note(this, "파일 고르기 창 만들기", t)
                continue
            }
            try {
                homehubFileChooser.launch(intent)
                return true
            } catch (t: Throwable) {
                // 이 폰에 그 창을 받는 앱이 없다 — 다음 방식으로.
                CrashCatcher.note(this, "파일 고르기 창 열기($action)", t)
            }
        }
        return false
    }

    /**
     * 파일 창의 결과 → 웹에 돌려줄 주소들. 고른 것이 없으면 `null`.
     *
     * 여러 장은 `ClipData`로 오고, 한 장은 `data`. 둘 다 없으면 취소다.
     */
    private fun chosenFiles(data: Intent?): Array<Uri>? {
        if (data == null) return null
        val clip = try {
            data.clipData
        } catch (t: Throwable) {
            null
        }
        if (clip != null && clip.itemCount > 0) {
            val out = ArrayList<Uri>(clip.itemCount)
            for (i in 0 until clip.itemCount) {
                try {
                    clip.getItemAt(i)?.uri?.let { out.add(it) }
                } catch (t: Throwable) {
                    // 이 항목만 건너뛴다.
                }
            }
            if (out.isNotEmpty()) return out.toTypedArray()
        }
        val one = try {
            data.data
        } catch (t: Throwable) {
            null
        }
        return if (one != null) arrayOf(one) else null
    }

    /** 웹 권한 요청을 안전하게 거절한다(이미 답한 요청이면 예외가 나므로 삼킨다). */
    private fun denyWebPermission(request: PermissionRequest) {
        try {
            request.deny()
        } catch (t: Throwable) {
            // 이미 답했거나 페이지가 떠났다.
        }
    }

    /** Basic 인증 요청을 닫는다 — 답하지 않은 요청을 남기면 웹이 그대로 멈춘다. */
    private fun cancelAuth(handler: HttpAuthHandler) {
        try {
            handler.cancel()
        } catch (t: Throwable) {
            // 이미 답했다.
        }
    }

    /**
     * 홈허브 로그인 창 (v4.4.4).
     *
     * 아이디는 저장된 값(없으면 [HomehubAuth.HINT_USER])을 미리 채우고 비밀번호는
     * 늘 비어 있다 — 화면에 되돌려 그리지 않는다. 확인하면 그 host+realm에 저장해
     * 다음부터는 묻지 않고, 취소하면 `cancel()`로 401을 끝낸다. 창을 어떻게 닫든
     * (뒤로가기·화면 종료) 답은 꼭 한 번 보낸다.
     */
    private fun askHomehubLogin(
        host: String,
        realm: String,
        prefillUser: String,
        handler: HttpAuthHandler
    ) {
        try {
            authDialog?.dismiss()
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(8), dp(20), 0)
            }
            val etUser = EditText(this).apply {
                setText(prefillUser.ifBlank { HomehubAuth.HINT_USER })
                hint = "아이디 (홈허브 사용자)"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                textSize = 14f
            }
            val etPass = EditText(this).apply {
                hint = "비밀번호 (이 폰에만 저장됩니다)"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                textSize = 14f
            }
            box.addView(etUser)
            box.addView(etPass)
            var answered = false
            val dialog = AlertDialog.Builder(this)
                .setTitle("홈허브 로그인")
                .setMessage(
                    host + "가 아이디와 비밀번호를 묻습니다." +
                        " 한 번 넣으면 이 폰에만 저장되어 다음부터는 바로 들어갑니다."
                )
                .setView(box)
                .setPositiveButton("로그인", null)
                .setNegativeButton("취소", null)
                .create()
            dialog.setOnShowListener {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val user = etUser.text?.toString()?.trim().orEmpty()
                    val pass = etPass.text?.toString().orEmpty()
                    if (user.isEmpty() || pass.isEmpty()) {
                        toastLong("아이디와 비밀번호를 모두 넣어 주세요")
                        return@setOnClickListener
                    }
                    answered = true
                    Prefs.setHomehubAuth(this, host, realm, user, pass)
                    authPrompts.forget(HomehubAuth.key(host, realm))
                    try {
                        handler.proceed(user, pass)
                    } catch (t: Throwable) {
                        CrashCatcher.note(this, "홈허브 로그인", t)
                        cancelAuth(handler)
                    }
                    dialog.dismiss()
                }
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                    answered = true
                    cancelAuth(handler)
                    dialog.dismiss()
                }
            }
            dialog.setOnDismissListener {
                if (!answered) cancelAuth(handler)
                if (authDialog === dialog) {
                    authDialog = null
                    authHandler = null
                }
            }
            authDialog = dialog
            authHandler = handler
            dialog.show()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "홈허브 로그인 창", t)
            cancelAuth(handler)
            toastLong("로그인 창을 열지 못했습니다")
        }
    }

    private fun showSafePanel() {
        if (!viewsReady) return
        try {
            safePanel.visibility = View.VISIBLE
            val why = when {
                CrashCatcher.safeMode(this) ->
                    "이전 실행에서 앱이 두 번 연속 켜지자마자 종료되어, 이번에는 웹 화면(홈허브)과 " +
                        "루미 3D를 빼고 열었습니다. 아래는 그때 남은 원인입니다."
                webFailure.isNotEmpty() -> "웹 화면을 만들지 못했습니다: $webFailure"
                !Prefs.officeWeb(this) -> "웹 화면이 꺼져 있습니다(설정에서 다시 켤 수 있습니다)."
                else -> "웹 화면이 꺼져 있습니다."
            }
            tvSafe.text = why + "\n\n" + CrashCatcher.headline(this)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "안전 모드 화면", t)
        }
    }

    /** 안전 모드의 '웹 화면 다시 켜기': the reason is cleared and the office is tried once more. */
    private fun retryWeb() {
        CrashCatcher.setSafeMode(this, false)
        Prefs.setOfficeWeb(this, true)
        webFailure = ""
        loadedUrl = ""
        try {
            safePanel.visibility = View.GONE
        } catch (ignored: Throwable) {
            // nothing to restore
        }
        val w = ensureWeb()
        if (w != null) {
            loadHomehub()
            Toast.makeText(this, "웹 화면을 다시 켰습니다", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "이번에도 웹 화면을 만들지 못했습니다", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * 웹 화면 끄기/켜기 — the one-press way for the owner (and for us) to see
     * whether the office WebView is what closes the app. Everything else —
     * 접근성, 루미, 설정, AI — keeps working with it off.
     */
    private fun toggleOfficeWeb() {
        val now = !Prefs.officeWeb(this)
        Prefs.setOfficeWeb(this, now)
        if (!now) {
            val w = web
            web = null
            loadedUrl = ""
            // 웹 화면과 함께 사라지는 요청들: 잡아 둔 마이크·로그인 요청을 닫는다.
            pendingWebAudio?.let { denyWebPermission(it) }
            pendingWebAudio = null
            // 웹이 잡고 있던 마이크도 이 화면과 함께 놓는다(v4.5.0).
            MicYield.release(MicYield.OWNER_HOMEHUB)
            stopWebSpeech()
            // 웹 화면이 사라지면 그 웹이 부탁한 파일 창도 답을 받지 못한다.
            closePendingFileChooser()
            try {
                authDialog?.dismiss()
            } catch (ignored: Throwable) {
                // already gone
            }
            authDialog = null
            authHandler?.let { cancelAuth(it) }
            authHandler = null
            if (w != null) {
                try {
                    webHost.removeView(w)
                    w.stopLoading()
                    w.loadUrl("about:blank")
                    w.destroy()
                } catch (t: Throwable) {
                    CrashCatcher.note(this, "웹 화면 정리", t)
                }
            }
            showSafePanel()
            Toast.makeText(this, "웹 화면을 껐습니다 · 이 상태로도 설정은 다 됩니다", Toast.LENGTH_LONG).show()
        } else {
            CrashCatcher.setSafeMode(this, false)
            webFailure = ""
            try {
                safePanel.visibility = View.GONE
            } catch (ignored: Throwable) {
                // nothing to restore
            }
            if (ensureWeb() != null) {
                loadHomehub()
                Toast.makeText(this, "웹 화면을 켰습니다", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "이번에도 웹 화면을 만들지 못했습니다", Toast.LENGTH_LONG).show()
            }
        }
        refresh()
    }

    /** 홈허브 웹 화면을 지금 저장된 주소로 연다. https가 아니면 열지 않는다. */
    private fun loadHomehub() {
        val w = web ?: return
        val url = homehubUrl()
        if (!url.startsWith("https://")) {
            toastLong("홈허브 주소는 https:// 로 시작해야 합니다 · 설정 4번")
            return
        }
        if (url == loadedUrl && w.url != null && w.url != "about:blank") return
        loadedUrl = url
        try {
            w.loadUrl(url)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "홈허브 주소 열기", t)
            tvTitle.text = "금콩 · 홈허브 연결 안 됨"
        }
    }

    // ------------------------------------------------------------- settings

    private fun setupSettings() {
        ensureCustomOption()
        modelAdapter = simpleAdapter(models)
        spModel.adapter = modelAdapter
        spModel.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: android.widget.AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                val custom = models.getOrNull(position) == CUSTOM_MODEL
                etModelCustom.visibility = if (custom) View.VISIBLE else View.GONE
                if (custom && etModelCustom.text.isNullOrBlank()) {
                    etModelCustom.setText(Prefs.model(this@MainActivity))
                }
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }

        loadPrefs()

        findViewById<Button>(R.id.btnSave).setOnClickListener {
            val chosen = selectedModel()
            if (chosen.isEmpty()) {
                Toast.makeText(this, "모델명을 입력해 주세요", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            Prefs.setApiKey(this, etApiKey.text?.toString().orEmpty())
            Prefs.setModel(this, chosen)
            Toast.makeText(this, "저장했습니다 · 모델 $chosen", Toast.LENGTH_SHORT).show()
            loadPrefs()
            refresh()
        }

        btnModels.setOnClickListener { fetchModels() }
        findViewById<Button>(R.id.btnOfficeSave).setOnClickListener { saveOffice() }
        btnOfficeTest.setOnClickListener { testOffice() }
        btnOfficeRooms.setOnClickListener { pickRoom() }
        btnOfficeWeb.setOnClickListener { toggleOfficeWeb() }

        btnHomehubSave.setOnClickListener { saveHomehub() }
        btnHomehubTest.setOnClickListener { testHomehub() }
        btnHomehubAuthReset.setOnClickListener {
            val cleared = Prefs.clearHomehubAuth(this)
            authPrompts.clear()
            toastLong(
                if (cleared > 0) "홈허브에 저장된 로그인 정보를 지웠습니다 · 화면을 새로 고치면 다시 물어봅니다"
                else "저장된 홈허브 로그인 정보가 없습니다"
            )
        }

        /**
         * 홈허브 릴레이 스위치.
         *
         * 켜 두고 주소·키가 비어 아무것도 안 하는 상태가 가장 나쁘다 — 그러면
         * 홈허브에 명령이 쌓여도 이 폰은 영영 가져가지 않는다. 그래서 설정이
         * 덜 된 채로 켜려 하면 스위치를 도로 내리고 무엇을 먼저 넣어야 하는지 말한다.
         */
        swHomehubRelay.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            if (checked && !homehubReady()) {
                val wasBinding = binding
                binding = true
                try {
                    swHomehubRelay.isChecked = false
                } finally {
                    binding = wasBinding
                }
                Toast.makeText(
                    this,
                    "홈허브 주소와 릴레이 키를 먼저 넣고 「릴레이 저장」을 눌러 주세요",
                    Toast.LENGTH_LONG
                ).show()
                refresh()
                return@setOnCheckedChangeListener
            }
            Prefs.setHomehubRelayOn(this, checked)
            Toast.makeText(
                this,
                if (checked) "홈허브 릴레이를 켰습니다 · 3~5초마다 명령을 확인합니다"
                else "홈허브 릴레이를 껐습니다",
                Toast.LENGTH_SHORT
            ).show()
            refresh()
        }

        // 원격 폰유즈 (v5.0.14) — 토큰이 없거나 다른 열쇠와 겹치면 스위치를 되돌린다.
        btnPhoneUseSave.setOnClickListener { savePhoneUse() }
        // 금콩 내장 쿠팡 빈 리뷰 채우기 (v5.1.0) — 앱 안에서 바로 도는 보조 레시피.
        btnCoupangRecipeStart.setOnClickListener {
            if (PhoneLinkAccessibilityService.instance == null) {
                Toast.makeText(this, "접근성 서비스를 먼저 켜 주세요", Toast.LENGTH_SHORT).show()
            } else {
                CoupangReviewRecipe.start(this)
            }
            refresh()
        }
        btnCoupangRecipeStop.setOnClickListener {
            CoupangReviewRecipe.stop()
            refresh()
        }
        swPhoneUse.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            if (checked && !phoneUseReady()) {
                val wasBinding = binding
                binding = true
                try {
                    swPhoneUse.isChecked = false
                } finally {
                    binding = wasBinding
                }
                Toast.makeText(
                    this,
                    "폰유즈 토큰을 먼저 넣고 「폰유즈 저장」을 눌러 주세요",
                    Toast.LENGTH_LONG
                ).show()
                refresh()
                return@setOnCheckedChangeListener
            }
            Prefs.setPhoneUseOn(this, checked)
            Toast.makeText(
                this,
                if (checked) "원격 폰유즈를 켰습니다 · 4초마다 지시를 확인합니다"
                else "원격 폰유즈를 껐습니다",
                Toast.LENGTH_SHORT
            ).show()
            refresh()
        }

        btnBubble.setOnClickListener {
            val ov = PhoneLinkAccessibilityService.instance?.overlayController()
            if (ov == null) {
                Toast.makeText(this, "접근성 서비스를 먼저 켜 주세요", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (Prefs.bubbleOn(this)) ov.showBubble(false) else ov.showBubble(true)
            refresh()
        }

        btnMic.setOnClickListener {
            if (VoiceInput.permitted(this)) {
                Toast.makeText(
                    this,
                    if (VoiceInput.available(this)) "🎤 이미 허용됨 · 채팅의 🎤를 누르면 말할 수 있어요"
                    else "이 기기에는 음성 인식 서비스가 없습니다",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
            }
        }

        swPetWalk.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            Prefs.setPetWalk(this, checked)
            // 산책을 다시 켜는 것은 "주인이 놓아둔 자리에 계속 두지 말고 돌아다녀라"는 뜻이다.
            if (checked) Prefs.setPetPinned(this, false)
            Toast.makeText(
                this,
                if (checked) "루미가 빈 곳으로 천천히 산책합니다" else "루미가 한자리에 머뭅니다",
                Toast.LENGTH_SHORT
            ).show()
        }

        swWake.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            setWakeOn(checked)
        }

        swPetWeb.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            Prefs.setPetWeb(this, checked)
            // Turning it back on is also the owner saying "try the 3D again",
            // so the earlier failed attempt is forgotten.
            if (checked) Prefs.clearPetWebMarks(this)
            val ov = PhoneLinkAccessibilityService.instance?.overlayController()
            if (ov != null) {
                ov.showBubble(false)
                ov.showBubble(true)
            }
            Toast.makeText(
                this,
                if (checked) "루미 3D를 켰습니다 · 잠시 뒤 다시 나타납니다"
                else "루미를 그림 펫으로 바꿨습니다 (가볍고 안전)",
                Toast.LENGTH_SHORT
            ).show()
        }

        findViewById<Button>(R.id.btnAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnOverlay).setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        }

        findViewById<Button>(R.id.btnUsageReset).setOnClickListener {
            Prefs.resetUsage(this)
            refresh()
            Toast.makeText(this, "사용량 기록을 0으로 초기화했습니다", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnCrashCopy).setOnClickListener { copyCrash() }

        findViewById<Button>(R.id.btnCrashClear).setOnClickListener {
            CrashCatcher.clear(this)
            CrashCatcher.setSafeMode(this, false)
            refresh()
            Toast.makeText(this, "크래시 기록을 지웠습니다", Toast.LENGTH_SHORT).show()
        }
    }

    private fun copyCrash() {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("금콩 크래시", CrashCatcher.text(this)))
            Toast.makeText(this, "크래시 내용을 복사했습니다 · 채팅에 붙여넣어 주세요", Toast.LENGTH_LONG).show()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "크래시 복사", t)
            Toast.makeText(this, "복사하지 못했습니다 · 화면을 캡처해 주세요", Toast.LENGTH_LONG).show()
        }
    }

    private fun simpleAdapter(items: List<String>): ArrayAdapter<String> {
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, items)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        return adapter
    }

    private fun ensureCustomOption() {
        models.remove(CUSTOM_MODEL)
        models.add(CUSTOM_MODEL)
    }

    private fun selectedModel(): String {
        val picked = models.getOrNull(spModel.selectedItemPosition).orEmpty()
        return if (picked == CUSTOM_MODEL) {
            etModelCustom.text?.toString()?.trim().orEmpty().removePrefix("models/")
        } else {
            picked
        }
    }

    private fun loadPrefs() {
        binding = true
        try {
            etApiKey.setText(Prefs.apiKey(this))
            val saved = Prefs.model(this)
            val idx = models.indexOf(saved)
            if (idx >= 0 && saved != CUSTOM_MODEL) {
                spModel.setSelection(idx)
                etModelCustom.visibility = View.GONE
            } else {
                val customIdx = models.indexOf(CUSTOM_MODEL)
                spModel.setSelection(if (customIdx >= 0) customIdx else 0)
                etModelCustom.setText(saved)
                etModelCustom.visibility = View.VISIBLE
            }
            // 꾹 눌러 놓아 둔 자리에 있으면 산책을 켜 두었어도 스위치는 꺼진다 —
            // 한 번 탭으로 산책이 돌아오게 한다([MainSwitches.petWalk]).
            swPetWalk.isChecked = MainSwitches.petWalk(Prefs.petWalk(this), Prefs.petPinned(this))
            swPetWeb.isChecked = Prefs.petWeb(this)
            swWake.isChecked = Prefs.wakeOn(this)

            etOfficeLink.setText(Prefs.officeLink(this))
            etOfficeRoom.setText(Prefs.officeRoom(this))
            // The saved key never goes back onto the screen: the field stays empty
            // and says a key is already on this phone, until the owner pastes one.
            val savedKey = Prefs.officeKey(this)
            etOfficeKey.hint = if (savedKey.isEmpty()) {
                "방 주인 열쇠 48자(hex) · amk_… · 초대링크(#k=…)"
            } else {
                "저장됨 (${OfficeKey.tail(savedKey)}) · 바꿀 때만 새로 붙여넣기"
            }

            // 홈허브 — 탭 주소는 좌표라 그대로 보여 주고, 릴레이 키는 방 열쇠와
            // 같이 화면에 되돌려 그리지 않는다.
            etHomehubWeb.setText(Prefs.homehubWebUrl(this))
            etHomehubUrl.setText(Prefs.homehubUrl(this))
            val hubKey = Prefs.homehubRelayKey(this)
            etHomehubKey.setText("")
            etHomehubKey.hint = if (hubKey.isEmpty()) {
                getString(R.string.homehub_key_hint)
            } else {
                "저장됨 · 바꿀 때만 새로 붙여넣기"
            }
            swHomehubRelay.isChecked = Prefs.homehubRelayOn(this)
            tvHomehubStatus.text = homehubStatusText()
            // 원격 폰유즈 — 토큰은 방 열쇠처럼 화면에 되돌려 그리지 않는다(저장 여부만).
            val puToken = Prefs.phoneUseToken(this)
            etPhoneUseToken.setText("")
            etPhoneUseToken.hint = if (puToken.isEmpty()) {
                getString(R.string.phone_use_token_hint)
            } else {
                "저장됨 · 바꿀 때만 새로 붙여넣기"
            }
            swPhoneUse.isChecked = Prefs.phoneUseOn(this)
            tvPhoneUseStatus.text = phoneUseStatusText()
            // LG TV — 주소·MAC 은 좌표라 그대로 보여 주고, 페어링 키는 저장 여부만.
            etLgTvHost.setText(Prefs.lgTvHost(this))
            etLgTvMac.setText(Prefs.lgTvMac(this))
            tvLgTvStatus.text = LgTvControl.statusText(this)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "설정값 채우기", t)
        } finally {
            binding = false
        }
    }

    /**
     * 저장 버튼: 입력칸을 저장하고 화면을 다시 연다.
     */
    private fun saveOffice() {
        if (!saveOfficeInputs()) return
        // 카드가 이미 있으면 새 주소·열쇠로 다시 연다(같은 주소면 그대로 — v5.0.6).
        reloadCardOfficeUrls()
        refresh()
        Toast.makeText(
            this,
            if (Prefs.officeKey(this).isEmpty()) "저장했습니다 · 방 열쇠는 아직 없습니다"
            else "태경비서실 연동을 저장했습니다",
            Toast.LENGTH_SHORT
        ).show()
    }

    /**
     * Stores the office address, room code, link and key. A pasted invite link
     * is reduced to the key alone; an empty key field keeps the key already on
     * this phone. Returns false (with a toast) when the key cannot be used.
     */
    private fun saveOfficeInputs(): Boolean {
        val typedKey = etOfficeKey.text?.toString().orEmpty().trim()
        if (typedKey.isNotEmpty()) {
            val parsed = OfficeKey.parse(typedKey)
            val problem = OfficeKey.problem(parsed)
            if (problem != null) {
                Toast.makeText(this, problem, Toast.LENGTH_LONG).show()
                return false
            }
            Prefs.setOfficeKey(this, parsed)
            etOfficeKey.setText("")
        }
        val link = etOfficeLink.text?.toString().orEmpty().trim()
        // A pasted invite link carries the room and the key inside it, so the
        // two fields fill themselves instead of being retyped by hand.
        if (link.isNotEmpty()) {
            Regex("/r/([^/?#]+)").find(link)?.groupValues?.getOrNull(1)?.let { room ->
                if (room.isNotBlank() && etOfficeRoom.text.isNullOrBlank()) {
                    etOfficeRoom.setText(room)
                }
            }
            if (typedKey.isEmpty()) {
                val fromLink = OfficeKey.parse(link)
                if (OfficeKey.problem(fromLink) == null) Prefs.setOfficeKey(this, fromLink)
            }
        }
        Prefs.setOfficeLink(this, link)
        // 주소는 링크에서 나온다. 링크만 저장하고 주소를 그대로 두면 요청이 예전
        // 워커로 나가 403이 된다(v4.4.0 증상) — 스킴+호스트(+포트)만 떼어 함께 저장한다.
        // 빈 칸이거나 읽을 수 없는 링크면 저장된 주소를 건드리지 않는다.
        OfficeAddress.origin(link)?.let { Prefs.setOfficeBase(this, it) }
        Prefs.setOfficeRoom(this, etOfficeRoom.text?.toString().orEmpty())
        loadPrefs()
        return true
    }

    /**
     * 「방 고르기」 — 방 주인 열쇠로 `GET /api/rooms`를 불러, 방 이름과 코드 중에서
     * 고르게 한다. 고른 방은 방 코드 칸에 들어가고 그대로 저장된다.
     */
    private fun pickRoom() {
        if (!saveOfficeInputs()) return
        if (Prefs.officeKey(this).isEmpty()) {
            Toast.makeText(this, "먼저 방 주인 열쇠를 넣고 저장해 주세요", Toast.LENGTH_LONG).show()
            return
        }
        btnOfficeRooms.isEnabled = false
        btnOfficeRooms.text = "불러오는 중…"
        Bg.start("office-rooms") {
            val rooms = try {
                OfficeClient.listRooms(applicationContext)
            } catch (t: Throwable) {
                CrashCatcher.note(applicationContext, "방 목록", t)
                null
            }
            runOnUiThread {
                btnOfficeRooms.isEnabled = true
                btnOfficeRooms.text = getString(R.string.office_rooms)
                when {
                    rooms == null -> toastLong("방 목록을 받지 못했습니다")
                    !rooms.ok -> toastLong(rooms.error ?: "방 목록을 받지 못했습니다")
                    rooms.list.isEmpty() -> toastLong("이 열쇠로 볼 수 있는 방이 없습니다")
                    else -> showRoomChooser(rooms.list)
                }
            }
        }
    }

    private fun showRoomChooser(rooms: List<RoomInfo>) {
        try {
            val labels = rooms.map { r -> r.label + "  ·  " + r.id }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("방 고르기")
                .setItems(labels) { _, index ->
                    val room = rooms.getOrNull(index) ?: return@setItems
                    etOfficeRoom.setText(room.id)
                    if (!saveOfficeInputs()) return@setItems
                    refresh()
                    toastLong("방을 골랐습니다: " + room.label + " (" + room.id + ")")
                }
                .setNegativeButton("취소", null)
                .show()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "방 고르기", t)
            toastLong("방 목록을 보여 주지 못했습니다")
        }
    }

    private fun toastLong(message: String) {
        try {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        } catch (t: Throwable) {
            // 화면이 이미 닫혔을 수 있다.
        }
    }

    // ------------------------------------------------------------- 호출어 대기

    /**
     * 「금콩아」 스위치.
     *
     * 켜는 순서가 중요하다: 마이크 권한 → (Android 13+) 알림 권한 안내 → 서비스.
     * 권한이 없는데 스위치만 켜 두면 서비스가 즉시 죽어 "켜진 줄 알았는데 아닌"
     * 상태가 되므로, 권한이 허용된 뒤에야 [Prefs.setWakeOn]을 참으로 쓴다.
     */
    private fun setWakeOn(on: Boolean) {
        if (!on) {
            Prefs.setWakeOn(this, false)
            WakeWordService.stop(this)
            toastLong("호출어 대기를 껐습니다 · 마이크도 닫았습니다")
            refresh()
            return
        }
        if (!VoiceInput.available(this)) {
            Prefs.setWakeOn(this, false)
            toastLong("이 기기에는 음성 인식 서비스가 없습니다")
            refresh()
            return
        }
        if (!VoiceInput.permitted(this)) {
            pendingWake = true
            toastLong("마이크를 허용하면 바로 「${WakeWord.DISPLAY}」 대기가 시작됩니다")
            micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
            refresh()
            return
        }
        askNotifyOnce()
        if (WakeWordService.start(this)) {
            Prefs.setWakeOn(this, true)
            toastLong("「${WakeWord.DISPLAY}」라고 부르면 듣습니다 · 알림에서 끌 수 있습니다")
        } else {
            Prefs.setWakeOn(this, false)
            toastLong("지금은 마이크 서비스를 열 수 없습니다 · 앱을 화면에 두고 다시 켜 주세요")
        }
        refresh()
    }

    /** Android 13+에서 한 번만 묻는다(거절해도 대기는 계속된다). */
    private fun askNotifyOnce() {
        try {
            if (android.os.Build.VERSION.SDK_INT < 33) return
            val granted = checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            if (granted) return
            if (Prefs.wakeOn(this)) return
            notifyPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "알림 권한", t)
        }
    }

    /**
     * 위젯·알림에서 이 화면으로 넘어온 요청.
     *
     * - [EXTRA_ASK_MIC]: 마이크 권한 창을 바로 띄운다.
     * - [EXTRA_LISTEN_ONCE]: 위젯 🎤가 백그라운드에서 서비스를 못 열었을 때 —
     *   앱이 화면에 있으니 여기서는 반드시 열린다.
     *
     * 어느 쪽이든 요청은 한 번만 처리되도록 인텐트에서 지운다(회전·재개 때 반복 방지).
     */
    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        val askMic = intent.getBooleanExtra(EXTRA_ASK_MIC, false)
        val listenOnce = intent.getBooleanExtra(EXTRA_LISTEN_ONCE, false)
        // 「@태경님」 알림을 눌러 들어온 경우 — 그 방을 바로 연다(v4.5.0).
        val room = intent.getStringExtra(EXTRA_ROOM).orEmpty().trim()
        intent.removeExtra(EXTRA_ASK_MIC)
        intent.removeExtra(EXTRA_LISTEN_ONCE)
        intent.removeExtra(EXTRA_ROOM)

        if (room.isNotEmpty()) {
            openRoomFromNotice(room)
            return
        }

        if (askMic && !VoiceInput.permitted(this)) {
            micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
            return
        }
        if (listenOnce) {
            if (!VoiceInput.permitted(this)) {
                toastLong("마이크 권한이 없습니다 · 🎤 마이크 권한을 눌러 허용해 주세요")
                return
            }
            if (!WakeWordService.command(this)) {
                toastLong("음성 인식을 열지 못했습니다 · 채팅의 🎤를 눌러 주세요")
            }
            return
        }
        // 앱을 열 때마다 주인이 켜 둔 대기를 되살린다(재부팅·서비스 종료 뒤 복구 경로).
        if (Prefs.wakeOn(this) && !WakeWordService.isRunning() && VoiceInput.permitted(this)) {
            WakeWordService.start(this)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        try {
            setIntent(intent)
            handleIntent(intent)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "위젯 요청", t)
        }
    }

    /**
     * 「@태경님」 알림에서 왔다 — 워크스페이스 탭의 그 방을 바로 연다 (v4.5.0).
     *
     * 방 목록을 먼저 읽지 않았어도 들어갈 수 있다: [enterRoom]은 이 폰이 마지막으로
     * 읽은 줄로 화면을 먼저 채우고 새로 읽는다(빈 화면 없이).
     */
    private fun openRoomFromNotice(roomId: String) {
        try {
            selectTab(Tab.WORKSPACE)
            enterRoom(roomId)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "알림에서 방 열기", t)
            toastLong("방을 열지 못했습니다 · 워크스페이스에서 다시 눌러 주세요")
        }
    }

    /** Asks the room for its own name, without reading or consuming any message. */
    private fun testOffice() {
        btnOfficeTest.isEnabled = false
        btnOfficeTest.text = "확인 중…"
        Bg.start("office-ping") {
            val result = try {
                OfficeClient.ping(applicationContext)
            } catch (t: Throwable) {
                CrashCatcher.note(applicationContext, "연결 확인", t)
                OfficeClient.Out("{}", "연결 확인 중 오류: " + t.javaClass.simpleName, false)
            }
            runOnUiThread {
                btnOfficeTest.isEnabled = true
                btnOfficeTest.text = "연결 확인"
                Toast.makeText(this, result.short, Toast.LENGTH_LONG).show()
            }
        }
    }

    // ------------------------------------------------------------- 홈허브 릴레이

    /** 주소와 키가 모두 갖춰졌는가 — 스위치를 켜도 되는 상태. */
    private fun homehubReady(): Boolean =
        Prefs.homehubUrl(this).isNotBlank() && Prefs.homehubRelayKey(this).isNotEmpty()

    /**
     * 「릴레이 저장」 — 주소는 다듬어 저장하고, 키는 새로 적었을 때만 바꾼다
     * (빈 칸은 "지금 폰에 있는 키 그대로"라는 뜻 — 방 열쇠 칸과 같은 방식).
     */
    private fun saveHomehub() {
        val typedKey = etHomehubKey.text?.toString().orEmpty().trim()
        val raw = etHomehubUrl.text?.toString().orEmpty().trim()
        val web = etHomehubWeb.text?.toString().orEmpty().trim()
        val tvHost = etLgTvHost.text?.toString().orEmpty().trim()
        val tvMac = etLgTvMac.text?.toString().orEmpty().trim()
        // LG TV 는 집 안 주소만 받는다 — 공개 주소로 매직 패킷을 쏘면 집 밖의 TV 가
        // 깨어날 수 있고, webOS 는 인증이 약하다(v4.7.4).
        LgTvLan.settingsProblem(tvHost, tvMac)?.let {
            Toast.makeText(this, it, Toast.LENGTH_LONG).show()
            return
        }
        val base = HomeHubRelay.normalizeUrl(raw)
        if (base.isNotEmpty()) {
            val problem = HomeHubRelay.urlProblem(base)
            if (problem != null) {
                Toast.makeText(this, problem, Toast.LENGTH_LONG).show()
                return
            }
        }
        if (web.isNotEmpty()) {
            val problem = HomehubWeb.problem(web)
            if (problem != null) {
                Toast.makeText(this, problem, Toast.LENGTH_LONG).show()
                return
            }
        }
        if (typedKey.isNotEmpty()) {
            Prefs.setHomehubRelayKey(this, typedKey)
            etHomehubKey.setText("")
        }
        Prefs.setHomehubUrl(this, base)
        if (web.isNotEmpty()) Prefs.setHomehubWebUrl(this, web)
        // TV 주소·MAC 은 지운 값도 그대로 반영한다(빈 값 = 그 기능만 끔).
        val oldHost = Prefs.lgTvHost(this)
        Prefs.setLgTvHost(this, tvHost)
        Prefs.setLgTvMac(this, tvMac)
        // 주소가 바뀌면 예전 TV 의 페어링 키는 쓸모가 없다 — 새 TV 에서 다시 허용받는다.
        if (oldHost.isNotEmpty() && Prefs.lgTvHost(this) != oldHost) Prefs.clearLgTvClientKey(this)
        loadPrefs()
        refresh()
        // 홈허브 탭 주소가 바뀌었으면 그 화면을 새 주소로 다시 연다.
        if (tab == Tab.HOMEHUB) {
            loadedUrl = ""
            loadHomehub()
        }
        val hasKey = Prefs.homehubRelayKey(this).isNotEmpty()
        Toast.makeText(
            this,
            when {
                base.isEmpty() && !hasKey -> "저장했습니다 · 홈허브 탭 주소만 바뀌었습니다"
                base.isEmpty() -> "저장했습니다 · 홈허브 주소는 아직 비어 있습니다"
                !hasKey -> "저장했습니다 · 릴레이 키는 아직 없습니다"
                else -> "홈허브 설정을 저장했습니다"
            },
            Toast.LENGTH_SHORT
        ).show()
    }

    /** 「연결 확인」 — `?peek=1`로 명령을 가져가지 않고 주소·키만 확인한다. */
    private fun testHomehub() {
        saveHomehub()
        if (Prefs.homehubUrl(this).isBlank() || Prefs.homehubRelayKey(this).isEmpty()) return
        btnHomehubTest.isEnabled = false
        btnHomehubTest.text = "확인 중…"
        Bg.start("homehub-probe") {
            val line = try {
                HomeHubRelayClient.probe(applicationContext)
            } catch (t: Throwable) {
                CrashCatcher.note(applicationContext, "홈허브 연결 확인", t)
                "연결 확인 중 오류: " + t.javaClass.simpleName
            }
            runOnUiThread {
                btnHomehubTest.isEnabled = true
                btnHomehubTest.text = "연결 확인"
                toastLong(line)
                refresh()
            }
        }
    }

    /** 설정 화면의 「최근 릴레이 상태」 — 왜 돌거나 왜 안 도는지 한 줄. */
    private fun homehubStatusText(): String = HomeHubRelay.statusText(
        HomeHubRelay.View(
            on = Prefs.homehubRelayOn(this),
            url = HomeHubRelay.normalizeUrl(Prefs.homehubUrl(this)),
            hasKey = Prefs.homehubRelayKey(this).isNotEmpty(),
            accessOn = PhoneLinkAccessibilityService.instance != null,
            paused = Prefs.isPaused(this),
            last = Prefs.homehubRelayStatus(this)
        )
    )

    // ------------------------------------------------------------- 원격 폰유즈

    /** 저장된 폰유즈 토큰이 있고 다른 열쇠와 겹치지 않는가 — 스위치를 켜도 되는 상태. */
    private fun phoneUseReady(): Boolean =
        PhoneUseRelay.token(Prefs.phoneUseToken(this), otherTokens()) != null

    /** 폰유즈 토큰이 다른 열쇠와 같은 값이면 쓰지 않는다(한 열쇠가 새면 다른 기능까지 열린다). */
    private fun otherTokens(): List<String> = listOf(
        Prefs.gemsRelayToken(this),
        Prefs.gemsControlToken(this),
        Prefs.gemsSingleReviewToken(this),
        Prefs.homehubRelayKey(this),
        Prefs.officeKey(this)
    )

    /** 「폰유즈 저장」 — 새로 적었을 때만 바꾼다(빈 칸은 "지금 토큰 그대로"). */
    private fun savePhoneUse() {
        val typed = etPhoneUseToken.text?.toString().orEmpty().trim()
        if (typed.isNotEmpty()) {
            if (PhoneUseRelay.token(typed, otherTokens()) == null) {
                Toast.makeText(
                    this,
                    "토큰 형식이 맞지 않거나 다른 열쇠와 같은 값입니다 · 공백 없는 새 토큰을 넣어 주세요",
                    Toast.LENGTH_LONG
                ).show()
                return
            }
            Prefs.setPhoneUseToken(this, typed)
            etPhoneUseToken.setText("")
        }
        loadPrefs()
        refresh()
        Toast.makeText(
            this,
            if (Prefs.phoneUseToken(this).isEmpty()) "저장했습니다 · 폰유즈 토큰은 아직 없습니다"
            else "폰유즈 설정을 저장했습니다",
            Toast.LENGTH_SHORT
        ).show()
    }

    /** 설정 화면의 「최근 폰유즈 상태」 — 왜 돌거나 왜 안 도는지 한 줄. */
    private fun phoneUseStatusText(): String = PhoneUseRelay.statusText(
        PhoneUseRelay.View(
            on = Prefs.phoneUseOn(this),
            hasToken = phoneUseReady(),
            accessOn = PhoneLinkAccessibilityService.instance != null,
            paused = Prefs.isPaused(this),
            last = Prefs.phoneUseStatus(this),
            wsConnected = PhoneUseClient.isWsConnected()
        )
    )

    /** Asks Gemini which models this key can call and offers them in the spinner. */
    private fun fetchModels() {
        Prefs.setApiKey(this, etApiKey.text?.toString().orEmpty())
        if (Prefs.apiKey(this).isBlank()) {
            Toast.makeText(this, "API 키를 먼저 입력해 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        btnModels.isEnabled = false
        btnModels.text = "불러오는 중…"
        Bg.start("models") {
            val result = try {
                GeminiClient.listModels(applicationContext)
            } catch (t: Throwable) {
                CrashCatcher.note(applicationContext, "모델 목록", t)
                GeminiClient.ModelList(emptyList(), t.javaClass.simpleName + ": " + (t.message ?: ""))
            }
            runOnUiThread {
                btnModels.isEnabled = true
                btnModels.text = getString(R.string.load_models)
                if (result.error != null || result.names.isEmpty()) {
                    Toast.makeText(
                        this,
                        "모델 목록을 받지 못했습니다: " + (result.error ?: "빈 목록"),
                        Toast.LENGTH_LONG
                    ).show()
                    return@runOnUiThread
                }
                val current = Prefs.model(this)
                models.clear()
                models.addAll(result.names)
                ensureCustomOption()
                modelAdapter.notifyDataSetChanged()
                val idx = models.indexOf(current)
                if (idx >= 0 && current != CUSTOM_MODEL) spModel.setSelection(idx)
                Toast.makeText(this, "${result.names.size}개 모델을 받았습니다", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ------------------------------------------------------- 워크스페이스

    /** 저장된 초안·담당 업무·도구 모음 값을 폰에서 되살린다(회전·재실행 뒤에도 그대로). */
    private fun restoreWorkspaceState() {
        drafts = RoomDrafts.decode(Prefs.roomDrafts(this))
        tasks = RoomDrafts.decode(Prefs.roomTasks(this))
        // v4.4.3 도구 모음 — 마지막으로 고른 글자 크기·열 수·필터를 그대로 연다.
        fontSp = Prefs.messageFontSize(this)
        columnChoice = Prefs.workspaceColumns(this)
        filterChoice = Prefs.workspaceFilter(this)
        // v4.4.7 피클 한도 — 마지막으로 받은 값을 먼저 그려 두고, 새 값을 곧 물어본다.
        pickleBars = PickleBars.decode(Prefs.pickleQuotaCache(this))
    }

    private fun persistDrafts() {
        try {
            Prefs.setRoomDrafts(this, drafts.encode())
        } catch (t: Throwable) {
            CrashCatcher.note(this, "초안 저장", t)
        }
    }

    private fun persistTasks() {
        try {
            Prefs.setRoomTasks(this, tasks.encode())
        } catch (t: Throwable) {
            CrashCatcher.note(this, "담당 업무 저장", t)
        }
    }

    private fun setupWorkspace() {
        btnRefreshAll.setOnClickListener { refreshEverything() }
        btnNewRoom.setOnClickListener { createRoomFlow() }
        btnSidebarNew.setOnClickListener { createRoomFlow() }
        btnPickleQuotaRefresh.setOnClickListener { loadPickleQuotas(force = true) }
        btnWorkspaceFix.setOnClickListener { openOfficeSettings() }
        btnSidebarToggle.setOnClickListener {
            sidebarCollapsed = !sidebarCollapsed
            applySidebarVisibility()
            applyColumns()
        }
        btnSidebarHome.setOnClickListener {
            closeRoom()
            try {
                workspaceScroll.smoothScrollTo(0, 0)
            } catch (ignored: Throwable) {
                // nothing to scroll
            }
        }
        // ---- 도구 모음 (v4.4.3)
        btnFilterAll.setOnClickListener { applyFilter(DeskFilter.ALL) }
        btnFilterActive.setOnClickListener { applyFilter(DeskFilter.ACTIVE) }
        btnFilterWaiting.setOnClickListener { applyFilter(DeskFilter.WAITING) }
        btnFontMinus.setOnClickListener { stepFont(-1) }
        btnFontPlus.setOnClickListener { stepFont(1) }
        btnColAuto.setOnClickListener { applyColumnChoice(DeskColumns.AUTO) }
        btnCol1.setOnClickListener { applyColumnChoice("1") }
        btnCol2.setOnClickListener { applyColumnChoice("2") }
        btnCol3.setOnClickListener { applyColumnChoice("3") }
        // ---- 방 상세(대화방) (v4.4.2)
        btnRoomBack.setOnClickListener { closeRoom() }
        btnDetailRefresh.setOnClickListener {
            lastDetailAt = 0L
            refreshDetail(force = true)
        }
        btnDetailSend.setOnClickListener { sendDetail() }
        tvDetailTask.setOnClickListener {
            val id = activeRoomId ?: return@setOnClickListener
            editRoomTask(id, tvDetailName.text.toString())
        }
        // ---- 키보드 (v4.4.10)
        // 창이 키보드만큼 줄면(adjustResize) 이 스크롤의 높이도 줄어든다. 그때
        // ① 맨 아래를 보고 있었으면 최근 글로 따라 올리고 ② 상단 둘째 줄을 접어
        // 대화가 보이는 자리를 넓힌다. 지난 글을 읽는 중이면 자리를 지킨다.
        detailScroll.setOnScrollChangeListener { v, _, scrollY, _, _ ->
            val sv = v as? ScrollView ?: return@setOnScrollChangeListener
            detailFollowing = ChatKeyboard.atBottom(
                scrollY,
                sv.height,
                sv.getChildAt(0)?.height ?: 0,
                dp(ChatKeyboard.BOTTOM_SLOP_DP)
            )
        }
        detailScroll.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            onDetailResized(bottom - top, oldBottom - oldTop)
        }
        // 입력창을 누르면 키보드가 올라온다 — 그 순간 이미 맨 아래로 붙여 두면
        // 창이 줄어들 때 최근 글이 가려지지 않는다.
        etDetailDraft.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                pinDetailToBottom()
                activeRoomId?.let { ensureMentionPeople(it) }
            } else {
                dismissMention(etDetailDraft)
            }
        }
        bindMentionKeys(etDetailDraft)
        // 상세 입력창도 목록 카드와 **같은** 방별 초안 자리를 쓴다 — 어디서 쓰든
        // 그 방의 글이고, 나가도 초안이 남는다.
        etDetailDraft.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val id = activeRoomId ?: return
                drafts.put(id, s?.toString().orEmpty())
                ticker.removeCallbacks(saveDraftsSoon)
                ticker.postDelayed(saveDraftsSoon, 400L)
                updateMention(etDetailDraft, id)
            }
        })
        // 너비가 바뀌면(폴드 펼침·회전·태블릿) 열을 다시 나눈다. 카드 뷰는 그대로
        // 두고 열 컨테이너만 다시 만들기 때문에 입력창의 글·포커스가 살아 있다.
        workspaceColumns.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            if (right - left > 0) {
                // 사이드바가 서고 접히면 이 폭이 바뀐다 — 먼저 보이기를 맞추고
                // (바뀔 때만) 열을 다시 나눈다.
                applySidebarVisibility()
                applyColumns()
            }
        }
        // ---- 키보드·하단 탭 (v4.5.0)
        // 창이 키보드만큼 줄면 뿌리(mainRoot)의 높이가 줄어든다. 그 높이 변화로
        // 키보드가 올라왔는지 보고, 워크스페이스에서는 58dp 탭 줄을 숨겨 대화가
        // 보이는 자리를 넓힌다(내려가면 다시 보인다).
        mainRoot.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            onRootResized(bottom - top, oldBottom - oldTop)
        }
        paintToolbar()
        updateWorkspaceUsage()
        renderSidebar()
        renderPickleQuotas()
    }

    /**
     * Android 뒤로가기 (v4.4.2): 방에 들어가 있으면 앱을 닫지 않고 방 목록으로
     * 돌아간다. 목록에서는 원래대로 앱을 닫는다(콜백을 잠간 풀고 시스템에 넘긴다).
     */
    private fun setupBackToRoomList() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (activeRoomId != null) {
                    closeRoom()
                    return
                }
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
                isEnabled = true
            }
        })
    }

    /** `전체 새로고침`·`↻` — 방 목록과 지금 보이는 대화를 한 번에 다시 읽는다. */
    private fun refreshEverything() {
        if (!viewsReady) return
        lastRoomListAt = 0L
        lastDetailAt = 0L
        loadWorkspace()
        if (activeRoomId != null) refreshDetail(force = true) else refreshRoomMessages(force = true)
        toastLong("새로고침했습니다")
    }

    // --------------------------------------------------- 도구 모음 (v4.4.3)

    private fun styleChip(view: TextView, on: Boolean) {
        view.setBackgroundResource(if (on) R.drawable.bg_chip_on else R.drawable.bg_chip_off)
        view.setTextColor(if (on) 0xFFFFFFFF.toInt() else 0xFF334155.toInt())
        view.setTypeface(
            null,
            if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
        )
    }

    /** 지금 고른 글자 크기·열 수·필터를 도구 모음에 그대로 보여 준다. */
    private fun paintToolbar() {
        if (!viewsReady) return
        try {
            styleChip(btnFilterAll, filterChoice == DeskFilter.ALL)
            styleChip(btnFilterActive, filterChoice == DeskFilter.ACTIVE)
            styleChip(btnFilterWaiting, filterChoice == DeskFilter.WAITING)
            val choice = DeskColumns.normalize(columnChoice)
            styleChip(btnColAuto, choice == DeskColumns.AUTO)
            styleChip(btnCol1, choice == "1")
            styleChip(btnCol2, choice == "2")
            styleChip(btnCol3, choice == "3")
            tvFontSize.text = DeskFont.label(fontSp)
            btnFontMinus.isEnabled = DeskFont.canDown(fontSp)
            btnFontMinus.alpha = if (DeskFont.canDown(fontSp)) 1f else 0.4f
            btnFontPlus.isEnabled = DeskFont.canUp(fontSp)
            btnFontPlus.alpha = if (DeskFont.canUp(fontSp)) 1f else 0.4f
        } catch (t: Throwable) {
            CrashCatcher.note(this, "도구 모음 그리기", t)
        }
    }

    /** `가 -`/`가 +` — 본문 크기를 한 단계 바꾸고 지금 보이는 대화를 바로 다시 그린다. */
    private fun stepFont(delta: Int) {
        val next = DeskFont.step(fontSp, delta)
        if (next == fontSp) return
        fontSp = next
        Prefs.setMessageFontSize(this, fontSp)
        paintToolbar()
        rerenderChats()
    }

    /** 글자 크기가 바뀌면 카드·대화방을 캐시로 즉시 다시 그린다(네트워크 없이). */
    private fun rerenderChats() {
        for (id in roomOrder) roomCards[id]?.let { renderCachedMessages(it) }
        val id = activeRoomId
        if (id != null) renderCachedDetail(id)
    }

    /** `자동`/`1열`/`2열`/`3열` — 고른 값이 너비 규칙을 이긴다. */
    private fun applyColumnChoice(choice: String) {
        columnChoice = DeskColumns.normalize(choice)
        Prefs.setWorkspaceColumns(this, columnChoice)
        paintToolbar()
        layoutSignature = ""
        currentColumns = 0
        applyColumns()
    }

    /** `전체`/`진행 중`/`대기` — 맞는 방만 남기고 열을 다시 나눈다. */
    private fun applyFilter(choice: String) {
        filterChoice = DeskFilter.normalize(choice)
        Prefs.setWorkspaceFilter(this, filterChoice)
        paintToolbar()
        layoutSignature = ""
        currentColumns = 0
        applyColumns()
        renderSidebar()
        if (roomOrder.isNotEmpty() && visibleRoomIds().isEmpty()) {
            showWorkspaceHint("「$filterChoice」에 맞는 방이 없습니다 · «전체»로 보세요")
        } else {
            showWorkspaceHint("")
        }
    }

    /** 방 하나의 지금 상태 — 서버가 준 `unread`·`lastAt`만 본다. */
    private fun statusOf(roomId: String, now: Long = System.currentTimeMillis()): RoomStatus {
        val info = roomInfos[roomId] ?: return RoomStatus.WAITING
        return DeskFilter.status(info.unread, DeskTime.epochOf(info.lastAt), now)
    }

    /** 지금 필터에 맞는 방들 — 열 배치도 이 목록으로 한다. */
    private fun visibleRoomIds(): List<String> {
        val now = System.currentTimeMillis()
        return roomOrder.filter { DeskFilter.matches(filterChoice, statusOf(it, now)) }
    }

    /** 워크스페이스 오른쪽 위 — 금콩이 실제로 센 Gemini 사용량만. */
    private fun updateWorkspaceUsage() {
        if (!viewsReady) return
        try {
            val inTokens = Prefs.usageTodayIn(this)
            val outTokens = Prefs.usageTodayOut(this)
            val micro = Prefs.usageTodayMicroUsd(this)
            tvWorkspaceUsage.text = WorkspaceText.usageLine(inTokens, outTokens, micro)
            // 사이드바 계정 카드 — 오늘 사용량과 한도는 홈에서 한 번에 본다.
            tvSidebarUsageTokens.text = DeskUsage.tokensLine(inTokens, outTokens)
            tvSidebarUsageCost.text = DeskUsage.costLine(micro)
            tvSidebarQuota.text = DeskUsage.quotaLine(quotaRooms)
            updateSidebarAccounts()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "사용량 표기", t)
        }
    }

    /**
     * 사이드바의 계정 연결 줄. NORR(태경비서실)은 열쇠가 있는지, Gemini는 키가
     * 있는지만 본다 — 실제 호출 성패는 방 배지가 따로 말한다.
     */
    private fun updateSidebarAccounts() {
        try {
            val office = Prefs.officeKey(this).isNotEmpty()
            dotSidebarOffice.setBackgroundResource(
                if (office) R.drawable.bg_dot_green else R.drawable.bg_dot_amber
            )
            tvSidebarOffice.text = if (office) "NORR 연결 · 연결됨" else "NORR 연결 · 열쇠 없음"
            val gemini = Prefs.apiKey(this).isNotEmpty()
            dotSidebarGemini.setBackgroundResource(
                if (gemini) R.drawable.bg_dot_green else R.drawable.bg_dot_amber
            )
            tvSidebarGemini.text = if (gemini) "Gemini 연결 · 키 있음" else "Gemini 연결 · 키 없음"
        } catch (t: Throwable) {
            CrashCatcher.note(this, "계정 연결 표기", t)
        }
    }

    /**
     * 왼쪽 사이드바(넓은 화면)와 상단 방 칩(좁은 화면)을 방 목록으로 다시 그린다.
     * 방마다 상태 점·이름·상태·대화 수를 보여 주고, 누르면 그 방으로 들어간다.
     */
    private fun renderSidebar() {
        if (!viewsReady) return
        try {
            tvSidebarRoomCount.text = roomOrder.size.toString()
            sidebarRooms.removeAllViews()
            workspaceChipBar.removeAllViews()
            val now = System.currentTimeMillis()
            val inflater = LayoutInflater.from(this)
            for (id in roomOrder) {
                val info = roomInfos[id]
                val label = info?.label ?: Prefs.roomName(this, id).ifEmpty { id }
                val status = statusOf(id, now)
                val dot = if (status == RoomStatus.ACTIVE) R.drawable.bg_dot_green
                else R.drawable.bg_dot_grey
                val open = activeRoomId == id

                val row = inflater.inflate(R.layout.item_sidebar_room, sidebarRooms, false)
                row.findViewById<View>(R.id.sbDot).setBackgroundResource(dot)
                row.findViewById<TextView>(R.id.sbName).text = label
                row.findViewById<TextView>(R.id.sbState).text =
                    if (open) "보고 있는 방" else DeskFilter.label(status)
                row.findViewById<TextView>(R.id.sbCount).text = countText(info)
                row.setBackgroundResource(
                    if (open) R.drawable.bg_sidebar_item_on else R.drawable.bg_sidebar_item
                )
                row.setOnClickListener { enterRoom(id) }
                sidebarRooms.addView(row)

                val chip = inflater.inflate(R.layout.item_sidebar_chip, workspaceChipBar, false)
                chip.findViewById<View>(R.id.chipDot).setBackgroundResource(dot)
                chip.findViewById<TextView>(R.id.chipName).text = label
                chip.findViewById<TextView>(R.id.chipCount).text = countText(info)
                if (open) chip.setBackgroundResource(R.drawable.bg_chip_on)
                chip.findViewById<TextView>(R.id.chipName)
                    .setTextColor(if (open) 0xFFFFFFFF.toInt() else 0xFF334155.toInt())
                chip.setOnClickListener { enterRoom(id) }
                workspaceChipBar.addView(chip)
            }
        } catch (t: Throwable) {
            CrashCatcher.note(this, "사이드바 그리기", t)
        }
    }

    /** 사이드바 줄 오른쪽 — 읽지 않은 글이 있으면 그 수, 없으면 전체 글 수. */
    private fun countText(info: RoomInfo?): String = when {
        info == null -> ""
        info.unread > 0 -> "${info.unread} 새 글"
        info.count > 0L -> info.count.toString()
        else -> ""
    }

    /**
     * 넓은 화면(≥600dp)에서만 사이드바를 세우고, 좁은 화면에서는 상단 칩 바를
     * 쓴다. 두 곳은 같은 방 목록을 그리므로 어느 쪽을 눌러도 같은 방으로 간다.
     */
    private fun applySidebarVisibility() {
        if (!viewsReady) return
        try {
            val density = resources.displayMetrics.density
            // 패널이 이미 측정됐으면 그 폭이 가장 정확하다(폴드 접힘·펼침·분할 화면).
            // 아직이면 화면 폭으로 어림하고, 다음 레이아웃에서 한 번 더 맞춘다.
            val widthDp = when {
                workspaceBody.width > 0 -> (workspaceBody.width / density).toInt()
                else -> resources.configuration.screenWidthDp
            }
            val wide = DeskSidebar.shows(widthDp)
            val show = wide && !sidebarCollapsed
            val sideWanted = if (show) View.VISIBLE else View.GONE
            val chipsWanted = if (show) View.GONE else View.VISIBLE
            val toggleWanted = if (wide) View.VISIBLE else View.GONE
            // 이미 그 모양이면 건드리지 않는다 — 레이아웃 리스너가 다시 부르므로
            // 여기서 또 바꾸면 측정이 끝없이 반복된다.
            if (workspaceSidebar.visibility != sideWanted) workspaceSidebar.visibility = sideWanted
            if (workspaceChipScroll.visibility != chipsWanted) workspaceChipScroll.visibility = chipsWanted
            if (btnSidebarToggle.visibility != toggleWanted) btnSidebarToggle.visibility = toggleWanted
            val toggleText = if (sidebarCollapsed) "☰" else "‹︎"
            if (btnSidebarToggle.text?.toString() != toggleText) btnSidebarToggle.text = toggleText
            // 사이드바가 숨으면 피클 한도는 상단 가로 줄로, 서면 왼쪽 상태바로 보인다.
            renderPickleQuotas()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "사이드바 폭", t)
        }
    }

    /** 방 목록을 받아 카드를 맞춘다. 열쇠가 없으면 무엇을 먼저 해야 하는지 보여 준다. */
    private fun loadWorkspace() {
        if (!viewsReady || roomListBusy) return
        if (Prefs.officeKey(this).isEmpty()) {
            showWorkspaceHint(
                "방 주인 열쇠가 없습니다 · 설정 3번에서 열쇠를 넣어 주세요",
                fix = true
            )
            updateSidebarAccounts()
            return
        }
        roomListBusy = true
        lastRoomListAt = System.currentTimeMillis()
        tvWorkspaceHint.visibility = View.VISIBLE
        btnWorkspaceFix.visibility = View.GONE
        if (roomOrder.isEmpty()) tvWorkspaceHint.text = "방 목록을 불러오는 중…"
        Bg.start("ws-rooms") {
            val rooms = try {
                OfficeClient.listRooms(applicationContext)
            } catch (t: Throwable) {
                CrashCatcher.note(applicationContext, "워크스페이스 방 목록", t)
                null
            }
            runOnUiThread {
                roomListBusy = false
                if (!viewsReady) return@runOnUiThread
                when {
                    rooms == null -> showWorkspaceHint(
                        "방 목록을 받지 못했습니다 · ↻로 다시 시도해 주세요",
                        fix = true
                    )
                    !rooms.ok -> showWorkspaceHint(
                        WorkspaceText.roomsProblem(rooms.error ?: ""),
                        fix = true
                    )
                    else -> applyRooms(rooms.list)
                }
            }
        }
    }

    /**
     * 워크스페이스의 오류 안내. [fix]가 참이면 그 아래에 「설정에서 주소·열쇠 넣기」
     * 버튼을 같이 보여 준다 — 열쇠 없음·403·주소 오류는 설정 3번에서 풀리는 일이다.
     */
    private fun showWorkspaceHint(text: String, fix: Boolean = false) {
        if (!viewsReady) return
        tvWorkspaceHint.text = text
        tvWorkspaceHint.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
        btnWorkspaceFix.visibility = if (fix && text.isNotEmpty()) View.VISIBLE else View.GONE
    }

    /**
     * 「설정에서 주소·열쇠 넣기」 — 설정 탭으로 바꾸고 `3. 태경비서실` 제목까지
     * 스크롤한다. 설정 화면은 그동안 숨어 있었으므로(측정 전) 레이아웃이 끝난
     * 뒤에 위치를 읽는다.
     */
    private fun openOfficeSettings() {
        selectTab(Tab.SETTINGS)
        val scroll = settingsPanel as? ScrollView ?: return
        val target = tvOfficeSection
        val spot = { scroll.smoothScrollTo(0, target.top.coerceAtLeast(0)) }
        if (scroll.isLaidOut && !scroll.isLayoutRequested) {
            spot()
            return
        }
        // 숨어 있던 설정 화면은 이제 처음 측정된다 — 그 레이아웃이 끝나야
        // `3. 태경비서실` 의 위치가 나오므로 리스너를 한 번만 건다.
        val listener = object : View.OnLayoutChangeListener {
            override fun onLayoutChange(
                v: View,
                left: Int,
                top: Int,
                right: Int,
                bottom: Int,
                oldLeft: Int,
                oldTop: Int,
                oldRight: Int,
                oldBottom: Int
            ) {
                v.removeOnLayoutChangeListener(this)
                spot()
            }
        }
        scroll.addOnLayoutChangeListener(listener)
    }

    private fun applyRooms(rooms: List<RoomInfo>) {
        try {
            val visible = rooms.filter { !it.archived }
            val ids = visible.map { it.id }
            roomOrder.clear()
            roomOrder.addAll(ids)

            roomInfos.clear()
            for (info in visible) roomInfos[info.id] = info

            // 사라진 방의 카드와 간격 기록을 정리한다(다른 방은 그대로).
            val alive = ids.toSet()
            val gone = roomCards.keys.filter { it !in alive }
            for (id in gone) {
                val card = roomCards.remove(id) ?: continue
                // 사라진 방의 AI 오피스 WebView 는 화면·메모리에서 함께 정리한다(v5.0.6).
                releaseCardWeb(card)
                (card.root.parent as? ViewGroup)?.removeView(card.root)
                OfficeClient.forgetRoom(id)
                roomReads.remove(id)
                roomQuota.remove(id)
            }
            // 보고 있던 방이 사라졌으면 대화방을 닫고 목록으로 돌아간다.
            val open = activeRoomId
            if (open != null && open !in alive) closeRoom()

            for (info in visible) ensureCard(info)
            showWorkspaceHint(
                when {
                    visible.isEmpty() -> "아직 방이 없습니다 · + 새 방으로 첫 방을 만들어 보세요"
                    DeskFilter.normalize(filterChoice) != DeskFilter.ALL &&
                        visibleRoomIds().isEmpty() ->
                        "「$filterChoice」에 맞는 방이 없습니다 · «전체»로 보세요"
                    else -> ""
                }
            )
            layoutSignature = ""
            applyColumns()
            applySidebarVisibility()
            renderSidebar()
            refreshRoomMessages(force = true)
            // 연결된 피클이 바뀌었을 수 있다 — 방 목록을 받을 때 한도도 같이 본다.
            loadPickleQuotas(force = false)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "방 카드 그리기", t)
            showWorkspaceHint("방 카드를 그리지 못했습니다 · ↻로 다시 시도해 주세요")
        }
    }

    /** 방 하나의 카드. 이미 있으면 머리말만 새 정보로 고친다. */
    private fun ensureCard(info: RoomInfo) {
        val existing = roomCards[info.id]
        if (existing != null) {
            existing.tvRoomName.text = info.label
            DeskUi.bindRoomAvatar(existing.tvRoomAvatar, info.label)
            renderBadges(existing.roomBadges, info)
            renderTask(existing, info.id)
            if (activeRoomId == info.id) {
                tvDetailName.text = info.label
                renderBadges(roomDetailBadges, info)
            }
            // 주소·열쇠가 바뀐 폰은 새 주소로 — 같으면 ensureCardOffice 가 건너뛴다.
            ensureCardOffice(existing)
            return
        }
        val inflater = LayoutInflater.from(this)
        val root = inflater.inflate(R.layout.item_room_card, workspaceColumns, false)
        val card = RoomCard(
            roomId = info.id,
            root = root,
            tvRoomAvatar = root.findViewById(R.id.tvRoomAvatar),
            tvRoomName = root.findViewById(R.id.tvRoomName),
            tvAgentBadge = root.findViewById(R.id.tvAgentBadge),
            tvRoomState = root.findViewById(R.id.tvRoomState),
            tvRoomTask = root.findViewById(R.id.tvRoomTask),
            roomBadges = root.findViewById(R.id.roomBadges),
            officeHost = root.findViewById(R.id.roomOfficeHost),
            officeFallback = root.findViewById(R.id.tvOfficeFallback),
            etRoomDraft = root.findViewById(R.id.etRoomDraft),
            btnRoomSend = root.findViewById(R.id.btnRoomSend),
            btnRoomOpen = root.findViewById(R.id.btnRoomOpen),
            btnRoomRefresh = root.findViewById(R.id.btnRoomRefresh)
        )
        roomCards[info.id] = card
        card.tvRoomName.text = info.label
        DeskUi.bindRoomAvatar(card.tvRoomAvatar, info.label)
        card.etRoomDraft.hint = info.label + "에게 업무를 요청하세요"
        renderBadges(card.roomBadges, info)
        renderTask(card, info.id)
        paintAgentBadge(card, roomReads[info.id]?.error, 0)

        // 헤더·대화창 어디를 눌러도 그 방 안으로 들어간다(v4.4.2).
        root.findViewById<View>(R.id.roomHeader).setOnClickListener { enterRoom(card.roomId) }
        card.tvRoomName.setOnClickListener { enterRoom(card.roomId) }
        // 미리보기 상자는 WebView 가 채운다(v5.0.6). 안내 문구일 때만 눌러서 방으로 들어간다.
        card.officeFallback.setOnClickListener { enterRoom(card.roomId) }
        card.btnRoomOpen.setOnClickListener { enterRoom(card.roomId) }
        card.btnRoomRefresh.setOnClickListener { refreshOneRoom(card.roomId) }
        card.tvRoomTask.setOnClickListener {
            editRoomTask(card.roomId, card.tvRoomName.text.toString())
        }

        // 방별 입력창: 이 방의 초안만 넣고, 칠 때마다 이 방의 자리에만 저장한다.
        card.etRoomDraft.setText(drafts.get(info.id))
        card.etRoomDraft.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                drafts.put(card.roomId, s?.toString().orEmpty())
                ticker.removeCallbacks(saveDraftsSoon)
                ticker.postDelayed(saveDraftsSoon, 400L)
                updateMention(card.etRoomDraft, card.roomId)
            }
        })
        // 목록 카드의 입력창을 누르면 키보드가 올라온다 (v4.4.10). 바깥
        // ScrollView가 카드를 통째로 보여 줄 수는 없으니(카드가 화면보다 크다)
        // 입력창이 보이는 자리까지 스크롤해, 키보드 밑에 깔리지 않게 한다.
        card.etRoomDraft.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                ensureMentionPeople(card.roomId)
                v.requestRectangleOnScreen(
                    android.graphics.Rect(0, 0, v.width, v.height + dp(10)),
                    true
                )
            } else {
                dismissMention(card.etRoomDraft)
            }
        }
        bindMentionKeys(card.etRoomDraft)
        card.btnRoomSend.setOnClickListener { sendRoom(card) }
        renderCachedMessages(card)
    }

    /** 담당 업무 한 줄 — 비었으면 무엇을 하면 되는지, 있으면 `담당 · …`. */
    private fun renderTask(card: RoomCard, roomId: String) {
        val task = tasks.get(roomId)
        card.tvRoomTask.text = if (task.isEmpty()) {
            "이 방의 담당 업무를 설정해 보세요"
        } else {
            WorkspaceText.taskText(task)
        }
        card.tvRoomTask.setTextColor(
            if (task.isEmpty()) 0xFF64748B.toInt() else 0xFF334155.toInt()
        )
    }

    /**
     * 참여자 칩(`pickle dots +2`) 줄 — 카드 머리·대화방 머리 모두 같은 곳을 그린다.
     *
     * v4.4.7부터 **누를 수 있다**: 누르면 이 방의 전체 참가자·연결 상태 팝업
     * ([openParticipants])이 열린다. `+2`가 누구인지 보이지 않던 자리다.
     */
    private fun renderBadges(container: LinearLayout, info: RoomInfo?) {
        try {
            container.removeAllViews()
            val roomId = info?.id ?: activeRoomId.orEmpty()
            val badges = WorkspaceText.badges(
                info?.people ?: emptyList(),
                info?.count?.toInt() ?: 0
            )
            for (text in badges) {
                val chip = TextView(this).apply {
                    this.text = text
                    textSize = 9.5f
                    setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_dim))
                    setBackgroundResource(R.drawable.bg_pill_soft)
                    setPadding(dp(7), dp(2), dp(7), dp(2))
                }
                val lp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                lp.marginEnd = dp(4)
                container.addView(chip, lp)
            }
            if (badges.isNotEmpty()) {
                // 누를 수 있다는 표시 — 오른쪽 꺽쇠 하나.
                val more = TextView(this).apply {
                    this.text = "›"
                    textSize = 11f
                    setTextColor(0xFF94A3B8.toInt())
                    setPadding(dp(2), 0, dp(4), dp(2))
                }
                container.addView(more)
            }
            container.visibility = if (badges.isEmpty()) View.GONE else View.VISIBLE
            if (badges.isNotEmpty() && roomId.isNotEmpty()) {
                container.isClickable = true
                container.contentDescription = "참가자 목록 보기"
                container.setOnClickListener { openParticipants(roomId) }
            } else {
                container.isClickable = false
                container.contentDescription = null
                container.setOnClickListener(null)
            }
        } catch (t: Throwable) {
            CrashCatcher.note(this, "참여자 배지", t)
        }
    }

    // ---------------------------------------------- 참가자 팝업 (v4.4.7)

    /** 저장해 둔 참가자 목록 — 팝업을 바로 채운다(빈 화면 없이). */
    private fun cachedPeople(roomId: String): List<RoomPerson> =
        RoomPeopleJson.decode(Prefs.roomPeople(this, roomId))

    /**
     * 방 상단 참가자 칩을 누르면 여는 팝업.
     *
     * 지난번에 읽은 목록을 바로 보여 주고, 8초가 지났으면 새로 읽어 고친다.
     * 각 줄은 아이콘·이름·종류(`pickle`/`dots`)·상태(`돌고 있음`/`연결됨`/`초대 대기`)
     * 이고, 피클이면 `남음 72%`(또는 `한도 소진`) 배지가 붙는다.
     */
    private fun openParticipants(roomId: String) {
        val id = roomId.trim()
        if (id.isEmpty()) return
        try {
            val label = roomInfos[id]?.label ?: Prefs.roomName(this, id).ifEmpty { id }
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(4), dp(18), dp(6))
            }
            val cached = cachedPeople(id)
            val dialog = AlertDialog.Builder(this)
                .setTitle(label + " · 참가자")
                .setView(ScrollView(this).apply { addView(box) })
                .setPositiveButton("닫기", null)
                .setNeutralButton("↻ 새로고침", null)
                .create()
            dialog.setOnShowListener {
                renderPeopleRows(box, cached, if (cached.isEmpty()) "참가자를 불러오는 중…" else null)
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
                    loadPeople(dialog, box, id, force = true)
                }
            }
            dialog.show()
            val now = System.currentTimeMillis()
            val fresh = now - (lastPeopleAt[id] ?: 0L) <= PEOPLE_GAP_MS
            if (!fresh) loadPeople(dialog, box, id, force = false)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "참가자 팝업", t)
            toastLong("참가자 목록을 열지 못했습니다")
        }
    }

    /** 방 하나의 참가자를 읽어 팝업을 고친다. 팝업이 닫혔으면 아무것도 하지 않는다. */
    private fun loadPeople(dialog: AlertDialog, box: LinearLayout, roomId: String, force: Boolean) {
        Bg.start("ws-people-$roomId") {
            val r = try {
                OfficeClient.roomPeople(applicationContext, roomId, ignoreGate = force)
            } catch (t: Throwable) {
                CrashCatcher.note(applicationContext, "참가자 읽기: $roomId", t)
                null
            }
            runOnUiThread {
                if (!dialog.isShowing) return@runOnUiThread
                if (r != null && r.ok) {
                    lastPeopleAt[roomId] = System.currentTimeMillis()
                    try {
                        Prefs.setRoomPeople(this, roomId, RoomPeopleJson.encode(r.people))
                    } catch (t: Throwable) {
                        CrashCatcher.note(this, "참가자 저장", t)
                    }
                    dialog.setTitle(dialogTitle(roomId) + " · 참가자 " + r.people.size + "명")
                    renderPeopleRows(box, r.people, null)
                    return@runOnUiThread
                }
                val cached = cachedPeople(roomId)
                val why = r?.error
                when {
                    cached.isNotEmpty() -> renderPeopleRows(box, cached, why ?: "잠시 뒤 ↻로 다시 읽습니다")
                    why != null -> renderPeopleRows(box, emptyList(), why)
                    else -> renderPeopleRows(box, emptyList(), "참가자를 불러오는 중…")
                }
            }
        }
    }

    private fun dialogTitle(roomId: String): String =
        roomInfos[roomId]?.label ?: Prefs.roomName(this, roomId).ifEmpty { roomId }

    /** 참가자 줄들을 [box]에 그린다. [note]는 맨 아래 회색 한 줄. */
    private fun renderPeopleRows(box: LinearLayout, people: List<RoomPerson>, note: String?) {
        try {
            box.removeAllViews()
            for (person in people) box.addView(peopleRow(person))
            if (note != null) {
                box.addView(
                    TextView(this).apply {
                        text = note
                        textSize = 11f
                        setTextColor(0xFF94A3B8.toInt())
                        setPadding(dp(2), dp(8), dp(2), dp(2))
                    }
                )
            }
            if (people.any { it.isPickle }) {
                box.addView(
                    TextView(this).apply {
                        text = "한도는 피클 앱이 알려 준 마지막 값입니다"
                        textSize = 10f
                        setTextColor(0xFF94A3B8.toInt())
                        setPadding(dp(2), dp(10), dp(2), dp(2))
                    }
                )
            }
        } catch (t: Throwable) {
            CrashCatcher.note(this, "참가자 그리기", t)
        }
    }

    /** 참가자 한 줄 — [원형 아이콘] 이름·종류 / 상태·남은 한도. */
    private fun peopleRow(person: RoomPerson): View {
        val speaker = DeskSpeakers.of(person.name)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, dp(7), 0, dp(7))
        }
        val avatar = TextView(this).apply {
            text = speaker.label
            textSize = 13f
            gravity = android.view.Gravity.CENTER
            background = circle(speaker.color)
        }
        row.addView(avatar, LinearLayout.LayoutParams(dp(30), dp(30)))

        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(9), 0, 0, 0)
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        head.addView(
            TextView(this).apply {
                text = person.name
                textSize = 12.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(speaker.color)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        if (person.typeLabel.isNotEmpty()) {
            head.addView(
                TextView(this).apply {
                    text = person.typeLabel
                    textSize = 9f
                    setTextColor(0xFF64748B.toInt())
                    background = rounded(0xFFF1F5F9.toInt(), 6)
                    setPadding(dp(6), dp(1), dp(6), dp(2))
                }
            )
        }
        texts.addView(head)

        val state = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, dp(3), 0, 0)
        }
        val label = person.stateLabel
        state.addView(
            TextView(this).apply {
                text = label
                textSize = 10f
                setTextColor(peopleStateColor(label))
                maxLines = 1
            }
        )
        val quota = person.quotaText
        if (quota != null) {
            val color = if (person.exhausted) 0xFFB91C1C.toInt() else speaker.color
            state.addView(
                TextView(this).apply {
                    text = quota
                    textSize = 9.5f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(color)
                    val alpha = (color and 0x00FFFFFF) or 0x1F000000
                    background = rounded(alpha, 6)
                    setPadding(dp(6), dp(1), dp(6), dp(2))
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(6) }
            )
        }
        texts.addView(state)
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    /** 상태 색 — 돌고/연결은 초록, 대기·응답 없음은 주황, 나감은 회색. */
    private fun peopleStateColor(label: String): Int = when {
        label.startsWith("돌고") || label.startsWith("연결") -> 0xFF15803D.toInt()
        label.startsWith("초대") || label.startsWith("응답") -> 0xFFB45309.toInt()
        label.startsWith("나감") -> 0xFF64748B.toInt()
        else -> 0xFFB91C1C.toInt()
    }

    /**
     * 카드 머리의 연결 배지 — **실제 상태만**. 사용량·한도는 방 카드에 달지
     * 않고 워크스페이스 홈(상단 바·사이드바)에서 한 번에 본다.
     */
    private fun paintAgentBadge(card: RoomCard, error: String?, lines: Int) {
        try {
            val badge = DeskAgent.badge(error, lines)
            card.tvAgentBadge.text = badge.text
            card.tvAgentBadge.setTextColor(badge.color)
            card.tvAgentBadge.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = dp(6).toFloat()
                setColor(badge.bg)
            }
        } catch (t: Throwable) {
            CrashCatcher.note(this, "연결 배지", t)
        }
    }

    /**
     * 카드를 화면 너비에 맞는 열에 다시 담는다.
     *
     * 카드 뷰 자체는 새로 만들지 않는다 — 옮겨 담기만 하므로 입력창의 글과
     * 포커스가 그대로 남는다. 초안이 방마다 따로 저장되어 있는 것과 같은 이유다.
     * 필터에 걸리지 않은 방의 카드는 이때 화면에서 빠진다(뷰는 살아 있다).
     */
    private fun applyColumns() {
        if (!viewsReady) return
        try {
            val density = resources.displayMetrics.density
            val widthDp = when {
                workspaceColumns.width > 0 -> (workspaceColumns.width / density).toInt()
                else -> resources.configuration.screenWidthDp
            }
            val ids = visibleRoomIds()
            val columns = DeskColumns.count(columnChoice, widthDp, ids.size)
            val signature = ids.joinToString(",")
            if (columns == currentColumns && signature == layoutSignature &&
                workspaceColumns.childCount == columns
            ) {
                return
            }
            val focusedId = roomCards.entries.firstOrNull { it.value.etRoomDraft.hasFocus() }?.key
            val selection = focusedId?.let { roomCards[it]?.etRoomDraft?.selectionStart ?: 0 } ?: 0

            dismissMention()
            workspaceColumns.removeAllViews()
            val gap = dp(10)
            for (chunk in WorkspaceLayout.distribute(ids, columns)) {
                val column = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1f
                    )
                    setPadding(gap / 2, 0, gap / 2, 0)
                }
                for (id in chunk) {
                    val card = roomCards[id] ?: continue
                    (card.root.parent as? ViewGroup)?.removeView(card.root)
                    val lp = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    lp.bottomMargin = gap
                    column.addView(card.root, lp)
                }
                workspaceColumns.addView(column)
            }
            currentColumns = columns
            layoutSignature = signature

            if (focusedId != null) {
                val edit = roomCards[focusedId]?.etRoomDraft ?: return
                edit.requestFocus()
                edit.setSelection(selection.coerceIn(0, edit.text?.length ?: 0))
            }
        } catch (t: Throwable) {
            CrashCatcher.note(this, "열 나누기", t)
        }
    }

    /**
     * 지금 보이는 화면의 글을 다시 읽는다. 방에 들어가 있으면 그 방만
     * ([activeRoomId] 기준) 최근 50줄을, 목록이면 카드마다 최근 15줄을 읽는다.
     */
    private fun refreshRoomMessages(force: Boolean, immediateRoom: String? = null) {
        if (!viewsReady) return
        if (activeRoomId != null) {
            if (!force && System.currentTimeMillis() - lastDetailAt < ROOM_REFRESH_MS) return
            refreshDetail(force = force)
            return
        }
        val now = System.currentTimeMillis()
        if (!force && now - lastRoomMessagesAt < ROOM_REFRESH_MS) return
        lastRoomMessagesAt = now
        val ids = roomOrder.toList()
        for (id in ids) {
            if (!roomCards.containsKey(id)) continue
            Bg.start("ws-room-$id") {
                val r = try {
                    // 방금 보낸 방은 간격과 상관없이 바로 읽어 보낸 글이 보이게 한다.
                    OfficeClient.chatRoom(
                        applicationContext,
                        id,
                        DeskChat.CARD_LINES,
                        ignoreGate = id == immediateRoom
                    )
                } catch (t: Throwable) {
                    CrashCatcher.note(applicationContext, "방 읽기: $id", t)
                    null
                }
                if (r != null) runOnUiThread { renderMessages(id, r) }
            }
        }
    }

    /** 방 하나만 지금 다시 읽는다 — 카드 머리의 `↻`. */
    private fun refreshOneRoom(roomId: String) {
        if (isSending(roomId)) return
        Bg.start("ws-card-$roomId") {
            val r = try {
                OfficeClient.chatRoom(applicationContext, roomId, DeskChat.CARD_LINES, ignoreGate = true)
            } catch (t: Throwable) {
                CrashCatcher.note(applicationContext, "방 하나 읽기: $roomId", t)
                null
            }
            runOnUiThread {
                if (r == null) toastLong("방을 다시 읽지 못했습니다 · 잠시 뒤 ↻")
                else renderMessages(roomId, r)
                // 카드 ↻ — AI 오피스 미리보기도 다시 불러온다(v5.0.6).
                refreshCardOffice(roomId, forceReload = true)
            }
        }
    }

    /** 카드의 상태 배지·한도 표시를 이 폰이 마지막으로 읽은 줄로 먼저 맞춘다(빈 화면 없이). */
    private fun renderCachedMessages(card: RoomCard) {
        try {
            val cached = OfficeClient.cachedRoomLines(this, card.roomId, DeskChat.CARD_LINES)
            val read = roomReads[card.roomId]
            roomQuota[card.roomId] = DeskAgent.reportsQuota(cached.map { it.text })
            paintAgentBadge(card, read?.error, if (cached.isNotEmpty()) cached.size else 0)
            // 카드 가운데 대화 미리보기 자리는 AI 오피스 WebView 가 대신한다(v5.0.6).
            ensureCardOffice(card)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "방 미리보기", t)
        }
    }

    private fun renderMessages(roomId: String, r: OfficeClient.RoomChat) {
        val card = roomCards[roomId] ?: return
        try {
            if (r.roomName.isNotEmpty() && r.roomName != card.tvRoomName.text.toString()) {
                card.tvRoomName.text = r.roomName
                DeskUi.bindRoomAvatar(card.tvRoomAvatar, r.roomName)
                card.etRoomDraft.hint = r.roomName + "에게 업무를 요청하세요"
            }
            roomReads[roomId] = RoomRead(r.error, r.lines.size)
            roomQuota[roomId] = DeskAgent.reportsQuota(r.lines.map { it.text })
            // 「@태경님」을 부른 글은 알림 창에 남긴다 — 이 방을 열어 보지 않았을 때만
            // 뜨고, 같은 글은 한 번만 뜬다(v4.5.0).
            mentionNotifier.observeChat(
                roomId,
                r.roomName.ifEmpty { card.tvRoomName.text.toString() },
                r.lines,
                notify = true
            )
            paintAgentBadge(card, r.error, r.lines.size)
            ensureCardOffice(card)
            card.tvRoomState.text = when {
                isSending(roomId) -> "보내는 중"
                r.error != null -> "못 읽음 · ↻"
                r.stale -> "잠시 뒤"
                else -> ""
            }
            card.tvRoomState.setTextColor(
                if (r.error != null) ContextCompat.getColor(this, R.color.danger)
                else 0xFF3B82F6.toInt()
            )
            updateQuotaLine()
            renderSidebar()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "방 글 그리기", t)
        }
    }

    // ------------------------------------- 방 카드 AI 오피스 WebView (v5.0.6)

    /**
     * 방 카드 가운데 미리보기 상자에 AI 오피스 화면을 띄운다. 높이는 상자 폭에
     * 맞춰 [bindCardOfficeHeight]가 정한다(v5.0.11).
     *
     * v5.0.10부터는 방 주인 열쇠를 주소에 싣지 않는다 — 앱이 이미 가진 열쇠로
     * WebView용 세션을 받아 쿠키에 직접 넣고, 열쇠 없는 `…/office?room=<id>&embed=1`
     * 을 연다([openCardOffice]). 구형 서버·세션 실패에는 예전 `?k=` 주소로 폴백한다.
     *
     * - 주소가 같으면 다시 불러오지 않는다([OfficeWeb.shouldLoad]) — 열 재배치·
     *   방 목록 갱신마다 같은 화면을 새로 로드해 깜빡이지 않게.
     * - [force]는 카드 ↻·설정 저장 — 쿠키를 새로 받아 다시 연다.
     * - 비서실 주소·열쇠가 없으면 WebView 를 만들지 않고 안내 문구만 보여 준다.
     */
    private fun ensureCardOffice(card: RoomCard, force: Boolean = false) {
        if (!viewsReady) return
        try {
            val base = Prefs.officeBase(this)
            val plainUrl = OfficeWeb.officeUrl(base, card.roomId)
            val legacyUrl = OfficeWeb.embedUrl(base, card.roomId, Prefs.officeKey(this))
            if (plainUrl == null || legacyUrl == null) {
                releaseCardWeb(card)
                showCardOfficeFallback(card, "NORR 주소·방 주인 열쇠를 넣으면 AI 오피스가 여기 보입니다")
                return
            }
            bindCardOfficeHeight(card)
            if (!force && card.officeWeb != null && !OfficeWeb.shouldLoad(card.officeUrl, plainUrl)) return
            val w = card.officeWeb ?: createCardOfficeWeb(card) ?: return
            card.officeUrl = plainUrl
            card.officeFailed = false
            card.officeFallback.visibility = View.GONE
            w.visibility = View.VISIBLE
            openCardOffice(card, w, plainUrl, legacyUrl)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "방 카드 AI 오피스", t)
            showCardOfficeFallback(card, "AI 오피스를 열지 못했습니다 · ↻로 다시 시도해 주세요")
        }
    }

    /**
     * 카드 오피스 WebView 한 번 열기 (v5.0.10) — 방 주인 열쇠를 주소에 싣지 않는다.
     *
     * 1. 앱이 이미 가진 방 주인 열쇠를 `X-Mailbox-Key` 헤더로 `POST /api/auth/web-session`
     *    에 보내 WebView용 세션을 받는다.
     * 2. 그 세션을 `CookieManager.setCookie` 로 WebView 쿠키(`ag_owner_s`)에 직접 넣는다 —
     *    `?k=` 303 리다이렉트의 Set-Cookie 에 기대지 않는다(리로드로 `k`가 떨어진 주소를
     *    다시 열면 로그인 화면이 뜨던 문제).
     * 3. 열쇠 없는 `/office?room=<id>&embed=1` 을 연다.
     * 세션 API 가 없는 구형 서버거나 연결 실패면 예전 `?k=` 주소로 폴백한다.
     */
    private fun openCardOffice(card: RoomCard, w: WebView, plainUrl: String, legacyUrl: String) {
        Bg.start("ws-office-session-${card.roomId}") {
            val session = try {
                OfficeClient.webSession(applicationContext)
            } catch (t: Throwable) {
                CrashCatcher.note(applicationContext, "오피스 WebView 세션", t)
                null
            }
            runOnUiThread {
                if (!viewsReady || card.officeWeb !== w) return@runOnUiThread
                val cookie = session?.let { OfficeWeb.sessionCookie(it.token, it.maxAge) }
                val cookieUrl = OfficeWeb.cookieUrl(Prefs.officeBase(this))
                if (cookie != null && cookieUrl != null) {
                    try {
                        CookieManager.getInstance().setCookie(cookieUrl, cookie, ValueCallback { ok ->
                            try {
                                CookieManager.getInstance().flush()
                            } catch (ignored: Throwable) {
                                // flush 실패해도 WebView 쿠키 저장소에는 들어간다
                            }
                            runOnUiThread {
                                if (!viewsReady || card.officeWeb !== w) return@runOnUiThread
                                // 쿠키가 저장됐으면 열쇠 없는 주소, 아니면 구형 ?k= 주소로
                                w.loadUrl(if (ok == true) plainUrl else legacyUrl)
                            }
                        })
                        return@runOnUiThread
                    } catch (t: Throwable) {
                        CrashCatcher.note(this, "오피스 WebView 쿠키", t)
                    }
                }
                w.loadUrl(legacyUrl)
            }
        }
    }

    /**
     * 카드 상자(`roomOfficeHost`)의 높이를 실제 폭에 맞춘다 (v5.0.11).
     *
     * 펼친 폴드7처럼 넓은 카드에서는 AI 오피스 장면이 폭을 따라 커져 208dp 상자
     * 아래 흐름도·보내기 부분이 잘린다. 상자 폭이 바뀔 때만(접힘↔펼침·회전·열 변경)
     * 높이를 다시 계산해 넣는다 — 높이를 바꿔도 폭은 그대로라 같은 폭으로는 두 번
     * 일하지 않는다(무한 레이아웃 반복 없음).
     */
    private fun bindCardOfficeHeight(card: RoomCard) {
        if (card.officeHeightBound) return
        card.officeHeightBound = true
        val host = card.officeHost
        host.addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
            try {
                val widthPx = r - l
                if (widthPx <= 0) return@addOnLayoutChangeListener
                val density = resources.displayMetrics.density
                val widthDp = Math.ceil(widthPx / density.toDouble()).toInt()
                if (widthDp == card.officeWidthDp) return@addOnLayoutChangeListener
                card.officeWidthDp = widthDp
                val targetPx = Math.ceil(OfficeWeb.cardHeightDp(widthDp) * density.toDouble()).toInt()
                val lp = v.layoutParams
                if (lp != null && lp.height != targetPx) {
                    lp.height = targetPx
                    v.layoutParams = lp
                }
            } catch (t: Throwable) {
                CrashCatcher.note(this, "AI 오피스 높이", t)
            }
        }
    }

    /** 카드 하나의 AI 오피스 WebView — 홈허브처럼 코드가 만든다(생성 실패도 앱을 죽이지 않는다). */
    @SuppressLint("SetJavaScriptEnabled")
    private fun createCardOfficeWeb(card: RoomCard): WebView? {
        if (CrashCatcher.safeMode(this)) {
            showCardOfficeFallback(card, "안전 모드 — AI 오피스 화면을 건너뜁니다")
            return null
        }
        val w = try {
            WebView(this)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "AI 오피스 WebView 만들기", t)
            showCardOfficeFallback(card, "AI 오피스 화면을 열 수 없습니다")
            return null
        }
        try {
            val s = w.settings
            s.javaScriptEnabled = true
            s.domStorageEnabled = true
            s.databaseEnabled = true
            s.loadWithOverviewMode = true
            s.useWideViewPort = true
            s.builtInZoomControls = false
            s.displayZoomControls = false
            s.mediaPlaybackRequiresUserGesture = true
            s.cacheMode = WebSettings.LOAD_DEFAULT
            s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            s.allowFileAccess = false
            s.allowContentAccess = false
            s.javaScriptCanOpenWindowsAutomatically = false
            s.setSupportMultipleWindows(false)
            try {
                s.userAgentString = s.userAgentString + " " + LinkongVersion.UA
            } catch (ignored: Throwable) {
                // User-Agent 를 못 붙여도 화면은 연다
            }
            // 공개 호스트는 `?k=`를 세션 쿠키로 바꿔 303 → `/office?room=…&embed=1`로 보낸다.
            // 쿠키를 받고 다음 요청에 실어 보내야 방 API 인증이 이어진다.
            try {
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
            } catch (t: Throwable) {
                CrashCatcher.note(this, "AI 오피스 쿠키 설정", t)
            }
            w.setBackgroundColor(0xFF0B1222.toInt())
            w.isVerticalScrollBarEnabled = false
            // 카드 목록(workspaceScroll) 안에 들어 있는 상자라, 내용이 상자 높이 안에
            // 맞으면 부모 목록이 스크롤하게 두고 넘칠 때만 WebView 가 잡는다.
            w.setOnTouchListener { v, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    val canScroll = v.canScrollVertically(1) || v.canScrollVertically(-1)
                    try {
                        v.parent?.requestDisallowInterceptTouchEvent(canScroll)
                    } catch (ignored: Throwable) {
                        // nothing to change
                    }
                }
                false
            }
            w.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val u = request.url.toString()
                    if (OfficeWeb.blockedScheme(u)) return true
                    // 비서실과 같은 origin 밖으로는 이 WebView 가 나가지 않는다(열쇠·쿠키 보호).
                    return !OfficeWeb.sameSite(u, Prefs.officeBase(this@MainActivity))
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    if (request?.isForMainFrame == true) {
                        card.officeFailed = true
                        showCardOfficeFallback(card, "AI 오피스를 불러오지 못했습니다 · ↻")
                    }
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?
                ) {
                    // 페이지 안의 API 요청 실패는 화면이 스스로 안내한다 — 본문(main frame)만 본다.
                    if (request?.isForMainFrame == true) {
                        card.officeFailed = true
                        val code = errorResponse?.statusCode ?: 0
                        showCardOfficeFallback(card, "AI 오피스 연결 안 됨 ($code) · ↻")
                    }
                }

                override fun onReceivedSslError(
                    view: WebView?,
                    handler: SslErrorHandler?,
                    error: SslError?
                ) {
                    try {
                        handler?.cancel()
                    } catch (ignored: Throwable) {
                        // already gone
                    }
                    card.officeFailed = true
                    showCardOfficeFallback(card, "보안 연결(https)을 맺지 못했습니다 · ↻")
                }
            }
            w.webChromeClient = WebChromeClient()
            card.officeHost.addView(
                w,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            card.officeWeb = w
            return w
        } catch (t: Throwable) {
            CrashCatcher.note(this, "AI 오피스 WebView 설정", t)
            try {
                (w.parent as? ViewGroup)?.removeView(w)
                w.destroy()
            } catch (ignored: Throwable) {
                // already gone
            }
            showCardOfficeFallback(card, "AI 오피스 화면을 열 수 없습니다")
            return null
        }
    }

    /** 미리보기 상자에 안내 문구를 보여 준다 — WebView 가 있으면 숨긴다. */
    private fun showCardOfficeFallback(card: RoomCard, message: String) {
        try {
            card.officeWeb?.visibility = View.GONE
            card.officeFallback.visibility = View.VISIBLE
            card.officeFallback.text = message
        } catch (t: Throwable) {
            CrashCatcher.note(this, "AI 오피스 안내", t)
        }
    }

    /** 카드 하나의 WebView 를 화면·메모리에서 정리한다(사라진 방·화면 종료). */
    private fun releaseCardWeb(card: RoomCard) {
        val w = card.officeWeb ?: return
        card.officeWeb = null
        card.officeUrl = ""
        card.officeFailed = false
        try {
            (w.parent as? ViewGroup)?.removeView(w)
        } catch (ignored: Throwable) {
            // already detached
        }
        try {
            w.stopLoading()
            w.loadUrl("about:blank")
            w.destroy()
        } catch (ignored: Throwable) {
            // the renderer is already gone
        }
    }

    /**
     * 그 방 카드의 오피스 화면을 바로 새로 그린다 — 보내기 성공(`/office/command` 2xx) 뒤
     * 폴링(2.5초)을 기다리지 않고 `ui-office.html`의 전역 `refresh(true)`를 부른다.
     * [forceReload]는 카드 ↻ — 실패했던 화면도 다시 불러온다.
     */
    private fun refreshCardOffice(roomId: String, forceReload: Boolean = false) {
        val card = roomCards[roomId] ?: return
        try {
            val w = card.officeWeb
            if (w != null && card.officeUrl.isNotEmpty()) {
                if (forceReload) {
                    // 카드 ↻ — 쿠키를 새로 받아 열쇠 없는 주소를 다시 연다(v5.0.10).
                    // 예전처럼 w.reload() 를 부르면 `k`가 떨어진 주소라 세션이 밀려났을 때 로그인 화면이 떴다.
                    ensureCardOffice(card, force = true)
                } else if (!card.officeFailed) {
                    w.evaluateJavascript("try{window.refresh&&window.refresh(true)}catch(e){}", null)
                }
                return
            }
            card.officeUrl = ""
            ensureCardOffice(card)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "AI 오피스 새로고침", t)
        }
    }

    /**
     * 워크스페이스 카드가 화면에 보일 때만(true) 오피스 WebView 를 깨운다 —
     * 다른 탭·방 상세로 가면 `onPause()`로 쉬게 한다(생명주기 누수·백그라운드 폴링 방지).
     */
    private fun setCardOfficeActive(active: Boolean) {
        for (card in roomCards.values) {
            val w = card.officeWeb ?: continue
            try {
                if (active) w.onResume() else w.onPause()
            } catch (ignored: Throwable) {
                // already gone
            }
        }
        try {
            if (!active) CookieManager.getInstance().flush()
        } catch (ignored: Throwable) {
            // nothing to flush
        }
    }

    /** 설정에서 주소·열쇠를 바꾼 뒤 — 카드마다 새 주소·새 세션으로 다시 열고, 틀리면 안내로 바꾼다. */
    private fun reloadCardOfficeUrls() {
        for (card in roomCards.values) ensureCardOffice(card, force = true)
    }

    /** 한도 소진 보고가 있는 방 수 — 워크스페이스 홈 요약 줄에만 쓴다. */
    private fun updateQuotaLine() {
        quotaRooms = roomQuota.values.count { it }
        if (viewsReady) {
            try {
                tvSidebarQuota.text = DeskUsage.quotaLine(quotaRooms)
            } catch (ignored: Throwable) {
                // nothing to update
            }
        }
    }

    // ---------------------------------------------- 피클 한도 상태바 (v4.4.7)

    /**
     * 피클별 남은 한도를 다시 물어본다 — `GET /api/peers?v=2`의 피클 세션.
     *
     * 한 요청으로 연결된 피클이 **전부** 오므로 새로 연결한 피클도 저절로 목록에
     * 붙는다. 서버가 `null`을 주면 그대로 `null`로 두고 `—`(회색 트랙)로 그린다.
     * [force]가 아니면 60초에 한 번만 부른다(탭 틱이 2초마다 돌기 때문).
     */
    private fun loadPickleQuotas(force: Boolean = false) {
        if (!viewsReady) return
        if (Prefs.officeKey(this).isEmpty()) {
            renderPickleQuotas()
            return
        }
        val now = System.currentTimeMillis()
        if (!force && (pickleQuotaBusy || now - lastPickleQuotaAt < PICKLE_QUOTA_GAP_MS)) return
        pickleQuotaBusy = true
        lastPickleQuotaAt = now
        Bg.start("ws-pickle-quota") {
            val peers = try {
                OfficeClient.listPeers(applicationContext)
            } catch (t: Throwable) {
                CrashCatcher.note(applicationContext, "피클 한도 읽기", t)
                null
            }
            runOnUiThread {
                pickleQuotaBusy = false
                if (!viewsReady) return@runOnUiThread
                if (peers != null && peers.ok) {
                    val bars = PickleBars.fromPeers(peers.list)
                    if (bars.isNotEmpty()) {
                        pickleBars = bars
                        try {
                            Prefs.setPickleQuotaCache(this, PickleBars.encode(bars))
                        } catch (t: Throwable) {
                            CrashCatcher.note(this, "피클 한도 저장", t)
                        }
                    }
                }
                renderPickleQuotas()
            }
        }
    }

    /** 값을 못 받은 때도 있다 — 지난 값을 지우지 않고 그대로 둔다(있으면). */
    private fun renderPickleQuotas() {
        if (!viewsReady) return
        try {
            val sidebarShown = workspaceSidebar.visibility == View.VISIBLE
            val signature = pickleBars.joinToString("|") {
                it.name + ":" + it.text + ":" + it.stateText
            } + "#" + sidebarShown
            if (signature == pickleQuotaSignature) return
            pickleQuotaSignature = signature

            pickleQuotaBox.visibility = if (pickleBars.isEmpty()) View.GONE else View.VISIBLE
            pickleQuotaBars.removeAllViews()
            for (bar in pickleBars) pickleQuotaBars.addView(sidebarQuotaRow(bar))

            // 좁은 화면·접힌 사이드바에서는 같은 값을 상단 가로 줄로 보여 준다.
            pickleQuotaStrip.visibility =
                if (pickleBars.isEmpty() || sidebarShown) View.GONE else View.VISIBLE
            pickleQuotaChips.removeAllViews()
            if (!sidebarShown) for (bar in pickleBars) pickleQuotaChips.addView(quotaStripChip(bar))
        } catch (t: Throwable) {
            CrashCatcher.note(this, "피클 한도 그리기", t)
        }
    }

    /** 사이드바 한 줄 — [피클 이름] [72%] / 그 아래 100%→0% 바. */
    private fun sidebarQuotaRow(bar: PickleBar): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(3), 0, dp(3))
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val dot = View(this).apply { background = circle(bar.color) }
        head.addView(dot, LinearLayout.LayoutParams(dp(7), dp(7)))
        head.addView(
            TextView(this).apply {
                text = bar.name
                textSize = 10f
                setTextColor(0xFFE2E8F0.toInt())
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(6), 0, dp(4), 0)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        head.addView(
            TextView(this).apply {
                text = bar.text
                textSize = 9.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(
                    when {
                        bar.exhausted -> 0xFFFCA5A5.toInt()
                        bar.pct == null -> 0xFF64748B.toInt()
                        else -> bar.color
                    }
                )
                maxLines = 1
            }
        )
        row.addView(head)
        row.addView(
            quotaTrack(bar, trackColor = 0xFF1E293B.toInt(), heightDp = 5),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(5)
            ).apply { topMargin = dp(4) }
        )
        return row
    }

    /** 좁은 화면의 가로 칩 하나 — 같은 값(이름·%)과 짧은 바. */
    private fun quotaStripChip(bar: PickleBar): View {
        val chip = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(0xFFF1F5F9.toInt(), 9)
            setPadding(dp(8), dp(5), dp(8), dp(6))
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        head.addView(View(this).apply { background = circle(bar.color) }, LinearLayout.LayoutParams(dp(6), dp(6)))
        head.addView(
            TextView(this).apply {
                text = bar.name
                textSize = 9.5f
                setTextColor(0xFF334155.toInt())
                maxLines = 1
                setPadding(dp(5), 0, dp(6), 0)
            }
        )
        head.addView(
            TextView(this).apply {
                text = bar.text
                textSize = 9.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(
                    when {
                        bar.exhausted -> 0xFFB91C1C.toInt()
                        bar.pct == null -> 0xFF94A3B8.toInt()
                        else -> bar.color
                    }
                )
                maxLines = 1
            }
        )
        chip.addView(head)
        chip.addView(
            quotaTrack(bar, trackColor = 0xFFE2E8F0.toInt(), heightDp = 4),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)).apply {
                topMargin = dp(4)
            }
        )
        val lp = LinearLayout.LayoutParams(dp(112), ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.marginEnd = dp(5)
        chip.layoutParams = lp
        return chip
    }

    /**
     * 100%→0% 바. [PickleBar.fill]이 null이면(아직 못 받음) 트랙만 남긴다 —
     * 0%나 100%를 지어내지 않는다.
     */
    private fun quotaTrack(bar: PickleBar, trackColor: Int, heightDp: Int): View {
        val track = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(trackColor, heightDp)
        }
        val fill = bar.fill
        if (fill != null && fill > 0f) {
            val parts = 1000
            val used = (fill * parts).toInt().coerceIn(1, parts - 1)
            track.addView(
                View(this).apply { background = rounded(bar.color, heightDp) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, used.toFloat())
            )
            track.addView(
                View(this),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, (parts - used).toFloat())
            )
        }
        return track
    }

    /** 둥근 사각형 배경([radiusDp]가 절반이면 알약). */
    private fun rounded(color: Int, radiusDp: Int): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
        }

    /** 원형 배경 — 참가자 아바타·점. */
    private fun circle(color: Int): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(color)
        }

    // ------------------------------------------------------ 방 상세(대화방) v4.4.2

    /**
     * 방 카드 → 그 방 안으로(v4.4.2). 목록을 숨기고 워크스페이스 영역 전체를
     * 대화방으로 쓴다. 입장하면 캐시로 먼저 채우고(빈 화면 없이) 새로 읽으며,
     * 맨 아래로 스크롤해 최근 글에서 시작한다.
     *
     * 초안은 목록 카드와 **같은** [RoomDrafts] 자리에서 가져오므로, 카드에서
     * 쓰다 들어와도 글이 그대로 있다.
     */
    private fun enterRoom(roomId: String) {
        val id = roomId.trim()
        if (id.isEmpty()) return
        try {
            dismissMention()
            activeRoomId = id
            workspaceList.visibility = View.GONE
            roomDetail.visibility = View.VISIBLE
            // 목록 카드의 AI 오피스 WebView 는 상세를 보는 동안 쉽니다(v5.0.6).
            setCardOfficeActive(false)
            val info = roomInfos[id]
            tvDetailName.text = info?.label ?: Prefs.roomName(this, id).ifEmpty { id }
            renderBadges(roomDetailBadges, info)
            tvDetailTask.text = WorkspaceText.taskText(tasks.get(id))
            tvDetailState.text = ""
            detailBusy = false
            btnDetailSend.isEnabled = !isSending(id)
            btnDetailSend.text = if (isSending(id)) "…" else "보내기 ↑"
            etDetailDraft.setText(drafts.get(id))
            etDetailDraft.hint = tvDetailName.text.toString() + "에게 보낼 글"
            tvDetailEmpty.visibility = View.VISIBLE
            tvDetailEmpty.text = "최근 대화를 불러오는 중…"
            tvDetailEmpty.setTextColor(ContextCompat.getColor(this, R.color.text_dim))
            detailMessages.removeAllViews()
            renderCachedDetail(id)
            lastDetailAt = 0L
            // 방을 새로 열면 키보드 상태도 처음부터 — 둘째 줄은 펴 두고,
            // 들어오자마자 최근 글을 따라가게 한다 (v4.4.10).
            detailFollowing = true
            detailImeUp = false
            applyDetailChrome()
            refreshDetail(force = true)
            ensureMentionPeople(id)
            pinDetailToBottom()
            renderSidebar()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "방 들어가기", t)
            toastLong("방을 열지 못했습니다")
        }
    }

    /** `← 방 목록`·Android 뒤로가기 — 대화방을 닫고 목록으로 돌아간다. */
    private fun closeRoom() {
        val id = activeRoomId ?: return
        dismissMention()
        activeRoomId = null
        try {
            roomDetail.visibility = View.GONE
            workspaceList.visibility = View.VISIBLE
            setCardOfficeActive(tab == Tab.WORKSPACE)
            // 상세에서 쓴/지운 글을 카드 입력창에도 맟춘다(같은 초안 자리).
            syncCardDraft(id)
            applyColumns()
            renderSidebar()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "방 목록으로", t)
        }
    }

    /** 상세에서 쓴/지운 글을 목록 카드의 입력창에도 맞춘다. */
    private fun syncCardDraft(roomId: String) {
        val card = roomCards[roomId] ?: return
        val text = drafts.get(roomId)
        if (card.etRoomDraft.text?.toString() != text) card.etRoomDraft.setText(text)
    }

    /** 대화방의 최근 50줄을 읽어 그린다. [force]면 방별 4초 간격을 건너뛴다. */
    private fun refreshDetail(force: Boolean) {
        val id = activeRoomId ?: return
        if (detailBusy) return
        detailBusy = true
        lastDetailAt = System.currentTimeMillis()
        Bg.start("ws-detail-$id") {
            val r = try {
                OfficeClient.chatRoom(
                    applicationContext,
                    id,
                    RoomDetail.MAX_LINES,
                    ignoreGate = force
                )
            } catch (t: Throwable) {
                CrashCatcher.note(applicationContext, "방 상세 읽기: $id", t)
                null
            }
            runOnUiThread {
                detailBusy = false
                // 읽는 동안 다른 방으로 옮겼거나 목록으로 나갔으면 그리지 않는다.
                if (activeRoomId != id) return@runOnUiThread
                if (r == null) {
                    tvDetailState.text = "못 읽음 · ↻"
                    return@runOnUiThread
                }
                renderDetail(r)
            }
        }
    }

    /** 이 폰이 마지막으로 읽은 줄들로 대화방을 먼저 채운다(빈 화면 없이). */
    private fun renderCachedDetail(roomId: String) {
        try {
            val cached = OfficeClient.cachedRoomLines(this, roomId, RoomDetail.MAX_LINES)
            if (cached.isEmpty()) return
            tvDetailEmpty.visibility = View.GONE
            DeskUi.renderChat(
                detailMessages,
                cached,
                RoomDetail.MAX_LINES,
                fontSp,
                Prefs.officeBase(this)
            )
            pinDetailToBottom()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "방 상세 캐시", t)
        }
    }

    /**
     * 대화방 그리기. 주인이 위로 올려 지난 글을 읽는 중이면 맨 아래로 끌어내리지
     * 않고(읽던 자리를 지키고), 맨 아래에 있을 때만 따라간다.
     */
    private fun renderDetail(r: OfficeClient.RoomChat) {
        try {
            if (r.roomName.isNotEmpty()) tvDetailName.text = r.roomName
            val atBottom = detailAtBottom()
            roomReads[r.roomId] = RoomRead(r.error, r.lines.size)
            roomQuota[r.roomId] = DeskAgent.reportsQuota(r.lines.map { it.text })
            // 대화방을 열어 보고 있으므로 알림은 뜨지 않는다 — 경계만 옮겨 두어
            // 나중에 같은 글을 부름으로 다시 알리지 않게 한다(v4.5.0).
            mentionNotifier.observeChat(
                r.roomId,
                tvDetailName.text.toString(),
                r.lines,
                notify = false
            )
            if (r.lines.isEmpty()) {
                detailMessages.removeAllViews()
                tvDetailEmpty.visibility = View.VISIBLE
                tvDetailEmpty.text = r.error
                    ?: "아직 글이 없습니다 · 아래에 적어 첫 글을 보내 보세요"
                tvDetailEmpty.setTextColor(
                    ContextCompat.getColor(
                        this,
                        if (r.error != null) R.color.danger else R.color.text_dim
                    )
                )
            } else {
                tvDetailEmpty.visibility = View.GONE
                DeskUi.renderChat(
                    detailMessages,
                    r.lines,
                    RoomDetail.MAX_LINES,
                    fontSp,
                    Prefs.officeBase(this)
                )
                if (atBottom) pinDetailToBottom()
            }
            tvDetailState.text = when {
                r.error != null -> "새 글 못 받음"
                r.stale -> "잠시 뒤"
                else -> ""
            }
            // 목록 카드도 같은 방의 새 글을 가지고 있게.
            roomCards[r.roomId]?.let { renderCachedMessages(it) }
            if (isSending(r.roomId)) tvDetailState.text = "보내는 중"
            updateQuotaLine()
            renderSidebar()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "방 상세 그리기", t)
        }
    }

    /** 대화방이 맨 아래를 보여 주고 있는지(모르면 참 — 새 글을 따라간다). */
    private fun detailAtBottom(): Boolean {
        val child = detailScroll.getChildAt(0) ?: return true
        return ChatKeyboard.atBottom(
            detailScroll.scrollY,
            detailScroll.height,
            child.height,
            dp(ChatKeyboard.BOTTOM_SLOP_DP)
        )
    }

    /**
     * 스크롤 뷰를 맨 아래(최근 글)로 — 포커스는 건드리지 않는다 (v4.4.10).
     *
     * 예전에는 `fullScroll(FOCUS_DOWN)`을 썼는데, 그 함수는 범위 안의 포커스
     * 받을 수 있는 뷰로 **포커스를 옮긴다**. 그래서 4초마다 새 글을 그릴 때마다
     * 입력창의 커서를 빼앗아 키보드가 내려갈 수 있었다. 스크롤 위치만 끝으로
     * 옮기면 커서도 키보드도 그대로다(목록 카드 대화창도 같은 규칙).
     */
    private fun pinToBottom(scroll: View) {
        scroll.post {
            try {
                val child = (scroll as? ViewGroup)?.getChildAt(0) ?: return@post
                val max = (child.height - scroll.height).coerceAtLeast(0)
                scroll.scrollTo(0, max)
            } catch (t: Throwable) {
                CrashCatcher.note(this, "대화 맨 아래로", t)
            }
        }
    }

    /** 대화방을 맨 아래(최근 글)로 붙인다. [pinToBottom]의 대화방 판. */
    private fun pinDetailToBottom() = pinToBottom(detailScroll)

    /**
     * 대화방 스크롤 높이가 바뀌었다 (v4.4.10).
     *
     * `adjustResize`(매니페스트)로 창이 키보드 높이만큼 줄면 이 높이가 줄어든다.
     * 줄어든 만큼 `ScrollView`는 `scrollY`를 그대로 두므로, 아무것도 하지 않으면
     * 보던 최근 글이 입력창 밑으로 밀려난다. 그래서
     * ① 맨 아래를 보고 있었으면(또는 입력창에 커서가 있으면) 맨 아래로 다시 붙이고
     * ② 키보드가 올라와 있으면 상단 둘째 줄(참가자·담당 업무)을 접어 대화가
     *    보이는 자리를 넓힌다. 키보드가 내려가면 둘째 줄을 다시 편다.
     *
     * 문턱([ChatKeyboard.IME_MIN_DP])보다 작은 변화는 키보드가 아니다 — 둘째 줄을
     * 접어 생기는 20dp 남짓의 변화가 "키보드가 내려왔다"로 읽혀 깜빡이지 않는다.
     */
    private fun onDetailResized(newHeight: Int, oldHeight: Int) {
        if (activeRoomId == null || newHeight <= 0 || oldHeight <= 0) return
        try {
            val min = dp(ChatKeyboard.IME_MIN_DP)
            val follow = ChatKeyboard.follow(detailFollowing, etDetailDraft.hasFocus())
            val up = ChatKeyboard.keyboardUp(detailImeUp, oldHeight, newHeight, min)
            if (up != detailImeUp) {
                detailImeUp = up
                applyDetailChrome()
            }
            if (follow) pinDetailToBottom()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "대화방 높이 변화", t)
        }
    }

    /** 키보드가 올라와 있는 동안 상단 둘째 줄을 접는다 (v4.4.10). */
    private fun applyDetailChrome() {
        try {
            detailSubRow.visibility = if (detailImeUp) View.GONE else View.VISIBLE
        } catch (t: Throwable) {
            CrashCatcher.note(this, "대화방 머리 접기", t)
        }
    }

    // ------------------------------------------------- 키보드·하단 탭 (v4.5.0)

    /**
     * 뿌리 화면의 높이가 바뀌었다 — 키보드가 올라왔는지 판단한다 (v4.5.0).
     *
     * `adjustResize`(매니페스트)에서는 창이 키보드 높이만큼 줄어 [mainRoot]의
     * 높이도 같이 줄어든다. 문턱([ChatKeyboard.IME_MIN_DP])보다 작은 변화는
     * 키보드가 아니므로 [ChatKeyboard.keyboardUp]이 이전 상태를 그대로 둔다 —
     * 키보드가 깜빡여 탭 줄이 들락날락하지 않는다.
     */
    private fun onRootResized(newHeight: Int, oldHeight: Int) {
        if (!viewsReady || newHeight <= 0 || oldHeight <= 0) return
        try {
            val up = ChatKeyboard.keyboardUp(imeUp, oldHeight, newHeight, dp(ChatKeyboard.IME_MIN_DP))
            if (up == imeUp) return
            imeUp = up
            applyTabBar()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "하단 탭 높이", t)
        }
    }

    /**
     * 하단 탭(58dp)을 보일지 숨길지 (v4.5.0).
     *
     * 워크스페이스·대화방에서 키보드가 올라와 있으면 숨겨 대화가 보이는 자리를
     * 58dp 더 준다. 키보드가 내려가면 다시 보인다. 홈허브·설정에서는 그대로 둔다
     * — 주소를 적거나 값을 넣는 중에도 화면을 옮길 수 있어야 한다.
     */
    private fun applyTabBar() {
        // 뿌리 높이 변화는 화면을 다 찾기 전에도 올 수 있다 — 그때는 아직 탭이 없다(v4.5.1).
        if (!viewsReady) return
        try {
            val hide = ChatKeyboard.hideTabBar(tab == Tab.WORKSPACE, imeUp)
            tabBar.visibility = if (hide) View.GONE else View.VISIBLE
        } catch (t: Throwable) {
            CrashCatcher.note(this, "하단 탭 보이기", t)
        }
    }

    /** 대화방의 「보내기」 — 목록 카드와 같은 [sending] 자리로 이 방만 잠근다. */
    private fun sendDetail() {
        val id = activeRoomId ?: return
        val text = etDetailDraft.text?.toString().orEmpty()
        if (text.trim().isEmpty()) {
            toastLong("보낼 글을 적어 주세요")
            return
        }
        synchronized(sending) {
            if (sending.contains(id)) return
            sending.add(id)
        }
        setSending(id, true)
        Bg.start("ws-detail-send-$id") {
            val sent = try {
                OfficeClient.sendRoom(applicationContext, id, text)
            } catch (t: Throwable) {
                CrashCatcher.note(applicationContext, "방 상세 보내기", t)
                OfficeClient.Sent(false, 0L, "보내지 못했습니다: " + t.javaClass.simpleName)
            }
            runOnUiThread {
                synchronized(sending) { sending.remove(id) }
                setSending(id, false)
                if (sent.ok) {
                    // 보내는 동안 주인이 새로 적은 글은 지우지 않는다.
                    if (etDetailDraft.text?.toString() == text) etDetailDraft.setText("")
                    roomCards[id]?.let { card ->
                        if (card.etRoomDraft.text?.toString() == text) card.etRoomDraft.setText("")
                    }
                    toastLong("보냈습니다 · " + tvDetailName.text)
                    if (activeRoomId == id) {
                        lastDetailAt = 0L
                        refreshDetail(force = true)
                    }
                } else {
                    toastLong(sent.error ?: "보내지 못했습니다")
                }
            }
        }
    }

    // ------------------------------------------------------ GEMS → 금콩 (v4.6.0)

    /**
     * GEMS 탭에서 종목·뉴스·근거를 **`Gems` 방(`c3e4dedd`)** 으로 넘긴다(v4.7.1).
     *
     * 보낼 방은 GEMS 설정의 `방 ID` → 비어 있으면 **`Gems` 방 기본값**([GemsJson.GEMS_ROOM_DEFAULT])
     * 순서로 정한다. 예전처럼 `[피클방]` 이나 지금 열린 방으로 새지 않는다 — GEMS 질문·후보
     * 검토는 Gems 방에서 받기로 했기 때문이다.
     *
     * 이 글은 방 주인 열쇠로 나가므로 방의 AI 들은 주인의 요청으로 읽는다. 본문은
     * 서버가 준 값만 담고([GemsJson.briefCandidate]) 주문을 요청하지 않는다.
     */
    private fun sendGemsHandoff(text: String) {
        val room = Prefs.gemsRoom(this).ifBlank { GemsJson.GEMS_ROOM_DEFAULT }
        deliverGemsHandoff(room, text)
    }

    /** 방을 아직 모를 때 한 번만 고른다 — 고른 방은 다음부터 기본이 된다. */
    private fun chooseGemsRoom(text: String) {
        toastLong("금콩에 넘길 방을 고르는 중…")
        Bg.start("gems-room-pick") {
            val rooms = try {
                OfficeClient.listRooms(applicationContext)
            } catch (t: Throwable) {
                CrashCatcher.note(applicationContext, "GEMS 방 목록", t)
                OfficeClient.Rooms(false, emptyList(), "방 목록을 읽지 못했습니다")
            }
            runOnUiThread {
                if (!rooms.ok) {
                    toastLong(rooms.error ?: "방 목록을 읽지 못했습니다 · 워크스페이스에서 방을 확인해 주세요")
                    return@runOnUiThread
                }
                val visible = rooms.list.filter { !it.archived }
                if (visible.isEmpty()) {
                    toastLong("넘길 방이 없습니다 · 워크스페이스에서 방을 먼저 만들어 주세요")
                    return@runOnUiThread
                }
                val labels = visible.map { it.label }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle("어느 방으로 넘길까요?")
                    .setItems(labels) { _, which ->
                        val picked = visible[which]
                        Prefs.setGemsRoom(this, picked.id)
                        deliverGemsHandoff(picked.id, text)
                    }
                    .setNegativeButton("취소", null)
                    .show()
            }
        }
    }

    private fun deliverGemsHandoff(roomId: String, text: String) {
        val label = roomInfos[roomId]?.label ?: roomId
        toastLong("금콩에 넘기는 중… · " + label)
        Bg.start("gems-handoff-$roomId") {
            val sent = try {
                OfficeClient.sendRoom(applicationContext, roomId, text)
            } catch (t: Throwable) {
                CrashCatcher.note(applicationContext, "GEMS 금콩 넘기기", t)
                OfficeClient.Sent(false, 0L, "보내지 못했습니다: " + t.javaClass.simpleName)
            }
            runOnUiThread {
                if (sent.ok) {
                    toastLong("Gems 방에 넘겼습니다 · " + label)
                } else {
                    toastLong(sent.error ?: "보내지 못했습니다")
                    // 방 ID 를 모르거나 사라졌으면 방 목록에서 한 번 고르게 한다(주인 확인).
                    if (roomId == GemsJson.GEMS_ROOM_DEFAULT) chooseGemsRoom(text)
                }
            }
        }
    }

    /** 이 방이 지금 보내는 중인가(방별 잠금). */
    private fun isSending(roomId: String): Boolean = synchronized(sending) { sending.contains(roomId) }

    /** 방 하나의 전송 중 표시 — 목록 카드와 대화방이 같은 방의 상태를 함께 보여 준다. */
    private fun setSending(roomId: String, busy: Boolean) {
        roomCards[roomId]?.let { card ->
            card.btnRoomSend.isEnabled = !busy
            card.btnRoomSend.text = if (busy) "…" else "보내기 ↑"
            card.tvRoomState.text = if (busy) "보내는 중" else ""
        }
        if (activeRoomId == roomId) {
            btnDetailSend.isEnabled = !busy
            btnDetailSend.text = if (busy) "…" else "보내기 ↑"
            if (busy) {
                tvDetailState.text = "보내는 중"
            } else if (tvDetailState.text?.toString() == "보내는 중") {
                tvDetailState.text = ""
            }
        }
    }

    /**
     * 방 카드의 「보내기」 — 이 방의 초안만 보내고, 이 방만 전송 중으로 잠근다.
     *
     * `/office/command`를 먼저 부르고([OfficeClient.sendCard]) 2xx면 `/messages`를
     * 더 부르지 않는다 — 실서버에서 방 글이 두 번 남던 문제를 막는다(v5.0.7).
     */
    private fun sendRoom(card: RoomCard) {
        val text = card.etRoomDraft.text?.toString().orEmpty()
        if (text.trim().isEmpty()) {
            toastLong("보낼 글을 적어 주세요")
            return
        }
        synchronized(sending) {
            if (sending.contains(card.roomId)) return
            sending.add(card.roomId)
        }
        card.btnRoomSend.isEnabled = false
        card.btnRoomSend.text = "…"
        card.tvRoomState.text = "보내는 중"
        Bg.start("ws-send-${card.roomId}") {
            val result = try {
                OfficeClient.sendCard(applicationContext, card.roomId, text)
            } catch (t: Throwable) {
                CrashCatcher.note(applicationContext, "방 보내기", t)
                OfficeClient.CardSent(false, false, false, "", "보내지 못했습니다: " + t.javaClass.simpleName)
            }
            runOnUiThread {
                synchronized(sending) { sending.remove(card.roomId) }
                card.btnRoomSend.isEnabled = true
                card.btnRoomSend.text = "보내기 ↑"
                card.tvRoomState.text = ""
                if (result.ok) {
                    // 보내는 동안 주인이 새로 적은 글은 지우지 않는다.
                    if (card.etRoomDraft.text?.toString() == text) card.etRoomDraft.setText("")
                    refreshRoomMessages(force = true, immediateRoom = card.roomId)
                    // /office/command 2xx — 새 프로젝트·파이프라인이 바로 보이게
                    // 폴링(2.5초)을 기다리지 않고 카드 오피스 화면을 새로 그린다.
                    if (result.refreshOffice) refreshCardOffice(card.roomId)
                    toastLong("보냈습니다 · " + card.tvRoomName.text)
                } else {
                    toastLong(result.error ?: "보내지 못했습니다")
                }
            }
        }
    }

    // ------------------------------------------------------ @이름 자동완성 (v5.0.8)

    /**
     * 입력창의 글·커서가 바뀔 때마다 `@질의`를 본다. 문장 첫머리·공백 뒤의 `@`면
     * 이 방 참가자와 `전체·피클·all·모두·태경` 후보를 팝업으로 띄우고, 치는 대로
     * 거른다. `@`를 지우거나 질의 뒤에 공백·줄바꿈이 오면 팝업을 닫는다.
     */
    private fun updateMention(edit: EditText, roomId: String) {
        if (mentionPicking) return
        try {
            if (!edit.hasFocus()) {
                dismissMention(edit)
                return
            }
            val text = edit.text?.toString().orEmpty()
            val selStart = edit.selectionStart.coerceAtLeast(0)
            val selEnd = edit.selectionEnd.coerceAtLeast(0)
            if (selStart != selEnd) {
                dismissMention(edit)
                return
            }
            val q = MentionAutocomplete.detect(text, selStart)
            if (q == null) {
                dismissMention(edit)
                return
            }
            val rest = MentionAutocomplete.restOf(text, q.start, q.end)
            val participants = MentionAutocomplete.participantNames(cachedPeople(roomId))
            val items = MentionAutocomplete.candidates(q.query, participants, rest)
            if (items.isEmpty()) {
                dismissMention(edit)
                return
            }
            val key = q.query.lowercase()
            val same = mentionAnchor === edit && mentionQueryKey == key && mentionPopup?.isShowing == true
            mentionAnchor = edit
            mentionRoomId = roomId
            mentionStart = q.start
            mentionEnd = q.end
            mentionQueryKey = key
            mentionItems = items
            mentionIndex = if (same) mentionIndex.coerceIn(0, items.size - 1) else 0
            renderMentionPopup(edit)
            ensureMentionPeople(roomId)
        } catch (t: Throwable) {
            CrashCatcher.note(this, "멘션 자동완성", t)
        }
    }

    /**
     * 방 참가자를 저장값으로 먼저 쓰고, 오래됐거나 비었으면 뒤에서 한 번 새로
     * 읽는다(`GET /api/rooms/{id}`). 읽고 나면 열려 있는 팝업 후보를 곧바로 고친다.
     */
    private fun ensureMentionPeople(roomId: String) {
        val id = roomId.trim()
        if (id.isEmpty() || mentionPeopleLoading.contains(id)) return
        val now = System.currentTimeMillis()
        val cached = cachedPeople(id)
        val fresh = now - (lastPeopleAt[id] ?: 0L) <= PEOPLE_GAP_MS
        if (cached.isNotEmpty() && fresh) return
        if (now - (mentionPeopleTriedAt[id] ?: 0L) <= PEOPLE_GAP_MS) return
        mentionPeopleLoading.add(id)
        mentionPeopleTriedAt[id] = now
        Bg.start("ws-mention-people-$id") {
            val r = try {
                OfficeClient.roomPeople(applicationContext, id, ignoreGate = cached.isEmpty())
            } catch (t: Throwable) {
                CrashCatcher.note(applicationContext, "멘션 참가자 읽기: $id", t)
                null
            }
            runOnUiThread {
                mentionPeopleLoading.remove(id)
                if (r == null || !r.ok) return@runOnUiThread
                lastPeopleAt[id] = System.currentTimeMillis()
                try {
                    Prefs.setRoomPeople(this, id, RoomPeopleJson.encode(r.people))
                } catch (t: Throwable) {
                    CrashCatcher.note(this, "멘션 참가자 저장", t)
                }
                val anchor = mentionAnchor ?: return@runOnUiThread
                if (mentionRoomId != id || mentionPopup?.isShowing != true) return@runOnUiThread
                updateMention(anchor, id)
            }
        }
    }

    /** 팝업 하나를 처음 만들 때만 — 비포커스·바깥 터치 닫힘으로 입력칸과 키보드를 지킨다. */
    private fun ensureMentionPopup(): PopupWindow {
        mentionPopup?.let { return it }
        val rowBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(rowBox)
        }
        val popup = PopupWindow(this).apply {
            contentView = scroll
            isFocusable = false
            isTouchable = true
            isOutsideTouchable = true
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            elevation = dp(10).toFloat()
            setBackgroundDrawable(rounded(0xFFFFFFFF.toInt(), 12).apply {
                setStroke(dp(1), 0xFFE2E8F0.toInt())
            })
        }
        popup.setOnDismissListener {
            if (mentionAnchor != null && mentionPopup?.isShowing != true) clearMentionState()
        }
        mentionPopupScroll = scroll
        mentionPopupRows = rowBox
        mentionPopup = popup
        return popup
    }

    private fun mentionPopupWidth(anchor: EditText): Int {
        val screen = resources.displayMetrics.widthPixels
        val avail = (screen - dp(16)).coerceAtLeast(dp(120))
        val anchorW = if (anchor.width > 0) anchor.width else avail
        return minOf(maxOf(anchorW, dp(180)), dp(320), avail)
    }

    /** 후보 목록을 다시 그리고, 입력칸 위(자리가 없으면 아래)에 붙인다. */
    private fun renderMentionPopup(anchor: EditText) {
        val items = mentionItems
        if (items.isEmpty()) {
            dismissMention(anchor)
            return
        }
        val popup = ensureMentionPopup()
        val width = mentionPopupWidth(anchor)
        val rowHeight = dp(42)
        val padV = dp(8)
        val maxHeight = dp(252)
        val height = (items.size * rowHeight + padV).coerceIn(rowHeight + padV, maxHeight)
        val selected = fillMentionRows(items, mentionIndex)
        popup.width = width
        popup.height = height
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val gap = dp(6)
        val above = loc[1] >= height + gap + dp(8)
        val yoff = if (above) -height - gap else dp(4)
        if (popup.isShowing) {
            popup.update(anchor, 0, yoff, width, height)
        } else {
            popup.showAsDropDown(anchor, 0, yoff)
        }
        mentionPopupScroll?.post {
            val sv = mentionPopupScroll ?: return@post
            val v = selected ?: return@post
            if (v.top < sv.scrollY) sv.smoothScrollTo(0, v.top)
            else if (v.bottom > sv.scrollY + sv.height) sv.smoothScrollTo(0, v.bottom - sv.height)
        }
    }

    /** 후보 줄들을 채우고 고른 줄의 뷰를 돌려준다(목록 스크롤용). */
    private fun fillMentionRows(items: List<MentionCandidate>, index: Int): View? {
        val box = mentionPopupRows ?: return null
        box.removeAllViews()
        var selected: View? = null
        for ((i, item) in items.withIndex()) {
            val row = mentionRow(item, i == index)
            box.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)))
            if (i == index) selected = row
        }
        return selected
    }

    /** 후보 한 줄 — `@` · 이름 · (군집이면) 설명. 누르면 넣고 팝업을 닫는다. */
    private fun mentionRow(item: MentionCandidate, selected: Boolean): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(10), 0)
            background = if (selected) rounded(0xFFE0ECFF.toInt(), 8) else null
            isFocusable = false
            isClickable = true
        }
        row.addView(TextView(this).apply {
            text = "@"
            textSize = 12f
            setTextColor(if (item.group) 0xFF2563EB.toInt() else 0xFF94A3B8.toInt())
            setPadding(0, 0, dp(6), 0)
        }, LinearLayout.LayoutParams(dp(18), ViewGroup.LayoutParams.WRAP_CONTENT))
        row.addView(TextView(this).apply {
            text = item.shown
            textSize = 13.5f
            setTypeface(
                null,
                if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
            )
            setTextColor(0xFF0F172A.toInt())
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (item.note.isNotEmpty()) {
            row.addView(TextView(this).apply {
                text = item.note
                textSize = 10.5f
                setTextColor(0xFF64748B.toInt())
                maxLines = 1
                setPadding(dp(8), 0, 0, 0)
            })
        }
        row.setOnClickListener { pickMention(item.handle) }
        return row
    }

    /**
     * 후보를 고른다 — `@질의` 자리만 `@<이름> `로 바꾼다(뒤에 공백이 이미 있으면
     * 겹치지 않게 그 공백을 쓴다). IME 조합 구간을 먼저 풀고 필요한 자리만 바꿔
     * 키보드와 포커스가 그대로 남으며, 커서는 공백 바로 뒤에 둔다.
     */
    private fun pickMention(handle: String) {
        val edit = mentionAnchor ?: return
        val editable = edit.text ?: return
        val oldLen = editable.length
        val start = mentionStart.coerceIn(0, oldLen)
        val end = mentionEnd.coerceIn(start, oldLen)
        val (from, to, ins) = MentionAutocomplete.replacement(editable.toString(), start, end, handle)
        val safeFrom = from.coerceIn(0, oldLen)
        val safeTo = to.coerceIn(safeFrom, oldLen)
        mentionPicking = true
        try {
            try {
                BaseInputConnection.removeComposingSpans(editable)
            } catch (ignored: Throwable) {
                // composing spans may already be gone
            }
            editable.replace(safeFrom, safeTo, ins)
        } finally {
            mentionPicking = false
        }
        val cursor = (safeFrom + ins.length).coerceIn(0, editable.length)
        try {
            edit.setSelection(cursor)
        } catch (ignored: Throwable) {
            // selection can fail if the view is detached mid-edit
        }
        dismissMention(edit)
        if (!edit.hasFocus()) edit.requestFocus()
    }

    /** 하드웨어 키보드 — ↑↓로 고르고 Tab·Enter로 넣고 Escape로 닫는다. */
    private fun bindMentionKeys(edit: EditText) {
        edit.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            if (mentionAnchor !== edit || mentionPopup?.isShowing != true || mentionItems.isEmpty()) {
                return@setOnKeyListener false
            }
            val editable = edit.text
            if (editable != null && isComposing(editable)) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    mentionIndex = (mentionIndex + 1) % mentionItems.size
                    renderMentionPopup(edit)
                    true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    mentionIndex = (mentionIndex - 1 + mentionItems.size) % mentionItems.size
                    renderMentionPopup(edit)
                    true
                }
                KeyEvent.KEYCODE_TAB -> {
                    pickMention(mentionItems[mentionIndex.coerceIn(0, mentionItems.size - 1)].handle)
                    true
                }
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (event.isShiftPressed) {
                        false
                    } else {
                        pickMention(mentionItems[mentionIndex.coerceIn(0, mentionItems.size - 1)].handle)
                        true
                    }
                }
                KeyEvent.KEYCODE_ESCAPE -> {
                    dismissMention(edit)
                    true
                }
                else -> false
            }
        }
    }

    /** 지금 한글을 조합하는 중인가 — 조합 중에는 Enter·화살표를 가로채지 않는다. */
    private fun isComposing(editable: Editable): Boolean = try {
        val start = BaseInputConnection.getComposingSpanStart(editable)
        val end = BaseInputConnection.getComposingSpanEnd(editable)
        start >= 0 && end > start
    } catch (t: Throwable) {
        false
    }

    private fun clearMentionState() {
        mentionAnchor = null
        mentionRoomId = ""
        mentionStart = 0
        mentionEnd = 0
        mentionQueryKey = ""
        mentionItems = emptyList()
        mentionIndex = 0
    }

    /** 팝업을 닫는다. [anchor]를 주면 그 입력창이 지금 팝업의 주인일 때만 닫는다. */
    private fun dismissMention(anchor: EditText? = null) {
        if (anchor != null && mentionAnchor !== anchor) return
        try {
            if (mentionPopup?.isShowing == true) mentionPopup?.dismiss()
        } catch (ignored: Throwable) {
            // already gone
        }
        clearMentionState()
    }

    /** 카드의 담당 업무 한 줄을 적는다(방별로 따로 저장). 대화방 제목줄도 같은 자리다. */
    private fun editRoomTask(roomId: String, label: String) {
        try {
            val input = EditText(this).apply {
                setText(tasks.get(roomId))
                hint = "예: 금콩 APK 빌드 확인"
                setSingleLine(false)
                maxLines = 3
                setPadding(dp(12), dp(10), dp(12), dp(10))
                textSize = 13f
            }
            AlertDialog.Builder(this)
                .setTitle("담당 업무 · " + label)
                .setView(input)
                .setPositiveButton("저장") { _, _ ->
                    tasks.put(roomId, input.text?.toString().orEmpty().trim())
                    persistTasks()
                    showTask(roomId)
                }
                .setNegativeButton("취소", null)
                .show()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "담당 업무 고치기", t)
            toastLong("담당 업무를 열지 못했습니다")
        }
    }

    /** 담당 업무 한 줄을 카드와 대화방 양쪽에 반영한다. */
    private fun showTask(roomId: String) {
        val text = WorkspaceText.taskText(tasks.get(roomId))
        roomCards[roomId]?.let { card -> renderTask(card, roomId) }
        if (activeRoomId == roomId) tvDetailTask.text = text
    }

    /**
     * 「+ 새 방」 — `GET /api/peers?v=2`로 초대할 세션을 고르고
     * `POST /api/rooms {kind: "chat"}`으로 만든다. 열쇠·세션이 없으면 그 이유를
     * 한 줄로 알려 주고, 아무것도 만들지 않는다.
     */
    private fun createRoomFlow() {
        if (Prefs.officeKey(this).isEmpty()) {
            toastLong("방 주인 열쇠가 없습니다 · 설정 3번에서 열쇠를 먼저 넣어 주세요")
            selectTab(Tab.SETTINGS)
            return
        }
        btnNewRoom.isEnabled = false
        showWorkspaceHint("초대할 세션 목록을 불러오는 중…")
        Bg.start("ws-peers") {
            val peers = try {
                OfficeClient.listPeers(applicationContext)
            } catch (t: Throwable) {
                CrashCatcher.note(applicationContext, "초대 목록", t)
                null
            }
            runOnUiThread {
                btnNewRoom.isEnabled = true
                showWorkspaceHint("")
                when {
                    peers == null -> toastLong("초대 목록을 받지 못했습니다 · 잠시 뒤 다시 시도해 주세요")
                    !peers.ok -> toastLong(peers.error ?: "초대 목록을 받지 못했습니다")
                    peers.list.isEmpty() ->
                        toastLong("지금 초대할 수 있는 세션이 없습니다 · 에이지트에서 에이전트 세션을 열어 두세요")
                    else -> showPeerChooser(peers.list)
                }
            }
        }
    }

    private fun showPeerChooser(peers: List<PeerInfo>) {
        try {
            val labels = peers.map { it.label }.toTypedArray()
            val checked = BooleanArray(peers.size)
            AlertDialog.Builder(this)
                .setTitle("새 방 · 초대할 세션 (1~10명)")
                .setMultiChoiceItems(labels, checked) { dialog, which, isChecked ->
                    if (isChecked && checked.count { it } >= 10) {
                        checked[which] = false
                        (dialog as? AlertDialog)?.listView?.setItemChecked(which, false)
                        toastLong("한 방에는 10명까지 초대할 수 있습니다")
                    } else {
                        checked[which] = isChecked
                    }
                }
                .setPositiveButton("만들기") { _, _ ->
                    val picked = peers.filterIndexed { i, _ -> checked[i] }
                    if (picked.isEmpty()) {
                        toastLong("초대할 세션을 한 명 이상 골라 주세요")
                    } else {
                        createRoom(picked)
                    }
                }
                .setNegativeButton("취소", null)
                .show()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "초대 고르기", t)
            toastLong("초대 목록을 보여 주지 못했습니다")
        }
    }

    private fun createRoom(picked: List<PeerInfo>) {
        showWorkspaceHint("방을 만드는 중…")
        Bg.start("ws-create") {
            val made = try {
                OfficeClient.createRoom(applicationContext, picked)
            } catch (t: Throwable) {
                CrashCatcher.note(applicationContext, "새 방 만들기", t)
                null
            }
            runOnUiThread {
                if (made == null) {
                    toastLong("방을 만들지 못했습니다 · 잠시 뒤 다시 시도해 주세요")
                    return@runOnUiThread
                }
                if (!made.ok) {
                    showWorkspaceHint("")
                    toastLong(made.error ?: "방을 만들지 못했습니다")
                    return@runOnUiThread
                }
                toastLong("새 방: " + made.title.ifEmpty { made.id })
                lastRoomListAt = 0L
                loadWorkspace()
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // ------------------------------------------------------------------ refresh

    private fun togglePause() {
        val nowPaused = !Prefs.isPaused(this)
        if (nowPaused) {
            Gate.pause(this)
            AgentEngine.stop("주인이 일시정지")
        } else {
            Gate.resume(this)
        }
        try {
            PhoneLinkAccessibilityService.instance?.overlayController()
                ?.setPetState(if (nowPaused) "paused" else "idle")
        } catch (t: Throwable) {
            CrashCatcher.note(this, "루미 상태", t)
        }
        refresh()
        Toast.makeText(
            this,
            if (nowPaused) "일시정지 — ▶를 누르면 바로 다시 해요" else "다시 시작합니다",
            Toast.LENGTH_SHORT
        ).show()
    }

    /** Never a reason to close the app: a broken read is recorded and skipped. */
    private fun refresh() {
        if (!viewsReady) return
        try {
            refreshNow()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "화면 갱신", t)
        }
    }

    private fun refreshNow() {
        val accessOn = PhoneLinkAccessibilityService.instance != null
        val overlayOn = Settings.canDrawOverlays(this)
        val paused = Prefs.isPaused(this)

        headerDot.setBackgroundResource(
            when {
                paused -> R.drawable.bg_dot_amber
                accessOn && overlayOn -> R.drawable.bg_dot_green
                else -> R.drawable.bg_dot_grey
            }
        )
        tvTitle.text = titleFor(tab)
        btnPause.text = if (paused) "▶" else "⏸"
        btnPause.setTextColor(
            ContextCompat.getColor(this, if (paused) R.color.primary else R.color.text)
        )
        btnPause.setBackgroundResource(if (paused) R.drawable.bg_pill_blue else R.drawable.bg_pill_soft)

        val cost = Usage.krwText(Prefs.usageTodayMicroUsd(this))
        tvCost.text = "오늘 $cost"

        // 펫을 꾹 눌러 놓아 둔 채 앱으로 돌아오면(틱마다·onResume마다) 「펫 산책」
        // 스위치를 실제 상태에 맞춘다.
        syncWalkSwitch()
        // 「금콩아」 스위치도 마찬가지다 — 권한을 거절했거나 서비스가 스스로 멈춰
        // 저장값이 꺼졌는데 스위치만 켜져 있는 어긋남을 여기서 바로 잡는다.
        syncWakeSwitch()

        btnBubble.text = if (Prefs.bubbleOn(this)) "루미 숨기기" else "루미 띄우기"
        btnMic.text = if (VoiceInput.permitted(this)) "🎤 마이크 허용됨" else "🎤 마이크 권한"
        btnOfficeWeb.text = if (Prefs.officeWeb(this)) "홈허브 웹 화면 끄기 (문제 확인용)" else "홈허브 웹 화면 켜기"
        tvHomehubStatus.text = homehubStatusText()
        // 원격 폰유즈 상태 줄은 WS 연결 여부가 바뀌므로 틱마다 갱신한다(같으면 그대로 둔다 — 글 선택이 풀리지 않게).
        val puText = phoneUseStatusText()
        if (tvPhoneUseStatus.text.toString() != puText) tvPhoneUseStatus.text = puText
        // 쿠팡 빈 리뷰 채우기 상태·버튼.
        val recipeText = CoupangReviewRecipe.statusLine()
        if (tvCoupangRecipeStatus.text.toString() != recipeText) tvCoupangRecipeStatus.text = recipeText
        btnCoupangRecipeStart.isEnabled = !CoupangReviewRecipe.isRunning()
        btnCoupangRecipeStop.isEnabled = CoupangReviewRecipe.isRunning()
        updateWorkspaceUsage()
        // 워크스페이스가 보이는 동안만 방의 새 글을 다시 물어본다 — 다른 탭에서
        // 몇 초마다 방 API를 부르지 않게.
        if (tab == Tab.WORKSPACE) {
            refreshRoomMessages(force = false)
            loadPickleQuotas(force = false)
        }

        val sb = StringBuilder()
        sb.append(if (paused) "⏸ 일시정지 — 헤더의 ▶로 다시 시작" else "● 활성 — 접근성이 켜져 있는 동안 계속 동작")
        sb.append("\n접근성: ").append(if (accessOn) "켜짐" else "꺼짐 — 설정에서 켜세요")
        sb.append(" · 다른 앱 위 표시: ").append(if (overlayOn) "허용" else "필요")
        sb.append("\n모델: ").append(Prefs.model(this))
        sb.append("\n태경비서실: ").append(
            if (Prefs.officeKey(this).isEmpty()) "열쇠 없음 — 3번에서 넣으세요" else "연동됨"
        )
        sb.append("\n홈허브 탭: ").append(Prefs.homehubWebUrl(this))
        sb.append("\n홈허브 릴레이: ").append(
            when {
                !Prefs.homehubRelayOn(this) -> "꺼짐 — 4번에서 켜면 명령을 받습니다"
                Prefs.homehubUrl(this).isBlank() || Prefs.homehubRelayKey(this).isEmpty() ->
                    "설정 부족 — 4번에서 주소·키를 넣으세요"
                else -> "켜짐 · " + Prefs.homehubRelayStatus(this).ifBlank { "곧 확인합니다" }
            }
        )
        sb.append("\n음성 입력: ").append(VoiceInput.stateText(this))
        val wakeState = when {
            !Prefs.wakeOn(this) -> "꺼짐"
            WakeWordService.isRunning() -> "「${WakeWord.DISPLAY}」 듣는 중"
            else -> "켜는 중… (앱을 열어 두면 바로 붙습니다)"
        }
        sb.append("\n호출어 대기: ").append(wakeState)
        sb.append(" · 홈 위젯 🎤는 스위치와 상관없이 한 번 듣습니다")
        if (CrashCatcher.safeMode(this)) sb.append("\n🛟 안전 모드 — 웹 화면을 빼고 열었습니다")
        tvStatus.text = sb.toString()

        val todayIn = Prefs.usageTodayIn(this)
        val todayOut = Prefs.usageTodayOut(this)
        val todayUsd = Prefs.usageTodayMicroUsd(this)
        val totalIn = Prefs.usageTotalIn(this)
        val totalOut = Prefs.usageTotalOut(this)
        val totalUsd = Prefs.usageTotalMicroUsd(this)
        tvUsage.text = "📊 Gemini API 사용량 · 예상 금액\n" +
            "오늘 · 입력 ${Usage.tokensText(todayIn)} · 출력 ${Usage.tokensText(todayOut)} 토큰\n" +
            "      ${Usage.usdText(todayUsd)} (약 ${Usage.krwText(todayUsd)})\n" +
            "누적 · 입력 ${Usage.tokensText(totalIn)} · 출력 ${Usage.tokensText(totalOut)} 토큰\n" +
            "      ${Usage.usdText(totalUsd)} (약 ${Usage.krwText(totalUsd)})\n" +
            "표시 금액은 공식 단가 기반 추정치(환율 1,400원/$) · 무료 티어라면 실제 과금은 0원입니다."

        val hist = FinanceGuard.history(this)
        tvGuard.text = "🛡 금융 가드 작동 중" +
            (if (FinanceGuard.recentlyBlocked()) " · 방금 차단됨" else "") +
            " · 은행·증권·카드·페이 앱은 읽지도 누르지도 않습니다"
        tvGuard.setTextColor(
            ContextCompat.getColor(
                this,
                if (FinanceGuard.recentlyBlocked()) R.color.danger else R.color.primary
            )
        )
        tvGuardLog.text = if (hist.isEmpty()) {
            "아직 차단한 기록이 없습니다. (최근 20건까지 이 폰에 저장)"
        } else {
            val head = "최근 차단 ${hist.size}건 · 최근 20건까지 저장\n"
            head + hist.take(10).joinToString("\n") { e -> "· " + e.line() }
        }

        // Only while the settings screen is open: the trace is long and the
        // owner may be selecting part of it.
        if (settingsPanel.visibility == View.VISIBLE) {
            tvCrash.text = CrashCatcher.text(this)
        }
    }

    /**
     * 「펫 산책」 스위치를 지금 실제로 걷는 상태에 맞춘다.
     *
     * 펫을 꾹 눌러 옮겨 두면 [Prefs.petPinned]가 서고 산책은 그 자리를 건드리지
     * 않는다. 그런데 스위치는 `petWalk`만 보여 주었기 때문에 켜진 채로 남았고,
     * 주인은 껐다 켜는 두 번의 손짓을 해야 산책이 돌아오는 것을 알 수 없었다.
     * 이제 스위치는 실제 상태([MainSwitches.petWalk])를 보여 주므로, 펫을 옮겨
     * 두고 돌아오면 꺼진 스위치를 한 번 탭하는 것으로 산책이 돌아온다.
     *
     * 스위치를 프로그램으로 바꾸는 동안에는 [binding]을 세워, 저장 리스너가 그
     * 값을 주인의 선택으로 오해하지 않게 한다(설정값 채우기와 같은 방식).
     */
    private fun syncWalkSwitch() {
        try {
            if (!viewsReady) return
            val walking = MainSwitches.petWalk(Prefs.petWalk(this), Prefs.petPinned(this))
            if (swPetWalk.isChecked == walking) return
            val wasBinding = binding
            binding = true
            try {
                swPetWalk.isChecked = walking
            } finally {
                binding = wasBinding
            }
        } catch (t: Throwable) {
            CrashCatcher.note(this, "산책 스위치 맞추기", t)
        }
    }

    /**
     * 「금콩아」 호출어 스위치를 지금 실제 상태([Prefs.wakeOn])에 맞춘다 (v4.2.2).
     *
     * 스위치를 켜 놓고 마이크 권한을 거절하면 `pendingWake`만 꺼져 스위치는 켜진
     * 채로 남았다 — 설정 화면을 닫았다 다시 열기 전까지, 주인은 듣고 있다고 믿는
     * 상태였다. 서비스가 연속 오류·권한 회수로 스스로 멈출 때도 같은 어긋남이 난다.
     * 이제 스위치는 저장값 하나만 따르므로([MainSwitches.wake]), 거절·자체 중지
     * 어느 쪽이든 다음 갱신(2초 틱·onResume·권한 콜백)에서 바로 꺼진다.
     *
     * 스위치를 프로그램으로 바꾸는 동안에는 [binding]을 세워, 저장 리스너가 그
     * 값을 주인의 선택으로 오해하지 않게 한다(산책 스위치·설정값 채우기와 같은 방식).
     */
    private fun syncWakeSwitch() {
        try {
            if (!viewsReady) return
            val on = MainSwitches.wake(Prefs.wakeOn(this), pendingWake)
            if (swWake.isChecked == on) return
            val wasBinding = binding
            binding = true
            try {
                swWake.isChecked = on
            } finally {
                binding = wasBinding
            }
        } catch (t: Throwable) {
            CrashCatcher.note(this, "호출어 스위치 맞추기", t)
        }
    }

    // ------------------------------------------------------------------ life

    override fun onResume() {
        super.onResume()
        CrashCatcher.noteHealthy(this)
        refresh()
        setCardOfficeActive(viewsReady && tab == Tab.WORKSPACE && activeRoomId == null)
        try {
            budgetTab?.onResume()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "가계부 되돌아옴", t)
        }
        ticker.removeCallbacks(tick)
        ticker.post(tick)
    }

    override fun onPause() {
        super.onPause()
        ticker.removeCallbacks(tick)
        // 카드 AI 오피스 WebView 를 쉬게 하고 쿠키를 저장한다(v5.0.6).
        try {
            setCardOfficeActive(false)
        } catch (ignored: Throwable) {
            // nothing to pause
        }
        // 가계부 웹 화면의 PIN 로그인 쿠키를 확실히 저장한다.
        try {
            budgetTab?.onPause()
        } catch (ignored: Throwable) {
            // nothing to save
        }
        // 화면을 떠날 때 그 순간의 초안을 한 번 더 남긴다(입력 중 키보드가
        // 사라지며 마지막 글자를 놓치는 경우까지).
        try {
            persistDrafts()
        } catch (ignored: Throwable) {
            // nothing to save
        }
    }

    /**
     * 폴드 접힘/펼침·태블릿 회전에서 앱을 다시 만들지 않고 열만 다시 나눈다.
     * 카드 뷰가 살아 있으니 입력창의 글과 포커스도 그대로다.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        try {
            dismissMention()
            applyColumns()
            applySidebarVisibility()
            onConfigurationChangedGems()
            // 회전·펼침은 높이를 크게 바꾼다 — 키보드로 오해한 상태를 처음으로 돌린다(v4.5.0).
            imeUp = false
            applyTabBar()
        } catch (t: Throwable) {
            CrashCatcher.note(this, "화면 너비 바뀜", t)
        }
    }

    override fun onDestroy() {
        dismissMention()
        ticker.removeCallbacks(tick)
        // 답하지 않은 웹 요청은 화면과 함께 닫는다 — 남겨 두면 웹이 그대로 멈춘다.
        pendingWebAudio?.let { denyWebPermission(it) }
        pendingWebAudio = null
        closePendingFileChooser()
        // 홈허브·NORR 웹의 음성 다리와 마이크 점유도 화면과 함께 정리한다(v4.5.0).
        MicYield.release(MicYield.OWNER_HOMEHUB)
        releaseWebTts()
        try {
            authDialog?.dismiss()
        } catch (ignored: Throwable) {
            // already gone
        }
        authDialog = null
        authHandler?.let { cancelAuth(it) }
        authHandler = null
        try {
            budgetTab?.destroy()
            budgetTab = null
        } catch (ignored: Throwable) {
            // already gone
        }
        // 방 카드마다 만든 AI 오피스 WebView 도 화면과 함께 정리한다(v5.0.6).
        try {
            for (card in roomCards.values) releaseCardWeb(card)
            roomCards.clear()
        } catch (ignored: Throwable) {
            // already gone
        }
        try {
            val w = web
            web = null
            if (w != null) {
                try {
                    webHost.removeView(w)
                } catch (ignored: Throwable) {
                    // already detached
                }
                try {
                    w.stopLoading()
                    w.loadUrl("about:blank")
                    w.destroy()
                } catch (ignored: Throwable) {
                    // the renderer is already gone
                }
            }
        } catch (ignored: Throwable) {
            // nothing to clean
        }
        super.onDestroy()
    }

    @Deprecated("The home hub is a WebView, so back must walk its history first.")
    override fun onBackPressed() {
        try {
            if (viewsReady && tab == Tab.BUDGET) {
                // 가계부 화면의 이전 페이지가 있으면 먼저 뒤로, 없으면 홈허브 탭으로.
                if (budgetTab?.goBack() == true) return
                selectTab(Tab.HOMEHUB)
                return
            }
            if (viewsReady && tab != Tab.HOMEHUB) {
                selectTab(Tab.HOMEHUB)
                return
            }
            val w = web
            if (w != null && w.canGoBack()) {
                w.goBack()
                return
            }
        } catch (t: Throwable) {
            CrashCatcher.note(this, "뒤로 가기", t)
        }
        super.onBackPressed()
    }
}
