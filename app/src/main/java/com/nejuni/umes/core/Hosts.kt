package com.nejuni.umes.core

/** Pure host logic for the ad blocker. No Android types, so it is unit tested on the JVM. */
object Hosts {
    private val secondLevel = setOf("co", "com", "net", "org", "gov", "edu", "ac", "gen", "firm", "ind", "nic", "res")

    /** Hosts whose subdomains belong to different people. */
    private val sharedSuffixes = setOf("github.io", "blogspot.com", "appspot.com", "web.app", "pages.dev", "netlify.app", "vercel.app")

    /** Best-effort "site" of a host: news.bbc.co.uk -> bbc.co.uk. Not the full public suffix list. */
    fun site(host: String): String {
        val h = host.lowercase().trimEnd('.')
        if (h.isEmpty() || h.contains(':') || h.all { it.isDigit() || it == '.' }) return h
        val parts = h.split('.')
        if (parts.size <= 2) return h
        val lastTwo = parts.takeLast(2).joinToString(".")
        val twoLevel = lastTwo in sharedSuffixes ||
            (parts.last().length == 2 && parts[parts.size - 2] in secondLevel)
        return parts.takeLast(if (twoLevel) 3 else 2).joinToString(".")
    }

    fun isThirdParty(requestHost: String, pageHost: String): Boolean =
        pageHost.isNotEmpty() && site(requestHost) != site(pageHost)

    /** True if the host or any parent domain is in the set. */
    fun matches(host: String, set: Set<String>): Boolean {
        var h = host.lowercase().trimEnd('.')
        while (h.contains('.')) {
            if (h in set) return true
            h = h.substringAfter('.')
        }
        return false
    }

    fun shouldBlock(requestHost: String, pageHost: String, blocked: Set<String>): Boolean =
        isThirdParty(requestHost, pageHost) && matches(requestHost, blocked)

    private val validHost = Regex("^[a-z0-9_-]+(\\.[a-z0-9_-]+)+$")

    /** Reads plain domain lists, hosts files ("0.0.0.0 ads.com") and simple "||ads.com^" rules. */
    fun parseLine(raw: String): String? {
        var line = raw.substringBefore('#').trim().lowercase()
        if (line.isEmpty() || line.startsWith("!")) return null
        if (line.startsWith("||")) {
            if (!line.endsWith("^")) return null
            line = line.substring(2, line.length - 1)
        } else {
            val parts = line.split(' ', '\t').filter { it.isNotEmpty() }
            line = when {
                parts.size == 1 -> parts[0]
                parts[0] == "0.0.0.0" || parts[0] == "127.0.0.1" -> parts[1]
                else -> return null
            }
        }
        if (line == "0.0.0.0" || line == "localhost.localdomain") return null
        return line.takeIf { validHost.matches(it) }
    }
}
