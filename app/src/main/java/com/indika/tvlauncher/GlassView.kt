package com.indika.tvlauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.widget.ImageView
import kotlin.math.max
import kotlin.math.min

/**
 * A piece of "liquid glass": a thick, clear slab lying on the screen.
 *
 * - Middle: the photo underneath, slightly magnified and softly blurred.
 * - Rounded edge: photo from just outside the glass squeezed into a thin band,
 *   bent like a water drop, with the colours split a little (prism fringe).
 * - A thin bright rim catching the light, brightest at the top, and a soft sheen.
 * - Turns lighter over dark photos and darker over bright ones.
 * - Brighter rim and glow while its button is selected.
 *
 * It redraws continuously so the bending follows the moving photo underneath.
 * Put it as the first child of a button; the button's focus drives the look.
 * With [rimOnly] it draws just the rim, to sit on top of an app's logo.
 */
class GlassView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** Corner radius in pixels; negative means fully rounded (pill or circle). */
    var cornerRadius = -1f
        set(value) {
            field = value
            rebuild()
            invalidate()
        }

    var rimOnly = false

    private val dp = resources.displayMetrics.density
    private val box = RectF()
    private val shape = Path()
    private val inner = Path()
    private val rimPath = Path()
    private var band = 0f

    private val m = Matrix()
    private val base = Matrix()
    private val inv = Matrix()
    private val pts = FloatArray(2)
    private val here = IntArray(2)
    private val there = IntArray(2)

    private val photo = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    /** One paint per colour channel; added together they rebuild the photo with a fringe. */
    private val channel = Array(3) { i ->
        Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply {
            val a = FloatArray(20)
            a[i * 5 + i] = 1f
            a[18] = 1f
            colorFilter = ColorMatrixColorFilter(ColorMatrix(a))
            if (i > 0) xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        }
    }

    private val tint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    init {
        setWillNotDraw(false)
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun radius() = if (cornerRadius < 0) min(width, height) / 2f else cornerRadius

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = rebuild()

    private fun rebuild() {
        if (width == 0 || height == 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        val r = radius()
        box.set(0f, 0f, w, h)
        shape.reset()
        shape.addRoundRect(box, r, r, Path.Direction.CW)

        band = (min(w, h) * 0.16f).coerceIn(4 * dp, 12 * dp)
        val ir = max(r - band, 0f)
        inner.reset()
        inner.addRoundRect(RectF(band, band, w - band, h - band), ir, ir, Path.Direction.CW)

        val s = 0.75f * dp
        val rr = max(r - s, 0f)
        rimPath.reset()
        rimPath.addRoundRect(RectF(s, s, w - s, h - s), rr, rr, Path.Direction.CW)

        sheen.shader = LinearGradient(0f, 0f, 0f, h * 0.55f, 0x40FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        rim.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(0xF2FFFFFF.toInt(), 0x30FFFFFF, 0x8CFFFFFF.toInt()),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        val selected = (parent as? View)?.isFocused == true
        if (!rimOnly) drawGlass(canvas, selected)

        rim.strokeWidth = if (selected) 2.2f * dp else 1.2f * dp
        rim.alpha = if (selected) 255 else 190
        canvas.drawPath(rimPath, rim)

        if (isShown) postInvalidateDelayed(FRAME_MS)
    }

    private fun drawGlass(canvas: Canvas, selected: Boolean) {
        getLocationOnScreen(here)
        val cx = width / 2f
        val cy = height / 2f

        canvas.save()
        canvas.clipPath(shape)
        canvas.drawColor(0x14FFFFFF)

        // Middle: magnified, softly blurred photo.
        var front: ImageView? = null
        var frontSrc: Backdrop.Src? = null
        for (layer in Backdrop.layers) {
            val src = Backdrop.src(layer) ?: continue
            if (layer.alpha <= 0.01f || !mapLayer(layer, src, m)) continue
            if (front == null || layer.alpha > front.alpha) {
                front = layer
                frontSrc = src
                base.set(m)
            }
            m.postScale(MAGNIFY, MAGNIFY, cx, cy)
            photo.alpha = (layer.alpha * 255).toInt().coerceIn(0, 255)
            canvas.drawBitmap(src.small, m, photo)
        }

        var lum = 0.4f
        if (frontSrc != null) {
            // Edge: photo from just outside squeezed into the band, colours split a little.
            canvas.save()
            canvas.clipOutPath(inner)
            val id = canvas.saveLayer(box, null)
            for (i in 0..2) {
                m.set(base)
                val k = EDGE - FRINGE * i
                m.postScale(k, k, cx, cy)
                canvas.drawBitmap(frontSrc.small, m, channel[i])
            }
            canvas.restoreToCount(id)
            canvas.restore()

            // How bright the photo is under the middle of the glass.
            if (base.invert(inv)) {
                pts[0] = cx
                pts[1] = cy
                inv.mapPoints(pts)
                lum = luminance(frontSrc.small, pts[0], pts[1])
            }
        }

        // Lighter over dark photos, darker over bright ones; brighter when selected.
        val white = 0.06f + 0.14f * (1f - lum) + if (selected) 0.14f else 0f
        tint.color = Color.argb((white * 255).toInt().coerceIn(0, 255), 255, 255, 255)
        canvas.drawPaint(tint)
        val black = (lum - 0.55f).coerceAtLeast(0f) / 0.45f * 0.22f
        if (black > 0f) {
            tint.color = Color.argb((black * 255).toInt().coerceIn(0, 255), 0, 0, 0)
            canvas.drawPaint(tint)
        }

        canvas.drawRect(0f, 0f, width.toFloat(), height * 0.55f, sheen)
        canvas.restore()
    }

    /** Matrix that draws [layer]'s small photo exactly where it sits on screen, in this view's coordinates. */
    private fun mapLayer(layer: ImageView, src: Backdrop.Src, out: Matrix): Boolean {
        val p = layer.parent as? View ?: return false
        out.reset()
        out.setScale(src.fullW / src.small.width.toFloat(), src.fullH / src.small.height.toFloat())
        out.postConcat(layer.imageMatrix)
        out.postScale(layer.scaleX, layer.scaleY, layer.pivotX, layer.pivotY)
        p.getLocationOnScreen(there)
        out.postTranslate(there[0] + layer.left.toFloat() - here[0], there[1] + layer.top.toFloat() - here[1])
        val s = totalScale()
        if (s != 1f) out.postScale(1f / s, 1f / s)
        return true
    }

    private fun totalScale(): Float {
        var s = 1f
        var v: View? = this
        while (v != null) {
            s *= v.scaleX
            v = v.parent as? View
        }
        return s
    }

    private fun luminance(b: Bitmap, x: Float, y: Float): Float {
        val px = b.getPixel(x.toInt().coerceIn(0, b.width - 1), y.toInt().coerceIn(0, b.height - 1))
        return (0.299f * Color.red(px) + 0.587f * Color.green(px) + 0.114f * Color.blue(px)) / 255f
    }

    private companion object {
        const val FRAME_MS = 40L
        const val MAGNIFY = 1.07f
        const val EDGE = 0.80f
        const val FRINGE = 0.025f
    }
}
