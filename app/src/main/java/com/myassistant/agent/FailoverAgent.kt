package com.myassistant.agent

import com.myassistant.data.Provider
import com.myassistant.data.Settings
import com.myassistant.data.SettingsStore
import kotlinx.coroutines.CancellationException

/**
 * Tries the AI providers in the owner's order. When one hits a limit, a bad key or an outage, the next one
 * takes over. It never switches after a tool that changes something has run, so a call or message
 * cannot be repeated by a second provider.
 */
class FailoverAgent(
    private val store: SettingsStore,
    private val claude: AgentLoop,
    private val openAi: OpenAiAgentLoop
) {
    private val coolUntil = mutableMapOf<Provider, Long>()

    private val harmless = setOf("search_contact", "read_screen", "wait_for_text", "remember", "recall", "web_search", "weather")

    /** Providers that are switched on and have a key, in order. */
    fun usable(settings: Settings): List<Provider> =
        settings.orderedProviders().filter {
            it.name !in settings.disabledProviders &&
                (settings.serverMode || store.key(it).isNotBlank())
        }

    suspend fun run(command: String, settings: Settings, foregroundApp: String, onAction: (String) -> Unit): String {
        val all = usable(settings)
        if (all.isEmpty()) return "Add the server URL and token, or at least one API key, in Settings."
        val now = System.currentTimeMillis()
        val candidates = all.filter { (coolUntil[it] ?: 0L) <= now }.ifEmpty { all }

        var changedSomething = false
        val track: (String) -> Unit = {
            if (it.substringBefore(":") !in harmless) changedSomething = true
            onAction(it)
        }
        val failures = mutableListOf<String>()
        for (provider in candidates) {
            try {
                val key = store.key(provider)
                val reply = openAi.run(provider.baseUrl!!, key, settings.modelFor(provider), command, settings, foregroundApp, track)
                onAction("AI: ${provider.label}")
                return reply
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is ApiException && e.status == 429) coolUntil[provider] = System.currentTimeMillis() + 60_000
                else if (e is ApiException) coolUntil[provider] = System.currentTimeMillis() + 15_000
                if (changedSomething) {
                    throw IllegalStateException(
                        "${provider.label} stopped midway (${e.message?.take(80)}). The task may be incomplete, please check."
                    )
                }
                failures.add("${provider.label}: ${e.message?.take(100) ?: e.javaClass.simpleName}")
            }
        }
        throw IllegalStateException("No model could answer. " + failures.joinToString(" | "))
    }
}
