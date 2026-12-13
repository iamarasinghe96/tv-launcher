package com.indika.tvlauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import java.util.Calendar
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** A clean white analog clock with a soft drop shadow, ticking every second. */
class AnalogClockView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val dp = resources.displayMetrics.density
    private val shadow = 0x99000000.toInt()

    private val face = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x2EFFFFFF }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFFFFFFFF.toInt()
        strokeWidth = 2.5f * dp
        setShadowLayer(3 * dp, 1.5f * dp, 1.5f * dp, shadow)
    }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        strokeCap = Paint.Cap.ROUND
    }
    private val hand = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        strokeCap = Paint.Cap.ROUND
        setShadowLayer(3 * dp, 1.5f * dp, 1.5f * dp, shadow)
    }
    private val second = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFF8A65.toInt()
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 1.6f * dp
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            invalidate()
            postDelayed(this, 1000 - System.currentTimeMillis() % 1000)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post(tickRunnable)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tickRunnable)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) / 2f - 4 * dp

        canvas.drawCircle(cx, cy, r, face)
        canvas.drawCircle(cx, cy, r, ring)

        for (i in 0 until 12) {
            val a = Math.toRadians(i * 30.0)
            val major = i % 3 == 0
            tick.strokeWidth = (if (major) 2.6f else 1.4f) * dp
            val inner = r * (if (major) 0.76f else 0.84f)
            val outer = r * 0.92f
            canvas.drawLine(
                cx + (inner * sin(a)).toFloat(), cy - (inner * cos(a)).toFloat(),
                cx + (outer * sin(a)).toFloat(), cy - (outer * cos(a)).toFloat(), tick,
            )
        }

        val now = Calendar.getInstance()
        val s = now.get(Calendar.SECOND)
        val m = now.get(Calendar.MINUTE) + s / 60f
        val h = now.get(Calendar.HOUR) + m / 60f

        drawHand(canvas, cx, cy, h * 30f, r * 0.50f, 4.2f * dp, hand)
        drawHand(canvas, cx, cy, m * 6f, r * 0.74f, 3.0f * dp, hand)
        drawHand(canvas, cx, cy, s * 6f, r * 0.80f, 1.6f * dp, second)
        canvas.drawCircle(cx, cy, 3.2f * dp, second)
    }

    private fun drawHand(c: Canvas, cx: Float, cy: Float, deg: Float, len: Float, w: Float, p: Paint) {
        val a = Math.toRadians(deg.toDouble())
        p.strokeWidth = w
        c.drawLine(
            cx - (len * 0.12f * sin(a)).toFloat(), cy + (len * 0.12f * cos(a)).toFloat(),
            cx + (len * sin(a)).toFloat(), cy - (len * cos(a)).toFloat(), p,
        )
    }
}
