package com.beeplayer.app.engine

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * One network song being saved to [file]. Everyone who reads the song shares this copy. The part being
 * played comes first, then the rest of the song. When the network drops, it keeps trying to reconnect
 * while the music plays on from what is already saved.
 */
class KeptSong(private val file: File, val length: Long, private val connect: () -> ByteSource,
               private val chunkSize: Int = 1 shl 18, private val patience: Long = 45_000, private val onDone: () -> Unit = {}) {
    private val lock = Object()
    private val part = File(file.path + ".part")
    private val chunks = ((length + chunkSize - 1) / chunkSize).toInt()
    private val have = BooleanArray(chunks)
    private var count = 0
    private var wanted = 0
    private var users = 0
    private var closed = false
    private var problem: IOException? = null
    private val disk: RandomAccessFile

    init {
        if (file.exists() && file.length() == length) {
            have.fill(true); count = chunks
            file.setLastModified(System.currentTimeMillis())
            disk = RandomAccessFile(file, "r")
        } else {
            part.parentFile?.mkdirs()
            disk = RandomAccessFile(part, "rw").apply { setLength(length) }
            Thread({ work() }, "bee-keep").apply { isDaemon = true; start() }
        }
    }

    val done get() = synchronized(lock) { count == chunks }
    val share get() = synchronized(lock) { if (chunks == 0) 1f else count / chunks.toFloat() }

    private fun next(): Int {
        for (i in wanted until chunks) if (!have[i]) return i
        for (i in 0 until wanted.coerceAtMost(chunks)) if (!have[i]) return i
        return -1
    }

    private fun work() {
        var source: ByteSource? = null
        var failures = 0
        try {
            while (true) {
                val i = synchronized(lock) { if (closed) return; next() }
                if (i < 0) break
                try {
                    val s = source ?: connect().also { source = it }
                    val from = i.toLong() * chunkSize
                    val data = s.readFully(from, minOf(chunkSize.toLong(), length - from).toInt())
                    synchronized(lock) {
                        if (closed) return
                        disk.seek(from); disk.write(data)
                        have[i] = true; count++; problem = null
                        lock.notifyAll()
                    }
                    failures = 0
                } catch (e: Exception) {
                    runCatching { source?.close() }; source = null
                    synchronized(lock) {
                        problem = e as? IOException ?: IOException(e.message ?: "Network read failed", e)
                        if (!closed) lock.wait(minOf(5000L, 300L shl minOf(failures++, 5)))
                    }
                }
            }
            synchronized(lock) { if (!closed) part.renameTo(file) }
            onDone()
        } finally { runCatching { source?.close() } }
    }

    private fun read(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= length) return -1
        val i = (position / chunkSize).toInt()
        val n = minOf(size.toLong(), (i + 1L) * chunkSize - position, length - position).toInt()
        try {
            synchronized(lock) {
                wanted = i
                val until = System.currentTimeMillis() + if (count == 0) minOf(patience, 20_000L) else patience
                while (!have[i]) {
                    if (closed) throw IOException("Closed")
                    val left = until - System.currentTimeMillis()
                    if (left <= 0) throw problem ?: IOException("The network is too slow")
                    lock.wait(left)
                }
                disk.seek(position)
                return disk.read(buffer, offset, n)
            }
        } catch (e: InterruptedException) { Thread.currentThread().interrupt(); throw IOException("Stopped", e) }
    }

    /** Waits until the whole song is saved. Returns false when [go] says to give up. */
    fun finish(go: () -> Boolean): Boolean {
        synchronized(lock) {
            while (count < chunks) { if (closed || !go()) return false; lock.wait(500) }
            return true
        }
    }

    fun use() { synchronized(lock) { users++ } }
    /** Returns true when nobody uses the song any more, and closes it. */
    fun release(): Boolean = synchronized(lock) {
        if (--users > 0) return false
        closed = true; lock.notifyAll()
        runCatching { disk.close() }
        if (count < chunks) part.delete()
        true
    }

    fun source(onClose: () -> Unit): ByteSource = object : ByteSource {
        private var open = true
        override val length = this@KeptSong.length
        override fun read(position: Long, buffer: ByteArray, offset: Int, count: Int) = this@KeptSong.read(position, buffer, offset, count)
        override fun close() { if (open) { open = false; onClose() } }
    }
}
