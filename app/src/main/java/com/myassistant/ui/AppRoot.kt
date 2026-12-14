package com.myassistant.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.viewmodel.compose.viewModel

enum class Screen { HOME, SETTINGS, PERMISSIONS, VOICE, SKILLS, LOGS }

@Composable
fun AppRoot(viewModel: AssistantViewModel = viewModel()) {
    var current by rememberSaveable { mutableStateOf(Screen.HOME.name) }
    // Screens we came from, oldest first, so Back goes to the screen before (Settings > Skills > Back = Settings).
    var trail by rememberSaveable { mutableStateOf("") }
    val screen = Screen.entries.firstOrNull { it.name == current } ?: Screen.HOME

    fun go(to: Screen) {
        trail = if (trail.isEmpty()) current else "$trail,$current"
        current = to.name
    }

    fun up() {
        if (trail.isEmpty()) {
            current = Screen.HOME.name
        } else {
            val parts = trail.split(",")
            current = parts.last()
            trail = parts.dropLast(1).joinToString(",")
        }
    }

    // Opening the app: the screen rises and settles in, while a soft colour bloom fades away on top.
    var entered by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val reveal by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(durationMillis = 720, easing = FastOutSlowInEasing),
        label = "reveal"
    )

    JarvisTheme {
        BackHandler(enabled = screen != Screen.HOME) { up() }
        Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = reveal
                    val scale = 0.94f + 0.06f * reveal
                    scaleX = scale
                    scaleY = scale
                    translationY = (1f - reveal) * 56f
                }
        ) {
        AnimatedContent(
            targetState = screen,
            transitionSpec = {
                (fadeIn(tween(340)) + scaleIn(initialScale = 0.96f, animationSpec = tween(340, easing = FastOutSlowInEasing))) togetherWith
                    (fadeOut(tween(160)) + scaleOut(targetScale = 1.02f, animationSpec = tween(160)))
            },
            label = "screen"
        ) { target ->
            when (target) {
                Screen.HOME -> HomeScreen(
                    viewModel,
                    onSettings = { go(Screen.SETTINGS) },
                    onPermissions = { go(Screen.PERMISSIONS) }
                )
                Screen.SETTINGS -> SettingsScreen(
                    viewModel,
                    onBack = { up() },
                    onPermissions = { go(Screen.PERMISSIONS) },
                    onVoice = { go(Screen.VOICE) },
                    onSkills = { go(Screen.SKILLS) },
                    onLogs = { go(Screen.LOGS) }
                )
                Screen.VOICE -> VoiceStudioScreen(
                    viewModel<VoiceStudioViewModel>(),
                    onBack = { up() },
                    onPermissions = { go(Screen.PERMISSIONS) }
                )
                Screen.SKILLS -> SkillsScreen(viewModel, onBack = { up() })
                Screen.LOGS -> LogsScreen(onBack = { up() })
                Screen.PERMISSIONS -> PermissionsScreen(onBack = { up() })
            }
        }
        }
        // The colour bloom: bright at the very first frame, gone before the app has settled.
        if (reveal < 0.995f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF4285F4).copy(alpha = 0.55f * (1f - reveal)),
                                Color(0xFF9B59F5).copy(alpha = 0.35f * (1f - reveal)),
                                Color(0xFFFF6BB5).copy(alpha = 0.18f * (1f - reveal)),
                                Color.Transparent
                            )
                        )
                    )
            )
        }
        }
    }
}
