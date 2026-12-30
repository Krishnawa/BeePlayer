package com.beeplayer.app.engine

/** Writing systems of Indian languages, with the language to assume for translation. */
enum class Script(val label: String, val range: IntRange, val language: String?) {
    Malayalam("Malayalam", 0x0D00..0x0D7F, null),
    Devanagari("Hindi", 0x0900..0x097F, "hi"),
    Bengali("Bengali", 0x0980..0x09FF, "bn"),
    Punjabi("Punjabi", 0x0A00..0x0A7F, null),
    Gujarati("Gujarati", 0x0A80..0x0AFF, "gu"),
    Odia("Odia", 0x0B00..0x0B7F, null),
    Tamil("Tamil", 0x0B80..0x0BFF, "ta"),
    Telugu("Telugu", 0x0C00..0x0C7F, "te"),
    Kannada("Kannada", 0x0C80..0x0CFF, "kn"),
    Urdu("Urdu", 0x0600..0x06FF, "ur")
}

/** The main Indian script in [text], or null when it is mostly something else. */
fun scriptOf(text: String): Script? {
    val counts = IntArray(Script.entries.size)
    var letters = 0
    text.forEach { c ->
        if (c.isLetter()) letters++
        Script.entries.forEachIndexed { i, s -> if (c.code in s.range) counts[i]++ }
    }
    val best = counts.indices.maxBy { counts[it] }
    return if (letters > 0 && counts[best] * 3 >= letters) Script.entries[best] else null
}

/**
 * Tidies machine romanization for singing along. Hindi and its relatives write a final short "a"
 * that nobody pronounces, and a dot or dash above letters means little to most readers.
 */
fun easyLatin(latin: String, script: Script?): String {
    val drops = script == Script.Devanagari || script == Script.Gujarati || script == Script.Punjabi || script == Script.Bengali
    return latin.split(' ').joinToString(" ") { raw ->
        var word = raw
        if (drops) word = Regex("""([^aeiouāīūēōṛ\W])a(?=\W*$)""").replace(word) { m ->
            if (m.range.first == 0) m.value else m.groupValues[1]
        }
        // People write "mera" and "tum hi", not "meraa" and "tum hee".
        word = Regex("""[āīū](?=[\W]*$)""").replace(word) { when (it.value) { "ā" -> "a"; "ī" -> "i"; else -> "u" } }
        word.replace("ā", "aa").replace("ī", "ee").replace("ū", "oo").replace("ṛ", "r").replace("c", "ch").replace("chh", "chh")
            .replace("ś", "sh").replace("ṣ", "sh").replace("ṁ", "n").replace("ṃ", "n").replace("m̐", "n")
            .let { java.text.Normalizer.normalize(it, java.text.Normalizer.Form.NFD) }
            .replace(Regex("\\p{M}+"), "").replace("ʼ", "'")
    }
}
