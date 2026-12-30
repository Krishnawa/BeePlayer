package com.beeplayer.app

import org.json.JSONObject

fun songCount(n: Int) = if (n == 1) "1 song" else "$n songs"

data class Song(
    /** Stays the same between scans: "m:<id>" on the phone, "n:<smb address>" on the network. */
    val key: String,
    val title: String,
    val artist: String,
    val album: String,
    val track: Int,
    val durationMs: Long,
    val uri: String,
    val added: Long,      // seconds
    val size: Long,
    val folder: String
) {
    val onNetwork get() = key.startsWith("n:")
    /** Average bitrate of the file. A fair measure of quality for sorting. */
    val kbps get() = if (durationMs > 0) (size * 8 / durationMs).toInt() else 0
    val extension get() = folder.ifEmpty { uri }.substringAfterLast('.', "").uppercase()

    fun toJson(): JSONObject = JSONObject().put("k", key).put("t", title).put("a", artist).put("l", album)
        .put("n", track).put("d", durationMs).put("u", uri).put("w", added).put("s", size).put("f", folder)

    companion object {
        fun from(j: JSONObject) = Song(j.getString("k"), j.getString("t"), j.getString("a"), j.getString("l"),
            j.getInt("n"), j.getLong("d"), j.getString("u"), j.getLong("w"), j.getLong("s"), j.getString("f"))
    }
}

enum class SortBy(val label: String) {
    Title("Title"), Artist("Artist"), Album("Album"), Added("Date added"), Length("Length"), Quality("Quality")
}

fun List<Song>.sortedFor(by: SortBy, descending: Boolean): List<Song> {
    val text = String.CASE_INSENSITIVE_ORDER
    val order: Comparator<Song> = when (by) {
        SortBy.Title -> compareBy(text) { it.title }
        SortBy.Artist -> compareBy<Song, String>(text) { it.artist }.thenBy(text) { it.album }.thenBy { it.track }
        SortBy.Album -> compareBy<Song, String>(text) { it.album }.thenBy { it.track }
        SortBy.Added -> compareBy { it.added }
        SortBy.Length -> compareBy { it.durationMs }
        SortBy.Quality -> compareBy { it.kbps }
    }
    return sortedWith(if (descending) order.reversed() else order)
}
