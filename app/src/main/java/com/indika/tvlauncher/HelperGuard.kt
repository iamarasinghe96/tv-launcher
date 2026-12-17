package com.indika.tvlauncher

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log

/**
 * Keeps the Home-button helper switched on.
 *
 * Android quietly switches an accessibility helper off whenever its app crashes, is
 * stopped or is updated; that is what left the TV on Google's home screen. With
 * WRITE_SECURE_SETTINGS (granted once over ADB by tv-launcher.bat) the launcher puts
 * the helper back by itself: at every launcher start and after the TV restarts.
 * The same idea as couch-tv's FireWatch (MIT licence).
 */
object HelperGuard {
    private const val TAG = "FamilyHome"

    fun ensure(c: Context) {
        if (c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) != PackageManager.PERMISSION_GRANTED) return
        try {
            val me = ComponentName(c, HomeButtonService::class.java).flattenToString()
            val cr = c.contentResolver
            val now = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            val list = now.split(':').filter { it.isNotBlank() }
            if (list.none { it.equals(me, true) }) {
                Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (list + me).joinToString(":"))
                Log.i(TAG, "helper was off, switched it back on")
            }
            if (Settings.Secure.getInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 0) != 1) {
                Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            }
            // The playback-control listener (pause + step back after a Prime ad).
            val ml = MediaListener.component(c).flattenToString()
            val nl = Settings.Secure.getString(cr, "enabled_notification_listeners").orEmpty()
                .split(':').filter { it.isNotBlank() }
            if (nl.none { it.equals(ml, true) }) {
                Settings.Secure.putString(cr, "enabled_notification_listeners", (nl + ml).joinToString(":"))
            }
        } catch (e: Exception) {
            Log.w(TAG, "could not check the helper", e)
        }
    }

    /** After the TV restarts, or after this app is updated. */
    class Boot : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = ensure(c)
    }
}
