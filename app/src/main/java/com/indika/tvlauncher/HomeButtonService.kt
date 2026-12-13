package com.indika.tvlauncher

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * Background helper (an accessibility service) that:
 *
 * 1. Makes Home open this launcher while Google's home screen stays switched on:
 *    the remote's Home button is caught, and whenever Google's home screen comes
 *    to the front anyway (Back from an app, start-up) this launcher opens over it.
 * 2. Opens SmartTube whenever the YouTube app opens (remote button, tile, voice),
 *    if SmartTube is installed and the option is on.
 *
 * Nothing in the system is disabled. Turning this service off restores normal behaviour.
 */
class HomeButtonService : AccessibilityService() {

    private var lastHome = 0L
    private var lastTube = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        when (event.packageName?.toString()) {
            GOOGLE_HOME -> openLauncher(force = false)
            YOUTUBE -> openSmartTube()
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_HOME) return false
        if (event.action == KeyEvent.ACTION_UP) openLauncher(force = true)
        return true
    }

    override fun onInterrupt() {}

    private fun openLauncher(force: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (!force && now - lastHome < 1_500) return
        lastHome = now
        start(Intent(this, MainActivity::class.java))
    }

    private fun openSmartTube() {
        if (!smartTubeEnabled(this)) return
        val now = SystemClock.uptimeMillis()
        if (now - lastTube < 1_500) return
        val intent = smartTubeIntent(this) ?: return
        lastTube = now
        start(intent)
    }

    private fun start(intent: Intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val GOOGLE_HOME = "com.google.android.apps.tv.launcherx"
        const val YOUTUBE = "com.google.android.youtube.tv"

        /** SmartTube's stable and beta builds. */
        private val SMARTTUBE = listOf(
            "com.teamsmart.videomanager.tv",
            "com.liskovsoft.smarttubetv.beta",
            "com.liskovsoft.smarttubetv",
        )

        private fun prefs(c: Context) = c.getSharedPreferences("options", Context.MODE_PRIVATE)

        fun smartTubeEnabled(c: Context) = prefs(c).getBoolean("youtube_to_smarttube", true)

        fun setSmartTubeEnabled(c: Context, on: Boolean) {
            prefs(c).edit().putBoolean("youtube_to_smarttube", on).apply()
        }

        fun smartTubeIntent(c: Context): Intent? {
            val pm = c.packageManager
            for (pkg in SMARTTUBE) {
                val i = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg)
                if (i != null) return i
            }
            return null
        }
    }
}
