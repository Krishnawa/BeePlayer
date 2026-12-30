package com.beeplayer.app

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaDescription
import android.media.browse.MediaBrowser.MediaItem
import android.os.Bundle
import com.beeplayer.app.engine.Mood
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The library as Android Auto shows it. Lists are short, because drivers should not scroll. */
object CarLibrary {
    const val ROOT = "root"
    private const val MOST = 100
    /** Separates the parts of an id. It cannot be typed into a tag. */
    private const val CUT = "\u001f"

    private fun folder(id: String, title: String, about: String? = null, grid: Boolean = false) = MediaItem(
        MediaDescription.Builder().setMediaId(id).setTitle(title).setSubtitle(about)
            .setExtras(Bundle().apply { if (grid) putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 2) }).build(),
        MediaItem.FLAG_BROWSABLE)

    private fun small(c: Bitmap?) = c?.let { Bitmap.createScaledBitmap(it, 160, 160, true) }

    private fun song(s: Song, from: String) = MediaItem(
        MediaDescription.Builder().setMediaId("song$CUT$from$CUT${s.key}").setTitle(s.title).setSubtitle(s.artist)
            // Only covers already in memory: a car waits for the whole list.
            .setIconBitmap(small(Covers.peek(s))).build(), MediaItem.FLAG_PLAYABLE)

    /** The songs behind a folder id. */
    private fun songs(id: String): List<Song> {
        val all = Player.songs
        val name = id.substringAfter(CUT, "")
        return when (id.substringBefore(CUT)) {
            "recent" -> all.sortedByDescending { it.added }
            "album" -> all.filter { it.album == name }.sortedBy { it.track }
            "artist" -> all.filter { it.artist == name }.sortedFor(SortBy.Album, false)
            else -> all.sortedFor(SortBy.Title, false)
        }.take(MOST)
    }

    suspend fun children(c: Context, id: String): List<MediaItem> = withContext(Dispatchers.Default) {
        val all = Player.songs
        when (id) {
            ROOT -> listOf(folder("moods", "Moods"), folder("recent", "Recent"), folder("albums", "Albums", grid = true), folder("artists", "Artists"))
            "moods" -> listOf(play("shuffle", "Shuffle everything", songCount(all.size))) + Mood.entries.mapNotNull { m ->
                val n = all.count { Moods.map.mood(it.key) == m }
                if (n > 0) play("mood$CUT${m.name}", m.label, "${m.hint}, ${songCount(n)}") else null
            }
            "albums" -> all.groupBy { it.album }.toSortedMap(String.CASE_INSENSITIVE_ORDER).entries.take(MOST).map { (a, l) -> folder("album$CUT$a", a, l.first().artist) }
            "artists" -> all.groupBy { it.artist }.toSortedMap(String.CASE_INSENSITIVE_ORDER).entries.take(MOST).map { (a, l) -> folder("artist$CUT$a", a, songCount(l.size)) }
            else -> songs(id).map { song(it, id) }
        }
    }

    private fun play(id: String, title: String, about: String) =
        MediaItem(MediaDescription.Builder().setMediaId(id).setTitle(title).setSubtitle(about).build(), MediaItem.FLAG_PLAYABLE)

    private fun playMood(m: Mood) = kotlin.concurrent.thread {
        val list = Moods.playlist(m, Player.songs)
        android.os.Handler(android.os.Looper.getMainLooper()).post { start(list) }
    }
    private fun start(list: List<Song>) { list.firstOrNull()?.let { Player.play(it, list) } }

    fun play(id: String) {
        when (id.substringBefore(CUT)) {
            "shuffle" -> start(Player.songs.shuffled())
            "mood" -> Mood.entries.firstOrNull { it.name == id.substringAfter(CUT) }?.let { playMood(it) }
            "song" -> {
                val key = id.substringAfterLast(CUT)
                val list = songs(id.substringAfter(CUT).substringBeforeLast(CUT))
                (list.firstOrNull { it.key == key } ?: Player.songs.firstOrNull { it.key == key })?.let { Player.play(it, if (it in list) list else listOf(it)) }
            }
        }
    }

    /** "Play calm music" and "play Arijit Singh" both work. An empty request carries on, or shuffles. */
    fun search(query: String) {
        val q = query.trim()
        if (q.isEmpty()) { if (Player.current != null) Player.resume() else start(Player.songs.shuffled()); return }
        val mood = Mood.entries.firstOrNull { q.contains(it.label, true) }
        val all = Player.songs
        val hits = all.filter { it.title.equals(q, true) }.ifEmpty { all.filter { it.artist.contains(q, true) } }
            .ifEmpty { all.filter { it.album.contains(q, true) } }.ifEmpty { all.filter { it.title.contains(q, true) } }
        if (hits.isNotEmpty()) start(hits) else if (mood != null) playMood(mood)
    }
}
