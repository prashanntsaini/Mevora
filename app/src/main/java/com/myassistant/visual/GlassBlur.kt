package com.myassistant.visual

import android.animation.ValueAnimator
import android.content.Context
import android.os.Build
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator

/**
 * Frosted-glass helper (Android 12+). Blurs whatever is behind one of our windows, like Siri does.
 * On older phones, or when the owner turned "window blurs" off, every call quietly does nothing and the
 * darker veil + translucent card still give a glass look.
 */
object GlassBlur {
    /** True when the phone can blur the screen behind a window right now. */
    fun supported(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 31) return false
        return runCatching {
            context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled == true
        }.getOrDefault(false)
    }

    /** Blur radius in pixels for a given density. Kept gentle so the screen underneath stays readable. */
    fun radiusPx(density: Float): Int = (14f * density).toInt()

    /** Prepares an activity window for blur-behind (call once, before it is shown). */
    @Suppress("DEPRECATION")
    fun prepare(window: Window) {
        if (Build.VERSION.SDK_INT < 31) return
        runCatching { window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND) }
    }

    /** Sets the blur of an activity window straight away. */
    fun set(window: Window, radius: Int) {
        if (Build.VERSION.SDK_INT < 31) return
        runCatching {
            val attrs = window.attributes
            if (attrs.blurBehindRadius != radius) {
                attrs.blurBehindRadius = radius
                window.attributes = attrs
            }
        }
    }

    /** Smoothly changes the blur of an activity window. Returns the animator so the caller can cancel it. */
    fun animate(window: Window, from: Int, to: Int, duration: Long = 320L): ValueAnimator? {
        if (Build.VERSION.SDK_INT < 31) return null
        return ValueAnimator.ofInt(from, to).apply {
            this.duration = duration
            interpolator = DecelerateInterpolator()
            addUpdateListener { set(window, it.animatedValue as Int) }
            start()
        }
    }
}
