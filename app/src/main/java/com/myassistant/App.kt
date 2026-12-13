package com.myassistant

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.myassistant.data.ActionLog
import com.myassistant.data.Settings
import com.myassistant.data.SettingsStore
import com.myassistant.visual.AssistantVisual
import com.myassistant.visual.OverlayHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import com.myassistant.voice.ElevenLabsProvider
import com.myassistant.voice.VoiceCache
import com.myassistant.voice.VoiceProvider
import com.myassistant.wake.WakeService

class App : Application() {
    lateinit var settings: SettingsStore
        private set

    /** One provider and one phrase cache, shared by the assistant's replies and by Voice Studio. */
    val voiceProvider: VoiceProvider by lazy { ElevenLabsProvider().also { it.routeProvider = { serverRoute() } } }

    /** Where requests go in server mode (Render server + token), or null when the phone uses its own keys. */
    fun serverRoute(): com.myassistant.agent.ClaudeRoute? {
        val s = latestSettings
        return if (s.serverMode) com.myassistant.agent.ClaudeRoute(s.proxyUrl.trim(), settings.proxyToken()) else null
    }
    val voiceCache: VoiceCache by lazy { VoiceCache(this) }

    /** What was heard, done and spoken. Shown on the Logs screen. */
    val actionLog: ActionLog by lazy { ActionLog(this) }

    /** The colourful assistant screen's model, and the host that shows it over other apps. */
    val visual: AssistantVisual by lazy {
        AssistantVisual().also { v ->
            v.onStop = { if (stopHandler != null) requestStop() else v.reset() }
        }
    }
    val overlayHost: OverlayHost by lazy { OverlayHost(this) }

    /** The newest saved settings, kept here so the look is right even before the screen has opened. */
    @Volatile var latestSettings: Settings = Settings()
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var startedActivities = 0

    @Volatile private var task = false

    /** True while a command is running. The wake word listener gives the microphone back during that time. */
    var taskActive: Boolean
        get() = task
        set(value) {
            task = value
            syncWake()
        }

    var stopHandler: (() -> Unit)? = null

    /** STOP from the overlay, the notification or the volume key. */
    fun requestStop() { stopHandler?.invoke() }

    /** Android 10+ blocks launching other apps while we are in the background. */
    val isInForeground: Boolean get() = startedActivities > 0

    /** The wake word listens only while the app is not on screen and no command is running. */
    private fun syncWake() {
        Handler(Looper.getMainLooper()).post { WakeService.setPaused(isInForeground || taskActive) }
    }

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        visual.addListener { overlayHost.sync() }
        appScope.launch {
            settings.settings.collect {
                latestSettings = it
                visual.applyLook(it)
            }
        }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) { startedActivities++; syncWake(); overlayHost.sync() }
            override fun onActivityStopped(activity: Activity) { startedActivities--; syncWake(); overlayHost.sync() }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }
}
