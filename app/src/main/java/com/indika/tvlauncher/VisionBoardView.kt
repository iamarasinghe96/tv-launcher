package com.indika.tvlauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.ceil
import kotlin.math.max
import kotlin.random.Random

/**
 * The cork vision board: white-framed prints pinned under a "My Vision Board" title.
 * [play] opens close up on one random picture, zooms out to the whole board, then keeps
 * swapping pictures. Used by the daily vision board and by the Prime Video ad cover.
 * Pictures already in [ready] (decoded ahead of time) show instantly.
 */
class VisionBoardView(
    context: Context,
    private val pool: List<File>,
    private val ready: Map<String, Bitmap> = emptyMap(),
) : FrameLayout(context) {

    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val board = FrameLayout(context)
    private val tiles = ArrayList<ImageView>()
    private val showing = HashMap<ImageView, File>()
    private var tileW = 0
    private var tileH = 0
    private var stopped = false

    private val rotate = object : Runnable {
        override fun run() {
            swapOne()
            handler.postDelayed(this, ROTATE_MS)
        }
    }

    init {
        setBackgroundColor(0xFF101012.toInt())
        addView(board, LayoutParams(-1, -1))
    }

    /** Builds the board for a [w]×[h] screen and starts the zoom-out; [zoomedOut] runs when it settles. */
    fun play(w: Int, h: Int, zoomedOut: (() -> Unit)? = null) {
        if (pool.isEmpty() || w <= 0 || h <= 0) return
        val d = resources.displayMetrics.density
        board.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xFF9C7A55.toInt(), 0xFF8A6845.toInt(), 0xFF73553A.toInt()),
        )

        val titleH = (h * 0.17f).toInt()
        board.addView(TextView(context).apply {
            text = context.getString(R.string.vision_title)
            typeface = resources.getFont(R.font.pacifico)
            textSize = 46f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setShadowLayer(6f, 4f, 4f, 0xB3000000.toInt())
            includeFontPadding = false
        }, LayoutParams(w, titleH).apply { topMargin = (6 * d).toInt() })

        val count = pool.size.coerceAtMost(MAX_TILES)
        val cols = when {
            count <= 1 -> 1
            count <= 4 -> 2
            count <= 9 -> 3
            else -> 4
        }
        val rows = ceil(count / cols.toDouble()).toInt()
        val gap = (22 * d).toInt()
        tileW = (w - gap * (cols + 1)) / cols
        tileH = (h - titleH - gap * (rows + 1)) / rows
        val frame = (7 * d).toInt()
        val pins = intArrayOf(0xFFE53935.toInt(), 0xFFFFC107.toInt(), 0xFF43A047.toInt(), 0xFF1E88E5.toInt(), 0xFFEC407A.toInt())

        for (i in 0 until count) {
            val iv = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(0xFFFAFAF5.toInt())
                setPadding(frame, frame, frame, frame)
                cropToPadding = true
                elevation = 6 * d
                rotation = (Random.nextFloat() - 0.5f) * 6f
            }
            val lp = LayoutParams(tileW, tileH)
            lp.leftMargin = gap + (i % cols) * (tileW + gap)
            lp.topMargin = titleH + gap + (i / cols) * (tileH + gap)
            board.addView(iv, lp)
            tiles.add(iv)
            load(iv, pool[i])

            val pinSize = (14 * d).toInt()
            board.addView(View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(pins[i % pins.size])
                    setStroke((1.5f * d).toInt(), 0x66000000)
                }
                elevation = 10 * d
            }, LayoutParams(pinSize, pinSize).apply {
                leftMargin = lp.leftMargin + tileW / 2 - pinSize / 2
                topMargin = lp.topMargin - pinSize / 3
            })
        }

        // Start close up on one random picture, then zoom out to the whole board.
        val focus = tiles.random()
        val lp = focus.layoutParams as LayoutParams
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
            if (stopped) return@postDelayed
            board.animate().scaleX(1f).scaleY(1f).translationX(0f).translationY(0f)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .setDuration(ZOOM_MS)
                .withEndAction {
                    zoomedOut?.invoke()
                    handler.postDelayed(rotate, ROTATE_MS)
                }
                .start()
        }, HOLD_MS)
    }

    fun stop() {
        stopped = true
        handler.removeCallbacksAndMessages(null)
        board.animate().cancel()
        io.shutdownNow()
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
        ready[f.path]?.let { bmp ->
            iv.setImageBitmap(bmp)
            if (fadeIn) iv.animate().alpha(1f).setDuration(600).start()
            return
        }
        val w = tileW
        val h = tileH
        io.execute {
            val bmp = try { decode(f, w, h) } catch (_: Throwable) { null }
            handler.post {
                if (stopped) return@post
                if (bmp != null) iv.setImageBitmap(bmp)
                if (fadeIn) iv.animate().alpha(1f).setDuration(600).start()
            }
        }
    }

    companion object {
        const val MAX_TILES = 12
        private const val HOLD_MS = 1_400L
        private const val ZOOM_MS = 2_600L
        private const val ROTATE_MS = 4_500L

        /** Decodes a picture no bigger than needed for a [w]×[h] tile, turned the right way up. */
        fun decode(f: File, w: Int, h: Int): Bitmap? {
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
    }
}
