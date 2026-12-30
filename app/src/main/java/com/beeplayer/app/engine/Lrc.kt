package com.beeplayer.app.engine

data class Line(val timeMs: Long, val text: String)

private val stamp = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
private val wordStamp = Regex("""<\d{1,3}:\d{2}(?:[.:]\d{1,3})?>""")
private val offsetTag = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)

/** Parses synced lyrics in LRC format. Lines without a timestamp are ignored. */
fun parseLrc(text: String): List<Line> {
    val offset = offsetTag.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0
    return text.lineSequence().flatMap { row ->
        val stamps = stamp.findAll(row).toList()
        val words = wordStamp.replace(stamp.replace(row, ""), "").trim()
        stamps.asSequence().map {
            val (m, s, f) = it.destructured
            Line((m.toLong() * 60_000 + s.toLong() * 1000 + f.padEnd(3, '0').toLong() - offset).coerceAtLeast(0), words)
        }
    }.sortedBy { it.timeMs }.toList()
}

/** Removes parts of a title that lyric and cover services do not know, such as "(Remastered 2011)" or "[24-96]". */
fun cleanTitle(title: String): String {
    val noise = Regex("""\s*[(\[][^)\]]*(remaster|\d{2,3}\s*k?hz|\d{2}\s*-?\s*bit|hi-?res|official|lyric|audio|video|from\s|feat|ft\.)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)
    val number = Regex("""^\d{1,3}\s*[-._]\s+|^\d{1,2}\.\s*""")
    return title.replace(noise, "").replace(number, "").trim().ifEmpty { title }
}
