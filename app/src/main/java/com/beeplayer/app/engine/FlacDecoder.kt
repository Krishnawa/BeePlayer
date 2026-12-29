package com.beeplayer.app.engine

import java.io.EOFException
import java.io.IOException

/**
 * BeePlayer's own FLAC decoder. It returns every bit of 4 to 32-bit files, checks each frame's
 * checksum, and knows the real size of each frame, which the live bitrate graph needs.
 */
class FlacDecoder(private val source: ByteSource) : PcmSource {
    private var minBlock = 0
    private var maxBlock = 0
    private var maxFrame = 0
    private var rate = 0
    private var channels = 0
    private var bits = 0
    var totalSamples = 0L; private set
    private var firstFrame = 0L
    private var seekTable = LongArray(0)   // pairs of sample, offset
    override var tags = Tags(); private set
    override val format: TrackFormat

    // Input window. buf[0] is the byte at file offset bufStart.
    private var buf = ByteArray(1 shl 17)
    private var bufStart = 0L
    private var bufEnd = 0
    private var pos = 0          // next byte to put in the bit cache
    private var cache = 0L       // unread bits, left-aligned
    private var cacheBits = 0
    private var overrun = false

    private var pcm = emptyArray<LongArray>()
    private var skipTo = -1L     // drop samples before this one after a seek
    private var frameSample = 0L
    private var frameSize = 0
    private var frameBits = 0
    private var frameAssign = 0
    private var frameRate = 0

    init {
        try { readMetadata() } catch (e: Exception) { source.close(); throw e }
        format = TrackFormat("FLAC", true, rate, channels, bits,
            if (totalSamples > 0) totalSamples * 1000 / rate else 0, true)
        pcm = Array(channels) { LongArray(maxBlock) }
        jump(firstFrame)
    }

    private fun readMetadata() {
        var at = 0L
        var head = source.readFully(0, 10)
        if (head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte()) {
            at = 10L + ((head[6].toInt() and 0x7f) shl 21) + ((head[7].toInt() and 0x7f) shl 14) +
                ((head[8].toInt() and 0x7f) shl 7) + (head[9].toInt() and 0x7f)
            head = source.readFully(at, 4)
        }
        if (String(head, 0, 4, Charsets.ISO_8859_1) != "fLaC") throw IOException("Not a FLAC file")
        at += 4
        val values = HashMap<String, String>()
        var pictureAt = -1L
        var pictureSize = 0
        var last = false
        while (!last) {
            val h = source.readFully(at, 4)
            last = h[0] < 0
            val type = h[0].toInt() and 0x7f
            val size = u24(h, 1)
            at += 4
            when (type) {
                0 -> {
                    val d = source.readFully(at, 34)
                    minBlock = u16(d, 0); maxBlock = u16(d, 2); maxFrame = u24(d, 7)
                    val packed = be(d, 10, 8)
                    rate = (packed ushr 44).toInt()
                    channels = ((packed ushr 41) and 7).toInt() + 1
                    bits = ((packed ushr 36) and 31).toInt() + 1
                    totalSamples = packed and 0xfffffffffL
                }
                3 -> {
                    val d = source.readFully(at, size)
                    seekTable = LongArray(size / 18 * 2)
                    for (i in 0 until size / 18) {
                        seekTable[i * 2] = be(d, i * 18, 8)
                        seekTable[i * 2 + 1] = be(d, i * 18 + 8, 8)
                    }
                }
                4 -> if (size < 4_000_000) readComments(source.readFully(at, size), values)
                6 -> if (pictureAt < 0 && size > 32) {
                    val d = source.readFully(at, minOf(size, 4096))
                    val mime = be(d, 4, 4).toInt()
                    if (mime in 0..256 && 12 + mime <= d.size) {
                        val text = be(d, 8 + mime, 4).toInt()
                        val from = 8 + mime + 4 + text + 16
                        if (text >= 0 && from in 0..(d.size - 4)) {
                            pictureSize = be(d, from, 4).toInt()
                            pictureAt = at + from + 4
                        }
                    }
                }
            }
            at += size
        }
        if (rate == 0 || maxBlock < 16) throw IOException("Damaged FLAC header")
        firstFrame = at
        tags = Tags(values, pictureAt, pictureSize)
    }

    private fun readComments(d: ByteArray, into: MutableMap<String, String>) {
        fun le(i: Int) = (d[i].toInt() and 0xff) or ((d[i + 1].toInt() and 0xff) shl 8) or
            ((d[i + 2].toInt() and 0xff) shl 16) or ((d[i + 3].toInt() and 0xff) shl 24)
        runCatching {
            var i = 4 + le(0)
            val count = le(i); i += 4
            repeat(count) {
                val n = le(i); i += 4
                val row = String(d, i, n, Charsets.UTF_8); i += n
                val eq = row.indexOf('=')
                if (eq > 0) into.putIfAbsent(row.substring(0, eq).uppercase(), row.substring(eq + 1))
            }
        }
    }

    // ---- Input window ----

    private fun jump(offset: Long) {
        bufStart = offset; bufEnd = 0
        toByte(0)
    }

    private fun toByte(index: Int) { pos = index; cache = 0; cacheBits = 0; overrun = false }

    /** Byte offset in buf of the next unread bit (only valid when byte-aligned). */
    private fun here() = pos - cacheBits / 8

    /** Moves the current byte to the front and makes sure [count] bytes follow, unless the file ends. */
    private fun need(count: Int) {
        val at = here()
        if (bufEnd - at >= count) { toByte(at); return }
        System.arraycopy(buf, at, buf, 0, bufEnd - at)
        bufStart += at; bufEnd -= at
        if (buf.size < count) buf = buf.copyOf(count * 2)
        while (bufEnd < count) {
            val n = source.read(bufStart + bufEnd, buf, bufEnd, buf.size - bufEnd)
            if (n <= 0) break
            bufEnd += n
        }
        toByte(0)
    }

    private fun fill() {
        while (cacheBits <= 56) {
            val b = if (pos < bufEnd) buf[pos].toLong() and 0xff else { if (pos > bufEnd + 16) overrun = true; 0L }
            pos++
            cache = cache or (b shl (56 - cacheBits))
            cacheBits += 8
        }
    }

    private fun bits(n: Int): Int {
        if (n == 0) return 0
        if (cacheBits < n) fill()
        val v = (cache ushr (64 - n)).toInt()
        cache = cache shl n; cacheBits -= n
        return v
    }

    private fun signed(n: Int): Long {
        if (n > 32) {
            val high = signed(n - 32)
            return (high shl 32) or (bits(32).toLong() and 0xffffffffL)
        }
        if (n == 0) return 0
        if (cacheBits < n) fill()
        val v = cache shr (64 - n)
        cache = cache shl n; cacheBits -= n
        return v
    }

    private fun unary(): Int {
        var zeros = 0
        while (true) {
            if (cacheBits == 0) fill()
            val lead = java.lang.Long.numberOfLeadingZeros(cache)
            if (lead < cacheBits) {
                // Two shifts: a single shift by 64 would do nothing.
                cache = (cache shl lead) shl 1; cacheBits -= lead + 1
                return zeros + lead
            }
            zeros += cacheBits
            cache = 0; cacheBits = 0
            if (overrun || zeros > 1 shl 26) throw IOException("Damaged FLAC frame")
        }
    }

    // ---- Frames ----

    /** Parses a frame header at buf index [i]. Returns its length, or 0 if there is no valid header. */
    private fun header(i: Int): Int {
        if (bufEnd - i < 6) return 0
        if (buf[i] != 0xff.toByte() || (buf[i + 1].toInt() and 0xfe) != 0xf8) return 0
        val variable = buf[i + 1].toInt() and 1 == 1
        val b2 = buf[i + 2].toInt() and 0xff
        val b3 = buf[i + 3].toInt() and 0xff
        if (b3 and 1 != 0) return 0
        var p = i + 4
        // Coded number, in extended UTF-8.
        val first = buf[p++].toInt() and 0xff
        var number: Long
        if (first < 0x80) number = first.toLong()
        else {
            val extra = Integer.numberOfLeadingZeros(first.inv() shl 24) - 1
            if (extra !in 1..6 || bufEnd - p < extra + 5) return 0
            number = if (extra >= 6) 0L else (first and ((1 shl (6 - extra)) - 1)).toLong()
            repeat(extra) {
                val b = buf[p++].toInt() and 0xff
                if (b and 0xc0 != 0x80) return 0
                number = (number shl 6) or (b and 0x3f).toLong()
            }
        }
        if (bufEnd - p < 5) return 0
        val size = when (val c = b2 shr 4) {
            0 -> return 0
            1 -> 192
            in 2..5 -> 576 shl (c - 2)
            6 -> (buf[p++].toInt() and 0xff) + 1
            7 -> { p += 2; u16(buf, p - 2) + 1 }
            else -> 256 shl (c - 8)
        }
        val r = when (b2 and 15) {
            0 -> rate
            1 -> 88200; 2 -> 176400; 3 -> 192000; 4 -> 8000; 5 -> 16000; 6 -> 22050
            7 -> 24000; 8 -> 32000; 9 -> 44100; 10 -> 48000; 11 -> 96000
            12 -> (buf[p++].toInt() and 0xff) * 1000
            13 -> { p += 2; u16(buf, p - 2) }
            14 -> { p += 2; u16(buf, p - 2) * 10 }
            else -> return 0
        }
        val depth = when ((b3 shr 1) and 7) { 0 -> bits; 1 -> 8; 2 -> 12; 4 -> 16; 5 -> 20; 6 -> 24; 7 -> 32; else -> return 0 }
        val assign = b3 shr 4
        if (assign > 10 || (if (assign < 8) assign + 1 else 2) != channels) return 0
        if (depth != bits || r != rate || size > maxBlock) return 0
        var crc = 0
        for (k in i until p) crc = CRC8[(crc xor buf[k].toInt()) and 0xff]
        if (crc != (buf[p].toInt() and 0xff)) return 0
        frameSample = if (variable) number else number * minBlock
        frameSize = size; frameBits = depth; frameAssign = assign; frameRate = r
        return p + 1 - i
    }

    /** Moves to the next valid frame header. Returns false at the end of the file. */
    private fun sync(): Boolean {
        while (true) {
            need(1 shl 14)
            if (bufEnd - here() < 6) return false
            var i = here()
            while (i < bufEnd - 20 || (bufStart + bufEnd >= source.length && i < bufEnd - 5)) {
                if (header(i) > 0) { toByte(i); return true }
                i++
            }
            if (bufStart + bufEnd >= source.length) return false
            toByte(i)
        }
    }

    /** Decodes the next frame into pcm. Returns its size in bytes, or 0 at the end. */
    private fun frame(): Int {
        while (sync()) {
            // The largest a frame can be, if the encoder stored it without compression.
            need(maxOf(maxFrame, maxBlock * channels * (bits + 1) / 8 + 64 * channels) + 32)
            val start = here()
            val h = header(start)
            toByte(start + h)
            try {
                for (c in 0 until channels) {
                    val side = (frameAssign == 8 && c == 1) || (frameAssign == 9 && c == 0) || (frameAssign == 10 && c == 1)
                    subframe(pcm[c], frameSize, frameBits + if (side) 1 else 0)
                }
                bits(cacheBits and 7)
                val end = here()
                val wantCrc = bits(16)
                if (overrun || here() > bufEnd) return 0
                var crc = 0
                for (k in start until end) crc = ((crc shl 8) xor CRC16[((crc ushr 8) xor buf[k].toInt()) and 0xff]) and 0xffff
                if (crc != wantCrc) throw IOException("Checksum mismatch")
                stereo()
                return here() - start
            } catch (e: IOException) {
                toByte(start + 1)      // damaged frame: look for the next good one
            } catch (e: IndexOutOfBoundsException) {
                toByte(start + 1)
            }
        }
        return 0
    }

    private fun stereo() {
        if (frameAssign < 8) return
        val a = pcm[0]; val b = pcm[1]
        when (frameAssign) {
            8 -> for (i in 0 until frameSize) b[i] = a[i] - b[i]
            9 -> for (i in 0 until frameSize) a[i] = a[i] + b[i]
            else -> for (i in 0 until frameSize) {
                val side = b[i]
                val mid = (a[i] shl 1) or (side and 1)
                a[i] = (mid + side) shr 1; b[i] = (mid - side) shr 1
            }
        }
    }

    private val coefs = LongArray(32)

    private fun subframe(out: LongArray, n: Int, depth: Int) {
        if (bits(1) != 0) throw IOException("Damaged FLAC frame")
        val type = bits(6)
        val wasted = if (bits(1) == 1) unary() + 1 else 0
        val d = depth - wasted
        if (d < 1) throw IOException("Damaged FLAC frame")
        when {
            type == 0 -> out.fill(signed(d), 0, n)
            type == 1 -> for (i in 0 until n) out[i] = signed(d)
            type in 8..12 -> {
                val order = type - 8
                for (i in 0 until order) out[i] = signed(d)
                residual(out, n, order)
                when (order) {
                    1 -> for (i in 1 until n) out[i] += out[i - 1]
                    2 -> for (i in 2 until n) out[i] += 2 * out[i - 1] - out[i - 2]
                    3 -> for (i in 3 until n) out[i] += 3 * (out[i - 1] - out[i - 2]) + out[i - 3]
                    4 -> for (i in 4 until n) out[i] += 4 * (out[i - 1] + out[i - 3]) - 6 * out[i - 2] - out[i - 4]
                }
            }
            type >= 32 -> {
                val order = type - 31
                for (i in 0 until order) out[i] = signed(d)
                val precision = bits(4) + 1
                if (precision == 16) throw IOException("Damaged FLAC frame")
                val shift = signed(5).toInt()
                if (shift < 0) throw IOException("Damaged FLAC frame")
                // Reversed, so that prediction walks both arrays in the same direction.
                for (i in 0 until order) coefs[order - 1 - i] = signed(precision)
                residual(out, n, order)
                for (i in order until n) {
                    var sum = 0L
                    val from = i - order
                    for (j in 0 until order) sum += coefs[j] * out[from + j]
                    out[i] += sum shr shift
                }
            }
            else -> throw IOException("Damaged FLAC frame")
        }
        if (wasted > 0) for (i in 0 until n) out[i] = out[i] shl wasted
    }

    private fun residual(out: LongArray, n: Int, order: Int) {
        val method = bits(2)
        if (method > 1) throw IOException("Damaged FLAC frame")
        val paramBits = 4 + method
        val escape = (1 shl paramBits) - 1
        val partitions = bits(4)
        val size = n shr partitions
        var i = order
        for (p in 0 until (1 shl partitions)) {
            val end = (p + 1) * size
            val k = bits(paramBits)
            if (k == escape) {
                val raw = bits(5)
                while (i < end) out[i++] = signed(raw)
            } else while (i < end) {
                val u = (unary().toLong() shl k) or (bits(k).toLong() and 0xffffffffL)
                out[i++] = (u ushr 1) xor -(u and 1)
            }
        }
    }

    // ---- Playback ----

    override fun read(block: PcmBlock): Boolean {
        while (true) {
            val bytes = frame()
            if (bytes == 0) return false
            var from = 0
            if (skipTo >= 0) {
                if (frameSample + frameSize <= skipTo) continue
                from = (skipTo - frameSample).coerceAtLeast(0).toInt()
                skipTo = -1
            }
            val n = frameSize - from
            block.reserve(n * channels)
            val scale = 1.0 / (1L shl (bits - 1))
            var mask = 0L
            for (c in 0 until channels) {
                val s = pcm[c]
                var o = c
                for (i in from until frameSize) {
                    val v = s[i]
                    mask = mask or v
                    block.samples[o] = v * scale
                    o += channels
                }
            }
            block.frames = n
            block.bitMask = (mask shl (32 - bits)).toInt()
            block.fileBytes = (bytes.toLong() * n / frameSize).toInt()
            block.positionUs = (frameSample + from) * 1_000_000 / rate
            return true
        }
    }

    override fun seek(ms: Long) {
        var target = ms * rate / 1000
        if (totalSamples > 0) target = target.coerceIn(0, totalSamples - 1)
        var low = firstFrame
        var high = source.length
        for (i in seekTable.indices step 2) {
            if (seekTable[i] < 0) continue   // placeholder
            val offset = firstFrame + seekTable[i + 1]
            if (offset !in firstFrame until source.length) continue
            if (seekTable[i] <= target) low = maxOf(low, offset) else high = minOf(high, offset)
        }
        // Narrow down by looking at real frame headers, so files without a seek table work too.
        while (high - low > 1 shl 16) {
            val mid = (low + high) / 2
            jump(mid)
            if (!sync()) { high = mid; continue }
            val at = bufStart + here()
            if (at >= high || frameSample > target) high = mid else low = at
        }
        jump(low)
        skipTo = target
    }

    override fun close() = source.close()

    private companion object {
        fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xff) shl 8) or (b[i + 1].toInt() and 0xff)
        fun u24(b: ByteArray, i: Int) = ((b[i].toInt() and 0xff) shl 16) or u16(b, i + 1)
        fun be(b: ByteArray, i: Int, n: Int): Long {
            if (i + n > b.size) throw EOFException()
            var v = 0L
            for (k in i until i + n) v = (v shl 8) or (b[k].toLong() and 0xff)
            return v
        }
        val CRC8 = IntArray(256) {
            var c = it
            repeat(8) { c = if (c and 0x80 != 0) (c shl 1) xor 0x07 else c shl 1 }
            c and 0xff
        }
        val CRC16 = IntArray(256) {
            var c = it shl 8
            repeat(8) { c = if (c and 0x8000 != 0) (c shl 1) xor 0x8005 else c shl 1 }
            c and 0xffff
        }
    }
}
