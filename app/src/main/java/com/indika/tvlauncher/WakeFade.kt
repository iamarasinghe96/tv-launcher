package com.indika.tvlauncher

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator

/**
 * A slow fade-in when the TV turns on. When the screen goes off, a black layer is
 * put over everything (unseen, the screen is off); when it comes back on, the layer
 * fades away over two seconds. It never takes the remote's buttons and always
 * removes itself, even if the fade is interrupted. Same idea as couch-tv's WakeMask.
 */
class WakeFade(private val service: AccessibilityService) {

    private val handler = Handler(Looper.getMainLooper())
    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var cover: View? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> if (enabled(service)) show()
                Intent.ACTION_SCREEN_ON -> fadeAway()
            }
        }
    }

    fun start() {
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            service.registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED)
        } else {
            service.registerReceiver(receiver, f)
        }
    }

    fun stop() {
        try {
            service.unregisterReceiver(receiver)
        } catch (_: Exception) {
        }
        remove()
    }

    private fun show() {
        if (cover != null) return
        val v = View(service).apply { setBackgroundColor(Color.BLACK) }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        try {
            wm.addView(v, lp)
            cover = v
        } catch (e: Exception) {
            Log.w(TAG, "could not add the wake cover", e)
        }
    }

    private fun fadeAway() {
        val v = cover ?: return
        // Never leave the screen black: remove it a few seconds later whatever happens.
        handler.postDelayed({ remove() }, SAFETY_MS)
        handler.postDelayed({
            v.animate().alpha(0f).setDuration(FADE_MS)
                .setInterpolator(DecelerateInterpolator(1.4f))
                .withEndAction { remove() }
                .start()
        }, HOLD_MS)
    }

    private fun remove() {
        val v = cover ?: return
        cover = null
        try {
            wm.removeView(v)
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val TAG = "FamilyHome"
        private const val HOLD_MS = 300L
        private const val FADE_MS = 2_000L
        private const val SAFETY_MS = 5_000L

        @Suppress("DEPRECATION")
        private fun prefs(c: Context) = c.getSharedPreferences("options", Context.MODE_MULTI_PROCESS)

        fun enabled(c: Context) = prefs(c).getBoolean("wake_fade", true)

        fun setEnabled(c: Context, on: Boolean) {
            prefs(c).edit().putBoolean("wake_fade", on).apply()
        }
    }
}
