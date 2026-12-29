package com.beeplayer.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import android.util.Size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.beeplayer.app.engine.FlacDecoder
import com.beeplayer.app.engine.readFully
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer

/** Album covers: the listener's own, then the song's, then one beside it, then one from the web. */
object Covers {
    private val cache = object : LruCache<String, Bitmap>(48 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }
    private val missing = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val gate = Semaphore(4)
    var version by mutableIntStateOf(0); private set

    private fun albumKey(s: Song) = if (s.album.startsWith("Unknown")) s.key else "${s.artist}|${s.album}"
    private fun own(c: Context, s: Song) = File(File(c.filesDir, "covers").apply { mkdirs() }, "own-" + hash(albumKey(s)))

    fun peek(song: Song): Bitmap? = cache.get(albumKey(song))

    suspend fun small(c: Context, song: Song): Bitmap? {
        val key = albumKey(song)
        cache.get(key)?.let { return it }
        if (key in missing) return null
        return gate.withPermit {
            cache.get(key) ?: withContext(Dispatchers.IO) {
                val b = own(c, song).takeIf { it.exists() }?.let { still(ImageDecoder.createSource(it)) }
                    ?: (if (song.onNetwork) null else runCatching {
                        c.contentResolver.loadThumbnail(Uri.parse(song.uri), Size(512, 512), null) }.getOrNull())
                    ?: embedded(c, song)?.let { still(ImageDecoder.createSource(ByteBuffer.wrap(it))) }
                    ?: beside(song)?.let { still(ImageDecoder.createSource(ByteBuffer.wrap(it))) }
                b?.also { cache.put(key, it) }
            }
        } ?: CoverFinder.find(c, song)?.let { f -> withContext(Dispatchers.IO) { still(ImageDecoder.createSource(f)) } }
            ?.also { cache.put(key, it) }
            ?: null.also { missing += key }
    }

    /** The full cover, when it is an animated GIF or WebP. */
    suspend fun animated(c: Context, song: Song): Drawable? = withContext(Dispatchers.IO) {
        val f = own(c, song)
        val source = if (f.exists()) ImageDecoder.createSource(f)
            else (embedded(c, song)?.takeIf { moves(it) }
                ?: if (song.onNetwork) Network.beside(song, listOf("cover.gif", "cover.webp", "folder.gif", "folder.webp")) else null)
                ?.let { ImageDecoder.createSource(ByteBuffer.wrap(it)) }
        source?.let {
            runCatching {
                ImageDecoder.decodeDrawable(it) { d, info, _ ->
                    val side = maxOf(info.size.width, info.size.height)
                    if (side > 1000) d.setTargetSampleSize(Integer.highestOneBit(side / 500))
                }
            }.getOrNull() as? AnimatedImageDrawable
        }
    }

    private fun moves(b: ByteArray): Boolean {
        val head = String(b, 0, minOf(b.size, 64), Charsets.ISO_8859_1)
        return head.startsWith("GIF8") || head.startsWith("RIFF") && "WEBP" in head && "ANIM" in head
    }

    private fun still(s: ImageDecoder.Source): Bitmap? = runCatching {
        ImageDecoder.decodeBitmap(s) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val side = maxOf(info.size.width, info.size.height)
            if (side > 600) d.setTargetSize(maxOf(1, info.size.width * 600 / side), maxOf(1, info.size.height * 600 / side))
        }
    }.getOrNull()

    private fun embedded(c: Context, song: Song): ByteArray? = runCatching {
        val bytes = openBytes(c, song)
        if (song.extension == "FLAC") FlacDecoder(bytes).use { d ->
            d.tags.takeIf { it.pictureAt > 0 && it.pictureSize in 1..30_000_000 }?.let { bytes.readFully(it.pictureAt, it.pictureSize) }
        } else bytes.use {
            val r = MediaMetadataRetriever()
            try { r.setDataSource(MediaBytes(it)); r.embeddedPicture } finally { r.release() }
        }
    }.getOrNull()

    private fun beside(song: Song): ByteArray? = if (!song.onNetwork) null
        else Network.beside(song, listOf("cover.jpg", "folder.jpg", "cover.png", "folder.png", "front.jpg", "Cover.jpg", "Folder.jpg"))

    /** Uses the picture at [uri] for the whole album. Null goes back to the original. */
    fun choose(c: Context, song: Song, uri: Uri?) {
        val f = own(c, song)
        if (uri == null) f.delete()
        else runCatching { c.contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } } }
        cache.remove(albumKey(song)); missing -= albumKey(song); version++
    }

    fun retryMissing() { missing.clear(); version++ }
}
