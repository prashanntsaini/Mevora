package com.myassistant.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.myassistant.control.UiPolicy
import com.myassistant.data.GlowStyle
import com.myassistant.data.Provider
import com.myassistant.data.ReplyLanguage
import com.myassistant.data.Settings
import com.myassistant.data.VisualTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: AssistantViewModel, onBack: () -> Unit, onPermissions: () -> Unit, onVoice: () -> Unit, onLogs: () -> Unit) {
    val saved by viewModel.settings.collectAsStateWithLifecycle()
    var draft by remember(saved) { mutableStateOf(saved) }
    val keys = remember { mutableStateMapOf<String, String>().apply { Provider.entries.forEach { put(it.name, viewModel.key(it)) } } }
    val testResults by viewModel.testResults.collectAsStateWithLifecycle()
    var wakeKey by remember { mutableStateOf(viewModel.wakeKey()) }
    var proxyToken by remember { mutableStateOf(viewModel.proxyToken()) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text("Assistant on")
                Switch(checked = draft.enabled, onCheckedChange = { draft = draft.copy(enabled = it) })
            }
            Field("Assistant name", draft.assistantName) { draft = draft.copy(assistantName = it) }
            Field("Personality", draft.personality) { draft = draft.copy(personality = it) }

            Text("Reply language")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReplyLanguage.entries.forEach { language ->
                    FilterChip(
                        selected = draft.replyLanguage == language,
                        onClick = { draft = draft.copy(replyLanguage = language) },
                        label = { Text(language.label) }
                    )
                }
            }
            Text("Main bolta hoon (speech recognition)")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("hi-IN" to "Hindi / Hinglish", "en-IN" to "English").forEach { (locale, label) ->
                    FilterChip(
                        selected = draft.speechLocale == locale,
                        onClick = { draft = draft.copy(speechLocale = locale) },
                        label = { Text(label) }
                    )
                }
            }
            Field("Daily messages per app", draft.dmCap.toString()) {
                draft = draft.copy(dmCap = it.filter(Char::isDigit).take(3).toIntOrNull() ?: 0)
            }
            Field("Daily follows per app", draft.followCap.toString()) {
                draft = draft.copy(followCap = it.filter(Char::isDigit).take(3).toIntOrNull() ?: 0)
            }
            AllowedApps(draft.allowedApps) { draft = draft.copy(allowedApps = it) }
            Text("AI providers", style = MaterialTheme.typography.titleMedium)
            Text(
                "Upar wala pehle try hota hai. Limit lage ya key galat ho to ye apne-aap agle par chala jaata hai. " +
                    "Jis provider ki key khaali hai wo chhoda jaata hai.",
                style = MaterialTheme.typography.bodySmall
            )
            val ordered = draft.orderedProviders()
            ordered.forEachIndexed { index, provider ->
                ProviderCard(
                    provider = provider,
                    enabled = provider.name !in draft.disabledProviders,
                    key = keys[provider.name].orEmpty(),
                    model = draft.modelFor(provider),
                    testResult = testResults[provider.name],
                    canMoveUp = index > 0,
                    canMoveDown = index < ordered.lastIndex,
                    onEnabled = { on ->
                        draft = draft.copy(
                            disabledProviders = if (on) draft.disabledProviders - provider.name else draft.disabledProviders + provider.name
                        )
                    },
                    onKey = { keys[provider.name] = it },
                    onModel = { draft = draft.withModel(provider, it) },
                    onMove = { delta -> draft = draft.copy(providerOrder = moved(ordered, index, delta)) },
                    onTest = { viewModel.testProvider(provider, keys[provider.name].orEmpty(), draft.modelFor(provider)) }
                )
            }
            VoiceSection(draft, viewModel, onVoice) { draft = it }
            WakeSection(draft, wakeKey, { wakeKey = it }, viewModel) { draft = it }
            LookSection(draft, viewModel) { draft = it }
            ProxySection(draft, proxyToken, { proxyToken = it }) { draft = it }
            Button(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val d = draft.copy(assistantName = draft.assistantName.trim().ifEmpty { "Jarvis" })
                    Provider.entries.forEach { viewModel.setKey(it, keys[it.name].orEmpty()) }
                    viewModel.setWakeKey(wakeKey)
                    viewModel.setProxyToken(proxyToken)
                    viewModel.save(d)
                    onBack()
                }
            ) { Text("Save") }
            OutlinedButton(onClick = onPermissions, modifier = Modifier.fillMaxWidth()) { Text("Permissions wizard") }
            OutlinedButton(onClick = onLogs, modifier = Modifier.fillMaxWidth()) { Text("Action log (kya suna, kya kiya, kya bola)") }
            Text(
                "Privacy: seedhe commands (X kholo, X ko call karo) phone par hi chalte hain. Baaki commands ka text aapke chune hue AI provider ko jaata hai (Gemini, Groq, OpenRouter ya Claude). App na mila to installed apps ke naam, aur contact search par milte-julte contacts ke naam aur number bhi jaate hain. " +
                    "Screen control ke waqt allowed app ki screen ka text bhi AI provider ko jaata hai. Free services aapka text log ya training me use kar sakti hain, isliye private baatein mat bolo. " +
                    "Speech-to-text aapke phone ki speech service karti hai, jo audio online bhej sakti hai. " +
                    "Awaaz clone karne ke liye aapki recording ElevenLabs ko jaati hai, aur har jawab ka text bhi usi ko jaata hai jab clone awaaz on ho. " +
                    "Wake word ki awaaz phone par hi pehchani jaati hai. Baaki sab (log, notes, macros, reminders) sirf phone mein rehta hai.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun AllowedApps(allowed: Set<String>, onChange: (Set<String>) -> Unit) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = !open }, modifier = Modifier.fillMaxWidth()) {
        Text("Screen control wali apps (${allowed.size})")
    }
    if (!open) return
    Text(
        "Sirf in apps mein assistant screen padh aur tap kar sakta hai. Banking, payment, SMS ya password apps ko on mat karo.",
        style = MaterialTheme.typography.bodySmall
    )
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
                checked = packageName in allowed,
                onCheckedChange = { onChange(if (it) allowed + packageName else allowed - packageName) }
            )
        }
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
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
private fun ProviderCard(
    provider: Provider,
    enabled: Boolean,
    key: String,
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
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(provider.label, style = MaterialTheme.typography.titleSmall)
                Switch(checked = enabled, onCheckedChange = onEnabled)
            }
            Text("Key yahan se milti hai: ${provider.keyPage}", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = key,
                onValueChange = onKey,
                label = { Text("API key") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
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
            if (testResult != null) Text(testResult, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun VoiceSection(draft: Settings, viewModel: AssistantViewModel, onVoice: () -> Unit, onChange: (Settings) -> Unit) {
    var showVoices by remember { mutableStateOf(false) }
    var voices by remember { mutableStateOf(viewModel.voiceChoices()) }
    Text("Assistant ki awaaz", style = MaterialTheme.typography.titleMedium)
    Text(
        "Ye aapke phone ki Text-to-speech awaazein hain. Ye tab chalti hain jab aapki clone awaaz off ho ya na chal sake.",
        style = MaterialTheme.typography.bodySmall
    )
    Button(onClick = onVoice, modifier = Modifier.fillMaxWidth()) {
        Text(if (draft.cloneVoiceId.isBlank()) "Voice Studio: apni awaaz banao" else "Voice Studio: meri clone awaaz")
    }
    Text("Speed: ${"%.1f".format(draft.ttsRate)}x")
    Slider(value = draft.ttsRate, onValueChange = { onChange(draft.copy(ttsRate = it)) }, valueRange = 0.5f..2.0f)
    Text("Pitch: ${"%.1f".format(draft.ttsPitch)}")
    Slider(value = draft.ttsPitch, onValueChange = { onChange(draft.copy(ttsPitch = it)) }, valueRange = 0.5f..2.0f)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = {
            voices = viewModel.voiceChoices()
            showVoices = !showVoices
        }) { Text(if (showVoices) "Awaazein chhupao" else "Awaaz chuno") }
        Button(onClick = { viewModel.testVoice(draft.ttsVoice, draft.ttsRate, draft.ttsPitch) }) { Text("Sunke dekho") }
    }
    Text(
        "Abhi: " + (voices.firstOrNull { it.name == draft.ttsVoice }?.label ?: if (draft.ttsVoice.isEmpty()) "phone ki default awaaz" else draft.ttsVoice),
        style = MaterialTheme.typography.bodySmall
    )
    if (!showVoices) return
    if (voices.isEmpty()) {
        Text(
            "Koi awaaz nahi mili. Phone ki Settings > Text-to-speech mein Hindi voice data install karo, phir dobara dabao.",
            style = MaterialTheme.typography.bodySmall
        )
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
private fun WakeSection(
    draft: Settings,
    wakeKey: String,
    onWakeKey: (String) -> Unit,
    viewModel: AssistantViewModel,
    onChange: (Settings) -> Unit
) {
    var note by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            viewModel.importWakeWord(uri) { ok, message ->
                note = message
                if (ok) onChange(draft.copy(wakeCustomPpn = true))
            }
        }
    }
    Text("Wake word (bina haath lagaye)", style = MaterialTheme.typography.titleMedium)
    Text(
        "App band ya screen par kahin aur ho, tab bhi aap naam bolkar assistant ko jaga sakte ho. " +
            "Ye Picovoice Porcupine se chalta hai: pehchaan phone par hi hoti hai, sirf key ki jaanch ke liye internet chahiye. " +
            "Free key: console.picovoice.ai. Phone locked ho to wake word kaam nahi karta (suraksha ke liye). " +
            "Mic chalu rehne se battery thodi zyada lagti hai, aur notification hamesha dikhega.",
        style = MaterialTheme.typography.bodySmall
    )
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text("Wake word on")
        Switch(checked = draft.wakeEnabled, onCheckedChange = { onChange(draft.copy(wakeEnabled = it)) })
    }
    OutlinedTextField(
        value = wakeKey,
        onValueChange = onWakeKey,
        label = { Text("Picovoice AccessKey") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth()
    )
    Text("Sensitivity: ${"%.2f".format(draft.wakeSensitivity)} (zyada = jaldi sunta hai, par galat trigger bhi)")
    Slider(value = draft.wakeSensitivity, onValueChange = { onChange(draft.copy(wakeSensitivity = it)) }, valueRange = 0.1f..0.95f)
    Text(
        if (draft.wakeCustomPpn) "Wake word: aapki apni .ppn file"
        else "Wake word: built-in \"Jarvis\". Apne assistant ke naam ke liye console.picovoice.ai par Android ke liye .ppn banao aur yahan chuno.",
        style = MaterialTheme.typography.bodySmall
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text(".ppn file chuno") }
        if (draft.wakeCustomPpn) {
            TextButton(onClick = {
                viewModel.removeWakeWord()
                onChange(draft.copy(wakeCustomPpn = false))
            }) { Text("Hatao") }
        }
    }
    if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun ProxySection(draft: Settings, token: String, onToken: (String) -> Unit, onChange: (Settings) -> Unit) {
    Text("Claude proxy (optional)", style = MaterialTheme.typography.titleMedium)
    Text(
        "Apna chhota server (proxy/ folder, Render par) Claude ko call karta hai, taaki Anthropic key phone mein na rahe. " +
            "On karne par Claude ke sabhi requests proxy se jaate hain; Claude ki key yahan khaali chhod sakte ho. " +
            "Dusre providers (Gemini, Groq, OpenRouter) seedhe jaate hain. URL https:// se shuru hona chahiye.",
        style = MaterialTheme.typography.bodySmall
    )
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text("Proxy se Claude chalao")
        Switch(checked = draft.proxyEnabled, onCheckedChange = { onChange(draft.copy(proxyEnabled = it)) })
    }
    OutlinedTextField(
        value = draft.proxyUrl,
        onValueChange = { onChange(draft.copy(proxyUrl = it)) },
        label = { Text("Proxy URL (https://...onrender.com)") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
        value = token,
        onValueChange = onToken,
        label = { Text("Proxy token (APP_TOKEN)") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun LookSection(draft: Settings, viewModel: AssistantViewModel, onChange: (Settings) -> Unit) {
    Text("Look (rangeen assistant screen)", style = MaterialTheme.typography.titleMedium)
    Text(
        "Jab assistant sun raha ho, soch raha ho ya bol raha ho, kisi bhi app ke upar rangeen glow aur ek chhota card dikhta hai. " +
            "Dusri apps ke upar dikhne ke liye Accessibility ya \"Display over other apps\" on honi chahiye; nahi to ye app ke andar dikhta hai. " +
            "Glow aapki live awaaz ke saath chalta hai. Android 13+ par shader se, purane phones par gradients se.",
        style = MaterialTheme.typography.bodySmall
    )
    Text("Style")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlowStyle.entries.forEach { style ->
            FilterChip(
                selected = draft.glowStyle == style,
                onClick = { onChange(draft.copy(glowStyle = style)) },
                label = { Text(style.label) }
            )
        }
    }
    Text("Glow intensity: ${"%.0f".format(draft.glowIntensity * 100)}%")
    Slider(value = draft.glowIntensity, onValueChange = { onChange(draft.copy(glowIntensity = it)) }, valueRange = 0.3f..1.0f)
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text("Animation on (band karo = kam hilna-dulna)")
        Switch(checked = draft.visualAnimations, onCheckedChange = { onChange(draft.copy(visualAnimations = it)) })
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text("Meri baat screen par dikhao")
        Switch(checked = draft.showWords, onCheckedChange = { onChange(draft.copy(showWords = it)) })
    }
    Text("Theme")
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
    Text(
        "Preview mein Sunna, Sochna, Bolna, Haan/Nahi aur Error ek ke baad ek dikhte hain. Naam wahi dikhta hai jo upar Assistant name mein hai.",
        style = MaterialTheme.typography.bodySmall
    )
}
