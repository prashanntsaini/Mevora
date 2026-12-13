package com.myassistant.visual

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import com.myassistant.App
import com.myassistant.control.AssistantAccessibilityService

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
        } else if (glow != null) {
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
        try {
            wm.addView(g, glowParams(type))
            wm.addView(c, cp)
        } catch (e: Exception) {
            runCatching { wm.removeViewImmediate(g) }
            runCatching { wm.removeViewImmediate(c) }
            return
        }
        val ins = SystemInsets.read(context)
        c.setSideInsets(ins.left, ins.right)
        c.onConfigChanged = { relayout(context) }
        windowManager = wm
        glow = g
        card = c
        cardParams = cp
    }

    fun detach() {
        handler.removeCallbacks(detachLater)
        val wm = windowManager
        glow?.let { v -> runCatching { wm?.removeViewImmediate(v) } }
        card?.let { v -> runCatching { wm?.removeViewImmediate(v) } }
        glow = null
        card = null
        cardParams = null
        windowManager = null
    }

    private fun glowParams(type: Int): WindowManager.LayoutParams {
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            @Suppress("DEPRECATION") WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            type, flags, PixelFormat.TRANSLUCENT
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
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            type, flags, PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = SystemInsets.read(context).bottom + (132 * density).toInt()
            title = "AssistantCard"
        }
    }

    /** Rotation or a new screen size: read the bars and cutouts again and move the card. */
    private fun relayout(context: Context) {
        val c = card ?: return
        val p = cardParams ?: return
        val wm = windowManager ?: return
        val ins = SystemInsets.read(context)
        p.y = ins.bottom + (132 * context.resources.displayMetrics.density).toInt()
        c.setSideInsets(ins.left, ins.right)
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
