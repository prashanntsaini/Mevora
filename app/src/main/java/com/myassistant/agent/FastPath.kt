package com.myassistant.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * Simple commands run straight from rules, with no AI call: fast, free, and no request limit.
 * Anything it does not recognise returns null and goes to the AI. The confirmation questions
 * for calls are still asked by Tools, exactly as in the AI path.
 */
class FastPath(private val tools: Tools) {
    private val filler = Regex("^(?:please|plz|zara|bhai|yaar|ek baar)\\s+")
    private val joiner = Regex("(^|\\s)(aur|and|then|phir|fir|ke baad|और|फिर)(\\s|$)")
    private val channels = Regex("whatsapp|व्हाट्सएप|वाट्सएप|video|वीडियो|sms|message|मैसेज")

    private val open1 = Regex("^(?:open|launch)\\s+(.+)$")
    private val open2 = Regex("^(.+?)\\s+(?:kholo|khol do|khol de|khol dena|open karo|open kar do|open kar de|खोलो|खोल दो|खोल दे|खोलिए)$")

    private val callEnd = Regex("^(?:call\\s+(?:kaat do|kaato|kat do|end karo|band karo|cut karo)|end call|hang up|कॉल काट दो|फोन काट दो|फ़ोन काट दो)$")
    private val callAnswer = Regex("^(?:call\\s+(?:utha lo|utha do|uthao|receive karo|answer karo)|answer (?:the )?call|कॉल उठा लो|फोन उठा लो|फ़ोन उठा लो)$")
    private val call1 = Regex("^(.+?)\\s+(?:ko\\s+)?(?:phone|call|fone)\\s+(?:karo|kar do|kar de|lagao|laga do|laga de|kijiye)$")
    private val call2 = Regex("^(?:call|phone)\\s+(.+)$")
    private val call3 = Regex("^(.+?)\\s+को\\s+(?:फ़ोन|फोन|कॉल|call)\\s+(?:करो|कर दो|लगाओ|लगा दो|कीजिए)$")

    private val torch1 = Regex("^(?:turn |switch )?(on|off) (?:the )?(?:flash ?light|torch)$")
    private val torch2 = Regex("^(?:flash ?light|torch|टॉर्च|फ्लैशलाइट)(?: ko)? (on|off|chalu|band|चालू|बंद)(?: karo| kar do| करो| कर दो)?$")
    private val media1 = Regex("^(pause|resume|next|previous)(?: (?:music|song|gaana|video))?(?: karo| kar do)?$")
    private val media2 = Regex("^(?:music|gaana|song) (pause|play|next|previous)(?: karo| kar do)?$")
    private val onWords = setOf("on", "chalu", "चालू")

    private val yt1 = Regex("^youtube\\s+(?:pe|par|me|mein|पर|में)\\s+(.+?)\\s+(?:search karo|search kar do|dhundo|dhoondo|chalao|sunao|सर्च करो|ढूंढो|चलाओ)$")
    private val yt2 = Regex("^(.+?)\\s+youtube\\s+(?:pe|par|पर)\\s+(?:search karo|search kar do|dhundo|dhoondo|chalao|sunao)$")
    private val yt3 = Regex("^youtube\\s+(?:search|पर सर्च)\\s+(.+)$")

    /** Returns the spoken reply when the rules handled the command, otherwise null. */
    suspend fun tryHandle(raw: String, onAction: (String) -> Unit): String? {
        val text = normalize(raw)
        if (text.isEmpty()) return null

        if (callEnd.matches(text)) return report(tools.execute("end_call", JSONObject()), "end_call", onAction, com.myassistant.data.Lang.pick("कॉल काट दी।", "Call ended."))
        if (callAnswer.matches(text)) return report(tools.execute("answer_call", JSONObject()), "answer_call", onAction, com.myassistant.data.Lang.pick("कॉल उठा ली।", "Call answered."))

        (torch1.matchEntire(text) ?: torch2.matchEntire(text))?.groupValues?.get(1)?.let { word ->
            val value = if (word in onWords) "on" else "off"
            val result = tools.execute("toggle_setting", JSONObject().put("setting", "flashlight").put("value", value))
            return report(result, "toggle_setting", onAction, com.myassistant.data.Lang.pick("टॉर्च $value कर दी।", "Flashlight turned $value."))
        }
        (media1.matchEntire(text) ?: media2.matchEntire(text))?.groupValues?.get(1)?.let { word ->
            val action = if (word == "resume") "play" else word
            val result = tools.execute("media_control", JSONObject().put("action", action))
            return report(result, "media_control", onAction, com.myassistant.data.Lang.pick("हो गया।", "Done."))
        }

        yt1.matchEntire(text)?.groupValues?.get(1)?.let { return youtube(it, onAction) }
        yt2.matchEntire(text)?.groupValues?.get(1)?.let { return youtube(it, onAction) }
        yt3.matchEntire(text)?.groupValues?.get(1)?.let { return youtube(it, onAction) }

        if (!channels.containsMatchIn(text)) {
            val name = call1.matchEntire(text)?.groupValues?.get(1)
                ?: call3.matchEntire(text)?.groupValues?.get(1)
                ?: call2.matchEntire(text)?.groupValues?.get(1)
            if (name != null && simpleName(name)) return call(name, onAction)
        }

        val app = open1.matchEntire(text)?.groupValues?.get(1) ?: open2.matchEntire(text)?.groupValues?.get(1)
        if (app != null && simpleName(app)) return openApp(app, onAction)
        return null
    }

    private fun normalize(raw: String): String {
        var t = raw.lowercase().trim().trimEnd('.', '!', '?', '।', ',').replace(Regex("\\s+"), " ")
        while (true) {
            val stripped = filler.replace(t, "")
            if (stripped == t) break
            t = stripped
        }
        return t
    }

    /** One short name only: a longer sentence is a different kind of command, which the AI should handle. */
    private fun simpleName(text: String) = text.length <= 40 && text.split(" ").size <= 4 && !joiner.containsMatchIn(text)

    private fun report(result: com.myassistant.actions.ActionResult, name: String, onAction: (String) -> Unit, ok: String): String? {
        onAction("$name: ${if (result.ok) "done" else "failed"}")
        return if (result.ok) ok else null
    }

    private suspend fun youtube(query: String, onAction: (String) -> Unit): String? {
        val result = tools.execute("youtube_search", JSONObject().put("query", query))
        return report(result, "youtube_search", onAction, com.myassistant.data.Lang.pick("YouTube पर $query ढूँढ रहा हूँ।", "Searching YouTube for $query."))
    }

    private suspend fun openApp(name: String, onAction: (String) -> Unit): String? {
        val result = tools.execute("open_app", JSONObject().put("name", name))
        onAction("open_app: ${if (result.ok) "done" else "failed"}")
        return when {
            result.ok -> com.myassistant.data.Lang.pick("हो गया।", "Done.")
            result.message.startsWith("Not opened") -> com.myassistant.data.Lang.pick("पहले Mevora को स्क्रीन पर लाओ, फिर बोलो।", "Bring Mevora to the screen first, then say this.")
            else -> null
        }
    }

    private suspend fun call(name: String, onAction: (String) -> Unit): String? {
        val found = tools.execute("search_contact", JSONObject().put("query", name))
        onAction("search_contact: ${if (found.ok) "done" else "failed"}")
        if (!found.ok) return null
        val matches = runCatching { JSONArray(found.message) }.getOrNull() ?: return null
        // Several contacts or several numbers: let the AI ask which one.
        if (matches.length() != 1) return null
        val contact = matches.getJSONObject(0)
        val numbers = contact.getJSONArray("numbers")
        if (numbers.length() != 1) return null
        val number = numbers.getJSONObject(0).getString("number")
        val result = tools.execute("phone_call", JSONObject().put("number", number))
        onAction("phone_call: ${if (result.ok) "done" else "failed"}")
        return when {
            result.ok -> com.myassistant.data.Lang.pick("${contact.getString("name")} को कॉल लगा रहा हूँ।", "Calling ${contact.getString("name")}.")
            result.message.contains("did not confirm") -> com.myassistant.data.Lang.pick("ठीक है, कॉल नहीं किया।", "Okay, I did not call.")
            else -> "Call nahi lag payi. ${result.message}"
        }
    }
}
