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
import com.myassistant.data.Lang
import com.myassistant.data.ReplyLanguage
import com.myassistant.data.Settings
import com.myassistant.device.Device
import com.myassistant.visual.AssistantVisual
import com.myassistant.visual.ToolStatus
import com.myassistant.visual.VisualState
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
    IDLE("Tap to speak"),
    LISTENING("Listening…"),
    THINKING("Thinking…"),
    SPEAKING("Speaking…"),
    CONFIRMING("Yes or no?")
}

data class Entry(
    val command: String,
    val reply: String,
    val actions: List<String>,
    /** When the reply arrived. The newest reply is typed out on screen only for a moment after this. */
    val at: Long = System.currentTimeMillis()
)

data class HomeState(
    val status: Status = Status.IDLE,
    val partial: String = "",
    val question: String? = null,
    val entries: List<Entry> = emptyList(),
    /** Set when the cloned voice could not be used and the phone's voice spoke instead. */
    val voiceNote: String? = null
)

private const val MAX_FOLLOW_UPS = 5
private val END_WORDS = setOf("bye", "ok bye", "बाय", "bas", "bas karo", "stop", "band karo", "ruko", "that's all", "बस", "बस करो", "बंद करो", "रुको")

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
    private val tools = Tools(phone, ContactActions(app), CallActions(app, phone), SmsActions(app), ui, device, confirmer, com.myassistant.agent.Web(app))
    /** The colourful assistant screen. It lives in App so it also works before this screen exists. */
    val visual: AssistantVisual = app.visual
    private val history = ChatHistory(File(application.filesDir, "history.json"))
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

    /** True from the moment a command starts until it is completely finished (also after STOP). */
    val active = MutableStateFlow(false)
    private val stopper: () -> Unit = { stop() }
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
                        Pair(false, "This is not a .ppn file.")
                    } else {
                        val temp = File(app.filesDir, "wake.ppn.tmp")
                        val input = resolver.openInputStream(uri) ?: throw IllegalStateException("could not open the file")
                        input.use { source -> temp.outputStream().use { out -> source.copyTo(out) } }
                        if (temp.length() == 0L || temp.length() > 1_000_000L) {
                            temp.delete()
                            Pair(false, "Invalid file size.")
                        } else {
                            val dest = WakeService.keywordFile(app)
                            dest.delete()
                            temp.renameTo(dest)
                            Pair(true, "Wake word file saved: $name. Tap Save.")
                        }
                    }
                } catch (e: Exception) {
                    Pair(false, "Could not read the file: ${e.message}")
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
        testResults.update { it + (provider.name to "Testing...") }
        viewModelScope.launch {
            val result = try {
                if (key.isBlank() && !settings.value.serverMode) {
                    "Enter a key first."
                } else {
                    val body = JSONObject()
                        .put("model", model.trim().ifEmpty { provider.defaultModel })
                        .put("max_tokens", 16)
                        .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Say OK")))
                    openAiClient.send(provider.baseUrl!!, key.trim(), body)
                    "OK, key and model work."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.message ?: "Failed."
            }
            testResults.update { it + (provider.name to result) }
        }
    }

    fun voiceChoices(): List<VoiceChoice> = speaker.voiceChoices()

    /** Plays a sample with the voice, speed and pitch currently chosen on the Settings screen. */
    fun testVoice(voice: String, rate: Float, pitch: Float) {
        speaker.stop()
        speaker.configure(voice, rate, pitch)
        speaker.speak("Hello, I am your assistant.")
    }

    fun save(settings: Settings) {
        viewModelScope.launch { app.settings.save(settings) }
    }

    /** Changes the newest stored settings (not a stale copy), so other screens' changes are not overwritten. */
    fun update(change: (Settings) -> Settings) {
        viewModelScope.launch { app.settings.update(change) }
    }

    /** Settings > Look > Preview: every state for two seconds, using the look currently on the Settings screen. */
    fun previewVisual(look: Settings) {
        visual.applyLook(look)
        visual.preview { visual.applyLook(app.latestSettings) }
    }

    init {
        app.stopHandler = stopper
        tools.onToolStart = { name -> visual.setStatusLine(tools.narration.ifEmpty { ToolStatus.line(name) }) }
        claudeClient.routeProvider = { app.serverRoute() }
        openAiClient.routeProvider = { app.serverRoute() }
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
        visual.cancelPreview()
        beginTask()
        job = viewModelScope.launch {
            var command = typed.orEmpty()
            val actions = mutableListOf<String>()
            try {
                val current = app.settings.settings.first()
                if (!current.enabled) return@launch say("", "Mevora is off. Turn it on in Settings.", actions)
                var followUps = 0
                var lastReply = ""
                while (true) {
                    if (typed == null) {
                        state.update { it.copy(status = Status.LISTENING, partial = "") }
                        visual.setState(VisualState.LISTENING)
                        // On a follow-up the last reply stays in the bubble until new words arrive.
                        visual.setText(lastReply)
                        visual.setStatusLine(if (followUps > 0) "Say the next thing, or 'bye'" else "")
                        command = try {
                            speech.listen(
                                current.speechLocale,
                                onPartial = { text ->
                                    state.update { it.copy(partial = Lang.roman(text)) }
                                    visual.setText(Lang.roman(text))
                                },
                                onLevel = { visual.setLevel(it) }
                            )
                        } catch (e: SpeechException) {
                            // Silence after a follow-up question just ends the conversation.
                            if (followUps > 0) {
                                showResultCard(lastReply)
                                break
                            } else throw e
                        }
                        if (followUps > 0 && command.trim().trim('.', '!', '।').lowercase() in END_WORDS) {
                            showResultCard(lastReply)
                            break
                        }
                    }
                    actions.clear()
                    Lang.detect(command, current.replyLanguage)
                    tools.callStarted = false
                    ui.newCommand(current)
                    tools.disabled = SkillCatalog.disabledTools(current.disabledSkills)
                    state.update { it.copy(status = Status.THINKING, partial = Lang.roman(command)) }
                    visual.setLevel(0f)
                    visual.setState(VisualState.THINKING)
                    visual.setText(Lang.roman(command))
                    visual.setStatusLine("Thinking…")
                    // A macro is matched on the exact phrase and then run by the AI with the usual confirmations.
                    val macro = if ("macros" in current.disabledSkills) null
                    else withContext(Dispatchers.IO) { device.memory.macroFor(command) }
                    val reply = if (macro != null) {
                        if (agent.usable(current).isEmpty()) {
                            "Add an API key in Settings to run macros."
                        } else {
                            agent.run(
                                "Run my macro '${macro.trigger}'. Do these steps in order: ${macro.steps}",
                                current, ui.foregroundApp()
                            ) { actions.add(it) }
                        }
                    } else fastPath.tryHandle(command) { actions.add(it) }
                        ?: if (agent.usable(current).isEmpty()) {
                            "I did not understand. Add an API key in Settings."
                        } else {
                            agent.run(command, current, ui.foregroundApp()) { actions.add(it) }
                        }
                    if (tools.callStarted) {
                        record(command, reply, actions)
                        break
                    }
                    AssistantAccessibilityService.instance?.hideOverlay()
                    say(command, reply, actions)
                    // After a spoken command keep listening, until "bas", silence or the limit.
                    if (typed != null || followUps++ >= MAX_FOLLOW_UPS) break
                    lastReply = Lang.roman(reply)
                    delay(300)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                visual.flashError()
                say(command, e.message ?: "Something went wrong.", actions)
            }
            state.update { it.copy(status = Status.IDLE, partial = "") }
        }
        job?.invokeOnCompletion { cause -> if (cause == null) endTask() }
    }

    /** Brings the finished reply back as the card with "Open chat". */
    private fun showResultCard(reply: String) {
        visual.setState(VisualState.SPEAKING)
        visual.setText(reply)
        visual.setState(VisualState.IDLE)
    }

    private fun beginTask() {
        active.value = true
        app.taskActive = true
        if (app.hasPermission(Manifest.permission.RECORD_AUDIO)) {
            runCatching { app.startService(Intent(app, TaskService::class.java)) }
        }
    }

    private fun endTask() {
        active.value = false
        app.taskActive = false
        visual.reset()
        AssistantAccessibilityService.instance?.hideOverlay()
        app.stopService(Intent(app, TaskService::class.java))
    }

    private fun record(command: String, reply: String, actions: List<String>) {
        if (command.isNotBlank() || actions.isNotEmpty()) {
            val copy = actions.toList()
            viewModelScope.launch(Dispatchers.IO) { runCatching { app.actionLog.add(Lang.roman(command), copy, Lang.roman(reply)) } }
        }
        state.update {
            it.copy(
                status = Status.IDLE,
                partial = "",
                entries = (listOf(Entry(Lang.roman(command), Lang.roman(reply), actions.toList())) + it.entries).take(30)
            )
        }
    }

    private suspend fun say(command: String, reply: String, actions: List<String>) {
        record(command, reply, actions)
        state.update { it.copy(status = Status.SPEAKING) }
        visual.setState(VisualState.SPEAKING)
        visual.setText(Lang.roman(reply))
        visual.setStatusLine("")
        coroutineScope {
            // The glow follows the audio that is playing; the phone's own voice cannot be measured, so it moves gently.
            val meter = launch {
                while (isActive) {
                    val l = voice.level()
                    if (l < 0f) {
                        visual.setFakeLevel(true)
                    } else {
                        visual.setFakeLevel(false)
                        visual.setLevel(l)
                    }
                    delay(33)
                }
            }
            try {
                voice.speakAndWait(reply)
            } finally {
                meter.cancel()
            }
        }
        visual.setState(VisualState.IDLE)
        state.update { it.copy(status = Status.IDLE, voiceNote = voice.lastNote) }
    }

    /**
     * The gate in front of calls and messages. It runs in the app, so the model cannot skip it.
     * Accepts a spoken or tapped answer; silence for 90 seconds after the question means no.
     */
    private suspend fun confirm(hindi: String, english: String): Boolean = coroutineScope {
        val current = app.settings.settings.first()
        val question = Lang.pick(hindi, english)
        val result = CompletableDeferred<Boolean>()
        answer = result
        state.update { it.copy(status = Status.CONFIRMING, question = Lang.roman(question), partial = "") }
        visual.showQuestion(Lang.roman(question), { answer(true) }, { answer(false) })
        val speaking = launch { voice.speakAndWait(question) }
        // A tap on Haan or Nahi while the question is still being read out stops the reading at once.
        val watcher = launch {
            result.await()
            speaking.cancel()
        }
        val listening = launch {
            speaking.join()
            if (result.isCompleted) return@launch
            delay(300)
            // A few tries: an unclear answer is not a yes, and the buttons stay on screen meanwhile.
            repeat(3) {
                if (result.isCompleted) return@launch
                try {
                    val heard = speech.listen(
                        current.speechLocale,
                        onPartial = { text -> state.update { it.copy(partial = Lang.roman(text)) } },
                        onLevel = { visual.setLevel(it) }
                    )
                    when (Confirmation.parse(heard)) {
                        Confirmation.Answer.YES -> { result.complete(true); return@launch }
                        Confirmation.Answer.NO -> { result.complete(false); return@launch }
                        Confirmation.Answer.UNCLEAR -> Unit
                    }
                } catch (e: SpeechException) {
                    // Nothing heard: the buttons are still on screen.
                }
            }
        }
        try {
            speaking.join()
            withTimeoutOrNull(90_000) { result.await() } ?: false
        } finally {
            watcher.cancel()
            speaking.cancel()
            listening.cancel()
            voice.stop()
            answer = null
            // After STOP this block still runs; do not leave the screen looking busy.
            val alive = isActive
            visual.endQuestion(if (alive) VisualState.THINKING else VisualState.IDLE)
            state.update { it.copy(status = if (alive) Status.THINKING else Status.IDLE, question = null, partial = "") }
        }
    }

    /** Hard stop: cancels listening, the API call, further tool steps and speech. */
    fun stop() {
        job?.cancel()
        job = null
        voice.stop()
        endTask()
        state.update { it.copy(status = Status.IDLE, partial = "", question = null) }
        visual.flashError()
    }

    fun clearLog() {
        history.clear()
        state.update { it.copy(entries = emptyList()) }
    }

    override fun onCleared() {
        if (app.stopHandler === stopper) app.stopHandler = null
        endTask()
        voice.stop()
        speaker.shutdown()
    }
}
