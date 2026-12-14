package com.myassistant.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream

/** Speaks text in the cloned voice: cached audio if there is any, otherwise streamed from the provider. */
class ClonedVoicePlayer(private val provider: VoiceProvider, private val cache: VoiceCache) {
    @Volatile private var current: PcmPlayer? = null

    /**
     * Returns when the speech has finished playing. Throws [VoiceException] only if nothing could be played,
     * so the caller can fall back to another voice. A stream that breaks after audio has started is not
     * repeated: the owner already heard the start of it.
     */
    suspend fun speak(apiKey: String, voiceId: String, text: String, tuning: VoiceTuning) {
        val player = PcmPlayer(provider.sampleRate)
        current = player
        var partial: File? = null
        var committed = false
        try {
            val key = cache.key(voiceId, tuning, text)
            val cached = cache.get(key)
            if (cached != null) {
                withContext(Dispatchers.IO) { playFile(cached, player) }
                return
            }
            partial = if (cache.worthCaching(text)) cache.temp(key) else null
            var out: OutputStream? = partial?.outputStream()?.buffered()
            var started = false
            var complete = false
            try {
                provider.synthesize(apiKey, voiceId, text, tuning) { buffer, length ->
                    started = true
                    player.write(buffer, length)
                    out?.write(buffer, 0, length)
                }
                complete = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!started) throw e as? VoiceException ?: VoiceException(e.message ?: "Could not create audio.")
            } finally {
                runCatching { out?.close() }
                out = null
            }
            if (!started) throw VoiceException("ElevenLabs ne khaali audio bheji.")
            withContext(Dispatchers.IO) { player.finish() }
            val file = partial
            if (file != null && complete) {
                cache.commit(file, key)
                committed = true
            }
        } finally {
            if (!committed) partial?.delete() // a stopped or broken stream must not become a cached phrase
            player.release()
            current = null
        }
    }

    private suspend fun playFile(file: File, player: PcmPlayer) {
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                val even = n and 1.inv()
                if (even > 0) player.write(buffer, even)
            }
        }
        player.finish()
    }

    fun stop() {
        current?.abort()
    }

    /** Loudness of what is playing now, 0..1. */
    fun level(): Float = current?.level() ?: 0f
}
