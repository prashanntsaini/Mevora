package com.myassistant.visual

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.SpannableString
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.myassistant.MainActivity
import kotlin.math.max

/**
 * A small floating character with a speech bubble: what it is doing, the words, STOP, Yes / No, and the
 * result card. The character can be dragged out of the way.
 */
class CardView(context: Context, private val visual: AssistantVisual) : FrameLayout(context) {

    /** Set by the overlay host: the screen size or rotation changed, so the window must be placed again. */
    var onConfigChanged: (() -> Unit)? = null

    /** The character was dragged by this many pixels. */
    var onDrag: ((Float, Float) -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val blurOn = GlassBlur.supported(context)
    private val ease = PathInterpolator(0.16f, 1f, 0.3f, 1f)

    private val mascot = MascotView(context, visual)
    /** The small bubble over the character: what it is doing, or "Listening". */
    private val bubble = TextView(context).apply {
        textSize = 13f
        maxLines = 3
        maxWidth = (200 * resources.displayMetrics.density).toInt()
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(12), dp(8), dp(12), dp(8))
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val hint = TextView(context).apply {
        textSize = 12f
        gravity = Gravity.CENTER
        setPadding(0, dp(8), 0, 0)
    }
    private var stopRevealed = false
    private val body = TextView(context).apply {
        textSize = 14f
        maxLines = 5
        maxWidth = (220 * resources.displayMetrics.density).toInt()
        ellipsize = TextUtils.TruncateAt.END
        setPadding(0, dp(2), 0, 0)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val stop = chip("Stop") { visual.requestStop() }
    private val openChat = chip("Open chat") {
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        visual.dismissResult()
    }
    private val close = chip("✕") { visual.dismissResult() }.apply { contentDescription = "Close" }
    private val actions = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(8), 0, 0)
        addView(openChat, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(close)
    }
    private val yes = pill("Yes", Color.rgb(34, 197, 94)) { visual.answerYes() }
    private val no = pill("No", Color.rgb(244, 63, 94)) { visual.answerNo() }
    private val buttons = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(10), 0, 0)
        val lp = { LinearLayout.LayoutParams(dp(96), LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(4); marginEnd = dp(4) } }
        addView(yes, lp())
        addView(no, lp())
        visibility = View.GONE
    }
    private val box = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(10), dp(14), dp(10))
        addView(body)
        addView(buttons)
        addView(actions)
        addView(hint)
    }

    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.END
        visibility = View.GONE
        val wrap = LinearLayout.LayoutParams.WRAP_CONTENT
        addView(bubble, LinearLayout.LayoutParams(wrap, wrap))
        addView(stop, LinearLayout.LayoutParams(wrap, wrap))
        addView(mascot, LinearLayout.LayoutParams(dp(76), dp(76)))
        addView(box, LinearLayout.LayoutParams(dp(240), wrap))
    }

    private var shown = false
    private var lastDark: Boolean? = null
    private val listener = AssistantVisual.Listener { update() }

    init {
        clipChildren = false
        clipToPadding = false
        addView(column, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        makeDraggable()
    }

    private fun dp(value: Int): Int = (value * d).toInt()

    /** The frosted glass: a translucent tint, a soft light sheen on top and a thin bright rim. */
    private fun glass(dark: Boolean): Drawable {
        val radius = 18f * d
        val top = if (dark) Color.argb(if (blurOn) 0x74 else 0xE0, 0x32, 0x36, 0x4E)
        else Color.argb(if (blurOn) 0xA6 else 0xF0, 0xFF, 0xFF, 0xFF)
        val bottom = if (dark) Color.argb(if (blurOn) 0x5C else 0xEA, 0x14, 0x16, 0x26)
        else Color.argb(if (blurOn) 0x88 else 0xF4, 0xEE, 0xF1, 0xFF)
        val base = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bottom)).apply {
            cornerRadius = radius
            setStroke(
                max(1, (1.2f * d).toInt()),
                if (dark) Color.argb(0x70, 255, 255, 255) else Color.argb(0x40, 40, 50, 90)
            )
        }
        val sheen = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.argb(if (dark) 0x34 else 0x80, 255, 255, 255), Color.argb(0, 255, 255, 255))
        ).apply { cornerRadius = radius }
        return LayerDrawable(arrayOf(base, sheen))
    }

    private fun pill(label: String, color: Int, onTap: () -> Unit): TextView = TextView(context).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(dp(20), dp(11), dp(20), dp(11))
        background = GradientDrawable().apply {
            cornerRadius = 28f * d
            setColor(color)
            setStroke(max(1, d.toInt()), Color.argb(0x66, 255, 255, 255))
        }
        isClickable = true
        contentDescription = label
        setOnClickListener { onTap() }
    }

    private fun chip(label: String, onTap: () -> Unit): TextView = TextView(context).apply {
        text = label
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(9), dp(16), dp(9))
        isClickable = true
        contentDescription = label
        setOnClickListener { onTap() }
    }

    private fun makeDraggable() {
        var lastX = 0f
        var lastY = 0f
        var moved = 0f
        mascot.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lastX = e.rawX; lastY = e.rawY; moved = 0f }
                MotionEvent.ACTION_UP -> if (moved < 10 * d) {
                    stopRevealed = !stopRevealed
                    update()
                }
                MotionEvent.ACTION_MOVE -> {
                    moved += kotlin.math.abs(e.rawX - lastX) + kotlin.math.abs(e.rawY - lastY)
                    onDrag?.invoke(e.rawX - lastX, e.rawY - lastY)
                    lastX = e.rawX
                    lastY = e.rawY
                }
            }
            true
        }
    }

    private fun stateLabel(): String = when (visual.state) {
        VisualState.LISTENING -> "Listening"
        VisualState.THINKING -> "Thinking…"
        VisualState.SPEAKING -> "Speaking…"
        VisualState.CONFIRMING -> "Yes or no?"
        VisualState.ERROR -> "Stopped"
        VisualState.IDLE -> ""
    }

    private fun update() {
        val dark = VisualColors.isDark(context, visual.theme)
        if (lastDark != dark) {
            lastDark = dark
            box.background = glass(dark)
            bubble.background = glass(dark)
            stop.background = glass(dark)
            openChat.background = GradientDrawable().apply {
                cornerRadius = 24f * d
                setColor(if (dark) Color.argb(0x66, 244, 63, 94) else Color.rgb(252, 226, 229))
            }
        }
        val main = if (dark) Color.WHITE else Color.rgb(20, 22, 34)
        val soft = if (dark) Color.argb(0xB8, 255, 255, 255) else Color.argb(0xB0, 20, 22, 34)
        for (c in listOf(stop, close, bubble, body)) c.setTextColor(main)
        openChat.setTextColor(if (dark) Color.WHITE else Color.rgb(163, 30, 50))
        hint.setTextColor(soft)

        val q = visual.question
        val state = visual.state
        val done = if (state == VisualState.IDLE) visual.result else null
        val listening = state == VisualState.LISTENING
        val followUp = listening && visual.statusLine.startsWith("Say the next")
        val working = (state != VisualState.IDLE && state != VisualState.ERROR) || q != null || visual.stopChip
        val show = working || done != null
        if (!working) stopRevealed = false

        val line = when {
            done != null || q != null -> ""
            listening -> "ıllı  " +
                if (!followUp && visual.showWords && visual.text.isNotEmpty()) visual.text else "Listening"
            else -> visual.statusLine.ifEmpty { stateLabel() }
        }
        if (bubble.text.toString() != line) {
            bubble.text = SpannableString(line).apply {
                if (listening) setSpan(ForegroundColorSpan(Color.rgb(225, 40, 70)), 0, 4, 0)
            }
            if (!listening) {
                bubble.alpha = 0.2f
                bubble.animate().alpha(1f).setDuration(180).start()
            }
        }
        bubble.visibility = if (line.isEmpty()) View.GONE else View.VISIBLE

        val words = when {
            q != null -> q
            done != null -> "✓  $done"
            state == VisualState.ERROR -> visual.text
            !visual.showWords -> ""
            followUp || state == VisualState.SPEAKING -> visual.text
            else -> ""
        }
        body.text = words
        body.visibility = if (words.isEmpty()) View.GONE else View.VISIBLE
        body.setTypeface(null, if (q != null) Typeface.BOLD else Typeface.NORMAL)

        buttons.visibility = if (q != null) View.VISIBLE else View.GONE
        actions.visibility = if (done != null) View.VISIBLE else View.GONE
        hint.text = "🎤  ${visual.statusLine}"
        hint.visibility = if (followUp) View.VISIBLE else View.GONE
        box.visibility = if (words.isEmpty() && q == null && !followUp) View.GONE else View.VISIBLE
        stop.visibility = if (working && (stopRevealed || q != null)) View.VISIBLE else View.GONE
        if (show && !shown) {
            shown = true
            column.animate().cancel()
            column.visibility = View.VISIBLE
            column.alpha = 0f
            column.translationY = 56f * d
            column.scaleX = 0.94f
            column.scaleY = 0.94f
            column.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setDuration(460).setInterpolator(ease).start()
        } else if (!show && shown) {
            shown = false
            column.animate().cancel()
            column.animate().alpha(0f).translationY(28f * d).scaleX(0.97f).scaleY(0.97f)
                .setDuration(300).setInterpolator(ease)
                .withEndAction { if (!shown) column.visibility = View.GONE }.start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        visual.addListener(listener)
        lastDark = null
        update()
    }

    override fun onDetachedFromWindow() {
        visual.removeListener(listener)
        column.animate().cancel()
        super.onDetachedFromWindow()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        lastDark = null
        update()
        onConfigChanged?.invoke()
    }
}
