package com.myassistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.myassistant.agent.SkillCatalog
import com.myassistant.data.Macro
import com.myassistant.data.MemoryStore
import com.myassistant.data.Note
import com.myassistant.data.Reminder
import com.myassistant.device.TimeParse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkillsScreen(viewModel: AssistantViewModel, onBack: () -> Unit) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val device = viewModel.device
    val scope = rememberCoroutineScope()

    // Bumped after every edit so the lists below are read again from the database.
    var refresh by remember { mutableIntStateOf(0) }
    var macros by remember { mutableStateOf(emptyList<Macro>()) }
    var notes by remember { mutableStateOf(emptyList<Note>()) }
    var reminders by remember { mutableStateOf(emptyList<Reminder>()) }
    var addMacro by remember { mutableStateOf(false) }

    LaunchedEffect(refresh) {
        withContext(Dispatchers.IO) {
            val m = device.memory.macros()
            val n = device.memory.notes()
            val r = device.memory.reminders()
            withContext(Dispatchers.Main) { macros = m; notes = n; reminders = r }
        }
    }

    fun edit(work: () -> Unit) {
        scope.launch {
            withContext(Dispatchers.IO) { work() }
            refresh++
        }
    }

    if (addMacro) {
        var trigger by remember { mutableStateOf("") }
        var steps by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { addMacro = false },
            title = { Text("Naya macro") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(trigger, { trigger = it }, label = { Text("Jab main bolun (jaise: good morning)") })
                    OutlinedTextField(steps, { steps = it }, label = { Text("Tab ye karo (jaise: time batao, reminders padho, YouTube kholo)") })
                }
            },
            confirmButton = {
                TextButton(
                    enabled = MemoryStore.normalizeTrigger(trigger).length >= 3 && steps.isNotBlank(),
                    onClick = { edit { device.memory.saveMacro(trigger, steps) }; addMacro = false }
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { addMacro = false }) { Text("Cancel") } }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Skills aur Macros") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Skills", style = MaterialTheme.typography.titleMedium)
            Text(
                "Band ki hui skill AI ko dikhti hi nahi aur app mein bhi nahi chalti.",
                style = MaterialTheme.typography.bodySmall
            )
            SkillCatalog.all.forEach { skill ->
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text(skill.title, Modifier.weight(1f))
                    Switch(
                        checked = skill.id !in settings.disabledSkills,
                        onCheckedChange = { on ->
                            viewModel.save(
                                settings.copy(disabledSkills = if (on) settings.disabledSkills - skill.id else settings.disabledSkills + skill.id)
                            )
                        }
                    )
                }
            }

            Text("Macros", style = MaterialTheme.typography.titleMedium)
            Text(
                "Jo phrase aap bologe wahi (poora) macro chalayega. Hindi aur English dono phrase alag macro banao.",
                style = MaterialTheme.typography.bodySmall
            )
            if (macros.isEmpty()) Text("Abhi koi macro nahi hai.")
            macros.forEach { macro ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("\"${macro.trigger}\"", style = MaterialTheme.typography.titleSmall)
                        Text(macro.steps)
                        TextButton(onClick = { edit { device.memory.deleteMacro(macro.trigger) } }) { Text("Delete") }
                    }
                }
            }
            Button(onClick = { addMacro = true }) { Text("Macro jodo") }

            Text("Yaaddasht (${notes.size})", style = MaterialTheme.typography.titleMedium)
            Text(
                "Ye notes har command ke saath AI ko bheje jaate hain. Bolkar bhi add kar sakte ho: \"yaad rakho ki mummy ka number ...\".",
                style = MaterialTheme.typography.bodySmall
            )
            notes.forEach { note ->
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text("${note.key}: ${note.value}", Modifier.weight(1f))
                    TextButton(onClick = { edit { device.memory.forget(note.key) } }) { Text("Delete") }
                }
            }
            if (notes.isNotEmpty()) OutlinedButton(onClick = { edit { device.memory.clearNotes() } }) { Text("Saari yaaddasht mita do") }

            Text("Reminders (${reminders.size})", style = MaterialTheme.typography.titleMedium)
            if (reminders.isEmpty()) Text("Koi pending reminder nahi.")
            reminders.forEach { reminder ->
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text("${TimeParse.describe(reminder.atMillis)}: ${reminder.text}", Modifier.weight(1f))
                    TextButton(onClick = { edit { device.reminders.cancel(reminder.id) } }) { Text("Cancel") }
                }
            }
        }
    }
}
