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

        private fun pos(st: PlaybackState?): Long {
            if (st == null) return -1
            return if (st.state == PlaybackState.STATE_PLAYING)
                st.position + ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
            else st.position
        }

        private fun can(st: PlaybackState?, action: Long) = st != null && (st.actions and action) != 0L

        /**
         * Pauses [pkg] and steps back [backMs]: first by jumping to a time, and if that
         * doesn't move the player, with its rewind control. [report] gets a line saying
         * exactly what happened, for the "Prime ad breaks" page.
         */
        fun pauseAndRewind(c: Context, pkg: String, backMs: Long, report: (String) -> Unit): Boolean {
            val mc = controller(c, pkg)
            if (mc == null) {
                val all = try {
                    (c.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager)
                        .getActiveSessions(component(c)).joinToString { it.packageName }
                } catch (t: Throwable) { "blocked: ${t.javaClass.simpleName}" }
                report("PAUSE: Prime's controls not reachable (sessions: ${all.ifEmpty { "none" }})")
                return false
            }
            val st = mc.playbackState
            val before = pos(st)
            mc.transportControls.pause()
            val canSeek = can(st, PlaybackState.ACTION_SEEK_TO)
            val canRew = can(st, PlaybackState.ACTION_REWIND)
            if (before < 0) { report("PAUSE: paused; Prime gave no position, can't step back"); return true }
            val target = maxOf(0L, before - backMs)
            mc.transportControls.seekTo(target)
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                val after = pos(mc.playbackState)
                val moved = after in 0..(target + 1_500)
                if (moved) {
                    report("PAUSE: paused and stepped back ${(before - after) / 1000.0}s (seek ok)")
                } else {
                    mc.transportControls.rewind()
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        val after2 = pos(mc.playbackState)
                        report("PAUSE: seek ignored (pos ${before / 1000}s → ${after / 1000}s, seek ${if (canSeek) "listed" else "not listed"}); " +
                            "rewind ${if (canRew) "listed" else "not listed"} → pos ${after2 / 1000}s")
                    }, 1_200)
                }
            }, 1_000)
            return true
        }
    }
}
