package com.myassistant.actions

/** Pure Kotlin fuzzy matching of a spoken app name against installed app labels. */
object AppMatcher {
    private val aliases = mapOf(
        "यूट्यूब" to "youtube",
        "व्हाट्सएप" to "whatsapp",
        "व्हाट्सऐप" to "whatsapp",
        "वॉट्सऐप" to "whatsapp",
        "इंस्टाग्राम" to "instagram",
        "इंस्टा" to "instagram",
        "insta" to "instagram",
        "टेलीग्राम" to "telegram",
        "स्नैपचैट" to "snapchat",
        "फेसबुक" to "facebook",
        "क्रोम" to "chrome",
        "कैमरा" to "camera",
        "सेटिंग" to "settings",
        "सेटिंग्स" to "settings",
        "गैलरी" to "gallery",
        "कैलकुलेटर" to "calculator",
        "घड़ी" to "clock",
        "नक्शा" to "maps",
        "मैप्स" to "maps",
        "प्ले स्टोर" to "play store",
        "संदेश" to "messages",
        "फ़ोन" to "phone",
        "फोन" to "phone"
    )

    fun normalize(text: String): String {
        val lower = text.trim().lowercase()
        val named = aliases[lower] ?: lower
        // Keep letters, digits and Devanagari vowel signs (which are combining marks).
        return named.filter { it.isLetterOrDigit() || it.category == CharCategory.NON_SPACING_MARK ||
            it.category == CharCategory.COMBINING_SPACING_MARK }
    }

    /** 0.0 (unrelated) to 1.0 (same). */
    fun score(query: String, label: String): Double {
        val q = normalize(query)
        val l = normalize(label)
        if (q.isEmpty() || l.isEmpty()) return 0.0
        if (q == l) return 1.0
        if (l.startsWith(q)) return 0.9
        if (q.length >= 3 && l.contains(q)) return 0.8
        return 1.0 - distance(q, l).toDouble() / maxOf(q.length, l.length)
    }

    fun <T> best(query: String, items: List<T>, label: (T) -> String, threshold: Double = 0.7): T? =
        items.map { it to score(query, label(it)) }
            .filter { it.second >= threshold }
            .sortedWith(compareByDescending<Pair<T, Double>> { it.second }.thenBy { label(it.first).length })
            .firstOrNull()?.first

    private fun distance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(current[j - 1] + 1, previous[j] + 1, previous[j - 1] + cost)
            }
            previous = current
        }
        return previous[b.length]
    }
}
