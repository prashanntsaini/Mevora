package com.myassistant.data

/** Which language the current command is in, and Devanagari to Hinglish for the screen. */
object Lang {
    @Volatile var hindi = false

    private val hinglish = Regex("[\u0900-\u097F]|\\b(kya|hai|hain|karo|kar|kholo|batao|bolo|mujhe|mera|meri|kaise|kaisa|kab|kahan|kyun|nahi|lagao|bhejo|sunao|chalao|aaj|kal)\\b", RegexOption.IGNORE_CASE)

    fun detect(command: String, setting: ReplyLanguage) {
        hindi = setting == ReplyLanguage.HINDI || (setting == ReplyLanguage.SAME && hinglish.containsMatchIn(command))
    }

    fun pick(hi: String, en: String) = if (hindi) hi else en

    private val consonants = "क:k ख:kh ग:g घ:gh ङ:n च:ch छ:chh ज:j झ:jh ञ:n ट:t ठ:th ड:d ढ:dh ण:n त:t थ:th द:d ध:dh न:n प:p फ:ph ब:b भ:bh म:m य:y र:r ल:l व:v श:sh ष:sh स:s ह:h ळ:l"
        .split(" ").associate { it[0] to it.substring(2) }
    private val vowels = "अ:a आ:aa इ:i ई:ee उ:u ऊ:oo ऋ:ri ए:e ऐ:ai ओ:o औ:au ऑ:o"
        .split(" ").associate { it[0] to it.substring(2) }
    private val matras = "ा:aa ि:i ी:ee ु:u ू:oo ृ:ri े:e ै:ai ो:o ौ:au ॉ:o ॅ:e"
        .split(" ").associate { it[0] to it.substring(2) }
    private val word = Regex("[\u0900-\u0963\u0971-\u097F]+")

    private class Part(var head: String, var vowel: String, var inherent: Boolean, var tail: String = "")

    fun roman(text: String): String = word.replace(text) { convert(it.value) }.replace('।', '.')
        .map { if (it in '०'..'९') '0' + (it - '०') else it }.joinToString("")

    private fun convert(w: String): String {
        val parts = mutableListOf<Part>()
        for (c in w) {
            val last = parts.lastOrNull()
            val consonant = consonants[c]
            when {
                consonant != null -> parts.add(Part(consonant, "a", true))
                c in vowels -> parts.add(Part("", vowels.getValue(c), false))
                c in matras -> last?.let { it.vowel = matras.getValue(c); it.inherent = false }
                c == '्' -> last?.let { it.vowel = ""; it.inherent = false }
                c == '़' -> last?.let { if (it.head == "ph") it.head = "f" else if (it.head == "j") it.head = "z" }
                c == 'ं' || c == 'ँ' -> last?.let { it.tail = "n" }
                c == 'ः' -> last?.let { it.tail = "h" }
            }
        }
        // Hindi drops many unwritten "a" sounds: at the end of a word, and between two voiced syllables.
        for (i in parts.indices.reversed()) {
            val p = parts[i]
            if (!p.inherent || p.tail.isNotEmpty() || i == 0) continue
            val atEnd = i == parts.lastIndex && parts[i - 1].vowel.isNotEmpty()
            val middle = i < parts.lastIndex && parts[i - 1].vowel.isNotEmpty() &&
                parts[i + 1].head.isNotEmpty() && parts[i + 1].vowel.isNotEmpty()
            if (atEnd || middle) p.vowel = ""
        }
        // Casual spelling: a long vowel at the end is written short (kya, theek, pani).
        parts.lastOrNull()?.let {
            if (it.tail.isEmpty() && it.head.isNotEmpty()) it.vowel = when (it.vowel) { "aa" -> "a"; "ee" -> "i"; "oo" -> "u"; else -> it.vowel }
        }
        return parts.joinToString("") { it.head + it.vowel + it.tail }
    }
}
