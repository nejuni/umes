package com.nejuni.umes

import android.graphics.Bitmap
import android.os.Bundle
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import org.json.JSONObject
import java.io.File

class Tab(
    val id: Int,
    var url: String,
    var title: String,
    val private: Boolean,
    var openerId: Int = 0,
) {
    var pinned = false
    var desktop = false
    var lastUsed = System.currentTimeMillis()

    /** Null while the tab is asleep or has never been opened. */
    var web: WebView? = null
    var state: Bundle? = null
    var kept: JSONObject? = null
    var shotFile: File? = null
    /** Private tabs keep their picture in memory only. */
    var shotBitmap: Bitmap? = null

    var loading = false
    var progress = 0
    /** Frames that are playing media right now. */
    val playingFrames = HashSet<Any>()
    val playing get() = playingFrames.isNotEmpty()
    var picking = false
    var leftPlaying = false
    var quietSince = 0L
    var onCall = false
    var dialogOpen = false
    var failed = false
    var dnsTries = 0
    val crashes = ArrayList<Long>()
    var restoreHandler: ScriptHandler? = null
    var hideHandler: ScriptHandler? = null
    var hideScript = ""

    /** Read from network threads by the ad blocker. */
    @Volatile var pageHost = ""

    val isBlank get() = url.isEmpty()
    val label get() = title.ifBlank { url.ifBlank { "New tab" } }
}
