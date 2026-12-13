package com.myassistant

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.myassistant.ui.AppRoot
import com.myassistant.ui.AssistantViewModel
import com.myassistant.visual.InAppVisualLayout
import com.myassistant.wake.WakeService

class MainActivity : ComponentActivity() {
    // Same instance that AppRoot gets from viewModel(): both use this activity's store and the default key.
    private val assistant: AssistantViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AppRoot() }
        // The colourful assistant screen while our own app is in front (the same glow and card as over other apps).
        addContentView(
            InAppVisualLayout(this, (application as App).visual),
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        if (savedInstanceState == null) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    override fun onStart() {
        super.onStart()
        // Starts or stops background listening to match Settings. Needs the app on screen (Android 14+).
        assistant.ensureWake()
    }

    /** The wake word, the widget and the notification button all arrive here as ACTION_LISTEN. */
    private fun handle(incoming: Intent?) {
        if (incoming?.action != WakeService.ACTION_LISTEN && incoming?.action != Intent.ACTION_ASSIST) return
        incoming?.action = null
        // A short pause lets the wake word engine release the microphone first.
        Handler(Looper.getMainLooper()).postDelayed({ assistant.listen() }, 350)
    }
}
