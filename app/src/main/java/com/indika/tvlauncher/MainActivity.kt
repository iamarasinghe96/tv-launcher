package com.indika.tvlauncher

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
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
            Toast.makeText(this, "Couldn't open that", Toast.LENGTH_SHORT).show()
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
            Toast.makeText(this, "Add pictures to Pictures/VisionBoard first", Toast.LENGTH_LONG).show()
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
                    Toast.makeText(this, "Launcher update ${latest.name} is ready: open the menu to install", Toast.LENGTH_LONG).show()
                } else if (latest == null && force) {
                    Toast.makeText(this, "You have the newest launcher (${Updater.currentName(this)})", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun installUpdate() {
        Toast.makeText(this, "Downloading the update...", Toast.LENGTH_SHORT).show()
        io.execute {
            val ok = Updater.install(this)
            if (!ok) runOnUiThread {
                Toast.makeText(this, "Couldn't download the update, try again later", Toast.LENGTH_LONG).show()
            }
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

    private fun pickClockStyle() {
        AlertDialog.Builder(this)
            .setTitle("Clock style")
            .setSingleChoiceItems(CLOCK_NAMES, clockStyle()) { d, which ->
                getSharedPreferences("launcher", MODE_PRIVATE).edit().putInt("clock_style", which).apply()
                applyClockStyle()
                d.dismiss()
            }
            .show()
    }

    /** Tick the apps that shouldn't be allowed to throw you into the browser. */
    private fun pickPopupBlocking() {
        val apps = adapter.apps
        if (apps.isEmpty()) return
        val blocked = HomeButtonService.blockedApps(this).toMutableSet()
        val checked = BooleanArray(apps.size) { apps[it].key in blocked }
        AlertDialog.Builder(this)
            .setTitle("Block browser pop-ups from")
            .setMultiChoiceItems(apps.map { it.label }.toTypedArray(), checked) { _, which, on ->
                if (on) blocked.add(apps[which].key) else blocked.remove(apps[which].key)
            }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                HomeButtonService.setBlockedApps(this, blocked)
                Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Choose an app, then press the remote button (e.g. Stan) that should open it. */
    private fun pickAppForButton() {
        val apps = adapter.apps
        if (apps.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Which app should the button open?")
            .setItems(apps.map { it.label }.toTypedArray()) { _, which ->
                val app = apps[which]
                HomeButtonService.startLearning(this, app.key)
                Toast.makeText(
                    this,
                    "Now press the remote button that should open ${app.label} (e.g. Stan)",
                    Toast.LENGTH_LONG,
                ).show()
            }
            .show()
    }

    /** Hold OK on an app to move, hide or inspect it. */
    private fun showAppMenu(app: AppEntry, pos: Int) {
        val options = listOf(
            "Open",
            "Move to front",
            "Move left",
            "Move right",
            if (app.hidden) "Unhide" else "Hide",
            "App info",
        )
        AlertDialog.Builder(this)
            .setTitle(app.label)
            .setItems(options.toTypedArray()) { _, which ->
                when (which) {
                    0 -> launch(app)
                    1 -> moveApp(pos, 0)
                    2 -> moveApp(pos, pos - 1)
                    3 -> moveApp(pos, pos + 1)
                    4 -> {
                        repo.setHidden(app.key, !app.hidden)
                        reloadApps()
                    }
                    5 -> safeStart(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.key}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
            .show()
    }

    private fun moveApp(from: Int, to: Int) {
        val list = adapter.apps.toMutableList()
        if (from !in list.indices || to !in list.indices || from == to) return
        val item = list.removeAt(from)
        list.add(to, item)
        repo.saveOrder(list.map { it.key })
        adapter.submit(list)
        focusApp(to)
    }

    /** Hold OK on the settings button (or select the profile picture) for launcher options. */
    private fun showLauncherMenu() {
        val items = ArrayList<Pair<String, () -> Unit>>()
        update?.let { u -> items.add("Update to version ${u.name}" to { installUpdate() }) }
        items.add((if (showHidden) "Stop showing hidden apps" else "Show hidden apps") to {
            showHidden = !showHidden
            reloadApps()
        })
        items.add("Reload photos" to { rotator.start() })
        items.add("Where do my photos go?" to {
            AlertDialog.Builder(this)
                .setTitle("Photo folder")
                .setMessage(
                    "Copy photos into any of these folders on the TV:\n\n" +
                        rotator.folders().joinToString("\n") { it.path } +
                        "\n\nName one picture profile.jpg to use it as the round picture at the top left."
                )
                .setPositiveButton(android.R.string.ok, null)
                .show()
        })
        items.add("Remote buttons" to { showRemoteButtons() })
        items.add(("Clock style: " + CLOCK_NAMES[clockStyle()]) to { pickClockStyle() })
        items.add("Block browser pop-ups from apps" to { pickPopupBlocking() })
        items.add((if (VisionBoardActivity.guestMode(this)) "Guest mode: ON (turn off)" else "Guest mode: OFF (turn on)") to {
            val on = !VisionBoardActivity.guestMode(this)
            VisionBoardActivity.setGuestMode(this, on)
            Toast.makeText(
                this,
                if (on) "Guest mode on: no vision board" else "Guest mode off: vision board each morning",
                Toast.LENGTH_SHORT,
            ).show()
        })
        items.add("Show the vision board now" to { showVisionBoard() })
        items.add("Preview festival decorations" to { previewDecorations() })
        items.add((if (HomeButtonService.blueAspectOn(this)) "Blue button = 16:9 / Zoom 2: ON (turn off)" else "Blue button = 16:9 / Zoom 2: OFF (turn on)") to {
            val on = !HomeButtonService.blueAspectOn(this)
            HomeButtonService.setBlueAspect(this, on)
            Toast.makeText(this, if (on) "Blue button now switches 16:9 / Zoom 2" else "Blue button back to normal", Toast.LENGTH_SHORT).show()
        })
        items.add("Check for launcher updates (now ${Updater.currentName(this)})" to { checkForUpdate(force = true) })

        AlertDialog.Builder(this)
            .setTitle(R.string.app_name)
            .setItems(items.map { it.first }.toTypedArray()) { _, which -> items[which].second() }
            .show()
    }

    /** Read-only check: can the launcher see TCL's aspect-ratio setting? */
    private fun runAspectTest() {
        Toast.makeText(this, "Testing...", Toast.LENGTH_SHORT).show()
        Thread {
            val (verdict, report) = try { AspectProbe.run(applicationContext) } catch (t: Throwable) { "Test crashed: $t" to "" }
            runOnUiThread {
                AlertDialog.Builder(this)
                    .setTitle("Aspect ratio test")
                    .setMessage(verdict + "\n\n" + report.take(1500))
                    .setPositiveButton("OK", null)
                    .show()
            }
        }.start()
    }

    /** Which remote buttons open which app, plus setting one up and resetting them. */
    private fun showRemoteButtons() {
        val lines = HomeButtonService.describeButtons(this)
        val full = HomeButtonService.keyHelperOn(this)
        val items = lines + listOf(
            "+ Set up a button",
            "+ Set a button to switch 16:9 / Zoom 2",
            "Show a button's code",
            "Switch 16:9 / Zoom 2 now (test)",
            "Reset buttons to normal",
            if (full) "Button helper: FULL (switch to Light)" else "Button helper: LIGHT (switch to Full)",
        )
        AlertDialog.Builder(this)
            .setTitle("Remote buttons")
            .setItems(items.toTypedArray()) { _, which ->
                when (which - lines.size) {
                    0 -> pickAppForButton()
                    1 -> {
                        HomeButtonService.startLearning(this, HomeButtonService.ASPECT)
                        Toast.makeText(this, "Now press the button you want (within 20 seconds)", Toast.LENGTH_LONG).show()
                    }
                    2 -> {
                        HomeButtonService.startLearning(this, HomeButtonService.SHOW_CODE)
                        Toast.makeText(this, "Now press any button (within 20 seconds)", Toast.LENGTH_LONG).show()
                    }
                    3 -> Thread {
                        val msg = AspectSwitcher.toggle(applicationContext)
                        runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
                    }.start()
                    4 -> AlertDialog.Builder(this)
                        .setTitle("Reset remote buttons?")
                        .setMessage("Buttons you set up go back to what they did before. YouTube still opens SmartTube.")
                        .setPositiveButton("Reset") { _, _ ->
                            HomeButtonService.clearButtons(this)
                            Toast.makeText(this, "Remote buttons are back to normal", Toast.LENGTH_SHORT).show()
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                    5 -> AlertDialog.Builder(this)
                        .setTitle(if (full) "Switch to Light?" else "Switch to Full?")
                        .setMessage(
                            if (full) "Light: holding power (restart / turn off) and volume work normally again. " +
                                "Your custom buttons stop working, and Home briefly shows Google's screen first."
                            else "Full: your custom buttons work (YouTube to SmartTube, Stan, gear). " +
                                "Holding power or volume won't repeat; hold the gear button for the power menu instead."
                        )
                        .setPositiveButton("Switch") { _, _ ->
                            HomeButtonService.setKeyHelperOn(this, !full)
                            Toast.makeText(this, "Changes within a few seconds", Toast.LENGTH_SHORT).show()
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                    else -> showRemoteButtons() // tapping a line just keeps the list open
                }
            }
            .show()
    }

    private companion object {
        const val TASKS_EVERY_MS = 10 * 60_000L
        const val AU_MS = 8_000L
        const val LK_MS = 5_000L
        val CLOCK_NAMES = arrayOf("Digital, 24-hour", "Digital, 12-hour", "Analog", "Big clock (Couch TV style)")
        const val COLUMNS = 5
    }
}
