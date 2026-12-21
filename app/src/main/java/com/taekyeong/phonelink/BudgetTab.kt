package com.taekyeong.phonelink

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import android.app.DownloadManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * 「태리 가계부」 탭 (v5.0.0).
 *
 * `TAEKYEONG0425/Taeri_budget` 의 안드로이드 앱에서 WebView 부분을 이 앱의 탭으로
 * 옮긴 것이다. 웹앱의 CSV 업로드(`onShowFileChooser`)·JSON 내보내기(다운로드)·
 * PIN 로그인 쿠키를 그대로 지원하고, 서버가 `BUDGET_TOKEN`으로 잠겨 있을 때를 위해
 * 같은 origin의 `/api/…` 요청에만 `Authorization: Bearer` 헤더를 붙이는 문서 시작
 * 스크립트([BudgetWeb.authScript])를 심는다.
 *
 * WebView 는 홈허브처럼 코드가 만든다 — 화면을 만들다 죽어도 앱 전체가 같이 죽지 않게.
 */
class BudgetTab(
    private val activity: MainActivity,
    private val host: FrameLayout,
    private val statusView: TextView,
    private val onTitle: (String) -> Unit,
) {
    private val store = BudgetPrefsStore(activity)
    private var web: WebView? = null
    private var loadedUrl: String = ""
    private var lastError: String = ""
    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null
    private var docScript: ScriptHandler? = null
    private var docScriptToken: String = ""
    private var docScriptOrigin: String = ""

    @Volatile
    private var flushing = false

    /** 웹앱의 CSV 파일 선택 창 — ActivityResultLauncher 는 STARTED 전인 onCreate 에서 만든다. */
    private val filePicker = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val callback = pendingFileCallback
        pendingFileCallback = null
        if (callback == null) return@registerForActivityResult
        if (result.resultCode != android.app.Activity.RESULT_OK) {
            callback.onReceiveValue(null)
            return@registerForActivityResult
        }
        val data = result.data
        val uris = ArrayList<Uri>()
        val clip = data?.clipData
        if (clip != null) {
            for (index in 0 until clip.itemCount) {
                clip.getItemAt(index).uri?.let { uris.add(it) }
            }
        } else {
            data?.data?.let { uris.add(it) }
        }
        callback.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
    }

    // ------------------------------------------------------------------ 열기 / 닫기

    /** 가계부 탭이 열릴 때 부른다. 필요한 WebView 를 만들고 서버 주소를 연다. */
    fun open(force: Boolean = false) {
        try {
            updateStatus()
            val w = ensureWeb()
            if (w == null) {
                statusView.text = "가계부 화면을 열 수 없습니다"
                return
            }
            val settings = BudgetSettings.load(store)
            val base = settings.baseUrl
            if (BudgetWeb.originOf(base) == null) {
                toast("가계부 주소가 올바르지 않습니다 · ⚙ 가계부 설정에서 확인해 주세요")
                return
            }
            applyTokenScript(w, base, settings.token)
            if (!force && loadedUrl == base && w.url != null && w.url != "about:blank") return
            loadedUrl = base
            lastError = ""
            try {
                w.loadUrl(base)
            } catch (t: Throwable) {
                CrashCatcher.note(activity, "가계부 주소 열기", t)
                onTitle(activity.getString(R.string.budget_title) + " 연결 안 됨")
            }
        } catch (t: Throwable) {
            CrashCatcher.note(activity, "가계부 탭 열기", t)
        }
    }

    /** 가계부 설정에서 저장한 뒤 — 새 주소·토큰으로 다시 연다. */
    fun reloadFromSettings() {
        try {
            val w = web
            if (w != null) removeTokenScript(w)
            loadedUrl = ""
            lastError = ""
            open(force = true)
            updateStatus()
            flushInBackground(notify = true)
        } catch (t: Throwable) {
            CrashCatcher.note(activity, "가계부 다시 열기", t)
        }
    }

    fun goBack(): Boolean {
        val w = web ?: return false
        return try {
            if (w.canGoBack()) {
                w.goBack()
                true
            } else false
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * v5.0.4 — ↻ 버튼. WebView HTTP 캐시에 묶이지 않게 `clearCache(false)` 뒤 지금 보고 있는
     * 주소를 다시 불러온다(`reload()`). 주소가 아직 없으면 서버 기본 주소로 연다.
     * 짧은 토스트로 새로고침 여부를 바로 알려 준다.
     */
    fun refreshFromButton() {
        try {
            val w = ensureWeb()
            if (w == null) {
                toast("가계부 화면을 열 수 없습니다")
                return
            }
            val settings = BudgetSettings.load(store)
            val base = settings.baseUrl
            if (BudgetWeb.originOf(base) == null) {
                toast("가계부 주소가 올바르지 않습니다 · ⚙ 가계부 설정에서 확인해 주세요")
                return
            }
            applyTokenScript(w, base, settings.token)
            loadedUrl = base
            lastError = ""
            try {
                w.clearCache(false)
            } catch (t: Throwable) {
                CrashCatcher.note(activity, "가계부 캐시 지우기", t)
            }
            val current = w.url?.takeIf { it.startsWith("http") && BudgetWeb.sameSite(it, base) }
            if (current != null) w.reload() else w.loadUrl(base)
            toast("가계부를 새로고침합니다")
        } catch (t: Throwable) {
            CrashCatcher.note(activity, "가계부 새로 고침", t)
            toast("가계부를 새로고침하지 못했습니다")
        }
    }

    fun openSettings() {
        try {
            BudgetSettingsDialog(activity) { reloadFromSettings() }.show()
        } catch (t: Throwable) {
            CrashCatcher.note(activity, "가계부 설정 열기", t)
            toast("가계부 설정을 열지 못했습니다")
        }
    }

    fun onResume() {
        updateStatus()
        flushInBackground(notify = true)
    }

    fun onPause() {
        try {
            CookieManager.getInstance().flush()
        } catch (ignored: Throwable) {
            // 쿠키 저장은 다음 기회에
        }
    }

    fun destroy() {
        try {
            pendingFileCallback?.onReceiveValue(null)
        } catch (ignored: Throwable) {
            // already gone
        }
        pendingFileCallback = null
        val w = web
        web = null
        docScript = null
        docScriptToken = ""
        docScriptOrigin = ""
        loadedUrl = ""
        if (w != null) {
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
    }

    /** 결제 알림 접근·전송 대기 상태를 위 얇은 줄에 보여 준다. */
    fun updateStatus() {
        try {
            val granted = BudgetNotificationAccess.isGranted(activity)
            val pending = BudgetPendingQueue(store).size()
            statusView.text = BudgetWeb.statusText(granted, pending)
        } catch (t: Throwable) {
            statusView.text = activity.getString(R.string.budget_status_default)
        }
    }

    // ------------------------------------------------------------------ WebView

    private fun ensureWeb(): WebView? {
        web?.let { return it }
        val made = try {
            WebView(activity)
        } catch (t: Throwable) {
            CrashCatcher.note(activity, "가계부 WebView 만들기", t)
            return null
        }
        return try {
            configure(made)
            host.addView(
                made,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            web = made
            made
        } catch (t: Throwable) {
            CrashCatcher.note(activity, "가계부 WebView 설정", t)
            try {
                (made.parent as? ViewGroup)?.removeView(made)
                made.destroy()
            } catch (ignored: Throwable) {
                // already gone
            }
            null
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure(w: WebView) {
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = false
            allowContentAccess = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = true
            cacheMode = WebSettings.LOAD_DEFAULT
            loadWithOverviewMode = true
            useWideViewPort = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            try {
                userAgentString = userAgentString + " GeumkongBudget/" + LinkongVersion.NAME
            } catch (ignored: Throwable) {
                // UA 를 못 붙여도 화면은 연다
            }
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(w, false)
        }

        w.setBackgroundColor(0xFFFFFFFF.toInt())
        w.isVerticalScrollBarEnabled = true

        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url.toString()
                if (BudgetWeb.blockedScheme(u)) {
                    toast("이 주소는 가계부 화면에서 열지 않습니다")
                    return true
                }
                val base = BudgetSettings.load(store).baseUrl
                if (BudgetWeb.sameSite(u, base)) return false
                // 다른 사이트는 외부 브라우저로 — 가계부 세션(쿠키)을 들고 가지 않는다.
                return try {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, request.url))
                    true
                } catch (t: Throwable) {
                    true
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                lastError = ""
                onTitle(activity.getString(R.string.budget_title))
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame != true) return
                onTitle(activity.getString(R.string.budget_title) + " 연결 안 됨")
                val message = "가계부 서버에 닿지 않았어요 — 서버가 켜져 있는지, 주소가 맞는지 확인해 주세요."
                if (message != lastError) {
                    lastError = message
                    toast(message)
                }
            }
        }

        w.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?,
            ): Boolean {
                pendingFileCallback?.onReceiveValue(null)
                pendingFileCallback = filePathCallback
                val intent = runCatching { fileChooserParams?.createIntent() }.getOrNull()
                    ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                return runCatching {
                    filePicker.launch(intent)
                    true
                }.getOrElse {
                    pendingFileCallback = null
                    filePathCallback?.onReceiveValue(null)
                    false
                }
            }
        }

        w.setDownloadListener(DownloadListener { url, _, contentDisposition, mimeType, _ ->
            download(url, contentDisposition, mimeType)
        })
    }

    /**
     * 문서 시작 스크립트 — BUDGET_TOKEN 이 있을 때만, 가계부 서버 origin 의 페이지에만
     * 심는다. 주소나 토큰이 바뀌면 이전 스크립트를 지우고 새로 심는다.
     */
    private fun applyTokenScript(w: WebView, base: String, token: String) {
        val origin = BudgetWeb.originOf(base) ?: return
        if (docScript != null && docScriptToken == token && docScriptOrigin == origin) return
        removeTokenScript(w)
        val script = BudgetWeb.authScript(token)
        if (script.isBlank()) return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            CrashCatcher.note(activity, "가계부 토큰 스크립트", IllegalStateException("DOCUMENT_START_SCRIPT 미지원"))
            return
        }
        try {
            docScript = WebViewCompat.addDocumentStartJavaScript(w, script, setOf(origin))
            docScriptToken = token
            docScriptOrigin = origin
        } catch (t: Throwable) {
            docScript = null
            docScriptToken = ""
            docScriptOrigin = ""
            CrashCatcher.note(activity, "가계부 토큰 스크립트", t)
        }
    }

    private fun removeTokenScript(w: WebView) {
        val handler = docScript ?: return
        docScript = null
        docScriptToken = ""
        docScriptOrigin = ""
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        try {
            handler.remove()
        } catch (ignored: Throwable) {
            // 이미 없어진 스크립트면 그만이다
        }
    }

    private fun download(url: String, contentDisposition: String?, mimeType: String?) {
        if (url.startsWith("blob:") || url.startsWith("data:")) {
            toast("이 파일은 브라우저에서 열어야 내려받을 수 있어요")
            return
        }
        val settings = BudgetSettings.load(store)
        if (!BudgetWeb.sameSite(url, settings.baseUrl)) {
            toast("가계부 서버의 파일만 내려받을 수 있어요")
            return
        }
        val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
        try {
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setTitle(name)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                if (!mimeType.isNullOrBlank()) setMimeType(mimeType)
                CookieManager.getInstance().getCookie(url)?.takeIf { it.isNotBlank() }?.let {
                    addRequestHeader("Cookie", it)
                }
                if (settings.token.isNotBlank()) {
                    addRequestHeader("Authorization", "Bearer ${settings.token}")
                }
            }
            val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            manager.enqueue(request)
            toast("다운로드를 시작했어요 — 다운로드 폴더를 확인해 주세요")
        } catch (e: Exception) {
            toast("다운로드에 실패했어요: ${e.javaClass.simpleName}")
        }
    }

    private fun flushInBackground(notify: Boolean) {
        if (flushing) return
        flushing = true
        Thread {
            var sent = 0
            try {
                val report = BudgetPipeline.flush(activity.applicationContext)
                sent = report.sent
            } catch (t: Throwable) {
                CrashCatcher.note(activity.applicationContext, "가계부 알림 재전송", t)
            } finally {
                flushing = false
                activity.runOnUiThread {
                    updateStatus()
                    if (sent > 0 && notify) toast("결제 알림 ${sent}건을 가계부에 넣었어요")
                }
            }
        }.start()
    }

    private fun toast(message: String) {
        try {
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
        } catch (ignored: Throwable) {
            // 화면이 이미 닫혔으면 토스트도 없다
        }
    }
}
