package com.myassistant.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class SpeechException(message: String) : Exception(message)

class SpeechInput(private val context: Context) {

    /** Listens for one utterance. SpeechRecognizer must be used on the main thread. */
    suspend fun listen(locale: String, onPartial: (String) -> Unit, onLevel: (Float) -> Unit = {}): String = withContext(Dispatchers.Main) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            throw SpeechException("Speech recognition nahi mila. Google app install/enable karo.")
        }
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        try {
            suspendCancellableCoroutine { cont ->
                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onResults(results: Bundle?) {
                        val text = first(results)
                        if (!cont.isActive) return
                        if (text.isNullOrBlank()) cont.resumeWithException(SpeechException("Kuch sunai nahi diya."))
                        else cont.resume(text)
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        first(partialResults)?.let(onPartial)
                    }

                    override fun onError(error: Int) {
                        if (cont.isActive) cont.resumeWithException(SpeechException(describe(error)))
                    }

                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {
                        // About -2 (silence) to 10 (loud) dB: scaled to 0..1 for the glow.
                        onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
                    }
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale)
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                recognizer.startListening(intent)
            }
        } finally {
            recognizer.destroy()
        }
    }

    private fun first(bundle: Bundle?): String? =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

    private fun describe(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Kuch sunai nahi diya."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Internet problem."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Mic permission chahiye."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Mic busy hai, dobara try karo."
        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error."
        else -> "Speech error code $error. Google speech services aur language pack check karo."
    }
}
