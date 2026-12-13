package com.myassistant.assist

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import com.myassistant.wake.WakeService

/**
 * Lets My Assistant be chosen as the phone's default digital assistant (Settings > Apps > Default apps >
 * Digital assistant app), the same way Gemini is. After that, the system gesture for the assistant
 * (power button long press, or home/corner swipe, depending on the phone) shows the assistant over the current
 * screen and starts listening, even when the app is closed. No wake word, no running service and no extra permission needed.
 */
class AssistService : VoiceInteractionService()

class AssistSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = AssistSession(this)
}

class AssistSession(context: Context) : VoiceInteractionSession(context) {
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        runCatching {
            // A see-through screen over whatever is open, not the whole app (like Gemini).
            startAssistantActivity(
                Intent(context, AssistOverlayActivity::class.java)
                    .setAction(WakeService.ACTION_LISTEN)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            )
        }
        hide()
    }
}

/** Empty recognizer. Some Android versions refuse to list a voice-interaction service that names none. */
class AssistRecognitionService : android.speech.RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        runCatching { listener?.error(android.speech.SpeechRecognizer.ERROR_CLIENT) }
    }
    override fun onCancel(listener: Callback?) {}
    override fun onStopListening(listener: Callback?) {}
}
