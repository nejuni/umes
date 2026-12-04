package com.nejuni.umes

import android.content.Context
import android.content.SharedPreferences

class Prefs(context: Context) {
    private val p: SharedPreferences = context.getSharedPreferences("umes", Context.MODE_PRIVATE)

    private fun bool(key: String, def: Boolean) = p.getBoolean(key, def)
    private fun put(key: String, v: Boolean) = p.edit().putBoolean(key, v).apply()

    var adblock: Boolean get() = bool("adblock", true); set(v) = put("adblock", v)
    var blockPopups: Boolean get() = bool("popups", true); set(v) = put("popups", v)
    var javascript: Boolean get() = bool("js", true); set(v) = put("js", v)
    var videoNeedsTap: Boolean get() = bool("autoplay", true); set(v) = put("autoplay", v)
    var pauseOnLeave: Boolean get() = bool("pauseLeave", true); set(v) = put("pauseLeave", v)
    var highRefresh: Boolean get() = bool("highRefresh", false); set(v) = put("highRefresh", v)

    var sleepMinutes: Int get() = p.getInt("sleep", 30); set(v) = p.edit().putInt("sleep", v).apply()
    var liveLimit: Int get() = p.getInt("live", 3); set(v) = p.edit().putInt("live", v).apply()
    /** 0 means never. */
    var closeAfterHours: Int get() = p.getInt("closeAfter", 0); set(v) = p.edit().putInt("closeAfter", v).apply()
    var search: Int get() = p.getInt("search", 0); set(v) = p.edit().putInt("search", v).apply()
    var blockedTotal: Long get() = p.getLong("blockedTotal", 0); set(v) = p.edit().putLong("blockedTotal", v).apply()

    private fun readSet(key: String): Set<String> = p.getStringSet(key, emptySet())?.toSet() ?: emptySet()
    private fun putSet(key: String, v: Set<String>) = p.edit().putStringSet(key, HashSet(v)).apply()

    var adsAllowedSites: Set<String> get() = readSet("adsAllowed"); set(v) = putSet("adsAllowed", v)
    var popupAllowedSites: Set<String> get() = readSet("popupAllowed"); set(v) = putSet("popupAllowed", v)

    var sleepOnLeave: Boolean get() = bool("sleepOnLeave", true); set(v) = put("sleepOnLeave", v)

    fun hidden(site: String): Set<String> = readSet("hide:$site")
    fun setHidden(site: String, selectors: Set<String>) {
        if (selectors.isEmpty()) p.edit().remove("hide:$site").apply() else putSet("hide:$site", selectors)
    }
    fun allHidden(): Map<String, Set<String>> =
        p.all.keys.filter { it.startsWith("hide:") }.sorted().associate { it.removePrefix("hide:") to readSet(it) }

    val searchTemplate: String get() = ENGINES[search.coerceIn(0, ENGINES.size - 1)].second

    companion object {
        val ENGINES = listOf(
            "DuckDuckGo" to "https://duckduckgo.com/?q=%s",
            "Google" to "https://www.google.com/search?q=%s",
            "Bing" to "https://www.bing.com/search?q=%s",
            "Brave" to "https://search.brave.com/search?q=%s",
        )
    }
}
