package com.indika.tvlauncher

import android.graphics.Bitmap
import android.widget.ImageView
import java.util.WeakHashMap
import kotlin.math.max

/**
 * The photo layers behind the whole screen, shared with every [GlassView] so each
 * piece of glass can bend the exact part of the photo that lies under it.
 * A small copy of each photo is kept: it is cheap to draw many times a second and,
 * stretched back up, looks softly blurred, like frosted glass.
 */
object Backdrop {
    class Src(val small: Bitmap, val fullW: Int, val fullH: Int)

    var layers: List<ImageView> = emptyList()
    private val sources = WeakHashMap<ImageView, Src>()

    fun makeSmall(full: Bitmap): Bitmap =
        Bitmap.createScaledBitmap(full, max(1, full.width / 6), max(1, full.height / 6), true)

    fun set(view: ImageView, full: Bitmap, small: Bitmap) {
        sources[view] = Src(small, full.width, full.height)
    }

    fun src(view: ImageView): Src? = if (view.drawable == null) null else sources[view]
}
