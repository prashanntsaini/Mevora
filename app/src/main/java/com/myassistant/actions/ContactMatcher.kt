package com.myassistant.actions

/** Pure Kotlin name matching across English and Hindi spellings. */
object ContactMatcher {
    private val consonants = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "n", 'च' to "ch", 'छ' to "chh",
        'ज' to "j", 'झ' to "jh", 'ञ' to "n", 'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh",
        'ण' to "n", 'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n", 'प' to "p",
        'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m", 'य' to "y", 'र' to "r", 'ल' to "l",
        'व' to "v", 'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h", 'ळ' to "l",
        'क़' to "q", 'ख़' to "kh", 'ग़' to "g", 'ज़' to "z", 'ड़' to "r",
        'ढ़' to "rh", 'फ़' to "f", 'य़' to "y"
    )
    private val vowels = mapOf(
        'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee", 'उ' to "u", 'ऊ' to "oo", 'ए' to "e",
        'ऐ' to "ai", 'ओ' to "o", 'औ' to "au", 'ऋ' to "ri", 'ऑ' to "o", 'ऍ' to "e"
    )
    private val matras = mapOf(
        'ा' to "aa", 'ि' to "i", 'ी' to "ee", 'ु' to "u", 'ू' to "oo", 'े' to "e", 'ै' to "ai",
        'ो' to "o", 'ौ' to "au", 'ृ' to "ri", 'ॉ' to "o", 'ॅ' to "e"
    )
    private const val VIRAMA = '्'
    private const val NUKTA = '़'

    private val relations = listOf(
        listOf("mummy", "mom", "mum", "mommy", "maa", "ma", "mumma", "मम्मी", "माँ", "मां"),
        listOf("papa", "dad", "daddy", "pappa", "पापा", "पिताजी"),
        listOf("bhai", "bhaiya", "bro", "भाई", "भैया"),
        listOf("didi", "sis", "दीदी")
    )
    private val fillers = setOf("ji", "जी", "ko", "को")

    fun transliterate(word: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < word.length) {
            val c = word[i]
            var sound = consonants[c]
            if (sound != null) {
                if (word.getOrNull(i + 1) == NUKTA) {
                    if (c == 'ज') sound = "z"
                    if (c == 'फ') sound = "f"
                    i++
                }
                out.append(sound)
                val next = word.getOrNull(i + 1)
                when {
                    next == null -> Unit
                    next in matras -> { out.append(matras[next]); i++ }
                    next == VIRAMA -> i++
                    else -> out.append('a')
                }
            } else {
                out.append(
                    when (c) {
                        'ं', 'ँ' -> "n"
                        'ः' -> "h"
                        else -> vowels[c] ?: matras[c] ?: c.toString()
                    }
                )
            }
            i++
        }
        return out.toString()
    }

    /** Spelling-insensitive key: "Pooja", "Puja" and "पूजा" give the same result. */
    private fun key(token: String): String {
        relations.firstOrNull { token in it }?.let { return "@" + it.first() }
        var s = transliterate(token).lowercase()
        listOf(
            "ee" to "i", "oo" to "u", "ph" to "f", "w" to "v", "x" to "ks", "q" to "k", "z" to "j", "ck" to "k",
            "chh" to "ch", "sh" to "s", "mb" to "nb", "mp" to "np"
        ).forEach { (from, to) -> s = s.replace(from, to) }
        if (s.endsWith("y")) s = s.dropLast(1) + "i"
        return s.filterIndexed { i, c -> i == 0 || c != s[i - 1] }
    }

    private fun loose(key: String) = key.take(1) + key.drop(1).replace("a", "")

    private fun tokens(text: String): List<String> =
        text.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.isNotEmpty() }

    private fun tokenScore(q: String, n: String): Double = when {
        q == n -> 1.0
        q.length >= 3 && loose(q) == loose(n) -> 0.92
        q.length >= 4 && n.startsWith(q) -> 0.85
        q.length >= 4 -> {
            val ratio = 1.0 - distance(q, n).toDouble() / maxOf(q.length, n.length)
            if (ratio >= 0.8) ratio * 0.95 else 0.0
        }
        else -> 0.0
    }

    /** 0.0 (no match) to 1.0 (whole name matches). */
    fun score(query: String, name: String): Double {
        val all = tokens(query)
        val q = all.filterNot { it in fillers }.ifEmpty { all }.map { key(it) }
        val n = tokens(name).map { key(it) }
        if (q.isEmpty() || n.isEmpty()) return 0.0
        if (q.sorted() == n.sorted()) return 1.0
        val parts = q.map { word -> n.maxOf { tokenScore(word, it) } }
        return if (parts.any { it == 0.0 }) 0.0 else parts.average() * 0.97
    }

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
