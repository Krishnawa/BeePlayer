package com.beeplayer.app.engine

import kotlin.math.*

/**
 * Bee3D: places the song around the listener. The bass and the voice stay in front. The ambience that is
 * already in the recording moves to the sides and behind, and a few early echoes add a room.
 * It listens to the song: narrow recordings are opened more than wide ones.
 */
class Space(private val rate: Int) {
    private class Line(size: Int) { private val b = DoubleArray(size + 1); private var at = 0
        fun put(v: Double) { b[at] = v; at = (at + 1) % b.size }
        fun tap(back: Int) = b[(at - 1 - back + 2 * b.size) % b.size] }
    private class Spread(size: Int, private val g: Double) { private val b = DoubleArray(size); private var at = 0
        fun next(x: Double): Double { val d = b[at]; val v = x + g * d; b[at] = v; if (++at == b.size) at = 0; return d - g * v } }

    private fun ms(t: Double) = max(1, (t * rate / 1000).toInt())
    private val left = listOf(Spread(ms(4.7), .55), Spread(ms(8.3), .5), Spread(ms(1.9), .45))
    private val right = listOf(Spread(ms(5.3), .55), Spread(ms(7.1), .5), Spread(ms(2.3), .45))
    private val room = Line(ms(48.0))
    // Early echoes: delay in ms, loudness, and place from -1 (left) to 1 (right).
    private val echoes = listOf(Triple(9.1, .22, -.9), Triple(13.7, .2, .85), Triple(19.3, .16, .5), Triple(24.1, .15, -.6), Triple(31.7, .11, 1.0), Triple(38.3, .1, -1.0))
        .map { (t, g, p) -> Triple(ms(t), g * sqrt((1 - p) / 2), g * sqrt((1 + p) / 2)) }
    private val lowSide = Biquad().apply { set(BandType.LowCut, 180.0, 0.0, .6, rate) }
    private val lowRoom = Biquad().apply { set(BandType.LowCut, 250.0, 0.0, .6, rate) }
    // The outer ear softens sound from behind.
    private val behind = Biquad().apply { set(BandType.HighShelf, 5200.0, -7.0, .7, rate) }
    private val walls = Biquad().apply { set(BandType.HighCut, 6500.0, 0.0, .6, rate) }
    private var midPower = 1e-6; private var sidePower = 1e-6
    private val slow = 1 - exp(-1.0 / (rate * 2.5))
    private var amount = 0.0
    private val glide = 1 - exp(-1.0 / (rate * .05))
    /** How open the recording is by itself: 0 is mono, about .5 is wide. */
    val openness get() = sqrt(sidePower / (midPower + sidePower))

    fun process(x: DoubleArray, frames: Int, wanted: Float) {
        for (i in 0 until frames) {
            amount += (wanted - amount) * glide
            val l = x[2 * i]; val r = x[2 * i + 1]
            val mid = (l + r) / 2; val side = (l - r) / 2
            midPower += (mid * mid - midPower) * slow; sidePower += (side * side - sidePower) * slow
            // Updating the square root each 64 frames is enough.
            if (i and 63 == 0) open = (1.35 - openness * 1.7).coerceIn(.35, 1.25)
            val high = lowSide.left(side)
            val widened = side + high * amount * .8 * open
            // Ambience: what differs between left and right, plus a little of the whole for mono songs.
            val air = behind.left(high * .9 + lowRoom.left(mid) * .36 * open)
            var a = air; for (s in left) a = s.next(a)
            var b = air; for (s in right) b = s.next(b)
            room.put(walls.left(lowRoom.right(mid) + high * .4))
            var el = 0.0; var er = 0.0
            for ((t, gl, gr) in echoes) { val v = room.tap(t); el += v * gl; er += v * gr }
            val k = amount * open
            // The two sides get opposite ambience, so it cancels in mono and never muddies the voice.
            val outL = mid + widened + a * k * .6 + el * amount * 1.3
            val outR = mid - widened - b * k * .6 + er * amount * 1.3
            val level = 1 / (1 + amount * .3)
            x[2 * i] = outL * level; x[2 * i + 1] = outR * level
        }
    }
    private var open = 1.0
}

/**
 * BeeDetail: raises faint sounds, such as a soft instrument or the end of a note, and leaves loud ones alone.
 * It works in four ranges, so a loud bass does not hide a quiet cymbal. The ranges add up to the exact input.
 */
class Detail(rate: Int) {
    private val cuts = doubleArrayOf(220.0, 1400.0, 5200.0).map { 1 - exp(-2 * PI * it / rate) }.toDoubleArray()
    private val low = DoubleArray(12)     // two passes, two channels, three splits
    private val power = DoubleArray(4) { 1e-9 }
    private val gain = DoubleArray(4) { 1.0 }
    private val attack = 1 - exp(-1.0 / (rate * .008))
    private val release = 1 - exp(-1.0 / (rate * .16))
    private val glide = 1 - exp(-1.0 / (rate * .012))
    private val want = DoubleArray(4) { 1.0 }

    fun process(x: DoubleArray, frames: Int, amount: Float) {
        for (i in 0 until frames) {
            var l = x[2 * i]; var r = x[2 * i + 1]
            var outL = 0.0; var outR = 0.0
            for (b in 0..3) {
                val bl: Double; val br: Double
                if (b < 3) {
                    val k = b * 4; val c = cuts[b]
                    low[k] += (l - low[k]) * c; low[k + 1] += (r - low[k + 1]) * c
                    low[k + 2] += (low[k] - low[k + 2]) * c; low[k + 3] += (low[k + 1] - low[k + 3]) * c
                    bl = low[k + 2]; br = low[k + 3]; l -= bl; r -= br
                } else { bl = l; br = r }
                val p = bl * bl + br * br
                power[b] += (p - power[b]) * if (p > power[b]) attack else release
                if ((i + b * 8) and 31 == 0) {
                    val db = 10 * log10(power[b] + 1e-12)
                    // Most help near -45 dB, none above -20, and none for hiss below -72.
                    val lift = when { db > -20 -> 0.0; db > -45 -> (-20 - db) / 25; db > -60 -> 1.0; db > -72 -> (db + 72) / 12; else -> 0.0 }
                    want[b] = 10.0.pow(lift * amount * (if (b == 0) 5 else 10) / 20)
                }
                gain[b] += (want[b] - gain[b]) * glide
                outL += bl * gain[b]; outR += br * gain[b]
            }
            x[2 * i] = outL; x[2 * i + 1] = outR
        }
    }
}

/** Brings quiet songs up and loud songs down to one loudness, slowly, so the music keeps its own rise and fall. */
class AutoLevel(private val rate: Int) {
    private val low = Biquad().apply { set(BandType.LowCut, 60.0, 0.0, .5, rate) }
    private val presence = Biquad().apply { set(BandType.HighShelf, 1700.0, 4.0, .7, rate) }
    private var sum = 0.0; private var n = 0
    private var loudness = 0.0; private var weight = 0.0
    private var gainDb = 0.0; private var gain = 1.0
    private val block = rate / 5
    val boostDb get() = gainDb.toFloat()

    /** Forgets the last song, but keeps its volume until the new one is known. */
    fun newSong() { loudness = 0.0; weight = 0.0; sum = 0.0; n = 0 }

    fun process(x: DoubleArray, frames: Int) {
        val to = 10.0.pow(gainDb / 20)
        var goal = to
        for (i in 0 until frames) {
            val l = presence.left(low.left(x[2 * i])); val r = presence.right(low.right(x[2 * i + 1]))
            sum += l * l + r * r
            if (++n == block) {
                val p = sum / n; sum = 0.0; n = 0
                // Silence and very quiet moments say nothing about how loud the song is.
                if (p > 1e-6 && (weight < 1 || p > loudness * .03)) {
                    val keep = if (weight < 60) 1 / (weight + 1) else 1 / 60.0      // about 12 seconds
                    loudness += (p - loudness) * keep; weight++
                }
                if (weight >= 2) {
                    val wanted = (-15.0 - 10 * log10(loudness)).coerceIn(-9.0, 14.0)
                    val fast = if (weight < 15) 3.0 else .35     // dB in each fifth of a second
                    gainDb += (wanted - gainDb).coerceIn(-fast, fast * .7)
                    goal = 10.0.pow(gainDb / 20)
                }
            }
            gain += (goal - gain) * .0008
            x[2 * i] *= gain; x[2 * i + 1] *= gain
        }
    }
}
