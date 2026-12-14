package com.myassistant.ui

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.myassistant.actions.hasPermission
import com.myassistant.control.AssistantAccessibilityService
import com.myassistant.device.NotificationStore

private class Group(val title: String, val why: String, val permissions: List<String>)

private val groups = listOf(
    Group("Location", "For weather where you are.", listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)),
    Group("Microphone", "To hear your commands.", listOf(Manifest.permission.RECORD_AUDIO)),
    Group("Contacts", "To find people by name.", listOf(Manifest.permission.READ_CONTACTS)),
    Group(
        "Phone",
        "To place, answer and end calls.",
        listOf(
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.ANSWER_PHONE_CALLS
        )
    ),
    Group("Notifications", "To show the STOP button.",
        if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()),
    Group("SMS", "To send SMS after you confirm.", listOf(Manifest.permission.SEND_SMS)),
    Group(
        "Calendar",
        "To add and read calendar events.",
        listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
    ),
    // Android 13+ does not let apps switch Bluetooth at all, so nothing is asked there.
    Group(
        "Bluetooth",
        "To switch Bluetooth (Android 12 and older only).",
        if (Build.VERSION.SDK_INT in 31..32) listOf(Manifest.permission.BLUETOOTH_CONNECT) else emptyList()
    )
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PermissionsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    // Bumped to re-check every permission after a dialog or a system screen.
    var refresh by remember { mutableIntStateOf(0) }
    var recognizer by remember { mutableStateOf(SpeechRecognizer.isRecognitionAvailable(context)) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }

    LifecycleResumeEffect(Unit) {
        refresh++
        recognizer = SpeechRecognizer.isRecognitionAvailable(context)
        onPauseOrDispose {}
    }

    fun openAppSettings() = context.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
    )

    fun launch(intent: Intent) {
        runCatching { context.startActivity(intent) }.onFailure { openAppSettings() }
    }
    val packageUri = Uri.parse("package:${context.packageName}")

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Setup") },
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
            Button(onClick = { request.launch(groups.flatMap { it.permissions }.toTypedArray()) }) { Text("Allow all permissions") }
            Text("Android requires the special access items below to be turned on one by one.")
            groups.forEachIndexed { index, group ->
                val granted = remember(refresh) { group.permissions.all { context.hasPermission(it) } }
                Step("${index + 1}. ${group.title} " + if (granted) "✓" else "✗", group.why) {
                    if (!granted) {
                        Button(onClick = { request.launch(group.permissions.toTypedArray()) }) { Text("Allow") }
                        OutlinedButton(onClick = { openAppSettings() }) { Text("Open app settings") }
                    }
                }
            }
            val control = remember(refresh) { AssistantAccessibilityService.instance != null || accessibilityOn(context) }
            Step(
                "Accessibility (screen control) " + if (control) "✓" else "✗",
                "To operate allowed apps. Open Installed (or Downloaded) apps > Mevora > On. " +
                    "If you see Restricted setting, tap OK, open App settings, choose the three dots > Allow restricted settings, then turn it on again."
            ) {
                if (!control) {
                    Button(onClick = { launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
                        Text("Open accessibility settings")
                    }
                    OutlinedButton(onClick = { openAppSettings() }) { Text("Open app settings (Restricted fix)") }
                }
            }
            val listener = remember(refresh) { NotificationStore.listenerEnabled(context) }
            Step(
                "Notification access " + if (listener) "✓" else "✗",
                "To read notifications. Banking and payment apps are never read. If restricted, use App settings > Allow restricted settings."
            ) {
                if (!listener) {
                    Button(onClick = { launch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) { Text("Open notification access") }
                    OutlinedButton(onClick = { openAppSettings() }) { Text("Open app settings (Restricted fix)") }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val exact = remember(refresh) { context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms() }
                Step(
                    "Alarms and reminders " + if (exact) "✓" else "✗",
                    "So reminders fire on time."
                ) {
                    if (!exact) {
                        Button(onClick = { launch(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri)) }) {
                            Text("Allow")
                        }
                    }
                }
            }
            val dnd = remember(refresh) { context.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted }
            Step(
                "Do Not Disturb access " + if (dnd) "✓" else "✗",
                "To switch Do Not Disturb."
            ) {
                if (!dnd) {
                    Button(onClick = { launch(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }) { Text("Open DND access") }
                }
            }
            val write = remember(refresh) { Settings.System.canWrite(context) }
            Step(
                "Modify system settings " + if (write) "✓" else "✗",
                "To change screen brightness."
            ) {
                if (!write) {
                    Button(onClick = { launch(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, packageUri)) }) { Text("Allow") }
                }
            }
            Step(
                "${groups.size + 1}. Speech recognition " + if (recognizer) "✓" else "✗",
                "Needs a speech service such as the Google app."
            ) {
                if (!recognizer) {
                    Button(onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.googlequicksearchbox"))
                            )
                        }
                    }) { Text("Open Play Store") }
                }
            }
            val overlayOk = remember(refresh) { Settings.canDrawOverlays(context) }
            Step(
                "Display over other apps " + if (overlayOk) "✓" else "✗",
                "So the wake word can open Mevora over another app. Without it, use the Speak button in the notification."
            ) {
                if (!overlayOk) {
                    Button(onClick = { launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri)) }) { Text("Allow") }
                }
            }
            val battery = remember(refresh) {
                context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
            }
            Step(
                "Ignore battery optimization " + if (battery) "✓" else "✗",
                "So Android does not stop listening, reminders or the assistant in the background."
            ) {
                if (!battery) {
                    Button(onClick = {
                        runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri)) }
                            .onFailure { launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    }) { Text("Allow") }
                }
            }
            val brand = Build.MANUFACTURER.lowercase()
            val guide = when {
                "xiaomi" in brand || "redmi" in brand || "poco" in brand ->
                    "Xiaomi / Redmi / Poco: Security app > Permissions > Autostart > Mevora on. " +
                        "App info > Battery saver > No restrictions. Lock the app in Recent apps (hold its card > Lock)." to
                        ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
                "oppo" in brand || "realme" in brand || "oneplus" in brand ->
                    "Oppo / Realme / OnePlus: App info > Battery usage > Allow background activity. Auto launch (Startup manager) on. " +
                        "Lock the app in Recent apps." to
                        ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity")
                "vivo" in brand || "iqoo" in brand ->
                    "Vivo / iQOO: Settings > Battery > Background power consumption > Mevora > Allow. Autostart on. " +
                        "Lock the app in Recent apps." to
                        ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")
                "samsung" in brand ->
                    "Samsung: App info > Battery > Unrestricted. Settings > Battery > Background usage limits > Add Mevora to Never sleeping apps." to null
                else ->
                    "In Battery settings set Mevora to Unrestricted, and turn on Autostart if available." to null
            }
            Step("Guide for your phone (${Build.MANUFACTURER})", guide.first) {
                guide.second?.let { component ->
                    Button(onClick = {
                        runCatching { context.startActivity(Intent().setComponent(component)) }.onFailure { openAppSettings() }
                    }) { Text("Open autostart screen") }
                }
                OutlinedButton(onClick = { openAppSettings() }) { Text("Open app settings") }
            }
            Step(
                "Default assistant (like Gemini)",
                "Make Mevora the default digital assistant so the power button or home gesture opens it. Choose Default digital assistant app > Mevora."
            ) {
                Button(onClick = {
                    launch(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
                }) { Text("Choose default assistant") }
            }
            Step(
                "\"Restricted setting\" help",
                "Android 13+ can block some permissions for APK installs.\n1. Try turning on Accessibility or Notification access once.\n2. Open App settings.\n3. Three dots > Allow restricted settings.\n4. Come back and turn it on."
            ) {
                OutlinedButton(onClick = { openAppSettings() }) { Text("Open app settings") }
            }
        }
    }
}

private fun accessibilityOn(context: Context): Boolean =
    Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        .orEmpty().split(':').any { it.startsWith(context.packageName + "/") }

@Composable
private fun Step(title: String, why: String, actions: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(why)
            actions()
        }
    }
}
