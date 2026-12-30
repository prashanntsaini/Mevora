package com.myassistant.visual

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import kotlin.math.sin

/**
 * The floating character. To use your own art, add res/drawable-nodpi/mascot.png (square, transparent):
 * it replaces the drawn one.
 */
class MascotView(context: Context, private val visual: AssistantVisual) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val art = resources.getIdentifier("mascot", "drawable", context.packageName)
        .takeIf { it != 0 }?.let { context.getDrawable(it) }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        val t = (SystemClock.uptimeMillis() % 200_000L) / 1000f
        val moving = visual.animations
        val u = width / 100f
        canvas.save()
        if (moving) canvas.translate(0f, sin(t * 2.6f) * 3f * u)
        val picture = art
        if (picture != null) {
            picture.setBounds((6 * u).toInt(), (6 * u).toInt(), (94 * u).toInt(), (94 * u).toInt())
            picture.draw(canvas)
        } else {
            drawRobot(canvas, u, t, moving)
        }
        canvas.restore()
        if (moving) postInvalidateOnAnimation()
    }

    private fun box(canvas: Canvas, u: Float, l: Float, top: Float, r: Float, b: Float, radius: Float, color: Int) {
        paint.color = color
        rect.set(l * u, top * u, r * u, b * u)
        canvas.drawRoundRect(rect, radius * u, radius * u, paint)
    }

    private fun drawRobot(canvas: Canvas, u: Float, t: Float, moving: Boolean) {
        val light = when (visual.state) {
            VisualState.LISTENING -> Color.rgb(36, 224, 126)
            VisualState.THINKING -> Color.rgb(255, 204, 20)
            VisualState.SPEAKING -> Color.rgb(54, 200, 255)
            VisualState.CONFIRMING -> Color.rgb(255, 82, 205)
            VisualState.ERROR -> Color.rgb(255, 64, 88)
            VisualState.IDLE -> Color.rgb(36, 224, 126)
        }
        val body = Color.rgb(186, 170, 255)
        box(canvas, u, 48f, 10f, 52f, 24f, 2f, body)
        paint.color = light
        canvas.drawCircle(50 * u, 10 * u, (6f + if (moving) 1.5f * sin(t * 6f) else 0f) * u, paint)
        box(canvas, u, 8f, 42f, 18f, 64f, 5f, Color.rgb(140, 120, 230))
        box(canvas, u, 82f, 42f, 92f, 64f, 5f, Color.rgb(140, 120, 230))
        box(canvas, u, 14f, 22f, 86f, 86f, 26f, body)
        box(canvas, u, 23f, 34f, 77f, 72f, 17f, Color.rgb(34, 30, 66))
        val blink = if (moving && t % 3.6f < 0.14f) 1.5f else 7f
        box(canvas, u, 34f, 50f - blink, 43f, 50f + blink, 4.5f, light)
        box(canvas, u, 57f, 50f - blink, 66f, 50f + blink, 4.5f, light)
        val talk = if (visual.state == VisualState.SPEAKING) 2.5f + 2.5f * sin(t * 14f) else 0f
        box(canvas, u, 45f, 62f, 55f, 65f + talk, 2f, light)
    }
}
