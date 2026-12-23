package com.indika.tvlauncher

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * CH+ / CH- in PEO TV GO.
 *
 * PEO TV GO has no channel buttons, but on a phone you change channel by swiping across the
 * video: left for the next channel, right for the previous one. It skips channels that aren't
 * in the subscription and stops at both ends of the list. This makes that swipe.
 *
 * What the app needs (read from version 2.3.1):
 *  - more than 300 px sideways on its error and lock screens (100 px on the video itself);
 *  - under half a second, because a longer touch changes brightness or volume instead;
 *  - a start point away from its own buttons, which sit at the top left, the middle and the bottom.
 */
class PeoChannels(private val service: AccessibilityService) {

    private val handler = Handler(Looper.getMainLooper())
    private var waiting = 0 // presses still to do: above 0 = next, below 0 = previous
    private var swiping = false

    /** Moves one channel. False if no channel is open on screen. */
    fun step(next: Boolean): Boolean {
        if (videoArea() == null) return false
        waiting = (waiting + if (next) 1 else -1).coerceIn(-MAX_WAITING, MAX_WAITING)
        if (!swiping) swipe()
        return true
    }

    private fun swipe() {
        val area = if (waiting == 0) null else videoArea()
        if (area == null) {
            waiting = 0
            swiping = false
            return
        }
        val next = waiting > 0
        waiting += if (next) -1 else 1

        val left = area.left + area.width() * 0.15f
        val right = area.left + area.width() * 0.85f
        val y = area.top + area.height() * 0.36f
        val path = Path().apply {
            moveTo(if (next) right else left, y)
            lineTo(if (next) left else right, y)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, SWIPE_MS))
            .build()
        swiping = service.dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) {
                handler.postDelayed({ swipe() }, GAP_MS)
            }

            override fun onCancelled(g: GestureDescription?) {
                Log.w(TAG, "channel swipe cancelled")
                waiting = 0
                swiping = false
            }
        }, handler)
        if (!swiping) {
            Log.w(TAG, "channel swipe refused")
            waiting = 0
        }
    }

    /** Where the video is on screen, or null when no channel is open. */
    private fun videoArea(): Rect? = try {
        service.rootInActiveWindow
            ?.findAccessibilityNodeInfosByViewId("$PACKAGE:id/videoContainer")
            ?.firstOrNull { it.isVisibleToUser }
            ?.let { node -> Rect().also { node.getBoundsInScreen(it) } }
            ?.takeIf { r ->
                val screen = service.resources.displayMetrics
                r.intersect(0, 0, screen.widthPixels, screen.heightPixels)
            }
    } catch (_: Exception) {
        null
    }

    companion object {
        const val PACKAGE = "com.peotv.peotvgo"
        private const val TAG = "FamilyHome"
        private const val SWIPE_MS = 150L
        private const val GAP_MS = 250L
        private const val MAX_WAITING = 10
    }
}
