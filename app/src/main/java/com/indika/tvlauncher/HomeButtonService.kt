package com.indika.tvlauncher

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * Makes Home open this launcher while Google's home screen stays switched on.
 *
 * Two ways in:
 * 1. The remote's Home button is caught and opens this launcher directly.
 * 2. Whenever Google's home screen comes to the front anyway (after Back from an
 *    app, or at start-up), this launcher is opened over it.
 *
 * Nothing in the system is disabled, so Wi-Fi, updates and recovery are untouched.
 * Turning this service off restores the normal Google TV behaviour.
 */
class HomeButtonService : AccessibilityService() {

    private var lastOpen = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.packageName?.toString() == GOOGLE_HOME
        ) {
            openLauncher(force = false)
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
        if (!force && now - lastOpen < 1_500) return
        lastOpen = now
        try {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            )
        } catch (_: Exception) {
        }
    }

    private companion object {
        const val GOOGLE_HOME = "com.google.android.apps.tv.launcherx"
    }
}
