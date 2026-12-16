package com.indika.tvlauncher

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.time.LocalDate
import java.util.concurrent.Executors
import kotlin.math.ceil
import kotlin.math.max
import kotlin.random.Random

/**
 * Your vision board, shown the first time the TV is used each day (unless guest
 * mode is on). It opens close up on one picture, then zooms out to reveal the whole
 * board, and the pictures keep changing. Any button closes it.
 */
class VisionBoardActivity : Activity() {

    private var view: VisionBoardView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pool = files(this).shuffled()
        if (pool.isEmpty()) {
            finish()
            return
        }
        val root = FrameLayout(this)
        val board = VisionBoardView(this, pool)
        view = board
        root.addView(board, FrameLayout.LayoutParams(-1, -1))
        val hint = TextView(this).apply {
            text = "Press OK to continue"
            setTextColor(0xCCFFFFFF.toInt())
            textSize = 16f
            alpha = 0f
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
        }
        root.addView(hint, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = (24 * resources.displayMetrics.density).toInt()
        })
        setContentView(root)
        root.post { board.play(root.width, root.height) { hint.animate().alpha(1f).setDuration(600).start() } }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        close()
        return true
    }

    private fun close() {
        view?.stop()
        window.decorView.animate().alpha(0f).setDuration(350).withEndAction { finish() }.start()
    }

    override fun onDestroy() {
        view?.stop()
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    companion object {
        const val FOLDER = "VisionBoard"
        private val EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif")

        fun folders(c: Context): List<File> = listOfNotNull(
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), FOLDER),
            c.getExternalFilesDir(FOLDER),
        )

        fun files(c: Context): List<File> = folders(c)
            .flatMap { it.listFiles()?.toList() ?: emptyList() }
            .filter { it.isFile && it.extension.lowercase() in EXTENSIONS }

        @Suppress("DEPRECATION") // shared with the button helper, which runs in its own process
        private fun prefs(c: Context) = c.getSharedPreferences("launcher", Context.MODE_MULTI_PROCESS)

        fun guestMode(c: Context) = prefs(c).getBoolean("guest_mode", false)

        fun setGuestMode(c: Context, on: Boolean) {
            prefs(c).edit().putBoolean("guest_mode", on).apply()
        }

        /** True the first time this is asked on a new day (and records today). */
        fun firstOpenToday(c: Context): Boolean {
            val today = LocalDate.now().toString()
            val p = prefs(c)
            if (p.getString("vision_day", null) == today) return false
            p.edit().putString("vision_day", today).apply()
            return true
        }
    }
}
