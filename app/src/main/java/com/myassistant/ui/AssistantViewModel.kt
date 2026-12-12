package com.myassistant.ui

import android.Manifest
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.myassistant.App
import com.myassistant.TaskService
import com.myassistant.actions.hasPermission
import com.myassistant.control.ActionCaps
import com.myassistant.control.AssistantAccessibilityService
import com.myassistant.control.UiController
import com.myassistant.actions.CallActions
import com.myassistant.actions.Confirmation
import com.myassistant.actions.ContactActions
import com.myassistant.actions.PhoneActions
import com.myassistant.actions.SmsActions
import com.myassistant.agent.AgentLoop
import com.myassistant.agent.ChatHistory
import com.myassistant.agent.ClaudeClient
import com.myassistant.agent.ClaudeRoute
import com.myassistant.agent.Confirmer
import com.myassistant.agent.FailoverAgent
import com.myassistant.agent.FastPath
import com.myassistant.agent.OpenAiAgentLoop
import com.myassistant.agent.OpenAiClient
import com.myassistant.agent.SkillCatalog
import com.myassistant.agent.Tools
import com.myassistant.data.Provider
import com.myassistant.data.ReplyLanguage
import com.myassistant.data.Settings
import com.myassistant.device.Device
import com.myassistant.voice.VoiceChoice
import com.myassistant.wake.WakeService
import org.json.JSONArray
import org.json.JSONObject
import com.myassistant.voice.Speaker
import com.myassistant.voice.VoiceEngine
import com.myassistant.voice.SpeechException
import com.myassistant.voice.SpeechInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class Status(val label: String) {
    IDLE("Tap karke bolo"),
    LISTENING("Sun raha hoon…"),
    THINKING("Soch raha hoon…"),
    SPEAKING("Bol raha hoon…"),
    CONFIRMING("Haan ya nahi?")
}

data class Entry(val command: String, val reply: String, val actions: List<String>)

data class HomeState(
    val status: Status = Status.IDLE,
    val partial: String = "",
    val question: String? = null,
    val entries: List<Entry> = emptyList(),
    /** Set when the cloned voice could not be used and the phone's voice spoke instead. */
    val voiceNote: String? = null
)

private const val MAX_FOLLOW_UPS = 2

class AssistantViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as App
    private val speech = SpeechInput(app)
    private val speaker = Speaker(app)
    private val voice = VoiceEngine(app.settings, speaker, app.voiceProvider, app.voiceCache)
    private val phone = PhoneActions(app)
    private val confirmer = Confirmer { hindi, english -> confirm(hindi, english) }
    private val ui = UiController(app, phone, ActionCaps(app), confirmer)
    /** Memory, macros, reminders, calendar and phone toggles. The Skills screen reads and edits these too. */
    val device = Device(app, phone)
    private val tools = Tools(phone, ContactActions(app), CallActions(app, phone), SmsActions(app), ui, device, confirmer)
    private val history = ChatHistory()
    private val claudeClient = ClaudeClient()
    private val openAiClient = OpenAiClient()
    private val claudeLoop = AgentLoop(claudeClient, tools, history)
    private val agent = FailoverAgent(
        app.settings,
        claudeLoop,
        OpenAiAgentLoop(openAiClient, tools, history) { claudeLoop.systemPrompt(it) }
    )
    private val fastPath = FastPath(tools)
    private var job: Job? = null
    private var answer: CompletableDeferred<Boolean>? = null

    val state = MutableStateFlow(HomeState())
    val settings: StateFlow<Settings> =
        app.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, Settings())

    val testResults = MutableStateFlow<Map<String, String>>(emptyMap())

    fun key(provider: Provider): String = app.settings.key(provider)

    fun setKey(provider: Provider, value: String) = app.settings.setKey(provider, value)

    fun wakeKey(): String = app.settings.wakeKey()

    fun setWakeKey(value: String) {
        app.settings.setWakeKey(value)
        WakeService.refresh()
    }

    fun proxyToken(): String = app.settings.proxyToken()

    fun setProxyToken(value: String) = app.settings.setProxyToken(value)

    /** Starts or stops background listening to match Settings. Safe to call often. */
    fun ensureWake() {
        viewModelScope.launch {
            val current = app.settings.settings.first()
            if (current.wakeEnabled && app.hasPermission(Manifest.permission.RECORD_AUDIO)) WakeService.start(app)
            else if (WakeService.running) WakeService.stop(app)
        }
    }

    /** Copies a Porcupine .ppn file chosen by the owner into the app's private storage. */
    fun importWakeWord(uri: Uri, done: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            val result: Pair<Boolean, String> = withContext(Dispatchers.IO) {
                try {
                    val resolver = app.contentResolver
                    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                        .orEmpty()
                    if (!name.endsWith(".ppn", ignoreCase = true)) {
                        Pair(false, "Ye .ppn file nahi hai.")
                    } else {
                        val temp = File(app.filesDir, "wake.ppn.tmp")
                        val input = resolver.openInputStream(uri) ?: throw IllegalStateException("file khuli nahi")
                        input.use { source -> temp.outputStream().use { out -> source.copyTo(out) } }
                        if (temp.length() == 0L || temp.length() > 1_000_000L) {
                            temp.delete()
                            Pair(false, "File ka size galat hai.")
                        } else {
                            val dest = WakeService.keywordFile(app)
                            dest.delete()
                            temp.renameTo(dest)
                            Pair(true, "Wake word file save ho gayi: $name. Save dabao.")
                        }
                    }
                } catch (e: Exception) {
                    Pair(false, "File nahi padh paaye: ${e.message}")
                }
            }
            done(result.first, result.second)
        }
    }

    fun removeWakeWord() {
        viewModelScope.launch(Dispatchers.IO) { WakeService.keywordFile(app).delete() }
    }

    /** Sends one tiny request to check the key and the model name. It does not test tool calling. */
    fun testProvider(provider: Provider, key: String, model: String) {
        testResults.update { it + (provider.name to "Test ho raha hai...") }
        viewModelScope.launch {
            val result = try {
                if (key.isBlank() && !(provider == Provider.CLAUDE && settings.value.proxyEnabled)) {
                    "Pehle key daalo."
                } else {
                    val body = JSONObject()
                        .put("model", model.trim().ifEmpty { provider.defaultModel })
                        .put("max_tokens", 16)
                        .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Say OK")))
                    if (provider == Provider.CLAUDE) claudeClient.send(key.trim(), body)
                    else openAiClient.send(provider.baseUrl!!, key.trim(), body)
                    "OK, key aur model chal rahe hain."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.message ?: "Fail ho gaya."
            }
            testResults.update { it + (provider.name to result) }
        }
    }

    fun voiceChoices(): List<VoiceChoice> = speaker.voiceChoices()

    /** Plays a sample with the voice, speed and pitch currently chosen on the Settings screen. */
    fun testVoice(voice: String, rate: Float, pitch: Float) {
        speaker.stop()
        speaker.configure(voice, rate, pitch)
        speaker.speak("नमस्ते, मैं आपका असिस्टेंट हूँ।")
    }

    fun save(settings: Settings) {
        viewModelScope.launch { app.settings.save(settings) }
    }

    /** Changes only some fields, on top of what is stored right now (not on a possibly old copy). */
    fun update(change: (Settings) -> Settings) {
        viewModelScope.launch { app.settings.update(change) }
    }

    init {
        app.stopHandler = { stop() }
        claudeClient.routeProvider = {
            val s = settings.value
            if (s.proxyEnabled && s.proxyUrl.isNotBlank()) ClaudeRoute(s.proxyUrl.trim(), app.settings.proxyToken()) else null
        }
        viewModelScope.launch {
            app.settings.settings.map { it.wakeEnabled }.distinctUntilChanged().collect { ensureWake() }
        }
        viewModelScope.launch {
            settings.collect { speaker.configure(it.ttsVoice, it.ttsRate, it.ttsPitch) }
        }
    }

    fun listen() = startCommand(null)

    fun submit(text: String) {
        if (text.isNotBlank()) startCommand(text.trim())
    }

    /** Buttons on the confirmation dialog. */
    fun answer(yes: Boolean) {
        answer?.complete(yes)
    }

    private fun startCommand(typed: String?) {
        if (job?.isActive == true) return
        voice.stop()
        beginTask()
        job = viewModelScope.launch {
            var command = typed.orEmpty()
            val actions = mutableListOf<String>()
            try {
                val current = app.settings.settings.first()
                if (!current.enabled) return@launch say("", "Assistant band hai. Settings mein on karo.", actions)
                var followUps = 0
                while (true) {
                    if (typed == null) {
                        state.update { it.copy(status = Status.LISTENING, partial = "") }
                        command = try {
                            speech.listen(current.speechLocale) { text -> state.update { it.copy(partial = text) } }
                        } catch (e: SpeechException) {
                            // Silence after a follow-up question just ends the conversation.
                            if (followUps > 0) break else throw e
                        }
                    }
                    actions.clear()
                    tools.callStarted = false
                    ui.newCommand(current)
                    tools.disabled = SkillCatalog.disabledTools(current.disabledSkills)
                    state.update { it.copy(status = Status.THINKING, partial = command) }
                    // A macro is matched on the exact phrase and then run by the AI with the usual confirmations.
                    val macro = if ("macros" in current.disabledSkills) null
                    else withContext(Dispatchers.IO) { device.memory.macroFor(command) }
                    val reply = if (macro != null) {
                        if (agent.usable(current).isEmpty()) {
                            "Macro chalane ke liye Settings mein AI key daalo."
                        } else {
                            agent.run(
                                "Run my macro '${macro.trigger}'. Do these steps in order: ${macro.steps}",
                                current, ui.foregroundApp()
                            ) { actions.add(it) }
                        }
                    } else fastPath.tryHandle(command) { actions.add(it) }
                        ?: if (agent.usable(current).isEmpty()) {
                            "Ye command samajh nahi aaya. Har tarah ke command ke liye Settings mein AI key daalo."
                        } else {
                            agent.run(command, current, ui.foregroundApp()) { actions.add(it) }
                        }
                    if (tools.callStarted) {
                        record(command, reply, actions)
                        break
                    }
                    AssistantAccessibilityService.instance?.hideOverlay()
                    say(command, reply, actions)
                    // If the assistant asked something ("Kaunsa Rahul?"), listen for the answer.
                    if (typed != null || !reply.trim().endsWith("?") || followUps++ >= MAX_FOLLOW_UPS) break
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(command, e.message ?: "Kuch galat ho gaya.", actions)
            }
            state.update { it.copy(status = Status.IDLE, partial = "") }
        }
        job?.invokeOnCompletion { cause -> if (cause == null) endTask() }
    }

    private fun beginTask() {
        app.taskActive = true
        if (app.hasPermission(Manifest.permission.RECORD_AUDIO)) {
            runCatching { app.startService(Intent(app, TaskService::class.java)) }
        }
    }

    private fun endTask() {
        app.taskActive = false
        AssistantAccessibilityService.instance?.hideOverlay()
        app.stopService(Intent(app, TaskService::class.java))
    }

    private fun record(command: String, reply: String, actions: List<String>) {
        if (command.isNotBlank() || actions.isNotEmpty()) {
            val copy = actions.toList()
            viewModelScope.launch(Dispatchers.IO) { runCatching { app.actionLog.add(command, copy, reply) } }
        }
        state.update {
            it.copy(
                status = Status.IDLE,
                partial = "",
                entries = (listOf(Entry(command, reply, actions.toList())) + it.entries).take(30)
            )
        }
    }

    private suspend fun say(command: String, reply: String, actions: List<String>) {
        record(command, reply, actions)
        state.update { it.copy(status = Status.SPEAKING) }
        voice.speakAndWait(reply)
        state.update { it.copy(status = Status.IDLE, voiceNote = voice.lastNote) }
    }

    /**
     * The gate in front of calls and messages. It runs in the app, so the model cannot skip it.
     * Accepts a spoken or tapped answer; silence for 30 seconds after the question means no.
     */
    private suspend fun confirm(hindi: String, english: String): Boolean = coroutineScope {
        val current = app.settings.settings.first()
        val question = if (current.replyLanguage == ReplyLanguage.ENGLISH) english else hindi
        val result = CompletableDeferred<Boolean>()
        answer = result
        state.update { it.copy(status = Status.CONFIRMING, question = question, partial = "") }
        AssistantAccessibilityService.instance?.showOverlay(question) { answer(it) }
        voice.speakAndWait(question)
        val listening = launch {
            delay(300)
            try {
                val heard = speech.listen(current.speechLocale) { text -> state.update { it.copy(partial = text) } }
                when (Confirmation.parse(heard)) {
                    Confirmation.Answer.YES -> result.complete(true)
                    Confirmation.Answer.NO -> result.complete(false)
                    Confirmation.Answer.UNCLEAR -> Unit // Wait for a button.
                }
            } catch (e: SpeechException) {
                // Nothing heard: the buttons are still on screen.
            }
        }
        try {
            withTimeoutOrNull(30_000) { result.await() } ?: false
        } finally {
            listening.cancel()
            voice.stop()
            answer = null
            AssistantAccessibilityService.instance?.hideOverlay()
            // After STOP this block still runs; do not leave the screen looking busy.
            val next = if (isActive) Status.THINKING else Status.IDLE
            state.update { it.copy(status = next, question = null, partial = "") }
        }
    }

    /** Hard stop: cancels listening, the API call, further tool steps and speech. */
    fun stop() {
        job?.cancel()
        job = null
        voice.stop()
        endTask()
        state.update { it.copy(status = Status.IDLE, partial = "", question = null) }
    }

    fun clearLog() {
        history.clear()
        state.update { it.copy(entries = emptyList()) }
    }

    override fun onCleared() {
        app.stopHandler = null
        endTask()
        voice.stop()
        speaker.shutdown()
    }
}
