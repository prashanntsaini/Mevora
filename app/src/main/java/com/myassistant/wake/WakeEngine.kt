package com.myassistant.wake

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import ai.picovoice.porcupine.PorcupineManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.util.zip.ZipInputStream

/** One way of hearing the wake word. All calls come from WakeService's engine thread. */
interface WakeEngine {
    fun start()
    fun stop()
    /** Frees everything. Called after stop(). */
    fun release()
}

/** Picovoice Porcupine: needs the owner's AccessKey. */
class PorcupineWake(private val manager: PorcupineManager) : WakeEngine {
    override fun start() = manager.start()
    override fun stop() = manager.stop()
    override fun release() = manager.delete()
}

/**
 * Offline wake word with Vosk: no account, no key, nothing leaves the phone.
 *
 * The recogniser is limited to one word ("jarvis") plus "[unk]" for everything else, so it is fast and
 * ignores normal talking. It fires on the PARTIAL result, which is as soon as the word is heard, not after
 * the speaker stops. Sensitivity: below 0.35 it waits for the finished phrase (fewer false triggers, a little
 * slower); above that it fires on the partial result (fastest).
 */
class VoskWake(
    modelPath: String,
    private val sensitivity: Float,
    private val onWake: () -> Unit,
    private val onFail: (String) -> Unit
) : WakeEngine {
    private companion object {
        const val SAMPLE_RATE = 16_000
        const val WORD = "jarvis"
        const val GRAMMAR = "[\"jarvis\", \"[unk]\"]"
    }

    private val model = Model(modelPath)
    private val recognizer = Recognizer(model, SAMPLE_RATE.toFloat(), GRAMMAR)

    @Volatile private var running = false
    private var thread: Thread? = null

    override fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "wake-vosk").apply {
            isDaemon = true
            start()
        }
    }

    @SuppressLint("MissingPermission")
    private fun loop() {
        var record: AudioRecord? = null
        try {
            val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            record = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuffer, SAMPLE_RATE)
            )
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                onFail("Mic nahi khula (koi aur app use kar rahi hai?)")
                return
            }
            record.startRecording()
            val buffer = ShortArray(800) // 50 ms
            val strict = sensitivity < 0.35f
            while (running) {
                val n = record.read(buffer, 0, buffer.size)
                if (n < 0) {
                    onFail("Mic se awaaz nahi aa rahi (error $n)")
                    return
                }
                if (n == 0) continue
                val done = recognizer.acceptWaveForm(buffer, n)
                val json = if (done) recognizer.result else recognizer.partialResult
                if (json.contains(WORD) && (done || !strict)) {
                    recognizer.reset()
                    onWake()
                }
            }
        } catch (e: Exception) {
            if (running) onFail("Wake word ruk gaya: ${e.message?.take(100)}")
        } finally {
            runCatching { record?.stop() }
            runCatching { record?.release() }
        }
    }

    override fun stop() {
        running = false
        runCatching { thread?.join(1_000) }
        thread = null
    }

    override fun release() {
        stop()
        runCatching { recognizer.close() }
        runCatching { model.close() }
    }
}

data class ModelState(val ready: Boolean = false, val progress: Int = -1, val error: String = "")

/** The small English Vosk model (about 40 MB). Downloaded once, from Vosk's own site, into the app's private storage. */
object VoskModel {
    private const val NAME = "vosk-model-small-en-us-0.15"
    private const val URL = "https://alphacephei.com/vosk/models/$NAME.zip"

    val state = MutableStateFlow(ModelState())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    fun dir(context: Context) = File(context.filesDir, NAME)

    private fun marker(context: Context) = File(dir(context), ".ready")

    fun isReady(context: Context): Boolean = marker(context).exists()

    /** Reads the disk. Call when the Wake word page opens. */
    fun refresh(context: Context) {
        if (job?.isActive == true) return
        state.value = ModelState(ready = isReady(context))
    }

    fun download(context: Context) {
        val app = context.applicationContext
        if (job?.isActive == true) return
        job = scope.launch {
            state.value = ModelState(progress = 0)
            val zip = File(app.cacheDir, "$NAME.zip")
            try {
                OkHttpClient().newCall(Request.Builder().url(URL).build()).execute().use { response ->
                    if (!response.isSuccessful) error("Download nahi hua (HTTP ${response.code})")
                    val body = response.body ?: error("Server ne kuch nahi bheja")
                    val total = body.contentLength()
                    body.byteStream().use { input ->
                        zip.outputStream().use { output ->
                            val chunk = ByteArray(64 * 1024)
                            var done = 0L
                            while (true) {
                                val read = input.read(chunk)
                                if (read < 0) break
                                output.write(chunk, 0, read)
                                done += read
                                if (total > 0) state.value = ModelState(progress = (done * 95 / total).toInt())
                            }
                        }
                    }
                }
                state.value = ModelState(progress = 96)
                dir(app).deleteRecursively()
                unzip(zip, app.filesDir)
                marker(app).writeText("ok")
                state.value = ModelState(ready = true)
                WakeService.refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                dir(app).deleteRecursively()
                state.value = ModelState(error = e.message ?: "Download nahi hua")
            } finally {
                zip.delete()
            }
        }
    }

    private fun unzip(zip: File, into: File) {
        val root = into.canonicalPath + File.separator
        ZipInputStream(zip.inputStream().buffered()).use { stream ->
            var entry = stream.nextEntry
            while (entry != null) {
                val target = File(into, entry.name)
                if (!target.canonicalPath.startsWith(root)) throw SecurityException("Galat zip file")
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { stream.copyTo(it) }
                }
                stream.closeEntry()
                entry = stream.nextEntry
            }
        }
    }
}
