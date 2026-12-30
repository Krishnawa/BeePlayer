package com.beeplayer.app.engine

import kotlin.math.*

/** Sound features measured from about 30 seconds of a song. */
data class Features(
    val bpm: Float, val energy: Float /* dB */, val brightness: Float /* Hz */, val beat: Float /* 0..1 */,
    val onsets: Float /* per second */, val major: Float /* -1 minor .. 1 major */
)

enum class Mood(val label: String, val hint: String) {
    Happy("Happy", "Upbeat and bright"), Energetic("Energetic", "Fast, loud and driving"),
    Calm("Calm", "Soft and relaxed"), Melancholy("Melancholy", "Slow and wistful")
}

/** Measures tempo, energy, brightness and key from mono samples. */
class FeatureExtractor(rate: Int) {
    private val step = max(1, rate / 22050)
    private val r = rate / step
    private val fft = Fft(1024)
    private val hop = 512
    private val data = DoubleArray(fft.size)
    private val re = DoubleArray(fft.size); private val im = DoubleArray(fft.size)
    private var last = DoubleArray(fft.size / 2)
    private var fill = 0
    private val flux = ArrayList<Double>()
    private val lowFlux = ArrayList<Double>()   // below 200 Hz, where kick drums are
    private var sumSq = 0.0; private var count = 0L
    private var centroid = 0.0; private var weight = 0.0
    private var acc = 0.0; private var accN = 0
    // Notes from 110 Hz to 1760 Hz, tracked by a Goertzel-like bank over longer blocks.
    private val notes = Fft(8192)
    private val noteBuf = DoubleArray(notes.size); private var noteFill = 0
    private val nre = DoubleArray(notes.size); private val nim = DoubleArray(notes.size)
    private val chroma = DoubleArray(12)

    fun add(x: DoubleArray, frames: Int, channels: Int) {
        for (i in 0 until frames) {
            var v = 0.0
            for (c in 0 until channels) v += x[i * channels + c]
            acc += v / channels
            if (++accN < step) continue
            push(acc / step); acc = 0.0; accN = 0
        }
    }

    private fun push(v: Double) {
        sumSq += v * v; count++
        noteBuf[noteFill++] = v
        if (noteFill == notes.size) { chromaBlock(); noteFill = 0 }
        data[fill++] = v
        if (fill < fft.size) return
        for (i in 0 until fft.size) { re[i] = data[i] * fft.window[i]; im[i] = 0.0 }
        fft.run(re, im)
        var rise = 0.0; var lowRise = 0.0
        val lowBins = 200 * fft.size / r
        for (k in 1 until fft.size / 2) {
            val m = sqrt(re[k] * re[k] + im[k] * im[k])
            val log = ln(1 + 100 * m)
            val up = max(0.0, log - last[k])
            rise += up; last[k] = log
            if (k <= lowBins) lowRise += up
            centroid += m * k * r / fft.size; weight += m
        }
        flux += rise; lowFlux += lowRise
        System.arraycopy(data, hop, data, 0, fft.size - hop); fill = fft.size - hop
    }

    private fun chromaBlock() {
        for (i in 0 until notes.size) { nre[i] = noteBuf[i] * notes.window[i]; nim[i] = 0.0 }
        notes.run(nre, nim)
        for (k in (110 * notes.size / r)..min(1760 * notes.size / r, notes.size / 2 - 1)) {
            val f = k.toDouble() * r / notes.size
            val note = (12 * log2(f / 440) + 69).roundToInt().mod(12)
            chroma[note] += sqrt(nre[k] * nre[k] + nim[k] * nim[k])
        }
    }

    fun result(): Features? {
        val n = flux.size
        val perSecond = r.toDouble() / hop
        if (n < perSecond * 8 || sumSq <= 0) return null
        // Remove the slow trend, so only beats stay.
        val w = (perSecond / 2).toInt()
        val x = DoubleArray(n) { i ->
            val a = max(0, i - w); val b = min(n - 1, i + w)
            var s = 0.0; for (j in a..b) s += flux[j]
            max(0.0, flux[i] - s / (b - a + 1))
        }
        val zero = x.sumOf { it * it }.coerceAtLeast(1e-9)
        fun corr(lag: Int): Double { var s = 0.0; for (i in lag until n) s += x[i] * x[i - lag]; return s / zero * n / (n - lag) }
        fun at(lag: Double): Double { val i = lag.toInt(); val f = lag - i; return corr(i) * (1 - f) + corr(i + 1) * f }
        var best = 0.0; var bpm = 100.0
        var t = 55.0
        while (t <= 200) {
            val lag = perSecond * 60 / t
            // Prefer tempos near 110, as listeners do, and lags whose multiples also match.
            val pref = exp(-0.5 * (log2(t / 110) / 0.9).pow(2))
            val score = (at(lag) + 0.5 * at(lag * 2) + 0.25 * at(lag * 4)) * pref
            if (score > best) { best = score; bpm = t }
            t += 0.5
        }
        val mean = x.average()
        val onsets = (1 until n - 1).count { x[it] > x[it - 1] && x[it] >= x[it + 1] && x[it] > 2 * mean } / (n / perSecond)
        return Features(bpm.toFloat(), (10 * log10(sumSq / count)).toFloat(), (centroid / max(weight, 1e-9)).toFloat(),
            at(perSecond * 60 / bpm).coerceIn(0.0, 1.0).toFloat(), onsets.toFloat(), mode())
    }

    /**
     * Finds every beat, in seconds, starting on a strong one. The path follows the detected tempo but
     * bends with the music (Ellis, 2007). Empty when the song has no clear pulse.
     */
    fun beats(): DoubleArray {
        val f = result() ?: return DoubleArray(0)
        val perSecond = r.toDouble() / hop
        val period = perSecond * 60 / f.bpm
        val n = flux.size
        val w = (perSecond / 2).toInt()
        val strength = DoubleArray(n)
        var sum = 0.0
        for (i in 0 until min(n, w)) sum += flux[i]
        for (i in 0 until n) {
            if (i + w < n) sum += flux[i + w]
            if (i - w - 1 >= 0) sum -= flux[i - w - 1]
            strength[i] = max(0.0, flux[i] - sum / (min(n - 1, i + w) - max(0, i - w) + 1))
        }
        val level = sqrt(strength.sumOf { it * it } / n).coerceAtLeast(1e-9)
        val score = DoubleArray(n); val from = IntArray(n) { -1 }
        for (i in 0 until n) {
            var best = 0.0
            for (j in max(0, (i - 2 * period).toInt())..(i - period / 2).toInt()) {
                val v = score[j] - 100 * ln((i - j) / period).pow(2)
                if (v > best) { best = v; from[i] = j }
            }
            score[i] = strength[i] / level + best
        }
        if (n == 0) return DoubleArray(0)
        var at = (max(0, (n - 2 * period).toInt()) until n).maxBy { score[it] }
        val path = ArrayList<Int>()
        while (at >= 0) { path += at; at = from[at] }
        path.reverse()
        // The stronger low end marks the first beat of each pair.
        fun low(i: Int) = (max(0, i - 1)..min(n - 1, i + 1)).maxOf { lowFlux[it] }
        val even = path.filterIndexed { i, _ -> i % 2 == 0 }.sumOf { low(it) }
        val odd = path.filterIndexed { i, _ -> i % 2 == 1 }.sumOf { low(it) }
        val kept = if (odd > even * 1.1) path.drop(1) else path
        // The analysis window reacts when a hit reaches its middle.
        return DoubleArray(kept.size) { (kept[it] * hop + fft.size / 2) / r.toDouble() }
    }

    /** Compares the notes in use with the Krumhansl key profiles. */
    private fun mode(): Float {
        val major = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
        val minor = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)
        fun fit(p: DoubleArray) = (0 until 12).maxOf { key ->
            val pm = p.average(); val cm = chroma.average()
            var a = 0.0; var b = 0.0; var c = 0.0
            for (i in 0 until 12) {
                val u = chroma[(i + key) % 12] - cm; val v = p[i] - pm
                a += u * v; b += u * u; c += v * v
            }
            if (b == 0.0) 0.0 else a / sqrt(b * c)
        }
        return ((fit(major) - fit(minor)) * 4).coerceIn(-1.0, 1.0).toFloat()
    }
}

/** How often and how fully a song was played. */
data class Habit(val plays: Int, val skips: Int, val lastPlayed: Long)

/** Places songs on an energy/positivity map and picks what to play next. */
class MoodMap(features: Map<String, Features>, heard: Map<String, Heard> = emptyMap(), corrections: Map<String, Mood> = emptyMap()) {
    /** Each song's place: x = positivity, y = energy, both 0..1. */
    val places: Map<String, Pair<Float, Float>>

    init {
        // Compare songs with each other when there are enough, so moods fit the listener's own library.
        fun ranks(value: (Features) -> Float, low: Float, high: Float): Map<String, Float> {
            val fixed = { f: Features -> ((value(f) - low) / (high - low)).coerceIn(0f, 1f) }
            if (features.size < 12) return features.mapValues { fixed(it.value) }
            val sorted = features.entries.sortedBy { value(it.value) }
            return sorted.withIndex().associate { (i, e) -> e.key to (i / (sorted.size - 1f)) * .6f + fixed(e.value) * .4f }
        }
        val loud = ranks({ it.energy }, -32f, -9f)
        val bright = ranks({ it.brightness }, 700f, 3500f)
        val busy = ranks({ it.onsets }, 1f, 6f)
        val fast = ranks({ it.bpm }, 65f, 150f)
        // BeeEar's opinion, as the ratio between lively and gentle, and between bright and dark.
        fun lean(up: FloatArray, down: FloatArray): Map<String, Float> {
            val raw = heard.filterKeys { it in features }.mapValues { (_, h) ->
                var a = .002; var b = .002
                for (i in 0 until 6) { a += h.moods[i] * up[i]; b += h.moods[i] * down[i] }
                ln(a / b).toFloat()
            }
            if (raw.size < 12) return raw.mapValues { (it.value / 6 + .5f).coerceIn(0f, 1f) }
            val sorted = raw.entries.sortedBy { it.value }
            return sorted.withIndex().associate { (i, e) -> e.key to (i / (sorted.size - 1f)) * .6f + (e.value / 6 + .5f).coerceIn(0f, 1f) * .4f }
        }
        //                          happy sad tender exciting angry scary
        val lively = lean(floatArrayOf(.6f, 0f, 0f, 2f, 2f, .3f), floatArrayOf(0f, .5f, .5f, 0f, 0f, 0f))
        val glad = lean(floatArrayOf(2f, 0f, .5f, 1f, 0f, 0f), floatArrayOf(0f, 1f, 0f, 0f, 1f, 1f))
        val measured = features.mapValues { (k, f) ->
            val energy = loud[k]!! * .4f + busy[k]!! * .25f + bright[k]!! * .15f + fast[k]!! * .2f
            val positive = (f.major + 1) / 2 * .5f + fast[k]!! * .2f + bright[k]!! * .15f + f.beat.coerceIn(0f, 1f) * .15f
            val y = lively[k]?.let { energy * .5f + it * .5f } ?: energy
            val x = glad[k]?.let { positive * .35f + it * .65f } ?: positive
            x.coerceIn(0f, 1f) to y.coerceIn(0f, 1f)
        }
        // The listener has the last word.
        places = measured + corrections.filterKeys { it in measured }.mapValues { (_, m) ->
            when (m) { Mood.Happy -> .75f to .7f; Mood.Energetic -> .3f to .8f; Mood.Calm -> .7f to .25f; Mood.Melancholy -> .25f to .25f }
        }
    }

    fun mood(key: String): Mood? = places[key]?.let { (x, y) ->
        if (y >= .5f) { if (x >= .5f) Mood.Happy else Mood.Energetic } else { if (x >= .5f) Mood.Calm else Mood.Melancholy }
    }
}
