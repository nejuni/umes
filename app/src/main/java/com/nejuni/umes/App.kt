package com.nejuni.umes

import android.app.Application

class App : Application() {
    lateinit var prefs: Prefs
    lateinit var library: Library
    lateinit var shield: Shield
    lateinit var tabs: Tabs

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        library = Library(this)
        shield = Shield(this, prefs)
        tabs = Tabs(this)
        shield.load()
    }
}
