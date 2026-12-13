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
    Group("Microphone", "आपकी आवाज़ सुनने के लिए। / To hear your commands.", listOf(Manifest.permission.RECORD_AUDIO)),
    Group("Contacts", "नाम से contact ढूँढने के लिए। / To find people by name.", listOf(Manifest.permission.READ_CONTACTS)),
    Group(
        "Phone",
        "Call लगाने, उठाने और काटने के लिए। / To place, answer and end calls.",
        listOf(
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.ANSWER_PHONE_CALLS
        )
    ),
    Group("Notifications", "काम चलते समय STOP button दिखाने के लिए। / To show the STOP button.",
        if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()),
    Group("SMS", "आपकी हाँ के बाद SMS भेजने के लिए। / To send SMS after you confirm.", listOf(Manifest.permission.SEND_SMS)),
    Group(
        "Calendar",
        "Calendar में event जोड़ने और पढ़ने के लिए। / To add and read calendar events.",
        listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
    ),
    // Android 13+ does not let apps switch Bluetooth at all, so nothing is asked there.
    Group(
        "Bluetooth",
        "Bluetooth on/off करने के लिए (सिर्फ़ Android 12 तक)। / To switch Bluetooth (Android 12 and older only).",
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
                title = { Text("Setup / सेटअप") },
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
            groups.forEachIndexed { index, group ->
                val granted = remember(refresh) { group.permissions.all { context.hasPermission(it) } }
                Step("${index + 1}. ${group.title} " + if (granted) "✓" else "✗", group.why) {
                    if (!granted) {
                        Button(onClick = { request.launch(group.permissions.toTypedArray()) }) { Text("Allow") }
                        OutlinedButton(onClick = { openAppSettings() }) { Text("App settings kholo") }
                    }
                }
            }
            val control = remember(refresh) { AssistantAccessibilityService.instance != null || accessibilityOn(context) }
            Step(
                "Accessibility (screen control) " + if (control) "✓" else "✗",
                "Apps में पढ़ने, tap करने और type करने के लिए, सिर्फ़ allowed apps में। / To operate allowed apps.\n" +
                    "Installed apps (या Downloaded apps) > My Assistant > On करें। " +
                    "\"Restricted setting\" आए तो OK दबाओ, फिर नीचे \"App settings kholo\" दबाकर ऊपर दाएँ ⋮ > Allow restricted settings करो, और वापस आकर फिर On करो। " +
                    "Banking app खोलते समय वो इसे बंद करने को कह सकती है।"
            ) {
                if (!control) {
                    Button(onClick = { launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
                        Text("Accessibility settings kholo")
                    }
                    OutlinedButton(onClick = { openAppSettings() }) { Text("App settings kholo (Restricted fix)") }
                }
            }
            val listener = remember(refresh) { NotificationStore.listenerEnabled(context) }
            Step(
                "Notification access " + if (listener) "✓" else "✗",
                "Notifications पढ़ने के लिए (banking और payment apps कभी नहीं पढ़ी जातीं)। / To read notifications. Banking and payment apps are never read.\n" +
                    "Restricted setting आए तो OK दबाओ, फिर \"App settings kholo\" > ⋮ > Allow restricted settings।"
            ) {
                if (!listener) {
                    Button(onClick = { launch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) { Text("Notification access kholo") }
                    OutlinedButton(onClick = { openAppSettings() }) { Text("App settings kholo (Restricted fix)") }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val exact = remember(refresh) { context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms() }
                Step(
                    "Alarms and reminders " + if (exact) "✓" else "✗",
                    "Reminder ठीक समय पर बजाने के लिए। / So reminders fire on time."
                ) {
                    if (!exact) {
                        Button(onClick = { launch(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri)) }) {
                            Text("Allow karo")
                        }
                    }
                }
            }
            val dnd = remember(refresh) { context.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted }
            Step(
                "Do Not Disturb access " + if (dnd) "✓" else "✗",
                "DND on/off करने के लिए। / To switch Do Not Disturb."
            ) {
                if (!dnd) {
                    Button(onClick = { launch(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }) { Text("DND access kholo") }
                }
            }
            val write = remember(refresh) { Settings.System.canWrite(context) }
            Step(
                "Modify system settings " + if (write) "✓" else "✗",
                "Brightness बदलने के लिए। / To change screen brightness."
            ) {
                if (!write) {
                    Button(onClick = { launch(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, packageUri)) }) { Text("Allow karo") }
                }
            }
            Step(
                "${groups.size + 1}. Speech recognition " + if (recognizer) "✓" else "✗",
                "बोली को text में बदलने के लिए Google app चाहिए। / Needs a speech service such as the Google app."
            ) {
                if (!recognizer) {
                    Button(onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.googlequicksearchbox"))
                            )
                        }
                    }) { Text("Play Store kholo") }
                }
            }
            val overlayOk = remember(refresh) { Settings.canDrawOverlays(context) }
            Step(
                "Display over other apps " + if (overlayOk) "✓" else "✗",
                "Wake word सुनकर app को दूसरी app के ऊपर खोलने के लिए। / So the wake word can open the assistant while another app is in front.\n" +
                    "बिना इसके wake word से app नहीं खुलेगी; तब notification का \"Bolo\" button इस्तेमाल करो।"
            ) {
                if (!overlayOk) {
                    Button(onClick = { launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri)) }) { Text("Allow karo") }
                }
            }
            val battery = remember(refresh) {
                context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
            }
            Step(
                "Battery optimization se chhoot " + if (battery) "✓" else "✗",
                "Android background में mic और reminders बंद न करे। / So Android does not stop listening, reminders or the assistant in the background."
            ) {
                if (!battery) {
                    Button(onClick = {
                        runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri)) }
                            .onFailure { launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    }) { Text("Allow karo") }
                }
            }
            val brand = Build.MANUFACTURER.lowercase()
            val guide = when {
                "xiaomi" in brand || "redmi" in brand || "poco" in brand ->
                    "Xiaomi / Redmi / Poco: Security app > Permissions > Autostart > My Assistant on. " +
                        "App info > Battery saver > No restrictions. Recent apps mein app ko lock karo (card dabake rakho > lock)." to
                        ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
                "oppo" in brand || "realme" in brand || "oneplus" in brand ->
                    "Oppo / Realme / OnePlus: App info > Battery usage > Allow background activity. Auto launch (Startup manager) on. " +
                        "Recent apps mein app ko lock karo." to
                        ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity")
                "vivo" in brand || "iqoo" in brand ->
                    "Vivo / iQOO: Settings > Battery > Background power consumption > My Assistant > Allow. Autostart on. " +
                        "Recent apps mein app ko lock karo." to
                        ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")
                "samsung" in brand ->
                    "Samsung: App info > Battery > Unrestricted. Settings > Battery > Background usage limits > Never sleeping apps mein My Assistant jodo." to null
                else ->
                    "Apne phone ke Battery settings mein My Assistant ko Unrestricted / No restrictions karo, aur agar Autostart ka option ho to on karo." to null
            }
            Step("Aapke phone (${Build.MANUFACTURER}) ke liye guide", guide.first) {
                guide.second?.let { component ->
                    Button(onClick = {
                        runCatching { context.startActivity(Intent().setComponent(component)) }.onFailure { openAppSettings() }
                    }) { Text("Autostart screen kholo") }
                }
                OutlinedButton(onClick = { openAppSettings() }) { Text("App settings kholo") }
            }
            Step(
                "Default assistant (Gemini की तरह)",
                "इसे phone का default digital assistant बनाओ। फिर power button long press (या home/corner gesture) से " +
                    "app बंद होने पर भी My Assistant खुलकर सुनने लगेगा। / Make this the default assistant so the system gesture opens it.\n" +
                    "Default digital assistant app > My Assistant चुनो।"
            ) {
                Button(onClick = {
                    launch(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
                }) { Text("Default assistant chuno") }
            }
            Step(
                "\"Restricted setting\" बोले तो",
                "APK से install हुई app पर Android 13+ कुछ permissions रोक सकता है। यह app का bug नहीं, Android की security है।\n" +
                    "1. पहले Accessibility या Notification access एक बार on करने की कोशिश करो (\"Restricted setting\" आएगा, OK दबाओ)।\n" +
                    "2. नीचे App settings kholo दबाओ।\n" +
                    "3. ऊपर दाएँ ⋮ menu > Allow restricted settings (यह option तभी दिखता है जब step 1 हो चुका हो)।\n" +
                    "4. Phone lock/fingerprint माँगे तो दो। वापस आकर फिर on करो।\n\n" +
                    "Xiaomi: App info > Autostart on; Battery saver > No restrictions.\n" +
                    "Oppo/Realme: App info > Battery usage > Allow background activity; Auto launch on.\n" +
                    "Vivo: Battery > High background power usage > on; Autostart on.\n" +
                    "Samsung: App info > Battery > Unrestricted."
            ) {
                OutlinedButton(onClick = { openAppSettings() }) { Text("App settings kholo") }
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
