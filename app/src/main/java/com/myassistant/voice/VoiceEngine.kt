package com.myassistant.voice

import com.myassistant.data.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * What the assistant speaks through. Uses the owner's cloned voice when it is set up and working,
 * and the phone's own text-to-speech otherwise, so a reply is never lost to a network problem.
 */
class VoiceEngine(
    private val store: SettingsStore,
    private val fallback: Speaker,
    provider: VoiceProvider,
    cache: VoiceCache
) {
    private val cloned = ClonedVoicePlayer(provider, cache)

    /** After an error the cloned voice is skipped for a while, so a dead network does not delay every reply. */
    @Volatile private var pausedUntil = 0L

    /** Which voice spoke last and why, for a small line on the Home screen. Null when all is normal. */
    @Volatile var lastNote: String? = null
        private set

    @Volatile private var clonedActive = false

    /** 0..1 loudness of the cloned voice now playing, or -1 when the phone's own voice speaks (cannot be measured). */
    fun level(): Float = if (clonedActive) cloned.level() else -1f

    companion object {
        private const val PAUSE_AFTER_ERROR_MS = 45_000L
        private const val MAX_CLONED_CHARS = 800 // very long replies go to the phone voice to protect the provider quota
    }

    suspend fun speakAndWait(rawText: String) {
        val text = cleanForSpeech(rawText)
        if (text.isBlank()) return
        val s = store.settings.first()
        val key = withContext(Dispatchers.IO) { store.voiceKeyFor(s) }
        val ready = s.useClonedVoice && s.voiceConsent && s.cloneVoiceId.isNotBlank() && key.isNotBlank()
        when {
            !ready -> lastNote = null
            text.length > MAX_CLONED_CHARS -> lastNote = "Lamba jawab: phone ki awaaz use hui."
            System.currentTimeMillis() < pausedUntil -> lastNote = "Phone ki awaaz (clone voice abhi chal nahi rahi)."
            else -> {
                try {
                    clonedActive = true
                    cloned.speak(key, s.cloneVoiceId, text, VoiceTuning(s.voiceModel, s.voiceStability, s.voiceSimilarity))
                    lastNote = null
                    return
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // A stop request can surface here as a network error; never speak after it.
                    currentCoroutineContext().ensureActive()
                    pausedUntil = System.currentTimeMillis() + PAUSE_AFTER_ERROR_MS
                    lastNote = "Clone voice fail hui, phone ki awaaz use hui: ${e.message ?: e.javaClass.simpleName}"
                } finally {
                    clonedActive = false
                }
            }
        }
        fallback.speakAndWait(text)
    }

    fun stop() {
        cloned.stop()
        fallback.stop()
    }

    /** Markdown marks and links sound wrong when read aloud. */
    private fun cleanForSpeech(text: String): String =
        text.replace(Regex("https?://\\S+"), "link")
            .replace(Regex("[*#`_~]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
}
