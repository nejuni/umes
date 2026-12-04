package com.nejuni.umes

import android.app.ActivityManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import android.os.SystemClock
import android.util.Base64
import android.util.LruCache
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.nejuni.umes.core.LoadTurns
import com.nejuni.umes.core.Pressure
import com.nejuni.umes.core.SleepRules
import com.nejuni.umes.core.TabFacts
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File

/** What the tab list needs from the screen. */
interface Host {
    val web: WebFactory
    fun attach(tab: Tab, restoring: Boolean)
    fun detach(web: WebView)
    fun showBlank(tab: Tab)
    fun refresh(tab: Tab)
    fun uncover(tab: Tab)
    fun showCrash(tab: Tab)
}

/** Owns every tab and decides which of them keep a live WebView. Main thread only. */
class Tabs(private val app: App) {
    val list = ArrayList<Tab>()
    var currentId = 0
        private set
    var host: Host? = null

    private var nextId = 1
    private var foreground = false
    private val main = Handler(Looper.getMainLooper())
    private val sessionFile = File(app.filesDir, "session.json")
    private val shotDir = File(app.cacheDir, "shots")
    private var sweeping = false

    val turns = LoadTurns(Runtime.getRuntime().availableProcessors()) { delay, task ->
        main.postDelayed({ task() }, delay)
    }

    val icons = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    val current: Tab? get() = byId(currentId)
    fun byId(id: Int) = list.firstOrNull { it.id == id }
    fun byWeb(web: WebView) = list.firstOrNull { it.web === web }

    init {
        shotDir.mkdirs()
        restoreSession()
    }

    // Opening and showing

    fun newTab(url: String = "", private: Boolean = false, openerId: Int = 0, show: Boolean = true, group: String? = null): Tab {
        val tab = Tab(nextId++, url, "", private, openerId)
        val opener = byId(openerId)
        val inheritedGroup = when {
            opener != null -> if (app.prefs.linksInGroup) opener.group else "Default"
            else -> current?.group ?: "Default"
        }
        if (app.prefs.tabGroups) tab.group = group ?: inheritedGroup
        list.add(tab)
        if (show) show(tab) else preload(tab)
        save()
        return tab
    }

    /** Loads a tab opened in the background, a few at a time, and only within the live limit. */
    private fun preload(tab: Tab) {
        if (tab.isBlank) return
        turns.request(tab.id) {
            if (tab in list && tab.web == null && liveCount() < app.prefs.liveLimit) {
                open(tab)
            } else {
                main.post { turns.finished(tab.id) }
            }
        }
    }

    private fun liveCount() = list.count { it.web != null }

    fun show(tab: Tab) {
        val previous = current
        if (previous != null && previous !== tab) leave(previous)
        currentId = tab.id
        tab.lastUsed = System.currentTimeMillis()
        turns.cancel(tab.id)
        val screen = host ?: return
        if (tab.web == null && tab.isBlank) {
            screen.showBlank(tab)
        } else {
            val restoring = tab.web == null && (tab.shotFile != null || tab.shotBitmap != null)
            if (tab.web == null) open(tab)
            val web = tab.web ?: return
            web.onResume()
            screen.attach(tab, restoring)
            if (tab.leftPlaying) {
                web.evaluateJavascript(Scripts.RESUME_MEDIA, null)
                tab.leftPlaying = false
            }
        }
        screen.refresh(tab)
        enforceLimit()
        save()
    }

    private fun leave(tab: Tab) {
        val web = tab.web ?: return
        tab.lastUsed = System.currentTimeMillis()
        capture(tab)
        if (tab.onCall) {
            // A call stays attached, so the page keeps running.
            web.visibility = android.view.View.INVISIBLE
            return
        }
        if (app.prefs.pauseOnLeave && tab.playing) {
            tab.leftPlaying = true
            web.evaluateJavascript(Scripts.PAUSE_MEDIA, null)
        } else if (!tab.playing) {
            web.onPause()
        }
        host?.detach(web)
    }

    /** Builds the WebView for a tab and brings its page back. */
    private fun open(tab: Tab) {
        val screen = host ?: return
        val web = screen.web.create(tab)
        tab.web = web
        val saved = tab.state
        val kept = tab.kept
        val store = kept?.optJSONObject("store")
        if (store != null && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            val origin = kept.optString("origin")
            if (origin.startsWith("http")) {
                tab.restoreHandler = try {
                    WebViewCompat.addDocumentStartJavaScript(web, Scripts.restoreStorage(origin, store), setOf(origin))
                } catch (e: IllegalArgumentException) {
                    null
                }
            }
        }
        val restored = saved != null && web.restoreState(saved) != null
        if (!restored && !tab.isBlank) web.loadUrl(tab.url)
    }

    fun navigate(tab: Tab, url: String) {
        tab.url = url
        tab.state = null
        tab.kept = null
        tab.failed = false
        tab.dnsTries = 0
        val web = tab.web
        if (web == null) {
            show(tab)
        } else {
            web.loadUrl(url)
            if (tab.id == currentId) host?.attach(tab, false)
        }
        save()
    }

    /** A popup needs its WebView at once, and must not load anything itself. */
    fun popup(opener: Tab): WebView? {
        val screen = host ?: return null
        val tab = Tab(nextId++, "", "", opener.private, opener.id).apply { group = opener.group }
        list.add(tab)
        val web = screen.web.create(tab)
        tab.web = web
        current?.let { leave(it) }
        currentId = tab.id
        screen.attach(tab, false)
        screen.refresh(tab)
        enforceLimit()
        return web
    }

    // Closing

    fun close(tab: Tab) {
        val index = list.indexOf(tab)
        if (index < 0) return
        if (!tab.private && !tab.isBlank) app.library.archive.add(tab.url, tab.label)
        val wasCurrent = tab.id == currentId
        discard(tab)
        tab.shotFile?.delete()
        tab.shotBitmap = null
        list.removeAt(index)
        if (tab.private && list.none { it.private }) host?.web?.forgetPrivate()
        if (wasCurrent) {
            currentId = 0
            val next = byId(tab.openerId) ?: list.getOrNull(index) ?: list.lastOrNull()
            if (next != null) show(next) else newTab()
        }
        save()
    }

    private fun closeStale() {
        val hours = app.prefs.closeAfterHours
        if (hours <= 0) return
        val cutoff = System.currentTimeMillis() - hours * 3600_000L
        list.filter {
            !it.pinned && !it.private && it.id != currentId && it.lastUsed < cutoff &&
                SleepRules.awakeBecause(facts(it)) == null
        }.forEach { close(it) }
    }

    /** Takes the WebView away from a tab and lets go of everything that could keep it alive. */
    fun discard(tab: Tab) {
        turns.cancel(tab.id)
        val web = tab.web ?: return
        tab.web = null
        tab.loading = false
        tab.onCall = false
        tab.dialogOpen = false
        tab.leftPlaying = false
        tab.playingFrames.clear()
        tab.restoreHandler = null
        web.stopLoading()
        web.webChromeClient = null
        web.webViewClient = WebViewClient()
        web.webViewRenderProcessClient = null
        web.setDownloadListener(null)
        web.setOnTouchListener(null)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.removeWebMessageListener(web, Scripts.BRIDGE)
        }
        host?.detach(web)
        (web.parent as? ViewGroup)?.removeView(web)
        web.destroy()
    }

    // Sleeping

    private fun facts(tab: Tab) = TabFacts(
        onScreen = foreground && tab.id == currentId,
        playing = tab.playing && !tab.leftPlaying,
        quietForMs = if (tab.quietSince == 0L) Long.MAX_VALUE else SystemClock.elapsedRealtime() - tab.quietSince,
        onCall = tab.onCall,
        loading = tab.loading,
        waitingOnDialog = tab.dialogOpen,
        opensCurrent = current?.openerId == tab.id,
    )

    /** The current tab is never put down automatically, even while the app is hidden. */
    private fun maySleep(tab: Tab) =
        tab.web != null && tab.id != currentId && SleepRules.awakeBecause(facts(tab)) == null

    /** [byHand] skips the idle rules the user is overriding, but never sleeps the tab on screen. */
    fun sleep(tab: Tab, byHand: Boolean = false, done: () -> Unit = {}) {
        val web = tab.web
        val allowed = web != null && tab.id != currentId && (byHand || maySleep(tab))
        if (web == null || !allowed) {
            done()
            return
        }
        var finished = false
        fun settle(answer: JSONObject?) {
            if (finished) return
            finished = true
            val still = tab.web === web && tab.id != currentId && (byHand || maySleep(tab))
            // No answer within 3 s means we cannot tell whether text would be lost.
            val holdsText = answer == null || (answer.optBoolean("typed") && !SleepRules.autosaves(tab.url))
            if (still && (byHand || !holdsText)) {
                tab.kept = answer
                val state = Bundle()
                tab.state = if (web.saveState(state) != null) state else null
                discard(tab)
                host?.let { screen -> current?.let { screen.refresh(it) } }
                save()
            }
            done()
        }
        if (!web.settings.javaScriptEnabled) {
            // There is no script to ask, so go by the other rules alone.
            settle(JSONObject())
            return
        }
        main.postDelayed({ settle(null) }, 3000)
        web.evaluateJavascript(Scripts.PROBE) { raw ->
            val value = try {
                JSONTokener(raw).nextValue() as? JSONObject
            } catch (e: Exception) {
                null
            }
            settle(value)
        }
    }

    /** One tab at a time, so memory use does not spike just when it is short. */
    private fun sleepInTurn(queue: List<Tab>, after: () -> Unit) {
        if (queue.isEmpty()) {
            after()
            return
        }
        sleep(queue.first()) { main.post { sleepInTurn(queue.drop(1), after) } }
    }

    private fun sweep(queue: List<Tab>) {
        if (sweeping || queue.isEmpty()) return
        sweeping = true
        sleepInTurn(queue) { sweeping = false }
    }

    fun sleepDue(pressure: Pressure) {
        val wait = SleepRules.waitMs(app.prefs.sleepMinutes, pressure, Power.saving(app))
        val now = System.currentTimeMillis()
        sweep(list.filter { maySleep(it) && now - it.lastUsed >= wait }.sortedBy { it.lastUsed })
    }

    private fun enforceLimit() {
        val over = liveCount() - app.prefs.liveLimit
        if (over <= 0) return
        sweep(list.filter { maySleep(it) }.sortedBy { it.lastUsed }.take(over))
    }

    private val tick = object : Runnable {
        override fun run() {
            val info = ActivityManager.MemoryInfo()
            app.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
            sleepDue(if (info.lowMemory) Pressure.CRITICAL else Pressure.NONE)
            closeStale()
            main.postDelayed(this, SleepRules.MINUTE)
        }
    }

    fun onForeground() {
        foreground = true
        current?.web?.let {
            it.resumeTimers()
            it.onResume()
        }
        main.removeCallbacks(tick)
        main.post(tick)
    }

    /** No timers run in the background. */
    fun onBackground() {
        foreground = false
        main.removeCallbacks(tick)
        current?.let { capture(it) }
        save()
        Disk.flush()
        if (app.prefs.sleepOnLeave) sweep(list.filter { maySleep(it) }.sortedBy { it.lastUsed })
        val busy = list.any { it.playing || it.onCall }
        val web = current?.web
        if (!busy && web != null) {
            web.onPause()
            // Pauses timers in every WebView, so only when nothing is audible.
            web.pauseTimers()
        }
    }

    /** The screen is going away. WebViews belong to it, so every tab is put down. */
    fun releaseAll() {
        list.forEach { tab ->
            val web = tab.web ?: return@forEach
            val state = Bundle()
            tab.state = if (web.saveState(state) != null) state else null
            web.resumeTimers()
            discard(tab)
        }
        save()
        Disk.flush()
        host = null
    }

    // Media, crashes

    fun mediaChanged(tab: Tab, frame: Any, playing: Boolean) {
        if (playing) {
            tab.playingFrames.add(frame)
            return
        }
        tab.playingFrames.remove(frame)
        if (tab.playing) return
        tab.quietSince = SystemClock.elapsedRealtime()
        // Leave a grace period so a music player can move to its next track.
        main.postDelayed({
            if (!tab.playing && tab.id != currentId && !tab.onCall) tab.web?.onPause()
        }, SleepRules.SOUND_GRACE)
    }

    fun rendererGone(web: WebView) {
        val tab = byWeb(web)
        if (tab == null) {
            (web.parent as? ViewGroup)?.removeView(web)
            web.destroy()
            return
        }
        discard(tab)
        tab.state = null
        if (tab.id != currentId) return
        val now = SystemClock.elapsedRealtime()
        tab.crashes.removeAll { now - it > 60_000 }
        tab.crashes.add(now)
        if (tab.crashes.size > 2) {
            tab.failed = true
            host?.showCrash(tab)
        } else {
            main.post { if (tab.id == currentId && tab.web == null) show(tab) }
        }
    }

    // Screenshots

    /** A half-size picture of the page, kept in a file so it costs no RAM. */
    private fun capture(tab: Tab) {
        val web = tab.web ?: return
        if (!web.isAttachedToWindow || web.width <= 0 || web.height <= 0 || tab.loading) return
        val scale = minOf(0.5f, 720f / web.width)
        val width = (web.width * scale).toInt().coerceAtLeast(1)
        val height = (web.height * scale).toInt().coerceIn(1, 1600)
        val bitmap = try {
            Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        } catch (e: OutOfMemoryError) {
            return
        }
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
        canvas.translate(-web.scrollX.toFloat(), -web.scrollY.toFloat())
        web.draw(canvas)
        if (tab.private) {
            tab.shotBitmap = bitmap
            return
        }
        val file = File(shotDir, "${tab.id}.jpg")
        tab.shotFile = file
        Disk.run {
            try {
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 55, it) }
            } catch (e: Exception) {
                file.delete()
            }
            bitmap.recycle()
        }
    }

    // Session

    fun save() = Disk.write(sessionFile, 1200) { encode() }

    private fun encode(): ByteArray {
        val array = JSONArray()
        list.filter { !it.private }.forEach { tab ->
            val state = tab.web?.let { web -> Bundle().takeIf { web.saveState(it) != null } } ?: tab.state
            val o = JSONObject()
                .put("id", tab.id).put("url", tab.url).put("title", tab.title)
                .put("pinned", tab.pinned).put("desktop", tab.desktop).put("group", tab.group)
                .put("used", tab.lastUsed).put("opener", tab.openerId)
            state?.let { pack(it) }?.let { o.put("state", it) }
            array.put(o)
        }
        return JSONObject().put("current", currentId).put("tabs", array).toString().toByteArray()
    }

    private fun pack(bundle: Bundle): String? {
        val parcel = Parcel.obtain()
        return try {
            parcel.writeBundle(bundle)
            val bytes = parcel.marshall()
            if (bytes.size > 256 * 1024) null else Base64.encodeToString(bytes, Base64.NO_WRAP)
        } catch (e: Exception) {
            null
        } finally {
            parcel.recycle()
        }
    }

    /** A history blob that cannot be read back only costs the back list: the URL still loads. */
    private fun unpack(text: String): Bundle? {
        val parcel = Parcel.obtain()
        return try {
            val bytes = Base64.decode(text, Base64.NO_WRAP)
            parcel.unmarshall(bytes, 0, bytes.size)
            parcel.setDataPosition(0)
            parcel.readBundle(javaClass.classLoader)?.also { it.size() }
        } catch (e: Exception) {
            null
        } finally {
            parcel.recycle()
        }
    }

    private fun restoreSession() {
        val bytes = Disk.read(sessionFile)
        if (bytes != null) {
            try {
                val root = JSONObject(String(bytes))
                val array = root.getJSONArray("tabs")
                for (i in 0 until array.length()) {
                    val o = array.getJSONObject(i)
                    val tab = Tab(o.getInt("id"), o.getString("url"), o.optString("title"), false, o.optInt("opener"))
                    tab.pinned = o.optBoolean("pinned")
                    tab.desktop = o.optBoolean("desktop")
                    tab.group = o.optString("group", "Default")
                    tab.lastUsed = o.optLong("used", tab.lastUsed)
                    if (o.has("state")) tab.state = unpack(o.getString("state"))
                    File(shotDir, "${tab.id}.jpg").takeIf { it.exists() }?.let { tab.shotFile = it }
                    list.add(tab)
                }
                currentId = root.optInt("current")
            } catch (e: Exception) {
                list.clear()
            }
        }
        nextId = (list.maxOfOrNull { it.id } ?: 0) + 1
        if (byId(currentId) == null) currentId = list.lastOrNull()?.id ?: 0
        val keep = list.mapNotNull { it.shotFile?.name }.toSet()
        shotDir.listFiles()?.filter { it.name !in keep }?.forEach { it.delete() }
    }

    /** Shows the remembered tab once a screen exists. */
    fun start() {
        val tab = current
        if (tab == null) newTab() else show(tab)
    }

    companion object {
        fun hostOf(url: String): String = Uri.parse(url).host.orEmpty()
        fun siteOf(url: String): String = hostOf(url)
    }
}
