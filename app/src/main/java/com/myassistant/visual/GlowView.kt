package com.myassistant.visual

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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

    private val blue = Color.rgb(66, 133, 244)
    private val red = Color.rgb(234, 67, 53)
    private val yellow = Color.rgb(251, 188, 4)
    private val green = Color.rgb(52, 168, 83)
    private val violet = Color.rgb(155, 89, 245)
    private val pink = Color.rgb(255, 107, 181)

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
    private val path = Path()
    private val rect = RectF()
    private val localMatrix = Matrix()

    // Unit-size gradients (centre 0,0 and radius 1): scaled and moved with the canvas, so they never change.
    private val blobShaders = Array(6) { i ->
        RadialGradient(
            0f, 0f, 1f,
            intArrayOf(withAlpha(blobColors[i], 255), withAlpha(blobColors[i], 150), withAlpha(blobColors[i], 0)),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    private val orbGlowShader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(withAlpha(violet, 170), withAlpha(blue, 70), withAlpha(blue, 0)),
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
        orbY = fh - 92f * density
        orbSweep = SweepGradient(orbX, orbY, rainbow, null)
        flashShader = LinearGradient(
            0f, fh * 0.62f, 0f, fh,
            Color.argb(0, 255, 87, 34), Color.argb(210, 255, 61, 0), Shader.TileMode.CLAMP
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
        val gain = visual.intensity
        if (vis > 0.01f) {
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

    // ---- listening: rainbow rising from the bottom ----

    private fun drawBottom(canvas: Canvas, w: Float, h: Float, alpha: Float) {
        if (alpha < 0.01f) return
        val shader = agsl
        if (shader != null && !agslFailed) {
            try {
                shader.draw(canvas, w, h, h * 0.40f, time, level, alpha, false, density)
                return
            } catch (e: Throwable) {
                agslFailed = true
            }
        }
        val rise = h * 0.06f + level * h * 0.19f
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
        val base = h - 62f * density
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
        wavePaint.alpha = (alpha * 46f).toInt().coerceIn(0, 255)
        canvas.drawPath(path, wavePaint)
        wavePaint.strokeWidth = 8f * density
        wavePaint.alpha = (alpha * 100f).toInt().coerceIn(0, 255)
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
                shader.draw(canvas, w, h, 0f, time * (1f + 1.5f * think), driven, alpha, true, density)
                return
            } catch (e: Throwable) {
                agslFailed = true
            }
        }
        val sweep = edgeSweep ?: return
        val base = (2.5f + 6f * level) * density * pulse
        val corner = 40f * density
        localMatrix.setRotate(time * (40f + 110f * think), w / 2f, h / 2f)
        sweep.setLocalMatrix(localMatrix)
        edgePaint.shader = sweep
        edgePass(canvas, w, h, base * 6f, corner, alpha * 0.10f)
        edgePass(canvas, w, h, base * 3f, corner, alpha * 0.22f)
        edgePass(canvas, w, h, base * 1.8f, corner, alpha * 0.50f)
        edgePass(canvas, w, h, base, corner, alpha)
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
        level: Float, alpha: Float, edge: Boolean, density: Float
    ) {
        agsl.setFloatUniform("uSize", w, h)
        agsl.setFloatUniform("uTime", time)
        agsl.setFloatUniform("uLevel", level.coerceIn(0f, 1f))
        agsl.setFloatUniform("uAlpha", alpha.coerceIn(0f, 1f))
        agsl.setFloatUniform("uEdge", if (edge) 1f else 0f)
        agsl.setFloatUniform("uDensity", density)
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

float3 pal(float x) {
    x = fract(x) * 6.0;
    float3 c0 = float3(0.26, 0.52, 0.96);
    float3 c1 = float3(0.92, 0.26, 0.21);
    float3 c2 = float3(0.98, 0.74, 0.02);
    float3 c3 = float3(0.20, 0.66, 0.33);
    float3 c4 = float3(0.61, 0.35, 0.96);
    float3 c5 = float3(1.00, 0.42, 0.71);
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
    float hue = 0.0;
    if (uEdge > 0.5) {
        float d = min(min(p.x, uSize.x - p.x), min(p.y, uSize.y - p.y));
        float ang = atan(p.y - 0.5 * uSize.y, p.x - 0.5 * uSize.x);
        float width = (5.0 + 16.0 * uLevel) * uDensity;
        float wob = sin(ang * 3.0 + uTime * 2.0) * 0.25;
        a = 1.0 - smoothstep(0.0, width * (1.0 + wob), d);
        a = a * a;
        hue = ang / 6.2831853 + uTime * 0.08;
    } else {
        float fromBottom = 1.0 - uv.y;
        float rise = 0.07 + 0.24 * uLevel;
        float warp = sin(uv.x * 6.0 + uTime * 1.3) * 0.030 + sin(uv.x * 11.0 - uTime * 0.9) * 0.018;
        float d = max(fromBottom - warp * (0.5 + uLevel), 0.0);
        a = 1.0 - smoothstep(0.0, rise, d);
        a = a * a;
        hue = uv.x * 0.85 + uTime * 0.07 + sin(uv.y * 4.0 + uTime * 0.6) * 0.06;
    }
    float3 col = pal(hue);
    a = a * uAlpha;
    return half4(float4(col * a, a));
}
"""
    }
}
