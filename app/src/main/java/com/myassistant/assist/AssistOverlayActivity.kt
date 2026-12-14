package com.myassistant.assist

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import com.myassistant.App
import com.myassistant.ui.AssistantViewModel
import com.myassistant.visual.GlassBlur
import com.myassistant.visual.InAppVisualLayout
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The see-through screen shown by the assistant gesture (power button long press, corner swipe) and by the
 * wake word. It never shows the app itself: the screen underneath stays visible, the colourful glow and the
 * card appear on top of it, the assistant listens, answers, and then this screen closes by itself.
 *
 * Tap anywhere outside the card, or press back, to cancel.
 */
class AssistOverlayActivity : ComponentActivity() {
    private val assistant: AssistantViewModel by viewModels()
    private val handler = Handler(Looper.getMainLooper())
    private var watching = false
    private var blurAnim: android.animation.ValueAnimator? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        addContentView(
            InAppVisualLayout(this, (application as App).visual),
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        // Frosted glass behind the glow, like Siri (Android 12+; older phones just get the darker veil).
        GlassBlur.prepare(window)
        if (GlassBlur.supported(this)) {
            blurAnim = GlassBlur.animate(window, 0, GlassBlur.radiusPx(resources.displayMetrics.density), 380L)
        }
        // After a rotation or a restart there is nothing left to show: close instead of listening again.
        if (savedInstanceState != null) {
            finish()
            return
        }
        begin()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Pressed again while already running: keep the running command, do not start a second one.
        if (!assistant.active.value) begin()
    }

    private fun begin() {
        // A short pause lets the wake word engine release the microphone first.
        handler.postDelayed({ assistant.listen() }, 350)
        if (watching) return
        watching = true
        lifecycleScope.launch {
            // Closes when the command is completely finished. Keeps working even if the assistant opened another app.
            val started = withTimeoutOrNull(4_000) { assistant.active.first { it } } != null
            if (started) assistant.active.first { !it }
            watching = false
            finish()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // A tap outside the card cancels, except while the Haan / Nahi question is waiting for an answer.
        if (event.action == MotionEvent.ACTION_DOWN && (application as App).visual.question == null) {
            assistant.stop()
            finish()
            return true
        }
        return super.onTouchEvent(event)
    }

    override fun onDestroy() {
        blurAnim?.cancel()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
