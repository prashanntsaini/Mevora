package com.myassistant.visual

import android.content.Context
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * The same glow and card, inside our own app (used while the app is on screen, and as the fallback when
 * neither the accessibility overlay nor "Display over other apps" is available). Added on top of the
 * activity's content; it never takes a touch except on the card's buttons.
 */
class InAppVisualLayout(context: Context, visual: AssistantVisual) : FrameLayout(context) {
    private val glow = GlowView(context, visual)
    private val card = CardView(context, visual)
    private val density = resources.displayMetrics.density

    init {
        addView(glow, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // A safe default (above the orb and the navigation bar) until the real insets arrive.
        val params = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        ).apply { bottomMargin = (132 * density).toInt() + (24 * density).toInt() }
        addView(card, params)
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val p = card.layoutParams as FrameLayout.LayoutParams
            p.bottomMargin = bars.bottom + (132 * density).toInt()
            card.layoutParams = p
            card.setSideInsets(bars.left, bars.right)
            insets
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ViewCompat.requestApplyInsets(this)
    }
}
