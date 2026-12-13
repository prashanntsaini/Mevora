package com.myassistant.visual

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.max

/**
 * The rounded translucent card: the assistant's name and what it is doing, the words (what you say, or
 * the reply as a subtitle), and the Haan / Nahi / STOP pills. Only the card is touchable; the glow behind
 * it never takes a touch, so the app underneath stays usable.
 */
class CardView(context: Context, private val visual: AssistantVisual) : FrameLayout(context) {

    /** Set by the overlay host: the screen size or rotation changed, so the window must be placed again. */
    var onConfigChanged: (() -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val darkBg = rounded(Color.argb(0xE6, 0x1E, 0x1F, 0x2B))
    private val lightBg = rounded(Color.argb(0xF2, 0xFF, 0xFF, 0xFF))

    private val box = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        setPadding(dp(18), dp(14), dp(18), dp(14))
    }
    private val header = TextView(context).apply {
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val body = TextView(context).apply {
        textSize = 20f
        maxLines = 5
        ellipsize = TextUtils.TruncateAt.END
        setPadding(0, dp(6), 0, 0)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val buttons = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL or Gravity.END
        setPadding(0, dp(12), 0, 0)
    }
    private val yes = pill("Haan", Color.rgb(46, 160, 67)) { visual.answerYes() }
    private val no = pill("Nahi", Color.rgb(217, 48, 37)) { visual.answerNo() }
    private val stop = pill("STOP", Color.rgb(84, 90, 110)) { visual.requestStop() }

    private var shown = false
    private val listener = AssistantVisual.Listener { update() }

    init {
        setPadding(dp(16), 0, dp(16), 0)
        val pillParams = { weight: Float ->
            LinearLayout.LayoutParams(if (weight > 0f) 0 else LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, weight).apply { marginStart = dp(4); marginEnd = dp(4) }
        }
        buttons.addView(yes, pillParams(1f))
        buttons.addView(no, pillParams(1f))
        buttons.addView(stop, pillParams(0f))
        box.addView(header)
        box.addView(body)
        box.addView(buttons)
        addView(box, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
    }

    private fun dp(value: Int): Int = (value * d).toInt()

    private fun rounded(color: Int) = GradientDrawable().apply {
        cornerRadius = 28f * resources.displayMetrics.density
        setColor(color)
    }

    private fun pill(label: String, color: Int, onTap: () -> Unit): TextView = TextView(context).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 17f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(dp(22), dp(12), dp(22), dp(12))
        background = GradientDrawable().apply {
            cornerRadius = 28f * resources.displayMetrics.density
            setColor(color)
        }
        isClickable = true
        contentDescription = label
        setOnClickListener { onTap() }
    }

    /** Keeps the card clear of display cutouts and side bars (landscape). */
    fun setSideInsets(left: Int, right: Int) {
        setPadding(max(left, dp(16)), 0, max(right, dp(16)), 0)
    }

    private fun stateLabel(): String = when (visual.state) {
        VisualState.LISTENING -> "Sun raha hoon…"
        VisualState.THINKING -> "Soch raha hoon…"
        VisualState.SPEAKING -> "Bol raha hoon…"
        VisualState.CONFIRMING -> "Haan ya nahi?"
        VisualState.ERROR -> "Ruk gaya"
        VisualState.IDLE -> ""
    }

    private fun update() {
        val dark = VisualColors.isDark(context, visual.theme)
        box.background = if (dark) darkBg else lightBg
        val main = if (dark) Color.WHITE else Color.rgb(24, 26, 36)
        val soft = if (dark) Color.argb(0xB3, 255, 255, 255) else Color.argb(0xB3, 24, 26, 36)

        val q = visual.question
        val state = visual.state
        val line = visual.statusLine.ifEmpty { stateLabel() }
        header.text = visual.name + "  •  " + line
        header.setTextColor(soft)

        val words = when {
            q != null -> q
            !visual.showWords -> ""
            state == VisualState.LISTENING && visual.text.isEmpty() -> "Boliye…"
            else -> visual.text
        }
        body.text = words
        body.visibility = if (words.isEmpty()) View.GONE else View.VISIBLE
        body.setTextColor(if (q == null && state == VisualState.LISTENING && visual.text.isEmpty()) soft else main)
        body.setTypeface(null, if (q != null) Typeface.BOLD else Typeface.NORMAL)

        yes.visibility = if (q != null) View.VISIBLE else View.GONE
        no.visibility = if (q != null) View.VISIBLE else View.GONE

        val show = (state != VisualState.IDLE && state != VisualState.ERROR) || q != null || visual.stopChip
        stop.visibility = if (show) View.VISIBLE else View.GONE
        if (show && !shown) {
            shown = true
            box.animate().cancel()
            box.visibility = View.VISIBLE
            box.alpha = 0f
            box.animate().alpha(1f).setDuration(160).start()
        } else if (!show && shown) {
            shown = false
            box.animate().cancel()
            box.animate().alpha(0f).setDuration(380).withEndAction { if (!shown) box.visibility = View.GONE }.start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        visual.addListener(listener)
        update()
    }

    override fun onDetachedFromWindow() {
        visual.removeListener(listener)
        box.animate().cancel()
        super.onDetachedFromWindow()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        update()
        onConfigChanged?.invoke()
    }
}
