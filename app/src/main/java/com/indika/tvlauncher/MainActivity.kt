package com.indika.tvlauncher

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private lateinit var repo: AppRepository
    private lateinit var adapter: AppAdapter
    private lateinit var grid: RecyclerView
    private lateinit var layout: GridLayoutManager
    private lateinit var rotator: PhotoRotator
    private lateinit var dim: View
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val tasksPoll = object : Runnable {
        override fun run() {
            refreshTasks()
            mainHandler.postDelayed(this, TASKS_EVERY_MS)
        }
    }
    private val io = Executors.newSingleThreadExecutor()
    private var showHidden = false

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = reloadApps()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        repo = AppRepository(this)
        grid = findViewById(R.id.grid)
        dim = findViewById(R.id.dim)

        adapter = AppAdapter(
            columns = COLUMNS,
            onClick = ::launch,
            onLongClick = ::showAppMenu,
            onUpFromFirstRow = {
                grid.smoothScrollToPosition(0)
                findViewById<View>(R.id.homePill).requestFocus()
            },
            // Back on the first row of apps: scroll up so the photo shows again.
            onFirstRowFocused = {
                if (grid.computeVerticalScrollOffset() > 0) grid.post { grid.smoothScrollToPosition(0) }
            },
        )
        layout = GridLayoutManager(this, COLUMNS).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int) = if (position == 0) COLUMNS else 1
            }
        }
        grid.layoutManager = layout
        grid.adapter = adapter
        grid.itemAnimator = null
        grid.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                // Darken the photo as you move down into the app rows.
                val offset = rv.computeVerticalScrollOffset()
                dim.alpha = (offset / (rv.height * 0.45f)).coerceIn(0f, 0.75f)
            }
        })

        val profile: ImageView = findViewById(R.id.profile)
        profile.outlineProvider = ViewOutlineProvider.BACKGROUND
        profile.clipToOutline = true

        rotator = PhotoRotator(this, findViewById(R.id.photoA), findViewById(R.id.photoB), profile) { caption, index, total ->
            adapter.updateHeader(caption, index, total)
        }

        val settings = findViewById<View>(R.id.settings)
        val homePill = findViewById<View>(R.id.homePill)
        settings.setOnClickListener { safeStart(Intent(Settings.ACTION_SETTINGS)) }
        settings.setOnLongClickListener { showLauncherMenu(); true }
        homePill.setOnClickListener { focusApp(0) }
        val profileBox = findViewById<View>(R.id.profileBox)
        profileBox.setOnClickListener { showLauncherMenu() }

        // Top bar buttons: grow a little when selected, and Down goes back to the apps.
        val lift = 1.1f
        val restAlpha = 0.5f // see-through until selected
        for (b in listOf(profileBox, homePill, settings)) {
            b.alpha = restAlpha
            b.setOnFocusChangeListener { v, focused ->
                val s = if (focused) lift else 1f
                v.animate().scaleX(s).scaleY(s).alpha(if (focused) 1f else restAlpha)
                    .setDuration(150).start()
            }
            b.setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (event.action == KeyEvent.ACTION_DOWN) focusApp(0)
                    true
                } else {
                    false
                }
            }
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(packageReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(packageReceiver, filter)
        }

        requestPhotoPermissionIfNeeded()
        takeTasksUrl(intent)
        adapter.tasks = TasksFeed.cached(this)
        applyClockStyle()
        reloadApps()
    }

    override fun onStart() {
        super.onStart()
        HelperGuard.ensure(this)
        checkForUpdate(force = false)
        rotator.start()
        applyFestival()
        // First time the TV is used each day: show the vision board (not in guest mode).
        if (!VisionBoardActivity.guestMode(this) && VisionBoardActivity.files(this).isNotEmpty() &&
            VisionBoardActivity.firstOpenToday(this)
        ) {
            showVisionBoard()
        }
        mainHandler.removeCallbacks(tasksPoll)
        mainHandler.post(tasksPoll)
    }

    override fun onStop() {
        rotator.stop()
        phoneUpload?.stop()
        mainHandler.removeCallbacks(tasksPoll)
        super.onStop()
    }

    /** The setup file on the PC sends the private Google Tasks link this way. */
    private fun takeTasksUrl(i: Intent?) {
        val url = i?.getStringExtra("tasks_url") ?: return
        if (url.startsWith("https://")) {
            TasksFeed.setUrl(this, url)
            refreshTasks()
        }
    }

    private fun refreshTasks() {
        if (io.isShutdown || !TasksFeed.hasUrl(this)) return
        io.execute {
            val list = TasksFeed.fetch(this) ?: return@execute
            runOnUiThread { if (!isDestroyed) adapter.tasks = list }
        }
    }

    override fun onDestroy() {
        unregisterReceiver(packageReceiver)
        rotator.shutdown()
        io.shutdownNow()
        super.onDestroy()
    }

    /** Pressing Home while already on the launcher jumps back to the top. */
    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        takeTasksUrl(intent)
        focusApp(0)
    }

    @Deprecated("Launcher handles Back itself")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        // A launcher never closes on Back; just return to the first app.
        focusApp(0)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        rotator.start()
    }

    private fun photoPermission() =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun requestPhotoPermissionIfNeeded() {
        if (checkSelfPermission(photoPermission()) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(photoPermission()), 1)
        }
    }

    private fun reloadApps() {
        if (io.isShutdown) return
        io.execute {
            val list = repo.load(showHidden)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                adapter.submit(list)
                if (currentFocus == null || !grid.hasFocus() && currentFocus?.id != R.id.settings) {
                    focusApp(0)
                }
            }
        }
    }

    private fun focusApp(i: Int) {
        if (adapter.apps.isEmpty()) return
        val target = i.coerceIn(0, adapter.apps.size - 1) + 1
        if (target <= COLUMNS) grid.scrollToPosition(0) else grid.scrollToPosition(target)
        grid.post { layout.findViewByPosition(target)?.requestFocus() }
    }

    private fun launch(app: AppEntry) {
        // The YouTube tile opens SmartTube straight away when that option is on.
        if (app.key == HomeButtonService.YOUTUBE && HomeButtonService.smartTubeEnabled(this)) {
            val tube = HomeButtonService.smartTubeIntent(this)
            if (tube != null) {
                safeStart(tube.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            }
        }
        safeStart(app.launchIntent)
    }

    private fun safeStart(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Bubble.show(this, "Couldn't open that")
        }
    }

    private var previewUntil = 0L
    private var previewKind: Festivals.Kind? = null

    private fun applyFestival() {
        val decor = findViewById<DecorView>(R.id.decor)
        if (System.currentTimeMillis() < previewUntil && previewKind != null) {
            decor.kind = previewKind
            adapter.festival = when (previewKind) {
                Festivals.Kind.CHRISTMAS -> "Merry Christmas"
                Festivals.Kind.VESAK -> "Happy Vesak"
                Festivals.Kind.AWURUDU -> "Subha Aluth Avuruddak Wewa!"
                else -> "Full Moon Poya Day"
            }
            return
        }
        val season = Festivals.today(this)
        decor.kind = season?.kind
        adapter.festival = season?.greeting ?: ""
    }

    /** Shows each decoration for 20 seconds, one after another, to try them out. */
    private fun previewDecorations() {
        val kinds = listOf(Festivals.Kind.CHRISTMAS, Festivals.Kind.VESAK, Festivals.Kind.AWURUDU, Festivals.Kind.POYA)
        kinds.forEachIndexed { i, k ->
            mainHandler.postDelayed({
                previewKind = k
                previewUntil = System.currentTimeMillis() + 20_000
                applyFestival()
            }, i * 20_000L)
        }
        mainHandler.postDelayed({ previewUntil = 0; applyFestival() }, kinds.size * 20_000L)
    }

    private fun showVisionBoard() {
        if (VisionBoardActivity.files(this).isEmpty()) {
            Bubble.show(this, "Add pictures to Pictures/VisionBoard first")
            return
        }
        startActivity(Intent(this, VisionBoardActivity::class.java))
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private var update: Updater.Latest? = null
    private var updateToastShown = false

    private fun checkForUpdate(force: Boolean) {
        if (io.isShutdown) return
        io.execute {
            val latest = Updater.check(this, force)
            runOnUiThread {
                update = latest
                if (latest != null && (!updateToastShown || force)) {
                    updateToastShown = true
                    Bubble.show(this, "Launcher update ${latest.name} is ready: open the menu to install")
                } else if (latest == null && force) {
                    Bubble.show(this, "You have the newest launcher (${Updater.currentName(this)})")
                }
            }
        }
    }

    private fun installUpdate() {
        Bubble.show(this, "Downloading the update...")
        io.execute {
            val ok = Updater.install(this)
            if (!ok) runOnUiThread {
                Bubble.show(this, "Couldn't download the update, try again later")
            }
        }
    }

    private var phoneUpload: PhoneUpload? = null

    /** Shows the address where a phone on the same Wi-Fi can send an app file to install. */
    private fun phoneInstallPage(): MenuSheet.Page {
        phoneUpload?.stop()
        val app = applicationContext
        val upload = PhoneUpload(
            File(cacheDir, "from-phone.apk"),
            onStart = { runOnUiThread { if (!isDestroyed) Bubble.show(this, "Receiving the app from your phone...") } },
            onFile = { Updater.installFile(app, it) },
        )
        val address = upload.start()
        phoneUpload = upload
        return MenuSheet.Page("From your phone", "Works for 10 minutes") {
            if (address == null) listOf(I("The TV isn't on your home Wi-Fi."))
            else listOf(
                I("1. Connect the phone to the same Wi-Fi as this TV, with its VPN off."),
                I("2. Open this address in the phone's browser:"),
                MenuSheet.Item.Action(address, close = false) {},
                I("3. Choose the app file and send it."),
                I("4. Choose Install when this TV asks."),
            )
        }
    }

    private fun clockStyle() = getSharedPreferences("launcher", MODE_PRIVATE)
        .getInt("clock_style", 0).coerceIn(0, CLOCK_NAMES.size - 1)

    /** 0 = digital 24-hour, 1 = digital 12-hour, 2 = analog. */
    private fun applyClockStyle() {
        val box = findViewById<View>(R.id.clockBox)
        val au = findViewById<android.widget.TextClock>(R.id.clock)
        val lk = findViewById<android.widget.TextClock>(R.id.clockLk)
        val analog = findViewById<View>(R.id.analogClock)
        val big = findViewById<View>(R.id.bigClock)
        big.visibility = if (clockStyle() == 3) View.VISIBLE else View.GONE
        mainHandler.removeCallbacks(clockSwap)
        when (clockStyle()) {
            3 -> {
                box.visibility = View.GONE
                analog.visibility = View.GONE
            }
            2 -> {
                box.visibility = View.GONE
                analog.visibility = View.VISIBLE
            }
            else -> {
                val pattern = if (clockStyle() == 1) "h:mm a" else "HH:mm"
                au.format12Hour = "'\uD83C\uDDE6\uD83C\uDDFA '$pattern" // 🇦🇺
                au.format24Hour = au.format12Hour
                lk.format12Hour = "'\uD83C\uDDF1\uD83C\uDDF0 '$pattern" // 🇱🇰
                lk.format24Hour = lk.format12Hour
                au.visibility = View.VISIBLE
                au.alpha = 1f
                au.translationY = 0f
                lk.visibility = View.INVISIBLE
                showingLk = false
                box.visibility = View.VISIBLE
                analog.visibility = View.GONE
                mainHandler.postDelayed(clockSwap, AU_MS)
            }
        }
    }

    /** Australian time for a while, then Sri Lankan time, sliding up with a small bounce. */
    private var showingLk = false
    private val clockSwap = object : Runnable {
        override fun run() {
            val au = findViewById<View>(R.id.clock)
            val lk = findViewById<View>(R.id.clockLk)
            val out = if (showingLk) lk else au
            val into = if (showingLk) au else lk
            val shift = 18 * resources.displayMetrics.density
            out.animate().translationY(-shift).alpha(0f).setDuration(240)
                .setInterpolator(android.view.animation.AccelerateInterpolator())
                .withEndAction {
                    out.visibility = View.INVISIBLE
                    into.visibility = View.VISIBLE
                    into.translationY = shift
                    into.alpha = 0f
                    into.animate().translationY(0f).alpha(1f).setDuration(420)
                        .setInterpolator(android.view.animation.OvershootInterpolator(1.6f))
                        .start()
                }
                .start()
            showingLk = !showingLk
            mainHandler.postDelayed(this, if (showingLk) LK_MS else AU_MS)
        }
    }

    // ======================= Menu (side panel) =======================

    private val sheet by lazy { MenuSheet(this) }
    private fun toast(t: String) = Bubble.show(this, t)
    private fun I(t: String) = MenuSheet.Item.Info(t)

    /** Hold OK on the settings button (or select the profile picture) for launcher options. */
    private fun showLauncherMenu() = sheet.show(mainPage())

    private fun mainPage() = MenuSheet.Page("Family Home", "Version ${Updater.currentName(this)}") {
        val list = ArrayList<MenuSheet.Item>()
        update?.let { u ->
            list += MenuSheet.Item.Action("Update to ${u.name}", "A new version is ready", accent = true) { installUpdate() }
        }
        list += MenuSheet.Item.Nav("Photos", "Reload, photo folder") { photosPage() }
        list += MenuSheet.Item.Nav("Apps", "Hidden apps, browser pop-ups") { appsPage() }
        list += MenuSheet.Item.Nav("Clock", CLOCK_NAMES[clockStyle()]) { clockPage() }
        list += MenuSheet.Item.Nav("Remote buttons", "Shortcuts, 16:9 / Zoom 2") { remotePage() }
        list += MenuSheet.Item.Toggle("Guest mode", "Red button · no vision board", VisionBoardActivity.guestMode(this)) {
            val on = !VisionBoardActivity.guestMode(this)
            VisionBoardActivity.setGuestMode(this, on)
            toast(if (on) "Guest mode on" else "Guest mode off")
        }
        list += MenuSheet.Item.Nav("Extras", "Vision board, festivals") { extrasPage() }
        list += MenuSheet.Item.Nav("Updates", "Check for a new version") { updatesPage() }
        list
    }

    private fun photosPage() = MenuSheet.Page("Photos") {
        listOf(
            MenuSheet.Item.Action("Reload photos", "Pick up newly copied pictures") { rotator.start(); toast("Reloading photos") },
            MenuSheet.Item.Nav("Where do photos go?") {
                MenuSheet.Page("Photo folders", "Copy pictures into any of these on the TV") {
                    rotator.folders().map { I(it.path) } +
                        I("Name one picture profile.jpg to use it as the round picture at the top left.")
                }
            },
        )
    }

    private fun appsPage() = MenuSheet.Page("Apps") {
        listOf(
            MenuSheet.Item.Toggle("Show hidden apps", null, showHidden) { showHidden = !showHidden; reloadApps() },
            MenuSheet.Item.Nav("Block browser pop-ups", "Apps that can't throw you into the browser") { popupPage() },
            MenuSheet.Item.Toggle("Cover Prime Video ads", "Mutes and shows a photo with the ad countdown", PrimeAdGuard.coverOn(this)) {
                PrimeAdGuard.setCover(this, !PrimeAdGuard.coverOn(this))
            },
        )
    }

    private fun popupPage() = MenuSheet.Page("Block pop-ups", "Ticked apps can't open ads in the browser") {
        val blocked = HomeButtonService.blockedApps(this)
        adapter.apps.map { app ->
            MenuSheet.Item.Choice(app.label, null, app.key in blocked) {
                val set = HomeButtonService.blockedApps(this).toMutableSet()
                if (!set.remove(app.key)) set.add(app.key)
                HomeButtonService.setBlockedApps(this, set)
            }
        }
    }

    private fun clockPage() = MenuSheet.Page("Clock") {
        CLOCK_NAMES.mapIndexed { i, name ->
            MenuSheet.Item.Choice(name, null, clockStyle() == i) {
                getSharedPreferences("launcher", MODE_PRIVATE).edit().putInt("clock_style", i).commit()
                applyClockStyle()
            }
        }
    }

    private fun remotePage() = MenuSheet.Page("Remote buttons") {
        val full = HomeButtonService.keyHelperOn(this)
        val list = ArrayList<MenuSheet.Item>()
        list += MenuSheet.Item.Nav("What the buttons do") {
            MenuSheet.Page("Button shortcuts") {
                HomeButtonService.describeButtons(this).map { I(it) } +
                    listOfNotNull(
                        if (HomeButtonService.blueAspectOn(this)) I("Blue button → 16:9 / Zoom 2") else null,
                        if (HomeButtonService.redGuestOn(this)) I("Red button → Guest mode") else null,
                        if (HomeButtonService.yellowSoundOn(this)) I("Yellow button → Internal / Bluetooth + Internal") else null,
                    )
            }
        }
        list += MenuSheet.Item.Action("Switch 16:9 / Zoom 2 now", close = false) {
            Thread {
                val msg = AspectSwitcher.toggle(applicationContext)
                runOnUiThread { toast(msg) }
            }.start()
        }
        list += MenuSheet.Item.Toggle("Blue button = 16:9 / Zoom 2", null, HomeButtonService.blueAspectOn(this)) {
            HomeButtonService.setBlueAspect(this, !HomeButtonService.blueAspectOn(this))
        }
        list += MenuSheet.Item.Toggle("Yellow button = Speakers", "Internal ⇄ Bluetooth + Internal", HomeButtonService.yellowSoundOn(this)) {
            HomeButtonService.setYellowSound(this, !HomeButtonService.yellowSoundOn(this))
        }
        list += MenuSheet.Item.Action("Switch speakers now", close = false) {
            toast(SoundSwitcher.toggle(applicationContext))
        }
        list += MenuSheet.Item.Toggle("Red button = Guest mode", null, HomeButtonService.redGuestOn(this)) {
            HomeButtonService.setRedGuest(this, !HomeButtonService.redGuestOn(this))
        }
        list += MenuSheet.Item.Nav("Set up a button", "Make a button open an app") { buttonAppPage() }
        list += MenuSheet.Item.Action("Set a button for 16:9 / Zoom 2", "Then press it within 20 seconds") {
            HomeButtonService.startLearning(this, HomeButtonService.ASPECT)
            toast("Now press the button you want")
        }
        list += MenuSheet.Item.Action("Set a button to show the keyboard", "For when typing from the phone hid it") {
            HomeButtonService.startLearning(this, HomeButtonService.KEYBOARD)
            toast("Now press the button you want (e.g. green or yellow)")
        }
        list += MenuSheet.Item.Action("Show a button's code", "Then press any button") {
            HomeButtonService.startLearning(this, HomeButtonService.SHOW_CODE)
            toast("Now press any button")
        }
        list += MenuSheet.Item.Nav(
            "Button helper: " + if (full) "Full" else "Light",
            if (full) "Shortcuts work; hold gear for power menu" else "Shortcuts off; power and volume hold normally",
        ) {
            MenuSheet.Page("Button helper") {
                listOf(
                    MenuSheet.Item.Choice("Full", "Shortcuts work. Hold the gear button for restart / turn off.", full) {
                        HomeButtonService.setKeyHelperOn(this, true)
                    },
                    MenuSheet.Item.Choice("Light", "Holding power and volume work normally. Shortcuts stop.", !full) {
                        HomeButtonService.setKeyHelperOn(this, false)
                    },
                )
            }
        }
        list += MenuSheet.Item.Nav("Reset buttons", "Back to normal (YouTube still opens SmartTube)") {
            MenuSheet.Page("Reset buttons?", "Buttons you set up go back to what they did before") {
                listOf(
                    MenuSheet.Item.Action("Reset", accent = true) {
                        HomeButtonService.clearButtons(this)
                        toast("Remote buttons are back to normal")
                    },
                    MenuSheet.Item.Action("Cancel") {},
                )
            }
        }
        list
    }

    /** Choose an app, then press the remote button (e.g. Stan) that should open it. */
    private fun buttonAppPage() = MenuSheet.Page("Which app?", "Then press the remote button for it") {
        adapter.apps.map { app ->
            MenuSheet.Item.Action(app.label) {
                HomeButtonService.startLearning(this, app.key)
                Bubble.show(this, "Now press the button that should open ${app.label}")
            }
        }
    }

    private fun extrasPage() = MenuSheet.Page("Extras") {
        listOf(
            MenuSheet.Item.Action("Show the vision board") { showVisionBoard() },
            MenuSheet.Item.Action("Preview festival decorations") { previewDecorations() },
            MenuSheet.Item.Action("Continue watching test (read-only)", "What the TV's Watch Next list shows us", close = false) {
                Thread {
                    val lines = try { WatchNextProbe.run(applicationContext) } catch (t: Throwable) { listOf("Test crashed: $t") }
                    runOnUiThread { sheet.push(MenuSheet.Page("Watch Next test") { lines.map { I(it) } }) }
                }.start()
            },
            MenuSheet.Item.Action("Sound output test (read-only)", "Finds the speaker setting for the yellow button", close = false) {
                toast("Testing...")
                Thread {
                    val lines = try { SoundProbe.run(applicationContext) } catch (t: Throwable) { listOf("Test crashed: $t") }
                    runOnUiThread { sheet.push(MenuSheet.Page("Sound test") { lines.map { I(it) } }) }
                }.start()
            },
        )
    }

    private fun installLiveTv() {
        toast("Downloading Live TV...")
        Thread {
            val problem = Updater.installExtra(applicationContext, "live-tv.apk")
            if (problem != null) runOnUiThread { toast(problem) }
        }.start()
    }

    private fun updatesPage() = MenuSheet.Page("Updates", "Now on version ${Updater.currentName(this)}") {
        listOfNotNull(
            update?.let { u -> MenuSheet.Item.Action("Update to ${u.name}", accent = true) { installUpdate() } },
            MenuSheet.Item.Action("Check for updates") { checkForUpdate(force = true) },
            MenuSheet.Item.Action("Install the Live TV app", "PEO's Local Variety channels, or its newest version") { installLiveTv() },
            MenuSheet.Item.Nav("Install an app from your phone", "Send an .apk over your Wi-Fi") { phoneInstallPage() },
        )
    }

    /** Hold OK on an app to move, hide or inspect it. */
    private fun showAppMenu(app: AppEntry, pos: Int) = sheet.show(
        MenuSheet.Page(app.label) {
            listOf(
                MenuSheet.Item.Action("Open") { launch(app) },
                MenuSheet.Item.Action("Move to front") { moveApp(pos, 0) },
                MenuSheet.Item.Action("Move left") { moveApp(pos, pos - 1) },
                MenuSheet.Item.Action("Move right") { moveApp(pos, pos + 1) },
                MenuSheet.Item.Action(if (app.hidden) "Unhide" else "Hide") {
                    repo.setHidden(app.key, !app.hidden); reloadApps()
                },
                MenuSheet.Item.Action("App info") {
                    safeStart(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.key}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                },
            )
        }
    )

    private fun moveApp(from: Int, to: Int) {
        val list = adapter.apps.toMutableList()
        if (from !in list.indices || to !in list.indices || from == to) return
        val item = list.removeAt(from)
        list.add(to, item)
        repo.saveOrder(list.map { it.key })
        adapter.submit(list)
        focusApp(to)
    }

    private companion object {
        const val TASKS_EVERY_MS = 10 * 60_000L
        const val AU_MS = 8_000L
        const val LK_MS = 5_000L
        val CLOCK_NAMES = arrayOf("Digital, 24-hour", "Digital, 12-hour", "Analog", "Big clock (Couch TV style)")
        const val COLUMNS = 5
    }
}
