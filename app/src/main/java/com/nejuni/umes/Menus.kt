package com.nejuni.umes

import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.app.DownloadManager
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.TextView
import java.text.DateFormat
import java.util.Date

/** The menu, the tab list, saved page lists and settings. */
class Menus(private val ui: MainActivity) {
    private val app = ui.application as App
    private val tabs get() = app.tabs

    fun main(anchor: View) {
        val tab = tabs.current ?: return
        val menu = PopupMenu(ui, anchor)
        val actions = ArrayList<() -> Unit>()
        fun item(label: String, action: () -> Unit) {
            menu.menu.add(0, actions.size, actions.size, label)
            actions.add(action)
        }
        item("New tab") { tabs.newTab() }
        if (ui.web.canBrowsePrivately) item("New private tab") { tabs.newTab(private = true) }
        if (tab.web != null) {
            item(if (tab.loading) "Stop" else "Reload") {
                if (tab.loading) tab.web?.stopLoading() else ui.reload(tab)
            }
            val saved = app.library.bookmarks.contains(tab.url)
            item(if (saved) "Remove bookmark" else "Bookmark this page") {
                if (saved) app.library.bookmarks.remove(tab.url) else app.library.bookmarks.add(tab.url, tab.label)
            }
        }
        item("Bookmarks") { pages("Bookmarks", app.library.bookmarks) }
        item("History") { pages("History", app.library.history) }
        item("Closed tabs") { pages("Closed tabs", app.library.archive) }
        if (tab.web != null) {
            item("Find in page") { ui.showFind() }
            item("Share") {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, tab.url)
                ui.startActivity(Intent.createChooser(send, "Share link"))
            }
            item(if (tab.desktop) "Mobile site" else "Desktop site") {
                tab.desktop = !tab.desktop
                tab.web?.let {
                    ui.web.applyDesktop(it, tab.desktop)
                    it.reload()
                }
                tabs.save()
            }
            val host = Tabs.hostOf(tab.url)
            val site = host
            if (site.isNotEmpty()) {
                val popups = site in app.prefs.popupAllowedSites
                item(if (popups) "Block pop-ups on $site" else "Allow pop-ups on $site") {
                    val set = app.prefs.popupAllowedSites
                    app.prefs.popupAllowedSites = if (popups) set - site else set + site
                }
            }
        }
        item("Downloads") { try { ui.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)) } catch (_: Exception) { ui.say("Downloads are not available") } }
        item("Settings") { settings() }
        item("Customise menu") { AlertDialog.Builder(ui).setMessage("The browser menu is currently fixed.").setPositiveButton("Close", null).show() }
        menu.setOnMenuItemClickListener {
            actions[it.itemId]()
            true
        }
        menu.show()
    }

    private fun row(): LinearLayout = LinearLayout(ui).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(ui.dp(14), ui.dp(8), ui.dp(4), ui.dp(8))
    }

    fun tabList() {
        val dialog = Dialog(ui, android.R.style.Theme_DeviceDefault_DayNight)
        val root = LinearLayout(ui).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ui.getColor(R.color.bg))
            fitsSystemWindows = true
        }
        // Pinned tabs come first.
        var shown = tabs.list.sortedByDescending { it.pinned }
        val listView = ListView(ui)
        val adapter = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(position: Int) = shown[position]
            override fun getItemId(position: Int) = shown[position].id.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView as? LinearLayout ?: row().apply {
                    addView(ImageView(ui), LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)))
                    addView(LinearLayout(ui).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(ui.dp(12), 0, ui.dp(8), 0)
                        addView(ui.label("", 16f, R.color.text))
                        addView(ui.label("", 12f, R.color.muted))
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(ui.button("✕") {}.apply { isFocusable = false })
                }
                val tab = shown[position]
                (view.getChildAt(0) as ImageView).setImageBitmap(tabs.icons.get(Tabs.hostOf(tab.url)))
                val texts = view.getChildAt(1) as LinearLayout
                val title = texts.getChildAt(0) as TextView
                title.text = (if (tab.pinned) "📌 " else "") + tab.label
                title.setTextColor(ui.getColor(if (tab.id == tabs.currentId) R.color.accent else R.color.text))
                val status = listOfNotNull(
                    "private".takeIf { tab.private },
                    "asleep".takeIf { tab.web == null && !tab.isBlank },
                    "playing".takeIf { tab.playing },
                    Tabs.hostOf(tab.url).takeIf { it.isNotEmpty() },
                )
                (texts.getChildAt(1) as TextView).text = status.joinToString(" · ")
                view.getChildAt(2).setOnClickListener {
                    val wasLast = tabs.list.size == 1
                    tabs.close(tab)
                    shown = tabs.list.sortedByDescending { it.pinned }
                    notifyDataSetChanged()
                    if (wasLast) dialog.dismiss()
                }
                return view
            }
        }
        listView.adapter = adapter
        listView.setOnItemClickListener { _, _, position, _ ->
            dialog.dismiss()
            tabs.show(shown[position])
        }
        listView.setOnItemLongClickListener { _, _, position, _ ->
            val tab = shown[position]
            val options = arrayOf(if (tab.pinned) "Unpin" else "Pin", "Put to sleep", "Close other tabs")
            AlertDialog.Builder(ui).setTitle(tab.label).setItems(options) { _, which ->
                when (which) {
                    0 -> tab.pinned = !tab.pinned
                    1 -> if (tab.id == tabs.currentId) ui.say("The tab on screen stays awake")
                    else tabs.sleep(tab, byHand = true) { adapter.notifyDataSetChanged() }
                    2 -> {
                        tabs.show(tab)
                        tabs.list.filter { it !== tab && !it.pinned }.forEach { tabs.close(it) }
                    }
                }
                tabs.save()
                shown = tabs.list.sortedByDescending { it.pinned }
                adapter.notifyDataSetChanged()
            }.show()
            true
        }
        val actions = row()
        actions.addView(ui.button("+ New tab") {
            dialog.dismiss()
            tabs.newTab()
        })
        if (ui.web.canBrowsePrivately) {
            actions.addView(ui.button("+ Private") {
                dialog.dismiss()
                tabs.newTab(private = true)
            })
        }
        actions.addView(ui.button("Done") { dialog.dismiss() })
        root.addView(listView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(actions)
        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawable(ColorDrawable(ui.getColor(R.color.bg)))
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    private fun pages(title: String, source: PageList) {
        val entries = source.all().toList()
        if (entries.isEmpty()) {
            ui.say("$title: nothing here yet")
            return
        }
        val format = DateFormat.getDateInstance(DateFormat.SHORT)
        val labels = entries.map { "${it.title.ifBlank { it.url }}\n${format.format(Date(it.time))} · ${Tabs.hostOf(it.url)}" }
        val dialog = AlertDialog.Builder(ui)
            .setTitle(title)
            .setItems(labels.toTypedArray()) { _, which -> ui.go(entries[which].url) }
            .setPositiveButton("Close", null)
            .setNeutralButton("Clear all") { _, _ -> confirm("Clear $title?") { source.clear() } }
            .show()
        dialog.listView.setOnItemLongClickListener { _, _, position, _ ->
            source.remove(entries[position].url)
            dialog.dismiss()
            pages(title, source)
            true
        }
    }

    private fun confirm(question: String, yes: () -> Unit) {
        AlertDialog.Builder(ui).setMessage(question)
            .setPositiveButton("OK") { _, _ -> yes() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun choose(title: String, names: List<String>, selected: Int, picked: (Int) -> Unit) {
        AlertDialog.Builder(ui).setTitle(title)
            .setSingleChoiceItems(names.toTypedArray(), selected) { dialog, which ->
                picked(which)
                dialog.dismiss()
                settings()
            }.show()
    }

    private fun <T> pick(title: String, options: List<Pair<String, T>>, now: T, set: (T) -> Unit) =
        choose(title, options.map { it.first }, options.indexOfFirst { it.second == now }) { set(options[it].second) }

    private fun settingsList(title: String, rows: List<Pair<String, () -> Unit>>) {
        AlertDialog.Builder(ui).setTitle(title).setItems(rows.map { it.first }.toTypedArray()) { _, which -> rows[which].second() }
            .setPositiveButton("Back") { _, _ -> settings() }.show()
    }

    private fun tabSettings() {
        val p = app.prefs
        settingsList("Tabs and tab groups", listOf(
            "Enable tab groups: ${if (p.tabGroups) "On" else "Off"}" to { p.tabGroups = !p.tabGroups; app.tabs.current?.let { ui.refresh(it) }; tabSettings() },
            "Tab groups bar: ${if (p.groupsBar) "On" else "Off"}" to { p.groupsBar = !p.groupsBar; app.tabs.current?.let { ui.refresh(it) }; tabSettings() },
            "Open links in current tab group: ${if (p.linksInGroup) "On" else "Off"}" to { p.linksInGroup = !p.linksInGroup; tabSettings() },
            "Show open tabs" to { tabList() },
        ))
    }

    private fun mediaSettings() {
        val p = app.prefs
        settingsList("Media", listOf(
            "Widevine DRM: ${if (p.widevine) "On" else "Off"}" to { p.widevine = !p.widevine; mediaSettings() },
            "Video waits for a tap: ${if (p.videoNeedsTap) "On" else "Off"}" to { p.videoNeedsTap = !p.videoNeedsTap; ui.applySettings(); mediaSettings() },
            "Pause media when switching tabs: ${if (p.pauseOnLeave) "On" else "Off"}" to { p.pauseOnLeave = !p.pauseOnLeave; mediaSettings() },
        ))
    }

    private fun linkSettings() {
        val p = app.prefs
        settingsList("Privacy and links", listOf(
            "Allow app links to open in apps outside umes: ${if (p.allowAppLinks) "On" else "Off"}" to { p.allowAppLinks = !p.allowAppLinks; linkSettings() },
        ))
    }

    fun settings() {
        val p = app.prefs
        val labels = ArrayList<String>()
        val actions = ArrayList<() -> Unit>()
        fun add(label: String, action: () -> Unit) {
            labels.add(label)
            actions.add(action)
        }
        fun toggle(label: String, on: Boolean, set: (Boolean) -> Unit) = add("$label: ${if (on) "On" else "Off"}") {
            set(!on)
            ui.applySettings()
            settings()
        }
        val sleep = listOf("10 minutes" to 10, "30 minutes" to 30, "2 hours" to 120)
        val live = listOf("2" to 2, "3" to 3, "4" to 4)
        val close = listOf("Never" to 0, "12 hours" to 12, "1 day" to 24, "1 week" to 168, "1 month" to 720)

        add("Tabs and tab groups") { tabSettings() }
        add("Media") { mediaSettings() }
        add("Privacy and links") { linkSettings() }
        toggle("Block pop-ups", p.blockPopups) { p.blockPopups = it }
        add("Sleep idle tabs after: ${sleep.firstOrNull { it.second == p.sleepMinutes }?.first}") {
            pick("Sleep idle tabs after", sleep, p.sleepMinutes) { p.sleepMinutes = it }
        }
        add("Tabs kept awake at once: ${p.liveLimit}") { pick("Tabs kept awake at once", live, p.liveLimit) { p.liveLimit = it } }
        toggle("Sleep other tabs when you leave umes", p.sleepOnLeave) { p.sleepOnLeave = it }
        add("Close unused tabs after: ${close.firstOrNull { it.second == p.closeAfterHours }?.first}") {
            pick("Close unused tabs after", close, p.closeAfterHours) { p.closeAfterHours = it }
        }
        toggle("Pause media when you switch tabs", p.pauseOnLeave) { p.pauseOnLeave = it }
        toggle("Video waits for a tap", p.videoNeedsTap) { p.videoNeedsTap = it }
        toggle("High refresh rate while charging", p.highRefresh) { p.highRefresh = it }
        toggle("JavaScript", p.javascript) { p.javascript = it }
        add("Search engine: ${Prefs.ENGINES[p.search].first}") {
            choose("Search engine", Prefs.ENGINES.map { it.first }, p.search) { p.search = it }
        }
        add("Clear browsing data") {
            confirm("Clear history, closed tabs, cookies, site storage and cache?") { ui.clearData() }
        }
        AlertDialog.Builder(ui).setTitle("Settings")
            .setItems(labels.toTypedArray()) { _, which -> actions[which]() }
            .setPositiveButton("Close", null).show()
    }
}
