package com.nejuni.umes

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Entry(val url: String, val title: String, val time: Long)

/** A capped list of pages kept in one JSON file, newest first. */
class PageList(
    private val file: File,
    private val cap: Int,
    private val slack: Int,
    private val maxAgeMs: Long,
) {
    private val items: ArrayList<Entry> = load()

    private fun load(): ArrayList<Entry> {
        val out = ArrayList<Entry>()
        val bytes = Disk.read(file) ?: return out
        try {
            val array = JSONArray(String(bytes))
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                out.add(Entry(o.getString("u"), o.optString("t"), o.optLong("w")))
            }
        } catch (e: Exception) {
            out.clear()
        }
        return out
    }

    fun all(): List<Entry> {
        if (maxAgeMs > 0) {
            val cutoff = System.currentTimeMillis() - maxAgeMs
            items.removeAll { it.time < cutoff }
        }
        return items
    }

    fun contains(url: String) = items.any { it.url == url }

    fun add(url: String, title: String) {
        if (items.firstOrNull()?.url == url) items.removeAt(0)
        items.add(0, Entry(url, title, System.currentTimeMillis()))
        // Prune in batches so a long list is not trimmed on every visit.
        if (items.size > cap + slack) items.subList(cap, items.size).clear()
        save()
    }

    fun remove(url: String) {
        items.removeAll { it.url == url }
        save()
    }

    fun clear() {
        items.clear()
        save()
    }

    private fun save() = Disk.write(file, 1500) {
        val array = JSONArray()
        items.forEach { array.put(JSONObject().put("u", it.url).put("t", it.title).put("w", it.time)) }
        array.toString().toByteArray()
    }
}

class Library(context: Context) {
    val history = PageList(File(context.filesDir, "history.json"), 2000, 250, 0)
    val bookmarks = PageList(File(context.filesDir, "bookmarks.json"), 1000, 0, 0)
    val archive = PageList(File(context.filesDir, "archive.json"), 500, 0, 30L * 24 * 3600 * 1000)
}
