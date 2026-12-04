package com.nejuni.umes

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.content.pm.verify.domain.DomainVerificationUserState
import android.graphics.Bitmap
import android.net.Uri
import android.os.Message
import android.view.View
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebViewRenderProcess
import android.webkit.WebViewRenderProcessClient
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** Creates and configures the WebViews of one screen. */
class WebFactory(private val activity: MainActivity) {
    private val app = activity.application as App
    private var spare: WebView? = null
    private var privateReady = false

    val canBrowsePrivately: Boolean
        get() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    /** Starts the engine early, as soon as the user begins to type. */
    fun warm() {
        if (spare == null) spare = WebView(activity)
    }

    fun release() {
        spare?.destroy()
        spare = null
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    fun create(tab: Tab): WebView {
        val web = if (tab.private) {
            WebView(activity).also { usePrivateProfile(it) }
        } else {
            spare?.also { spare = null } ?: WebView(activity)
        }
        web.settings.apply {
            javaScriptEnabled = app.prefs.javascript
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = app.prefs.videoNeedsTap
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            if (tab.private) cacheMode = WebSettings.LOAD_NO_CACHE
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            androidx.webkit.WebSettingsCompat.setAlgorithmicDarkeningAllowed(web.settings, true)
        }
        applyDesktop(web, tab.desktop)
        web.webViewClient = client(tab)
        web.webChromeClient = chrome(tab)
        web.webViewRenderProcessClient = watchdog()
        web.setDownloadListener { url, agent, disposition, type, _ ->
            activity.download(tab, url, agent, disposition, type)
        }
        web.setOnLongClickListener { activity.longPress(tab, web) }
        web.setOnTouchListener { _, _ ->
            activity.uncover(tab)
            false
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(web, Scripts.BRIDGE, setOf("*")) { _, message, _, mainFrame, reply ->
                val text = message.data ?: return@addWebMessageListener
                when {
                    text == "play" -> app.tabs.mediaChanged(tab, reply, true)
                    text == "quiet" -> app.tabs.mediaChanged(tab, reply, false)
                }
            }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(web, Scripts.MEDIA, setOf("*"))
            WebViewCompat.addDocumentStartJavaScript(web, Scripts.TYPING, setOf("*"))
        }
        return web
    }

    fun applyDesktop(web: WebView, desktop: Boolean) {
        val mobile = WebSettings.getDefaultUserAgent(activity)
        web.settings.userAgentString = if (desktop) {
            mobile.replace(Regex("\\(Linux;[^)]*\\)"), "(X11; Linux x86_64)").replace(" Mobile ", " ")
        } else {
            mobile
        }
    }

    private fun usePrivateProfile(web: WebView) {
        if (!canBrowsePrivately) return
        if (!privateReady) {
            // Remove anything an earlier run left behind.
            try {
                ProfileStore.getInstance().deleteProfile(PRIVATE)
            } catch (e: IllegalStateException) {
                forgetPrivate()
            }
            privateReady = true
        }
        ProfileStore.getInstance().getOrCreateProfile(PRIVATE)
        WebViewCompat.setProfile(web, PRIVATE)
    }

    fun forgetPrivate() {
        if (!canBrowsePrivately) return
        val profile = ProfileStore.getInstance().getProfile(PRIVATE) ?: return
        profile.cookieManager.removeAllCookies(null)
        profile.webStorage.deleteAllData()
        profile.geolocationPermissions.clearAll()
    }

    private fun client(tab: Tab) = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val scheme = request.url.scheme?.lowercase()
            if (scheme in listOf("http", "https", "about", "data", "blob", "javascript")) {
                if (request.isForMainFrame && request.hasGesture() && app.prefs.allowAppLinks &&
                    scheme in listOf("http", "https") && openInLinkedApp(request.url)) return true
                return false
            }
            if (request.isForMainFrame && request.hasGesture()) openOutside(view, request.url)
            return true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            tab.loading = true
            tab.failed = false
            tab.onCall = false
            tab.playingFrames.clear()
            tab.url = if (url == "about:blank") tab.url else url
            activity.refresh(tab)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            if (url != "about:blank") tab.url = url
            activity.refresh(tab)
        }

        override fun onPageCommitVisible(view: WebView, url: String) {
            view.postDelayed({ activity.uncover(tab) }, 300)
        }

        override fun onPageFinished(view: WebView, url: String) {
            tab.loading = false
            app.tabs.turns.finished(tab.id)
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                view.evaluateJavascript(Scripts.MEDIA, null)
                view.evaluateJavascript(Scripts.TYPING, null)
            }
            tab.kept?.let { kept ->
                view.evaluateJavascript(
                    Scripts.restorePlace(
                        kept.optDouble("x", 0.0), kept.optDouble("y", 0.0),
                        if (kept.isNull("inner")) null else kept.optString("inner"),
                        kept.optDouble("innerTop", 0.0),
                    ),
                    null,
                )
            }
            tab.kept = null
            tab.restoreHandler?.remove()
            tab.restoreHandler = null
            if (!tab.failed) {
                tab.dnsTries = 0
                if (!tab.private && url.startsWith("http")) app.library.history.add(url, view.title.orEmpty())
            }
            activity.refresh(tab)
            app.tabs.save()
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return
            tab.failed = true
            if (error.errorCode == WebViewClient.ERROR_HOST_LOOKUP && tab.dnsTries < DNS_DELAYS.size) {
                val delay = DNS_DELAYS[tab.dnsTries++]
                val url = request.url.toString()
                view.postDelayed({
                    if (tab.web === view && tab.failed && tab.id == app.tabs.currentId) view.loadUrl(url)
                }, delay)
            }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            app.tabs.rendererGone(view)
            return true
        }
    }

    private fun chrome(tab: Tab) = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            tab.progress = newProgress
            if (newProgress > 10) app.tabs.turns.started(tab.id)
            activity.refresh(tab)
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            tab.title = title.orEmpty()
            activity.refresh(tab)
        }

        override fun onReceivedIcon(view: WebView, icon: Bitmap) {
            val host = Tabs.hostOf(tab.url)
            if (host.isNotEmpty()) app.tabs.icons.put(host, icon)
        }

        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            val allowed = Tabs.siteOf(tab.url) in app.prefs.popupAllowedSites
            if (!isUserGesture && app.prefs.blockPopups && !allowed) {
                activity.popupBlocked(tab)
                return false
            }
            val child = app.tabs.popup(tab) ?: return false
            (resultMsg.obj as WebView.WebViewTransport).webView = child
            resultMsg.sendToTarget()
            return true
        }

        override fun onCloseWindow(window: WebView) {
            app.tabs.byWeb(window)?.let { app.tabs.close(it) }
        }

        override fun onShowFileChooser(
            webView: WebView,
            filePathCallback: ValueCallback<Array<Uri>>,
            fileChooserParams: WebChromeClient.FileChooserParams,
        ): Boolean = activity.chooseFiles(tab, filePathCallback, fileChooserParams)

        override fun onPermissionRequest(request: PermissionRequest) = activity.askMedia(tab, request)

        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) =
            activity.askLocation(tab, origin, callback)

        override fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback) = activity.enterFullscreen(view, callback)

        override fun onHideCustomView() = activity.leaveFullscreen()
    }

    private fun watchdog() = object : WebViewRenderProcessClient() {
        private var asking = false

        override fun onRenderProcessUnresponsive(view: WebView, renderer: WebViewRenderProcess?) {
            if (asking || renderer == null) return
            asking = true
            activity.pageStuck({ renderer.terminate() }, { asking = false })
        }

        override fun onRenderProcessResponsive(view: WebView, renderer: WebViewRenderProcess?) {
            asking = false
        }
    }

    private fun openInLinkedApp(uri: Uri): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val host = uri.host ?: return false
        val handlers = activity.packageManager.queryIntentActivities(intent, 0)
        val handler = handlers.firstOrNull { info ->
            val packageName = info.activityInfo.packageName
            if (packageName == activity.packageName) return@firstOrNull false
            val state = try {
                activity.getSystemService(android.content.pm.verify.domain.DomainVerificationManager::class.java)
                    .getDomainVerificationUserState(packageName)?.hostToStateMap?.get(host)
            } catch (_: Exception) { null }
            state == DomainVerificationUserState.DOMAIN_STATE_VERIFIED || state == DomainVerificationUserState.DOMAIN_STATE_SELECTED
        } ?: return false
        return try {
            intent.setPackage(handler.activityInfo.packageName)
            activity.startActivity(intent)
            true
        } catch (_: Exception) { false }
    }

    /** Hands tel:, mailto:, intent: and app links to other apps. */
    private fun openOutside(view: WebView, uri: Uri) {
        val intent = try {
            if (uri.scheme == "intent") Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
            else Intent(Intent.ACTION_VIEW, uri)
        } catch (e: Exception) {
            return
        }
        // A page must not choose which component of which app receives this.
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        intent.component = null
        intent.selector = null
        try { activity.startActivity(intent) } catch (_: Exception) {
            val fallback = intent.getStringExtra("browser_fallback_url")
            if (fallback != null && fallback.startsWith("http")) view.loadUrl(fallback)
        }
    }

    private companion object {
        const val PRIVATE = "private"
        val DNS_DELAYS = longArrayOf(1000, 3000, 8000)
    }
}
