package com.beeplayer.app.engine

import kotlin.math.*

enum class TubeKind(val label: String, val about: String) {
    Sweet("Sweet triode", "One tube does all the work. Round and close, best for voices"),
    Rich("Rich pentode", "Tubes work in pairs. Fuller and stronger, best for bands")
}

/**
 * A tube amplifier: a tube stage that rounds peaks and adds harmonics, a power supply that gives way a little
 * on loud notes, and an output transformer with its soft edges and fuller bass.
 */
class TubeAmp(private val rate: Int) {
    private val before = DoubleArray(2); private val beforeF = DoubleArray(2)
    private val dcIn = DoubleArray(2); private val dcOut = DoubleArray(2)
    private val dc = 1 - 2 * PI * 8 / rate
    private var sag = 0.0
    private val up = 1 - exp(-1.0 / (rate * .012)); private val down = 1 - exp(-1.0 / (rate * .22))
    private val body = Biquad().apply { set(BandType.Peak, 75.0, 1.6, .6, rate) }
    private val top = Biquad().apply { set(BandType.HighShelf, 13500.0, -2.4, .6, rate) }
    private val glow = Biquad().apply { set(BandType.Peak, 2600.0, .8, .5, rate) }

    // The curve and its integral. Using the integral keeps new harmonics from folding back as false tones.
    private fun curve(x: Double, k: Double, b: Double) = (tanh(k * (x + b)) - tanh(k * b)) / (k * (1 - tanh(k * b).pow(2)))
    private fun lnCosh(v: Double) = abs(v) + ln1p(exp(-2 * abs(v))) - ln(2.0)
    private fun area(x: Double, k: Double, b: Double) = (lnCosh(k * (x + b)) / k - tanh(k * b) * x) / (k * (1 - tanh(k * b).pow(2)))

    fun process(x: DoubleArray, frames: Int, amount: Float, kind: TubeKind) {
        val k = .25 + amount * if (kind == TubeKind.Sweet) 1.1 else 1.5
        // Uneven work in a single tube gives even harmonics. A pair cancels most of them.
        val b = if (kind == TubeKind.Sweet) .42 else .07
        if (k != lastK || b != lastB) { lastK = k; lastB = b; for (c in 0..1) beforeF[c] = area(before[c], k, b) }
        for (i in 0 until frames) {
            val loud = max(abs(x[2 * i]), abs(x[2 * i + 1]))
            sag += (loud - sag) * if (loud > sag) up else down
            val supply = 1 - amount * .16 * min(1.0, sag)
            for (c in 0..1) {
                val v = x[2 * i + c] * supply
                val f = area(v, k, b); val d = v - before[c]
                val y = if (abs(d) > 1e-5) (f - beforeF[c]) / d else curve((v + before[c]) / 2, k, b)
                before[c] = v; beforeF[c] = f
                val o = y - dcIn[c] + dc * dcOut[c]; dcIn[c] = y; dcOut[c] = o
                x[2 * i + c] = o * (1 + amount * .12)
            }
            val l = x[2 * i]; val r = x[2 * i + 1]
            val wl = glow.left(top.left(body.left(l))); val wr = glow.right(top.right(body.right(r)))
            // The two channels share a transformer core, so they touch slightly.
            val touch = amount * .03
            x[2 * i] = l + (wl - l) * amount + r * touch; x[2 * i + 1] = r + (wr - r) * amount + l * touch
        }
    }
    private var lastK = 0.0; private var lastB = 0.0
}
