package com.myassistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.myassistant.voice.StudioScript

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceStudioScreen(vm: VoiceStudioViewModel, onBack: () -> Unit, onPermissions: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var key by remember { mutableStateOf(vm.voiceKey()) }
    var previewText by rememberSaveable { mutableStateOf("नमस्ते, ये मेरी अपनी आवाज़ की कॉपी है. Hello, this is my cloned voice.") }
    var confirmDelete by remember { mutableStateOf(false) }

    // A recording must never carry on once the screen is not visible.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.onLeave() }
    DisposableEffect(Unit) { onDispose { vm.onLeave() } }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Sab delete karein?") },
            text = {
                Text(
                    "Aapki saari recordings, saved audio cache aur ElevenLabs par bani clone awaaz delete ho jayegi. " +
                        "Ye wapas nahi aayega. Naya clone banane ke liye dobara record karna hoga."
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; vm.deleteEverything() }) { Text("Haan, delete karo") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Nahi") } }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Voice Studio") },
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
            Text(
                "Yahan aap apni awaaz record karte ho, aur assistant har jawab aapki hi awaaz ki copy mein bolta hai. " +
                    "Net na ho ya service fail ho to phone ki normal awaaz chalti hai.",
                style = MaterialTheme.typography.bodyMedium
            )

            state.message?.let { message ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = vm::dismissMessage) { Text("OK") }
                    }
                }
            }
            state.busy?.let { busy ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    Text(busy, Modifier.weight(1f))
                    if (busy.startsWith("Awaaz")) TextButton(onClick = vm::stopPlayback) { Text("Ruko") }
                }
            }

            // ---- Provider key
            Text("1. ElevenLabs key", style = MaterialTheme.typography.titleMedium)
            Text(
                "Key elevenlabs.io par Profile > API keys se milti hai. Instant Voice Cloning aam taur par paid plan maangta hai; " +
                    "free plan par ye fail ho sakta hai, tab app seedha ElevenLabs ka error dikhata hai.",
                style = MaterialTheme.typography.bodySmall
            )
            if (settings.serverMode) {
                Text(
                    "Server mode on hai: ElevenLabs key aapke Render server par hai (ELEVENLABS_API_KEY). Yahan key daalne ki zaroorat nahi.",
                    style = MaterialTheme.typography.bodyMedium
                )
            } else OutlinedTextField(
                value = key,
                onValueChange = { key = it; vm.saveVoiceKey(it) },
                label = { Text("ElevenLabs API key") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )

            // ---- Consent
            Text("2. Consent", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.Top) {
                Checkbox(
                    checked = settings.voiceConsent,
                    onCheckedChange = { checked -> vm.update { it.copy(voiceConsent = checked) } }
                )
                Text(
                    "Main confirm karta hoon ki ye meri apni awaaz hai aur main ise khud is app ke andar record kar raha hoon. " +
                        "Meri recordings ElevenLabs ko bheji jayengi taaki meri awaaz ki copy ban sake. " +
                        "Main kisi aur ki awaaz clone nahi karunga. (I confirm this is my own voice, recorded by me inside this app.)",
                    Modifier.padding(top = 12.dp),
                    style = MaterialTheme.typography.bodySmall
                )
            }

            // ---- Recording
            Text("3. Record karo", style = MaterialTheme.typography.titleMedium)
            Text(
                "Shaant kamra chuno, phone muh se 15-20 cm door rakho, aur har line aaram se, apni normal awaaz mein padho. " +
                    "Kam se kam 1 minute chahiye, 2-3 minute behtar hai. Har line ke baad Record dobara dabane se wo line badal jaati hai.",
                style = MaterialTheme.typography.bodySmall
            )
            if (state.needsMicPermission) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Microphone ki permission chahiye.")
                        Button(onClick = onPermissions) { Text("Permissions kholo") }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = vm::roomCheck, enabled = state.busy == null && state.recordingLine == null) {
                    Text("Kamre ka shor check karo")
                }
            }
            state.roomNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

            StudioScript.lines.forEachIndexed { index, line ->
                val clip = state.clips[index]
                val isRecording = state.recordingLine == index
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Line ${index + 1} - ${line.language}", style = MaterialTheme.typography.labelMedium)
                        Text(line.text)
                        if (isRecording) {
                            LinearProgressIndicator(progress = { state.level }, modifier = Modifier.fillMaxWidth())
                            Text(
                                "Record ho raha hai: ${"%.1f".format(state.elapsedMs / 1000f)} s" +
                                    if (state.clipping) "  -  BAHUT TEZ, mic se door bolo" else "",
                                color = if (state.clipping) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.bodySmall
                            )
                        } else if (clip != null) {
                            Text("Recorded: ${"%.1f".format(clip.seconds)} s", style = MaterialTheme.typography.bodySmall)
                            clip.warnings.forEach {
                                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (isRecording) {
                                Button(onClick = vm::stopRecording) { Text("Rok do") }
                            } else {
                                Button(
                                    onClick = { vm.startRecording(index) },
                                    enabled = state.recordingLine == null && state.busy == null
                                ) { Text(if (clip == null) "Record" else "Dobara record") }
                            }
                            if (clip != null && !isRecording) {
                                if (state.playingLine == index) {
                                    TextButton(onClick = vm::stopPlayback) { Text("Ruko") }
                                } else {
                                    TextButton(onClick = { vm.playClip(index) }, enabled = state.recordingLine == null) { Text("Suno") }
                                }
                                TextButton(onClick = { vm.deleteClip(index) }, enabled = state.recordingLine == null) { Text("Delete") }
                            }
                        }
                    }
                }
            }

            val total = state.totalSeconds
            LinearProgressIndicator(progress = { (total / BEST_TOTAL_SECONDS).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            Text(
                "Total ${total.toInt()} s. Kam se kam ${MIN_TOTAL_SECONDS.toInt()} s chahiye, " +
                    "${BEST_TOTAL_SECONDS.toInt()}-${MAX_TOTAL_SECONDS.toInt()} s sabse achha.",
                style = MaterialTheme.typography.bodySmall
            )

            // ---- Create
            Text("4. Awaaz banao", style = MaterialTheme.typography.titleMedium)
            Button(
                onClick = vm::createVoice,
                enabled = settings.voiceConsent && total >= MIN_TOTAL_SECONDS && state.busy == null && state.recordingLine == null,
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (settings.cloneVoiceId.isBlank()) "Upload karke meri awaaz banao" else "Nayi awaaz banao (purani badal jayegi)") }

            // ---- The voice
            if (settings.cloneVoiceId.isNotBlank()) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Clone awaaz tayyar hai (id ...${settings.cloneVoiceId.takeLast(4)})", style = MaterialTheme.typography.titleSmall)
                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            Text("Jawab meri awaaz mein bolo", Modifier.weight(1f))
                            Switch(
                                checked = settings.useClonedVoice,
                                onCheckedChange = { on -> vm.update { it.copy(useClonedVoice = on) } }
                            )
                        }
                        var stability by remember(settings.voiceStability) { mutableFloatStateOf(settings.voiceStability) }
                        Text("Stability: ${"%.2f".format(stability)}  (kam = zyada bhaav, zyada = ekdam seedhi awaaz)")
                        Slider(
                            value = stability,
                            onValueChange = { stability = it },
                            onValueChangeFinished = { vm.update { it.copy(voiceStability = stability) } }
                        )
                        var similarity by remember(settings.voiceSimilarity) { mutableFloatStateOf(settings.voiceSimilarity) }
                        Text("Similarity: ${"%.2f".format(similarity)}  (zyada = aapki awaaz ke aur kareeb)")
                        Slider(
                            value = similarity,
                            onValueChange = { similarity = it },
                            onValueChangeFinished = { vm.update { it.copy(voiceSimilarity = similarity) } }
                        )
                        OutlinedTextField(
                            value = settings.voiceModel,
                            onValueChange = { text -> vm.update { it.copy(voiceModel = text) } },
                            label = { Text("TTS model (Hindi ke liye multilingual wala)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = previewText,
                            onValueChange = { previewText = it },
                            label = { Text("Sunne ke liye text") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = { vm.previewVoice(previewText) },
                            enabled = state.busy == null && state.recordingLine == null
                        ) { Text("Sunke dekho") }
                    }
                }
            }

            // ---- Cache and delete
            Text("Saved awaaz (cache): ${"%.1f".format(state.cacheBytes / 1048576f)} MB", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = vm::clearCache) { Text("Cache saaf karo") }
            Button(
                onClick = { confirmDelete = true },
                enabled = state.busy == null && state.recordingLine == null,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Meri awaaz aur saari recordings delete karo") }

            Text(
                "Privacy: recordings phone ke private storage mein rehti hain aur sirf 'Awaaz banao' dabane par ElevenLabs ko jaati hain. " +
                    "Har jawab ka text bhi bolne ke liye ElevenLabs ko jaata hai. Saved awaaz ka cache sirf aapke phone par hai. " +
                    "ElevenLabs apni policy ke hisaab se data rakh sakta hai, isliye unki privacy policy padh lo.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
