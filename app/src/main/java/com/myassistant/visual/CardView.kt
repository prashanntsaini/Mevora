package com.myassistant.visual

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.max
import kotlin.math.sin

/**
 * The glass bar at the bottom of the screen (like Gemini's): a small glowing orb, the assistant's name and what it
 * is doing, the words (what you say, or the reply as a subtitle), a STOP chip and the Yes / No pills.
 * Only the bar is touchable; the glow behind it never takes a touch, so the app underneath stays usable.
 */
class CardView(context: Context, private val visual: AssistantVisual) : FrameLayout(context) {

    /** Set by the overlay host: the screen size or rotation changed, so the window must be placed again. */
    var onConfigChanged: (() -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val blurOn = GlassBlur.supported(context)
    private val ease = PathInterpolator(0.16f, 1f, 0.3f, 1f)

    private val orb = OrbView(context, visual)
    private val header = TextView(context).apply {
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.02f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val body = TextView(context).apply {
        textSize = 19f
        maxLines = 4
        ellipsize = TextUtils.TruncateAt.END
        setPadding(0, dp(2), 0, 0)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val textColumn = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(header)
        addView(body)
    }
    private val stop = chip("Stop") { visual.requestStop() }
    private val topRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(orb, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) })
        addView(textColumn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(stop, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { marginStart = dp(10) })
    }
    private val yes = pill("Yes", Color.rgb(34, 197, 94)) { visual.answerYes() }
    private val no = pill("No", Color.rgb(244, 63, 94)) { visual.answerNo() }
    private val buttons = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(12), 0, 0)
        val lp = { LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(4); marginEnd = dp(4) } }
        addView(yes, lp())
        addView(no, lp())
        visibility = View.GONE
    }
    private val box = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        setPadding(dp(16), dp(12), dp(14), dp(14))
        addView(topRow)
        addView(buttons)
    }

    private var shown = false
    private var lastDark: Boolean? = null
    private val listener = AssistantVisual.Listener { update() }

    init {
        setPadding(dp(16), 0, dp(16), 0)
        clipChildren = false
        clipToPadding = false
        addView(box, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
    }

    private fun dp(value: Int): Int = (value * d).toInt()

    /** The frosted glass: a translucent tint, a soft light sheen on top and a thin bright rim. */
    private fun glass(dark: Boolean): Drawable {
        val radius = 34f * d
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

    /** Keeps the bar clear of display cutouts and side bars (landscape). */
    fun setSideInsets(left: Int, right: Int) {
        setPadding(max(left, dp(16)), 0, max(right, dp(16)), 0)
    }

    private fun stateLabel(): String = when (visual.state) {
        VisualState.LISTENING -> "Listening…"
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
            stop.background = GradientDrawable().apply {
                cornerRadius = 24f * d
                setColor(if (dark) Color.argb(0x40, 255, 255, 255) else Color.argb(0x1C, 20, 24, 50))
            }
        }
        val main = if (dark) Color.WHITE else Color.rgb(20, 22, 34)
        val soft = if (dark) Color.argb(0xB8, 255, 255, 255) else Color.argb(0xB0, 20, 22, 34)
        stop.setTextColor(main)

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

        buttons.visibility = if (q != null) View.VISIBLE else View.GONE

        val show = (state != VisualState.IDLE && state != VisualState.ERROR) || q != null || visual.stopChip
        stop.visibility = if (show) View.VISIBLE else View.GONE
        if (show && !shown) {
            shown = true
            box.animate().cancel()
            box.visibility = View.VISIBLE
            box.alpha = 0f
            box.translationY = 56f * d
            box.scaleX = 0.94f
            box.scaleY = 0.94f
            box.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setDuration(460).setInterpolator(ease).start()
        } else if (!show && shown) {
            shown = false
            box.animate().cancel()
            box.animate().alpha(0f).translationY(28f * d).scaleX(0.97f).scaleY(0.97f)
                .setDuration(300).setInterpolator(ease)
                .withEndAction { if (!shown) box.visibility = View.GONE }.start()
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
        box.animate().cancel()
        super.onDetachedFromWindow()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        lastDark = null
        update()
        onConfigChanged?.invoke()
    }
}

/** The small glowing orb on the left of the bar. It breathes while thinking and swells with your voice. */
private class OrbView(context: Context, private val visual: AssistantVisual) : View(context) {
    private val colors = intArrayOf(
        Color.rgb(54, 128, 255), Color.rgb(255, 64, 88), Color.rgb(255, 204, 20),
        Color.rgb(36, 224, 126), Color.rgb(176, 84, 255), Color.rgb(255, 82, 205), Color.rgb(54, 128, 255)
    )
    private val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spin = Matrix()
    private var sweep: SweepGradient? = null
    private var glow: RadialGradient? = null
    private var shine: RadialGradient? = null
    private var level = 0f

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val cx = w / 2f
        val cy = h / 2f
        val r = minOf(w, h) / 2f
        sweep = SweepGradient(cx, cy, colors, null)
        glow = RadialGradient(
            cx, cy, r,
            intArrayOf(Color.argb(150, 176, 84, 255), Color.argb(70, 54, 128, 255), Color.argb(0, 54, 128, 255)),
            floatArrayOf(0.45f, 0.75f, 1f), Shader.TileMode.CLAMP
        )
        shine = RadialGradient(
            cx - r * 0.18f, cy - r * 0.26f, r * 0.55f,
            intArrayOf(Color.argb(190, 255, 255, 255), Color.argb(0, 255, 255, 255)),
            null, Shader.TileMode.CLAMP
        )
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        val sw = sweep ?: return
        val gl = glow ?: return
        val sh = shine ?: return
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f
        val t = (SystemClock.uptimeMillis() % 200_000L) / 1000f
        val st = visual.state
        val target = when (st) {
            VisualState.LISTENING, VisualState.SPEAKING -> if (visual.fakeLevel) 0.35f + 0.2f * sin(t * 8f) else visual.level
            VisualState.THINKING, VisualState.CONFIRMING -> 0.2f + 0.15f * sin(t * 3.4f)
            else -> 0f
        }
        level += (target - level) * 0.25f
        val core = r * (0.50f + 0.10f * sin(t * 3f) + 0.22f * level)

        canvas.drawCircle(cx, cy, r, glowPaint.apply { shader = gl })
        spin.setRotate(t * (if (st == VisualState.THINKING) 300f else 110f), cx, cy)
        sw.setLocalMatrix(spin)
        canvas.drawCircle(cx, cy, core, sweepPaint.apply { shader = sw })
        canvas.drawCircle(cx, cy, core, shinePaint.apply { shader = sh })
        postInvalidateOnAnimation()
    }
}
