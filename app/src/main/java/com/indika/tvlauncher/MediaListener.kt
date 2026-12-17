package com.indika.tvlauncher

import android.content.ComponentName
import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.service.notification.NotificationListenerService

/**
 * Does nothing with notifications. Android only lets an app control other apps' playback
 * (pause Prime, jump back a few seconds) if it has a notification listener switched on;
 * HelperGuard switches this one on with the permission granted over ADB.
 */
class MediaListener : NotificationListenerService() {
    companion object {
        fun component(c: Context) = ComponentName(c, MediaListener::class.java)

        /** The playing session of [pkg], if Android lets us see it. */
        fun controller(c: Context, pkg: String): MediaController? = try {
            val msm = c.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            msm.getActiveSessions(component(c)).firstOrNull { it.packageName == pkg }
        } catch (_: Throwable) { null }

        /** Pauses [pkg] and steps back [backMs]. Returns false if the app's controls weren't reachable. */
        fun pauseAndRewind(c: Context, pkg: String, backMs: Long): Boolean {
            val mc = controller(c, pkg) ?: return false
            val st = mc.playbackState
            mc.transportControls.pause()
            if (st != null && st.position >= 0) {
                val now = if (st.state == PlaybackState.STATE_PLAYING)
                    st.position + ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
                else st.position
                mc.transportControls.seekTo(maxOf(0L, now - backMs))
            }
            return true
        }
    }
}
