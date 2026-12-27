package com.indika.homecam

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

class MainActivity : Activity() {

    private lateinit var libVlc: LibVLC
    private lateinit var player: MediaPlayer
    private lateinit var videoLayout: VLCVideoLayout
    private lateinit var status: TextView
    private lateinit var overlay: View
    private lateinit var title: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var cameras: List<Camera> = emptyList()
    private var index = 0
    private var retryCount = 0
    private var active = false

    private val retryRunnable = Runnable { playCurrent() }
    private val hideOverlay = Runnable { overlay.visibility = View.GONE }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)

        videoLayout = findViewById(R.id.video)
        status = findViewById(R.id.status)
        overlay = findViewById(R.id.overlay)
        title = findViewById(R.id.cameraName)
        findViewById<Button>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        libVlc = LibVLC(this, arrayListOf("--rtsp-tcp", "--network-caching=600", "--no-stats"))
        player = MediaPlayer(libVlc)
        player.setEventListener { e ->
            runOnUiThread {
                when (e.type) {
                    MediaPlayer.Event.Playing -> { retryCount = 0; status.visibility = View.GONE }
                    MediaPlayer.Event.Buffering ->
                        if (e.buffering < 100f) showStatus("Buffering…") else status.visibility = View.GONE
                    MediaPlayer.Event.EncounteredError,
                    MediaPlayer.Event.EndReached -> if (active) scheduleRetry()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        player.attachViews(videoLayout, null, false, false)
        player.videoScale = MediaPlayer.ScaleType.SURFACE_BEST_FIT
        active = true
        retryCount = 0
        cameras = CameraStore.load(this)
        if (cameras.isEmpty()) {
            startActivity(Intent(this, SettingsActivity::class.java))
            return
        }
        index = CameraStore.lastIndex(this).coerceIn(0, cameras.size - 1)
        playCurrent()
        flashOverlay()
    }

    override fun onStop() {
        super.onStop()
        active = false
        handler.removeCallbacksAndMessages(null)
        player.stop()
        player.detachViews()
    }

    override fun onDestroy() {
        super.onDestroy()
        player.release()
        libVlc.release()
    }

    private fun playCurrent() {
        handler.removeCallbacks(retryRunnable)
        val cam = cameras.getOrNull(index) ?: return
        title.text = "${cam.name}   (${index + 1}/${cameras.size})"
        showStatus("Connecting to ${cam.name}…")
        val media = Media(libVlc, Uri.parse(cam.rtspUrl()))
        media.setHWDecoderEnabled(true, false)
        media.addOption(":network-caching=600")
        media.addOption(":rtsp-tcp")
        player.media = media
        media.release()
        player.play()
    }

    private fun scheduleRetry() {
        if (cameras.isEmpty()) return
        retryCount++
        val delay = (2000L * retryCount).coerceAtMost(15000L)
        showStatus("Can't reach camera. Retrying in ${delay / 1000}s…\nAway from the house, check that Tailscale is on.\nTo check the password, press OK for Settings.")
        handler.removeCallbacks(retryRunnable)
        handler.postDelayed(retryRunnable, delay)
    }

    private fun showStatus(msg: String) {
        status.text = msg
        status.visibility = View.VISIBLE
    }

    private fun switchCamera(step: Int) {
        if (cameras.size < 2) return
        index = (index + step + cameras.size) % cameras.size
        CameraStore.setLastIndex(this, index)
        retryCount = 0
        player.stop()
        playCurrent()
        flashOverlay()
    }

    private fun flashOverlay() {
        overlay.visibility = View.VISIBLE
        handler.removeCallbacks(hideOverlay)
        handler.postDelayed(hideOverlay, 4000)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP,
            KeyEvent.KEYCODE_DPAD_RIGHT -> { switchCamera(1); return true }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT -> { switchCamera(-1); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (overlay.visibility == View.VISIBLE) {
                    startActivity(Intent(this, SettingsActivity::class.java))
                } else flashOverlay()
                return true
            }
            KeyEvent.KEYCODE_MENU -> {
                startActivity(Intent(this, SettingsActivity::class.java)); return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }
}
