package com.myassistant.actions

/** Decides whether a spoken answer is a clear yes. Anything doubtful is not a yes. */
object Confirmation {
    enum class Answer { YES, NO, UNCLEAR }

    private val no = setOf(
        "no", "not", "nahi", "nahin", "nai", "na", "mat", "cancel", "stop", "ruko", "rehne", "dont", "don't",
        "नहीं", "नही", "ना", "मत", "रुको", "रहने", "कैंसल", "नो"
    )
    private val strongYes = setOf(
        "yes", "yeah", "yep", "ok", "okay", "sure", "haan", "han", "ha", "haa", "bilkul", "confirm",
        "हाँ", "हां", "हा", "बिल्कुल", "यस", "ओके"
    )
    private val yesPhrases = listOf(
        "kar do", "bhej do", "laga do", "theek hai", "thik hai", "send it", "go ahead", "do it",
        "कर दो", "भेज दो", "लगा दो", "ठीक है"
    )
    private val allowed = strongYes + yesPhrases.flatMap { it.split(" ") } +
        setOf("ji", "जी", "please", "call", "send", "karo", "bhejo", "lagao", "करो", "भेजो", "लगाओ")

    fun parse(text: String): Answer {
        val words = text.lowercase().split(Regex("[^\\p{L}\\p{M}']+")).filter { it.isNotEmpty() }
        if (words.any { it in no }) return Answer.NO
        val joined = " " + words.joinToString(" ") + " "
        val saidYes = words.any { it in strongYes } || yesPhrases.any { joined.contains(" $it ") }
        return if (saidYes && words.all { it in allowed }) Answer.YES else Answer.UNCLEAR
    }
}
