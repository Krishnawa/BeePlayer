package com.beeplayer.app.engine

import java.io.Closeable
import java.io.IOException

/** Random-access bytes: a file on the phone or on the network. */
interface ByteSource : Closeable {
    val length: Long
    /** Reads up to [count] bytes at [position]. Returns -1 at the end. */
    fun read(position: Long, buffer: ByteArray, offset: Int, count: Int): Int
}

fun ByteSource.readFully(position: Long, count: Int): ByteArray {
    val out = ByteArray(count)
    var done = 0
    while (done < count) {
        val n = read(position + done, out, done, count - done)
        if (n <= 0) throw IOException("Unexpected end of file")
        done += n
    }
    return out
}

/**
 * Reads ahead on its own thread, so a slow moment on the network does not interrupt the music.
 * Keeps [ahead] chunks in front of the reader and a few behind it.
 */
class PrefetchSource(private val inner: ByteSource, private val chunkSize: Int = 1 shl 18, private val ahead: Int = 32) :
    ByteSource {
    override val length = inner.length
    private val lock = Object()
    private val chunks = HashMap<Long, ByteArray>()
    private var wanted = 0L
    private var failure: IOException? = null
    private var closed = false
    private val lastChunk = if (length <= 0) -1L else (length - 1) / chunkSize

    private val worker = Thread({ work() }, "bee-prefetch").apply { isDaemon = true; start() }

    private fun work() {
        var retries = 0
        while (true) {
            val next: Long
            synchronized(lock) {
                while (true) {
                    if (closed) return
                    chunks.keys.removeAll { it < wanted - 2 || it > wanted + ahead }
                    val missing = (wanted..minOf(wanted + ahead, lastChunk)).firstOrNull { it !in chunks }
                    if (missing != null && failure == null) { next = missing; break }
                    lock.wait()
                }
            }
            try {
                val start = next * chunkSize
                val data = inner.readFully(start, minOf(chunkSize.toLong(), length - start).toInt())
                synchronized(lock) { chunks[next] = data; lock.notifyAll() }
                retries = 0
            } catch (e: Exception) {
                if (retries++ < 3) {
                    synchronized(lock) { if (!closed) lock.wait(400L * retries) }
                } else {
                    retries = 0
                    synchronized(lock) { failure = IOException(e.message ?: "Network read failed", e); lock.notifyAll() }
                }
            }
        }
    }

    override fun read(position: Long, buffer: ByteArray, offset: Int, count: Int): Int {
        if (position >= length) return -1
        val index = position / chunkSize
        val chunk = synchronized(lock) {
            if (wanted != index) { wanted = index; lock.notifyAll() }
            while (index !in chunks) {
                if (closed) throw IOException("Closed")
                failure?.let { failure = null; throw it }
                lock.wait()
            }
            chunks[index]!!
        }
        val from = (position - index * chunkSize).toInt()
        val n = minOf(count, chunk.size - from)
        System.arraycopy(chunk, from, buffer, offset, n)
        return n
    }

    override fun close() {
        synchronized(lock) { closed = true; lock.notifyAll() }
        // A blocked network read may take seconds to fail, so the worker closes the file, not the caller.
        Thread({ worker.join(); runCatching { inner.close() } }, "bee-close").apply { isDaemon = true }.start()
    }
}
