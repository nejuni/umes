package com.nejuni.umes

import android.content.Context
import android.os.BatteryManager
import android.os.PowerManager
import android.view.Window

object Power {
    fun saving(context: Context) = context.getSystemService(PowerManager::class.java).isPowerSaveMode

    /** True when animations should be as cheap as possible. */
    fun short(context: Context): Boolean {
        val power = context.getSystemService(PowerManager::class.java)
        return power.isPowerSaveMode || power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
    }

    private fun charging(context: Context) = context.getSystemService(BatteryManager::class.java).isCharging

    /** 60 Hz unless the user opted in and the phone is charging. A request the system may ignore. */
    fun applyFrameRate(window: Window, prefs: Prefs) {
        val high = prefs.highRefresh && charging(window.context) && !saving(window.context)
        val attributes = window.attributes
        val wanted = if (high) 0f else 60f
        if (attributes.preferredRefreshRate != wanted) {
            attributes.preferredRefreshRate = wanted
            window.attributes = attributes
        }
    }
}
