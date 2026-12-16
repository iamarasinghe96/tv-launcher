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
            handler.postDelayed(this, 1_000)
        }
    }

    /** Called whenever the app in front changes or is re-checked. */
    fun onFront(pkg: String?) {
        if (pkg == PRIME) {
            if (!running) { running = true; handler.post(tick) }
        } else if (pkg != null && running && !isOverlayPkg(pkg)) {
            stop()
        }
    }

    fun stop() {
        running = false
        handler.removeCallbacks(tick)
        endAd()
    }

    private fun isOverlayPkg(p: String) = p == "android" || p == "com.android.systemui" || p.contains("inputmethod") ||
        p == service.packageName

    private fun scan() {
        val root = try { service.rootInActiveWindow } catch (_: Throwable) { null }
        if (root == null) return
        if (root.packageName?.toString() != PRIME) {
            if (!isOverlayPkg(root.packageName?.toString() ?: "")) stop()
            return
        }
        val texts = ArrayList<String>()
        collect(root, texts, 0)
        if (learnerOn(service)) learn(texts)
        if (!coverOn(service)) { if (inAd) endAd(); return }

        val marker = texts.firstOrNull { isAdMarker(it) }
        if (marker != null) {
            missed = 0
            // "Ad 1:32" in one piece, or "Ad" with the time as a separate label next to it.
            val left = secondsIn(marker)
                ?: texts.filter { "ad" in it.lowercase() }.firstNotNullOfOrNull { secondsIn(it) }
                ?: texts.firstOrNull { Regex("""^(desc:)?\s*\d{1,2}:\d{2}\s*$""").matches(it) }?.let { secondsIn(it) }
            if (!inAd) startAd()
            if (left != null) { lastLeft = left; leftAt = SystemClock.uptimeMillis() }
            updateCount(left)
        } else if (inAd) {
            missed++
            if (missed >= 2 || SystemClock.uptimeMillis() - adStart > MAX_AD_MS) endAd()
            else updateCount(null)
        }
    }

    private fun collect(n: AccessibilityNodeInfo, out: MutableList<String>, depth: Int) {
        if (depth > 30 || out.size > 300) return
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
            collect(c, out, depth + 1)
        }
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
    private fun startAd() {
        inAd = true
        missed = 0
        adStart = SystemClock.uptimeMillis()
        lastLeft = -1
        val am = service.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (!am.isStreamMute(AudioManager.STREAM_MUSIC)) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
            weMuted = true
        }
        showCover()
        Log.i(TAG, "ad started")
    }

    private fun endAd() {
        if (!inAd) return
        inAd = false
        if (weMuted) {
            val am = service.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            weMuted = false
        }
        overlay?.let { v ->
            v.animate().alpha(0f).setDuration(300).withEndAction {
                try { (service.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v) } catch (_: Throwable) { }
            }.start()
        }
        overlay = null
        countText = null
        Log.i(TAG, "ad over")
    }

    private fun updateCount(left: Int?) {
        val t = countText ?: return
        val now = SystemClock.uptimeMillis()
        t.text = when {
            left != null -> fmt(left)
            lastLeft >= 0 -> fmt(maxOf(0, lastLeft - ((now - leftAt) / 1000).toInt()))
            else -> fmt(((now - adStart) / 1000).toInt()) // no timer shown: count up
        }
    }

    private fun fmt(s: Int) = "%d:%02d".format(s / 60, s % 60)

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, service.resources.displayMetrics).toInt()

    private fun showCover() {
        val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val root = FrameLayout(service).apply { setBackgroundColor(Color.BLACK) }
        randomPhoto()?.let { bmp ->
            root.addView(ImageView(service).apply {
                setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.CENTER_CROP
                alpha = 0.55f
            }, FrameLayout.LayoutParams(-1, -1))
        }
        root.addView(View(service).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#55000000"), Color.parseColor("#CC000000")))
        }, FrameLayout.LayoutParams(-1, -1))
        val col = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        col.addView(TextView(service).apply {
            text = "Ad break"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f)
            typeface = service.resources.getFont(R.font.pacifico)
            gravity = Gravity.CENTER
        })
        countText = TextView(service).apply {
            text = "0:00"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 110f)
            gravity = Gravity.CENTER
            letterSpacing = 0.02f
        }
        col.addView(countText)
        col.addView(TextView(service).apply {
            text = "🔇  Sound is off until the ad is over"
            setTextColor(Color.parseColor("#DDE3E8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            gravity = Gravity.CENTER
            setPadding(0, dp(8f), 0, 0)
        })
        root.addView(col, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_FULLSCREEN,
            PixelFormat.OPAQUE,
        )
        try {
            wm.addView(root, lp)
            root.alpha = 0f
            root.animate().alpha(1f).setDuration(250).start()
            overlay = root
        } catch (t: Throwable) { Log.w(TAG, "cover", t) }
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
    private fun learn(texts: List<String>) {
        val snap = texts.joinToString(" | ")
        if (snap == lastSnapshot || snap.isEmpty()) return
        lastSnapshot = snap
        try {
            val f = learnerFile(service)
            val stamp = SimpleDateFormat("dd MMM HH:mm:ss", Locale.US).format(Date())
            val flag = if (texts.any { isAdMarker(it) }) "AD " else ""
            f.appendText("$stamp $flag$snap\n")
            if (f.length() > 400_000) { // keep the newest half
                val keep = f.readLines().takeLast(800)
                f.writeText(keep.joinToString("\n", postfix = "\n"))
            }
        } catch (_: Throwable) { }
    }

    companion object {
        private const val TAG = "PrimeAdGuard"
        const val PRIME = "com.amazon.amazonvideo.livingroom"
        private const val MAX_AD_MS = 5 * 60_000L

        @Suppress("DEPRECATION")
        private fun prefs(c: Context) = c.getSharedPreferences("options", Context.MODE_MULTI_PROCESS)
        fun coverOn(c: Context) = prefs(c).getBoolean("prime_cover", true)
        fun setCover(c: Context, on: Boolean) = prefs(c).edit().putBoolean("prime_cover", on).apply()
        fun learnerOn(c: Context) = prefs(c).getBoolean("prime_learner", true)
        fun setLearner(c: Context, on: Boolean) = prefs(c).edit().putBoolean("prime_learner", on).apply()
        fun learnerFile(c: Context) = File(c.getExternalFilesDir(null), "prime-learner.txt")

        /** Lines the learner saw: ad-flagged ones first, then the most recent. */
        fun learnerSummary(c: Context): List<String> {
            val lines = try { learnerFile(c).readLines() } catch (_: Throwable) { emptyList() }
            if (lines.isEmpty()) return listOf("Nothing yet. Play something on Prime Video until an ad comes on, then look here.")
            val ads = lines.filter { " AD " in it }.takeLast(15)
            val recent = lines.takeLast(25)
            return listOf("Ad screens spotted: ${lines.count { " AD " in it }} of ${lines.size} screens") +
                ads.map { "AD ▸ " + it.take(300) } + listOf("— most recent screens —") + recent.map { it.take(300) }
        }
    }
}
