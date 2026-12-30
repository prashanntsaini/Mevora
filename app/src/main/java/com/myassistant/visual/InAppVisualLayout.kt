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
        val params = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END
        ).apply { bottomMargin = (140 * density).toInt(); rightMargin = (6 * density).toInt() }
        addView(card, params)
        card.onDrag = { dx, dy ->
            card.translationX += dx
            card.translationY += dy
        }
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val p = card.layoutParams as FrameLayout.LayoutParams
            p.bottomMargin = bars.bottom + (140 * density).toInt()
            p.rightMargin = bars.right + (6 * density).toInt()
            card.layoutParams = p
            insets
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ViewCompat.requestApplyInsets(this)
    }
}
