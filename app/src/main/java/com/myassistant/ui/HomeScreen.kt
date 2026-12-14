package com.myassistant.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import com.myassistant.data.Provider
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.myassistant.R
import kotlinx.coroutines.delay

private val suggestions = listOf(
    "Read today's calendar",
    "Set an alarm for 7 AM",
    "Open WhatsApp",
    "What can you do?"
)

private val brandBrush = Brush.linearGradient(listOf(Color(0xFF4285F4), Color(0xFF9B72CB), Color(0xFFD96570)))

private enum class InputMode { MIC, SEND, STOP }

@Composable
fun HomeScreen(
    viewModel: AssistantViewModel,
    onSettings: () -> Unit,
    onPermissions: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var typed by rememberSaveable { mutableStateOf("") }
    val busy = state.status != Status.IDLE
    // The log is newest first; a chat reads oldest first.
    val chat = remember(state.entries) { state.entries.reversed() }
    val listState = rememberLazyListState()

    // The Haan / Nahi question is shown by the colourful assistant card (AssistantVisual), on every screen.

    fun listen() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) viewModel.listen() else onPermissions()
    }

    fun send() {
        val text = typed.trim()
        if (text.isNotEmpty() && !busy) {
            viewModel.submit(text)
            typed = ""
        }
    }

    // Items: one per chat turn, then the live turn, then a spacer. Always scroll to the spacer.
    LaunchedEffect(chat.size, state.status, state.partial.isNotEmpty()) {
        listState.animateScrollToItem(chat.size + 1)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding()
            .imePadding()
    ) {
        TopBar(
            name = settings.assistantName,
            canClear = chat.isNotEmpty() && !busy,
            onClear = viewModel::clearLog,
            onSettings = onSettings
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val selected = settings.orderedProviders().first()
            Provider.entries.forEach { p ->
                FilterChip(
                    selected = p == selected,
                    enabled = !busy,
                    onClick = { viewModel.update { it.select(p) } },
                    label = { Text(p.label) }
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                itemsIndexed(chat) { index, entry ->
                    ChatTurn(entry, settings.assistantName, animate = index == chat.lastIndex)
                }
                item { LiveTurn(state) }
                item { Spacer(Modifier.height(4.dp)) }
            }
            // After the list, so it sits on top and its buttons get the taps.
            if (chat.isEmpty() && !busy) {
                EmptyState(settings.assistantName, onPick = { viewModel.submit(it) })
            }
        }
        if (!settings.enabled) {
            Text(
                "Mevora is off. Turn it on in Settings.",
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        state.voiceNote?.let {
            Text(
                it,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        ChatInput(
            typed = typed,
            onTyped = { typed = it },
            mode = when {
                busy -> InputMode.STOP
                typed.isNotBlank() -> InputMode.SEND
                else -> InputMode.MIC
            },
            listening = state.status == Status.LISTENING,
            onSend = ::send,
            onMic = ::listen,
            onStop = viewModel::stop
        )
    }
}

@Composable
private fun TopBar(name: String, canClear: Boolean, onClear: () -> Unit, onSettings: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 6.dp, top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            name,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
        IconButton(onClick = onClear, enabled = canClear) {
            Icon(Icons.Default.Add, contentDescription = "New chat")
        }
        IconButton(onClick = onSettings) {
            Icon(Icons.Default.Settings, contentDescription = "Settings")
        }
    }
}

@Composable
private fun EmptyState(name: String, onPick: (String) -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.Bottom
    ) {
        Text(
            "Hello",
            style = MaterialTheme.typography.displaySmall.copy(brush = brandBrush, fontWeight = FontWeight.Medium)
        )
        Text(
            "I'm $name. What shall we do today?",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(28.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            suggestions.forEach { text ->
                Surface(
                    onClick = { onPick(text) },
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Text(
                        text,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun ChatTurn(entry: Entry, name: String, animate: Boolean) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (entry.command.isNotEmpty()) UserBubble(entry.command)
        if (entry.actions.isNotEmpty()) {
            Column(Modifier.padding(start = 40.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                entry.actions.forEach {
                    Text(
                        "✓ $it",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        AssistantText(entry.reply, entry.at, name, animate)
    }
}

@Composable
private fun UserBubble(text: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomEnd = 6.dp, bottomStart = 22.dp),
            modifier = Modifier.widthIn(max = 300.dp)
        ) {
            Text(
                text,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                style = MaterialTheme.typography.bodyLarge
            )
        }
    }
}

/** The reply as plain text next to a small avatar, the way ChatGPT and Gemini show it. The newest one is typed out. */
@Composable
private fun AssistantText(text: String, at: Long, name: String, animate: Boolean) {
    val typeIt = remember(text) { animate && System.currentTimeMillis() - at < 3_000 }
    var shown by remember(text) { mutableIntStateOf(if (typeIt) 0 else text.length) }
    LaunchedEffect(text) {
        if (typeIt) {
            while (shown < text.length) {
                shown = minOf(text.length, shown + 3)
                delay(14)
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Avatar(name)
        SelectionContainer(Modifier.weight(1f)) {
            Text(
                text.take(shown),
                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 25.sp)
            )
        }
    }
}

@Composable
private fun Avatar(name: String) {
    Box(
        Modifier.size(28.dp).clip(CircleShape).background(brandBrush),
        contentAlignment = Alignment.Center
    ) {
        Text(
            name.trim().take(1).uppercase().ifEmpty { "J" },
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

/** What is happening right now: what you are saying, the question, and the status line. */
@Composable
private fun LiveTurn(state: HomeState) {
    if (state.status == Status.IDLE) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (state.partial.isNotEmpty()) UserBubble(state.partial)
        state.question?.let {
            Text(
                it,
                modifier = Modifier.padding(start = 40.dp),
                style = MaterialTheme.typography.bodyLarge
            )
        }
        Row(
            Modifier.padding(start = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (state.status == Status.THINKING) TypingDots() else PulseDot()
            Text(
                state.status.label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun PulseDot() {
    val transition = rememberInfiniteTransition(label = "dot")
    val dotAlpha by transition.animateFloat(
        initialValue = 0.3f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "dotAlpha"
    )
    Box(
        Modifier
            .size(10.dp)
            .graphicsLayer { alpha = dotAlpha }
            .background(MaterialTheme.colorScheme.primary, CircleShape)
    )
}

@Composable
private fun TypingDots() {
    val transition = rememberInfiniteTransition(label = "dots")
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            val dotAlpha by transition.animateFloat(
                initialValue = 0.25f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(500, delayMillis = i * 160), RepeatMode.Reverse),
                label = "dot$i"
            )
            Box(
                Modifier
                    .size(8.dp)
                    .graphicsLayer { alpha = dotAlpha }
                    .background(MaterialTheme.colorScheme.primary, CircleShape)
            )
        }
    }
}

@Composable
private fun PulseRing() {
    val transition = rememberInfiniteTransition(label = "ring")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100)),
        label = "ringProgress"
    )
    Box(
        Modifier
            .size(46.dp)
            .graphicsLayer {
                val s = 1f + progress * 0.55f
                scaleX = s
                scaleY = s
                alpha = 1f - progress
            }
            .border(2.dp, MaterialTheme.colorScheme.primary, CircleShape)
    )
}

@Composable
private fun ChatInput(
    typed: String,
    onTyped: (String) -> Unit,
    mode: InputMode,
    listening: Boolean,
    onSend: () -> Unit,
    onMic: () -> Unit,
    onStop: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        shape = RoundedCornerShape(30.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(Modifier.padding(start = 6.dp, end = 7.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            TextField(
                value = typed,
                onValueChange = onTyped,
                modifier = Modifier.weight(1f),
                placeholder = { Text("Ask or say anything") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSend() }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    errorContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                    errorIndicatorColor = Color.Transparent
                )
            )
            Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
                if (listening) PulseRing()
                Crossfade(targetState = mode, label = "action") { m ->
                    val container = when (m) {
                        InputMode.MIC -> MaterialTheme.colorScheme.primaryContainer
                        InputMode.SEND -> MaterialTheme.colorScheme.primary
                        InputMode.STOP -> MaterialTheme.colorScheme.onSurface
                    }
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(container)
                            .clickable(
                                onClick = when (m) {
                                    InputMode.MIC -> onMic
                                    InputMode.SEND -> onSend
                                    InputMode.STOP -> onStop
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        when (m) {
                            InputMode.MIC -> Icon(
                                painterResource(R.drawable.ic_mic),
                                contentDescription = "Speak",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(24.dp)
                            )
                            InputMode.SEND -> Icon(
                                Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Bhejo",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(22.dp)
                            )
                            InputMode.STOP -> Box(
                                Modifier
                                    .size(14.dp)
                                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(3.dp))
                            )
                        }
                    }
                }
            }
        }
    }
}
