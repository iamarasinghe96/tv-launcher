package com.indika.tvlauncher

import android.content.Context
import android.provider.Settings
import android.util.Log

/**
 * Switches TV sound between "Internal Speaker" and "Bluetooth + Internal".
 * TCL keeps that choice in global/tcl_app_settings_output_bluetooth_speaker
 * (true = Bluetooth + Internal). Writing it needs WRITE_SECURE_SETTINGS, granted over ADB.
 */
object SoundSwitcher {
    private const val KEY = "tcl_app_settings_output_bluetooth_speaker"

    fun toggle(context: Context): String = try {
        val cr = context.contentResolver
        val now = Settings.Global.getString(cr, KEY)?.equals("true", ignoreCase = true) == true
        Settings.Global.putString(cr, KEY, (!now).toString())
        val after = Settings.Global.getString(cr, KEY)?.equals("true", ignoreCase = true) == true
        if (after == !now) {
            if (after) "Sound: Bluetooth + Internal" else "Sound: Internal Speaker"
        } else "Sound switch didn't stick"
    } catch (t: Throwable) {
        Log.w("SoundSwitcher", "toggle", t)
        "Sound switch failed: ${t.javaClass.simpleName}"
    }
}
