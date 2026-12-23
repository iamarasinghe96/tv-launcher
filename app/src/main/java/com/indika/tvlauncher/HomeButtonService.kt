package com.indika.tvlauncher

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * Background helper (an accessibility service) that:
 *
 * 1. Keeps this launcher as the home screen while Google's stays switched on:
 *    the remote's Home button opens it, and whenever Google's home screen is in
 *    front (Back from an app, after a restart) this launcher opens over it.
 * 2. Opens SmartTube whenever YouTube is in front, if SmartTube is installed and
 *    the option is on.
 * 3. Lets remote app buttons you've set up open the app you chose.
 * 4. Makes CH+ / CH- change channel in PEO TV GO (see [PeoChannels]).
 *
 * Besides reacting to window changes, it checks which app is in front every two
 * seconds, because Google's home screen does not always announce itself (for
 * example while the TV is starting up).
 *
 * Nothing in the system is disabled. Turning this service off restores normal behaviour.
 */
class HomeButtonService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var lastHome = 0L
    private val primeGuard by lazy { PrimeAdGuard(this) }
    private val peoChannels by lazy { PeoChannels(this) }
    private var lastTube = 0L

    private val watcher = object : Runnable {
        override fun run() {
            applyKeyMode()
            checkFront()
            handler.postDelayed(this, WATCH_MS)
        }
    }

    private var volDir = 0
    private val volRepeat = object : Runnable {
        override fun run() {
            if (volDir == 0) return
            stepVolume()
            handler.postDelayed(this, 90)
        }
    }

    private fun stepVolume() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, volDir, AudioManager.FLAG_SHOW_UI)
    }

    private var gearHeld = false
    private val gearHold = Runnable {
        gearHeld = true
        performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
    }

    /** Full: watches remote buttons (custom buttons work, held power/volume don't repeat).
     *  Light: doesn't watch buttons (held power and volume work; Home goes via Google's screen). */
    private var watchingKeys: Boolean? = null

    private fun applyKeyMode() {
        val want = keyHelperOn(this)
        if (want == watchingKeys) return
        val info = serviceInfo ?: return
        info.flags = if (want) info.flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        else info.flags and android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS.inv()
        serviceInfo = info
        watchingKeys = want
        Log.i(TAG, "watching remote buttons: $want")
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        googleScreen = null // just started (e.g. after a restart): Google's home in front counts as home
        applyKeyMode()
        Log.i(TAG, "helper connected")
        handler.removeCallbacks(watcher)
        handler.postDelayed(watcher, WATCH_MS)
    }

    override fun onDestroy() {
        handler.removeCallbacks(watcher)
        primeGuard.stop()
        super.onDestroy()
    }

    /**
     * Last screen Google's home app showed. Only its real home screen is replaced;
     * its other screens (the Settings panel, inputs, notifications) are left alone,
     * so those remote buttons keep working. Unknown (null) counts as home, which
     * covers start-up before the first event arrives.
     */
    private var googleScreen: String? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString()
        if (pkg == GOOGLE_HOME) googleScreen = event.className?.toString()
        react(pkg)
    }

    private fun checkFront() {
        val pkg = try {
            rootInActiveWindow?.packageName?.toString()
        } catch (_: Exception) {
            null
        }
        react(pkg)
    }

    /** Google's own panels (settings, inputs, notifications, accounts, search) are left alone;
     *  any other screen of Google's home app (including what it shows while the TV starts) is replaced. */
    private fun isGoogleHomeScreen(): Boolean {
        val c = googleScreen ?: return true
        if (c == GOOGLE_HOME_SCREEN || c.endsWith("HomeActivity")) return true
        val l = c.lowercase()
        return GOOGLE_PANELS.none { it in l }
    }

    private fun react(pkg: String?) {
        if (pkg == null) return
        primeGuard.onFront(pkg)
        when (pkg) {
            GOOGLE_HOME -> if (isGoogleHomeScreen()) openLauncher(force = false)
            YOUTUBE -> openSmartTube()
        }
        if (isOverlay(pkg)) return

        // Pop-up blocker: a browser jumping in front right after a blocked app,
        // without you asking for it, gets sent away and that app comes back.
        if (pkg in browsers()) {
            val from = lastApp
            val youAsked = SystemClock.uptimeMillis() - lastUserBrowser < 5_000
            if (from != null && from != pkg && !youAsked && from in blockedApps(this)) {
                bounceBack(from)
                return
            }
        }
        lastApp = pkg
    }

    /** System overlays (keyboard, status bar, voice) that don't count as "the app in front". */
    private fun isOverlay(pkg: String) =
        pkg == "android" || pkg == "com.android.systemui" || pkg.contains("inputmethod") ||
            pkg == "com.google.android.katniss"

    private var lastApp: String? = null
    private var lastUserBrowser = 0L
    private var lastBounce = 0L
    private var browserCache: Set<String> = emptySet()
    private var browserCacheAt = 0L

    private fun browsers(): Set<String> {
        val now = SystemClock.uptimeMillis()
        if (now - browserCacheAt > 60_000 || browserCacheAt == 0L) {
            browserCache = browserPackages(this)
            browserCacheAt = now
        }
        return browserCache
    }

    private fun bounceBack(app: String) {
        val now = SystemClock.uptimeMillis()
        if (now - lastBounce < 1_500) return
        lastBounce = now
        val pm = packageManager
        val intent = pm.getLeanbackLaunchIntentForPackage(app) ?: pm.getLaunchIntentForPackage(app) ?: return
        Log.i(TAG, "blocked a browser pop-up from $app")
        start(intent)
        toast("Blocked a browser pop-up from ${labelOf(app)}")
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        // Volume: while this helper watches the buttons, Android stops repeating a held key,
        // so the helper does the repeating itself: one step at once, then faster while held.
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) {
            val dir = if (code == KeyEvent.KEYCODE_VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
            when (event.action) {
                KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0 && volDir != dir) {
                    volDir = dir
                    stepVolume()
                    handler.removeCallbacks(volRepeat)
                    handler.postDelayed(volRepeat, 400)
                }
                KeyEvent.ACTION_UP -> { volDir = 0; handler.removeCallbacks(volRepeat) }
            }
            return true
        }
        if (code == KeyEvent.KEYCODE_HOME) {
            primeGuard.stop() // Home always clears the ad cover straight away
            if (event.action == KeyEvent.ACTION_UP) openLauncher(force = true)
            return true
        }
        // The gear button: on MediaTek TVs like this TCL it never reaches apps and is handed
        // to Google's home screen, so open Settings here.
        // On this TCL (G08) the gear sends KEYCODE_NOTIFICATION (83), found by the cleanyourtv project.
        // Short press: Settings. Hold: the power menu (restart / turn off), because a held
        // power button no longer repeats while this helper watches the buttons.
        if (code == KeyEvent.KEYCODE_SETTINGS || code == KeyEvent.KEYCODE_NOTIFICATION) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                gearHeld = false
                handler.removeCallbacks(gearHold)
                handler.postDelayed(gearHold, HOLD_MS)
            } else if (event.action == KeyEvent.ACTION_UP) {
                handler.removeCallbacks(gearHold)
                if (!gearHeld) start(Intent(android.provider.Settings.ACTION_SETTINGS))
            }
            return true
        }
        // Learning a button / showing a button's code: checked first so colour buttons count too.
        val p0 = prefs(this)
        val learning0 = p0.getString(LEARN_TARGET, null)
        if (learning0 != null && System.currentTimeMillis() < p0.getLong(LEARN_UNTIL, 0L) &&
            code !in NAV_KEYS
        ) {
            val id0 = if (code == KeyEvent.KEYCODE_UNKNOWN) "scan${event.scanCode}" else code.toString()
            if (event.action == KeyEvent.ACTION_UP) {
                if (learning0 == SHOW_CODE) {
                    p0.edit().remove(LEARN_TARGET).apply()
                    toast("That button is code $code (scan ${event.scanCode})")
                } else {
                    p0.edit().putString("$MAP_PREFIX$id0", learning0).remove(LEARN_TARGET).apply()
                    Log.i(TAG, "button $id0 now does $learning0")
                    toast("Done: that button now " + when (learning0) {
                        ASPECT -> "switches 16:9 / Zoom 2"
                        KEYBOARD -> "shows the keyboard"
                        else -> "opens ${labelOf(learning0)}"
                    })
                }
            }
            return true
        }
        // (i) button during a Prime Video ad: pause the show when the ad is over (press again to cancel).
        if (code == KeyEvent.KEYCODE_INFO && primeGuard.isInAd) {
            if (event.action == KeyEvent.ACTION_UP && event.repeatCount == 0) {
                toast(if (primeGuard.togglePauseAfter()) "Will pause after the ad" else "Will keep playing after the ad")
            }
            return true
        }
        // Red button: guest mode on / off.
        if (code == KeyEvent.KEYCODE_PROG_RED && redGuestOn(this)) {
            if (event.action == KeyEvent.ACTION_UP && event.repeatCount == 0) {
                val on = !VisionBoardActivity.guestMode(this)
                VisionBoardActivity.setGuestMode(this, on)
                toast(if (on) "Guest mode on" else "Guest mode off")
            }
            return true
        }
        // Blue button (or any button set up for it): toggle the picture between 16:9 and Zoom 2.
        val id0 = if (code == KeyEvent.KEYCODE_UNKNOWN) "scan${event.scanCode}" else code.toString()
        val mapped0 = p0.getString("$MAP_PREFIX$id0", null)
        if ((code == KeyEvent.KEYCODE_PROG_BLUE && blueAspectOn(this)) || mapped0 == ASPECT) {
            if (event.action == KeyEvent.ACTION_UP && event.repeatCount == 0) toggleAspect()
            return true
        }
        if (mapped0 == KEYBOARD) {
            if (event.action == KeyEvent.ACTION_UP && event.repeatCount == 0) showKeyboard()
            return true
        }
        // Yellow button: Internal Speaker <-> Bluetooth + Internal (unless set up for something else).
        if (code == KeyEvent.KEYCODE_PROG_YELLOW && mapped0 == null && yellowSoundOn(this)) {
            if (event.action == KeyEvent.ACTION_UP && event.repeatCount == 0) {
                Thread {
                    val msg = SoundSwitcher.toggle(applicationContext)
                    handler.post { toast(msg) }
                }.start()
            }
            return true
        }
        // CH+ / CH- while PEO TV GO is in front: next / previous channel. Other apps get the button as normal.
        if ((code == KeyEvent.KEYCODE_CHANNEL_UP || code == KeyEvent.KEYCODE_CHANNEL_DOWN) &&
            mapped0 == null && lastApp == PeoChannels.PACKAGE
        ) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
                !peoChannels.step(next = code == KeyEvent.KEYCODE_CHANNEL_UP)
            ) toast("Open a channel first")
            return true
        }
        // Colour buttons etc. pass through unless you've set them up for something.
        if (code in NORMAL_KEYS && mapped0 == null) return false
        // The remote's YouTube button (4065 on this TCL): straight to SmartTube, no YouTube flash.
        if (code == TCL_YOUTUBE_KEY && smartTubeEnabled(this)) {
            val tube = smartTubeIntent(this)
            if (tube != null) {
                if (event.action == KeyEvent.ACTION_UP && event.repeatCount == 0) start(tube)
                return true
            }
        }
        // Buttons Android doesn't know (some app buttons) are told apart by their hardware code.
        val id = if (code == KeyEvent.KEYCODE_UNKNOWN) "scan${event.scanCode}" else code.toString()

        // Learning a remote button: the next app button pressed gets the chosen app.
        val p = prefs(this)
        val learning = p.getString(LEARN_TARGET, null)
        val learnUntil = p.getLong(LEARN_UNTIL, 0L)
        if (learning != null && System.currentTimeMillis() < learnUntil) {
            if (event.action == KeyEvent.ACTION_UP) {
                p.edit().putString("$MAP_PREFIX$id", learning).remove(LEARN_TARGET).apply()
                Log.i(TAG, "button $id now opens $learning")
                toast("Done: that button now opens ${labelOf(learning)}")
            }
            return true
        }

        // A button you've set up opens its app; Disney+, Stan and TCL Channel do nothing otherwise.
        val target = p.getString("$MAP_PREFIX$id", null)
            ?: return if (id in SILENT_BUTTONS) true else false
        if (target == KEYBOARD) {
            if (event.action == KeyEvent.ACTION_UP && event.repeatCount == 0) showKeyboard()
            return true
        }
        if (target == ASPECT) {
            if (event.action == KeyEvent.ACTION_UP && event.repeatCount == 0) toggleAspect()
            return true
        }
        if (event.action == KeyEvent.ACTION_UP && event.repeatCount == 0) {
            val pm = packageManager
            val intent = pm.getLeanbackLaunchIntentForPackage(target) ?: pm.getLaunchIntentForPackage(target)
            if (target in browsers()) lastUserBrowser = SystemClock.uptimeMillis()
            if (intent != null) start(intent) else toast("${labelOf(target)} isn't installed")
        }
        return true
    }

    /**
     * Brings up the TV's own on-screen keyboard, even after typing from the phone kept it hidden:
     * tells Android to show it regardless of other keyboards, then taps the text box in focus.
     */
    private fun showKeyboard() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                softKeyboardController.setShowMode(AccessibilityService.SHOW_MODE_IGNORE_HARD_KEYBOARD)
            }
        } catch (t: Throwable) { Log.w(TAG, "keyboard mode", t) }
        val root = rootInActiveWindow
        val focused = root?.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT)
        val box = focused?.takeIf { it.isEditable } ?: root?.let { findEditable(it, 0) }
        if (box == null) {
            toast("No text box on screen")
            return
        }
        box.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_FOCUS)
        box.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun findEditable(n: android.view.accessibility.AccessibilityNodeInfo, depth: Int): android.view.accessibility.AccessibilityNodeInfo? {
        if (n.isEditable && n.isVisibleToUser) return n
        if (depth > 25) return null
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            findEditable(c, depth + 1)?.let { return it }
        }
        return null
    }

    private fun toggleAspect() {
        Thread {
            val msg = AspectSwitcher.toggle(applicationContext)
            handler.post { toast(msg) }
        }.start()
    }

    override fun onInterrupt() {}

    private fun openLauncher(force: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (!force && now - lastHome < 1_500) return
        lastHome = now
        Log.i(TAG, "opening launcher over Google home")
        start(Intent(this, MainActivity::class.java))
    }

    private fun openSmartTube() {
        if (!smartTubeEnabled(this)) return
        val now = SystemClock.uptimeMillis()
        if (now - lastTube < 1_500) return
        val intent = smartTubeIntent(this)
        if (intent == null) {
            Log.i(TAG, "YouTube in front but SmartTube not found")
            return
        }
        lastTube = now
        Log.i(TAG, "opening SmartTube instead of YouTube")
        start(intent)
    }

    private fun start(intent: Intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
        } catch (e: Exception) {
            Log.w(TAG, "could not open $intent", e)
        }
    }

    private fun toast(text: String) {
        Bubble.show(this, text)
    }

    private fun labelOf(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) {
        pkg
    }

    companion object {
        private const val TAG = "FamilyHome"
        private const val WATCH_MS = 2_000L
        private const val GOOGLE_HOME = "com.google.android.apps.tv.launcherx"
        private const val TCL_YOUTUBE_KEY = 4065
        private const val HOLD_MS = 700L

        fun yellowSoundOn(c: Context) = prefs(c).getBoolean("yellow_sound", true)
        fun setYellowSound(c: Context, on: Boolean) = prefs(c).edit().putBoolean("yellow_sound", on).apply()
        fun redGuestOn(c: Context) = prefs(c).getBoolean("red_guest", true)
        fun setRedGuest(c: Context, on: Boolean) = prefs(c).edit().putBoolean("red_guest", on).apply()
        fun blueAspectOn(c: Context) = prefs(c).getBoolean("blue_aspect", true)
        fun setBlueAspect(c: Context, on: Boolean) = prefs(c).edit().putBoolean("blue_aspect", on).apply()
        fun keyHelperOn(c: Context) = prefs(c).getBoolean("key_helper", true)

        fun setKeyHelperOn(c: Context, on: Boolean) {
            prefs(c).edit().putBoolean("key_helper", on).apply()
        }

        /** Disney+, Stan and TCL Channel buttons: do nothing unless you set them up. */
        private val SILENT_BUTTONS = setOf("4141", "scan762", "4136", "scan654", "4020", "scan456")
        private const val GOOGLE_HOME_SCREEN = "com.google.android.apps.tv.launcherx.home.HomeActivity"
        const val YOUTUBE = "com.google.android.youtube.tv"

        /** Known SmartTube builds; any other app whose name contains "SmartTube" also counts. */
        private val SMARTTUBE = listOf(
            "com.teamsmart.videomanager.tv",
            "com.liskovsoft.smarttubetv.beta",
            "com.liskovsoft.smarttubetv",
        )

        private const val LEARN_TARGET = "learn_target"
        private val GOOGLE_PANELS = listOf("setting", "panel", "input", "notification", "account", "profile",
            "search", "dialog", "picker", "voice", "assistant", "permission")
        const val ASPECT = "@aspect"
        const val KEYBOARD = "@keyboard"
        const val SHOW_CODE = "@showcode"
        private val NAV_KEYS = setOf(
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME,
        )
        private const val LEARN_UNTIL = "learn_until"
        private const val MAP_PREFIX = "button_"

        /** Keys that always keep their normal job and can never be re-assigned. */
        private val NORMAL_KEYS = setOf(
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE,
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE,
            KeyEvent.KEYCODE_MUTE, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_SLEEP, KeyEvent.KEYCODE_WAKEUP,
            KeyEvent.KEYCODE_TV_POWER, KeyEvent.KEYCODE_MENU,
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

        /** The helper runs in its own process, so always re-read what the launcher saved. */
        @Suppress("DEPRECATION")
        private fun prefs(c: Context) = c.getSharedPreferences("options", Context.MODE_MULTI_PROCESS)

        fun smartTubeEnabled(c: Context) = prefs(c).getBoolean("youtube_to_smarttube", true)

        fun setSmartTubeEnabled(c: Context, on: Boolean) {
            prefs(c).edit().putBoolean("youtube_to_smarttube", on).apply()
        }

        /** Apps that can open web links. */
        fun browserPackages(c: Context): Set<String> = try {
            val view = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://example.com"))
                .addCategory(Intent.CATEGORY_BROWSABLE)
            @Suppress("DEPRECATION")
            c.packageManager.queryIntentActivities(view, android.content.pm.PackageManager.MATCH_ALL)
                .map { it.activityInfo.packageName }
                .filter { it != c.packageName }
                .toSet()
        } catch (_: Exception) {
            emptySet()
        }

        /** Apps whose surprise browser pop-ups get blocked. TFlix is on by default. */
        fun blockedApps(c: Context): Set<String> {
            val p = prefs(c)
            if (p.getBoolean(BLOCK_SET_CHOSEN, false)) return p.getStringSet(BLOCK_SET, emptySet()) ?: emptySet()
            return findByName(c, "tflix")
        }

        fun setBlockedApps(c: Context, apps: Set<String>) {
            prefs(c).edit().putStringSet(BLOCK_SET, apps).putBoolean(BLOCK_SET_CHOSEN, true).apply()
        }

        private const val BLOCK_SET = "popup_block"
        private const val BLOCK_SET_CHOSEN = "popup_block_chosen"

        private fun findByName(c: Context, name: String): Set<String> {
            val pm = c.packageManager
            val out = HashSet<String>()
            for (cat in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
                @Suppress("DEPRECATION")
                for (ri in pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(cat), 0)) {
                    if (ri.loadLabel(pm).toString().replace(" ", "").contains(name, ignoreCase = true)) {
                        out.add(ri.activityInfo.packageName)
                    }
                }
            }
            return out
        }

        fun smartTubeIntent(c: Context): Intent? {
            val pm = c.packageManager
            for (pkg in SMARTTUBE) {
                val i = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg)
                if (i != null) return i
            }
            // Any other build: look for a TV app named "SmartTube".
            val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
            @Suppress("DEPRECATION")
            for (ri in pm.queryIntentActivities(query, 0)) {
                val label = ri.loadLabel(pm).toString().replace(" ", "")
                if (label.contains("smarttube", ignoreCase = true)) {
                    return Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
                        .setClassName(ri.activityInfo.packageName, ri.activityInfo.name)
                }
            }
            return null
        }

        /** The next app button pressed within 20 seconds will open [pkg]. */
        fun startLearning(c: Context, pkg: String) { // pkg may also be ASPECT or SHOW_CODE
            prefs(c).edit()
                .putString(LEARN_TARGET, pkg)
                .putLong(LEARN_UNTIL, System.currentTimeMillis() + 20_000)
                .apply()
        }

        /** Names for this TCL remote's app buttons (codes from the cleanyourtv project). */
        private val BUTTON_NAMES = mapOf(
            "4065" to "YouTube", "4062" to "Netflix", "4099" to "Prime Video", "4136" to "Stan",
            "scan654" to "Stan", "4020" to "TCL Channel", "4141" to "Disney+", "4001" to "TV",
            "4159" to "Web", "4137" to "TCL Home",
        )

        /** One line per remote button that does something special, e.g. "Stan button → Browser". */
        fun describeButtons(c: Context): List<String> {
            val pm = c.packageManager
            fun label(pkg: String) = try {
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            } catch (_: Exception) {
                pkg
            }
            val out = ArrayList<String>()
            out.add("Gear button → Settings")
            if (smartTubeEnabled(c) && smartTubeIntent(c) != null) out.add("YouTube button → SmartTube")
            if (pm.getLaunchIntentForPackage(PeoChannels.PACKAGE) != null) out.add("CH+ / CH- → change channel in PEO TV GO")
            for ((k, v) in prefs(c).all) {
                if (!k.startsWith(MAP_PREFIX) || v !is String) continue
                val id = k.removePrefix(MAP_PREFIX)
                val name = BUTTON_NAMES[id] ?: "Button $id"
                out.add("$name button → " + when (v) {
                    ASPECT -> "16:9 / Zoom 2"
                    KEYBOARD -> "Show keyboard"
                    else -> label(v)
                })
            }
            return out
        }

        fun clearButtons(c: Context) {
            val p = prefs(c)
            val e = p.edit()
            p.all.keys.filter { it.startsWith(MAP_PREFIX) }.forEach { e.remove(it) }
            e.remove(LEARN_TARGET).apply()
        }
    }
}
