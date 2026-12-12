package com.myassistant.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/** How a recording sounded. [warnings] are plain sentences for the owner. */
data class Quality(val noiseFloorDb: Float, val speechDb: Float, val clipped: Boolean, val warnings: List<String>)

/** Records the owner's microphone as 16-bit mono PCM and judges the result. */
class VoiceRecorder {
    companion object {
        /** 44.1 kHz is the one rate every Android phone must support for recording. */
        const val SAMPLE_RATE = 44100
        private const val FRAME = SAMPLE_RATE / 50 // 20 ms

        fun levelFor(db: Float): Float = ((db + 60f) / 60f).coerceIn(0f, 1f)

        private fun rmsDb(frame: ShortArray, count: Int): Float {
            if (count <= 0) return -90f
            var sum = 0.0
            for (i in 0 until count) {
                val v = frame[i].toDouble()
                sum += v * v
            }
            val rms = sqrt(sum / count)
            return if (rms < 1.0) -90f else (20 * log10(rms / 32768.0)).toFloat()
        }

        private fun frameDbs(pcm: ByteArray): List<Float> {
            val samples = pcm.size / 2
            val frame = ShortArray(FRAME)
            val result = ArrayList<Float>(samples / FRAME + 1)
            var index = 0
            while (index + FRAME <= samples) {
                for (i in 0 until FRAME) {
                    val lo = pcm[(index + i) * 2].toInt() and 0xff
                    val hi = pcm[(index + i) * 2 + 1].toInt()
                    frame[i] = ((hi shl 8) or lo).toShort()
                }
                result.add(rmsDb(frame, FRAME))
                index += FRAME
            }
            return result
        }

        /** Loudness of a clip, to judge a room measured while the owner stays silent. */
        fun averageDb(pcm: ByteArray): Float {
            val dbs = frameDbs(pcm)
            if (dbs.isEmpty()) return -90f
            val meanPower = dbs.map { Math.pow(10.0, it / 10.0) }.average()
            return (10 * log10(meanPower)).toFloat()
        }

        /**
         * A rough check, not a measurement: the quietest tenth of the clip stands for the room noise and the
         * loudest tenth for the voice. A voice read without any pauses can make the room look noisier than it is.
         */
        fun analyze(pcm: ByteArray): Quality {
            val dbs = frameDbs(pcm).sorted()
            val seconds = pcm.size / 2f / SAMPLE_RATE
            if (dbs.isEmpty() || seconds < 2f) {
                return Quality(-90f, -90f, false, listOf("Clip bahut chhota hai. Poori line bolo."))
            }
            val noise = dbs[(dbs.size * 0.10).toInt().coerceIn(0, dbs.lastIndex)]
            val speech = dbs[(dbs.size * 0.90).toInt().coerceIn(0, dbs.lastIndex)]
            var peak = 0
            var i = 0
            while (i + 1 < pcm.size) {
                val v = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toShort().toInt()
                peak = maxOf(peak, abs(v))
                i += 2
            }
            val clipped = peak >= 32000
            val warnings = mutableListOf<String>()
            if (clipped) warnings += "Awaaz bahut tez hai (clipping). Mic se thoda door bolo."
            if (speech < -38f) warnings += "Awaaz bahut dheemi hai. Mic ke paas aur saaf bolo."
            if (noise > -50f || speech - noise < 20f) warnings += "Background shor hai. Shaant jagah par dobara record karo."
            return Quality(noise, speech, clipped, warnings)
        }
    }

    private val stopFlag = AtomicBoolean(false)

    /** Ends the current [record] call normally: the audio recorded so far is returned. */
    fun requestStop() = stopFlag.set(true)

    /**
     * Records until [requestStop], the time limit, or coroutine cancellation (which returns nothing).
     * [onLevel] gets (0..1 loudness, clipping) about 50 times a second on a background thread.
     */
    @SuppressLint("MissingPermission")
    suspend fun record(maxMs: Int, onLevel: (Float, Boolean) -> Unit): ByteArray = withContext(Dispatchers.IO) {
        stopFlag.set(false)
        val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minimum <= 0) throw VoiceException("Is phone par mic buffer nahi ban paya.")
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minimum, SAMPLE_RATE / 5 * 2)
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            throw VoiceException("Mic shuru nahi hua. Mic permission dekho, ya koi aur app mic use kar rahi hai.")
        }
        val out = ByteArrayOutputStream()
        val frame = ShortArray(FRAME)
        val bytes = ByteArray(FRAME * 2)
        val maxBytes = SAMPLE_RATE * 2 * (maxMs / 1000)
        try {
            recorder.startRecording()
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw VoiceException("Mic shuru nahi hua. Koi aur app mic use kar rahi hai?")
            }
            while (isActive && !stopFlag.get() && out.size() < maxBytes) {
                val n = recorder.read(frame, 0, frame.size)
                if (n < 0) throw VoiceException("Mic se padhne mein error ($n).")
                if (n == 0) continue
                var peak = 0
                for (i in 0 until n) {
                    val v = frame[i].toInt()
                    bytes[i * 2] = (v and 0xff).toByte()
                    bytes[i * 2 + 1] = ((v shr 8) and 0xff).toByte()
                    peak = maxOf(peak, abs(v))
                }
                out.write(bytes, 0, n * 2)
                onLevel(levelFor(rmsDb(frame, n)), peak >= 32000)
            }
        } finally {
            try { recorder.stop() } catch (e: IllegalStateException) { /* never started */ }
            recorder.release()
        }
        out.toByteArray()
    }
}
