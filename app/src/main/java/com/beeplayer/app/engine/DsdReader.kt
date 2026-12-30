package com.beeplayer.app.engine

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/**
 * Plays DSD files (.dsf and uncompressed .dff). DSD stores one bit at a very high rate, so it is
 * turned into PCM at 1/16 of that rate: 176.4 kHz for DSD64.
 */
class DsdReader(private val source: ByteSource) : PcmSource {
    private var channels = 0
    private var dsdRate = 0
    private var dataAt = 0L
    private var bytesPerChannel = 0L
    private var blockSize = 0          // DSF groups each channel's bytes in blocks; 0 means byte by byte (DFF)
    private var lsbFirst = false
    private var next = 0L              // next byte per channel
    private val chunk: Int
    private val raw: ByteArray
    private val history: Array<ByteArray>
    private val tables: Array<FloatArray>
    override val format: TrackFormat

    init {
        try { parse() } catch (e: Exception) { source.close(); throw e }
        chunk = if (blockSize > 0) blockSize else 4096
        raw = ByteArray(chunk * channels)
        history = Array(channels) { ByteArray(TAPS + chunk) }
        tables = tablesFor(lsbFirst)
        clear()
        format = TrackFormat("DSD${dsdRate / 44100}", true, dsdRate / 16, channels, 0, bytesPerChannel * 8000 / dsdRate, false)
    }

    private fun parse() {
        val head = source.readFully(0, 16)
        when (String(head, 0, 4, Charsets.ISO_8859_1)) {
            "DSD " -> {
                val f = ByteBuffer.wrap(source.readFully(28, 52)).order(ByteOrder.LITTLE_ENDIAN)
                if (f.getInt(16) != 0) throw IOException("Unsupported DSF format")
                channels = f.getInt(24); dsdRate = f.getInt(28); lsbFirst = f.getInt(32) == 1
                bytesPerChannel = f.getLong(36) / 8; blockSize = f.getInt(44)
                dataAt = 28 + f.getLong(4) + 12
            }
            "FRM8" -> {
                var at = 16L
                while (dataAt == 0L) {
                    val h = ByteBuffer.wrap(source.readFully(at, 12))
                    val id = String(h.array(), 0, 4, Charsets.ISO_8859_1); val size = h.getLong(4)
                    at += 12
                    if (id == "PROP") {
                        var p = at + 4
                        while (p < at + size) {
                            val q = ByteBuffer.wrap(source.readFully(p, 12))
                            val part = String(q.array(), 0, 4, Charsets.ISO_8859_1); val n = q.getLong(4)
                            val d = ByteBuffer.wrap(source.readFully(p + 12, 4))
                            when (part) {
                                "FS  " -> dsdRate = d.getInt(0)
                                "CHNL" -> channels = d.getShort(0).toInt()
                                "CMPR" -> if (String(d.array(), Charsets.ISO_8859_1) != "DSD ") throw IOException("Compressed DFF (DST) files are not supported")
                            }
                            p += 12 + n + (n and 1)
                        }
                    } else if (id == "DSD ") { dataAt = at; bytesPerChannel = minOf(size, source.length - at) / maxOf(1, channels) }
                    at += size + (size and 1)
                }
            }
            else -> throw IOException("Not a DSD file")
        }
        if (channels !in 1..8 || dsdRate < 2_000_000 || dsdRate > 50_000_000 || blockSize !in 0..65536) throw IOException("Unsupported DSD format")
    }

    /** DSD silence is alternating bits, not zeros. */
    private fun clear() { history.forEach { it.fill(0x69) } }

    override fun read(block: PcmBlock): Boolean {
        if (next >= bytesPerChannel) return false
        val count = minOf(chunk.toLong(), bytesPerChannel - next).toInt() and 1.inv()
        if (count == 0) return false
        val at = dataAt + next * channels
        val want = if (blockSize > 0) raw.size else count * channels
        var got = 0
        while (got < want) { val n = source.read(at + got, raw, got, want - got); if (n <= 0) break; got += n }
        if (got < want && blockSize > 0 || got == 0) return false
        val usable = if (blockSize > 0) count else got / channels and 1.inv()
        val frames = usable / 2            // 16 bits in, one sample out
        block.reserve(frames * channels)
        for (c in 0 until channels) {
            val h = history[c]
            if (blockSize > 0) System.arraycopy(raw, c * blockSize, h, TAPS, usable)
            else for (i in 0 until usable) h[TAPS + i] = raw[i * channels + c]
            for (i in 0 until frames) {
                val end = 2 * i + 2
                var sum = 0.0
                for (k in 0 until TAPS) sum += tables[k][h[end + k].toInt() and 0xff]
                block.samples[i * channels + c] = sum
            }
            System.arraycopy(h, usable, h, 0, TAPS)
        }
        block.frames = frames
        block.positionUs = next * 8 * 1_000_000 / dsdRate
        block.fileBytes = usable * channels
        block.bitMask = 0
        next += usable
        return true
    }

    override fun seek(ms: Long) {
        next = (ms * dsdRate / 8000).coerceIn(0, bytesPerChannel) / chunk * chunk
        clear()
    }

    override fun close() = source.close()

    private companion object {
        const val TAPS = 96                // bytes, so 768 one-bit taps

        /** A low-pass filter, with the sum for every possible byte worked out in advance. */
        fun tablesFor(lsbFirst: Boolean): Array<FloatArray> {
            val n = TAPS * 8
            // Passes up to about 1/110 of the DSD rate (25 kHz for DSD64) and is silent by half the output rate.
            val cut = 1 / 64.0
            fun i0(x: Double): Double { var s = 1.0; var t = 1.0; var k = 1; while (t > 1e-12 * s) { t *= (x / 2 / k).pow(2); s += t; k++ }; return s }
            val beta = 11.0
            val h = DoubleArray(n) { i ->
                val x = i - (n - 1) / 2.0
                val sinc = sin(2 * PI * cut * x) / (PI * x)
                sinc * i0(beta * sqrt(1 - (2 * x / (n - 1)).pow(2))) / i0(beta)
            }
            val sum = h.sum()
            return Array(TAPS) { k ->
                FloatArray(256) { b ->
                    var v = 0.0
                    for (j in 0 until 8) {
                        val bit = if (lsbFirst) b shr j and 1 else b shr (7 - j) and 1
                        v += h[k * 8 + j] / sum * if (bit == 1) 1.0 else -1.0
                    }
                    v.toFloat()
                }
            }
        }
    }
}
