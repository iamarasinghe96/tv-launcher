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
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_HOME) {
            if (event.action == KeyEvent.ACTION_UP) openLauncher(force = true)
            return true
        }
        if (code in NORMAL_KEYS) return false

        // Learning a remote button: the next app button pressed gets the chosen app.
        val p = prefs(this)
        val learning = p.getString(LEARN_TARGET, null)
        val learnUntil = p.getLong(LEARN_UNTIL, 0L)
        if (learning != null && System.currentTimeMillis() < learnUntil) {
            if (event.action == KeyEvent.ACTION_UP) {
                p.edit().putString("$MAP_PREFIX$code", learning).remove(LEARN_TARGET).apply()
                toast("Done: that button now opens ${labelOf(learning)}")
            }
            return true
        }

        // A button you've set up opens its app.
        val target = p.getString("$MAP_PREFIX$code", null) ?: return false
        if (event.action == KeyEvent.ACTION_UP && event.repeatCount == 0) {
            val pm = packageManager
            val intent = pm.getLeanbackLaunchIntentForPackage(target) ?: pm.getLaunchIntentForPackage(target)
            if (intent != null) start(intent) else toast("${labelOf(target)} isn't installed")
        }
        return true
    }

    private fun toast(text: String) {
        android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show()
    }

    private fun labelOf(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) {
        pkg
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

        private const val LEARN_TARGET = "learn_target"
        private const val LEARN_UNTIL = "learn_until"
        private const val MAP_PREFIX = "button_"

        /** Keys that always keep their normal job and can never be re-assigned. */
        private val NORMAL_KEYS = setOf(
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE,
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE,
            KeyEvent.KEYCODE_MUTE, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_SLEEP, KeyEvent.KEYCODE_WAKEUP,
            KeyEvent.KEYCODE_TV_POWER, KeyEvent.KEYCODE_SETTINGS, KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_ASSIST, KeyEvent.KEYCODE_VOICE_ASSIST,
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_TV_INPUT,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND,
            KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_3,
            KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_7,
            KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_9, KeyEvent.KEYCODE_GUIDE, KeyEvent.KEYCODE_INFO,
            KeyEvent.KEYCODE_CAPTIONS, KeyEvent.KEYCODE_PROG_RED, KeyEvent.KEYCODE_PROG_GREEN,
            KeyEvent.KEYCODE_PROG_YELLOW, KeyEvent.KEYCODE_PROG_BLUE,
        )

        private fun prefs(c: Context) = c.getSharedPreferences("options", Context.MODE_PRIVATE)

        /** The next app button pressed within 20 seconds will open [pkg]. */
        fun startLearning(c: Context, pkg: String) {
            prefs(c).edit()
                .putString(LEARN_TARGET, pkg)
                .putLong(LEARN_UNTIL, System.currentTimeMillis() + 20_000)
                .apply()
        }

        fun clearButtons(c: Context) {
            val p = prefs(c)
            val e = p.edit()
            p.all.keys.filter { it.startsWith(MAP_PREFIX) }.forEach { e.remove(it) }
            e.remove(LEARN_TARGET).apply()
        }

        fun hasButtons(c: Context) = prefs(c).all.keys.any { it.startsWith(MAP_PREFIX) }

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
