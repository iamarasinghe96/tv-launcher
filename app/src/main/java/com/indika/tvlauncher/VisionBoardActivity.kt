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

    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var board: FrameLayout
    private val tiles = ArrayList<ImageView>()
    private var pool: List<File> = emptyList()
    private val showing = HashMap<ImageView, File>()
    private var tileW = 0
    private var tileH = 0

    private val rotate = object : Runnable {
        override fun run() {
            swapOne()
            handler.postDelayed(this, ROTATE_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF101012.toInt()) }
        board = FrameLayout(this)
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

        pool = files(this).shuffled()
        if (pool.isEmpty()) {
            finish()
            return
        }
        root.post { build(root.width, root.height, hint) }
    }

    private fun build(w: Int, h: Int, hint: View) {
        val d = resources.displayMetrics.density
        // A cork board: warm brown with a soft light in the middle.
        board.background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xFF9C7A55.toInt(), 0xFF8A6845.toInt(), 0xFF73553A.toInt()),
        )

        // The title across the top, like a real board.
        val titleH = (h * 0.17f).toInt()
        val title = TextView(this).apply {
            text = getString(R.string.vision_title)
            typeface = resources.getFont(R.font.pacifico)
            textSize = 46f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setShadowLayer(6f, 4f, 4f, 0xB3000000.toInt())
            includeFontPadding = false
        }
        board.addView(title, FrameLayout.LayoutParams(w, titleH).apply { topMargin = (6 * d).toInt() })

        val count = pool.size.coerceAtMost(MAX_TILES)
        val cols = when {
            count <= 1 -> 1
            count <= 4 -> 2
            count <= 9 -> 3
            else -> 4
        }
        val rows = ceil(count / cols.toDouble()).toInt()
        val gap = (22 * d).toInt()
        val areaH = h - titleH
        tileW = (w - gap * (cols + 1)) / cols
        tileH = (areaH - gap * (rows + 1)) / rows
        val frame = (7 * d).toInt()
        val pins = intArrayOf(0xFFE53935.toInt(), 0xFFFFC107.toInt(), 0xFF43A047.toInt(), 0xFF1E88E5.toInt(), 0xFFEC407A.toInt())

        for (i in 0 until count) {
            // Each picture is a white-framed print pinned at a slight angle.
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(0xFFFAFAF5.toInt())
                setPadding(frame, frame, frame, frame)
                cropToPadding = true
                elevation = 6 * d
                rotation = (Random.nextFloat() - 0.5f) * 6f
            }
            val lp = FrameLayout.LayoutParams(tileW, tileH)
            lp.leftMargin = gap + (i % cols) * (tileW + gap)
            lp.topMargin = titleH + gap + (i / cols) * (tileH + gap)
            board.addView(iv, lp)
            tiles.add(iv)
            load(iv, pool[i])

            val pinSize = (14 * d).toInt()
            val pin = View(this).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(pins[i % pins.size])
                    setStroke((1.5f * d).toInt(), 0x66000000)
                }
                elevation = 10 * d
            }
            board.addView(pin, FrameLayout.LayoutParams(pinSize, pinSize).apply {
                leftMargin = lp.leftMargin + tileW / 2 - pinSize / 2
                topMargin = lp.topMargin - pinSize / 3
            })
        }

        // Start close up on one picture, then zoom out to the whole board.
        val focus = tiles.random()
        val lp = focus.layoutParams as FrameLayout.LayoutParams
        val cx = lp.leftMargin + tileW / 2f
        val cy = lp.topMargin + tileH / 2f
        val zoom = max(w / tileW.toFloat(), h / tileH.toFloat())
        board.pivotX = 0f
        board.pivotY = 0f
        board.scaleX = zoom
        board.scaleY = zoom
        board.translationX = w / 2f - cx * zoom
        board.translationY = h / 2f - cy * zoom

        handler.postDelayed({
            board.animate().scaleX(1f).scaleY(1f).translationX(0f).translationY(0f)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .setDuration(ZOOM_MS)
                .withEndAction {
                    hint.animate().alpha(1f).setDuration(600).start()
                    handler.postDelayed(rotate, ROTATE_MS)
                }
                .start()
        }, HOLD_MS)
    }

    /** Fade one picture to another; uses pictures not on the board first. */
    private fun swapOne() {
        if (tiles.isEmpty()) return
        val unused = pool.filter { it !in showing.values }
        val tile = tiles.random()
        if (unused.isNotEmpty()) {
            fadeTo(tile, unused.random())
        } else if (tiles.size > 1) {
            val other = tiles.filter { it !== tile }.random()
            val a = showing[tile]
            val b = showing[other]
            if (a != null && b != null) {
                fadeTo(tile, b)
                fadeTo(other, a)
            }
        }
    }

    private fun fadeTo(iv: ImageView, f: File) {
        iv.animate().alpha(0.15f).setDuration(450).withEndAction { load(iv, f, fadeIn = true) }.start()
    }

    private fun load(iv: ImageView, f: File, fadeIn: Boolean = false) {
        showing[iv] = f
        val w = tileW
        val h = tileH
        io.execute {
            val bmp = try { decode(f, w, h) } catch (_: Throwable) { null }
            handler.post {
                if (isDestroyed) return@post
                if (bmp != null) iv.setImageBitmap(bmp)
                if (fadeIn) iv.animate().alpha(1f).setDuration(600).start()
            }
        }
    }

    private fun decode(f: File, w: Int, h: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0) return null
        var s = 1
        while (o.outWidth / (s * 2) >= w && o.outHeight / (s * 2) >= h) s *= 2
        var bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
        try {
            val rot = ExifInterface(f.path).rotationDegrees
            if (rot != 0) {
                val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rot.toFloat()) }, true)
                if (r !== bmp) bmp.recycle()
                bmp = r
            }
        } catch (_: Exception) {
        }
        return bmp
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        close()
        return true
    }

    private fun close() {
        handler.removeCallbacksAndMessages(null)
        board.animate().cancel()
        window.decorView.animate().alpha(0f).setDuration(350).withEndAction { finish() }.start()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        io.shutdownNow()
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    companion object {
        const val FOLDER = "VisionBoard"
        private const val MAX_TILES = 12
        private const val HOLD_MS = 1_400L
        private const val ZOOM_MS = 2_600L
        private const val ROTATE_MS = 4_500L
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
