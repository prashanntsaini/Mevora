package com.myassistant.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

open class SpeechException(message: String) : Exception(message)

/** The recognizer was busy or heard sound it could not turn into words: worth one more try. */
class RetryableSpeechException(message: String) : SpeechException(message)

class SpeechInput(private val context: Context) {

    /**
     * Listens for one utterance. A recognizer that is still busy (the wake word engine just let go of the microphone)
     * or that heard speech it could not understand gets one quiet second try, so "I didn't hear anything" is rare.
     */
    suspend fun listen(locale: String, onPartial: (String) -> Unit, onLevel: (Float) -> Unit = {}): String {
        var retried = false
        while (true) {
            try {
                return listenOnce(locale, onPartial, onLevel)
            } catch (e: RetryableSpeechException) {
                if (retried) throw SpeechException(e.message ?: "I didn't hear anything.")
                retried = true
                delay(450)
            }
        }
    }

    /** Listens for one utterance. SpeechRecognizer must be used on the main thread. */
    private suspend fun listenOnce(locale: String, onPartial: (String) -> Unit, onLevel: (Float) -> Unit): String = withContext(Dispatchers.Main) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            throw SpeechException("Speech recognition not found. Install or enable the Google app.")
        }
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        try {
            suspendCancellableCoroutine { cont ->
                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onResults(results: Bundle?) {
                        val text = first(results)
                        if (!cont.isActive) return
                        if (text.isNullOrBlank()) cont.resumeWithException(RetryableSpeechException("I didn't hear anything."))
                        else cont.resume(text)
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        first(partialResults)?.let(onPartial)
                    }

                    override fun onError(error: Int) {
                        if (!cont.isActive) return
                        val retry = error == SpeechRecognizer.ERROR_NO_MATCH ||
                            error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                            error == SpeechRecognizer.ERROR_CLIENT
                        cont.resumeWithException(
                            if (retry) RetryableSpeechException(describe(error)) else SpeechException(describe(error))
                        )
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
                    // Wait through short pauses so a long command is not cut off (some phones ignore this).
                    .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3000L)
                    .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3000L)
                recognizer.startListening(intent)
            }
        } finally {
            recognizer.destroy()
        }
    }

    private fun first(bundle: Bundle?): String? =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

    private fun describe(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I didn't hear anything."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Internet problem."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is needed."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Microphone is busy, try again."
        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error."
        else -> "Speech error code $error. Check Google speech services and the language pack."
    }
}
