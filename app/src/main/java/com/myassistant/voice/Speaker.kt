package com.myassistant.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

data class VoiceChoice(val name: String, val label: String)

/** Android's built-in voices. Phase 4 puts the cloned voice in front of this as the fallback. */
class Speaker(context: Context) {
    private var ready = false
    private var pending: String? = null
    @Volatile private var done: CompletableDeferred<Unit>? = null

    @Volatile private var voiceName = ""
    @Volatile private var rate = 1.0f
    @Volatile private var pitch = 1.0f

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (ready) {
            listenForEnd()
            pending?.let { speak(it) }
        } else {
            done?.complete(Unit)
        }
        pending = null
    }

    private fun listenForEnd() {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { done?.complete(Unit) }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { done?.complete(Unit) }
        })
    }

    /** Applies the voice, speed and pitch chosen in Settings. An empty voice name means the phone's default. */
    fun configure(voice: String, speechRate: Float, speechPitch: Float) {
        voiceName = voice
        rate = speechRate.coerceIn(0.5f, 2.0f)
        pitch = speechPitch.coerceIn(0.5f, 2.0f)
    }

    /** Hindi and English voices installed on this phone. Empty until the speech engine has started. */
    fun voiceChoices(): List<VoiceChoice> {
        if (!ready) return emptyList()
        val voices = runCatching { tts.voices }.getOrNull().orEmpty()
        return voices
            .filter { it.locale.language == "hi" || it.locale.language == "en" }
            .sortedWith(compareBy({ it.locale.language }, { it.name }))
            .map {
                val online = if (it.isNetworkConnectionRequired) ", online" else ""
                VoiceChoice(it.name, "${it.locale.displayName} - ${it.name}$online")
            }
    }

    fun speak(text: String) {
        if (!ready) {
            pending = text
            return
        }
        val hindi = text.any { it in 'ऀ'..'ॿ' }
        val locale = Locale.forLanguageTag(if (hindi) "hi-IN" else "en-IN")
        tts.language = locale
        if (voiceName.isNotEmpty()) {
            val chosen = runCatching { tts.voices }.getOrNull()?.firstOrNull { it.name == voiceName }
            // A voice of the other language would read the text wrongly, so keep the default then.
            if (chosen != null && chosen.locale.language == locale.language) tts.voice = chosen
        }
        tts.setSpeechRate(rate)
        tts.setPitch(pitch)
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "reply")
    }

    /** Speaks and suspends until finished, so the mic does not hear our own voice. */
    suspend fun speakAndWait(text: String) {
        val finished = CompletableDeferred<Unit>()
        done = finished
        speak(text)
        withTimeoutOrNull(30_000) { finished.await() }
    }

    fun stop() {
        pending = null
        tts.stop()
        done?.complete(Unit)
    }

    fun shutdown() = tts.shutdown()
}
