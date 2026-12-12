package com.myassistant.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream

/**
 * Plays 16-bit mono PCM while it is still arriving. Playback starts after a short pre-buffer so a slow
 * network chunk does not make the first words stutter. One instance plays one utterance.
 */
class PcmPlayer(private val sampleRate: Int) {
    private val lock = Any()
    private var track: AudioTrack? = null
    private var playing = false
    private var released = false
    @Volatile private var aborted = false
    private var framesWritten = 0L
    private val preBuffer = ByteArrayOutputStream()
    private val preBufferBytes = sampleRate * 2 * 250 / 1000 // 250 ms

    private fun ensureTrack(): AudioTrack? {
        track?.let { return it }
        val minimum = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minimum <= 0) return null
        val size = maxOf(minimum * 2, sampleRate * 2) // about one second of room
        val created = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(size)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            return null
        }
        if (created.state != AudioTrack.STATE_INITIALIZED) {
            created.release()
            return null
        }
        track = created
        return created
    }

    /** Blocks while the audio buffer is full, which is what keeps the download from running far ahead. */
    fun write(data: ByteArray, length: Int) {
        if (aborted || length <= 0) return
        if (!playing) {
            preBuffer.write(data, 0, length)
            if (preBuffer.size() >= preBufferBytes) startPlaying()
            return
        }
        push(data, length)
    }

    private fun startPlaying() {
        val audio = preBuffer.toByteArray()
        preBuffer.reset()
        val t = synchronized(lock) {
            if (released || aborted) return
            val created = ensureTrack() ?: throw VoiceException("Audio output shuru nahi ho paya.")
            created.play()
            playing = true
            created
        }
        pushTo(t, audio, audio.size)
    }

    private fun push(data: ByteArray, length: Int) {
        val t = synchronized(lock) { if (released || aborted) null else track } ?: return
        pushTo(t, data, length)
    }

    private fun pushTo(t: AudioTrack, data: ByteArray, length: Int) {
        var offset = 0
        while (offset < length && !aborted) {
            val written = try {
                t.write(data, offset, length - offset)
            } catch (e: IllegalStateException) {
                return
            }
            if (written < 0) return // track was released or broke; abort() or release() is the usual reason
            offset += written
            framesWritten += written / 2
        }
    }

    /** Plays whatever is left in the pre-buffer, then waits until the speaker has really finished. */
    suspend fun finish() {
        if (!playing && !aborted && preBuffer.size() > 0) startPlaying()
        val t = synchronized(lock) { if (released || aborted) null else track } ?: return
        val total = framesWritten
        val firstHead = try { t.playbackHeadPosition.toLong() } catch (e: IllegalStateException) { return }
        // Give up waiting if the head stops moving for much longer than the audio should take.
        val deadline = System.currentTimeMillis() + (total - firstHead).coerceAtLeast(0) * 1000 / sampleRate + 3000
        while (!aborted && System.currentTimeMillis() < deadline) {
            val head = try { t.playbackHeadPosition.toLong() } catch (e: IllegalStateException) { return }
            if (head >= total) break
            delay(30)
        }
    }

    /** Silences playback at once, from any thread. */
    fun abort() {
        aborted = true
        synchronized(lock) {
            val t = track ?: return
            if (released) return
            try {
                t.pause()
                t.flush()
            } catch (e: IllegalStateException) {
                // Already released.
            }
        }
    }

    fun release() {
        synchronized(lock) {
            if (released) return
            released = true
            val t = track ?: return
            try {
                t.stop()
            } catch (e: IllegalStateException) {
                // Not started.
            }
            t.release()
            track = null
        }
    }
}
