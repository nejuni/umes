package com.nejuni.umes

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import com.nejuni.umes.core.Hosts
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** Blocks third-party requests to ad and tracker hosts, and hides common ad boxes with CSS. */
class Shield(private val context: Context, private val prefs: Prefs) {
    @Volatile private var blocked: Set<String> = emptySet()
    @Volatile private var allowedSites: Set<String> = prefs.adsAllowedSites
    @Volatile var enabled: Boolean = prefs.adblock
        private set

    private val main = Handler(Looper.getMainLooper())
    private val waiting = ArrayList<() -> Unit>()
    private var ready = false
    private val newlyBlocked = AtomicLong()
    private val extraFile get() = File(context.filesDir, "hosts-extra.txt")

    val size: Int get() = blocked.size

    fun load() {
        thread(name = "shield") {
            val set = HashSet<String>(4096)
            try {
                context.assets.open("blocklist.txt").bufferedReader().useLines { lines ->
                    lines.forEach { line -> Hosts.parseLine(line)?.let { set.add(it) } }
                }
                if (extraFile.exists()) extraFile.useLines { lines ->
                    lines.forEach { line -> Hosts.parseLine(line)?.let { set.add(it) } }
                }
            } catch (e: Exception) {
                // Keep whatever was read.
            }
            blocked = set
            main.post { becomeReady() }
        }
    }

    /** Covers requests made by service workers. */
    val workerClient = object : ServiceWorkerClient() {
        override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
            // A service worker request has no page, so the Referer stands in for it.
            val referer = request.requestHeaders["Referer"] ?: return null
            val page = Uri.parse(referer).host ?: return null
            return intercept(request, page)
        }
    }

    private var workersHooked = false

    /** Called with the first WebView, so that launching does not start WebView by itself. */
    fun hookWorkers() {
        if (workersHooked) return
        workersHooked = true
        ServiceWorkerController.getInstance().setServiceWorkerClient(workerClient)
    }

    private fun becomeReady() {
        if (ready) return
        ready = true
        waiting.forEach { it() }
        waiting.clear()
    }

    /** Runs [task] once the list is loaded, waiting at most one second. Main thread only. */
    fun whenReady(task: () -> Unit) {
        if (ready) {
            task()
            return
        }
        waiting.add(task)
        main.postDelayed({ becomeReady() }, 1000)
    }

    fun turn(value: Boolean) {
        enabled = value
        prefs.adblock = value
    }

    val allowed: Set<String> get() = allowedSites

    fun isAllowed(pageHost: String) = Hosts.site(pageHost) in allowedSites

    fun toggleSite(pageHost: String) {
        val site = Hosts.site(pageHost)
        allowedSites = if (site in allowedSites) allowedSites - site else allowedSites + site
        prefs.adsAllowedSites = allowedSites
    }

    /** Runs on WebView's network threads. Returns an empty reply for a blocked request. */
    fun intercept(request: WebResourceRequest, pageHost: String): WebResourceResponse? {
        if (!enabled || request.isForMainFrame || isAllowed(pageHost)) return null
        val host = request.url.host ?: return null
        if (!Hosts.shouldBlock(host, pageHost, blocked)) return null
        newlyBlocked.incrementAndGet()
        return WebResourceResponse(
            "text/plain", "utf-8", 200, "OK",
            mapOf("Access-Control-Allow-Origin" to "*"),
            ByteArrayInputStream(ByteArray(0)),
        )
    }

    fun totalBlocked(): Long {
        val add = newlyBlocked.getAndSet(0)
        if (add > 0) prefs.blockedTotal += add
        return prefs.blockedTotal
    }

    /** Downloads a large public hosts list. Only runs when the user asks. */
    fun update(done: (String) -> Unit) {
        thread(name = "shield-update") {
            val message = try {
                val connection = URL(LIST_URL).openConnection() as HttpURLConnection
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                val found = HashSet<String>(150_000)
                try {
                    check(connection.responseCode == 200) { "server replied ${connection.responseCode}" }
                    connection.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line -> Hosts.parseLine(line)?.let { found.add(it) } }
                    }
                } finally {
                    connection.disconnect()
                }
                check(found.size > 1000) { "the list looked incomplete" }
                val temp = File(context.filesDir, "hosts-extra.tmp")
                temp.bufferedWriter().use { out -> found.forEach { out.appendLine(it) } }
                check(temp.renameTo(extraFile)) { "could not save the list" }
                blocked = HashSet(blocked).apply { addAll(found) }
                "Filter list updated: ${blocked.size} domains"
            } catch (e: Exception) {
                "Update failed: ${e.message}"
            }
            main.post { done(message) }
        }
    }

    companion object {
        const val LIST_URL = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"

        /** Deliberately few cosmetic rules. */
        const val COSMETIC =
            "ins.adsbygoogle,[id^=\"google_ads_\"],[id^=\"div-gpt-ad\"],iframe[src*=\"doubleclick.net\"]," +
                "iframe[src*=\"googlesyndication.com\"],.taboola,[id^=\"taboola-\"],.OUTBRAIN,.ad-banner,.adsbox"
    }
}
