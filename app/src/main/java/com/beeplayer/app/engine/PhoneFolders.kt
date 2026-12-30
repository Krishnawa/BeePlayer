package com.beeplayer.app.engine

private val chatAndCalls = Regex("whatsapp|telegram|voice[ _]?(note|message|memo|record)|call[ _]?rec|(sound|audio|screen)[ _]?record", RegexOption.IGNORE_CASE)
private val otherSounds = setOf("recordings", "recorder", "recording", "ringtones", "notifications", "alarms", "audiobooks", "podcasts",
    "signal", "messenger", "instagram", "truecaller", "bluetooth", "cache", ".thumbnails")
/** The names WhatsApp gives to voice notes (PTT) and forwarded audio (AUD), wherever they were copied to. */
private val chatFile = Regex("((PTT|AUD|MSG)-\\d{8}-WA\\d+|WhatsApp (Audio|Ptt|Voice)).*", RegexOption.IGNORE_CASE)

/** Folders of the phone that hold voice notes, recordings and alerts rather than music. [folder] looks like "Music/Albums/". */
fun usuallyMusic(folder: String): Boolean {
    val parts = folder.split('/').filter { it.isNotEmpty() }
    if (parts.firstOrNull().equals("Android", true)) return false   // files other apps keep for themselves
    return parts.none { it.lowercase() in otherSounds || chatAndCalls.containsMatchIn(it) }
}

/** Apps whose saved sounds are messages, wherever they put them. */
private val chatApps = listOf("com.whatsapp", "org.telegram", "org.thunderdog", "com.facebook", "com.instagram", "com.snapchat", "org.thoughtcrime")
fun isChatApp(packageName: String) = chatApps.any { packageName.startsWith(it) }

/** For folders on a server, where only backups of chats and calls are left out. */
fun isChatName(name: String) = chatAndCalls.containsMatchIn(name) || chatFile.matches(name)

/** Whether a sound in a music folder is still no song: chat audio, or a short clip without an artist. */
fun looksLikeClip(fileName: String, durationMs: Long, hasArtist: Boolean) =
    chatFile.matches(fileName) || (!hasArtist && durationMs in 1..29_999)
