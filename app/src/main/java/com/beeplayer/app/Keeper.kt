package com.beeplayer.app

import android.content.Context
import androidx.compose.runtime.*
import com.beeplayer.app.engine.ByteSource
import com.beeplayer.app.engine.KeptSong
import java.io.File
import java.util.concurrent.Executors

/** Saves network songs on this phone while they play, and the next ones before they are needed. */
object Keeper {
    private val open = HashMap<String, KeptSong>()
    private val held = HashMap<String, () -> Unit>()
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "bee-ahead").apply { isDaemon = true } }
    @Volatile private var plan = 0
    /** Goes up when a song was saved or removed, so screens look again. */
    var version by mutableIntStateOf(0); private set

    private fun dir(c: Context) = File(c.cacheDir, "songs")
    private fun file(c: Context, s: Song) = File(dir(c), hash("${s.key}|${s.size}|${s.added}"))
    fun saved(c: Context, s: Song) = file(c, s).let { it.exists() && it.length() == s.size }
    fun used(c: Context) = dir(c).listFiles()?.sumOf { it.length() } ?: 0
    private fun changed() { android.os.Handler(android.os.Looper.getMainLooper()).post { version++ } }

    /** The song from its saved copy, which fills while it is read. Null when there is no room for one. */
    fun source(c: Context, s: Song): ByteSource? {
        if (s.size <= 0) return null
        val f = file(c, s)
        synchronized(open) {
            val k = open[s.key] ?: run {
                if (!saved(c, s)) {
                    trim(c, s.size)
                    if (c.cacheDir.usableSpace < s.size + 200_000_000L) return null
                }
                KeptSong(f, s.size, { Network.open(s) }, onDone = { changed() }).also { open[s.key] = it }
            }
            k.use()
            return k.source { synchronized(open) { if (k.release()) open.remove(s.key) } }
        }
    }

    /** Saves [songs] one after the other. The first one is the song that plays. */
    fun ahead(c: Context, songs: List<Song>) {
        val mine = ++plan
        worker.execute {
            if (mine != plan) return@execute
            val keep = songs.filter { it.onNetwork }
            for (s in keep) {
                if (mine != plan) return@execute
                if (!saved(c, s) && s.key !in held) {
                    val src = source(c, s) ?: break
                    held[s.key] = { src.close() }
                }
                // Songs that left the plan end here, after the new ones took over what they share.
                (held.keys - keep.map { it.key }.toSet()).toList().forEach { held.remove(it)?.invoke() }
                val k = synchronized(open) { open[s.key] } ?: continue
                if (!k.finish { mine == plan }) return@execute
                held.remove(s.key)?.invoke()
            }
            (held.keys - keep.map { it.key }.toSet()).toList().forEach { held.remove(it)?.invoke() }
        }
    }

    /** Removes the songs not heard for the longest time, until [more] bytes fit. */
    private fun trim(c: Context, more: Long) {
        val busy = open.keys.mapTo(HashSet()) { it }
        val names = Player.songs.filter { it.key in busy }.map { file(c, it).name }.toSet()
        val files = dir(c).listFiles()?.sortedBy { it.lastModified() } ?: return
        var size = files.sumOf { it.length() } + more
        val limit = Prefs.keepMb * 1_000_000L
        for (f in files) {
            if (size <= limit) break
            if (f.name.removeSuffix(".part") in names) continue
            size -= f.length(); f.delete()
        }
    }

    /** Leftovers from a time when the app was closed in the middle of a song. */
    fun clean(c: Context) = worker.execute { synchronized(open) { if (open.isEmpty()) dir(c).listFiles()?.filter { it.name.endsWith(".part") }?.forEach { it.delete() } } }

    fun clear(c: Context) = worker.execute {
        synchronized(open) { if (open.isEmpty()) dir(c).listFiles()?.forEach { it.delete() } else dir(c).listFiles()?.filter { !it.name.endsWith(".part") }?.forEach { it.delete() } }
        changed()
    }
}
