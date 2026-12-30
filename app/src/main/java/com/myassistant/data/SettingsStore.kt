package com.myassistant.data

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.myassistant.control.UiPolicy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

enum class ReplyLanguage(val label: String) { SAME("Same as me"), HINDI("Hindi"), ENGLISH("English") }

/** How the assistant screen looks while it is active (Settings > Look). */
enum class GlowStyle(val label: String) { BOTTOM_GLOW("Bottom glow"), EDGE_GLOW("Edge glow"), ORB("Orb") }

enum class VisualTheme(val label: String) { AUTO("Auto"), LIGHT("Light"), DARK("Dark") }

/** Which wake word engine listens in the background. OFFLINE needs no account or key. */
enum class WakeEngineType(val label: String) { OFFLINE("Offline (no key)"), PICOVOICE("Picovoice (needs key)") }

data class Settings(
    val assistantName: String = "Mevora",
    val replyLanguage: ReplyLanguage = ReplyLanguage.SAME,
    val personality: String = "Short and friendly",
    val enabled: Boolean = true,
    val speechLocale: String = "hi-IN",
    /** Claude model. The other providers have their own model fields below. */
    val model: String = Provider.ULTRA.defaultModel,
    val geminiModel: String = Provider.GEMINI.defaultModel,
    val groqModel: String = Provider.GROQ.defaultModel,
    val openRouterModel: String = Provider.OPENROUTER.defaultModel,
    /** Names of Provider values, first one is tried first. */
    val providerOrder: List<String> = Provider.defaultOrder,
    val disabledProviders: Set<String> = emptySet(),
    val allowedApps: Set<String> = UiPolicy.defaultAllowed,
    val controlAllApps: Boolean = true,
    val dmCap: Int = 20,
    val followCap: Int = 20,
    /** Name of an installed text-to-speech voice. Empty means the phone's default for the language. */
    val ttsVoice: String = "",
    val ttsRate: Float = 1.0f,
    val ttsPitch: Float = 1.0f,
    /** Speak in the owner's cloned voice when one exists. Off means the phone's voice only. */
    val useClonedVoice: Boolean = true,
    /** Id of the voice at the provider. Empty until Voice Studio has created one. */
    val cloneVoiceId: String = "",
    /** The owner confirmed in Voice Studio that the voice is their own. Reset when the voice is deleted. */
    val voiceConsent: Boolean = false,
    val voiceModel: String = "eleven_multilingual_v2",
    val voiceStability: Float = 0.5f,
    val voiceSimilarity: Float = 0.8f,
    /** Ids of skills (see SkillCatalog) the owner switched off on the Skills screen. */
    val disabledSkills: Set<String> = emptySet(),
    /** Background wake word (Porcupine). Off until the owner turns it on and adds a Picovoice key. */
    val wakeEnabled: Boolean = false,
    val wakeEngine: WakeEngineType = WakeEngineType.OFFLINE,
    val wakeSensitivity: Float = 0.5f,
    /** A custom .ppn file was imported (kept as wake.ppn). Otherwise the built-in "Jarvis" word is used. */
    val wakeCustomPpn: Boolean = false,
    /** Send Claude requests through the owner's own proxy, so the Anthropic key is not on the phone. */
    val proxyEnabled: Boolean = true,
    val proxyUrl: String = DEFAULT_SERVER_URL,
    /** Phase 7A "Look": the colourful assistant screen. */
    val glowStyle: GlowStyle = GlowStyle.EDGE_GLOW,
    val glowIntensity: Float = 0.8f,
    /** Off means reduced motion: the glow still follows your voice but flows very slowly. */
    val visualAnimations: Boolean = true,
    val showWords: Boolean = true,
    val visualTheme: VisualTheme = VisualTheme.AUTO
) {
    /** Server mode: every AI and voice request goes through the owner's Render server, which holds all the keys. */
    val serverMode: Boolean get() = proxyEnabled && proxyUrl.isNotBlank()

    fun modelFor(provider: Provider): String = when (provider) {
        Provider.ULTRA -> model
        Provider.GEMINI -> geminiModel
        Provider.GROQ -> groqModel
        Provider.OPENROUTER -> openRouterModel
    }.trim().ifEmpty { provider.defaultModel }

    fun withModel(provider: Provider, value: String): Settings = when (provider) {
        Provider.ULTRA -> copy(model = value)
        Provider.GEMINI -> copy(geminiModel = value)
        Provider.GROQ -> copy(groqModel = value)
        Provider.OPENROUTER -> copy(openRouterModel = value)
    }

    /** Makes this model the first choice, so its own API key is used from the next command. */
    fun select(p: Provider): Settings = copy(
        providerOrder = listOf(p.name) + orderedProviders().filter { it != p }.map { it.name },
        disabledProviders = disabledProviders - p.name
    )

    /** All providers in the saved order, with any missing ones added at the end. */
    fun orderedProviders(): List<Provider> {
        val saved = providerOrder.mapNotNull { Provider.byName(it) }.distinct()
        return saved + Provider.entries.filterNot { it in saved }
    }
}

/** The Aapar Group server that holds the API keys. Only the address is here; each person's token is typed in Settings. */
const val DEFAULT_SERVER_URL = "https://myassistant-po31.onrender.com"

/** Stands in for an API key when the server holds the real keys. It is never sent anywhere. */
const val SERVER_KEY = "via-server"

class SettingsStore(private val context: Context) {
    private object Keys {
        val name = stringPreferencesKey("name")
        val language = stringPreferencesKey("language_auto")
        val personality = stringPreferencesKey("personality")
        val enabled = booleanPreferencesKey("enabled")
        val speechLocale = stringPreferencesKey("speech_locale_auto")
        val model = stringPreferencesKey("model_ultra_gemini")
        val geminiModel = stringPreferencesKey("model_gemini")
        val groqModel = stringPreferencesKey("model_groq")
        val openRouterModel = stringPreferencesKey("model_openrouter")
        val providerOrder = stringPreferencesKey("provider_order")
        val disabledProviders = stringSetPreferencesKey("disabled_providers")
        val allowedApps = stringSetPreferencesKey("allowed_apps")
        val controlAllApps = booleanPreferencesKey("control_all_apps")
        val dmCap = intPreferencesKey("dm_cap")
        val followCap = intPreferencesKey("follow_cap")
        val ttsVoice = stringPreferencesKey("tts_voice")
        val ttsRate = floatPreferencesKey("tts_rate")
        val ttsPitch = floatPreferencesKey("tts_pitch")
        val useClonedVoice = booleanPreferencesKey("use_cloned_voice")
        val cloneVoiceId = stringPreferencesKey("clone_voice_id")
        val voiceConsent = booleanPreferencesKey("voice_consent")
        val voiceModel = stringPreferencesKey("voice_model")
        val voiceStability = floatPreferencesKey("voice_stability")
        val voiceSimilarity = floatPreferencesKey("voice_similarity")
        val disabledSkills = stringSetPreferencesKey("disabled_skills")
        val wakeEnabled = booleanPreferencesKey("wake_enabled")
        val wakeEngine = stringPreferencesKey("wake_engine")
        val wakeSensitivity = floatPreferencesKey("wake_sensitivity")
        val wakeCustomPpn = booleanPreferencesKey("wake_custom_ppn")
        val proxyEnabled = booleanPreferencesKey("proxy_enabled")
        val proxyUrl = stringPreferencesKey("proxy_url")
        val glowStyle = stringPreferencesKey("glow_style")
        val glowIntensity = floatPreferencesKey("glow_intensity")
        val visualAnimations = booleanPreferencesKey("visual_animations")
        val showWords = booleanPreferencesKey("show_words")
        val visualTheme = stringPreferencesKey("visual_theme")
    }

    val settings: Flow<Settings> = context.dataStore.data.map { p ->
        val d = Settings()
        Settings(
            assistantName = p[Keys.name]?.takeUnless { it == "Jarvis" } ?: d.assistantName,
            replyLanguage = ReplyLanguage.entries.firstOrNull { it.name == p[Keys.language] } ?: d.replyLanguage,
            personality = p[Keys.personality] ?: d.personality,
            enabled = p[Keys.enabled] ?: d.enabled,
            speechLocale = p[Keys.speechLocale] ?: d.speechLocale,
            model = p[Keys.model] ?: d.model,
            geminiModel = p[Keys.geminiModel] ?: d.geminiModel,
            groqModel = p[Keys.groqModel] ?: d.groqModel,
            openRouterModel = p[Keys.openRouterModel] ?: d.openRouterModel,
            providerOrder = p[Keys.providerOrder]?.split(",")?.filter { it.isNotBlank() } ?: d.providerOrder,
            disabledProviders = p[Keys.disabledProviders] ?: d.disabledProviders,
            allowedApps = p[Keys.allowedApps] ?: d.allowedApps,
            controlAllApps = p[Keys.controlAllApps] ?: d.controlAllApps,
            dmCap = p[Keys.dmCap] ?: d.dmCap,
            followCap = p[Keys.followCap] ?: d.followCap,
            ttsVoice = p[Keys.ttsVoice] ?: d.ttsVoice,
            ttsRate = p[Keys.ttsRate] ?: d.ttsRate,
            ttsPitch = p[Keys.ttsPitch] ?: d.ttsPitch,
            useClonedVoice = p[Keys.useClonedVoice] ?: d.useClonedVoice,
            cloneVoiceId = p[Keys.cloneVoiceId] ?: d.cloneVoiceId,
            voiceConsent = p[Keys.voiceConsent] ?: d.voiceConsent,
            voiceModel = p[Keys.voiceModel] ?: d.voiceModel,
            voiceStability = p[Keys.voiceStability] ?: d.voiceStability,
            voiceSimilarity = p[Keys.voiceSimilarity] ?: d.voiceSimilarity,
            disabledSkills = p[Keys.disabledSkills] ?: d.disabledSkills,
            wakeEnabled = p[Keys.wakeEnabled] ?: d.wakeEnabled,
            wakeEngine = WakeEngineType.entries.firstOrNull { it.name == p[Keys.wakeEngine] } ?: d.wakeEngine,
            wakeSensitivity = p[Keys.wakeSensitivity] ?: d.wakeSensitivity,
            wakeCustomPpn = p[Keys.wakeCustomPpn] ?: d.wakeCustomPpn,
            proxyEnabled = p[Keys.proxyEnabled] ?: d.proxyEnabled,
            proxyUrl = p[Keys.proxyUrl] ?: d.proxyUrl,
            glowStyle = GlowStyle.entries.firstOrNull { it.name == p[Keys.glowStyle] } ?: d.glowStyle,
            glowIntensity = p[Keys.glowIntensity] ?: d.glowIntensity,
            visualAnimations = p[Keys.visualAnimations] ?: d.visualAnimations,
            showWords = p[Keys.showWords] ?: d.showWords,
            visualTheme = VisualTheme.entries.firstOrNull { it.name == p[Keys.visualTheme] } ?: d.visualTheme
        )
    }

    suspend fun save(s: Settings) {
        context.dataStore.edit { p ->
            p[Keys.name] = s.assistantName
            p[Keys.language] = s.replyLanguage.name
            p[Keys.personality] = s.personality
            p[Keys.enabled] = s.enabled
            p[Keys.speechLocale] = s.speechLocale
            p[Keys.model] = s.model
            p[Keys.geminiModel] = s.geminiModel
            p[Keys.groqModel] = s.groqModel
            p[Keys.openRouterModel] = s.openRouterModel
            p[Keys.providerOrder] = s.providerOrder.joinToString(",")
            p[Keys.disabledProviders] = s.disabledProviders
            p[Keys.allowedApps] = s.allowedApps
            p[Keys.controlAllApps] = s.controlAllApps
            p[Keys.dmCap] = s.dmCap
            p[Keys.followCap] = s.followCap
            p[Keys.ttsVoice] = s.ttsVoice
            p[Keys.ttsRate] = s.ttsRate
            p[Keys.ttsPitch] = s.ttsPitch
            p[Keys.useClonedVoice] = s.useClonedVoice
            p[Keys.cloneVoiceId] = s.cloneVoiceId
            p[Keys.voiceConsent] = s.voiceConsent
            p[Keys.voiceModel] = s.voiceModel
            p[Keys.voiceStability] = s.voiceStability
            p[Keys.voiceSimilarity] = s.voiceSimilarity
            p[Keys.disabledSkills] = s.disabledSkills
            p[Keys.wakeEnabled] = s.wakeEnabled
            p[Keys.wakeEngine] = s.wakeEngine.name
            p[Keys.wakeSensitivity] = s.wakeSensitivity
            p[Keys.wakeCustomPpn] = s.wakeCustomPpn
            p[Keys.proxyEnabled] = s.proxyEnabled
            p[Keys.proxyUrl] = s.proxyUrl.trim()
            p[Keys.glowStyle] = s.glowStyle.name
            p[Keys.glowIntensity] = s.glowIntensity
            p[Keys.visualAnimations] = s.visualAnimations
            p[Keys.showWords] = s.showWords
            p[Keys.visualTheme] = s.visualTheme.name
        }
    }

    /** Changes some fields of the stored settings without touching the rest. */
    suspend fun update(change: (Settings) -> Settings) {
        save(change(settings.first()))
    }

    @Suppress("DEPRECATION")
    private val secrets: SharedPreferences by lazy {
        val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            context,
            "secrets",
            key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    /** Keys live only in encrypted storage. Claude's key keeps the name used by earlier phases. */
    private fun prefName(provider: Provider) = if (provider == Provider.ULTRA) "key_${Provider.GEMINI.name}" else "key_${provider.name}"

    fun key(provider: Provider): String = secrets.getString(prefName(provider), "").orEmpty()

    fun setKey(provider: Provider, value: String) {
        if (provider == Provider.ULTRA) return // Ultra shares the Gemini key.
        secrets.edit().putString(prefName(provider), value.trim()).apply()
    }

    /** The voice provider's key (ElevenLabs). Stored encrypted like the AI keys. Call off the main thread. */
    fun voiceKey(): String = secrets.getString("key_voice", "").orEmpty()

    /** In server mode the phone holds no key: the server adds the real one. This placeholder only means "ready". */
    fun voiceKeyFor(s: Settings): String = if (s.serverMode) SERVER_KEY else voiceKey()

    fun setVoiceKey(value: String) {
        secrets.edit().putString("key_voice", value.trim()).apply()
    }

    /** Picovoice AccessKey for the wake word. Encrypted like the other keys. */
    fun wakeKey(): String = secrets.getString("key_wake", "").orEmpty()

    fun setWakeKey(value: String) {
        secrets.edit().putString("key_wake", value.trim()).apply()
    }

    /** Shared secret that proves to the owner's proxy that the request comes from this phone. */
    fun proxyToken(): String = secrets.getString("proxy_token", "").orEmpty()

    fun setProxyToken(value: String) {
        secrets.edit().putString("proxy_token", value.trim()).apply()
    }
}
