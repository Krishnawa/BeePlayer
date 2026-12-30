package com.beeplayer.app.engine

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Reads WAV files (integer and float PCM, any size) without a system decoder. */
class WavReader(private val source: ByteSource) : PcmSource {
    private var kind = 0
    private var channels = 0
    private var rate = 0
    private var bits = 0
    private var frameBytes = 0
    private var dataAt = 0L
    private var dataSize = 0L
    private var frame = 0L
    private val bytes: ByteArray
    override val format: TrackFormat

    init {
        try { parse() } catch (e: Exception) { source.close(); throw e }
        bytes = ByteArray(4096 * frameBytes)
        format = TrackFormat("WAV", true, rate, channels, bits, dataSize / frameBytes * 1000 / rate, bits <= 32)
    }

    private fun parse() {
        val head = source.readFully(0, 12)
        val name = String(head, 0, 4, Charsets.ISO_8859_1)
        if (name != "RIFF" && name != "RF64" || String(head, 8, 4, Charsets.ISO_8859_1) != "WAVE")
            throw IOException("Not a WAV file")
        var at = 12L
        var bigSize = 0L
        while (true) {
            val h = ByteBuffer.wrap(source.readFully(at, 8)).order(ByteOrder.LITTLE_ENDIAN)
            val id = String(h.array(), 0, 4, Charsets.ISO_8859_1)
            val size = h.getInt(4).toLong() and 0xffffffffL
            at += 8
            when (id) {
                "ds64" -> bigSize = le(at, 16).getLong(8)
                "fmt " -> {
                    val f = le(at, minOf(size, 40).toInt())
                    kind = f.getShort(0).toInt() and 0xffff
                    channels = f.getShort(2).toInt()
                    rate = f.getInt(4)
                    frameBytes = f.getShort(12).toInt()
                    bits = f.getShort(14).toInt()
                    if (kind == 0xfffe && size >= 26) kind = f.getShort(24).toInt() and 0xffff
                }
                "data" -> {
                    dataAt = at
                    dataSize = if (size == 0xffffffffL && bigSize > 0) bigSize else size
                    dataSize = minOf(dataSize, source.length - at)
                    break
                }
            }
            at += size + (size and 1)
        }
        val ok = rate > 0 && channels > 0 && frameBytes == channels * ((bits + 7) / 8) &&
            (kind == 1 && bits in 8..32 || kind == 3 && (bits == 32 || bits == 64))
        if (!ok) throw IOException("Unsupported WAV format")
    }

    private fun le(at: Long, n: Int) = ByteBuffer.wrap(source.readFully(at, n)).order(ByteOrder.LITTLE_ENDIAN)

    override fun read(block: PcmBlock): Boolean {
        val left = dataSize / frameBytes - frame
        if (left <= 0) return false
        val want = minOf(left, 4096L).toInt() * frameBytes
        var got = 0
        while (got < want) {
            val n = source.read(dataAt + frame * frameBytes + got, bytes, got, want - got)
            if (n <= 0) break
            got += n
        }
        val frames = got / frameBytes
        if (frames == 0) return false
        val count = frames * channels
        block.reserve(count)
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var mask = 0
        for (i in 0 until count) {
            block.samples[i] = if (kind == 3) {
                if (bits == 32) b.float.toDouble() else b.double
            } else {
                // Left-align to 32 bits.
                val v = when (frameBytes / channels) {
                    1 -> ((b.get().toInt() and 0xff) - 128) shl 24
                    2 -> b.short.toInt() shl 16
                    3 -> ((b.get().toInt() and 0xff) shl 8) or ((b.get().toInt() and 0xff) shl 16) or (b.get().toInt() shl 24)
                    else -> b.int
                }
                mask = mask or v
                v / 2147483648.0
            }
        }
        block.frames = frames
        block.bitMask = mask
        block.fileBytes = got
        block.positionUs = frame * 1_000_000 / rate
        frame += frames
        return true
    }

    override fun seek(ms: Long) { frame = (ms * rate / 1000).coerceIn(0, dataSize / frameBytes) }
    override fun close() = source.close()
}
