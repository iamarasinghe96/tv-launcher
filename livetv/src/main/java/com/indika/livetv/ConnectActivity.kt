package com.indika.livetv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/**
 * Opens the Surfshark app, whose Auto connect starts working once it's opened, then brings Live TV back.
 * It has no picture of its own. It exists because Android only lets an app that is no longer on screen
 * open a screen for 10 seconds after its last one was opened: this is that last one.
 */
class ConnectActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val began = SystemClock.elapsedRealtime()
    private var left = false
    private var upSince = 0L

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val surfshark = if (state == null) surfshark(this) else null
        if (surfshark == null) return finish()
        try {
            startActivity(surfshark.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        } catch (e: Exception) {
            Log.w("LiveTv", "surfshark", e)
            return finish()
        }
        main.postDelayed(look, 300)
    }

    private val look = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            if (upSince == 0L && vpnUp(this@ConnectActivity)) upSince = now
            // Connected: a moment more so it settles. Not yet: go back while Android still allows it.
            if ((upSince > 0 && now - upSince > 700) || now - began > 8_500) back()
            else main.postDelayed(this, 200)
        }
    }

    private fun back() {
        main.removeCallbacks(look)
        // Live TV is just below this one, so this closes this one too.
        startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION))
    }

    override fun onStop() {
        super.onStop()
        left = true
    }

    /** Back on screen by itself: someone pressed Back in Surfshark. */
    override fun onStart() {
        super.onStart()
        if (left) finish()
    }

    override fun onDestroy() {
        main.removeCallbacks(look)
        super.onDestroy()
    }

    companion object {
        private const val SURFSHARK = "com.surfshark.vpnclient.android"

        fun surfshark(c: Context): Intent? = c.packageManager.run {
            // Amazon's store has its own edition, which may go by another name: look for Surfshark's VPN too.
            val vpns = queryIntentServices(Intent(VpnService.SERVICE_INTERFACE), 0).map { it.serviceInfo.packageName }
            (listOf(SURFSHARK) + vpns.filter { it.startsWith("com.surfshark.") }).firstNotNullOfOrNull {
                getLeanbackLaunchIntentForPackage(it) ?: getLaunchIntentForPackage(it)
            }
        }

        /** Whether this app's own traffic goes through a VPN. */
        fun vpnUp(c: Context): Boolean {
            val cm = c.getSystemService(ConnectivityManager::class.java)
            return cm.getNetworkCapabilities(cm.activeNetwork ?: return false)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
    }
}
