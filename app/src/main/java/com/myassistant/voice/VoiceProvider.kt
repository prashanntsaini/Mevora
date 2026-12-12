package com.myassistant.voice

import java.io.File

/** Any failure of a cloud voice provider. The message is shown to the owner as it is. */
class VoiceException(message: String) : Exception(message)

/** Per-request tuning. Stored in Settings and part of the cache key, so a change never plays stale audio. */
data class VoiceTuning(val modelId: String, val stability: Float, val similarity: Float)

data class CreatedVoice(val voiceId: String, val note: String?)

/**
 * A cloud service that can clone one voice from samples and speak text in it.
 * ElevenLabs is the only implementation; another service can be added by implementing this interface.
 */
interface VoiceProvider {
    val label: String

    /** Sample rate of the 16-bit mono PCM that [synthesize] delivers. */
    val sampleRate: Int

    /** Uploads WAV samples and returns the new voice id. */
    suspend fun createVoice(apiKey: String, displayName: String, samples: List<File>): CreatedVoice

    suspend fun deleteVoice(apiKey: String, voiceId: String)

    /**
     * Streams speech as 16-bit little-endian mono PCM. [onAudio] gets (buffer, byteCount) for each piece,
     * with an even byteCount, on a background thread. It may block (playback back-pressure).
     */
    suspend fun synthesize(
        apiKey: String,
        voiceId: String,
        text: String,
        tuning: VoiceTuning,
        onAudio: (ByteArray, Int) -> Unit
    )
}
