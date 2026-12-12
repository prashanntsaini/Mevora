package com.myassistant.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel

enum class Screen { HOME, SETTINGS, PERMISSIONS, VOICE, SKILLS, LOGS }

@Composable
fun AppRoot(viewModel: AssistantViewModel = viewModel()) {
    var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
        BackHandler(enabled = screen != Screen.HOME) { screen = Screen.HOME }
        when (screen) {
            Screen.HOME -> HomeScreen(
                viewModel,
                onSettings = { screen = Screen.SETTINGS },
                onPermissions = { screen = Screen.PERMISSIONS },
                onVoice = { screen = Screen.VOICE },
                onSkills = { screen = Screen.SKILLS },
                onLogs = { screen = Screen.LOGS }
            )
            Screen.SETTINGS -> SettingsScreen(
                viewModel,
                onBack = { screen = Screen.HOME },
                onPermissions = { screen = Screen.PERMISSIONS },
                onVoice = { screen = Screen.VOICE },
                onLogs = { screen = Screen.LOGS }
            )
            Screen.VOICE -> VoiceStudioScreen(
                viewModel<VoiceStudioViewModel>(),
                onBack = { screen = Screen.HOME },
                onPermissions = { screen = Screen.PERMISSIONS }
            )
            Screen.SKILLS -> SkillsScreen(viewModel, onBack = { screen = Screen.HOME })
            Screen.LOGS -> LogsScreen(onBack = { screen = Screen.HOME })
            Screen.PERMISSIONS -> PermissionsScreen(onBack = { screen = Screen.HOME })
        }
    }
}
