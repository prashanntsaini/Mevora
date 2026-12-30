package com.myassistant.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.myassistant.control.UiPolicy
import com.myassistant.data.GlowStyle
import com.myassistant.data.Provider
import com.myassistant.data.ReplyLanguage
import com.myassistant.data.Settings
import com.myassistant.data.VisualTheme
import com.myassistant.data.WakeEngineType
import com.myassistant.wake.VoskModel

private enum class Page(val title: String) {
    MAIN("Settings"),
    ASSISTANT("Assistant"),
    API_KEYS("API keys"),
    WAKE("Wake word"),
    VOICE("Voice and speech"),
    LOOK("Look"),
    SCREEN("Screen control"),
    PROXY("Server (keys)"),
    PRIVACY("Privacy")
}

private class SettingItem(
    val section: String,
    val icon: ImageVector,
    val title: String,
    val subtitle: String?,
    val value: String?,
    val keywords: String,
    val onClick: () -> Unit
)

/**
 * Settings in the style of Instagram's "Settings and activity": a search bar, small grey section titles,
 * one row per topic with an icon and an arrow. Each topic opens its own page (Wake word, API keys, ...).
 * Changes are saved when you leave a page or the app, so there is no Save button.
 */
@Composable
fun SettingsScreen(
    viewModel: AssistantViewModel,
    onBack: () -> Unit,
    onPermissions: () -> Unit,
    onVoice: () -> Unit,
    onSkills: () -> Unit,
    onLogs: () -> Unit
) {
    val saved by viewModel.settings.collectAsStateWithLifecycle()
    var draft by remember(saved) { mutableStateOf(saved) }
    val keys = remember { mutableStateMapOf<String, String>().apply { Provider.entries.forEach { put(it.name, viewModel.key(it)) } } }
    val testResults by viewModel.testResults.collectAsStateWithLifecycle()
    val initialWakeKey = remember { viewModel.wakeKey() }
    var wakeKey by remember { mutableStateOf(initialWakeKey) }
    var savedWakeKey by remember { mutableStateOf(initialWakeKey) }
    var proxyToken by remember { mutableStateOf(viewModel.proxyToken()) }
    var pageName by rememberSaveable { mutableStateOf(Page.MAIN.name) }
    var query by rememberSaveable { mutableStateOf("") }
    val page = Page.entries.firstOrNull { it.name == pageName } ?: Page.MAIN

    val commit: () -> Unit = {
        val edited = draft.copy(assistantName = draft.assistantName.trim().ifEmpty { "Jarvis" })
        Provider.entries.forEach { viewModel.setKey(it, keys[it.name].orEmpty()) }
        if (wakeKey != savedWakeKey) {
            viewModel.setWakeKey(wakeKey)
            savedWakeKey = wakeKey
        }
        viewModel.setProxyToken(proxyToken)
        // Merged into the newest stored settings, so what Voice Studio and Skills saved meanwhile is kept.
        viewModel.update { latest ->
            edited.copy(
                useClonedVoice = latest.useClonedVoice,
                cloneVoiceId = latest.cloneVoiceId,
                voiceConsent = latest.voiceConsent,
                voiceModel = latest.voiceModel,
                voiceStability = latest.voiceStability,
                voiceSimilarity = latest.voiceSimilarity,
                disabledSkills = latest.disabledSkills
            )
        }
    }
    val latestCommit by rememberUpdatedState(commit)
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { latestCommit() }
    DisposableEffect(Unit) { onDispose { latestCommit() } }

    BackHandler(enabled = page != Page.MAIN) {
        commit()
        pageName = Page.MAIN.name
    }

    fun open(target: Page) {
        pageName = target.name
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding()
            .imePadding()
    ) {
        PageHeader(page.title) {
            if (page == Page.MAIN) {
                onBack()
            } else {
                commit()
                pageName = Page.MAIN.name
            }
        }
        if (page == Page.MAIN) {
            val addedKeys = Provider.entries.count { keys[it.name].orEmpty().isNotBlank() }
            val items = listOf(
                SettingItem(
                    "Your assistant", Icons.Default.Person, "Assistant", "Name, personality, language",
                    draft.assistantName, "name personality language hindi english naam bhasha",
                ) { open(Page.ASSISTANT) },
                SettingItem(
                    "Your assistant", Icons.Default.Lock, "API keys", "Gemini, Groq, OpenRouter",
                    (if (draft.serverMode) "On server" else "$addedKeys added"), "api key keys gemini groq openrouter claude chatgpt model ai provider",
                ) { open(Page.API_KEYS) },
                SettingItem(
                    "Your assistant", Icons.Default.Notifications, "Wake word", "Wake it by saying \"Jarvis\"",
                    if (draft.wakeEnabled) "On" else "Off", "wake word vosk offline picovoice porcupine access key ppn hey jarvis",
                ) { open(Page.WAKE) },
                SettingItem(
                    "Your assistant", Icons.Default.Face, "Voice and speech", "Voice, speed, pitch",
                    null, "voice awaaz speed pitch tts clone elevenlabs studio",
                ) { open(Page.VOICE) },
                SettingItem(
                    "How you use ${draft.assistantName}", Icons.Default.Build, "Skills", "Notes, macros, reminders",
                    null, "skills notes macros reminders yaaddasht",
                ) { onSkills() },
                SettingItem(
                    "How you use ${draft.assistantName}", Icons.Default.Menu, "Action log", "What was heard, done and said",
                    null, "log history action itihas",
                ) { onLogs() },
                SettingItem(
                    "How you use ${draft.assistantName}", Icons.Default.CheckCircle, "Permissions", "Mic, contacts, overlay, accessibility",
                    null, "permissions wizard mic contacts overlay accessibility",
                ) { onPermissions() },
                SettingItem(
                    "Look and control", Icons.Default.Star, "Look", "Glow, card, theme",
                    null, "look glow card theme animation orb",
                ) { open(Page.LOOK) },
                SettingItem(
                    "Look and control", Icons.Default.Settings, "Screen control", "Apps where it can tap and type",
                    "${draft.allowedApps.size} apps", "screen control apps allowed accessibility dm follow limit cap",
                ) { open(Page.SCREEN) },
                SettingItem(
                    "Advanced", Icons.Default.Share, "Server (keys)", "All keys on the Render server, none on the phone",
                    if (draft.proxyEnabled) "On" else "Off", "claude proxy server render token",
                ) { open(Page.PROXY) },
                SettingItem(
                    "Advanced", Icons.Default.Info, "Privacy", "Where your data goes",
                    null, "privacy data gopniyata",
                ) { open(Page.PRIVACY) }
            )
            MainPage(items, query) { query = it }
        } else {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (page) {
                    Page.ASSISTANT -> AssistantPage(draft) { draft = it }
                    Page.API_KEYS -> ApiKeysPage(draft, keys, testResults, viewModel) { draft = it }
                    Page.WAKE -> WakePage(draft, wakeKey, { wakeKey = it }, viewModel) { draft = it }
                    Page.VOICE -> VoicePage(draft, viewModel, onVoice) { draft = it }
                    Page.LOOK -> LookPage(draft, viewModel) { draft = it }
                    Page.SCREEN -> ScreenPage(draft) { draft = it }
                    Page.PROXY -> ProxyPage(draft, proxyToken, { proxyToken = it }) { draft = it }
                    Page.PRIVACY -> PrivacyPage()
                    Page.MAIN -> Unit
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

// ---- Instagram-style building blocks ----

@Composable
private fun PageHeader(title: String, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
        }
        Spacer(Modifier.width(8.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun MainPage(items: List<SettingItem>, query: String, onQuery: (String) -> Unit) {
    val q = query.trim().lowercase()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TextField(
            value = query,
            onValueChange = onQuery,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            placeholder = { Text("Search") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent
            )
        )
        if (q.isEmpty()) {
            val sections = items.map { it.section }.distinct()
            sections.forEachIndexed { index, section ->
                if (index > 0) SectionBar()
                SectionHeader(section)
                items.filter { it.section == section }.forEach { item ->
                    SettingsRow(item.icon, item.title, item.subtitle, item.value, item.onClick)
                }
            }
        } else {
            val hits = items.filter {
                it.title.lowercase().contains(q) || it.keywords.contains(q) || it.subtitle.orEmpty().lowercase().contains(q)
            }
            SectionHeader("Results")
            if (hits.isEmpty()) {
                Text(
                    "Nothing found.",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            hits.forEach { SettingsRow(it.icon, it.title, it.subtitle, it.value, it.onClick) }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/** The thick bar between two sections. */
@Composable
private fun SectionBar() {
    Box(Modifier.fillMaxWidth().height(8.dp).background(MaterialTheme.colorScheme.surfaceContainer))
}

@Composable
private fun SettingsRow(icon: ImageVector, title: String, subtitle: String?, value: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(26.dp))
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (value != null) {
            Text(
                value,
                modifier = Modifier.padding(start = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
        Spacer(Modifier.width(4.dp))
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
}

// ---- The pages ----

@Composable
private fun AssistantPage(draft: Settings, onChange: (Settings) -> Unit) {
    SwitchRow("Assistant on", "No commands will run while off", draft.enabled) { onChange(draft.copy(enabled = it)) }
    Field("Assistant name", draft.assistantName) { onChange(draft.copy(assistantName = it)) }
    Field("Personality", draft.personality) { onChange(draft.copy(personality = it)) }
    Label("Reply language")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ReplyLanguage.entries.forEach { language ->
            FilterChip(
                selected = draft.replyLanguage == language,
                onClick = { onChange(draft.copy(replyLanguage = language)) },
                label = { Text(language.label) }
            )
        }
    }
    Label("I speak (speech recognition)")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("hi-IN" to "Hindi / Hinglish", "en-IN" to "English").forEach { (locale, label) ->
            FilterChip(
                selected = draft.speechLocale == locale,
                onClick = { onChange(draft.copy(speechLocale = locale)) },
                label = { Text(label) }
            )
        }
    }
}

private fun moved(order: List<Provider>, index: Int, delta: Int): List<String> {
    val list = order.map { it.name }.toMutableList()
    val target = index + delta
    if (target !in list.indices) return list
    val item = list.removeAt(index)
    list.add(target, item)
    return list
}

@Composable
private fun ApiKeysPage(
    draft: Settings,
    keys: MutableMap<String, String>,
    testResults: Map<String, String>,
    viewModel: AssistantViewModel,
    onChange: (Settings) -> Unit
) {
    if (draft.serverMode) {
        Hint(
            "Server mode is on: all keys are on your Render server, none on the phone. " +
                "When a key hits its limit, the server uses the next key and keeps the conversation memory. " +
                "Here you only change model order, model ID and on/off. Test checks through the server."
        )
    } else {
        Hint(
            "The top one is tried first. On a limit or bad key, the next one takes over automatically. " +
                "Models without a key are skipped. Keys are stored encrypted on the phone."
        )
    }
    val ordered = draft.orderedProviders()
    ordered.forEachIndexed { index, provider ->
        ProviderCard(
            provider = provider,
            enabled = provider.name !in draft.disabledProviders,
            key = keys[provider.name].orEmpty(),
            showKey = !draft.serverMode,
            model = draft.modelFor(provider),
            testResult = testResults[provider.name],
            canMoveUp = index > 0,
            canMoveDown = index < ordered.lastIndex,
            onEnabled = { on ->
                onChange(
                    draft.copy(
                        disabledProviders = if (on) draft.disabledProviders - provider.name else draft.disabledProviders + provider.name
                    )
                )
            },
            onKey = { keys[provider.name] = it },
            onModel = { onChange(draft.withModel(provider, it)) },
            onMove = { delta -> onChange(draft.copy(providerOrder = moved(ordered, index, delta))) },
            onTest = { viewModel.testProvider(provider, keys[provider.name].orEmpty(), draft.modelFor(provider)) }
        )
    }
}

@Composable
private fun ProviderCard(
    provider: Provider,
    enabled: Boolean,
    key: String,
    showKey: Boolean,
    model: String,
    testResult: String?,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onEnabled: (Boolean) -> Unit,
    onKey: (String) -> Unit,
    onModel: (String) -> Unit,
    onMove: (Int) -> Unit,
    onTest: () -> Unit
) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(provider.label, style = MaterialTheme.typography.titleMedium)
                Switch(checked = enabled, onCheckedChange = onEnabled)
            }
            if (showKey) {
                Hint("Get a key here: ${provider.keyPage}")
                OutlinedTextField(
                    value = key,
                    onValueChange = onKey,
                    label = { Text("API key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            OutlinedTextField(
                value = model,
                onValueChange = onModel,
                label = { Text("Model") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = onTest) { Text("Test") }
                TextButton(onClick = { onMove(-1) }, enabled = canMoveUp) { Text("Upar") }
                TextButton(onClick = { onMove(1) }, enabled = canMoveDown) { Text("Neeche") }
            }
            if (testResult != null) Hint(testResult)
        }
    }
}

@Composable
private fun WakePage(
    draft: Settings,
    wakeKey: String,
    onWakeKey: (String) -> Unit,
    viewModel: AssistantViewModel,
    onChange: (Settings) -> Unit
) {
    val context = LocalContext.current
    var note by remember { mutableStateOf("") }
    val model by VoskModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { VoskModel.refresh(context) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            viewModel.importWakeWord(uri) { ok, message ->
                note = message
                if (ok) onChange(draft.copy(wakeCustomPpn = true))
            }
        }
    }
    Hint(
        "You can wake the assistant by saying \"Jarvis\" even when the app is closed or in the background. " +
            "The wake word does not work while the phone is locked (for safety). " +
            "Keeping the mic on uses a bit more battery, and a notification always shows."
    )
    SwitchRow("Wake word on", null, draft.wakeEnabled) { onChange(draft.copy(wakeEnabled = it)) }
    Label("Engine")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WakeEngineType.entries.forEach { type ->
            FilterChip(
                selected = draft.wakeEngine == type,
                onClick = { onChange(draft.copy(wakeEngine = type)) },
                label = { Text(type.label) }
            )
        }
    }
    if (draft.wakeEngine == WakeEngineType.OFFLINE) {
        Hint(
            "Runs fully on the phone without an account or key (Vosk). " +
                "A small model (about 40 MB) is downloaded once; no internet is needed after that. " +
                "Say: \"Jarvis\"."
        )
        when {
            model.ready -> Text("Model is ready.", color = MaterialTheme.colorScheme.primary)
            model.progress >= 0 -> {
                Label("Downloading… ${model.progress}%")
                LinearProgressIndicator(progress = { model.progress / 100f }, modifier = Modifier.fillMaxWidth())
            }
            else -> {
                if (model.error.isNotEmpty()) {
                    Text(model.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Button(onClick = { VoskModel.download(context) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Download model (40 MB)")
                }
            }
        }
    } else {
        Hint(
            "Runs on Picovoice Porcupine: detection is on the phone; internet is only needed to check the key. " +
                "Free AccessKey: console.picovoice.ai"
        )
        OutlinedTextField(
            value = wakeKey,
            onValueChange = onWakeKey,
            label = { Text("Picovoice AccessKey") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
    }
    Label("Sensitivity: ${"%.2f".format(draft.wakeSensitivity)}")
    Slider(value = draft.wakeSensitivity, onValueChange = { onChange(draft.copy(wakeSensitivity = it)) }, valueRange = 0.1f..0.95f)
    Hint(
        if (draft.wakeEngine == WakeEngineType.OFFLINE) {
            "Higher = faster, but more false triggers. Below 0.35 it waits for the whole word (slower but reliable)."
        } else {
            "Higher = more responsive, but more false triggers."
        }
    )
    if (draft.wakeEngine == WakeEngineType.PICOVOICE) {
        Label("Wake word")
        Text(
            if (draft.wakeCustomPpn) "Your own .ppn file" else "Built-in \"Jarvis\"",
            style = MaterialTheme.typography.bodyLarge
        )
        Hint("To use your assistant's name, create an Android .ppn at console.picovoice.ai and choose it here.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text("Choose .ppn file") }
            if (draft.wakeCustomPpn) {
                TextButton(onClick = {
                    viewModel.removeWakeWord()
                    onChange(draft.copy(wakeCustomPpn = false))
                }) { Text("Hatao") }
            }
        }
        if (note.isNotEmpty()) Hint(note)
    }
}

@Composable
private fun VoicePage(draft: Settings, viewModel: AssistantViewModel, onVoice: () -> Unit, onChange: (Settings) -> Unit) {
    var showVoices by remember { mutableStateOf(false) }
    var voices by remember { mutableStateOf(viewModel.voiceChoices()) }
    Hint("These are your phone's text-to-speech voices, used when the cloned voice is off or unavailable.")
    Button(onClick = onVoice, modifier = Modifier.fillMaxWidth()) {
        Text(if (draft.cloneVoiceId.isBlank()) "Voice Studio: create your voice" else "Voice Studio: my cloned voice")
    }
    Label("Speed: ${"%.1f".format(draft.ttsRate)}x")
    Slider(value = draft.ttsRate, onValueChange = { onChange(draft.copy(ttsRate = it)) }, valueRange = 0.5f..2.0f)
    Label("Pitch: ${"%.1f".format(draft.ttsPitch)}")
    Slider(value = draft.ttsPitch, onValueChange = { onChange(draft.copy(ttsPitch = it)) }, valueRange = 0.5f..2.0f)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = {
            voices = viewModel.voiceChoices()
            showVoices = !showVoices
        }) { Text(if (showVoices) "Awaazein chhupao" else "Choose voice") }
        Button(onClick = { viewModel.testVoice(draft.ttsVoice, draft.ttsRate, draft.ttsPitch) }) { Text("Sunke dekho") }
    }
    Hint(
        "Abhi: " + (voices.firstOrNull { it.name == draft.ttsVoice }?.label ?: if (draft.ttsVoice.isEmpty()) "phone default voice" else draft.ttsVoice)
    )
    if (!showVoices) return
    if (voices.isEmpty()) {
        Hint("No voices found. Install English voice data in phone Settings > Text-to-speech, then try again.")
    }
    Text(
        "Default (phone khud chune)",
        Modifier.fillMaxWidth().clickable { onChange(draft.copy(ttsVoice = "")) }.padding(vertical = 8.dp),
        color = if (draft.ttsVoice.isEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    )
    voices.forEach { voice ->
        Text(
            voice.label,
            Modifier.fillMaxWidth().clickable { onChange(draft.copy(ttsVoice = voice.name)) }.padding(vertical = 8.dp),
            color = if (draft.ttsVoice == voice.name) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun LookPage(draft: Settings, viewModel: AssistantViewModel, onChange: (Settings) -> Unit) {
    Hint(
        "While listening, thinking or speaking, a colorful glow and small card appear over any app. " +
            "To show over other apps, turn on Accessibility or \"Display over other apps\". " +
            "The glow moves with your live voice."
    )
    Label("Style")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlowStyle.entries.forEach { style ->
            FilterChip(
                selected = draft.glowStyle == style,
                onClick = { onChange(draft.copy(glowStyle = style)) },
                label = { Text(style.label) }
            )
        }
    }
    Label("Glow intensity: ${"%.0f".format(draft.glowIntensity * 100)}%")
    Slider(value = draft.glowIntensity, onValueChange = { onChange(draft.copy(glowIntensity = it)) }, valueRange = 0.3f..1.0f)
    SwitchRow("Animation on", "Off = less motion", draft.visualAnimations) { onChange(draft.copy(visualAnimations = it)) }
    SwitchRow("Show my words on screen", null, draft.showWords) { onChange(draft.copy(showWords = it)) }
    Label("Theme")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        VisualTheme.entries.forEach { theme ->
            FilterChip(
                selected = draft.visualTheme == theme,
                onClick = { onChange(draft.copy(visualTheme = theme)) },
                label = { Text(theme.label) }
            )
        }
    }
    Button(onClick = { viewModel.previewVisual(draft) }, modifier = Modifier.fillMaxWidth()) {
        Text("Preview (har state 2 second)")
    }
    Hint("Preview shows Listening, Thinking, Speaking, Yes/No and Error one after another.")
}

@Composable
private fun ScreenPage(draft: Settings, onChange: (Settings) -> Unit) {
    val context = LocalContext.current
    Field("Daily messages per app", draft.dmCap.toString()) {
        onChange(draft.copy(dmCap = it.filter(Char::isDigit).take(3).toIntOrNull() ?: 0))
    }
    Field("Daily follows per app", draft.followCap.toString()) {
        onChange(draft.copy(followCap = it.filter(Char::isDigit).take(3).toIntOrNull() ?: 0))
    }
    SwitchRow("Control all apps", "Banking and payment apps stay blocked", draft.controlAllApps) { onChange(draft.copy(controlAllApps = it)) }
    Label("Screen control apps (${draft.allowedApps.size})")
    Hint("The assistant can read and tap only in these apps. Do not enable banking, payment, SMS or password apps.")
    val apps = remember {
        val pm = context.packageManager
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .distinctBy { it.first }
            .filterNot { UiPolicy.neverAllowed(it.first, context.packageName) }
            .sortedBy { it.second.lowercase() }
    }
    apps.forEach { (packageName, label) ->
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f))
            Switch(
                checked = packageName in draft.allowedApps,
                onCheckedChange = {
                    onChange(draft.copy(allowedApps = if (it) draft.allowedApps + packageName else draft.allowedApps - packageName))
                }
            )
        }
    }
}

@Composable
private fun ProxyPage(draft: Settings, token: String, onToken: (String) -> Unit, onChange: (Settings) -> Unit) {
    Hint(
        "Your server (proxy/ folder, on Render) manages all API keys: Gemini (any number), Groq, OpenRouter and ElevenLabs. " +
            "When on, all AI and voice requests go through the server and no key is needed on the phone. " +
            "When a key hits its limit, the server moves to the next one. The URL must start with https://. " +
            "You get the token from Aapar Group; each person has their own token and daily limit. It is stored encrypted on this phone."
    )
    SwitchRow("Server mode (keys on server)", null, draft.proxyEnabled) { onChange(draft.copy(proxyEnabled = it)) }
    OutlinedTextField(
        value = draft.proxyUrl,
        onValueChange = { onChange(draft.copy(proxyUrl = it)) },
        label = { Text("Server URL (https://...onrender.com)") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
        value = token,
        onValueChange = onToken,
        label = { Text("Your personal token (the one given to you)") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun PrivacyPage() {
    Hint(
        "Simple commands (open X, call X) run on the phone. Other command text goes to the model's AI provider (Gemini, Groq or OpenRouter). If an app or contact is not found, similar app names, contact names and numbers are sent too."
    )
    Hint("During screen control, text from the allowed app's screen also goes to the AI provider. Free services may log or train on it, so do not say private things.")
    Hint("Speech-to-text is done by your phone's speech service, which may send audio online.")
    Hint("In server mode your command text passes through the Aapar Group server to the AI provider. The server does not save or log the text, only request counts.")
    Hint("To clone a voice, your recordings go to ElevenLabs, as does reply text while the cloned voice is on. Voice features work only if enabled for your token.")
    Hint("The wake word is detected on the phone. Logs, notes, macros and reminders are stored on the phone.")
}
