package com.myassistant.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.myassistant.App
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class AssistantAccessibilityService : AccessibilityService() {
    companion object {
        var instance: AssistantAccessibilityService? = null
            private set
    }

    /** The last app, other than us, that came to the front. */
    var lastPackage: String = ""
        private set

    /** Uptime of the last screen change, used to act as soon as a page is ready. */
    @Volatile var lastChange = 0L
        private set

    private val handler = Handler(Looper.getMainLooper())
    private var longPressed = false
    private var swallowingVolume = false
    private val app get() = application as App
    private val longPress = Runnable {
        longPressed = true
        app.requestStop()
    }

    override fun onServiceConnected() {
        instance = this
        app.overlayHost.sync()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val name = event.packageName?.toString() ?: return
        if (name != packageName) lastChange = android.os.SystemClock.uptimeMillis()
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && name != packageName &&
            name != "com.android.systemui"
        ) {
            lastPackage = name
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        app.overlayHost.detach()
        instance = null
        super.onDestroy()
    }

    /** Volume-down long press stops the current task. A short press still lowers the volume. */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount > 0) return swallowingVolume
            if (!app.taskActive) return false
            swallowingVolume = true
            longPressed = false
            handler.postDelayed(longPress, 600)
            return true
        }
        if (!swallowingVolume) return false
        swallowingVolume = false
        handler.removeCallbacks(longPress)
        if (!longPressed) {
            getSystemService(AudioManager::class.java)
                .adjustSuggestedStreamVolume(AudioManager.ADJUST_LOWER, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI)
        }
        return true
    }

    /**
     * Status line, question or STOP chip on the colourful assistant screen. The old plain banner is gone:
     * [com.myassistant.visual.OverlayHost] now draws the glow and the card over any app, using this service.
     */
    fun showOverlay(message: String, onAnswer: ((Boolean) -> Unit)? = null) {
        val visual = app.visual
        if (onAnswer != null) {
            visual.showQuestion(message, { onAnswer(true) }, { onAnswer(false) })
        } else {
            visual.setStatusLine(message)
            visual.setStopChip(true)
        }
    }

    fun hideOverlay() {
        app.visual.setStatusLine("")
        app.visual.setStopChip(false)
    }

    suspend fun gesture(path: Path, durationMs: Long): Boolean = suspendCancellableCoroutine { cont ->
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
        val accepted = dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(),
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(false)
                }
            },
            null
        )
        if (!accepted && cont.isActive) cont.resume(false)
    }
}
