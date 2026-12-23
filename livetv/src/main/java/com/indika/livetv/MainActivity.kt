package com.indika.livetv

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import org.json.JSONObject

/**
 * Plays the "Local Variety" live channels of the owner's own PEO account like a TV:
 * a channel list, the CH button to change channel, and Rewind for past programmes. Everything comes from peomobile.com
 * itself, in a browser view; assets/page.js is the helper that runs in its pages.
 * PEO decides what the account may watch, as it does in any browser.
 */
class MainActivity : Activity() {
    /**
     * What's on screen. SITE = PEO's own page, for steps only it can do (a code, a new profile).
     * SETUP = the one-time Surfshark connection.
     * BAR and GUIDE lie over the picture: the Channels and Rewind buttons, and the Rewind panel.
     */
    private enum class Mode { WAIT, SIGN_IN, SITE, LIST, WATCH, BAR, GUIDE, SETUP }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var login: SavedLogin
    private lateinit var store: ChannelStore
    private lateinit var helper: String

    private lateinit var root: FrameLayout
    private lateinit var web: WebView
    private lateinit var cover: TextView
    private lateinit var signIn: LinearLayout
    private lateinit var mobile: EditText
    private lateinit var password: EditText
    private lateinit var remember: CheckBox
    private lateinit var signInNote: TextView
    private lateinit var listPanel: LinearLayout
    private lateinit var listTitle: TextView
    private lateinit var list: ListView
    private lateinit var label: TextView
    private lateinit var bar: LinearLayout
    private lateinit var guide: GuidePanel

    private var mode = Mode.WAIT
    private var channels = emptyList<Channel>()
    private var current = -1 // the channel that's on, or being opened
    private var openedAt = 0L
    private var hardOpened = false // this channel was already retried with a full page load
    private var show: Show? = null // a past programme from the Rewind panel, instead of the live channel
    private var steppedAt = 0L
    private var warmed = false
    private var played = false // this channel has shown a picture
    private var lastTime = -1.0
    private var stuckSince = 0L
    private var pageSince = 0L
    private var refreshed = false // the channel list was read from PEO since the app opened
    private var readingList = false
    private var pending: SavedLogin.Login? = null // being tried now
    private var savedTried = false
    private var asking: AlertDialog? = null
    private var typed = ""
    private var visible = false
    private lateinit var link: VpnLink
    private var phone: PhoneSetup? = null
    private var siteOpen = false // Surfshark is ready, so PEO's site may be used
    private var askedVpn = false
    private var enteredAt = 0L
    private var firstTries = 0
    private var resumeChannel = false // left while watching: go back to that channel
    private lateinit var spinner: ProgressBar
    private lateinit var setup: LinearLayout
    private lateinit var setupText: TextView
    private lateinit var setupAddress: TextView
    private lateinit var setupSkip: Button

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        login = SavedLogin(this)
        store = ChannelStore(this)
        helper = assets.open("page.js").bufferedReader().use { it.readText() }
        channels = store.load()
        link = VpnLink.get(this)
        buildScreen()
    }

    override fun onStart() {
        super.onStart()
        visible = true
        web.onResume()
        label.visibility = View.GONE
        begin()
        main.removeCallbacks(tick)
        main.post(tick)
    }

    /** Off the screen, the channel is closed, so it doesn't keep one of the account's streams busy. */
    override fun onStop() {
        super.onStop()
        visible = false
        main.removeCallbacksAndMessages(null)
        siteOpen = false
        web.loadUrl("about:blank")
        web.onPause()
        phone?.stop()
        phone = null
        link.disconnect()
    }

    // ---- Surfshark ----

    /** Every time the app comes on screen: Surfshark first, then PEO. */
    private fun begin() {
        if (watching) resumeChannel = true
        siteOpen = false
        when {
            link.isSet -> connect()
            // With the Surfshark app already connected there's nothing to set up.
            !store.skipVpn && !otherVpn() -> showSetup()
            else -> enter()
        }
    }

    private fun connect() {
        val permission = VpnService.prepare(this)
        if (permission != null) {
            // Android asks this once.
            if (askedVpn) return wait("Live TV needs your permission to connect to Surfshark.\n\nPress OK to try again, then choose OK or Allow.")
            askedVpn = true
            wait("")
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(permission, 1)
            } catch (_: ActivityNotFoundException) {
                store.skipVpn = true
                wait("This TV doesn't let Live TV connect to Surfshark by itself. Use the Surfshark app instead.\n\nPress OK to try again.")
                link.clear()
            }
            return
        }
        wait("Connecting to Sri Lanka...")
        link.connect { problem ->
            if (!visible) return@connect
            if (problem == null) enter()
            else cover("$problem\n\nPress OK to try again. If it keeps happening, press Up to set up Surfshark again.")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        if (request == 1 && visible && !siteOpen && !link.busy) begin()
    }

    /** Connected, or not using it: open PEO, back at the channel that was on. */
    private fun enter() {
        siteOpen = true
        askedVpn = false
        enteredAt = SystemClock.elapsedRealtime()
        firstTries = 0
        if (resumeChannel && current in channels.indices) {
            resumeChannel = false
            return retry()
        }
        resumeChannel = false
        wait("Opening PEO...")
        openSite(HOME)
        if (channels.isNotEmpty()) showList()
    }

    private fun showSetup() {
        link.disconnect()
        siteOpen = false
        web.loadUrl("about:blank")
        show(Mode.SETUP)
        cover("")
        phone?.stop()
        val page = PhoneSetup { text -> link.save(text).also { if (it == null) runOnUiThread { if (visible) begin() } } }
        phone = page
        val address = page.start()
        setupText.text = if (address == null) "The TV isn't on your home Wi-Fi."
        else "Do this once, and Surfshark connects when Live TV opens and disconnects when you leave it.\n\n" +
            "1. Turn off Surfshark on this TV and on your phone.\n" +
            "2. Put your phone on the same Wi-Fi as this TV.\n" +
            "3. Open this address in your phone's browser. The rest of the steps are there."
        setupAddress.text = address?.removePrefix("http://") ?: ""
        setupSkip.requestFocus()
    }

    override fun onDestroy() {
        root.removeView(web)
        web.destroy()
        super.onDestroy()
    }

    // ---- PEO's site ----

    @SuppressLint("SetJavaScriptEnabled")
    private fun newWeb(): WebView = WebView(this).apply {
        setBackgroundColor(Color.BLACK)
        isFocusable = false
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportMultipleWindows(false)
            // PEO's rules differ by kind of device, and WebView's own name doesn't say it's a TV.
            userAgentString = "$userAgentString GoogleTV"
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) =
                r.isForMainFrame && !isPeo(r.url)

            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                if (!siteOpen || !r.isForMainFrame || !isPeo(r.url)) return
                // The first page can trip over the switch to the new connection: quietly try again.
                if (link.up && firstTries < 3 && SystemClock.elapsedRealtime() - enteredAt < 15_000) {
                    firstTries++
                    main.postDelayed({ if (siteOpen) web.loadUrl(r.url.toString()) }, 800)
                } else if (mode == Mode.WAIT || mode == Mode.WATCH)
                    cover("The TV couldn't reach PEO's site.\n\n${hint()}\n\nPress OK to try again.")
            }

            override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
                // The TV ran short of memory: start a fresh browser view instead of closing the app.
                root.removeView(web)
                web.destroy()
                web = newWeb()
                root.addView(web, 0, match())
                if (visible && siteOpen) reopen()
                return true
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(r: PermissionRequest) {
                val drm = PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
                if (isPeo(r.origin) && drm in r.resources) r.grant(arrayOf(drm)) else r.deny()
            }

            override fun onJsAlert(v: WebView, url: String, message: String, result: JsResult): Boolean {
                result.confirm()
                if (mode == Mode.WATCH) cover("PEO says: $message")
                return true
            }
        }
    }

    private fun isPeo(u: Uri) =
        u.scheme == "https" && (u.host == "peomobile.com" || u.host?.endsWith(".peomobile.com") == true)

    private fun openSite(path: String) {
        pageSince = SystemClock.elapsedRealtime()
        readingList = false
        // The old page can answer once more before it goes; what it says no longer counts.
        run("window.__tv && (window.__tv.stale = true), 0")
        web.loadUrl(SITE + path)
    }

    private fun run(js: String, then: ((String) -> Unit)? = null) = web.evaluateJavascript(js) { then?.invoke(it ?: "null") }

    private val tick = object : Runnable {
        override fun run() {
            val url = web.url?.let { Uri.parse(it) }
            if (!siteOpen) {
                // Still connecting, or being set up.
            } else if (url != null && isPeo(url)) {
                run("window.__tv ? JSON.stringify(window.__tv.state()) : 0") { answer ->
                    if (answer == "0" && visible) run("$helper\n0")
                    if (visible && siteOpen) try {
                        // The answer is JSON text inside a JSON string.
                        val text = org.json.JSONTokener(answer).nextValue() as? String
                        if (text != null) onState(JSONObject(text))
                    } catch (e: Exception) {
                        android.util.Log.w("LiveTv", "page state", e)
                    }
                }
            } else if (mode == Mode.WAIT) {
                waitedTooLong()
            }
            // Look often while something is opening, so its picture shows the moment it's there.
            main.postDelayed(this, if (mode == Mode.WATCH && !played) 150 else 700)
        }
    }

    private fun onState(s: JSONObject) {
        if (s.optBoolean("stale")) return
        if (!s.optBoolean("ready")) return waitedTooLong()
        val path = s.optString("path")
        val attempt = s.optJSONObject("login")

        if (!s.optBoolean("signedIn")) {
            if (path.startsWith("/auth/verify") || path.startsWith("/auth/signup")) return showSite()
            when (attempt?.optString("status")) {
                "error" -> if (pending != null) {
                    pending = null
                    showSignIn(attempt.optString("message").trimEnd('.') + ". Check the number and password, then try again.")
                }
                "working" -> {}
                else -> if (mode != Mode.SIGN_IN) {
                    val saved = login.load()
                    if (pending != null) {
                        if (!path.startsWith("/auth/signin")) openSite("auth/signin") else startSignIn()
                    } else if (saved != null && !savedTried) {
                        savedTried = true
                        pending = saved
                        remember.isChecked = true
                        if (mode != Mode.LIST) wait("Signing in...")
                    } else showSignIn(if (saved != null) "PEO signed you out. Please sign in again." else null)
                }
            }
            return
        }

        pending?.let { // signed in: only now is it known to be right, so only now is it saved
            if (remember.isChecked) login.save(it) else login.clear()
            pending = null
        }
        savedTried = false
        if (mode == Mode.SIGN_IN) wait("Signed in. Getting your channels...")

        if (!s.optBoolean("profile")) return chooseProfile(s, path)
        if (mode == Mode.SITE) wait("Getting your channels...")

        val got = s.optJSONObject("list")
        when (got?.optString("status")) {
            "done" -> if (readingList) { 
                readingList = false
                onChannels(got)
                run("window.__tv.list = { status: 'taken' }, 0")
            }
            "error" -> if (readingList) {
                readingList = false
                refreshed = true
                if (channels.isEmpty()) wait("Couldn't get the channels: ${got.optString("message")}.\n\n${hint()}\n\nPress OK to try again.")
            }
            "idle" -> if (!refreshed && !watching && !path.startsWith("/auth") && !path.startsWith("/profiles")) {
                readingList = true
                run("window.__tv.discover(), 0")
            }
        }
        if (mode == Mode.WAIT) {
            // Signed in again after PEO had signed us out: carry on where we were.
            if (!refreshed) waitedTooLong()
            else if (channels.isNotEmpty()) { if (current >= 0) open(current, now = true) else showList() }
        }
        if (mode == Mode.WATCH) watchPicture(s, path)
    }

    private val watching get() = mode == Mode.WATCH || mode == Mode.BAR || mode == Mode.GUIDE

    private fun onChannels(got: JSONObject) {
        refreshed = true
        val fresh = ChannelStore.parse(got.optJSONArray("channels") ?: return)
        if (fresh.isEmpty()) {
            if (channels.isEmpty()) wait("PEO didn't show any free channels for this account.\n\n${hint()}\n\nPress OK to try again.")
            return
        }
        val on = channels.getOrNull(current)?.slug
        val focused = channels.getOrNull(list.selectedItemPosition)?.slug
        channels = fresh
        store.save(fresh)
        current = channels.indexOfFirst { it.slug == on }
        fillList(focused)
        listTitle.text = if (got.optBoolean("row")) "Local Variety" else "All live channels"
        if (mode == Mode.WAIT) showList()
    }

    private fun waitedTooLong() {
        if (mode != Mode.WAIT || SystemClock.elapsedRealtime() - pageSince < 40_000 || pending != null) return
        cover("PEO's site isn't answering.\n\n${hint()}\n\nPress OK to try again.")
    }

    /** The likeliest reason nothing loads from Australia, said plainly. */
    private fun hint(): String {
        if (link.isSet && link.up) return "Surfshark is connected to Sri Lanka, so this may be PEO's side."
        if (link.isSet) return "Surfshark was disconnected."
        if (getSystemService(ConnectivityManager::class.java).activeNetwork == null) return "The TV isn't connected to the internet."
        return if (otherVpn()) "Check that Surfshark is connected to Sri Lanka."
        else "Surfshark is off. Outside Sri Lanka, connect it to Sri Lanka first, or choose Surfshark connection at the end of the channel list."
    }

    /** Whether this app's traffic already goes through a VPN, such as the Surfshark app's. */
    private fun otherVpn(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java)
        return cm.getNetworkCapabilities(cm.activeNetwork ?: return false)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }

    // ---- Signing in ----

    private fun startSignIn() {
        val p = pending ?: return
        run("window.__tv.signIn(${JSONObject.quote(p.mobile)}, ${JSONObject.quote(p.password)}), 0")
    }

    private fun submitSignIn() {
        val m = mobile.text.toString().trim()
        val p = password.text.toString()
        if (m.isEmpty() || p.isEmpty()) {
            signInNote.text = "Type your mobile number and your password."
            return
        }
        pending = SavedLogin.Login(m, p)
        savedTried = true
        wait("Signing in...")
        openSite("auth/signin")
    }

    private fun signOut() {
        login.clear()
        store.clear()
        channels = emptyList()
        current = -1
        refreshed = false
        savedTried = false
        run("localStorage.clear(), 0") { openSite("auth/signin") }
        mobile.setText("")
        password.setText("")
        showSignIn(null)
    }

    private fun chooseProfile(s: JSONObject, path: String) {
        val all = s.optJSONArray("profiles")
        if (all == null || all.length() == 0) {
            // None yet: PEO's page loads them, or asks to make the first one.
            if (path.startsWith("/profiles") && SystemClock.elapsedRealtime() - pageSince > 15_000) showSite()
            return
        }
        if (asking != null) return
        val items = (0 until all.length()).map { all.getJSONObject(it) }
        if (items.size == 1 && !items[0].optBoolean("pin")) return pick(items[0].optLong("id"), "")
        wait("")
        asking = AlertDialog.Builder(this).setTitle("Who's watching?")
            .setItems(items.map { it.optString("name") }.toTypedArray()) { _, i ->
                val it = items[i]
                if (it.optBoolean("pin")) askText("PIN for ${it.optString("name")}", secret = true, digits = true) { pin -> pick(it.optLong("id"), pin) }
                else pick(it.optLong("id"), "")
            }
            .setOnDismissListener { asking = null }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun pick(id: Long, pin: String) {
        wait("Getting your channels...")
        run("window.__tv.choose($id, ${JSONObject.quote(pin)})") { ok ->
            if (ok != "true") cover("That PIN isn't right.")
        }
    }

    private fun askText(title: String, secret: Boolean, digits: Boolean, done: (String) -> Unit) {
        val box = EditText(this).apply {
            inputType = when {
                digits -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                secret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                else -> InputType.TYPE_CLASS_TEXT
            }
        }
        // Posted, so it isn't undone by the dialog that is just closing.
        main.post {
            asking = AlertDialog.Builder(this).setTitle(title).setView(box)
                .setPositiveButton("OK") { _, _ -> done(box.text.toString()) }
                .setNegativeButton("Cancel", null)
                .setOnDismissListener { asking = null }
                .show()
        }
    }

    // ---- Channels ----

    /** Opens a channel. With CH held or pressed quickly, only the one you stop on is opened. */
    private fun open(i: Int, now: Boolean = false) {
        if (channels.isEmpty()) return
        current = (i + channels.size) % channels.size
        val c = channels[current]
        store.last = c.slug
        show = null
        began()
        showLabel("${current + 1}   ${c.name}")
        main.removeCallbacks(openNow)
        // The first press opens at once; more presses right behind it wait for the last one.
        val quick = openedAt - steppedAt < 700
        steppedAt = openedAt
        main.postDelayed(openNow, if (now || !quick) 0 else 350)
    }

    /** Something new is about to play. */
    private fun began() {
        openedAt = SystemClock.elapsedRealtime()
        stuckSince = openedAt
        played = false
        warmed = false
        hardOpened = false
        lastTime = -1.0
        show(Mode.WATCH)
        cover("")
    }

    // ---- Rewind ----

    private fun openGuide() {
        val c = channels.getOrNull(current) ?: return
        show(Mode.GUIDE)
        guide.message(c.name, "Loading the programmes...")
        guide.focusList()
        run("window.__tv && window.__tv.guide(${JSONObject.quote(c.slug)}), 0")
        guideTries = 0
        main.removeCallbacks(readGuide)
        main.post(readGuide)
    }

    private var guideTries = 0
    private val readGuide = object : Runnable {
        override fun run() {
            val c = channels.getOrNull(current) ?: return
            if (mode != Mode.GUIDE) return
            run("window.__tv ? JSON.stringify(window.__tv.guideFor(${JSONObject.quote(c.slug)})) : 0") { answer ->
                if (mode != Mode.GUIDE) return@run
                val g = (org.json.JSONTokener(answer).nextValue() as? String)?.let { JSONObject(it) }
                when {
                    g?.optString("status") == "done" -> { guide.fill(c.name, g); guide.focusList() }
                    g?.optString("status") == "error" || ++guideTries > 80 ->
                        guide.message(c.name, "Couldn't get the programmes. Press Back, then try Rewind again.")
                    else -> main.postDelayed(this, 250)
                }
            }
        }
    }

    private fun pickShow(s: Show) {
        val now = System.currentTimeMillis()
        val c = channels.getOrNull(current) ?: return
        when {
            s.playable -> playShow(c, s)
            now >= s.start && now < s.end -> if (show == null) show(Mode.WATCH) else open(current, now = true)
            else -> showLabel(if (s.start > now) "That one hasn't been on yet" else "PEO doesn't have that one to play again")
        }
    }

    private fun playShow(c: Channel, s: Show) {
        show = s
        began()
        showLabel("${s.title}   OK pauses, Left and Right skip, Back returns to live")
        run("window.__tv.playShow(${JSONObject.quote(c.slug)}, ${JSONObject.quote(s.day)}, ${s.index}), 0")
    }

    private fun skip(seconds: Int) = run("window.__tv ? window.__tv.skip($seconds) : null") { at ->
        Regex("\\[(\\d+),(\\d+)]").matchEntire(at)?.let { showLabel("${length(it.groupValues[1])} / ${length(it.groupValues[2])}") }
    }

    private fun length(s: String): String {
        val t = s.toInt()
        return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(t / 60, t % 60)
    }

    private val openNow = Runnable {
        val c = channels.getOrNull(current) ?: return@Runnable
        openedAt = SystemClock.elapsedRealtime()
        stuckSince = openedAt
        val url = web.url?.let { Uri.parse(it) }
        if (url != null && isPeo(url)) run("window.__tv ? (window.__tv.open(${JSONObject.quote(c.slug)}), 1) : 0") { if (it != "1") hardOpen(c) }
        else hardOpen(c)
    }

    private fun hardOpen(c: Channel) {
        hardOpened = true
        openSite("watch/live/" + Uri.encode(c.slug))
    }

    private fun watchPicture(s: JSONObject, path: String) {
        val c = channels.getOrNull(current) ?: return
        val now = SystemClock.elapsedRealtime()
        val past = show
        val name = past?.title ?: c.name
        val here = if (past != null) path == "/watch/program" && s.optString("show") == past.title else path == "/watch/live/${c.slug}"
        val notice = s.optString("notice")
        if (here && notice.isNotEmpty()) return cover("$notice\n\nPress OK to try again.")
        if (here && past != null && s.optBoolean("ended")) return open(current, now = true)
        if (here && s.optBoolean("held")) { stuckSince = now; return }
        val time = s.optDouble("time", -1.0)
        if (here && s.optBoolean("playing") && time != lastTime && time > 0) {
            lastTime = time
            stuckSince = now
            if (!played) {
                played = true
                if (past == null) showLabel("${current + 1}   ${c.name}")
            } else if (!warmed && now - openedAt > 3_000) {
                // Settled on this channel: get the ones above and below, and its programmes, ready.
                warmed = true
                val n = channels.size
                val near = listOf(channels[(current + 1) % n], channels[(current + n - 1) % n]).joinToString { JSONObject.quote(it.slug) }
                run("window.__tv.warm([$near]), window.__tv.guide(${JSONObject.quote(c.slug)}), 0")
            }
            hideCover()
            return
        }
        lastTime = time
        val waited = now - stuckSince
        when {
            past == null && !played && path == "/live/${c.slug}" && now - openedAt > 6_000 ->
                cover("PEO won't play ${c.name} with this account.\n\nPress CH for another channel.")
            past == null && !here && !hardOpened && now - openedAt > 6_000 -> hardOpen(c)
            waited > 25_000 -> cover("$name isn't playing.\n\n${hint()}\n\nPress OK to try again, or CH for another channel.")
            waited > 3_000 && !played -> cover("Loading $name...")
        }
    }

    private fun fillList(focusSlug: String?) {
        val rows = channels.mapIndexed { i, c -> "${i + 1}    ${c.name}" } + listOf("Refresh the channel list", "Surfshark connection", "Sign out")
        list.adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, rows) {
            override fun getView(position: Int, v: View?, parent: ViewGroup) = (super.getView(position, v, parent) as TextView).apply {
                val extra = position >= channels.size
                setTextColor(if (extra) 0xFF9FB3BD.toInt() else Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (extra) 16f else 20f)
                typeface = if (position == current) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
        }
        val at = channels.indexOfFirst { it.slug == focusSlug }
        list.setSelection(if (at >= 0) at else 0)
    }

    private val warmRow = Runnable {
        val c = channels.getOrNull(list.selectedItemPosition)
        if (mode == Mode.LIST && c != null) run("window.__tv && window.__tv.warm([${JSONObject.quote(c.slug)}]), 0")
    }

    private fun onRow(i: Int) {
        when {
            i < channels.size && i == current && played && show == null -> show(Mode.WATCH)
            i < channels.size -> open(i, now = true)
            i == channels.size -> {
                current = -1
                refreshed = false
                wait("Getting your channels...")
                openSite(HOME)
            }
            i == channels.size + 1 -> if (!link.isSet) showSetup() else AlertDialog.Builder(this).setTitle("Surfshark")
                .setMessage("Live TV connects to Surfshark in Sri Lanka when it opens, and disconnects when you leave.")
                .setPositiveButton("Set up again") { _, _ -> showSetup() }
                .setNeutralButton("Stop using it here") { _, _ ->
                    link.clear()
                    store.skipVpn = true
                    begin()
                }
                .setNegativeButton("Cancel", null).show()
            else -> AlertDialog.Builder(this).setTitle("Sign out of PEO on this TV?")
                .setMessage("The remembered number and password are removed too.")
                .setPositiveButton("Sign out") { _, _ -> signOut() }
                .setNegativeButton("Cancel", null).show()
        }
    }

    // ---- Remote ----

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val code = e.keyCode
        val ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER
        val channelStep = when (code) {
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> 1
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> -1
            else -> 0
        }
        if (channelStep != 0) {
            if (!store.hasChannelKeys) store.hasChannelKeys = true
            if (down && (mode == Mode.WATCH || mode == Mode.BAR)) open(current + channelStep)
            return true
        }
        when (mode) {
            Mode.WATCH -> {
                if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    // CH changes the channel, not the ring. The ring only stands in until a CH press
                    // has got through, so there's always a way to change channel.
                    if (down && !store.hasChannelKeys) open(current + if (code == KeyEvent.KEYCODE_DPAD_UP) 1 else -1)
                    else if (down && e.repeatCount == 0) showBar()
                    return true
                }
                if (show != null) {
                    val by = when (code) {
                        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> -1
                        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> 1
                        else -> 0
                    }
                    if (by != 0) {
                        // Every press is 30 seconds; held down, it goes faster.
                        if (down) skip(by * if (e.repeatCount > 20) 300 else if (e.repeatCount > 6) 120 else 30)
                        return true
                    }
                    val failed = cover.visibility == View.VISIBLE
                    if ((ok && !failed) || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                        if (down && e.repeatCount == 0) run("window.__tv.pause(), window.__tv.held") { showLabel(if (it == "true") "Paused" else "Playing") }
                        return true
                    }
                    if (code == KeyEvent.KEYCODE_BACK) {
                        if (down && e.repeatCount == 0) open(current, now = true)
                        return true
                    }
                }
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_MEDIA_REWIND || code == KeyEvent.KEYCODE_GUIDE) {
                    if (down && e.repeatCount == 0) openGuide()
                    return true
                }
                if (code in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
                    if (down && e.repeatCount == 0) digit(code - KeyEvent.KEYCODE_0)
                    return true
                }
                if (ok) {
                    // With a message up, OK tries again; with a picture, it brings the buttons.
                    if (down && e.repeatCount == 0) {
                        if (cover.visibility == View.VISIBLE && cover.text.contains("OK to try again")) retry() else showBar()
                    }
                    return true
                }
                if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_MENU) {
                    if (down && e.repeatCount == 0) showList()
                    return true
                }
            }
            Mode.BAR -> {
                if (down) hideBarSoon()
                if (code == KeyEvent.KEYCODE_BACK) {
                    if (down && e.repeatCount == 0) show(Mode.WATCH)
                    return true
                }
            }
            Mode.GUIDE -> when (code) {
                KeyEvent.KEYCODE_BACK -> {
                    if (down && e.repeatCount == 0) show(Mode.WATCH)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (down) guide.moveDay(if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
                    return true
                }
            }
            Mode.WAIT -> if (code == KeyEvent.KEYCODE_DPAD_UP && cover.text.contains("press Up to set up")) {
                if (down && e.repeatCount == 0) showSetup()
                return true
            } else if (ok) {
                if (down && e.repeatCount == 0 && cover.text.contains("OK to try again") && (!siteOpen || (link.isSet && !link.up))) {
                    askedVpn = false
                    begin()
                } else if (down && e.repeatCount == 0 && cover.text.contains("OK to try again")) {
                    refreshed = false
                    wait("Opening PEO...")
                    openSite(HOME)
                }
                return true
            }
            Mode.SITE -> {
                val dir = when (code) {
                    KeyEvent.KEYCODE_DPAD_UP -> "up"
                    KeyEvent.KEYCODE_DPAD_DOWN -> "down"
                    KeyEvent.KEYCODE_DPAD_LEFT -> "left"
                    KeyEvent.KEYCODE_DPAD_RIGHT -> "right"
                    else -> null
                }
                if (dir != null) {
                    if (down) run("window.__tv && window.__tv.move('$dir'), 0")
                    return true
                }
                if (ok) {
                    if (down && e.repeatCount == 0) run("window.__tv && window.__tv.press()") { answer ->
                        if (answer.startsWith("{")) {
                            val o = JSONObject(answer)
                            askText(o.optString("label").ifEmpty { "Type here" }, o.optBoolean("secret"), digits = false) { text ->
                                run("window.__tv.type(${JSONObject.quote(text)}), 0")
                            }
                        }
                    }
                    return true
                }
            }
            else -> {}
        }
        return super.dispatchKeyEvent(e)
    }

    private fun reopen() {
        if (watching && current >= 0) retry() else openSite(HOME)
    }

    private fun retry() {
        val c = channels.getOrNull(current) ?: return
        if (link.isSet && !link.up) return begin()
        open(current, now = true) // a show that failed goes back to its live channel
        main.removeCallbacks(openNow)
        hardOpen(c)
    }

    private fun digit(d: Int) {
        typed = (typed + d).takeLast(3)
        showLabel(typed)
        main.removeCallbacks(goTyped)
        main.postDelayed(goTyped, 1500)
    }

    private val goTyped = Runnable {
        val n = typed.toIntOrNull() ?: 0
        typed = ""
        if (mode == Mode.WATCH) {
            if (n in 1..channels.size) open(n - 1, now = true) else showLabel("No channel $n")
        }
    }

    // ---- Screen ----

    private fun show(m: Mode) {
        mode = m
        web.visibility = View.VISIBLE
        signIn.visibility = if (m == Mode.SIGN_IN) View.VISIBLE else View.GONE
        listPanel.visibility = if (m == Mode.LIST) View.VISIBLE else View.GONE
        setup.visibility = if (m == Mode.SETUP) View.VISIBLE else View.GONE
        bar.visibility = if (m == Mode.BAR) View.VISIBLE else View.GONE
        guide.visibility = if (m == Mode.GUIDE) View.VISIBLE else View.GONE
        if (m == Mode.SITE || (m == Mode.WATCH && played)) hideCover()
        if (!watching) label.visibility = View.GONE
        val keepOn = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (watching || m == Mode.SETUP) window.addFlags(keepOn) else window.clearFlags(keepOn)
        if (m == Mode.WATCH || m == Mode.SITE || m == Mode.WAIT) root.requestFocus()
    }

    private fun cover(text: String) {
        cover.text = text
        cover.visibility = View.VISIBLE
        // "Doing something..." turns the ring; a finished message doesn't.
        spinner.visibility = if (text.endsWith("...")) View.VISIBLE else View.GONE
    }

    private fun hideCover() {
        cover.visibility = View.GONE
        spinner.visibility = View.GONE
    }

    private fun wait(text: String) {
        if (mode != Mode.WAIT) pageSince = SystemClock.elapsedRealtime()
        show(Mode.WAIT)
        cover(text)
    }

    private fun showSite() {
        if (mode != Mode.SITE) show(Mode.SITE)
    }

    private fun showList() {
        if (channels.isEmpty()) return
        val playing = watching && played
        show(Mode.LIST)
        // The channel keeps playing beside the list; without one, hide PEO's own page.
        if (!playing) cover("")
        fillList(channels.getOrNull(current)?.slug ?: store.last)
        list.requestFocus()
    }

    private fun showSignIn(note: String?) {
        show(Mode.SIGN_IN)
        cover("")
        signInNote.text = note ?: ""
        if (mobile.text.isEmpty()) login.load()?.let { mobile.setText(it.mobile) }
        (if (mobile.text.isEmpty()) mobile else password).requestFocus()
    }

    private fun showBar() {
        show(Mode.BAR)
        bar.getChildAt(0).requestFocus()
        hideBarSoon()
    }

    private val hideBar = Runnable { if (mode == Mode.BAR) show(Mode.WATCH) }

    private fun hideBarSoon() {
        main.removeCallbacks(hideBar)
        main.postDelayed(hideBar, 6000)
    }

    private val hideLabel = Runnable { label.visibility = View.GONE }

    private fun showLabel(text: String) {
        label.text = text
        label.visibility = View.VISIBLE
        main.removeCallbacks(hideLabel)
        main.postDelayed(hideLabel, 4000)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun match() = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

    private fun text(size: Float, color: Int = Color.WHITE) = TextView(this).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
    }

    private fun buildScreen() {
        root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            isFocusable = true
            isFocusableInTouchMode = true
            defaultFocusHighlightEnabled = false
        }
        web = newWeb()
        root.addView(web, match())

        cover = text(22f).apply {
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            setPadding(dp(80), dp(40), dp(80), dp(40))
        }
        root.addView(cover, match())
        spinner = ProgressBar(this).apply { visibility = View.GONE }
        root.addView(spinner, FrameLayout.LayoutParams(dp(72), dp(72), Gravity.CENTER).apply { bottomMargin = dp(80) })

        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        fun field(hintText: String, type: Int, action: Int) = EditText(this).apply {
            hint = hintText
            inputType = type
            imeOptions = action or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF8A9AA3.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setBackgroundResource(R.drawable.focus_bg)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        mobile = field("Mobile number, like 0771234567", InputType.TYPE_CLASS_PHONE, EditorInfo.IME_ACTION_NEXT)
        password = field(
            "Password", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, EditorInfo.IME_ACTION_DONE,
        )
        remember = CheckBox(this).apply {
            text = "Remember me on this TV"
            isChecked = true
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setBackgroundResource(R.drawable.focus_bg)
            setPadding(dp(8), dp(8), dp(14), dp(8))
        }
        signInNote = text(16f, 0xFFFFC107.toInt())
        signIn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val space = { LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap).apply { topMargin = dp(12) } }
            addView(text(26f).apply { text = "Sign in to PEO" })
            addView(text(15f, 0xFF9FB3BD.toInt()).apply {
                text = "Your PEO MOBILE number and password. They go only to PEO's own site."
            }, space())
            addView(mobile, space())
            addView(password, space())
            addView(remember, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(12) })
            addView(Button(this@MainActivity).apply {
                text = "Sign in"
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                setBackgroundResource(R.drawable.focus_bg)
                setOnClickListener { submitSignIn() }
            }, space())
            addView(signInNote, space())
        }
        // High on the screen, so the TV's keyboard doesn't cover the boxes.
        root.addView(signIn, FrameLayout.LayoutParams(dp(460), wrap, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(36) })

        setupText = text(18f, 0xFFC5D0D8.toInt())
        setupAddress = text(32f, 0xFF4FC3F7.toInt()).apply { typeface = Typeface.DEFAULT_BOLD }
        setupSkip = Button(this).apply {
            text = "Not now"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setBackgroundResource(R.drawable.focus_bg)
            setPadding(dp(24), dp(8), dp(24), dp(8))
            setOnClickListener {
                phone?.stop()
                if (!link.isSet) store.skipVpn = true
                begin()
            }
        }
        setup = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val space = { w: Int -> LinearLayout.LayoutParams(w, wrap).apply { topMargin = dp(22) } }
            addView(text(28f).apply { text = "Connect Surfshark"; typeface = Typeface.DEFAULT_BOLD })
            addView(setupText, space(ViewGroup.LayoutParams.MATCH_PARENT))
            addView(setupAddress, space(wrap))
            addView(setupSkip, space(wrap))
            visibility = View.GONE
        }
        root.addView(setup, FrameLayout.LayoutParams(dp(680), wrap, Gravity.CENTER))

        listTitle = text(24f).apply {
            text = "Local Variety"
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(16), 0, 0, dp(12))
        }
        list = ListView(this).apply {
            divider = null
            setSelector(R.drawable.focus_bg)
            isVerticalScrollBarEnabled = false
            setOnItemClickListener { _, _, i, _ -> onRow(i) }
            // Rest on a channel for a moment and it gets ready to open.
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, id: Long) {
                    main.removeCallbacks(warmRow)
                    main.postDelayed(warmRow, 500)
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        listPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xE60F2027.toInt())
            setPadding(dp(28), dp(28), dp(20), dp(12))
            addView(listTitle)
            addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        root.addView(listPanel, FrameLayout.LayoutParams(dp(400), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START))

        fun barButton(name: String, click: () -> Unit) = Button(this).apply {
            text = name
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setBackgroundResource(R.drawable.bar_button)
            setPadding(dp(26), dp(10), dp(26), dp(10))
            setOnClickListener { click() }
        }
        bar = LinearLayout(this).apply {
            val gap = { LinearLayout.LayoutParams(wrap, wrap).apply { marginEnd = dp(16) } }
            addView(barButton("Channels") { showList() }, gap())
            addView(barButton("Rewind") { openGuide() }, gap())
            visibility = View.GONE
        }
        root.addView(bar, FrameLayout.LayoutParams(wrap, wrap, Gravity.BOTTOM or Gravity.START).apply {
            leftMargin = dp(40)
            bottomMargin = dp(36)
        })

        guide = GuidePanel(this) { pickShow(it) }.apply { visibility = View.GONE }
        root.addView(guide, FrameLayout.LayoutParams(dp(440), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END))

        label = text(24f).apply {
            setBackgroundColor(0xCC0F2027.toInt())
            setPadding(dp(20), dp(12), dp(20), dp(12))
            visibility = View.GONE
        }
        root.addView(label, FrameLayout.LayoutParams(wrap, wrap, Gravity.TOP or Gravity.END).apply {
            topMargin = dp(32)
            rightMargin = dp(40)
        })
        setContentView(root)
    }

    private companion object {
        const val SITE = "https://www.peomobile.com/"
        const val HOME = ""
    }
}
