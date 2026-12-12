package com.myassistant.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.myassistant.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: AssistantViewModel,
    onSettings: () -> Unit,
    onPermissions: () -> Unit,
    onVoice: () -> Unit,
    onSkills: () -> Unit,
    onLogs: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var typed by rememberSaveable { mutableStateOf("") }
    val busy = remember(state.status) { state.status != Status.IDLE }

    state.question?.let { question ->
        AlertDialog(
            onDismissRequest = { viewModel.answer(false) },
            title = { Text("Confirm") },
            text = { Text(question) },
            confirmButton = { TextButton(onClick = { viewModel.answer(true) }) { Text("Haan") } },
            dismissButton = { TextButton(onClick = { viewModel.answer(false) }) { Text("Nahi") } }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(settings.assistantName) },
                actions = {
                    TextButton(onClick = onSkills) { Text("Skills") }
                    TextButton(onClick = onVoice) { Text("Voice") }
                    TextButton(onClick = onLogs) { Text("Logs") }
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, contentDescription = "Settings") }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).imePadding().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.entries) { entry ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            if (entry.command.isNotEmpty()) Text(entry.command, style = MaterialTheme.typography.titleSmall)
                            entry.actions.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                            Text(entry.reply)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(if (settings.enabled) state.status.label else "Assistant OFF hai")
                TextButton(onClick = viewModel::clearLog) { Text("Screen saaf") }
            }
            state.voiceNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            if (state.partial.isNotEmpty()) Text(state.partial, style = MaterialTheme.typography.bodyLarge)
            FloatingActionButton(
                modifier = Modifier.size(88.dp),
                onClick = {
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                    if (granted) viewModel.listen() else onPermissions()
                }
            ) {
                Icon(painterResource(R.drawable.ic_mic), contentDescription = "Bolo", tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(40.dp))
            }
            if (busy) Button(onClick = viewModel::stop) { Text("STOP") }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it },
                    label = { Text("Ya yahan type karo") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                TextButton(enabled = !busy && typed.isNotBlank(), onClick = { viewModel.submit(typed); typed = "" }) {
                    Text("Bhejo")
                }
            }
        }
    }
}
