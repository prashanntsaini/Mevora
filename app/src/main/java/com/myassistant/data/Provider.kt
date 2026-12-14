package com.myassistant.data

/** AI services the assistant can use. Gemini, Groq and OpenRouter all speak the OpenAI chat format. */
enum class Provider(val label: String, val baseUrl: String?, val defaultModel: String, val keyPage: String) {
    GEMINI("Mevora Flash", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-3.5-flash-lite", "aistudio.google.com/apikey"),
    GROQ("Mevora 5.1", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile", "console.groq.com/keys"),
    OPENROUTER("Mevora Pro", "https://openrouter.ai/api/v1", "meta-llama/llama-3.3-70b-instruct:free", "openrouter.ai/keys"),
    ULTRA("Mevora Ultra", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-3.8-flash", "aistudio.google.com/apikey");

    companion object {
        val defaultOrder: List<String> = Provider.entries.map { it.name }
        fun byName(name: String): Provider? = Provider.entries.firstOrNull { it.name == name }
    }
}
