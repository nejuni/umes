package com.nejuni.umes

import android.app.Application

class App : Application() {
    lateinit var prefs: Prefs
    lateinit var library: Library
    lateinit var tabs: Tabs

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        library = Library(this)
        tabs = Tabs(this)
    }
}
