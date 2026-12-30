package com.myassistant.visual

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.myassistant.data.GlowStyle
import com.myassistant.data.Settings
import com.myassistant.data.VisualTheme
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.sin

/**
 * The model behind the colourful assistant screen. It draws nothing itself: [GlowView] draws the glow and
 * [CardView] draws the text card, wherever they are shown (over any app, or inside our own app).
 *
 * Every setter may be called from any thread; changes are applied on the main thread.
 */
class AssistantVisual {

    fun interface Listener { fun onVisualChanged() }

    // Read-only views of the private fields below. (A `val` has no setter, so it cannot clash with setState() and friends.)
    private var _state: VisualState = VisualState.IDLE
    val state: VisualState get() = _state

    /** Loudness 0..1: the microphone while listening, the voice's own audio while speaking. Read by the draw loop. */
    @Volatile private var _level = 0f
    val level: Float get() = _level

    /** True while the phone's own voice speaks: its audio cannot be measured, so the glow moves gently by itself. */
    @Volatile private var _fakeLevel = false
    val fakeLevel: Boolean get() = _fakeLevel

    private var _text = ""
    val text: String get() = _text

    private var _statusLine = ""
    val statusLine: String get() = _statusLine

    /** The last reply, kept as a card for a few seconds after the assistant has finished. */
    var result: String? = null
        private set
    private val clearResult = Runnable { result = null; changed() }

    fun dismissResult() = onMain {
        handler.removeCallbacks(clearResult)
        result = null
        changed()
    }

    var question: String? = null
        private set

    private var _stopChip = false
    val stopChip: Boolean get() = _stopChip

    /** Goes up by one for every error flash, so the draw loop can notice a new one. */
    @Volatile var errorCount = 0
        private set

    var name = "Assistant"
        private set
    var style = GlowStyle.BOTTOM_GLOW
        private set
    var intensity = 0.8f
        private set
    var animations = true
        private set
    var showWords = true
        private set
    var theme = VisualTheme.AUTO
        private set

    /** Called by the STOP pill. */
    var onStop: (() -> Unit)? = null

    private val listeners = CopyOnWriteArrayList<Listener>()
    private val handler = Handler(Looper.getMainLooper())
    private var yes: (() -> Unit)? = null
    private var no: (() -> Unit)? = null

    private val errorEnd = Runnable {
        if (state == VisualState.ERROR) {
            _state = VisualState.IDLE
            changed()
        }
    }

    fun addListener(listener: Listener) { listeners.addIfAbsent(listener) }

    fun removeListener(listener: Listener) { listeners.remove(listener) }

    /** True while anything should be on screen. */
    fun isActive(): Boolean = state != VisualState.IDLE || question != null || stopChip || result != null

    private fun changed() {
        for (l in listeners) l.onVisualChanged()
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else handler.post(block)
    }

    // ---- the small state API ----

    fun setState(newState: VisualState) = onMain {
        handler.removeCallbacks(errorEnd)
        handler.removeCallbacks(clearResult)
        if (newState != VisualState.IDLE) {
            result = null
        } else if (_state == VisualState.SPEAKING && _text.isNotBlank()) {
            result = _text
            handler.postDelayed(clearResult, 8_000)
        }
        _state = newState
        if (newState == VisualState.ERROR) {
            errorCount++
            handler.postDelayed(errorEnd, 900)
        }
        if (newState == VisualState.IDLE) {
            _level = 0f
            _fakeLevel = false
        }
        changed()
    }

    /** 0f..1f. Does not notify: the draw loop reads it every frame. */
    fun setLevel(value: Float) {
        _level = value.coerceIn(0f, 1f)
    }

    fun setFakeLevel(value: Boolean) {
        _fakeLevel = value
    }

    fun setText(value: String) = onMain {
        _text = value
        changed()
    }

    fun setStatusLine(value: String) = onMain {
        _statusLine = value
        changed()
    }

    /** The existing Haan / Nahi question. The card turns into the question with two big buttons and STOP. */
    fun showQuestion(value: String, onYes: () -> Unit, onNo: () -> Unit) = onMain {
        handler.removeCallbacks(clearResult)
        result = null
        question = value
        yes = onYes
        no = onNo
        handler.removeCallbacks(errorEnd)
        _state = VisualState.CONFIRMING
        changed()
    }

    fun endQuestion(next: VisualState) = onMain {
        question = null
        yes = null
        no = null
        _text = ""
        _state = next
        if (next == VisualState.IDLE) {
            _level = 0f
            _fakeLevel = false
        }
        changed()
    }

    fun answerYes() { yes?.invoke() }

    fun answerNo() { no?.invoke() }

    fun requestStop() { onStop?.invoke() }

    /** A floating STOP pill while the assistant operates another app. */
    fun setStopChip(value: Boolean) = onMain {
        _stopChip = value
        changed()
    }

    /** Short red-orange flash and fade-out (an error, or STOP). Works on top of any other state. */
    fun flashError() = onMain {
        if (state == VisualState.IDLE) {
            setState(VisualState.ERROR)
        } else {
            errorCount++
            changed()
        }
    }

    /** The wake word was heard: show the glow at once, before the app has opened. */
    fun wakePulse() = onMain {
        cancelPreview()
        _text = ""
        _statusLine = ""
        question = null
        setState(VisualState.LISTENING)
    }

    fun reset() = onMain {
        handler.removeCallbacks(errorEnd)
        _state = VisualState.IDLE
        _text = ""
        _statusLine = ""
        question = null
        yes = null
        no = null
        _stopChip = false
        _level = 0f
        _fakeLevel = false
        changed()
    }

    fun applyLook(s: Settings) = onMain {
        name = s.assistantName.ifBlank { "Assistant" }
        style = s.glowStyle
        intensity = s.glowIntensity.coerceIn(0.3f, 1f)
        animations = s.visualAnimations
        showWords = s.showWords
        theme = s.visualTheme
        changed()
    }

    // ---- Settings > Look > Preview: every state for two seconds ----

    private var previewing = false
    private var previewStep = 0
    private var stepStart = 0L
    private var previewDone: (() -> Unit)? = null

    private val previewTick = object : Runnable {
        override fun run() {
            if (!previewing) return
            val elapsed = SystemClock.uptimeMillis() - stepStart
            if (previewStep == 0) {
                setLevel((0.5f + 0.4f * sin(elapsed / 170f)) * (0.65f + 0.35f * sin(elapsed / 520f)))
            }
            if (elapsed >= 2000L) {
                previewStep++
                enterPreviewStep()
            }
            if (previewing) handler.postDelayed(this, 33)
        }
    }

    fun preview(done: () -> Unit) = onMain {
        cancelPreview()
        previewing = true
        previewDone = done
        previewStep = 0
        enterPreviewStep()
        handler.postDelayed(previewTick, 33)
    }

    fun cancelPreview() = onMain {
        if (previewing) finishPreview()
    }

    private fun skipPreviewStep() {
        previewStep++
        enterPreviewStep()
    }

    private fun enterPreviewStep() {
        stepStart = SystemClock.uptimeMillis()
        handler.removeCallbacks(errorEnd)
        when (previewStep) {
            0 -> {
                question = null; yes = null; no = null
                _state = VisualState.LISTENING
                _text = "Set an alarm for five tomorrow morning"
                _statusLine = ""
                _fakeLevel = false
            }
            1 -> {
                _state = VisualState.THINKING
                _statusLine = ToolStatus.line("search_contact")
                _level = 0f
            }
            2 -> {
                _state = VisualState.SPEAKING
                _text = "Okay, alarm set."
                _statusLine = ""
                _fakeLevel = true
            }
            3 -> {
                _fakeLevel = false
                _level = 0f
                _text = ""
                question = "Preview: Call Rahul?"
                yes = { skipPreviewStep() }
                no = { skipPreviewStep() }
                _state = VisualState.CONFIRMING
            }
            4 -> {
                question = null; yes = null; no = null
                _text = ""
                _state = VisualState.ERROR
                errorCount++
            }
            else -> {
                finishPreview()
                return
            }
        }
        changed()
    }

    private fun finishPreview() {
        previewing = false
        handler.removeCallbacks(previewTick)
        reset()
        val done = previewDone
        previewDone = null
        done?.invoke()
    }
}
