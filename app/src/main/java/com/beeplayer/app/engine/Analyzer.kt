package com.beeplayer.app.engine

import kotlin.math.*

/** In-place radix-2 FFT. */
class Fft(val size: Int) {
    private val cosT = DoubleArray(size / 2) { cos(2 * PI * it / size) }
    private val sinT = DoubleArray(size / 2) { sin(2 * PI * it / size) }
    val window = DoubleArray(size) { 0.5 - 0.5 * cos(2 * PI * it / size) }

    fun run(re: DoubleArray, im: DoubleArray) {
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t; val u = im[i]; im[i] = im[j]; im[j] = u }
        }
        var len = 2
        while (len <= size) {
            val step = size / len
            for (i in 0 until size step len) for (k in 0 until len / 2) {
                val a = i + k; val b = a + len / 2
                val c = cosT[k * step]; val s = -sinT[k * step]
                val x = re[b] * c - im[b] * s; val y = re[b] * s + im[b] * c
                re[b] = re[a] - x; im[b] = im[a] - y; re[a] += x; im[a] += y
            }
            len = len shl 1
        }
    }
}

/** What the listener hears at one moment. Levels are in dB below full scale. */
class LiveFrame(
    val at: Long,
    val bands: FloatArray,
    val peakL: Float, val peakR: Float, val rmsL: Float, val rmsR: Float,
    val kbps: Int, val usedBits: Int, val topHz: Float, val reductionDb: Float,
    /** About the recording itself, before any processing, since the song began or was last moved. */
    val recording: Recording
)

data class Recording(val clips: Int, val peakDb: Float, val loudnessDb: Float) { val dynamicsDb get() = peakDb - loudnessDb }

/** Measures the signal on its way to the output, about 25 times a second. */
class Analyzer(private val rate: Int) {
    companion object {
        const val BANDS = 72
        const val FLOOR = -110f
        fun edge(i: Int, rate: Int) = 20.0 * (rate / 2.0 / 20.0).pow(i.toDouble() / BANDS)
    }

    private val fft = Fft(if (rate > 100_000) 8192 else 4096)
    private val left = DoubleArray(fft.size)
    private val re = DoubleArray(fft.size)
    private val im = DoubleArray(fft.size)
    private var fill = 0
    private val hop = rate / 25
    private var count = 0
    private var frames = 0L
    private var pl = 0.0; private var pr = 0.0; private var sl = 0.0; private var sr = 0.0

    // Bitrate and bit use over the last half second or so.
    private val recent = ArrayDeque<IntArray>()   // frames, bytes, mask
    private var recentFrames = 0
    private var seen = 0L
    private var kbps = 0
    private var used = 0
    private var topHz = 0f

    private val ring = ArrayDeque<LiveFrame>()
    private val history = ArrayDeque<LongArray>() // position, kbps

    private var clips = 0; private var runL = 0; private var runR = 0
    private var top = 0.0; private var energy = 0.0; private var heard = 0L

    /** Checks the untouched recording. Three or more samples in a row at the limit count as one clip. */
    fun recording(x: DoubleArray, n: Int) {
        for (i in 0 until n) {
            val l = abs(x[2 * i]); val r = abs(x[2 * i + 1])
            if (l >= .9999) { if (++runL == 3) clips++ } else runL = 0
            if (r >= .9999) { if (++runR == 3) clips++ } else runR = 0
            top = max(top, max(l, r)); energy += l * l + r * r
        }
        heard += n
    }

    /** Tells the analyzer about the file data behind the next samples. */
    fun source(frames: Int, bytes: Int, mask: Int, bits: Int, sourceRate: Int) {
        // Phone decoders swallow a few packets before the first sound comes out. Skip those, or the bitrate reads far too high.
        seen += frames
        if (seen < sourceRate / 8) return
        recent.addLast(intArrayOf(frames, bytes, mask)); recentFrames += frames
        while (recent.size > 1 && recentFrames - recent.first()[0] > sourceRate / 2) recentFrames -= recent.removeFirst()[0]
        var total = 0L; var or = 0
        recent.forEach { total += it[1]; or = or or it[2] }
        kbps = if (recentFrames < sourceRate / 5) 0 else (total * 8 * sourceRate / recentFrames / 1000).toInt()
        used = if (bits == 0 || or == 0) 0 else 32 - Integer.numberOfTrailingZeros(or)
    }

    fun newTrack() { recent.clear(); recentFrames = 0; seen = 0; kbps = 0; topHz = 0f; clips = 0; top = 0.0; energy = 0.0; heard = 0 }

    @Synchronized fun clear() { ring.clear(); history.clear(); frames = 0; count = 0 }

    fun process(x: DoubleArray, n: Int, reductionDb: Double) {
        for (i in 0 until n) {
            val l = x[2 * i]; val r = x[2 * i + 1]
            left[fill] = (l + r) / 2; fill = (fill + 1) % fft.size
            pl = max(pl, abs(l)); pr = max(pr, abs(r)); sl += l * l; sr += r * r
            frames++
            if (++count == hop) { publish(reductionDb.toFloat()); count = 0; pl = 0.0; pr = 0.0; sl = 0.0; sr = 0.0 }
        }
    }

    private fun db(v: Double) = max(FLOOR.toDouble(), 20 * log10(max(v, 1e-9))).toFloat()

    private fun publish(reduction: Float) {
        val n = fft.size
        for (i in 0 until n) { re[i] = left[(fill + i) % n] * fft.window[i]; im[i] = 0.0 }
        fft.run(re, im)
        val bands = FloatArray(BANDS)
        val perBin = rate.toDouble() / n
        val scale = 4.0 / n     // Hann window: a full-scale sine reads 0 dB
        for (b in 0 until BANDS) {
            val from = edge(b, rate) / perBin; val to = edge(b + 1, rate) / perBin
            var best = 0.0
            for (k in max(1, from.roundToInt())..max(from.roundToInt(), to.roundToInt() - 1).coerceIn(1, n / 2 - 1))
                best = max(best, re[k] * re[k] + im[k] * im[k])
            bands[b] = db(sqrt(best) * scale)
        }
        val quiet = (10.0.pow(-95 / 20.0) / scale).pow(2)
        for (k in n / 2 - 1 downTo 1) if (re[k] * re[k] + im[k] * im[k] > quiet) { topHz = max(topHz, (k * perBin).toFloat()); break }
        val frame = LiveFrame(frames, bands, db(pl), db(pr), db(sqrt(sl / hop)), db(sqrt(sr / hop)), kbps, used, topHz, reduction,
            Recording(clips, db(top), db(sqrt(energy / max(1L, heard * 2)))))
        synchronized(this) {
            ring.addLast(frame)
            while (ring.size > 60) ring.removeFirst()
            if (kbps > 0 && (history.isEmpty() || frames - history.last()[0] >= rate / 4)) history.addLast(longArrayOf(frames, kbps.toLong()))
            while (history.size > 260) history.removeFirst()
        }
    }

    /** The newest frame that has already reached the output at frame [head]. */
    @Synchronized fun at(head: Long): LiveFrame? = ring.lastOrNull { it.at <= head } ?: ring.firstOrNull()

    /** Bitrate in kbps, four values a second, for the last minute. */
    @Synchronized fun bitrates(head: Long): IntArray =
        history.filter { it[0] <= head }.takeLast(240).map { it[1].toInt() }.toIntArray()
}
