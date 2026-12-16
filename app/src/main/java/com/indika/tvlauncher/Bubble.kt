package com.indika.tvlauncher

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Small pill messages with an emoji, used instead of Android's toast (which shows the plain
 * Android icon). From the button helper it floats over any app; from the launcher over the home screen.
 */
object Bubble {
    private val main = Handler(Looper.getMainLooper())
    private var current: Pair<WindowManager, View>? = null

    fun show(context: Context, text: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { show(context, text) }; return }
        val type = when (context) {
            is AccessibilityService -> WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            is Activity -> WindowManager.LayoutParams.TYPE_APPLICATION
            else -> { Toast.makeText(context, text, Toast.LENGTH_SHORT).show(); return }
        }
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        dismissNow()
        fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, context.resources.displayMetrics).toInt()

        val (emoji, accent) = styleFor(text)
        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(8f), dp(26f), dp(8f))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F01B1D22"))
                cornerRadius = dp(40f).toFloat()
                setStroke(dp(1.5f), Color.parseColor("#33FFFFFF"))
            }
            elevation = dp(8f).toFloat()
        }
        val badge = TextView(context).apply {
            this.text = emoji
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor(accent))
            }
        }
        pill.addView(badge, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        pill.addView(TextView(context).apply {
            this.text = text
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            setPadding(dp(16f), 0, 0, 0)
            maxWidth = dp(560f)
        })

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(72f)
            if (context is Activity) token = context.window.decorView.windowToken
        }
        try {
            wm.addView(pill, lp)
        } catch (t: Throwable) {
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show(); return
        }
        current = wm to pill
        pill.alpha = 0f
        pill.translationY = dp(24f).toFloat()
        pill.scaleX = 0.92f; pill.scaleY = 0.92f
        pill.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(220).start()
        val hold = if (text.length > 40) 3800L else 2400L
        main.postDelayed({
            if (current?.second !== pill) return@postDelayed
            pill.animate().alpha(0f).translationY(dp(16f).toFloat()).setDuration(260)
                .withEndAction { if (current?.second === pill) dismissNow() }.start()
        }, hold)
    }

    private fun dismissNow() {
        current?.let { (wm, v) -> try { wm.removeView(v) } catch (_: Throwable) { } }
        current = null
    }

    /** Emoji and badge colour picked from what the message says. */
    private fun styleFor(t: String): Pair<String, String> {
        val s = t.lowercase()
        return when {
            "fail" in s || "couldn't" in s || "could not" in s || "isn't" in s || "no text box" in s || "not found" in s -> "⚠️" to "#5C3B12"
            "pause" in s -> "⏸️" to "#1F4E79"
            "keep playing" in s -> "▶️" to "#2E5A3A"
            "guest mode on" in s -> "🛎️" to "#5A3E85"
            "guest mode off" in s -> "🏡" to "#2E5A3A"
            "zoom 2" in s && "switch" !in s -> "🔍" to "#1F4E79"
            s.trim() == "16:9" -> "🖥️" to "#1F4E79"
            "bluetooth" in s -> "🎧" to "#173A6B"
            "internal speaker" in s -> "🔈" to "#3A3F47"
            "keyboard" in s -> "⌨️" to "#3A3F47"
            "pop-up" in s || "blocked" in s -> "🛡️" to "#5C1F1F"
            "button" in s && "code" in s -> "🔢" to "#3A3F47"
            "done" in s || "saved" in s || "newest" in s -> "✅" to "#2E5A3A"
            "press" in s -> "👉" to "#3A3F47"
            "photo" in s -> "🖼️" to "#5A3E85"
            "update" in s || "version" in s || "download" in s -> "⬇️" to "#1F4E79"
            "remote" in s || "button" in s -> "🎮" to "#3A3F47"
            "testing" in s || "check" in s -> "⏳" to "#3A3F47"
            else -> "📺" to "#3A3F47"
        }
    }
}
