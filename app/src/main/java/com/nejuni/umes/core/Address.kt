package com.nejuni.umes.core

import java.net.URLEncoder

object Address {
    private val domainLike = Regex("^([\\p{L}\\p{N}_-]+\\.)+[\\p{L}]{2,}(:\\d+)?([/?#].*)?$")
    private val ipLike = Regex("^(\\d{1,3}\\.){3}\\d{1,3}(:\\d+)?([/?#].*)?$")
    private val localhost = Regex("^localhost(:\\d+)?([/?#].*)?$")

    /** Turns what was typed into a URL: a web address if it looks like one, else a search. */
    fun resolve(input: String, searchTemplate: String): String? {
        val text = input.trim()
        if (text.isEmpty()) return null
        val lower = text.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower == "about:blank") return text
        if (!text.contains(' ')) {
            if (localhost.matches(lower) || ipLike.matches(text)) return "http://$text"
            if (domainLike.matches(text)) return "https://$text"
        }
        return searchTemplate.replace("%s", URLEncoder.encode(text, "UTF-8"))
    }
}
