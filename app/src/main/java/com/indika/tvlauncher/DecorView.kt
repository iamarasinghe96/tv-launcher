package com.indika.tvlauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Festival decorations drawn over the photo:
 * - Christmas: falling snow and a string of twinkling fairy lights.
 * - Vesak: glowing lanterns (Vesak kudu) drifting upwards.
 * - Awurudu: red and gold flower petals falling.
 * - Poya: a soft full moon with twinkling stars.
 */
class DecorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var kind: Festivals.Kind? = null
        set(value) {
            field = value
            particles.clear()
            moonGlowAt = -1f
            visibility = if (value == null || value == Festivals.Kind.OTHER) GONE else VISIBLE
            invalidate()
        }

    private val dp = resources.displayMetrics.density
    private val rnd = Random(System.nanoTime())
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var t = 0f

    private class P(var x: Float, var y: Float, var size: Float, var speed: Float, var phase: Float, var color: Int)

    private val particles = ArrayList<P>()

    init {
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }

    override fun onDraw(canvas: Canvas) {
        val k = kind ?: return
        if (width == 0) return
        t += 1f / 25f
        when (k) {
            Festivals.Kind.CHRISTMAS -> christmas(canvas)
            Festivals.Kind.VESAK -> vesak(canvas)
            Festivals.Kind.AWURUDU -> awurudu(canvas)
            Festivals.Kind.POYA -> poya(canvas)
            Festivals.Kind.OTHER -> return
        }
        if (isShown && hasWindowFocus()) postInvalidateDelayed(40) else postInvalidateDelayed(500)
    }

    // ---------- Christmas ----------
    private fun christmas(c: Canvas) {
        fill(90) { P(rnd.nextFloat() * width, rnd.nextFloat() * height, (1.5f + rnd.nextFloat() * 3f) * dp, (0.6f + rnd.nextFloat() * 1.6f) * dp, rnd.nextFloat() * 6f, Color.WHITE) }
        paint.style = Paint.Style.FILL
        for (p in particles) {
            p.y += p.speed
            p.x += sin(t + p.phase) * 0.4f * dp
            if (p.y > height + 10) { p.y = -10f; p.x = rnd.nextFloat() * width }
            paint.color = Color.argb(200, 255, 255, 255)
            c.drawCircle(p.x, p.y, p.size, paint)
        }
        // Fairy lights hanging along the top edge.
        val bulbs = 26
        val colors = intArrayOf(0xFFFF5252.toInt(), 0xFFFFD740.toInt(), 0xFF69F0AE.toInt(), 0xFF40C4FF.toInt())
        paint.color = 0x99FFFFFF.toInt()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f * dp
        path.reset()
        for (i in 0..bulbs) {
            val x = width * i / bulbs.toFloat()
            val y = 14 * dp + sin(i * 0.9f) * 6 * dp
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        c.drawPath(path, paint)
        paint.style = Paint.Style.FILL
        for (i in 0 until bulbs) {
            val x = width * (i + 0.5f) / bulbs
            val y = 20 * dp + sin((i + 0.5f) * 0.9f) * 6 * dp
            val on = 0.45f + 0.55f * ((sin(t * 2.2f + i * 1.7f) + 1f) / 2f)
            val col = colors[i % colors.size]
            softGlow(c, x, y, 11 * dp, col, 0.35f * on)
            paint.color = Color.argb((255 * on).toInt(), Color.red(col), Color.green(col), Color.blue(col))
            c.drawOval(x - 3 * dp, y - 4.5f * dp, x + 3 * dp, y + 4.5f * dp, paint)
        }
    }

    // ---------- Vesak ----------
    private fun vesak(c: Canvas) {
        val colors = intArrayOf(0xFFFFC107.toInt(), 0xFFFF7043.toInt(), 0xFFFFEB3B.toInt(), 0xFFF48FB1.toInt(), 0xFF81D4FA.toInt())
        fill(9) { P(rnd.nextFloat() * width, height * (0.2f + rnd.nextFloat()), (16 + rnd.nextFloat() * 14) * dp, (0.25f + rnd.nextFloat() * 0.35f) * dp, rnd.nextFloat() * 6f, colors[rnd.nextInt(colors.size)]) }
        for (p in particles) {
            p.y -= p.speed
            val x = p.x + sin(t * 0.6f + p.phase) * 10 * dp
            if (p.y < -p.size * 3) { p.y = height + p.size * 3; p.x = rnd.nextFloat() * width }
            lantern(c, x, p.y, p.size, p.color, 0.75f + 0.25f * sin(t * 3f + p.phase))
        }
    }

    private fun lantern(c: Canvas, x: Float, y: Float, s: Float, col: Int, flicker: Float) {
        softGlow(c, x, y, s * 2.4f, col, 0.45f * flicker)
        // Diamond-shaped Vesak kudu with a top and bottom cap.
        path.reset()
        path.moveTo(x, y - s)
        path.lineTo(x + s * 0.8f, y)
        path.lineTo(x, y + s)
        path.lineTo(x - s * 0.8f, y)
        path.close()
        paint.style = Paint.Style.FILL
        paint.color = Color.argb((220 * flicker).toInt(), Color.red(col), Color.green(col), Color.blue(col))
        c.drawPath(path, paint)
        paint.color = Color.argb((230 * flicker).toInt(), 255, 250, 220)
        c.drawCircle(x, y, s * 0.28f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f * dp
        paint.color = 0xCCFFFFFF.toInt()
        c.drawPath(path, paint)
        // Paper tails.
        paint.strokeWidth = 1f * dp
        for (i in -1..1) c.drawLine(x + i * s * 0.25f, y + s, x + i * s * 0.35f, y + s * 1.9f, paint)
    }

    // ---------- Awurudu ----------
    private fun awurudu(c: Canvas) {
        val colors = intArrayOf(0xFFE53935.toInt(), 0xFFFF7043.toInt(), 0xFFFFC107.toInt())
        fill(34) { P(rnd.nextFloat() * width, rnd.nextFloat() * height, (5 + rnd.nextFloat() * 5) * dp, (0.8f + rnd.nextFloat() * 1.2f) * dp, rnd.nextFloat() * 6f, colors[rnd.nextInt(colors.size)]) }
        paint.style = Paint.Style.FILL
        for (p in particles) {
            p.y += p.speed
            p.x += sin(t * 1.3f + p.phase) * 0.6f * dp
            if (p.y > height + 20) { p.y = -20f; p.x = rnd.nextFloat() * width }
            flower(c, p.x, p.y, p.size, p.color, t * 40f + p.phase * 60f)
        }
    }

    private fun flower(c: Canvas, x: Float, y: Float, s: Float, col: Int, rot: Float) {
        c.save()
        c.rotate(rot, x, y)
        paint.color = Color.argb(225, Color.red(col), Color.green(col), Color.blue(col))
        for (i in 0 until 5) {
            val a = i * 2 * PI / 5
            c.drawCircle(x + (cos(a) * s * 0.55f).toFloat(), y + (sin(a) * s * 0.55f).toFloat(), s * 0.45f, paint)
        }
        paint.color = 0xFFFFEB3B.toInt()
        c.drawCircle(x, y, s * 0.3f, paint)
        c.restore()
    }

    // ---------- Poya ----------
    private fun poya(c: Canvas) {
        fill(40) { P(rnd.nextFloat() * width, rnd.nextFloat() * height * 0.55f, (0.8f + rnd.nextFloat() * 1.6f) * dp, 0f, rnd.nextFloat() * 6f, Color.WHITE) }
        paint.style = Paint.Style.FILL
        for (p in particles) {
            val a = 0.3f + 0.7f * ((sin(t * 1.5f + p.phase) + 1f) / 2f)
            paint.color = Color.argb((200 * a).toInt(), 255, 255, 255)
            c.drawCircle(p.x, p.y, p.size, paint)
        }
        val mx = width * 0.80f
        val my = height * 0.24f
        val r = 46 * dp
        if (moonGlowAt != mx) {
            // Warm golden moon: pale gold in the middle, deeper gold at the edge, warm halo.
            glow.shader = RadialGradient(mx, my, r * 3.2f, 0x70FFC94D, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            moonFace.shader = RadialGradient(
                mx - r * 0.25f, my - r * 0.25f, r * 1.25f,
                intArrayOf(0xFFFFF1B8.toInt(), 0xFFFFD866.toInt(), 0xFFF2B33D.toInt()),
                floatArrayOf(0f, 0.6f, 1f),
                Shader.TileMode.CLAMP,
            )
            moonGlowAt = mx
        }
        c.drawCircle(mx, my, r * 3.2f, glow)
        c.drawCircle(mx, my, r, moonFace)
        paint.color = 0x33A86E1A
        c.drawCircle(mx - r * 0.3f, my - r * 0.2f, r * 0.22f, paint)
        c.drawCircle(mx + r * 0.25f, my + r * 0.3f, r * 0.15f, paint)
        c.drawCircle(mx + r * 0.35f, my - r * 0.35f, r * 0.1f, paint)
    }

    private var moonGlowAt = -1f
    private val moonFace = Paint(Paint.ANTI_ALIAS_FLAG)
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** A soft glow made of a few see-through circles: cheap enough for every frame. */
    private fun softGlow(c: Canvas, x: Float, y: Float, r: Float, col: Int, strength: Float) {
        for (i in 3 downTo 1) {
            haloPaint.color = Color.argb((255 * strength * 0.22f).toInt().coerceIn(0, 255), Color.red(col), Color.green(col), Color.blue(col))
            c.drawCircle(x, y, r * i / 3f, haloPaint)
        }
    }

    private inline fun fill(n: Int, make: () -> P) {
        while (particles.size < n) particles.add(make())
    }
}
