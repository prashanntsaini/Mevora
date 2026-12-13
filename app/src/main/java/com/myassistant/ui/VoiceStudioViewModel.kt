package com.myassistant.ui

import android.Manifest
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.myassistant.App
import com.myassistant.actions.hasPermission
import com.myassistant.data.Settings
import com.myassistant.voice.ClonedVoicePlayer
import com.myassistant.voice.PcmPlayer
import com.myassistant.voice.SampleStore
import com.myassistant.voice.StudioScript
import com.myassistant.voice.VoiceRecorder
import com.myassistant.voice.VoiceTuning
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ClipInfo(val seconds: Float, val warnings: List<String>)

data class StudioState(
    val recordingLine: Int? = null,
    val level: Float = 0f,
    val clipping: Boolean = false,
    val elapsedMs: Long = 0,
    val clips: Map<Int, ClipInfo> = emptyMap(),
    val playingLine: Int? = null,
    /** Shown while something slow runs (upload, delete, room check, preview). */
    val busy: String? = null,
    val message: String? = null,
    val roomNote: String? = null,
    val needsMicPermission: Boolean = false,
    val cacheBytes: Long = 0
) {
    val totalSeconds: Float get() = clips.values.sumOf { it.seconds.toDouble() }.toFloat()
}

const val MIN_TOTAL_SECONDS = 60f
const val BEST_TOTAL_SECONDS = 120f
const val MAX_TOTAL_SECONDS = 180f
private const val MAX_CLIP_MS = 25_000

class VoiceStudioViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as App
    private val samples = SampleStore(app)
    private val recorder = VoiceRecorder()
    private val preview = ClonedVoicePlayer(app.voiceProvider, app.voiceCache)

    /** Recording, room check, upload and delete: only one of these runs at a time. */
    private var job: Job? = null
    private var playJob: Job? = null
    private var previewJob: Job? = null
    private var playback: PcmPlayer? = null

    private fun working() = job?.isActive == true || playJob?.isActive == true || previewJob?.isActive == true

    /** Warnings found when a clip was recorded. Clips from an earlier session show only their length. */
    private val warningsByLine = mutableMapOf<Int, List<String>>()

    val state = MutableStateFlow(StudioState())
    val settings: StateFlow<Settings> =
        app.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, Settings())

    init {
        refresh()
    }

    private fun refresh() {
        val clips = samples.clips().mapValues { (line, seconds) -> ClipInfo(seconds, warningsByLine[line].orEmpty()) }
        state.update { it.copy(clips = clips, cacheBytes = app.voiceCache.sizeBytes()) }
    }

    fun voiceKey(): String = app.settings.voiceKey()

    fun saveVoiceKey(value: String) = app.settings.setVoiceKey(value)

    fun update(change: (Settings) -> Settings) {
        viewModelScope.launch { app.settings.update(change) }
    }

    fun dismissMessage() = state.update { it.copy(message = null) }

    // ---------------------------------------------------------------- recording

    fun startRecording(line: Int) {
        if (job?.isActive == true || line !in StudioScript.lines.indices) return
        if (!settings.value.voiceConsent) {
            return say("Pehle upar wala consent box tick karo.")
        }
        if (!app.hasPermission(Manifest.permission.RECORD_AUDIO)) {
            state.update { it.copy(needsMicPermission = true) }
            return
        }
        // Nothing else may be speaking or listening while the owner's voice is recorded.
        app.requestStop()
        stopPlayback()
        if (samples.clips().filterKeys { it != line }.values.sum() >= MAX_TOTAL_SECONDS) {
            return say("3 minute poore ho gaye. Naya clip rakhne ke liye koi purana clip delete karo.")
        }
        state.update { it.copy(recordingLine = line, level = 0f, clipping = false, elapsedMs = 0, message = null, needsMicPermission = false) }
        val began = System.currentTimeMillis()
        job = viewModelScope.launch {
            try {
                val pcm = recorder.record(MAX_CLIP_MS) { level, clipping ->
                    state.update { it.copy(level = level, clipping = clipping, elapsedMs = System.currentTimeMillis() - began) }
                }
                val quality = VoiceRecorder.analyze(pcm)
                // A clip with no usable sound is not worth keeping.
                if (pcm.size / 2f / VoiceRecorder.SAMPLE_RATE < 1.5f) {
                    say("Clip bahut chhota tha, save nahi hua. Poori line bolo.")
                } else {
                    withContext(Dispatchers.IO) { samples.save(line, pcm) }
                    warningsByLine[line] = quality.warnings
                    if (quality.warnings.isNotEmpty()) say("Clip save hua, par dhyaan do: " + quality.warnings.joinToString(" "))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(e.message ?: "Recording fail ho gayi.")
            } finally {
                state.update { it.copy(recordingLine = null, level = 0f, clipping = false) }
                refresh()
            }
        }
    }

    /** Ends the recording and keeps what was said. */
    fun stopRecording() = recorder.requestStop()

    fun deleteClip(line: Int) {
        if (state.value.recordingLine != null) return
        stopPlayback()
        samples.delete(line)
        warningsByLine.remove(line)
        refresh()
    }

    fun playClip(line: Int) {
        if (job?.isActive == true) return
        stopPlayback()
        val pcm = samples.pcm(line) ?: return
        state.update { it.copy(playingLine = line) }
        playJob = viewModelScope.launch {
            val player = PcmPlayer(VoiceRecorder.SAMPLE_RATE)
            playback = player
            try {
                withContext(Dispatchers.IO) {
                    var offset = 0
                    while (offset < pcm.size) {
                        val n = minOf(8192, pcm.size - offset) and 1.inv()
                        if (n <= 0) break
                        player.write(pcm.copyOfRange(offset, offset + n), n)
                        offset += n
                    }
                    player.finish()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(e.message ?: "Clip chal nahi paya.")
            } finally {
                player.release()
                playback = null
                state.update { it.copy(playingLine = null) }
            }
        }
    }

    fun stopPlayback() {
        playback?.abort()
        preview.stop()
        playJob?.cancel()
        previewJob?.cancel()
        state.update { it.copy(playingLine = null, busy = if (it.busy == PREVIEW_BUSY) null else it.busy) }
    }

    /** Two quiet seconds to measure the room before the owner starts reading. */
    fun roomCheck() {
        if (working()) return
        if (!app.hasPermission(Manifest.permission.RECORD_AUDIO)) {
            state.update { it.copy(needsMicPermission = true) }
            return
        }
        app.requestStop()
        state.update { it.copy(busy = "2 second chup raho...", roomNote = null) }
        job = viewModelScope.launch {
            try {
                val pcm = recorder.record(2_000) { _, _ -> }
                val db = VoiceRecorder.averageDb(pcm)
                val note = when {
                    db > -45f -> "Kamra shor wala hai (${db.toInt()} dB). Kisi shaant kamre mein jao, pankha/TV band karo."
                    db > -55f -> "Thoda shor hai (${db.toInt()} dB). Chalega, par shaant jagah behtar hai."
                    else -> "Kamra shaant hai (${db.toInt()} dB). Record kar sakte ho."
                }
                state.update { it.copy(roomNote = note) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(e.message ?: "Room check fail ho gaya.")
            } finally {
                state.update { it.copy(busy = null) }
            }
        }
    }

    // ---------------------------------------------------------------- the cloned voice

    fun createVoice() {
        if (working()) return
        val s = settings.value
        val key = app.settings.voiceKeyFor(s)
        val files = samples.files()
        val total = state.value.totalSeconds
        when {
            !s.voiceConsent -> return say("Pehle consent box tick karo.")
            key.isBlank() -> return say("Pehle ElevenLabs API key daalo.")
            total < MIN_TOTAL_SECONDS -> return say("Kam se kam ${MIN_TOTAL_SECONDS.toInt()} second record karo. Abhi ${total.toInt()} second hai.")
        }
        val oldId = s.cloneVoiceId
        state.update { it.copy(busy = "Samples upload ho rahe hain, 1-2 minute lag sakte hain...", message = null) }
        job = viewModelScope.launch {
            try {
                val created = app.voiceProvider.createVoice(key, "My Assistant - owner voice", files)
                app.settings.update { it.copy(cloneVoiceId = created.voiceId, useClonedVoice = true) }
                app.voiceCache.clear() // phrases of an older voice must not be played in the new one
                // Replace, do not pile up: the old voice is removed once the new one exists.
                if (oldId.isNotBlank() && oldId != created.voiceId) {
                    runCatching { app.voiceProvider.deleteVoice(key, oldId) }
                }
                say("Awaaz ban gayi. Neeche 'Sunke dekho' dabao." + (created.note?.let { " $it" } ?: ""))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(e.message ?: "Voice nahi ban payi.")
            } finally {
                state.update { it.copy(busy = null) }
                refresh()
            }
        }
    }

    /** Speaks a sample in the cloned voice only. No fallback here: a failure must be visible. */
    fun previewVoice(text: String) {
        if (working()) return
        val s = settings.value
        val key = app.settings.voiceKeyFor(s)
        when {
            s.cloneVoiceId.isBlank() -> return say("Abhi koi clone awaaz nahi hai.")
            key.isBlank() -> return say("ElevenLabs API key daalo.")
            text.isBlank() -> return
        }
        app.requestStop()
        state.update { it.copy(busy = PREVIEW_BUSY, message = null) }
        previewJob = viewModelScope.launch {
            try {
                preview.speak(key, s.cloneVoiceId, text.trim(), VoiceTuning(s.voiceModel, s.voiceStability, s.voiceSimilarity))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(e.message ?: "Awaaz nahi chali.")
            } finally {
                state.update { it.copy(busy = null) }
                refresh()
            }
        }
    }

    fun clearCache() {
        app.voiceCache.clear()
        refresh()
    }

    /**
     * One button: local samples and cached audio are deleted first, then the voice at the provider.
     * If the provider cannot be reached the voice id is kept, so the owner can press the button again.
     */
    fun deleteEverything() {
        if (state.value.recordingLine != null) return
        job?.cancel()
        stopPlayback()
        val s = settings.value
        val key = app.settings.voiceKeyFor(s)
        state.update { it.copy(busy = "Delete ho raha hai...", message = null) }
        job = viewModelScope.launch {
            var remote = "Phone se samples aur cache delete ho gaye."
            try {
                withContext(Dispatchers.IO) {
                    samples.deleteAll()
                    app.voiceCache.clear()
                }
                warningsByLine.clear()
                var cleared = s.cloneVoiceId.isBlank()
                if (!cleared) {
                    if (key.isBlank()) {
                        remote += " ElevenLabs wali voice abhi baaki hai: API key daalkar ye button dobara dabao."
                    } else {
                        try {
                            app.voiceProvider.deleteVoice(key, s.cloneVoiceId)
                            cleared = true
                            remote += " ElevenLabs se voice bhi delete ho gayi."
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            remote += " ElevenLabs se voice delete nahi hui (${e.message}). Net check karke dobara dabao, ya elevenlabs.io par Voices se hata do."
                        }
                    }
                }
                app.settings.update {
                    it.copy(
                        useClonedVoice = if (cleared) it.useClonedVoice else false,
                        cloneVoiceId = if (cleared) "" else it.cloneVoiceId,
                        voiceConsent = false
                    )
                }
                say(remote)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(e.message ?: "Delete mein dikkat aayi.")
            } finally {
                state.update { it.copy(busy = null) }
                refresh()
            }
        }
    }

    /** Called when the screen is left or the app goes to the background: a recording must not continue unseen. */
    fun onLeave() {
        if (state.value.recordingLine != null) recorder.requestStop()
        else stopPlayback()
    }

    private fun say(text: String) = state.update { it.copy(message = text) }

    override fun onCleared() {
        job?.cancel()
        playJob?.cancel()
        previewJob?.cancel()
        playback?.abort()
        preview.stop()
    }

    private companion object {
        const val PREVIEW_BUSY = "Awaaz ban rahi hai..."
    }
}
