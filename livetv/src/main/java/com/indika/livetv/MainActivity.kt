package com.indika.livetv

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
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
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import org.json.JSONObject

/**
 * Plays the "Local Variety" live channels of the owner's own PEO account like a TV:
 * a channel list, and Up/Down to change channel. Everything comes from peomobile.com
 * itself, in a browser view; assets/page.js is the helper that runs in its pages.
 * PEO decides what the account may watch, as it does in any browser.
 */
class MainActivity : Activity() {
    /** What's on screen. SITE = PEO's own page, for steps only it can do (a code, a new profile). */
    private enum class Mode { WAIT, SIGN_IN, SITE, LIST, WATCH }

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

    private var mode = Mode.WAIT
    private var channels = emptyList<Channel>()
    private var current = -1 // the channel that's on, or being opened
    private var openedAt = 0L
    private var hardOpened = false // this channel was already retried with a full page load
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
    private var closed = false // left the screen, so the site was closed

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        login = SavedLogin(this)
        store = ChannelStore(this)
        helper = assets.open("page.js").bufferedReader().use { it.readText() }
        channels = store.load()
        buildScreen()
        openSite(HOME)
        if (channels.isNotEmpty()) showList() else wait("Opening PEO...")
    }

    override fun onStart() {
        super.onStart()
        visible = true
        web.onResume()
        label.visibility = View.GONE
        if (closed) reopen()
        closed = false
        main.removeCallbacks(tick)
        main.post(tick)
    }

    /** Off the screen, the channel is closed, so it doesn't keep one of the account's streams busy. */
    override fun onStop() {
        super.onStop()
        visible = false
        main.removeCallbacksAndMessages(null)
        closed = true
        web.loadUrl("about:blank")
        web.onPause()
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
                if (r.isForMainFrame && isPeo(r.url) && (mode == Mode.WAIT || mode == Mode.WATCH))
                    cover("The TV couldn't reach PEO's site.\n\n${hint()}\n\nPress OK to try again.")
            }

            override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
                // The TV ran short of memory: start a fresh browser view instead of closing the app.
                root.removeView(web)
                web.destroy()
                web = newWeb()
                root.addView(web, 0, match())
                if (visible) reopen()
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
            if (url != null && isPeo(url)) {
                run("$helper\nwindow.__tv && JSON.stringify(window.__tv.state())") { answer ->
                    if (visible) try {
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
            main.postDelayed(this, 700)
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
            "done" -> if (readingList) { readingList = false; onChannels(got) }
            "error" -> if (readingList) {
                readingList = false
                refreshed = true
                if (channels.isEmpty()) wait("Couldn't get the channels: ${got.optString("message")}.\n\n${hint()}\n\nPress OK to try again.")
            }
            "idle" -> if (!refreshed && mode != Mode.WATCH && !path.startsWith("/auth") && !path.startsWith("/profiles")) {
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
        val cm = getSystemService(ConnectivityManager::class.java)
        val net = cm.activeNetwork ?: return "The TV isn't connected to the internet."
        val vpn = cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        return if (vpn) "Check that Surfshark is connected to Sri Lanka."
        else "Surfshark is off. Outside Sri Lanka, open Surfshark and connect to Sri Lanka first."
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

    /** Opens a channel. With Up/Down held or pressed quickly, only the one you stop on is opened. */
    private fun open(i: Int, now: Boolean = false) {
        if (channels.isEmpty()) return
        current = (i + channels.size) % channels.size
        val c = channels[current]
        store.last = c.slug
        show(Mode.WATCH)
        cover("")
        showLabel("${current + 1}   ${c.name}")
        openedAt = SystemClock.elapsedRealtime()
        played = false
        hardOpened = false
        lastTime = -1.0
        stuckSince = openedAt
        main.removeCallbacks(openNow)
        main.postDelayed(openNow, if (now) 0 else 450)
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
        val here = path == "/watch/live/${c.slug}"
        val notice = s.optString("notice")
        if (here && notice.isNotEmpty()) return cover("$notice\n\nPress OK to try again.")
        val time = s.optDouble("time", -1.0)
        if (here && s.optBoolean("playing") && time != lastTime && time > 0) {
            lastTime = time
            stuckSince = now
            if (!played) {
                played = true
                showLabel("${current + 1}   ${c.name}")
            }
            cover.visibility = View.GONE
            return
        }
        lastTime = time
        val waited = now - stuckSince
        when {
            !played && path == "/live/${c.slug}" && now - openedAt > 6_000 ->
                cover("PEO won't play ${c.name} with this account.\n\nPress Up or Down for another channel.")
            !here && !hardOpened && now - openedAt > 6_000 -> hardOpen(c)
            waited > 25_000 -> cover("${c.name} isn't playing.\n\n${hint()}\n\nPress OK to try again, or Up or Down for another channel.")
            waited > 3_000 && !played -> cover("Loading ${c.name}...")
        }
    }

    private fun fillList(focusSlug: String?) {
        val rows = channels.mapIndexed { i, c -> "${i + 1}    ${c.name}" } + listOf("Refresh the channel list", "Sign out")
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

    private fun onRow(i: Int) {
        when {
            i < channels.size && i == current && played -> show(Mode.WATCH)
            i < channels.size -> open(i, now = true)
            i == channels.size -> {
                current = -1
                refreshed = false
                wait("Getting your channels...")
                openSite(HOME)
            }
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
        when (mode) {
            Mode.WATCH -> {
                val step = when (code) {
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> 1
                    KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> -1
                    else -> 0
                }
                if (step != 0) {
                    if (down) open(current + step)
                    return true
                }
                if (code in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
                    if (down && e.repeatCount == 0) digit(code - KeyEvent.KEYCODE_0)
                    return true
                }
                if (ok) {
                    // With a message up, OK tries again; with a picture, it brings the list.
                    if (down && e.repeatCount == 0) {
                        if (cover.visibility == View.VISIBLE && cover.text.contains("OK to try again")) retry() else showList()
                    }
                    return true
                }
                if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_MENU) {
                    if (down && e.repeatCount == 0) showList()
                    return true
                }
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT) return true
            }
            Mode.WAIT -> if (ok) {
                if (down && e.repeatCount == 0 && cover.text.contains("OK to try again")) {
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
        if (mode == Mode.WATCH && current >= 0) retry() else openSite(HOME)
    }

    private fun retry() {
        val c = channels.getOrNull(current) ?: return
        open(current, now = true)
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
        if (m == Mode.SITE || (m == Mode.WATCH && played)) cover.visibility = View.GONE
        if (m != Mode.WATCH) label.visibility = View.GONE
        val keepOn = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (m == Mode.WATCH) window.addFlags(keepOn) else window.clearFlags(keepOn)
        if (m == Mode.WATCH || m == Mode.SITE || m == Mode.WAIT) root.requestFocus()
    }

    private fun cover(text: String) {
        cover.text = text
        cover.visibility = View.VISIBLE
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
        val watching = mode == Mode.WATCH && played
        show(Mode.LIST)
        // The channel keeps playing beside the list; without one, hide PEO's own page.
        if (!watching) cover("")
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
        }
        listPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xE60F2027.toInt())
            setPadding(dp(28), dp(28), dp(20), dp(12))
            addView(listTitle)
            addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        root.addView(listPanel, FrameLayout.LayoutParams(dp(400), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START))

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
