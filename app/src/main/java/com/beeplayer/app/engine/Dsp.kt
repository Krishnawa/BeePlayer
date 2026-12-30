package com.beeplayer.app.engine

import kotlin.math.*

enum class BandType(val label: String) { Peak("Bell"), LowShelf("Low shelf"), HighShelf("High shelf"), LowCut("Low cut"), HighCut("High cut") }

data class Band(val freq: Float, val gain: Float = 0f, val q: Float = 1.1f, val type: BandType = BandType.Peak, val on: Boolean = true)

/** Every sound control. Immutable, so the audio thread always sees one consistent set. */
data class SoundSettings(
    val preamp: Float = 0f,          // dB
    val autoHeadroom: Boolean = true,
    val bands: List<Band> = defaultBands(),
    val bass: Float = 0f,            // dB
    val bassFreq: Float = 90f,
    val treble: Float = 0f,          // dB
    val trebleFreq: Float = 9000f,
    val warmth: Float = 0f,          // 0..1
    val width: Float = 1f,           // 0 mono, 1 as recorded, 2 widest
    val crossfeed: Float = 0f,       // 0..1
    val balance: Float = 0f,         // -1 left, 1 right
    val limiter: Boolean = true,
    val replayGain: Boolean = false,
    val lofi: LoFi? = null
) {
    val speed get() = lofi?.speed ?: 1f

    companion object {
        val FREQS = floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
        fun defaultBands() = FREQS.map { Band(it) }
        fun graphic(vararg gains: Float) = FREQS.mapIndexed { i, f -> Band(f, gains.getOrElse(i) { 0f }) }
    }
}

val factoryPresets: List<Pair<String, SoundSettings>> = listOf(
    "Bare" to SoundSettings(),
    "Bloom" to SoundSettings(bands = SoundSettings.graphic(1.5f, 2f, 1f, -.5f, -1f, 0f, .5f, 1f, 1.5f, 2f), warmth = .25f, width = 1.1f),
    "Butter" to SoundSettings(bands = SoundSettings.graphic(1f, 2f, 2f, 1.5f, .5f, 0f, -.5f, -1f, -1f, -.5f), bass = 2f, warmth = .55f),
    "Boom" to SoundSettings(bands = SoundSettings.graphic(3f, 2.5f, 1f, -1f, -1f), bass = 5f, bassFreq = 80f),
    "Ballad" to SoundSettings(bands = SoundSettings.graphic(-3f, -2f, -1f, -.5f, 1f, 2.5f, 3f, 2f, .5f, 0f)),
    "Brilliance" to SoundSettings(bands = SoundSettings.graphic(0f, 0f, 0f, -1f, -.5f, 0f, 1f, 2f, 3f, 3f), treble = 1.5f),
    "Beyond" to SoundSettings(crossfeed = .6f),
    "Bedtime" to SoundSettings(bands = SoundSettings.graphic(-4f, -2f, 0f, 0f, 1f, 1f, 1f, 0f, -1f, -2f), preamp = -4f),
    "Backbeat" to SoundSettings(bands = SoundSettings.graphic(3f, 2.5f, 1f, -1f, -1.5f, -.5f, 1f, 2f, 2.5f, 2.5f)),
    "Baroque" to SoundSettings(bands = SoundSettings.graphic(1f, 1f, 0f, 0f, 0f, 0f, -.5f, -.5f, 1f, 1.5f), width = 1.15f),
    "Bedroom" to SoundSettings(warmth = .5f, width = .85f, lofi = LoFi()),
    "Beatdrop" to SoundSettings(bands = SoundSettings.graphic(3.5f, 3f, 1f, 0f, -1f, 0f, 0f, 1f, 2f, 3f), bass = 2f, width = 1.2f)
)

/** Turns any song into lo-fi while it plays. */
data class LoFi(
    val speed: Float = .88f,     // tape speed: lower is slower and deeper
    val soften: Float = .55f, val wobble: Float = .35f, val dust: Float = .3f, val room: Float = .3f,
    val beats: Float = .45f     // these are 0..1
)

/** Second-order filter (RBJ cookbook), one state per channel, two channels. */
class Biquad {
    private var b0 = 1.0; private var b1 = 0.0; private var b2 = 0.0; private var a1 = 0.0; private var a2 = 0.0
    private var l1 = 0.0; private var l2 = 0.0; private var r1 = 0.0; private var r2 = 0.0

    fun set(type: BandType, freq: Double, gainDb: Double, q: Double, rate: Int) {
        val a = 10.0.pow(gainDb / 40)
        val w = 2 * PI * min(freq, rate * 0.45) / rate
        val c = cos(w)
        val alpha = sin(w) / (2 * max(q, 0.05))
        val k = 2 * sqrt(a) * alpha
        when (type) {
            BandType.Peak -> set(1 + alpha * a, -2 * c, 1 - alpha * a, 1 + alpha / a, -2 * c, 1 - alpha / a)
            BandType.LowShelf -> set(
                a * ((a + 1) - (a - 1) * c + k), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - k),
                (a + 1) + (a - 1) * c + k, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - k)
            BandType.HighShelf -> set(
                a * ((a + 1) + (a - 1) * c + k), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - k),
                (a + 1) - (a - 1) * c + k, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - k)
            BandType.LowCut -> set((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + alpha, -2 * c, 1 - alpha)
            BandType.HighCut -> set((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + alpha, -2 * c, 1 - alpha)
        }
    }

    private fun set(n0: Double, n1: Double, n2: Double, d0: Double, d1: Double, d2: Double) {
        b0 = n0 / d0; b1 = n1 / d0; b2 = n2 / d0; a1 = d1 / d0; a2 = d2 / d0
    }

    fun left(x: Double): Double { val y = b0 * x + l1; l1 = b1 * x - a1 * y + l2; l2 = b2 * x - a2 * y; return y }
    fun right(x: Double): Double { val y = b0 * x + r1; r1 = b1 * x - a1 * y + r2; r2 = b2 * x - a2 * y; return y }

    fun responseDb(freq: Double, rate: Int): Double {
        val w = 2 * PI * freq / rate
        fun power(c0: Double, c1: Double, c2: Double): Double {
            val re = c0 + c1 * cos(w) + c2 * cos(2 * w)
            val im = c1 * sin(w) + c2 * sin(2 * w)
            return re * re + im * im
        }
        return 10 * log10(max(power(b0, b1, b2), 1e-20) / max(power(1.0, a1, a2), 1e-20))
    }
}

/** The tone filters for a set of controls. Used for the sound and for drawing the curve. */
fun toneFilters(s: SoundSettings, rate: Int): List<Biquad> = buildList {
    s.bands.forEach { b ->
        val cut = b.type == BandType.LowCut || b.type == BandType.HighCut
        if (b.on && (cut || b.gain != 0f))
            add(Biquad().apply { set(b.type, b.freq.toDouble(), b.gain.toDouble(), b.q.toDouble(), rate) })
    }
    if (s.bass != 0f) add(Biquad().apply { set(BandType.LowShelf, s.bassFreq.toDouble(), s.bass.toDouble(), .707, rate) })
    if (s.treble != 0f) add(Biquad().apply { set(BandType.HighShelf, s.trebleFreq.toDouble(), s.treble.toDouble(), .707, rate) })
}

/** Response in dB at [points] frequencies from 20 Hz to 20 kHz, evenly spaced on a log scale. */
fun toneCurve(s: SoundSettings, points: Int = 160, rate: Int = 96000): FloatArray {
    val filters = toneFilters(s, rate)
    return FloatArray(points) { i ->
        val f = 20.0 * 1000.0.pow(i / (points - 1.0))
        filters.sumOf { it.responseDb(f, rate) }.toFloat()
    }
}

/**
 * BeeCore's BeeRich mode, in 64-bit floating point at the file's own sample rate:
 * gain, tone filters, warmth, width, crossfeed, balance, then a look-ahead limiter.
 */
class SoundChain(private val rate: Int) {
    private var seen: SoundSettings? = null
    private var seenReplay = 0.0
    private var filters = emptyList<Biquad>()
    private var target = 1.0
    private var gain = -1.0
    private val glide = 1 - exp(-1.0 / (rate * 0.02))
    private var dcL = 0.0; private var dcR = 0.0; private var inL = 0.0; private var inR = 0.0
    private val dc = 1 - 2 * PI * 5 / rate
    private var lowL = 0.0; private var lowR = 0.0
    private val feed = 1 - exp(-2 * PI * 700 / rate)
    private val limiter = Limiter(rate)
    private var tape: Tape? = null
    /** Largest gain reduction in the last block, in dB. */
    val reductionDb get() = limiter.reductionDb

    private fun update(s: SoundSettings, replayDb: Double) {
        if (s === seen && replayDb == seenReplay) return
        seen = s; seenReplay = replayDb
        // New filters start from silence, so reuse the old ones while their number stays the same.
        val fresh = toneFilters(s, rate)
        filters = if (fresh.size == filters.size) {
            var i = 0
            s.bands.forEach { b ->
                val cut = b.type == BandType.LowCut || b.type == BandType.HighCut
                if (b.on && (cut || b.gain != 0f))
                    filters[i++].set(b.type, b.freq.toDouble(), b.gain.toDouble(), b.q.toDouble(), rate)
            }
            if (s.bass != 0f) filters[i++].set(BandType.LowShelf, s.bassFreq.toDouble(), s.bass.toDouble(), .707, rate)
            if (s.treble != 0f) filters[i].set(BandType.HighShelf, s.trebleFreq.toDouble(), s.treble.toDouble(), .707, rate)
            filters
        } else fresh
        val boost = if (s.autoHeadroom) max(0f, toneCurve(s, 128, rate).max()) else 0f
        target = 10.0.pow((s.preamp - boost + if (s.replayGain) replayDb else 0.0) / 20)
        if (gain < 0) gain = target
    }

    fun process(x: DoubleArray, frames: Int, s: SoundSettings, replayDb: Double) {
        update(s, replayDb)
        val f = filters
        val warm = s.warmth * 0.18
        val cross = s.crossfeed * 0.6
        val left = if (s.balance > 0) 1.0 - s.balance else 1.0
        val right = if (s.balance < 0) 1.0 + s.balance else 1.0
        for (i in 0 until frames) {
            gain += (target - gain) * glide
            var l = x[2 * i] * gain
            var r = x[2 * i + 1] * gain
            for (k in f.indices) { l = f[k].left(l); r = f[k].right(r) }
            if (warm > 0) {
                // Gentle even harmonics, like a tube stage, then remove the DC they add.
                val a = l.coerceIn(-1.5, 1.5); val b = r.coerceIn(-1.5, 1.5)
                val wl = l + warm * (a * a - a * a * a * .33)
                val wr = r + warm * (b * b - b * b * b * .33)
                dcL = wl - inL + dc * dcL; inL = wl; l = dcL
                dcR = wr - inR + dc * dcR; inR = wr; r = dcR
            }
            if (s.width != 1f) {
                val mid = (l + r) / 2
                val side = (l - r) / 2 * s.width
                l = mid + side; r = mid - side
            }
            lowL += (l - lowL) * feed; lowR += (r - lowR) * feed
            if (cross > 0) {
                val a = (l + cross * lowR) / (1 + cross)
                r = (r + cross * lowL) / (1 + cross); l = a
            }
            x[2 * i] = l * left; x[2 * i + 1] = r * right
        }
        val lofi = s.lofi
        if (lofi != null) (tape ?: Tape(rate).also { tape = it }).process(x, frames, lofi) else tape = null
        if (s.limiter) limiter.process(x, frames)
        else {
            limiter.idle()
            for (i in 0 until frames * 2) x[i] = x[i].coerceIn(-1.0, 1.0)
        }
    }
}

/** Look-ahead peak limiter. Output never passes the ceiling, and gain moves smoothly. */
class Limiter(rate: Int) {
    private val size = max(16, rate / 250)     // 4 ms
    private val ceiling = 10.0.pow(-0.1 / 20)
    private val delay = DoubleArray(size * 2)
    private val box = DoubleArray(size) { 1.0 }
    private var boxSum = size.toDouble()
    private val minValue = DoubleArray(size + 1)
    private val minTime = LongArray(size + 1)
    private var head = 0; private var tail = 0
    private var time = 0L
    private var at = 0
    private var smooth = 1.0
    private val release = 1 - exp(-1.0 / (rate * 0.12))
    var reductionDb = 0.0; private set

    fun idle() { reductionDb = 0.0 }

    fun process(x: DoubleArray, frames: Int) {
        var lowest = 1.0
        for (i in 0 until frames) {
            val l = x[2 * i]; val r = x[2 * i + 1]
            val peak = max(abs(l), abs(r))
            val need = if (peak > ceiling) ceiling / peak else 1.0
            // Sliding minimum of the needed gain over the look-ahead window.
            while (head != tail && minValue[(tail + size) % (size + 1)] >= need) tail = (tail + size) % (size + 1)
            minValue[tail] = need; minTime[tail] = time; tail = (tail + 1) % (size + 1)
            if (minTime[head] <= time - size) head = (head + 1) % (size + 1)
            time++
            smooth = min(minValue[head], smooth + (1 - smooth) * release)
            boxSum += smooth - box[at]; box[at] = smooth
            val g = min(1.0, boxSum / size)
            // Oldest sample in the window comes out with the averaged gain.
            val out = (at + 1) % size
            delay[2 * at] = l; delay[2 * at + 1] = r
            x[2 * i] = (delay[2 * out] * g).coerceIn(-1.0, 1.0)
            x[2 * i + 1] = (delay[2 * out + 1] * g).coerceIn(-1.0, 1.0)
            at = out
            if (g < lowest) lowest = g
        }
        reductionDb = -20 * log10(lowest)
    }
}

/** Tape speed: resamples with a 4-point curve, so slower also means deeper. */
class Resampler {
    private val old = DoubleArray(8)      // the last four stereo frames
    private var at = 0.0
    var output = DoubleArray(0); private set

    /** Returns the number of frames in [output]. */
    fun process(x: DoubleArray, frames: Int, speed: Double): Int {
        val room = (frames / speed).toInt() + 8
        if (output.size < room * 2) output = DoubleArray(room * 2)
        // Frame i of this view: 0..3 are old frames, then x.
        fun v(i: Int, c: Int) = if (i < 4) old[i * 2 + c] else x[(i - 4) * 2 + c]
        var n = 0
        while (at + 3 < frames + 4) {
            val i = at.toInt(); val t = at - i
            for (c in 0..1) {
                val a = v(i, c); val b = v(i + 1, c); val d = v(i + 2, c); val e = v(i + 3, c)
                output[2 * n + c] = b + .5 * t * (d - a + t * (2 * a - 5 * b + 4 * d - e + t * (3 * (b - d) + e - a)))
            }
            n++; at += speed
        }
        val keep = DoubleArray(8) { v(frames + it / 2, it % 2) }
        System.arraycopy(keep, 0, old, 0, 8)
        at -= frames
        return n
    }
}

/** Softening, pitch wobble, vinyl dust and a small room. */
class Tape(private val rate: Int) {
    private val low = Biquad(); private val low2 = Biquad(); private val thin = Biquad()
    private var soft = -1f
    private val size = rate / 20
    private val delay = DoubleArray(size * 2)
    private var at = 0
    private var phase = 0.0; private var phase2 = 0.0
    private val random = java.util.Random(7)
    private var hiss = 0.0
    private var pop = 0.0; private var popL = 0.0; private var popR = 0.0
    private val popFade = exp(-1.0 / (rate * .0006))
    private val combs = intArrayOf(1557, 1617, 1491, 1422).map { DoubleArray(it * rate / 44100 + 1) }
    private val combs2 = intArrayOf(1580, 1640, 1514, 1445).map { DoubleArray(it * rate / 44100 + 1) }
    private val spots = IntArray(8)
    private val damp = DoubleArray(8)

    private fun room(input: Double, bank: List<DoubleArray>, base: Int): Double {
        var sum = 0.0
        for (k in bank.indices) {
            val b = bank[k]; val i = base + k
            val out = b[spots[i]]
            damp[i] += (out - damp[i]) * .45
            b[spots[i]] = input + damp[i] * .78
            if (++spots[i] == b.size) spots[i] = 0
            sum += out
        }
        return sum * .1
    }

    fun process(x: DoubleArray, frames: Int, s: LoFi) {
        if (s.soften != soft) {
            soft = s.soften
            val f = 16000 * (2200 / 16000.0).pow(s.soften.toDouble())
            low.set(BandType.HighCut, f, 0.0, .6, rate); low2.set(BandType.HighCut, f * 1.4, 0.0, .6, rate)
            thin.set(BandType.LowCut, 20 + 50.0 * s.soften, 0.0, .7, rate)
        }
        val depth = s.wobble * .0016 * rate
        val step = 2 * PI * .55 / rate; val step2 = 2 * PI * 6.3 / rate
        for (i in 0 until frames) {
            delay[2 * at] = x[2 * i]; delay[2 * at + 1] = x[2 * i + 1]
            phase += step; phase2 += step2
            val back = 4 + depth * (1 + sin(phase)) + depth * .035 * (1 + sin(phase2))
            val whole = back.toInt(); val t = back - whole
            val a = (at - whole + size) % size; val b = (a - 1 + size) % size
            var l = delay[2 * a] * (1 - t) + delay[2 * b] * t
            var r = delay[2 * a + 1] * (1 - t) + delay[2 * b + 1] * t
            at = (at + 1) % size
            l = thin.left(low2.left(low.left(l))); r = thin.right(low2.right(low.right(r)))
            if (s.room > 0) {
                val m = (l + r) * .5
                l += room(m, combs, 0) * s.room * 1.6; r += room(m, combs2, 4) * s.room * 1.6
            }
            if (s.dust > 0) {
                val white = random.nextDouble() * 2 - 1
                hiss += (white - hiss) * .3
                // About five soft pops a second at full dust.
                if (random.nextInt(rate) < 5 * s.dust + 1) {
                    pop = (random.nextDouble() * 2 - 1) * .10; val pan = random.nextDouble()
                    popL = pan; popR = 1 - pan
                }
                pop *= popFade
                val noise = hiss * .006 * s.dust
                l += noise + pop * popL * s.dust; r += noise + pop * popR * s.dust
            }
            x[2 * i] = l; x[2 * i + 1] = r
        }
    }
}

/** Soft lo-fi drums, made on the fly and placed on the song's own beats. */
class DrumMachine(private val rate: Int) {
    private class Hit(val sound: DoubleArray, val gain: Double) { var at = 0 }
    private val random = java.util.Random(11)

    private val kick = make(.28) { t -> sin(2 * PI * (48 * t + 5.5 * (1 - exp(-t * 28)))) * exp(-t * 13) }
    private val snare = make(.2) { t ->
        (random.nextDouble() * 2 - 1) * exp(-t * 26) * .55 + sin(2 * PI * 185 * t) * exp(-t * 30) * .5
    }
    private val hat = run {
        var before = 0.0
        make(.06) { t -> val w = random.nextDouble() * 2 - 1; val v = w - before; before = w; v * exp(-t * 90) * .35 }
    }
    private val playing = ArrayList<Hit>()

    private fun make(seconds: Double, f: (Double) -> Double) = DoubleArray((seconds * rate).toInt()) { f(it.toDouble() / rate) }

    /** Song time runs from [start] and moves [step] seconds per frame. */
    fun process(x: DoubleArray, frames: Int, start: Double, step: Double, beats: DoubleArray, level: Float) {
        val end = start + frames * step
        var i = beats.binarySearch(start - 1.5).let { if (it < 0) -it - 1 else it }
        val due = ArrayList<Pair<Int, Hit>>()
        fun add(time: Double, sound: DoubleArray, gain: Double) {
            if (time >= start && time < end) due += ((time - start) / step).toInt().coerceIn(0, frames - 1) to Hit(sound, gain)
        }
        while (i < beats.size && beats[i] < end) {
            val gap = if (i + 1 < beats.size) beats[i + 1] - beats[i] else .5
            when (i % 4) {
                0 -> add(beats[i], kick, .85)
                2 -> { add(beats[i], kick, .7); add(beats[i] - gap * .42, kick, .4) }
                else -> add(beats[i], snare, .5)
            }
            add(beats[i], hat, .5)
            add(beats[i] + gap * .58, hat, .3)      // a late off-beat gives the lazy swing
            i++
        }
        due.sortBy { it.first }
        var next = 0
        for (k in 0 until frames) {
            while (next < due.size && due[next].first == k) playing += due[next++].second
            if (playing.isEmpty()) continue
            var v = 0.0
            for (h in playing) v += h.sound[h.at++] * h.gain
            playing.removeAll { it.at >= it.sound.size }
            v *= level * .55
            x[2 * k] += v; x[2 * k + 1] += v
        }
    }

    fun reset() = playing.clear()
}
