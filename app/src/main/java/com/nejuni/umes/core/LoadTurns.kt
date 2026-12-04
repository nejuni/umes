package com.nejuni.umes.core

/**
 * Lets only a few hidden pages load at once. A turn ends when the load finishes,
 * after 2 s if it never started, or after 20 s regardless. Visible pages never queue.
 * Call from one thread only.
 */
class LoadTurns(
    cores: Int,
    private val later: (delayMs: Long, task: () -> Unit) -> Unit,
) {
    val limit: Int = (cores / 2).coerceIn(2, 8)

    private class Turn(val id: Int, val begin: () -> Unit) {
        var started = false
    }

    private val waiting = ArrayDeque<Turn>()
    private val running = HashMap<Int, Turn>()

    fun request(id: Int, begin: () -> Unit) {
        cancel(id)
        waiting.addLast(Turn(id, begin))
        pump()
    }

    fun started(id: Int) {
        running[id]?.started = true
    }

    fun finished(id: Int) {
        if (running.remove(id) != null) pump()
    }

    fun cancel(id: Int) {
        waiting.removeAll { it.id == id }
        finished(id)
    }

    fun isQueued(id: Int) = waiting.any { it.id == id }
    fun runningCount() = running.size

    private fun pump() {
        while (running.size < limit && waiting.isNotEmpty()) {
            val turn = waiting.removeFirst()
            running[turn.id] = turn
            later(2_000) { if (!turn.started) end(turn) }
            later(20_000) { end(turn) }
            turn.begin()
        }
    }

    private fun end(turn: Turn) {
        if (running[turn.id] === turn) finished(turn.id)
    }
}
