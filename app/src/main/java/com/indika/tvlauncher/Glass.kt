package com.indika.tvlauncher

import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator

/** Shared motion for the liquid glass buttons and tiles. */
object Glass {

    /** Clip [v] to rounded corners (radius in px, negative = fully round) and shape its shadow. */
    fun round(v: View, radius: Float) {
        v.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val r = if (radius < 0) minOf(view.width, view.height) / 2f else radius
                outline.setRoundRect(0, 0, view.width, view.height, r)
            }
        }
        v.clipToOutline = true
    }

    /** Selected: swell with a small springy bounce and float higher. Unselected: relax. */
    fun select(v: View, selected: Boolean, scale: Float, lift: Float) {
        val s = if (selected) scale else 1f
        v.animate().cancel()
        v.animate()
            .scaleX(s).scaleY(s)
            .translationZ(if (selected) lift else 0f)
            .setInterpolator(if (selected) OvershootInterpolator(3f) else DecelerateInterpolator())
            .setDuration(if (selected) 320 else 200)
            .start()
    }

    /** Pressed: swell a little more and light up, then settle back with a bounce. */
    fun press(v: View, restScale: Float) {
        v.animate().cancel()
        v.animate()
            .scaleX(restScale * 1.08f).scaleY(restScale * 1.08f)
            .setInterpolator(DecelerateInterpolator())
            .setDuration(90)
            .withEndAction {
                v.animate()
                    .scaleX(restScale).scaleY(restScale)
                    .setInterpolator(OvershootInterpolator(4f))
                    .setDuration(300)
                    .start()
            }
            .start()
    }
}
