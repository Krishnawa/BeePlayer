package com.beeplayer.app.engine

import kotlin.math.*

/** Background sounds to mix with the music. */
enum class Nature(val label: String) {
    Rain("Rain"), Thunder("Thunder"), Wind("Wind"), Stream("Stream"), Sea("Sea"), Fire("Campfire"), Night("Night crickets"), Birds("Birds"),
    White("White noise"), Pink("Pink noise"), Brown("Brown noise")
}

/** Makes every background sound from scratch while the music plays, so it never repeats and needs no files. */
class NatureSounds(private val rate: Int) {
    private abstract inner class Voice {
        var level = 0.0
        var l = 0.0; var r = 0.0
        abstract fun next()
    }
    private var seed = 88172645463325252L
    private fun noise(): Double { seed = seed xor (seed shl 13); seed = seed xor (seed ushr 7); seed = seed xor (seed shl 17); return seed / 9.223372036854775807E18 }
    private fun chance(perSecond: Double) = (noise() + 1) / 2 < perSecond / rate
    private fun some(low: Double, high: Double) = low + (noise() + 1) / 2 * (high - low)
    private fun fade(seconds: Double) = exp(-1.0 / (rate * seconds))
    private fun cut(hz: Double) = 1 - exp(-2 * PI * min(hz, rate * .45) / rate)

    private inner class Brownish(val speed: Double = 1.0) { var v = 0.0; val k = cut(22.0 * speed); fun next(): Double { v += (noise() - v) * k; return v * sqrt(1 / k) * .8 } }
    private inner class Pinkish { private var a = 0.0; private var b = 0.0; private var c = 0.0
        private val ka = cut(35.0); private val kb = cut(420.0); private val kc = cut(5200.0)
        fun next(): Double { val w = noise(); a += (w - a) * ka; b += (w - b) * kb; c += (w - c) * kc; return a * 5.2 + b * 1.7 + c * .55 + w * .13 } }
    /** Wanders slowly between 0 and 1. */
    private inner class Drift(private val seconds: Double) { private var from = some(.2, .8); private var to = some(0.0, 1.0); private var t = 0.0
        fun next(): Double { t += 1 / (seconds * rate); if (t >= 1) { t = 0.0; from = to; to = some(0.0, 1.0) }; return from + (to - from) * (.5 - .5 * cos(PI * t)) } }
    /** Short ringing sounds, such as drops, bubbles and chirps. */
    private inner class Rings(count: Int) { val n = count
        val phase = DoubleArray(n); val step = DoubleArray(n); val bend = DoubleArray(n); val gain = DoubleArray(n); val fade = DoubleArray(n); val pan = DoubleArray(n); private var at = 0
        fun add(hz: Double, g: Double, seconds: Double, rise: Double = 0.0) { step[at] = 2 * PI * hz / rate; gain[at] = g; fade[at] = fade(seconds); bend[at] = 1 + rise / rate; pan[at] = some(.1, .9); phase[at] = 0.0; at = (at + 1) % n }
        var l = 0.0; var r = 0.0
        fun next() { l = 0.0; r = 0.0
            for (i in 0 until n) if (gain[i] > 1e-5) { phase[i] += step[i]; step[i] *= bend[i]; gain[i] *= fade[i]; val v = sin(phase[i]) * gain[i]; l += v * (1 - pan[i]); r += v * pan[i] } } }

    private fun make(kind: Nature): Voice = when (kind) {
        Nature.White -> object : Voice() { override fun next() { l = noise() * .22; r = noise() * .22 } }
        Nature.Pink -> object : Voice() { val a = Pinkish(); val b = Pinkish(); override fun next() { l = a.next() * .42; r = b.next() * .42 } }
        Nature.Brown -> object : Voice() { val a = Brownish(); val b = Brownish(); override fun next() { l = a.next() * .5; r = b.next() * .5 } }
        Nature.Rain -> object : Voice() {
            val a = Pinkish(); val b = Pinkish(); val drops = Rings(14); val d = Drift(9.0); var hl = 0.0; var hr = 0.0; val k = cut(700.0)
            override fun next() {
                val x = a.next(); val y = b.next(); hl += (x - hl) * k; hr += (y - hr) * k
                if (chance(26.0)) drops.add(some(1400.0, 5200.0), some(.01, .09), some(.002, .009))
                drops.next(); val g = .55 + .35 * d.next()
                l = (x - hl) * g + drops.l; r = (y - hr) * g + drops.r
            } }
        Nature.Thunder -> object : Voice() {
            val a = Brownish(3.0); val b = Brownish(3.0); var g = 0.0; var goal = 0.0; val fall = fade(2.6); val rise = cut(6.0); var crack = 0.0; val c = fade(.09); var first = true
            override fun next() {
                if (first || chance(1 / 16.0)) { if (goal < .1) { goal = some(.35, 1.0); if (goal > .75) crack = .5 }; first = false }
                goal *= fall; g += (goal - g) * rise; crack *= c
                val rumble = 1 + .5 * sin(g * 40)
                l = (a.next() * rumble * g + noise() * crack * .25) * .9; r = (b.next() * rumble * g + noise() * crack * .2) * .9
            } }
        Nature.Wind -> object : Voice() {
            val d = Drift(5.0); val e = Drift(1.7); val f = Drift(8.0); val low = Biquad(); val a = Pinkish(); val b = Pinkish(); var n = 0; var g = 0.0
            override fun next() {
                val blow = d.next() * .75 + e.next() * .25; val side = f.next()
                if (n++ % 256 == 0) low.set(BandType.HighCut, 180 + 900 * blow * blow, 0.0, 2.2, rate)
                g += (blow * blow * .85 + .07 - g) * .001
                l = low.left(a.next()) * g * (1.2 - .5 * side); r = low.right(b.next()) * g * (.7 + .5 * side)
            } }
        Nature.Stream -> object : Voice() {
            val bubbles = Rings(26); val a = Pinkish(); val b = Pinkish(); val band = Biquad().apply { set(BandType.HighCut, 2400.0, 0.0, .8, rate) }; val low = Biquad().apply { set(BandType.LowCut, 380.0, 0.0, .8, rate) }
            override fun next() {
                if (chance(75.0)) bubbles.add(some(380.0, 1900.0), some(.03, .18), some(.008, .035), some(3.0, 14.0))
                bubbles.next()
                l = low.left(band.left(a.next())) * .45 + bubbles.l; r = low.right(band.right(b.next())) * .45 + bubbles.r
            } }
        Nature.Sea -> object : Voice() {
            val a = Pinkish(); val b = Pinkish(); val tone = Biquad(); val deep = Brownish(); var n = 0; var t = some(0.0, 1.0); var length = some(8.0, 13.0); var strong = .8; val side = Drift(11.0)
            override fun next() {
                t += 1 / (length * rate); if (t >= 1) { t = 0.0; length = some(7.0, 13.0); strong = some(.55, 1.0) }
                // A wave swells, breaks, and slides back slowly.
                val w = strong * if (t < .35) (t / .35).pow(2.2) else exp(-(t - .35) * 4.2) * (1 - ((t - .85) / .15).coerceIn(0.0, 1.0) * .3)
                if (n++ % 256 == 0) tone.set(BandType.HighCut, 420 + 5200 * w, 0.0, .6, rate)
                val s = side.next(); val g = .10 + .95 * w; val d = deep.next() * .16
                l = tone.left(a.next()) * g * (1.15 - .3 * s) + d; r = tone.right(b.next()) * g * (.85 + .3 * s) + d
            } }
        Nature.Fire -> object : Voice() {
            val snaps = Rings(16); val a = Brownish(2.0); var crack = 0.0; var pan = .5; val c = fade(.004); val d = Drift(2.0); var hp = 0.0
            override fun next() {
                if (chance(9.0)) { crack = some(.05, .5).pow(1.6); pan = some(.2, .8); snaps.add(some(900.0, 3200.0), crack * .3, some(.002, .006)) }
                crack *= c; snaps.next()
                val w = noise(); hp += (w - hp) * .2; val v = (w - hp) * crack
                val roar = a.next() * (.16 + .16 * d.next())
                l = roar + v * (1 - pan) * 1.6 + snaps.l; r = roar + v * pan * 1.6 + snaps.r
            } }
        Nature.Night -> object : Voice() {
            val pitch = doubleArrayOf(4150.0, 4420.0, 3870.0); val pace = doubleArrayOf(.62, .81, 1.13); val pan = doubleArrayOf(.2, .75, .5)
            val phase = DoubleArray(3); val time = DoubleArray(3) { it * .3 }; val on = Array(3) { Drift(6.0 + it) }; val air = Brownish()
            override fun next() {
                l = 0.0; r = 0.0
                for (i in 0..2) {
                    phase[i] += 2 * PI * pitch[i] / rate; time[i] += 1.0 / rate; if (time[i] > pace[i]) time[i] -= pace[i]
                    val t = time[i]; val pulse = if (t < .21) sin(PI * (t % .07) / .07).pow(2) else 0.0
                    val v = sin(phase[i]) * pulse * .26 * (.3 + .7 * on[i].next()); l += v * (1 - pan[i]); r += v * pan[i]
                }
                val a = air.next() * .05; l += a; r += a
            } }
        Nature.Birds -> object : Voice() {
            var phase = 0.0; var t = 0.0; var hz = 3000.0; var bend = 0.0; var shake = 0.0; var len = 0.0; var left = 0; var wait = .2; var pan = .5; var g = .1; var base = 3000.0
            override fun next() {
                l = 0.0; r = 0.0; t += 1.0 / rate
                if (len == 0.0) {
                    if (t < wait) return
                    if (left == 0) { left = some(2.0, 7.0).toInt(); pan = some(.05, .95); base = some(2300.0, 4600.0); g = some(.12, .38) }
                    t = 0.0; len = some(.05, .17); hz = base * some(.85, 1.2); bend = some(-1.0, 1.0) * 1300; shake = if (noise() > .4) some(20.0, 45.0) else 0.0
                }
                if (t < len) {
                    phase += 2 * PI * (hz + bend * t / len + 260 * sin(2 * PI * shake * t)) / rate
                    val v = sin(phase) * sin(PI * t / len) * g; l = v * (1 - pan); r = v * pan
                } else { t = 0.0; len = 0.0; left--; wait = if (left > 0) some(.03, .12) else some(.8, 4.0) }
            } }
    }

    private val voices = arrayOfNulls<Voice>(Nature.entries.size)
    private val glide = 1 - exp(-1.0 / (rate * .25))

    fun process(x: DoubleArray, frames: Int, levels: Map<Nature, Float>) {
        for (n in Nature.entries) {
            val want = levels[n]?.toDouble() ?: 0.0
            val v = voices[n.ordinal] ?: if (want > 0) make(n).also { voices[n.ordinal] = it } else continue
            // Squared, because the ear hears loudness that way.
            val goal = want * want * .8
            for (i in 0 until frames) {
                v.level += (goal - v.level) * glide
                v.next()
                x[2 * i] += v.l * v.level; x[2 * i + 1] += v.r * v.level
            }
            if (want == 0.0 && v.level < 1e-4) voices[n.ordinal] = null
        }
    }
}
