package com.nejuni.umes

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import com.nejuni.umes.core.Address
import com.nejuni.umes.core.Pressure

class MainActivity : Activity(), Host {
    override lateinit var web: WebFactory
    private lateinit var app: App
    private lateinit var menus: Menus

    private lateinit var root: FrameLayout
    private lateinit var column: LinearLayout
    private lateinit var pageArea: FrameLayout
    private lateinit var cover: ImageView
    private lateinit var startPage: ScrollView
    private lateinit var startList: LinearLayout
    private lateinit var crashPage: LinearLayout
    private lateinit var progress: ProgressBar
    private lateinit var address: EditText
    private lateinit var backButton: TextView
    private lateinit var forwardButton: TextView
    private lateinit var tabsButton: TextView
    private lateinit var findBar: LinearLayout
    private lateinit var groupBar: LinearLayout
    private lateinit var groupScroll: HorizontalScrollView
    private lateinit var findField: EditText

    private var coverTab = 0
    private var fullscreen: View? = null
    private var fullscreenDone: WebChromeClient.CustomViewCallback? = null
    private var files: ValueCallback<Array<Uri>>? = null
    private var filesTab: Tab? = null
    private var permissionResult: ((Boolean) -> Unit)? = null
    private var lastPopupNotice = 0L

    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            runOnUiThread {
                val tab = app.tabs.current ?: return@runOnUiThread
                if (tab.failed && tab.dnsTries > 0) {
                    tab.dnsTries = 0
                    tab.web?.loadUrl(tab.url)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = application as App
        web = WebFactory(this)
        menus = Menus(this)
        build()
        setContentView(root)
        app.tabs.host = this
        app.tabs.start()
        if (savedInstanceState == null) handle(intent)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }
        }
    }

    // Layout

    fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    fun label(text: String, size: Float, color: Int) = TextView(this).also {
        it.text = text
        it.setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        it.setTextColor(getColor(color))
        it.maxLines = 1
        it.ellipsize = android.text.TextUtils.TruncateAt.END
    }

    fun button(text: String, action: () -> Unit) = label(text, 18f, R.color.text).also {
        it.gravity = Gravity.CENTER
        it.minWidth = dp(44)
        it.minHeight = dp(48)
        it.setPadding(dp(8), 0, dp(8), 0)
        val ripple = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)
        it.setBackgroundResource(ripple.resourceId)
        it.setOnClickListener { _ -> action() }
    }

    private fun field(hint: String) = EditText(this).apply {
        this.hint = hint
        isSingleLine = true
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        setTextColor(getColor(R.color.text))
        setHintTextColor(getColor(R.color.muted))
        backgroundTintList = ColorStateList.valueOf(getColor(R.color.accent))
    }

    private fun fill() = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    private fun wide(height: Int = ViewGroup.LayoutParams.WRAP_CONTENT) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height)
    private fun grow() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

    private fun build() {
        root = FrameLayout(this)
        column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        findBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        findField = field("Find in page")
        findField.imeOptions = EditorInfo.IME_ACTION_SEARCH
        findField.setOnEditorActionListener { _, _, _ ->
            app.tabs.current?.web?.findAllAsync(findField.text.toString())
            true
        }
        findBar.addView(findField, grow())
        findBar.addView(button("↑") { app.tabs.current?.web?.findNext(false) })
        findBar.addView(button("↓") { app.tabs.current?.web?.findNext(true) })
        findBar.addView(button("✕") { hideFind() })

        pageArea = FrameLayout(this).apply { setBackgroundColor(getColor(R.color.bg)) }
        startList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(72), dp(24), dp(24))
        }
        startPage = ScrollView(this).apply {
            setBackgroundColor(getColor(R.color.bg))
            addView(startList)
        }
        cover = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_START
            adjustViewBounds = false
            setBackgroundColor(getColor(R.color.bg))
            visibility = View.GONE
        }
        crashPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(getColor(R.color.bg))
            visibility = View.GONE
            addView(label("This page keeps crashing.", 18f, R.color.text))
            addView(button("Try again") {
                app.tabs.current?.let {
                    it.crashes.clear()
                    it.failed = false
                    app.tabs.show(it)
                }
            })
        }
        pageArea.addView(startPage, fill())
        pageArea.addView(cover, fill())
        pageArea.addView(crashPage, fill())

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(getColor(R.color.accent))
        }

        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(getColor(R.color.bar))
        }
        backButton = button("‹") { app.tabs.current?.web?.goBack() }
        forwardButton = button("›") { app.tabs.current?.web?.goForward() }
        backButton.textSize = 28f
        forwardButton.textSize = 28f
        address = field("Search or type address").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setSelectAllOnFocus(true)
            setOnEditorActionListener { _, action, event ->
                if (action == EditorInfo.IME_ACTION_GO || event?.keyCode == KeyEvent.KEYCODE_ENTER) {
                    Address.resolve(text.toString(), app.prefs.searchTemplate)?.let { go(it) }
                    true
                } else {
                    false
                }
            }
            setOnFocusChangeListener { _, focused ->
                if (focused) web.warm() else app.tabs.current?.let { showAddress(it) }
            }
        }
        tabsButton = button("1") { menus.tabList() }
        val menuButton = button("⋮") {}
        menuButton.setOnClickListener { menus.main(it) }
        bar.addView(backButton)
        bar.addView(forwardButton)
        bar.addView(address, grow())
        bar.addView(tabsButton)
        bar.addView(menuButton)

        column.addView(findBar, wide())
        column.addView(pageArea, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        column.addView(progress, wide(dp(3)))
        groupBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        groupScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(groupBar) }
        column.addView(groupScroll, wide())
        column.addView(bar, wide())
        root.addView(column, fill())

        // Android 15 and later draw edge to edge, so make room for the system bars and keyboard.
        root.setOnApplyWindowInsetsListener { _, insets ->
            val types = WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout()
            val space = insets.getInsets(types)
            column.setPadding(space.left, space.top, space.right, space.bottom)
            insets
        }
    }

    private fun showStartPage() {
        startList.removeAllViews()
        startList.addView(label("umes", 44f, R.color.accent))
        app.library.bookmarks.all().take(30).forEach { entry ->
            startList.addView(label(entry.title.ifBlank { entry.url }, 16f, R.color.text).apply {
                setPadding(0, dp(14), 0, dp(2))
                setOnClickListener { go(entry.url) }
            })
        }
    }

    // Host

    override fun attach(tab: Tab, restoring: Boolean) {
        val view = tab.web ?: return
        (0 until pageArea.childCount).map { pageArea.getChildAt(it) }
            .filterIsInstance<WebView>()
            .filter { it !== view && app.tabs.byWeb(it)?.onCall != true }
            .forEach { pageArea.removeView(it) }
        if (view.parent !== pageArea) {
            (view.parent as? ViewGroup)?.removeView(view)
            pageArea.addView(view, 0, fill())
        }
        view.visibility = View.VISIBLE
        view.bringToFront()
        // Keep the overlays above the page.
        startPage.visibility = View.GONE
        crashPage.visibility = View.GONE
        cover.bringToFront()
        crashPage.bringToFront()
        if (restoring) showCover(tab) else hideCover()
    }

    override fun detach(web: WebView) {
        if (web.parent === pageArea) pageArea.removeView(web)
    }

    override fun showBlank(tab: Tab) {
        hideCover()
        crashPage.visibility = View.GONE
        showStartPage()
        startPage.visibility = View.VISIBLE
        startPage.bringToFront()
    }

    private fun showCover(tab: Tab) {
        val bitmap = tab.shotBitmap ?: tab.shotFile?.let { BitmapFactory.decodeFile(it.path) } ?: return
        coverTab = tab.id
        cover.animate().cancel()
        cover.alpha = 1f
        cover.setImageBitmap(bitmap)
        cover.scaleType = ImageView.ScaleType.CENTER_CROP
        cover.visibility = View.VISIBLE
        cover.postDelayed({ uncover(tab) }, 8000)
    }

    private fun hideCover() {
        coverTab = 0
        cover.animate().cancel()
        cover.visibility = View.GONE
        cover.setImageDrawable(null)
    }

    override fun uncover(tab: Tab) {
        if (coverTab != tab.id) return
        coverTab = 0
        val time = if (Power.short(this)) 80L else 160L
        cover.animate().alpha(0f).setDuration(time).withEndAction { hideCover() }
    }

    override fun showCrash(tab: Tab) {
        hideCover()
        startPage.visibility = View.GONE
        crashPage.visibility = View.VISIBLE
        crashPage.bringToFront()
        refresh(tab)
    }

    override fun refresh(tab: Tab) {
        tabsButton.text = "[${app.tabs.list.size}]"
        refreshGroupBar()
        if (tab.id != app.tabs.currentId) return
        if (!address.hasFocus()) showAddress(tab)
        progress.progress = tab.progress
        progress.visibility = if (tab.loading) View.VISIBLE else View.INVISIBLE
        backButton.alpha = if (tab.web?.canGoBack() == true) 1f else 0.35f
        forwardButton.alpha = if (tab.web?.canGoForward() == true) 1f else 0.35f
    }

    private fun refreshGroupBar() {
        if (!::groupBar.isInitialized) return
        groupBar.removeAllViews()
        val enabled = app.prefs.tabGroups && app.prefs.groupsBar && app.tabs.list.isNotEmpty()
        groupScroll.visibility = if (enabled) View.VISIBLE else View.GONE
        if (!enabled) return
        val current = app.tabs.current ?: return
        groupBar.addView(label(current.group, 12f, R.color.muted).apply { setPadding(dp(8), 0, dp(8), 0) })
        app.tabs.list.filter { it.group == current.group }.forEach { tab ->
            val chip = button(tab.title.ifBlank { tab.url.ifBlank { "New tab" } }) { app.tabs.show(tab) }
            chip.maxWidth = dp(112)
            chip.textSize = 13f
            chip.alpha = if (tab.id == current.id) 1f else 0.65f
            chip.setOnLongClickListener {
                AlertDialog.Builder(this).setItems(arrayOf("Close tab", "Move to group")) { _, which ->
                    if (which == 0) app.tabs.close(tab) else chooseTabGroup(tab)
                }.show()
                true
            }
            groupBar.addView(chip)
        }
        groupBar.addView(button("+") { app.tabs.newTab(group = current.group) })
        groupBar.addView(button("▦") { chooseGroup() })
    }

    private fun chooseGroup() {
        val groups = (app.tabs.list.map { it.group } + "Default").distinct().sorted()
        AlertDialog.Builder(this).setTitle("Tab groups").setItems((groups + "New group…").toTypedArray()) { _, which ->
            if (which == groups.size) {
                val input = EditText(this).apply { hint = "Group name" }
                AlertDialog.Builder(this).setTitle("New tab group").setView(input)
                    .setPositiveButton("Create") { _, _ ->
                        val name = input.text.toString().trim().take(40).ifBlank { "Group ${groups.size + 1}" }
                        app.tabs.newTab(group = name)
                    }.setNegativeButton("Cancel", null).show()
            } else app.tabs.list.firstOrNull { it.group == groups[which] }?.let { app.tabs.show(it) }
        }.show()
    }

    private fun chooseTabGroup(tab: Tab) {
        val groups = (app.tabs.list.map { it.group } + "Default").distinct().sorted()
        AlertDialog.Builder(this).setTitle("Move tab to group").setItems((groups + "New group…").toTypedArray()) { _, which ->
            if (which == groups.size) {
                val input = EditText(this).apply { hint = "Group name" }
                AlertDialog.Builder(this).setTitle("New tab group").setView(input)
                    .setPositiveButton("Move") { _, _ -> tab.group = input.text.toString().trim().take(40).ifBlank { "Group ${groups.size + 1}" }; app.tabs.save(); refreshGroupBar() }
                    .setNegativeButton("Cancel", null).show()
            } else { tab.group = groups[which]; app.tabs.save(); refreshGroupBar() }
        }.show()
    }

    private fun showAddress(tab: Tab) {
        address.setText(tab.url)
        address.hint = if (tab.private) "Private tab" else "Search or type address"
    }

    // Actions

    fun go(url: String) {
        val tab = app.tabs.current ?: app.tabs.newTab()
        address.clearFocus()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(address.windowToken, 0)
        app.tabs.navigate(tab, url)
        tab.web?.requestFocus()
    }

    fun reload(tab: Tab) {
        val view = tab.web ?: return
        view.reload()
    }

    fun say(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    fun popupBlocked(tab: Tab) {
        val now = System.currentTimeMillis()
        if (now - lastPopupNotice < 5000) return
        lastPopupNotice = now
        say("Blocked a pop-up from ${Tabs.hostOf(tab.url)}")
    }

    fun showFind() {
        findBar.visibility = View.VISIBLE
        findField.requestFocus()
        getSystemService(InputMethodManager::class.java).showSoftInput(findField, 0)
    }

    private fun hideFind() {
        findBar.visibility = View.GONE
        app.tabs.current?.web?.clearMatches()
        findField.setText("")
    }

    fun longPress(tab: Tab, view: WebView): Boolean {
        val hit = view.hitTestResult
        val raw = hit.extra ?: return false
        val isLinkedImage = hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
        val isLink = hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE || isLinkedImage
        val isImage = hit.type == WebView.HitTestResult.IMAGE_TYPE || isLinkedImage
        if (!isLink && !isImage) return false
        val url = raw.trim().let { runCatching { Uri.parse(it).normalizeScheme().toString() }.getOrDefault(it) }
        if (isLink) {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("link", url))
            return true
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false
        AlertDialog.Builder(this).setTitle(url).setItems(arrayOf("Open in new tab", "Open in background tab", "Download image")) { _, which ->
            when (which) {
                0 -> app.tabs.newTab(url, tab.private, tab.id)
                1 -> app.tabs.newTab(url, tab.private, tab.id, show = false)
                2 -> download(tab, url, view.settings.userAgentString, null, null)
            }
        }.show()
        return true
    }

    fun download(tab: Tab, url: String, agent: String?, disposition: String?, type: String?) {
        if (!url.startsWith("http")) {
            say("umes cannot save this kind of download")
            return
        }
        val name = URLUtil.guessFileName(url, disposition, type)
        AlertDialog.Builder(this).setTitle("Download file?").setMessage(name)
            .setPositiveButton("Download") { _, _ ->
                try {
                    val request = DownloadManager.Request(Uri.parse(url))
                        .setTitle(name)
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                    if (agent != null) request.addRequestHeader("User-Agent", agent)
                    if (!tab.private) CookieManager.getInstance().getCookie(url)?.let { request.addRequestHeader("Cookie", it) }
                    if (type != null) request.setMimeType(type)
                    getSystemService(DownloadManager::class.java).enqueue(request)
                    say("Downloading to Downloads")
                } catch (e: Exception) {
                    say("Download failed: ${e.message}")
                }
            }
            .setNegativeButton("Cancel", null).show()
    }

    fun chooseFiles(tab: Tab, callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
        files?.onReceiveValue(null)
        files = callback
        filesTab = tab
        tab.dialogOpen = true
        val intent = params.createIntent()
        if (params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        return try {
            startActivityForResult(intent, FILES)
            true
        } catch (e: ActivityNotFoundException) {
            files = null
            tab.dialogOpen = false
            false
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != FILES) return
        val clip = data?.clipData
        val chosen: Array<Uri>? = when {
            resultCode != RESULT_OK -> null
            clip != null -> Array(clip.itemCount) { clip.getItemAt(it).uri }
            else -> WebChromeClient.FileChooserParams.parseResult(resultCode, data)
        }
        files?.onReceiveValue(chosen)
        files = null
        filesTab?.dialogOpen = false
        filesTab = null
    }

    private fun withPermissions(wanted: List<String>, done: (Boolean) -> Unit) {
        val missing = wanted.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) {
            done(true)
            return
        }
        permissionResult?.invoke(false)
        permissionResult = done
        requestPermissions(missing.toTypedArray(), PERMISSIONS)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode != PERMISSIONS) return
        // Approximate location alone is enough for a location request.
        val granted = grantResults.isNotEmpty() && (
            grantResults.all { it == PackageManager.PERMISSION_GRANTED } ||
                permissions.indices.any {
                    permissions[it] == Manifest.permission.ACCESS_COARSE_LOCATION &&
                        grantResults[it] == PackageManager.PERMISSION_GRANTED
                }
            )
        permissionResult?.invoke(granted)
        permissionResult = null
    }

    private fun ask(tab: Tab, question: String, answer: (Boolean) -> Unit) {
        tab.dialogOpen = true
        var answered = false
        fun reply(yes: Boolean) {
            if (answered) return
            answered = true
            tab.dialogOpen = false
            answer(yes)
        }
        AlertDialog.Builder(this).setMessage(question)
            .setPositiveButton("Allow") { _, _ -> reply(true) }
            .setNegativeButton("Block") { _, _ -> reply(false) }
            .setOnDismissListener { reply(false) }
            .show()
    }

    fun askMedia(tab: Tab, request: PermissionRequest) {
        val needed = ArrayList<String>()
        val granted = ArrayList<String>()
        if (PermissionRequest.RESOURCE_VIDEO_CAPTURE in request.resources) {
            needed.add(Manifest.permission.CAMERA)
            granted.add(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
        }
        if (PermissionRequest.RESOURCE_AUDIO_CAPTURE in request.resources) {
            needed.add(Manifest.permission.RECORD_AUDIO)
            granted.add(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
        }
        if (granted.isEmpty()) {
            request.deny()
            return
        }
        ask(tab, "Let ${request.origin.host} use your camera or microphone?") { yes ->
            if (!yes) {
                request.deny()
            } else {
                withPermissions(needed) { ok ->
                    if (ok) {
                        tab.onCall = true
                        request.grant(granted.toTypedArray())
                    } else {
                        request.deny()
                    }
                }
            }
        }
    }

    fun askLocation(tab: Tab, origin: String, callback: GeolocationPermissions.Callback) {
        ask(tab, "Let ${Uri.parse(origin).host} see your location?") { yes ->
            if (!yes) {
                callback.invoke(origin, false, false)
            } else {
                withPermissions(
                    listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                ) { callback.invoke(origin, it, false) }
            }
        }
    }

    fun enterFullscreen(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (fullscreen != null) {
            callback.onCustomViewHidden()
            return
        }
        fullscreen = view
        fullscreenDone = callback
        view.setBackgroundColor(android.graphics.Color.BLACK)
        root.addView(view, fill())
        column.visibility = View.INVISIBLE
        window.insetsController?.let {
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            it.hide(WindowInsets.Type.systemBars())
        }
    }

    fun leaveFullscreen() {
        val view = fullscreen ?: return
        fullscreen = null
        root.removeView(view)
        column.visibility = View.VISIBLE
        window.insetsController?.show(WindowInsets.Type.systemBars())
        fullscreenDone?.onCustomViewHidden()
        fullscreenDone = null
    }

    fun pageStuck(stop: () -> Unit, closed: () -> Unit) {
        AlertDialog.Builder(this).setMessage("The page is not responding.")
            .setPositiveButton("Stop it") { _, _ -> stop() }
            .setNegativeButton("Wait", null)
            .setOnDismissListener { closed() }
            .show()
    }

    fun applySettings() {
        app.tabs.list.forEach { tab ->
            val view = tab.web ?: return@forEach
            view.settings.javaScriptEnabled = app.prefs.javascript
            view.settings.mediaPlaybackRequiresUserGesture = app.prefs.videoNeedsTap
            }
        Power.applyFrameRate(window, app.prefs)
    }

    fun clearData() {
        app.library.history.clear()
        app.library.archive.clear()
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteAllData()
        app.tabs.current?.web?.clearCache(true) ?: WebView(this).let {
            it.clearCache(true)
            it.destroy()
        }
        say("Browsing data cleared")
    }

    // Lifecycle

    private fun handle(intent: Intent?) {
        val url = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.dataString?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.let { text ->
                Regex("https?://\\S+").find(text)?.value ?: Address.resolve(text, app.prefs.searchTemplate)
            }
            else -> null
        } ?: return
        val current = app.tabs.current
        if (current != null && current.isBlank && current.web == null) go(url) else app.tabs.newTab(url)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    override fun onStart() {
        super.onStart()
        app.tabs.onForeground()
        Power.applyFrameRate(window, app.prefs)
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(network)
    }

    override fun onStop() {
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network)
        app.tabs.onBackground()
        super.onStop()
    }

    override fun onDestroy() {
        leaveFullscreen()
        files?.onReceiveValue(null)
        files = null
        if (app.tabs.host === this) app.tabs.releaseAll()
        web.release()
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Android 14 and later only send UI_HIDDEN and BACKGROUND; older ones also send the running levels.
        @Suppress("DEPRECATION")
        when {
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE ->
                app.tabs.sleepDue(Pressure.CRITICAL)
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW || level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ->
                app.tabs.sleepDue(Pressure.WARNING)
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        app.tabs.sleepDue(Pressure.CRITICAL)
    }

    private fun back() {
        val tab = app.tabs.current
        when {
            fullscreen != null -> leaveFullscreen()
            findBar.visibility == View.VISIBLE -> hideFind()
            address.hasFocus() -> address.clearFocus()
            tab?.web?.canGoBack() == true -> tab.web?.goBack()
            tab != null && tab.openerId != 0 && app.tabs.byId(tab.openerId) != null -> app.tabs.close(tab)
            else -> moveTaskToBack(true)
        }
    }

    @Deprecated("Deprecated in Java")
    @Suppress("MissingSuperCall")
    override fun onBackPressed() = back()

    private companion object {
        const val FILES = 1
        const val PERMISSIONS = 2
    }
}
