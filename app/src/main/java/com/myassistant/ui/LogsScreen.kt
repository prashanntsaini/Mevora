package com.myassistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.myassistant.App
import com.myassistant.data.LogEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogsScreen(onBack: () -> Unit) {
    val log = (LocalContext.current.applicationContext as App).actionLog
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<LogEntry>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var confirmAll by remember { mutableStateOf(false) }
    val format = remember { SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()) }

    suspend fun reload() {
        entries = withContext(Dispatchers.IO) { log.recent() }
        loaded = true
    }
    LaunchedEffect(Unit) { reload() }

    if (confirmAll) {
        AlertDialog(
            onDismissRequest = { confirmAll = false },
            title = { Text("Poora log delete karein?") },
            text = { Text("Saari ${entries.size} entries phone se hamesha ke liye hat jayengi.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmAll = false
                    scope.launch { withContext(Dispatchers.IO) { log.clear() }; reload() }
                }) { Text("Haan, delete") }
            },
            dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("Nahi") } }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Logs") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    TextButton(enabled = entries.isNotEmpty(), onClick = { confirmAll = true }) { Text("Sab delete") }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Kya suna, kya kiya, kya bola. Ye sirf aapke phone mein hai. Sabse naye ${com.myassistant.data.ActionLog.MAX_ROWS} commands rakhe jaate hain.",
                style = MaterialTheme.typography.bodySmall
            )
            if (loaded && entries.isEmpty()) Text("Abhi koi entry nahi.")
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(entries, key = { it.id }) { entry ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                                Text(format.format(Date(entry.time)), style = MaterialTheme.typography.labelSmall)
                                TextButton(onClick = {
                                    scope.launch { withContext(Dispatchers.IO) { log.delete(entry.id) }; reload() }
                                }) { Text("Delete") }
                            }
                            if (entry.heard.isNotBlank()) Text("Suna: ${entry.heard}", style = MaterialTheme.typography.titleSmall)
                            if (entry.actions.isNotBlank()) Text("Kiya:\n${entry.actions}", style = MaterialTheme.typography.bodySmall)
                            if (entry.spoken.isNotBlank()) Text("Bola: ${entry.spoken}")
                        }
                    }
                }
            }
        }
    }
}
