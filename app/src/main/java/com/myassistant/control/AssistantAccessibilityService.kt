package com.myassistant.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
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

    private var overlay: View? = null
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
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val name = event.packageName?.toString() ?: return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && name != packageName &&
            name != "com.android.systemui"
        ) {
            lastPackage = name
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        hideOverlay()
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

    /** Bottom banner over other apps, with STOP and, for confirmations, Haan and Nahi. */
    fun showOverlay(message: String, onAnswer: ((Boolean) -> Unit)? = null) {
        hideOverlay()
        val pad = (12 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F0202030"))
            setPadding(pad, pad, pad, pad)
        }
        box.addView(TextView(this).apply {
            text = message
            setTextColor(Color.WHITE)
            textSize = 16f
            maxLines = 6
        })
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun button(label: String, click: () -> Unit) = buttons.addView(Button(this).apply {
            text = label
            setOnClickListener { click() }
        })
        if (onAnswer != null) {
            button("Haan") { onAnswer(true) }
            button("Nahi") { onAnswer(false) }
        }
        button("STOP") { app.requestStop() }
        box.addView(buttons)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM }
        getSystemService(WindowManager::class.java).addView(box, params)
        overlay = box
    }

    fun hideOverlay() {
        overlay?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        overlay = null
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
