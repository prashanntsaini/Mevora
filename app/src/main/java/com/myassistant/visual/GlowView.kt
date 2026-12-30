package com.myassistant.visual

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.Build
import android.os.PowerManager
import android.view.Choreographer
import android.view.View
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.myassistant.data.GlowStyle
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/**
 * Draws the colourful glow: a rainbow that rises from the bottom while listening, a spinning orb while
 * thinking, a flowing waveform while speaking, or a Siri-style glow around the screen edge.
 *
 * Everything the draw loop needs (paints, paths, gradients, matrices) is created once, so a frame allocates
 * nothing. The loop runs only while something is visible, and stops while the screen is off.
 * Android 13+ uses a small AGSL shader for the glow; older phones (and any phone where the shader fails)
 * use plain layered gradients.
 */
class GlowView(context: Context, private val visual: AssistantVisual) : View(context) {

    private val density = resources.displayMetrics.density
    private val choreographer = Choreographer.getInstance()

    // Vivid, fully saturated colours: they stay bright on top of both light and dark screens.
    private val blue = Color.rgb(54, 128, 255)
    private val red = Color.rgb(255, 64, 88)
    private val yellow = Color.rgb(255, 204, 20)
    private val green = Color.rgb(36, 224, 126)
    private val violet = Color.rgb(176, 84, 255)
    private val pink = Color.rgb(255, 82, 205)

    private val blobColors = intArrayOf(blue, red, yellow, green, violet, pink)
    private val rainbow = intArrayOf(blue, red, yellow, green, violet, pink, blue)
    private val piF = Math.PI.toFloat()

    // Smoothed animation values.
    private var time = 0f
    private var level = 0f
    private var mixVisible = 0f
    private var mixListen = 0f
    private var mixThink = 0f
    private var mixSpeak = 0f
    private var mixError = 0f
    private var lastNanos = 0L
    private var lastErrorCount = 0
    private var running = false
    private var screenOff = false

    // Reused drawing tools.
    private val blobPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flashPaint = Paint()
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val scrimPaint = Paint()
    private var scrimShader: LinearGradient? = null
    private val bloomWide: BlurMaskFilter? =
        if (Build.VERSION.SDK_INT >= 28) BlurMaskFilter(22f * density, BlurMaskFilter.Blur.NORMAL) else null
    private val bloomTight: BlurMaskFilter? =
        if (Build.VERSION.SDK_INT >= 28) BlurMaskFilter(8f * density, BlurMaskFilter.Blur.NORMAL) else null
    private val path = Path()
    private val rect = RectF()
    private val localMatrix = Matrix()

    // Unit-size gradients (centre 0,0 and radius 1): scaled and moved with the canvas, so they never change.
    private val blobShaders = Array(6) { i ->
        RadialGradient(
            0f, 0f, 1f,
            intArrayOf(withAlpha(blobColors[i], 255), withAlpha(blobColors[i], 205), withAlpha(blobColors[i], 0)),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    private val orbGlowShader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(withAlpha(violet, 235), withAlpha(blue, 120), withAlpha(blue, 0)),
        floatArrayOf(0f, 0.5f, 1f),
        Shader.TileMode.CLAMP
    )

    // Gradients that depend on the size of the view.
    private var waveShader: LinearGradient? = null
    private var edgeSweep: SweepGradient? = null
    private var orbSweep: SweepGradient? = null
    private var flashShader: LinearGradient? = null
    private var orbX = 0f
    private var orbY = 0f

    private var agsl: AgslGlow? = null
    private var agslFailed = false

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            onFrame(frameTimeNanos)
        }
    }

    private val listener = AssistantVisual.Listener { kick() }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                screenOff = true
            } else if (intent.action == Intent.ACTION_SCREEN_ON) {
                screenOff = false
                kick()
            }
        }
    }
    private var receiverRegistered = false

    init {
        if (Build.VERSION.SDK_INT >= 33) {
            agsl = try {
                AgslGlow()
            } catch (e: Throwable) {
                null
            }
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        screenOff = !(context.getSystemService(PowerManager::class.java)?.isInteractive ?: true)
        visual.addListener(listener)
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
            receiverRegistered = runCatching {
                ContextCompat.registerReceiver(context, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            }.isSuccess
        }
        kick()
    }

    override fun onDetachedFromWindow() {
        running = false
        choreographer.removeFrameCallback(frameCallback)
        visual.removeListener(listener)
        if (receiverRegistered) {
            runCatching { context.unregisterReceiver(screenReceiver) }
            receiverRegistered = false
        }
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val fw = w.toFloat()
        val fh = h.toFloat()
        waveShader = LinearGradient(0f, 0f, fw, 0f, rainbow, null, Shader.TileMode.MIRROR)
        edgeSweep = SweepGradient(fw / 2f, fh / 2f, rainbow, null)
        orbX = fw / 2f
        orbY = fh - 210f * density
        orbSweep = SweepGradient(orbX, orbY, rainbow, null)
        scrimShader = LinearGradient(
            0f, fh * 0.40f, 0f, fh,
            Color.argb(0, 0, 0, 0), Color.argb(170, 4, 6, 16), Shader.TileMode.CLAMP
        )
        flashShader = LinearGradient(
            0f, fh * 0.62f, 0f, fh,
            Color.argb(0, 255, 87, 34), Color.argb(235, 255, 61, 0), Shader.TileMode.CLAMP
        )
    }

    /** Starts the frame loop if it is not running. Called whenever the model changes. */
    private fun kick() {
        if (running || !isAttachedToWindow || screenOff) return
        running = true
        lastNanos = 0L
        choreographer.postFrameCallback(frameCallback)
    }

    private fun onFrame(nanos: Long) {
        if (!running) return
        val dt = if (lastNanos == 0L) 0.016f else ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
        lastNanos = nanos
        update(dt)
        invalidate()
        val idle = visual.state == VisualState.IDLE && mixVisible < 0.005f && mixError < 0.005f
        if (screenOff || idle) {
            running = false
            return
        }
        choreographer.postFrameCallback(frameCallback)
    }

    private fun update(dt: Float) {
        val st = visual.state
        time += dt * (if (visual.animations) 1f else 0.12f)

        if (visual.errorCount != lastErrorCount) {
            lastErrorCount = visual.errorCount
            mixError = 1f
        }
        mixError -= mixError * (1f - exp(-dt * 3.2f))

        val fast = 1f - exp(-dt * 10f)
        val active = st != VisualState.IDLE || mixError > 0.05f
        mixVisible += ((if (active) 1f else 0f) - mixVisible) * (if (active) fast else 1f - exp(-dt * 7f))
        mixListen += ((if (st == VisualState.LISTENING) 1f else 0f) - mixListen) * fast
        mixThink += ((when (st) {
            VisualState.THINKING -> 1f
            VisualState.CONFIRMING -> 0.7f
            else -> 0f
        }) - mixThink) * fast
        mixSpeak += ((if (st == VisualState.SPEAKING) 1f else 0f) - mixSpeak) * fast

        val target = when (st) {
            VisualState.LISTENING -> visual.level
            VisualState.SPEAKING -> if (visual.fakeLevel) fakeLevel() else visual.level
            VisualState.CONFIRMING -> 0.12f
            VisualState.THINKING -> 0.1f
            else -> 0f
        }
        val k = if (target > level) 1f - exp(-dt * 22f) else 1f - exp(-dt * 7f)
        level += (target - level) * k
    }

    private fun fakeLevel(): Float =
        (0.28f + 0.16f * sin(time * 7.3f) + 0.10f * sin(time * 12.1f + 1f)).coerceIn(0f, 1f)

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val vis = mixVisible
        // 0.3..1.0 in Settings becomes about 0.76..1.25, so even the default looks much stronger than before.
        val gain = 0.55f + 0.7f * visual.intensity
        if (vis > 0.01f) {
            drawScrim(canvas, w, h, vis)
            when (visual.style) {
                GlowStyle.BOTTOM_GLOW -> {
                    drawBottom(canvas, w, h, mixListen * vis * gain)
                    drawOrb(canvas, mixThink * vis, gain, 0f)
                    drawWave(canvas, w, h, mixSpeak * vis * gain)
                }
                GlowStyle.EDGE_GLOW -> {
                    val m = max(mixListen, max(mixThink, mixSpeak)) * vis
                    drawEdge(canvas, w, h, m * gain, mixThink)
                }
                GlowStyle.ORB -> {
                    val m = (mixListen + mixThink + mixSpeak).coerceAtMost(1f) * vis
                    drawOrb(canvas, m, gain, level)
                }
            }
        }
        if (mixError > 0.01f) drawFlash(canvas, w, h, mixError)
    }

    /** A soft dark veil under the glow, so the colours pop and the screen feels like frosted glass. */
    private fun drawScrim(canvas: Canvas, w: Float, h: Float, vis: Float) {
        // The border style leaves the screen clear.
        if (visual.style == GlowStyle.EDGE_GLOW) return
        val a = (vis * (0.55f + 0.45f * visual.intensity)).coerceIn(0f, 1f)
        if (visual.style == GlowStyle.BOTTOM_GLOW) {
            val shader = scrimShader ?: return
            scrimPaint.shader = shader
            scrimPaint.alpha = (a * 255f).toInt().coerceIn(0, 255)
            canvas.drawRect(0f, h * 0.40f, w, h, scrimPaint)
        } else {
            scrimPaint.shader = null
            scrimPaint.color = Color.argb((a * 64f).toInt().coerceIn(0, 255), 4, 6, 16)
            canvas.drawRect(0f, 0f, w, h, scrimPaint)
        }
    }

    // ---- listening: rainbow rising from the bottom ----

    private fun drawBottom(canvas: Canvas, w: Float, h: Float, alpha: Float) {
        if (alpha < 0.01f) return
        val shader = agsl
        if (shader != null && !agslFailed) {
            try {
                shader.draw(canvas, w, h, h * 0.46f, time, level, alpha, false, density, visual.intensity)
                return
            } catch (e: Throwable) {
                agslFailed = true
            }
        }
        val rise = h * 0.09f + level * h * 0.22f
        for (i in 0 until 6) {
            val phase = i * 1.05f
            val cx = w * (0.08f + 0.168f * i) + sin(time * (0.7f + 0.13f * i) + phase) * w * 0.10f
            val rx = w * (0.26f + 0.05f * sin(time * 0.9f + phase))
            val ry = rise * (0.85f + 0.15f * sin(time * 1.4f + phase))
            blobPaint.shader = blobShaders[i]
            blobPaint.alpha = (255f * alpha).toInt().coerceIn(0, 255)
            canvas.save()
            canvas.translate(cx, h)
            canvas.scale(rx, ry)
            canvas.drawCircle(0f, 0f, 1f, blobPaint)
            canvas.restore()
        }
    }

    // ---- speaking: a smooth multi-colour waveform ----

    private fun drawWave(canvas: Canvas, w: Float, h: Float, alpha: Float) {
        val shader = waveShader ?: return
        if (alpha < 0.01f) return
        val base = h - 150f * density
        val amp = (10f + 54f * level) * density
        val n = 56
        path.reset()
        var prevX = 0f
        var prevY = 0f
        for (i in 0..n) {
            val f = i / n.toFloat()
            val x = w * f
            val envelope = sin(piF * f)
            val y = base + envelope * amp * (0.62f * sin(f * 9f + time * 5.2f) + 0.38f * sin(f * 17f - time * 3.4f))
            if (i == 0) path.moveTo(x, y) else path.quadTo(prevX, prevY, (prevX + x) / 2f, (prevY + y) / 2f)
            prevX = x
            prevY = y
        }
        path.lineTo(prevX, prevY)
        localMatrix.setTranslate(-w * ((time * 0.12f) % 1f), 0f)
        shader.setLocalMatrix(localMatrix)
        wavePaint.shader = shader
        wavePaint.strokeWidth = 16f * density
        wavePaint.alpha = (alpha * 90f).toInt().coerceIn(0, 255)
        canvas.drawPath(path, wavePaint)
        wavePaint.strokeWidth = 8f * density
        wavePaint.alpha = (alpha * 170f).toInt().coerceIn(0, 255)
        canvas.drawPath(path, wavePaint)
        wavePaint.strokeWidth = 3f * density
        wavePaint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
        canvas.drawPath(path, wavePaint)
    }

    // ---- thinking: a gently pulsing, rotating multi-colour ring ----

    private fun drawOrb(canvas: Canvas, alpha: Float, gain: Float, extra: Float) {
        val sweep = orbSweep ?: return
        if (alpha < 0.01f) return
        val pulse = 1f + 0.07f * sin(time * 3.2f) + 0.35f * extra
        val r = 26f * density * pulse * (0.75f + 0.25f * gain)
        blobPaint.shader = orbGlowShader
        blobPaint.alpha = (alpha * 215f).toInt().coerceIn(0, 255)
        canvas.save()
        canvas.translate(orbX, orbY)
        canvas.scale(r * 2.6f, r * 2.6f)
        canvas.drawCircle(0f, 0f, 1f, blobPaint)
        canvas.restore()

        localMatrix.setRotate(time * 140f, orbX, orbY)
        sweep.setLocalMatrix(localMatrix)
        orbPaint.shader = sweep
        orbPaint.strokeWidth = r * 0.28f
        orbPaint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
        canvas.drawCircle(orbX, orbY, r, orbPaint)

        // Sparkles circling the ring.
        for (i in 0 until 3) {
            val angle = time * 2.2f + i * 2.094f
            val sx = orbX + cos(angle) * r * 1.55f
            val sy = orbY + sin(angle) * r * 1.55f
            fillPaint.color = blobColors[(i * 2) % 6]
            fillPaint.alpha = (alpha * 230f * (0.6f + 0.4f * sin(time * 5f + i))).toInt().coerceIn(0, 255)
            canvas.drawCircle(sx, sy, 3.2f * density * (0.8f + 0.4f * sin(time * 4f + i * 2f)), fillPaint)
        }
    }

    // ---- Siri-style: a bright flowing gradient tracing the whole screen edge ----

    private fun drawEdge(canvas: Canvas, w: Float, h: Float, alpha: Float, think: Float) {
        if (alpha < 0.01f) return
        val pulse = 1f + 0.35f * think * sin(time * 4.5f)
        val shader = agsl
        if (shader != null && !agslFailed) {
            try {
                val driven = (level + 0.15f * think * (0.5f + 0.5f * sin(time * 4.5f))).coerceIn(0f, 1f)
                shader.draw(canvas, w, h, 0f, time * (1f + 1.5f * think), driven, alpha, true, density, visual.intensity)
                return
            } catch (e: Throwable) {
                agslFailed = true
            }
        }
        val sweep = edgeSweep ?: return
        val base = (3.5f + 4f * level) * density * pulse * (0.7f + 0.3f * visual.intensity)
        val corner = 44f * density
        localMatrix.setRotate(time * (40f + 110f * think), w / 2f, h / 2f)
        sweep.setLocalMatrix(localMatrix)
        edgePaint.shader = sweep
        // Soft bloom first (blurred, wide), then tighter and brighter layers, then a thin bright core.
        edgePaint.maskFilter = bloomWide
        edgePass(canvas, w, h, base * 4.2f, corner, (alpha * 0.55f).coerceAtMost(1f))
        edgePaint.maskFilter = bloomTight
        edgePass(canvas, w, h, base * 2.2f, corner, (alpha * 0.80f).coerceAtMost(1f))
        edgePaint.maskFilter = null
        edgePass(canvas, w, h, base * 1.2f, corner, alpha)
        edgePass(canvas, w, h, base * 0.45f, corner, (alpha * 1.0f).coerceAtMost(1f))
    }

    private fun edgePass(canvas: Canvas, w: Float, h: Float, strokeWidth: Float, corner: Float, alpha: Float) {
        val half = strokeWidth / 2f
        rect.set(half, half, w - half, h - half)
        edgePaint.strokeWidth = strokeWidth
        edgePaint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(rect, corner, corner, edgePaint)
    }

    // ---- error or STOP: a short red-orange flash that fades out ----

    private fun drawFlash(canvas: Canvas, w: Float, h: Float, alpha: Float) {
        val shader = flashShader ?: return
        flashPaint.shader = shader
        flashPaint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
        canvas.drawRect(0f, h * 0.62f, w, h, flashPaint)
    }
}

/** The glow as an AGSL shader, for Android 13+. Any failure makes GlowView fall back to the gradient drawing. */
@RequiresApi(33)
internal class AgslGlow {
    private val agsl = RuntimeShader(SOURCE)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        paint.shader = agsl
    }

    fun draw(
        canvas: Canvas, w: Float, h: Float, top: Float, time: Float,
        level: Float, alpha: Float, edge: Boolean, density: Float, intensity: Float
    ) {
        agsl.setFloatUniform("uSize", w, h)
        agsl.setFloatUniform("uTime", time)
        agsl.setFloatUniform("uLevel", level.coerceIn(0f, 1f))
        agsl.setFloatUniform("uAlpha", alpha.coerceIn(0f, 1f))
        agsl.setFloatUniform("uEdge", if (edge) 1f else 0f)
        agsl.setFloatUniform("uDensity", density)
        agsl.setFloatUniform("uGain", 0.55f + 0.7f * intensity.coerceIn(0.3f, 1f))
        canvas.drawRect(0f, top, w, h, paint)
    }

    companion object {
        private const val SOURCE = """
uniform float2 uSize;
uniform float uTime;
uniform float uLevel;
uniform float uAlpha;
uniform float uEdge;
uniform float uDensity;
uniform float uGain;

float3 pal(float x) {
    x = fract(x) * 6.0;
    float3 c0 = float3(0.21, 0.50, 1.00);
    float3 c1 = float3(1.00, 0.25, 0.35);
    float3 c2 = float3(1.00, 0.80, 0.08);
    float3 c3 = float3(0.14, 0.88, 0.49);
    float3 c4 = float3(0.69, 0.33, 1.00);
    float3 c5 = float3(1.00, 0.32, 0.80);
    float3 r = mix(c0, c1, smoothstep(0.0, 1.0, x));
    r = mix(r, c2, smoothstep(1.0, 2.0, x));
    r = mix(r, c3, smoothstep(2.0, 3.0, x));
    r = mix(r, c4, smoothstep(3.0, 4.0, x));
    r = mix(r, c5, smoothstep(4.0, 5.0, x));
    r = mix(r, c0, smoothstep(5.0, 6.0, x));
    return r;
}

half4 main(float2 p) {
    float2 uv = p / uSize;
    float a = 0.0;
    float core = 0.0;
    float hue = 0.0;
    if (uEdge > 0.5) {
        // Distance to the edge of a rounded screen, so the glow follows the corners.
        float r = 46.0 * uDensity;
        float2 q = abs(p - 0.5 * uSize) - (0.5 * uSize - float2(r));
        float sd = length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
        float d = max(-sd, 0.0);
        float ang = atan(p.y - 0.5 * uSize.y, p.x - 0.5 * uSize.x);
        float wob = 1.0 + 0.22 * sin(ang * 3.0 + uTime * 2.0) + 0.12 * sin(ang * 5.0 - uTime * 1.4);
        float width = (11.0 + 14.0 * uLevel) * uDensity * uGain * wob;
        float bloom = exp(-d / (width * 0.55));
        float body = exp(-d / (width * 0.22));
        core = exp(-d / (width * 0.07));
        a = clamp(bloom * 0.70 + body * 0.80 + core * 0.60, 0.0, 1.0);
        hue = ang / 6.2831853 + uTime * 0.09 + d / (uSize.x * 2.0);
    } else {
        float fromBottom = 1.0 - uv.y;
        float rise = (0.10 + 0.26 * uLevel) * uGain;
        float warp = sin(uv.x * 6.0 + uTime * 1.3) * 0.032 + sin(uv.x * 11.0 - uTime * 0.9) * 0.020;
        float d = max(fromBottom - warp * (0.5 + uLevel), 0.0);
        float t = clamp(d / rise, 0.0, 1.0);
        float fall = 1.0 - smoothstep(0.0, 1.0, t);
        a = clamp(fall * fall * 1.25 + fall * 0.25, 0.0, 1.0);
        core = exp(-d / (0.012 + 0.02 * uLevel)) * 0.8;
        hue = uv.x * 0.85 + uTime * 0.07 + sin(uv.y * 4.0 + uTime * 0.6) * 0.06;
    }
    float3 col = pal(hue);
    // Hot, near-white centre of the light, like a real glow.
    col = mix(col, float3(1.0), clamp(core * 0.45, 0.0, 0.6));
    col = min(col * (1.0 + 0.25 * uGain), float3(1.0));
    a = a * uAlpha;
    return half4(float4(col * a, a));
}
"""
    }
}
