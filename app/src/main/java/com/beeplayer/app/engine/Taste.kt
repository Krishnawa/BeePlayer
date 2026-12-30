package com.beeplayer.app.engine

import kotlin.math.*

/** What BeeEar, the on-phone AI model, heard in a song. */
class Heard(
    /** Chance of happy, sad, tender, exciting, angry and scary music. */
    val moods: FloatArray,
    /** A fingerprint of the sound: instruments, voice, style. Similar songs have similar fingerprints. */
    val style: ByteArray,
    /** Names of the styles and instruments that stand out. */
    val tags: List<String>
)

/** Collects 16 kHz mono sound in the pieces that the model listens to. */
class EarFeed(rate: Int, private val every: Int, private val piece: (FloatArray) -> Unit) {
    companion object { const val RATE = 16000; const val SIZE = 15600 }
    private val low = Biquad().apply { set(BandType.HighCut, 7200.0, 0.0, .54, rate) }
    private val low2 = Biquad().apply { set(BandType.HighCut, 7200.0, 0.0, 1.31, rate) }
    private val filter = rate > RATE
    private val step = rate / RATE.toDouble()
    private var at = 0.0; private var last = 0.0; private var seen = 0L
    private val buffer = FloatArray(SIZE); private var fill = 0; private var pieces = 0

    fun add(x: DoubleArray, frames: Int, channels: Int) {
        for (i in 0 until frames) {
            var v = 0.0
            for (c in 0 until channels) v += x[i * channels + c]
            v /= channels
            if (filter) v = low2.left(low.left(v))
            while (at <= seen) {
                val t = 1 - (seen - at)
                buffer[fill++] = (last + (v - last) * t).toFloat()
                if (fill == SIZE) { if (pieces++ % every == 0) piece(buffer); fill = 0 }
                at += step
            }
            last = v; seen++
        }
    }
}

/** What makes Bee Flow close to the song, or adventurous. All are 0..1. */
data class FlowTaste(val surprise: Float = .25f, val favourites: Float = .5f, val spreadArtists: Boolean = true, val restHours: Int = 3)

/** Facts about a song that the picker needs. */
data class Candidate(val key: String, val artist: String, val album: String)

/** Picks songs that belong together by sound, mood, artist and the listener's own habits. */
class Picker(private val map: MoodMap, heard: Map<String, Heard>) {
    private val styles: Map<String, FloatArray>

    init {
        // Take away what all songs share, so that the differences between them count.
        val mean = DoubleArray(heard.values.firstOrNull()?.style?.size ?: 0)
        heard.values.forEach { h -> for (i in mean.indices) mean[i] += (h.style[i].toInt() and 0xff).toDouble() }
        val centre = if (heard.size >= 8) mean.map { it / heard.size } else mean.map { 0.0 }
        styles = heard.mapValues { (_, h) ->
            val v = FloatArray(h.style.size) { ((h.style[it].toInt() and 0xff) - centre[it]).toFloat() }
            val size = sqrt(v.sumOf { (it * it).toDouble() }).toFloat().coerceAtLeast(1e-6f)
            for (i in v.indices) v[i] /= size
            v
        }
    }

    /** 1 is the same sound, 0 unrelated, or null when one of them was not heard yet. */
    fun alike(a: String, b: String): Float? {
        val x = styles[a] ?: return null; val y = styles[b] ?: return null
        var s = 0f; for (i in x.indices) s += x[i] * y[i]
        return s
    }

    private fun near(a: String, b: String): Double? {
        val p = map.places[a] ?: return null; val q = map.places[b] ?: return null
        return 1 - hypot(p.first - q.first, p.second - q.second).toDouble()
    }

    /**
     * Orders [pool]. [like] are songs to follow, the most important first. [unlike] were just skipped.
     * [recent] are the songs before this place in the queue, the latest last.
     */
    fun order(pool: Collection<Candidate>, like: List<Candidate>, unlike: List<String>, recent: List<Candidate>,
              habits: Map<String, Habit>, artistLove: Map<String, Double>, taste: FlowTaste, now: Long,
              dice: () -> Double = { Math.random() }): List<Candidate> {
        if (like.isEmpty()) return pool.shuffled()
        val weights = like.indices.map { .55.pow(it) }
        val whole = weights.sum()
        val close = 1.3 - taste.surprise
        return pool.map { c ->
            var sound = 0.0; var feel = 0.0
            like.forEachIndexed { i, l ->
                // A song that was not heard yet is a poor guess, not an average one.
                sound += weights[i] * (alike(l.key, c.key)?.toDouble() ?: -.15)
                feel += weights[i] * (near(l.key, c.key) ?: .35)
            }
            sound /= whole; feel /= whole
            val away = unlike.maxOfOrNull { alike(it, c.key) ?: 0f }?.coerceAtLeast(0f)?.toDouble() ?: 0.0
            val h = habits[c.key]
            val liked = if (h == null) .5 else (h.plays + 1.0) / (h.plays + h.skips + 2.0)
            val often = if (h == null) 0.0 else 1 - exp(-h.plays / 3.0)
            val hours = if (h == null || h.lastPlayed == 0L) 1e4 else (now - h.lastPlayed) / 3.6e6
            val love = artistLove[c.artist] ?: 0.0
            val known = !c.artist.startsWith("Unknown")
            val same = if (known && like.first().artist.equals(c.artist, true)) 1.0 else 0.0
            var score = close * (sound * 2.4 + feel * 1.6) - away * 1.6
            score += (liked - .5) * 2.2 + (often + love) * (taste.favourites - .25) * 1.4
            score += same * .35 * close
            if (taste.spreadArtists && known) {
                val back = recent.asReversed().indexOfFirst { it.artist.equals(c.artist, true) }
                if (back in 0..2) score -= 1.5 - back * .4
            }
            if (hours < taste.restHours) score -= 4 * (1 - hours / taste.restHours) + 1
            score += dice() * (.15 + taste.surprise * 1.8)
            c to score
        }.sortedByDescending { it.second }.map { it.first }
    }
}
