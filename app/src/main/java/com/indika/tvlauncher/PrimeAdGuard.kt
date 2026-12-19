package com.indika.tvlauncher

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Prime Video ads: while Prime is in front, reads its on-screen text once a second.
 * When an ad marker shows ("Ad", "Ad 1 of 2", an ad timer...) it mutes the TV and covers
 * the picture with a family photo and the ad countdown, until the marker goes away.
 * The learner part writes what Prime shows to prime-learner.txt so the markers can be tuned.
 */
class PrimeAdGuard(private val service: AccessibilityService) {
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var inAd = false
    private var missed = 0
    private var adStart = 0L
    private var lastLeft = -1
    private var leftAt = 0L
    private var weMuted = false
    private var overlay: View? = null
    private var countText: TextView? = null
    private var lastSnapshot = ""

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            scan()
            handler.postDelayed(this, if (inAd) 700 else 450)
        }
    }

    /** Called whenever the app in front changes or is re-checked. */
    private var lastFront: String? = null

    private fun isPrime(p: String?) = p != null && (p.startsWith("com.amazon.amazonvideo") || p.startsWith("com.amazon.avod"))

    fun onFront(pkg: String?) {
        if (pkg != null && pkg != lastFront && !isOverlayPkg(pkg)) {
            lastFront = pkg
            if (learnerOn(service)) note("App in front: $pkg")
        }
        if (isPrime(pkg)) {
            if (!running) { running = true; handler.post(tick); preloadBoard(); warmUp(); clearLearner(service) }
        } else if (pkg != null && running && !isOverlayPkg(pkg)) {
            stop()
        }
    }

    fun stop() {
        running = false
        loggedStart = false
        handler.removeCallbacks(tick)
        endAd()
    }

    private fun isOverlayPkg(p: String) = p == "android" || p == "com.android.systemui" || p.contains("inputmethod") ||
        p == service.packageName

    private var badgeHits = 0
    private var shotBusy = false
    private var lastStats = ""
    private var loggedStart = false

    private fun scan() {
        val root = try { service.rootInActiveWindow } catch (_: Throwable) { null }
        val pkg = root?.packageName?.toString()
        if (pkg != null && !isPrime(pkg)) {
            // Our launcher (or any other app) in front means Prime was left: never cover then.
            if (!isOverlayPkg(pkg) || pkg == service.packageName) { stop(); return }
            decide(emptyList(), 0, null, primeInFront = false); return
        }
        if (!loggedStart && learnerOn(service)) { loggedStart = true; note("Prime Video opened (window: ${pkg ?: "none"})") }
        val texts = ArrayList<String>()
        var nodes = 0
        if (root != null) nodes = collect(root, texts, 0)
        if (shotBusy || android.os.Build.VERSION.SDK_INT < 30) { decide(texts, nodes, null, pkg == null || isPrime(pkg)); return }
        shotBusy = true
        try {
            service.takeScreenshot(android.view.Display.DEFAULT_DISPLAY, service.mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                        shotBusy = false
                        val shotAt = SystemClock.uptimeMillis()
                        val stats = try { badgeStats(r) } catch (t: Throwable) { Stats(error = t.javaClass.simpleName) }
                        val primeNow = pkg == null || isPrime(pkg)
                        // Cover and mute straight away; the timer is read afterwards and only sets the countdown.
                        decide(texts, nodes, stats, primeNow)
                        val corner = stats.corner
                        if (corner != null && inAd) {
                            readCorner(corner) { text -> corner.recycle(); onTimerRead(text, shotAt) }
                        } else corner?.recycle()
                    }
                    override fun onFailure(code: Int) {
                        shotBusy = false
                        // Too soon after the last one: try again shortly instead of waiting a whole round.
                        if (code == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                            handler.removeCallbacks(tick); handler.postDelayed(tick, 150)
                        }
                        decide(texts, nodes, Stats(error = "screenshot refused ($code)"), pkg == null || isPrime(pkg))
                    }
                })
        } catch (t: Throwable) {
            shotBusy = false
            decide(texts, nodes, Stats(error = t.javaClass.simpleName), pkg == null || isPrime(pkg))
        }
    }

    class Stats(
        val yellow: Int = 0, val blue: Int = 0, val blackPct: Int = 0, val error: String? = null,
        val corner: android.graphics.Bitmap? = null,
    ) {
        var read: String? = null
        // Prime's video is blacked out in the TV's screenshots, so the pill shows as yellow "Ad"
        // on black (seen: yellow≈195, screen 99% black). With a visible picture, the blue pill counts.
        val badge get() = error == null && yellow in 40..2500 && blackPct >= 70
        override fun toString() = error ?: ("badge yellow=$yellow blue=$blue, screen black=$blackPct%" +
            (read?.let { ", read \"$it\"" } ?: ""))
    }

    /** Looks at the top-right corner for Prime's "Ad 0:14" pill: yellow text on a blue/navy pill. */
    private fun badgeStats(r: AccessibilityService.ScreenshotResult): Stats {
        val hw = android.graphics.Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
            ?: return Stats(error = "no picture")
        val full = hw.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
        r.hardwareBuffer.close()
        val w = full.width; val h = full.height
        val x0 = (w * PILL_L).toInt(); val y0 = (h * PILL_T).toInt()
        val cw = (w * (PILL_R - PILL_L)).toInt(); val ch = (h * (PILL_B - PILL_T)).toInt()
        val px = IntArray(cw * ch)
        full.getPixels(px, 0, cw, x0, y0, cw, ch)
        // Enlarged 3x so the small "Ad 0:14" reads reliably.
        val corner = android.graphics.Bitmap.createScaledBitmap(
            android.graphics.Bitmap.createBitmap(full, x0, y0, cw, ch), cw * 3, ch * 3, true)
        var yellow = 0; var blue = 0
        for (c in px) {
            val rr = (c shr 16) and 255; val gg = (c shr 8) and 255; val bb = c and 255
            if (rr > 170 && gg > 150 && bb < 130 && rr - bb > 70) yellow++
            if (bb > 80 && bb > rr + 35 && bb > gg + 15) blue++
        }
        // How much of the whole screen is black (video often is, in screenshots, because it's protected).
        var black = 0; var n = 0
        var yy = 0
        while (yy < h) { var xx = 0; while (xx < w) { val c = full.getPixel(xx, yy); if ((c and 0xFFFFFF) == 0) black++; n++; xx += 32 }; yy += 32 }
        full.recycle()
        val scale = (w * h) / (1920f * 1080f) // keep thresholds in 1080p terms
        return Stats((yellow / scale).toInt(), (blue / scale).toInt(), if (n == 0) 0 else black * 100 / n, corner = corner)
    }

    private fun decide(texts: List<String>, nodes: Int, stats: Stats?, primeInFront: Boolean) {
        if (!running) return
        if (!primeInFront) { badgeHits = 0; if (inAd) endAd(); return }
        if (stats != null) lastStats = stats.toString()
        if (learnerOn(service)) learn(texts, nodes, stats)
        if (!coverOn(service)) { if (inAd) endAd(); return }

        val now0 = SystemClock.uptimeMillis()
        if (now0 < coolUntil) return
        val marker = texts.firstOrNull { isAdMarker(it) }
        // Once our cover is up, the screenshot shows our photo (not black), so only the corner
        // window onto Prime's pill is checked: the yellow "Ad" still shows there.
        val seen = stats != null && stats.error == null &&
            (stats.badge || (inAd && stats.yellow in 40..2500))
        badgeHits = if (seen) badgeHits + 1 else 0
        val adNow = marker != null || badgeHits >= 1
        if (adNow) {
            missed = 0
            // "Ad 1:32" in one piece, or "Ad" with the time as a separate label next to it.
            val left = marker?.let { secondsIn(it) }
                ?: texts.filter { "ad" in it.lowercase() }.firstNotNullOfOrNull { secondsIn(it) }
                ?: texts.firstOrNull { Regex("""^(desc:)?\s*\d{1,2}:\d{2}\s*$""").matches(it) }?.let { secondsIn(it) }
            // Prime's timer at 0:01 or less: the ad is ending, give the show back now.
            if (left != null && left <= 1) { finishEarly(); return }
            if (!inAd) startAd()
            if (left != null) { lastLeft = left; leftAt = SystemClock.uptimeMillis(); scheduleEarlyEnd() }
        } else if (inAd) {
            missed++
            if (missed >= 3 || SystemClock.uptimeMillis() - adStart > MAX_AD_MS) endAd()
        }
    }

    private fun collect(n: AccessibilityNodeInfo, out: MutableList<String>, depth: Int): Int {
        if (depth > 30 || out.size > 300) return 0
        var count = 1
        if (n.isVisibleToUser) {
            n.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it }
            n.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out += "desc:$it" }
            n.viewIdResourceName?.substringAfter(":id/")?.let { id ->
                val l = id.lowercase()
                if ("ad" in l || "timer" in l || "count" in l || "skip" in l) out += "id:$id"
            }
        }
        for (i in 0 until n.childCount) {
            val c = try { n.getChild(i) } catch (_: Throwable) { null } ?: continue
            count += collect(c, out, depth + 1)
        }
        return count
    }

    // ---------- ad markers ----------
    private val adWord = Regex("""(?i)^(desc:)?\s*(ad|ads|advert|advertisement|sponsored)\s*($|\d|·|•|:|\(|of\b|-)""")
    private val adPhrase = Regex("""(?i)\b(ad\s*\d+\s*of\s*\d+|ad break|ads? remaining|your video will (resume|play)|video will resume|resumes in|add to amazon (cart|basket)|details and delivery)\b""")
    private val adId = Regex("""(?i)^id:.*(ad_?(timer|countdown|badge|label|progress|indicator|break|overlay|marker)|advert)""")

    private fun isAdMarker(s: String) = adWord.containsMatchIn(s) || adPhrase.containsMatchIn(s) || adId.containsMatchIn(s)

    private fun secondsIn(s: String): Int? {
        val m = Regex("""(\d{1,2}):(\d{2})""").find(s) ?: Regex("""(?i)(\d{1,3})\s*(s|sec|seconds)\b""").find(s)?.let {
            return it.groupValues[1].toIntOrNull()
        } ?: return null
        return m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt()
    }

    // ---------- cover + mute ----------
    /** Prime's timer as read from the screenshot taken at [shotAt]. */
    private fun onTimerRead(text: String?, shotAt: Long) {
        if (learnerOn(service)) note("timer read: \"${text ?: ""}\"")
        val left = text?.let { secondsIn(normalise(it)) } ?: return
        if (!inAd) return
        // Prime shows whole seconds, rounded up: "0:05" means 4-5 s left when the picture was taken.
        // Each reading narrows down when the ad really ends; together they pin it to a fraction of a second.
        val lo = shotAt + (left - 1) * 1000L
        val hi = shotAt + left * 1000L
        if (endLo == 0L || lo > endHi || hi < endLo) { endLo = lo; endHi = hi } // first, or a new ad
        else { endLo = maxOf(endLo, lo); endHi = minOf(endHi, hi) }
        lastLeft = left
        leftAt = shotAt
        scheduleEarlyEnd()
        updateCount()
    }

    /** OCR mix-ups in "0:14": O→0, l/I/|→1, ; or . → : */
    private fun normalise(t: String): String {
        val m = Regex("""[0-9OoIl|]{1,2}\s*[:;.]\s*[0-9OoIl|]{2}""").find(t)?.value ?: return t
        return m.replace(Regex("[Oo]"), "0").replace(Regex("[Il|]"), "1").replace(Regex("""\s*[;.]\s*"""), ":").replace(" ", "")
    }

    private val ticker = object : Runnable {
        override fun run() { if (inAd) { updateCount(); handler.postDelayed(this, 250) } }
    }

    private var coolUntil = 0L
    private val earlyEnd = Runnable { if (inAd) finishEarly() }

    /** Ends the cover a moment before Prime's timer runs out, from the last time read. */
    private var endLo = 0L
    private var endHi = 0L
    /** Best guess of when Prime's ad ends (its timer would reach 0). */
    private fun adEnd() = (endLo + endHi) / 2

    /** Cover and sound come off as Prime's timer turns to 0:01 (a touch early for the screen to catch up). */
    private fun scheduleEarlyEnd() {
        handler.removeCallbacks(earlyEnd)
        if (endLo == 0L) return
        handler.postAtTime(earlyEnd, maxOf(SystemClock.uptimeMillis(), adEnd() - 1000L - END_LEAD_MS))
    }

    private fun finishEarly() {
        handler.removeCallbacks(earlyEnd)
        coolUntil = SystemClock.uptimeMillis() + 2_500 // Prime's 0:01 / 0:00 shouldn't start it again
        badgeHits = 0
        endAd()
    }

    private val recognizer by lazy {
        // ML Kit sets itself up only in the app's main process; the helper runs in its own.
        com.google.mlkit.common.sdkinternal.MlKitContext.initializeIfNeeded(service)
        com.google.mlkit.vision.text.TextRecognition.getClient(
            com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS,
        )
    }

    /** Reads the "Ad 0:14" text from the corner picture (on the TV, no internet needed). */
    private fun readCorner(bmp: android.graphics.Bitmap, done: (String?) -> Unit) {
        try {
            recognizer.process(com.google.mlkit.vision.common.InputImage.fromBitmap(bmp, 0))
                .addOnSuccessListener(service.mainExecutor) { done(it.text.replace('\n', ' ').trim().ifEmpty { null }) }
                .addOnFailureListener(service.mainExecutor) { done(null) }
        } catch (t: Throwable) { done(null) }
    }

    private fun startAd() {
        inAd = true
        missed = 0
        adStart = SystemClock.uptimeMillis()
        lastLeft = -1
        endLo = 0L; endHi = 0L
        val am = service.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (!am.isStreamMute(AudioManager.STREAM_MUSIC)) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
            weMuted = true
        }
        showCover()
        Log.i(TAG, "ad started")
        if (learnerOn(service)) note("COVER ON")
    }

    private fun endAd() {
        handler.removeCallbacks(earlyEnd)
        handler.removeCallbacks(ticker)
        if (!inAd) return
        inAd = false
        if (weMuted) {
            val am = service.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            weMuted = false
        }
        overlay?.let { v ->
            v.animate().alpha(0f).setDuration(0).withEndAction {
                try { (service.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v) } catch (_: Throwable) { }
            }.start()
        }
        overlay = null
        countText = null
        board?.stop(); board = null; chip = null
        handler.removeCallbacks(swapper); vocab = null; showingWord = false
        if (pauseAfter) {
            pauseAfter = false
            // The cover comes off at Prime's 0:01, so wait for the show itself to start, then pause.
            handler.postDelayed({ pauseShow() }, 1_000)
        }
        if (running) preloadBoard() // fresh pictures for the next break
        Log.i(TAG, "ad over")
        if (learnerOn(service)) note("COVER OFF" + (if (endLo != 0L) " (timer read)" else ""))
    }

    /** Counts down with Prime's timer, once a second; shows "··" until the timer has been read. */
    private fun updateCount() {
        val t = countText ?: return
        // Same rounding as Prime (whole seconds, rounded up), from the pinned-down end time.
        t.text = if (endLo == 0L) "··" else {
            val ms = adEnd() - SystemClock.uptimeMillis()
            fmt(maxOf(1, ((ms + 999) / 1000).toInt()))
        }
    }

    private fun fmt(s: Int) = "%d:%02d".format(s / 60, s % 60)

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, service.resources.displayMetrics).toInt()

    private fun showCover() {
        val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val root = object : FrameLayout(service) {
            private val clear = android.graphics.Paint().apply {
                xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
            }
            override fun dispatchDraw(canvas: android.graphics.Canvas) {
                super.dispatchDraw(canvas)
                // Window onto Prime's "Ad 0:14" pill, top right.
                val hh = height * (PILL_B - PILL_T)
                canvas.drawRoundRect(width * PILL_L, height * PILL_T, width * PILL_R, height * PILL_B, hh / 2, hh / 2, clear)
            }
        }.apply {
            setBackgroundColor(Color.BLACK)
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
        }
        // Your vision board: close up on one picture, then it zooms out to the whole board.
        val pool = boardPool.ifEmpty { boardFiles() }
        if (pool.isNotEmpty()) {
            val vb = VisionBoardView(service, pool, boardReady)
            board = vb
            root.addView(vb, FrameLayout.LayoutParams(-1, -1))
            root.post { vb.play(root.width, root.height) }
        }
        // A word card takes turns with the vision board.
        val vc = VocabCard(service).apply { alpha = 0f; visibility = View.GONE }
        vocab = vc
        root.addView(vc, FrameLayout.LayoutParams(-1, -1))
        handler.removeCallbacks(swapper)
        handler.postDelayed(swapper, BOARD_MS)
        chip = TextView(service).apply {
            text = chipText()
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(16f), dp(7f), dp(16f), dp(7f))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#B3000000"))
                cornerRadius = dp(20f).toFloat()
            }
            elevation = dp(12f).toFloat()
        }
        root.addView(chip, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(18f)
        })
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_FULLSCREEN,
            PixelFormat.TRANSLUCENT,
        )
        try {
            wm.addView(root, lp)
            overlay = root // shown at once, together with the mute
        } catch (t: Throwable) { Log.w(TAG, "cover", t) }
    }

    private var warmed = false

    /** Loads the text reader before the first ad, so reading the timer is quick when it counts. */
    private fun warmUp() {
        if (warmed) return
        warmed = true
        try {
            val b = android.graphics.Bitmap.createBitmap(64, 32, android.graphics.Bitmap.Config.ARGB_8888)
            readCorner(b) { b.recycle() }
        } catch (_: Throwable) { }
    }

    private var board: VisionBoardView? = null
    private var vocab: VocabCard? = null
    private var showingWord = false

    /** Board for BOARD_MS, then a word for WORD_MS, and round again, until the ad ends. */
    private val swapper = object : Runnable {
        override fun run() {
            val vc = vocab ?: return
            if (!showingWord) {
                try { vc.show(Vocab.next(service)) } catch (_: Throwable) { return }
                vc.visibility = View.VISIBLE
                vc.animate().alpha(1f).setDuration(450).start()
                showingWord = true
                handler.postDelayed(this, WORD_MS)
            } else {
                vc.animate().alpha(0f).setDuration(450).withEndAction { vc.visibility = View.GONE }.start()
                showingWord = false
                handler.postDelayed(this, BOARD_MS)
            }
        }
    }
    private var chip: TextView? = null
    private var boardPool: List<File> = emptyList()
    @Volatile private var boardReady: Map<String, android.graphics.Bitmap> = emptyMap()

    /** Vision board pictures, or the family photos if the board folder is empty. */
    private fun boardFiles(): List<File> {
        val vb = VisionBoardActivity.files(service)
        if (vb.isNotEmpty()) return vb.shuffled()
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), PhotoRotator.FOLDER)
        return dir.listFiles()?.filter { it.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp") && !it.name.startsWith("profile") }
            ?.shuffled().orEmpty()
    }

    /** Picks the board's pictures and decodes them while Prime plays, so the cover appears instantly. */
    private fun preloadBoard() {
        Thread {
            val pool = boardFiles().take(VisionBoardView.MAX_TILES + 4)
            val ready = HashMap<String, android.graphics.Bitmap>()
            for (f in pool) VisionBoardView.decode(f, 640, 420)?.let { ready[f.path] = it }
            handler.post { boardPool = pool; boardReady = ready }
        }.start()
    }

    /** Set by the (i) button during an ad: pause the show once the ad is over. */
    var pauseAfter = false
        private set
    val isInAd get() = inAd

    fun togglePauseAfter(): Boolean {
        pauseAfter = !pauseAfter
        chip?.text = chipText()
        return pauseAfter
    }

    private fun chipText() = if (pauseAfter) "🔇 Ad break · ⏸ will pause after the ad" else "🔇 Ad break · press ⓘ to pause after the ad"

    private fun pauseShow() {
        // Best: Prime's own playback controls - pause, then 3 seconds back.
        HelperGuard.ensure(service)
        if (MediaListener.pauseAndRewind(service, PRIME, 3_000) { note(it) }) {
            Bubble.show(service, "Paused after the ad")
            return
        }
        // Without that access: the same media buttons a Bluetooth remote sends - pause, then rewind
        // (Prime decides how far back its rewind goes).
        // Prime ignored rewind once paused, so: rewind while it's still playing, then pause.
        mediaKey(android.view.KeyEvent.KEYCODE_MEDIA_REWIND)
        handler.postDelayed({ mediaKey(android.view.KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD) }, 250)
        handler.postDelayed({
            mediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE)
            note("PAUSE: sent rewind + skip-back while playing, then pause")
        }, 900)
        Bubble.show(service, "Paused after the ad")
    }

    private fun mediaKey(code: Int) {
        val am = service.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val t = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_DOWN, code, 0))
        am.dispatchMediaKeyEvent(android.view.KeyEvent(t, t + 50, android.view.KeyEvent.ACTION_UP, code, 0))
    }

    @Volatile private var nextPhoto: android.graphics.Bitmap? = null

    /** Gets the next cover photo ready in the background, so the cover appears instantly. */
    fun preloadPhoto() {
        if (nextPhoto != null) return
        Thread { val b = randomPhoto(); handler.post { if (nextPhoto == null) nextPhoto = b } }.start()
    }

    private fun randomPhoto(): android.graphics.Bitmap? = try {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), PhotoRotator.FOLDER)
        val f = dir.listFiles()?.filter { it.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp") && !it.name.startsWith("profile") }?.randomOrNull()
        f?.let {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(it.path, o)
            var s = 1
            while (o.outWidth / (s * 2) >= 1280) s *= 2
            BitmapFactory.decodeFile(it.path, BitmapFactory.Options().apply { inSampleSize = s })
        }
    } catch (_: Throwable) { null }

    // ---------- learner ----------
    private var lastLearnAt = 0L

    private fun learn(texts: List<String>, nodes: Int, stats: Stats?) {
        val flagAd = texts.any { isAdMarker(it) } || stats?.badge == true
        val snap = "[nodes=$nodes${stats?.let { "; $it" } ?: ""}] " + texts.joinToString(" | ").ifEmpty { "(no readable text)" }
        val now = SystemClock.uptimeMillis()
        // Write when the screen text changes, when an ad looks likely, or every 10 s.
        val key = texts.joinToString("|") + flagAd
        if (key == lastSnapshot && now - lastLearnAt < 10_000) return
        lastSnapshot = key
        lastLearnAt = now
        note((if (flagAd) "AD " else "") + snap)
    }

    /** The ad-break log is no longer kept; this only clears the old file away. */
    private fun note(@Suppress("UNUSED_PARAMETER") line: String) {}

    companion object {
        private const val TAG = "PrimeAdGuard"
        const val PRIME = "com.amazon.amazonvideo.livingroom"
        // Where Prime's "Ad 0:14" pill sits, as parts of the screen (measured from your video),
        // with a little margin. The cover's window is cut to exactly this.
        private const val PILL_L = 0.8715f
        private const val PILL_R = 0.9525f
        private const val PILL_T = 0.066f
        private const val PILL_B = 0.1155f
        private const val BOARD_MS = 6_000L // vision board on screen
        private const val WORD_MS = 8_000L // then a word card
        private const val END_LEAD_MS = 150L
        private const val MAX_AD_MS = 5 * 60_000L

        @Suppress("DEPRECATION")
        private fun prefs(c: Context) = c.getSharedPreferences("options", Context.MODE_MULTI_PROCESS)
        fun coverOn(c: Context) = prefs(c).getBoolean("prime_cover", true)
        fun setCover(c: Context, on: Boolean) = prefs(c).edit().putBoolean("prime_cover", on).apply()
        fun learnerOn(@Suppress("UNUSED_PARAMETER") c: Context) = false
        fun setLearner(c: Context, on: Boolean) = prefs(c).edit().putBoolean("prime_learner", on).apply()
        fun learnerFile(c: Context) = File(c.getExternalFilesDir(null), "prime-learner.txt")

        /** A short, tidy account of the last few ad breaks. */
        fun learnerSummary(c: Context): List<String> {
            val lines = try { learnerFile(c).readLines() } catch (_: Throwable) { emptyList() }
            data class Break(val start: String, var end: String? = null, var firstRead: String? = null, var reads: Int = 0)
            val breaks = ArrayList<Break>()
            for (l in lines) {
                val stamp = l.take(15)
                when {
                    "COVER ON" in l -> breaks += Break(stamp.substring(7))
                    "COVER OFF" in l -> breaks.lastOrNull()?.takeIf { it.end == null }?.end = stamp.substring(7)
                    "timer read:" in l -> breaks.lastOrNull()?.takeIf { it.end == null }?.let { b ->
                        val t = Regex("""\d:\d{2}""").find(l)?.value
                        if (t != null) { b.reads++; if (b.firstRead == null) b.firstRead = t }
                    }
                }
            }
            val pauses = lines.filter { "PAUSE:" in it }.takeLast(4).reversed().map { "⏸️ " + it.substring(7, 15) + "  " + it.substringAfter("PAUSE: ") }
            if (breaks.isEmpty()) return listOf("No ad breaks covered yet.") + pauses
            return listOf("Ad breaks covered: ${breaks.size}") + breaks.takeLast(8).reversed().map { b ->
                "🛡️ ${b.start} → ${b.end ?: "…"}   " +
                    (b.firstRead?.let { "Prime's timer first read $it, read ${b.reads}×" } ?: "timer not read")
            } + (if (pauses.isEmpty()) emptyList() else listOf("— pause after the ad (ⓘ) —") + pauses)
        }

        fun clearLearner(c: Context) = try { learnerFile(c).delete() } catch (_: Throwable) { false }
    }
}
