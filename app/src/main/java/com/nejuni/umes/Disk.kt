package com.nejuni.umes

import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Debounced writes on one serial thread. A newer write of a file replaces the pending one. */
object Disk {
    private val writer = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val pending = ConcurrentHashMap<File, () -> ByteArray>()
    private val timers = HashMap<File, Runnable>()

    /** Main thread only. [content] is called on the main thread when the delay ends. */
    fun write(file: File, delayMs: Long, content: () -> ByteArray) {
        timers.remove(file)?.let { main.removeCallbacks(it) }
        pending[file] = content
        val task = Runnable { commit(file) }
        timers[file] = task
        main.postDelayed(task, delayMs)
    }

    private fun commit(file: File) {
        timers.remove(file)?.let { main.removeCallbacks(it) }
        val content = pending.remove(file) ?: return
        val bytes = content()
        writer.execute { writeNow(file, bytes) }
    }

    private fun writeNow(file: File, bytes: ByteArray) {
        val atomic = AtomicFile(file)
        var out: java.io.FileOutputStream? = null
        try {
            out = atomic.startWrite()
            out.write(bytes)
            atomic.finishWrite(out)
        } catch (e: Exception) {
            out?.let { atomic.failWrite(it) }
        }
    }

    fun read(file: File): ByteArray? = try {
        AtomicFile(file).readFully()
    } catch (e: Exception) {
        null
    }

    fun run(task: () -> Unit) = writer.execute(task)

    /** Writes everything pending and waits briefly, for when the app is leaving the screen. */
    fun flush() {
        pending.keys.toList().forEach { commit(it) }
        try {
            writer.submit(Runnable {}).get(2, TimeUnit.SECONDS)
        } catch (e: Exception) {
            // The writes stay queued.
        }
    }
}
