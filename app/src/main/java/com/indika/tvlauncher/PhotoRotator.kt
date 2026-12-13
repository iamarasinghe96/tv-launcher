package com.indika.tvlauncher

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * Shows the photos from the TV's photo folder in the big banner, one after another,
 * with a crossfade and a slow zoom. Only two pictures are kept in memory at a time.
 */
class PhotoRotator(
    private val activity: Activity,
    private val viewA: ImageView,
    private val viewB: ImageView,
    private val profile: ImageView,
    private val onChange: (caption: String, index: Int, total: Int) -> Unit,
) {
    private class Photo(val bitmap: Bitmap, val caption: String, val small: Bitmap)

    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var files: List<File> = emptyList()
    private var pos = -1
    private var front = viewA
    private var back = viewB
    private var running = false
    private var zoom: ObjectAnimator? = null
    private val tick = Runnable { showNext() }

    fun folders(): List<File> = listOfNotNull(
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), FOLDER),
        activity.getExternalFilesDir("photos"),
    )

    fun start() {
        running = true
        handler.removeCallbacks(tick)
        io.execute {
            val list = scan()
            val face = loadProfile()
            handler.post {
                if (face != null) profile.setImageBitmap(face)
                files = list
                pos = -1
                if (list.isEmpty()) {
                    onChange("Add photos to Pictures/$FOLDER", 0, 0)
                } else {
                    showNext()
                }
            }
        }
    }

    fun stop() {
        running = false
        handler.removeCallbacks(tick)
        zoom?.cancel()
    }

    fun shutdown() {
        stop()
        io.shutdownNow()
    }

    private fun showNext() {
        if (!running || files.isEmpty()) return
        pos = (pos + 1) % files.size
        val file = files[pos]
        val idx = pos
        val total = files.size
        val sw = activity.resources.displayMetrics.widthPixels
        val sh = activity.resources.displayMetrics.heightPixels
        val fit = minOf(1f, 1920f / sw, 1080f / sh)
        val w = (sw * fit).toInt()
        val h = (sh * fit).toInt()
        io.execute {
            val photo = try { decode(file, w, h) } catch (t: Throwable) { null }
            handler.post {
                if (!running) return@post
                if (photo == null) {
                    handler.postDelayed(tick, 300) // skip files that can't be read
                    return@post
                }
                crossfade(photo.bitmap)
                Backdrop.set(front, photo.bitmap, photo.small)
                onChange(photo.caption, idx, total)
                handler.postDelayed(tick, INTERVAL_MS)
            }
        }
    }

    private fun crossfade(bmp: Bitmap) {
        val incoming = back
        val outgoing = front
        incoming.setImageBitmap(bmp)
        incoming.alpha = 0f
        incoming.animate().alpha(1f).setDuration(FADE_MS).start()
        outgoing.animate().alpha(0f).setDuration(FADE_MS)
            .withEndAction { if (outgoing.alpha == 0f) outgoing.setImageDrawable(null) }
            .start()

        zoom?.cancel()
        zoom = ObjectAnimator.ofPropertyValuesHolder(
            incoming,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.06f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.06f),
        ).apply {
            duration = INTERVAL_MS + FADE_MS
            interpolator = LinearInterpolator()
            start()
        }
        front = incoming
        back = outgoing
    }

    private fun scan(): List<File> {
        val out = ArrayList<File>()
        fun walk(dir: File, depth: Int) {
            val children = dir.listFiles() ?: return
            for (f in children) {
                if (f.isDirectory) {
                    if (depth < 3 && !f.name.startsWith(".")) walk(f, depth + 1)
                } else if (f.extension.lowercase() in EXTENSIONS &&
                    !f.nameWithoutExtension.equals("profile", ignoreCase = true)
                ) {
                    out.add(f)
                }
            }
        }
        for (dir in folders()) walk(dir, 0)
        out.shuffle()
        return out
    }

    private fun loadProfile(): Bitmap? {
        for (dir in folders()) {
            for (ext in EXTENSIONS) {
                val f = File(dir, "profile.$ext")
                if (f.isFile) {
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(f.path, o)
                    var sample = 1
                    while (o.outWidth / (sample * 2) >= 160 && o.outHeight / (sample * 2) >= 160) sample *= 2
                    return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
                }
            }
        }
        return null
    }

    private fun decode(f: File, w: Int, h: Int): Photo? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        // Load at roughly screen size (at most Full HD) instead of full camera
        // resolution: a 24 MP photo would otherwise take ~100 MB, and TCL's memory
        // manager closes apps that use that much.
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= w * 3 / 4 && bounds.outHeight / (sample * 2) >= h * 3 / 4) sample *= 2
        var bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        val cover = maxOf(w.toFloat() / bmp.width, h.toFloat() / bmp.height)
        if (cover < 1f) {
            val scaled = Bitmap.createScaledBitmap(
                bmp, (bmp.width * cover).toInt().coerceAtLeast(1), (bmp.height * cover).toInt().coerceAtLeast(1), true,
            )
            if (scaled !== bmp) bmp.recycle()
            bmp = scaled
        }

        var caption = ""
        try {
            val exif = ExifInterface(f.path)
            val rotation = exif.rotationDegrees
            if (rotation != 0) {
                val m = Matrix().apply { postRotate(rotation.toFloat()) }
                val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                if (rotated !== bmp) bmp.recycle()
                bmp = rotated
            }
        } catch (_: Exception) {
        }

        // Tall photos: show the whole picture over a soft, darkened copy of itself
        // instead of cropping off heads.
        if (bmp.height > bmp.width) bmp = letterbox(bmp, w, h)
        return Photo(bmp, caption, Backdrop.makeSmall(bmp))
    }

    private fun letterbox(src: Bitmap, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

        val tinyW = 24
        val tinyH = max(1, tinyW * src.height / src.width)
        val tiny = Bitmap.createScaledBitmap(src, tinyW, tinyH, true)
        val cover = max(w.toFloat() / tinyW, h.toFloat() / tinyH)
        val cw = tinyW * cover
        val ch = tinyH * cover
        c.drawBitmap(tiny, null, RectF((w - cw) / 2, (h - ch) / 2, (w + cw) / 2, (h + ch) / 2), paint)
        c.drawColor(0x8C000000.toInt())
        tiny.recycle()

        val fit = h.toFloat() / src.height
        val fw = src.width * fit
        // Sit the picture on the right, so the date and apps on the left stay clear.
        val left = w * 0.62f - fw / 2
        c.drawBitmap(src, null, RectF(left, 0f, left + fw, h.toFloat()), paint)
        src.recycle()
        return out
    }

    companion object {
        const val FOLDER = "TVPhotos"
        private const val INTERVAL_MS = 10_000L
        private const val FADE_MS = 1_200L
        private val EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif")
    }
}
