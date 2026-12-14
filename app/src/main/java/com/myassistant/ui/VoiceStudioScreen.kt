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
    var previewText by rememberSaveable { mutableStateOf("Hello, this is my cloned voice.") }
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
                    "All your recordings, saved audio and the ElevenLabs cloned voice will be deleted. " +
                        "This cannot be undone. You will have to record again for a new clone."
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; vm.deleteEverything() }) { Text("Yes, delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("No") } }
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
                "Record your voice here and the assistant will speak every reply in a copy of it. " +
                    "Without internet or if the service fails, the phone's normal voice is used.",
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
                    if (busy.startsWith("Voice")) TextButton(onClick = vm::stopPlayback) { Text("Ruko") }
                }
            }

            // ---- Provider key
            Text("1. ElevenLabs key", style = MaterialTheme.typography.titleMedium)
            Text(
                "Get the key from elevenlabs.io under Profile > API keys. Instant Voice Cloning usually needs a paid plan; " +
                    "it may fail on the free plan, and the app will show the ElevenLabs error.",
                style = MaterialTheme.typography.bodySmall
            )
            if (settings.serverMode) {
                Text(
                    "Server mode is on: the ElevenLabs key is on your Render server (ELEVENLABS_API_KEY). No key is needed here.",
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
                    "I confirm this is my own voice and I am recording it myself in this app. " +
                        "My recordings will be sent to ElevenLabs to create a copy of my voice. " +
                        "I will not clone anyone else's voice.",
                    Modifier.padding(top = 12.dp),
                    style = MaterialTheme.typography.bodySmall
                )
            }

            // ---- Recording
            Text("3. Record", style = MaterialTheme.typography.titleMedium)
            Text(
                "Choose a quiet room, hold the phone 15-20 cm from your mouth, and read each line calmly in your normal voice. " +
                    "At least 1 minute is needed, 2-3 is better. Recording a line again replaces it.",
                style = MaterialTheme.typography.bodySmall
            )
            if (state.needsMicPermission) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Microphone permission is needed.")
                        Button(onClick = onPermissions) { Text("Open permissions") }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = vm::roomCheck, enabled = state.busy == null && state.recordingLine == null) {
                    Text("Check room noise")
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
                                "Recording: ${"%.1f".format(state.elapsedMs / 1000f)} s" +
                                    if (state.clipping) "   -  TOO LOUD, move away from the mic" else "",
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
                                ) { Text(if (clip == null) "Record" else "Record again") }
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
                "Total ${total.toInt()} s. At least ${MIN_TOTAL_SECONDS.toInt()} s needed, " +
                    "${BEST_TOTAL_SECONDS.toInt()}-${MAX_TOTAL_SECONDS.toInt()} s sabse achha.",
                style = MaterialTheme.typography.bodySmall
            )

            // ---- Create
            Text("4. Create voice", style = MaterialTheme.typography.titleMedium)
            Button(
                onClick = vm::createVoice,
                enabled = settings.voiceConsent && total >= MIN_TOTAL_SECONDS && state.busy == null && state.recordingLine == null,
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (settings.cloneVoiceId.isBlank()) "Upload and create my voice" else "Create new voice (replaces the old one)") }

            // ---- The voice
            if (settings.cloneVoiceId.isNotBlank()) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Cloned voice is ready (id ...${settings.cloneVoiceId.takeLast(4)})", style = MaterialTheme.typography.titleSmall)
                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            Text("Reply in my voice", Modifier.weight(1f))
                            Switch(
                                checked = settings.useClonedVoice,
                                onCheckedChange = { on -> vm.update { it.copy(useClonedVoice = on) } }
                            )
                        }
                        var stability by remember(settings.voiceStability) { mutableFloatStateOf(settings.voiceStability) }
                        Text("Stability: ${"%.2f".format(stability)}  (low = more expressive, high = flatter)")
                        Slider(
                            value = stability,
                            onValueChange = { stability = it },
                            onValueChangeFinished = { vm.update { it.copy(voiceStability = stability) } }
                        )
                        var similarity by remember(settings.voiceSimilarity) { mutableFloatStateOf(settings.voiceSimilarity) }
                        Text("Similarity: ${"%.2f".format(similarity)}  (high = closer to your voice)")
                        Slider(
                            value = similarity,
                            onValueChange = { similarity = it },
                            onValueChangeFinished = { vm.update { it.copy(voiceSimilarity = similarity) } }
                        )
                        OutlinedTextField(
                            value = settings.voiceModel,
                            onValueChange = { text -> vm.update { it.copy(voiceModel = text) } },
                            label = { Text("TTS model (use multilingual for Hindi)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = previewText,
                            onValueChange = { previewText = it },
                            label = { Text("Text to hear") },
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
            Text("Saved audio (cache): ${"%.1f".format(state.cacheBytes / 1048576f)} MB", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = vm::clearCache) { Text("Clear cache") }
            Button(
                onClick = { confirmDelete = true },
                enabled = state.busy == null && state.recordingLine == null,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Delete my voice and all recordings") }

            Text(
                "Privacy: recordings stay in private phone storage and go to ElevenLabs only when you tap 'Create voice'. " +
                    "Reply text is also sent to ElevenLabs to be spoken. The saved audio cache stays on your phone. " +
                    "ElevenLabs may keep data under its policy, so read their privacy policy.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
