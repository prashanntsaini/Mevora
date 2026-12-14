package com.myassistant.wake

import ai.picovoice.porcupine.Porcupine
import ai.picovoice.porcupine.PorcupineManager
import ai.picovoice.porcupine.PorcupineManagerCallback
import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.myassistant.App
import com.myassistant.MainActivity
import com.myassistant.R
import com.myassistant.actions.hasPermission
import com.myassistant.assist.AssistOverlayActivity
import com.myassistant.data.SettingsStore
import com.myassistant.data.WakeEngineType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

/**
 * Keeps listening for the wake word while the app is not on screen.
 *
 * - The engine is Picovoice Porcupine. It runs on the phone; only its key check needs internet.
 * - The microphone is released whenever the app is in front or a command is running, so the speech
 *   recogniser and Voice Studio can use it.
 * - A detection opens the app and starts listening. It is ignored while the phone is locked, so nobody
 *   can give the assistant commands from a locked phone.
 * - Android 14+ does not allow a microphone service to be started after a reboot, so after a restart the
 *   owner gets a notification: tap it once to turn listening back on.
 */
class WakeService : Service() {

    companion object {
        const val ACTION_LISTEN = "com.myassistant.LISTEN"
        private const val ACTION_WAKE_OFF = "com.myassistant.WAKE_OFF"
        private const val CHANNEL = "wake"
        private const val CHANNEL_NOTICE = "wake_notice"
        private const val NOTIFICATION_ID = 2
        private const val NOTICE_ID = 3

        @Volatile
        var instance: WakeService? = null
            private set

        val running: Boolean get() = instance != null

        fun start(context: Context) {
            if (instance != null) return
            runCatching { ContextCompat.startForegroundService(context, Intent(context, WakeService::class.java)) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WakeService::class.java))
        }

        /** Called on the main thread by App when the app comes to the front, goes away, or a task starts or ends. */
        fun setPaused(paused: Boolean) {
            instance?.setPausedInternal(paused)
        }

        /** Rebuilds the engine, for example after the Picovoice key was changed. */
        fun refresh() {
            instance?.rebuildLater()
        }

        fun keywordFile(context: Context) = File(context.filesDir, "wake.ppn")

        /** After a restart or an update: ask the owner to open the app once so listening can start again. */
        fun postRestartNotice(context: Context) {
            val enabled = runCatching { runBlocking { SettingsStore(context).settings.first().wakeEnabled } }.getOrDefault(false)
            if (!enabled) return
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL_NOTICE, "Wake word reminder", NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(
                context, 2, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notification = Notification.Builder(context, CHANNEL_NOTICE)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle("Wake word is off")
                .setContentText("Phone restarted. Open the app once to resume listening.")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            runCatching { manager.notify(NOTICE_ID, notification) }
        }
    }

    private data class Config(val enabled: Boolean, val sensitivity: Float, val custom: Boolean, val engine: WakeEngineType)

    private val app get() = application as App
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val engineExecutor = Executors.newSingleThreadExecutor()
    private val engine = engineExecutor.asCoroutineDispatcher()

    private var watcher: Job? = null
    private var lastConfig: Config? = null

    @Volatile private var paused = false
    @Volatile private var masterOn = true
    @Volatile private var assistantName = "Assistant"
    @Volatile private var status = "Starting…"

    // Touched only on the engine thread.
    private var manager: WakeEngine? = null
    private var listening = false

    @Volatile private var lastWake = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, "Wake word", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_WAKE_OFF) {
            scope.launch { app.settings.update { it.copy(wakeEnabled = false) } }
            stopSelf()
            return START_NOT_STICKY
        }
        paused = app.isInForeground || app.taskActive
        if (!goForeground()) {
            postRestartNotice(this)
            stopSelf()
            return START_NOT_STICKY
        }
        if (watcher == null) {
            scope.launch {
                app.settings.settings.collect {
                    masterOn = it.enabled
                    if (assistantName != it.assistantName) {
                        assistantName = it.assistantName
                        publish()
                    }
                }
            }
            watcher = scope.launch {
                app.settings.settings
                    .map { Config(it.wakeEnabled, it.wakeSensitivity, it.wakeCustomPpn, it.wakeEngine) }
                    .distinctUntilChanged()
                    .collect { config ->
                        lastConfig = config
                        if (!config.enabled) stopSelf() else rebuild(config)
                    }
            }
        }
        return START_STICKY
    }

    private fun goForeground(): Boolean = try {
        val notification = notification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        true
    } catch (e: Exception) {
        false
    }

    private fun notification(): Notification {
        val listen = PendingIntent.getActivity(
            this, 1,
            Intent(this, AssistOverlayActivity::class.java)
                .setAction(ACTION_LISTEN)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val off = PendingIntent.getService(
            this, 2, Intent(this, WakeService::class.java).setAction(ACTION_WAKE_OFF), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("$assistantName is ready")
            .setContentText(status)
            .setStyle(Notification.BigTextStyle().bigText(status))
            .setContentIntent(listen)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Speak", listen).build())
            .addAction(Notification.Action.Builder(null, "Turn off", off).build())
            .build()
    }

    private fun publish() {
        if (instance == null) return
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification()) }
    }

    private fun setStatus(text: String) {
        status = text
        publish()
    }

    private fun setPausedInternal(value: Boolean) {
        paused = value
        scope.launch(engine) { applyListening() }
    }

    fun rebuildLater() {
        val config = lastConfig ?: return
        scope.launch { rebuild(config) }
    }

    /** Engine thread only. */
    private fun applyListening() {
        val m = manager
        try {
            if (m != null && !paused && !listening) {
                m.start()
                listening = true
                setStatus("Listening. Say \"${wakeLabel()}\".")
            } else if ((m == null || paused) && listening) {
                m?.stop()
                listening = false
            }
        } catch (e: Exception) {
            listening = false
            setStatus("Mic failed: ${e.message?.take(100)}")
        }
    }

    private fun wakeLabel(): String =
        if (lastConfig?.custom == true && keywordFile(this).exists()) "your wake word" else "Jarvis"

    private suspend fun rebuild(config: Config) {
        val key = withContext(Dispatchers.IO) { app.settings.wakeKey() }
        withContext(engine) {
            release()
            val offline = config.engine == WakeEngineType.OFFLINE
            when {
                !hasPermission(Manifest.permission.RECORD_AUDIO) ->
                    setStatus("Microphone permission is needed. Allow it in Setup.")
                offline && !VoskModel.isReady(this@WakeService) ->
                    setStatus("Download the offline wake word model: Settings > Wake word. The \"Speak\" button still works.")
                !offline && key.isBlank() ->
                    setStatus("Wake word is off: add a Picovoice key in Settings. The \"Speak\" button still works.")
                else -> try {
                    manager = if (offline) {
                        VoskWake(
                            VoskModel.dir(this@WakeService).absolutePath,
                            config.sensitivity,
                            onWake = { onWake() },
                            onFail = { message -> main.post { setStatus(message) } }
                        )
                    } else {
                        val builder = PorcupineManager.Builder()
                            .setAccessKey(key)
                            .setSensitivity(config.sensitivity.coerceIn(0.05f, 0.95f))
                        val file = keywordFile(this@WakeService)
                        if (config.custom && file.exists()) builder.setKeywordPath(file.absolutePath)
                        else builder.setKeyword(Porcupine.BuiltInKeyword.JARVIS)
                        PorcupineWake(builder.build(applicationContext, PorcupineManagerCallback { onWake() }))
                    }
                    applyListening()
                    if (paused) setStatus("The app is open and using the mic. I will listen again when you close it.")
                } catch (e: Exception) {
                    manager = null
                    setStatus("Wake word did not start: ${e.message?.take(140)}")
                }
            }
        }
    }

    /** Engine thread only. */
    private fun release() {
        runCatching { if (listening) manager?.stop() }
        runCatching { manager?.release() }
        manager = null
        listening = false
    }

    /** Runs on Porcupine's own thread. */
    private fun onWake() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastWake < 3_000) return
        lastWake = now
        if (!masterOn) return
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
        main.post {
            runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 70).startTone(ToneGenerator.TONE_PROP_BEEP, 120) }
            // The glow goes up first. Android 15 only lets an app with "Display over other apps" open its screen
            // from the background while one of its overlay windows is visible.
            runCatching { app.visual.wakePulse() }
            main.postDelayed({
                // Allowed from the background because the owner granted "Display over other apps".
                runCatching {
                    startActivity(
                        Intent(this, AssistOverlayActivity::class.java)
                            .setAction(ACTION_LISTEN)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    )
                }
            }, 150)
            // If Android refused to open the app, do not leave a glow on screen that nobody is listening to.
            main.postDelayed({ if (!app.taskActive) app.visual.reset() }, 5_000)
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the app away must not kill listening. START_STICKY brings the service back if the system stops it.
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        instance = null
        scope.cancel()
        engineExecutor.execute { release() }
        engineExecutor.shutdown()
        super.onDestroy()
    }
}
