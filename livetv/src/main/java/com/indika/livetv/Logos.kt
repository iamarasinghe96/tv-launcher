package com.indika.livetv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * The channels' logos, made small once and then kept on this TV, so they're there at once.
 * PEO's are large pictures with the logo somewhere in a see-through frame, so the frame is cut off.
 */
class Logos(c: Context, private val width: Int, private val height: Int) {
    private val dir = File(c.cacheDir, "logos-$width").apply { mkdirs() }
    private val main = Handler(Looper.getMainLooper())
    // One at a time and in the background: a channel may be playing.
    private val io = Executors.newSingleThreadExecutor { job ->
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            job.run()
        }, "logos")
    }
    private val kept = ConcurrentHashMap<String, Bitmap>()
    private val asked = HashMap<String, MutableList<(Bitmap) -> Unit>>()

    /** The logo if it's ready. If not, null, and [later] gets it on the main thread once it is. */
    fun get(url: String, later: (Bitmap) -> Unit = {}): Bitmap? {
        kept[url]?.let { return it }
        if (!url.startsWith("https://")) return null
        asked[url]?.let { it += later; return null }
        asked[url] = mutableListOf(later)
        io.execute {
            val b = try { load(url) } catch (e: Exception) { Log.w("LiveTv", "logo", e); null }
            if (b != null) kept[url] = b
            main.post { asked.remove(url)?.forEach { if (b != null) it(b) } }
        }
        return null
    }

    private fun load(url: String): Bitmap? {
        val file = File(dir, Integer.toHexString(url.hashCode()) + ".png")
        BitmapFactory.decodeFile(file.path)?.let { return it }
        val bytes = download(url)
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0) return null
        o.inJustDecodeBounds = false
        o.inSampleSize = 1
        while (o.outWidth / (o.inSampleSize * 2) >= width * 3) o.inSampleSize *= 2
        val small = shrink(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o) ?: return null) ?: return null
        val part = File(dir, file.name + ".part")
        part.outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it) }
        part.renameTo(file)
        return small
    }

    private fun shrink(b: Bitmap): Bitmap? {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        val look = look(px, b.width) ?: return null
        val pad = if (look.dark) height / 8f else 0f
        val scale = minOf((width - 2 * pad) / look.width, (height - 2 * pad) / look.height)
        val w = look.width * scale
        val h = look.height * scale
        val out = Bitmap.createBitmap((w + 2 * pad).toInt().coerceAtLeast(1), (h + 2 * pad).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        Canvas(out).apply {
            if (look.dark) { // a black logo wouldn't show on the app's dark panels
                paint.color = Color.WHITE
                drawRoundRect(RectF(0f, 0f, out.width.toFloat(), out.height.toFloat()), pad, pad, paint)
            }
            drawBitmap(b, Rect(look.left, look.top, look.right, look.bottom), RectF(pad, pad, pad + w, pad + h), paint)
        }
        return out
    }

    class Look(val left: Int, val top: Int, val right: Int, val bottom: Int, val dark: Boolean) {
        val width get() = right - left
        val height get() = bottom - top
    }

    companion object {
        /** Where the visible part of a picture is, and whether it's too dark for a dark background. */
        fun look(px: IntArray, width: Int): Look? {
            var left = width; var top = Int.MAX_VALUE; var right = -1; var bottom = -1
            var light = 0L; var seen = 0L
            for (i in px.indices) {
                val p = px[i]
                if (p ushr 24 < 40) continue
                val x = i % width; val y = i / width
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
                light += maxOf((p shr 16) and 255, (p shr 8) and 255, p and 255)
                seen++
            }
            if (seen == 0L) return null
            return Look(left, top, right + 1, bottom + 1, light / seen < 80)
        }
    }
}
