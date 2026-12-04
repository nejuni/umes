package com.nejuni.umes.core

enum class Pressure { NONE, WARNING, CRITICAL }

/** What a tab is doing right now. */
data class TabFacts(
    val onScreen: Boolean = false,
    val playing: Boolean = false,
    val quietForMs: Long = Long.MAX_VALUE,
    val onCall: Boolean = false,
    val loading: Boolean = false,
    val waitingOnDialog: Boolean = false,
    val opensCurrent: Boolean = false,
)

object SleepRules {
    const val MINUTE = 60_000L
    const val SOUND_GRACE = 10_000L

    /** Why a tab must stay awake, or null if it may sleep. */
    fun awakeBecause(f: TabFacts): String? = when {
        f.onScreen -> "on screen"
        f.playing -> "playing media"
        f.quietForMs < SOUND_GRACE -> "just stopped playing"
        f.onCall -> "using camera or microphone"
        f.loading -> "still loading"
        f.waitingOnDialog -> "waiting on a dialog"
        f.opensCurrent -> "opened the current page"
        else -> null
    }

    fun waitMs(chosenMinutes: Int, pressure: Pressure, powerSave: Boolean): Long {
        var wait = chosenMinutes * MINUTE
        if (powerSave) wait = minOf(wait, 10 * MINUTE)
        return when (pressure) {
            Pressure.NONE -> wait
            Pressure.WARNING -> minOf(wait, 5 * MINUTE)
            Pressure.CRITICAL -> 0L
        }
    }

    /** These editors save by themselves, so typed text does not hold them awake. */
    fun autosaves(url: String): Boolean =
        url.startsWith("https://docs.google.com/document/") ||
            url.startsWith("https://docs.google.com/spreadsheets/") ||
            url.startsWith("https://docs.google.com/presentation/")
}
