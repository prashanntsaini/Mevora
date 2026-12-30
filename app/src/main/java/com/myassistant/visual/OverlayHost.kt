package com.myassistant.visual

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import com.myassistant.App
import com.myassistant.control.AssistantAccessibilityService
import com.myassistant.data.GlowStyle

/**
 * Shows the glow and the card over ANY app while our app is not in front.
 *
 * Host order: the accessibility overlay (TYPE_ACCESSIBILITY_OVERLAY, needs no extra permission), then
 * "Display over other apps" (TYPE_APPLICATION_OVERLAY). If neither is available nothing is added here,
 * and the owner sees the same visuals inside our own app instead.
 *
 * Two windows are used: the glow (never touchable, never focusable) and a small card window that is the
 * only part that takes touches, so the app underneath is never blocked.
 */
class OverlayHost(private val app: App) {
    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var glow: GlowView? = null
    private var card: CardView? = null
    private var cardParams: WindowManager.LayoutParams? = null
    private var glowLp: WindowManager.LayoutParams? = null
    private var blurNow = 0
    private var blurAnimator: ValueAnimator? = null
    private val detachLater = Runnable { detach() }

    /** Decides whether the overlay should be on screen right now. Main thread. */
    fun sync() {
        val visual = app.visual
        if (app.isInForeground) {
            // Our own app is in front: the in-app layout takes over.
            detach()
            return
        }
        handler.removeCallbacks(detachLater)
        if (visual.isActive()) {
            if (glow == null) attach()
            // Frosted glass behind everything, except while the assistant is working in another app and you need to see it.
            // No frosted glass over other apps: only the edge glow, so the screen stays sharp.
            updateBlur(0)
        } else if (glow != null) {
            updateBlur(0)
            // Let the fade-out finish before the windows go.
            handler.postDelayed(detachLater, 550)
        }
    }

    private fun attach() {
        val service = AssistantAccessibilityService.instance
        val context: Context
        val type: Int
        if (service != null) {
            context = service
            type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else if (android.provider.Settings.canDrawOverlays(app)) {
            context = app
            type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            return
        }
        val wm = context.getSystemService(WindowManager::class.java) ?: return
        val g = GlowView(context, app.visual)
        val c = CardView(context, app.visual)
        val cp = cardParams(context, type)
        val gp = glowParams(type)
        try {
            wm.addView(g, gp)
            wm.addView(c, cp)
        } catch (e: Exception) {
            runCatching { wm.removeViewImmediate(g) }
            runCatching { wm.removeViewImmediate(c) }
            return
        }
        c.onDrag = { dx, dy ->
            // Gravity is bottom/end, so both offsets grow in the opposite direction to the finger.
            cp.x = (cp.x - dx.toInt()).coerceAtLeast(0)
            cp.y = (cp.y - dy.toInt()).coerceAtLeast(0)
            runCatching { wm.updateViewLayout(c, cp) }
        }
        c.onConfigChanged = { relayout(context) }
        windowManager = wm
        glow = g
        card = c
        cardParams = cp
        glowLp = gp
        blurNow = 0
    }

    /** Animates the blur behind the full-screen glow window (Android 12+ only, and only if the phone allows blurs). */
    private fun updateBlur(target: Int) {
        if (!GlassBlur.supported(app)) return
        val wm = windowManager ?: return
        val view = glow ?: return
        val params = glowLp ?: return
        if (blurAnimator?.isRunning == true && blurAnimator?.animatedValue == target) return
        if (blurNow == target) return
        blurAnimator?.cancel()
        blurAnimator = ValueAnimator.ofInt(blurNow, target).apply {
            duration = 340
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val value = it.animatedValue as Int
                blurNow = value
                if (Build.VERSION.SDK_INT >= 31) {
                    params.blurBehindRadius = value
                    runCatching { wm.updateViewLayout(view, params) }
                }
            }
            start()
        }
    }

    private var moveAnimator: ValueAnimator? = null

    /** Floats the character to just above the thing being tapped, so it never covers it. */
    fun moveNear(screenY: Int) {
        handler.post {
            val wm = windowManager ?: return@post
            val view = card ?: return@post
            val p = cardParams ?: return@post
            val metrics = app.resources.displayMetrics
            val height = metrics.heightPixels
            val target = (height - screenY + (60 * metrics.density).toInt())
                .coerceIn((80 * metrics.density).toInt(), (height * 0.75f).toInt())
            // Small shifts look like shaking, so stay put.
            if (kotlin.math.abs(target - p.y) < 40 * metrics.density) return@post
            moveAnimator?.cancel()
            moveAnimator = ValueAnimator.ofInt(p.y, target).apply {
                duration = 340
                interpolator = android.view.animation.AccelerateDecelerateInterpolator()
                addUpdateListener {
                    if (card === view) {
                        p.y = it.animatedValue as Int
                        runCatching { wm.updateViewLayout(view, p) }
                    }
                }
                start()
            }
        }
    }

    fun detach() {
        moveAnimator?.cancel()
        blurAnimator?.cancel()
        blurAnimator = null
        handler.removeCallbacks(detachLater)
        val wm = windowManager
        glow?.let { v -> runCatching { wm?.removeViewImmediate(v) } }
        card?.let { v -> runCatching { wm?.removeViewImmediate(v) } }
        glow = null
        card = null
        cardParams = null
        glowLp = null
        blurNow = 0
        windowManager = null
    }

    private fun glowParams(type: Int): WindowManager.LayoutParams {
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            @Suppress("DEPRECATION") WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        @Suppress("DEPRECATION")
        val blurFlag = if (Build.VERSION.SDK_INT >= 31) WindowManager.LayoutParams.FLAG_BLUR_BEHIND else 0
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            type, flags or blurFlag, PixelFormat.TRANSLUCENT
        ).apply {
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            title = "AssistantGlow"
        }
    }

    private fun cardParams(context: Context, type: Int): WindowManager.LayoutParams {
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            @Suppress("DEPRECATION") WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        val density = context.resources.displayMetrics.density
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            type, flags, PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            x = SystemInsets.read(context).right + (6 * density).toInt()
            y = (context.resources.displayMetrics.heightPixels * 0.55f).toInt()
            title = "AssistantCard"
        }
    }

    /** Rotation or a new screen size: read the bars and cutouts again and move the card. */
    private fun relayout(context: Context) {
        val c = card ?: return
        val p = cardParams ?: return
        val wm = windowManager ?: return
        val ins = SystemInsets.read(context)
        p.x = ins.right + (6 * context.resources.displayMetrics.density).toInt()
        p.y = (context.resources.displayMetrics.heightPixels * 0.55f).toInt()
        runCatching { wm.updateViewLayout(c, p) }
    }
}

/** Navigation bar and display cutout sizes, so the card never sits under them. */
internal object SystemInsets {
    fun read(context: Context): Rect {
        val out = Rect()
        try {
            val wm = context.getSystemService(WindowManager::class.java)
            if (Build.VERSION.SDK_INT >= 30 && wm != null) {
                val i = wm.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                out.set(i.left, i.top, i.right, i.bottom)
            } else {
                val r = context.resources
                val id = r.getIdentifier("navigation_bar_height", "dimen", "android")
                if (id > 0) out.bottom = r.getDimensionPixelSize(id)
            }
        } catch (e: Exception) {
            // Keep zeros: the default margin still clears the orb.
        }
        return out
    }
}
