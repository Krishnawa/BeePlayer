package com.beeplayer.app

import com.beeplayer.app.engine.*
import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest
import kotlin.math.*

class BytesSource(private val data: ByteArray) : ByteSource {
    override val length = data.size.toLong()
    override fun read(position: Long, buffer: ByteArray, offset: Int, count: Int): Int {
        if (position >= data.size) return -1
        val n = minOf(count, data.size - position.toInt(), 1000)   // short reads, like a network
        System.arraycopy(data, position.toInt(), buffer, offset, n)
        return n
    }
    override fun close() {}
}

class EngineTest {
    private fun fixture(name: String) = javaClass.classLoader!!.getResourceAsStream(name)!!.readBytes()

    private fun decode(s: PcmSource): LongArray {
        val out = ArrayList<Long>()
        val b = PcmBlock()
        val full = 1L shl (s.format.bits - 1)
        while (s.read(b)) for (i in 0 until b.frames * s.format.channels) out += (b.samples[i] * full).roundToLong()
        return out.toLongArray()
    }

    /** A FLAC header holds the MD5 of the original samples, so a match proves the decode is exact. */
    private fun checkMd5(name: String) {
        val bytes = fixture(name)
        val source = FlacDecoder(PrefetchSource(BytesSource(bytes), 4096, 4))
        val width = (source.format.bits + 7) / 8
        val md5 = MessageDigest.getInstance("MD5")
        val samples = decode(source)
        md5.update(ByteArray(samples.size * width) { (samples[it / width] shr (8 * (it % width))).toByte() })
        assertArrayEquals(bytes.copyOfRange(26, 42), md5.digest())
    }

    @Test fun flac24BitIsBitExact() = checkMd5("small24.flac")
    @Test fun flac16BitIsBitExact() = checkMd5("small16.flac")

    @Test fun flacSeekIsSampleExact() {
        for (name in listOf("small24.flac", "small16.flac")) {
            val whole = decode(FlacDecoder(BytesSource(fixture(name))))
            val s = FlacDecoder(BytesSource(fixture(name)))
            for (ms in listOf(700L, 0L, 333L, 950L)) {
                s.seek(ms)
                val b = PcmBlock()
                assertTrue(s.read(b))
                val at = (ms * s.format.rate / 1000).toInt() * s.format.channels
                val full = 1L shl (s.format.bits - 1)
                for (i in 0 until b.frames * s.format.channels) assertEquals(whole[at + i], (b.samples[i] * full).roundToLong())
            }
        }
    }

    @Test fun damagedFlacFrameIsSkipped() {
        val bytes = fixture("small24.flac")
        for (i in bytes.size / 2 until bytes.size / 2 + 50) bytes[i] = 0x55
        val good = decode(FlacDecoder(BytesSource(fixture("small24.flac")))).size
        val left = decode(FlacDecoder(BytesSource(bytes))).size
        assertTrue("$left of $good", left in good * 8 / 10 until good)
    }

    @Test fun flacTags() {
        val t = FlacDecoder(BytesSource(fixture("small24.flac"))).tags
        assertEquals("Honey", t["title"])
        assertEquals(-6.5, t.replayGainDb!!, 0.0)
        assertEquals(1, parseLrc(t["LYRICS"]!!).size)
    }

    @Test fun limiterNeverPassesCeiling() {
        val chain = SoundChain(48000)
        val s = SoundSettings(preamp = 12f, bass = 9f, autoHeadroom = false)
        val x = DoubleArray(9600)
        var top = 0.0
        for (block in 0 until 20) {
            for (i in 0 until 4800) { val v = sin((block * 4800 + i) * 0.02) * if (block % 3 == 0) .1 else .95; x[2 * i] = v; x[2 * i + 1] = -v }
            chain.process(x, 4800, s, 0.0)
            top = max(top, x.maxOf { abs(it) })
        }
        assertTrue("$top", top <= 10.0.pow(-0.1 / 20) + 1e-9)
        assertTrue(chain.reductionDb > 3)
    }

    @Test fun bareChainOnlyDelays() {
        val chain = SoundChain(44100)
        val x = DoubleArray(8000) { sin(it * 0.01) * .5 }
        val y = x.copyOf()
        chain.process(y, 4000, SoundSettings(), 0.0)
        val lag = (1..400).minBy { l -> (1000 until 3000).sumOf { abs(y[2 * it] - x[2 * (it - l)]) } }
        for (i in 1000 until 3900) assertEquals(x[2 * (i - lag)], y[2 * i], 1e-9)
    }

    @Test fun equalizerCurveMatchesItsSetting() {
        val s = SoundSettings(bands = listOf(Band(1000f, 6f)))
        val c = toneCurve(s, 301)
        val at1k = (300 * ln(1000 / 20.0) / ln(1000.0)).roundToInt()
        assertEquals(6f, c[at1k], .05f)
        assertEquals(0f, c[0], .1f)
    }

    @Test fun analyzerFindsToneAndRealBitDepth() {
        val a = Analyzer(96000)
        val x = DoubleArray(9600 * 2) { sin(2 * PI * 30000 * (it / 2) / 96000) }
        // The first block carries a decoder's head start, which must not count towards the bitrate.
        a.source(9600, 400_000, 0x12340000, 24, 96000)
        repeat(3) { a.source(9600, 57600, 0x12340000, 24, 96000) }
        repeat(5) { a.process(x, 9600, 0.0) }
        val f = a.at(Long.MAX_VALUE)!!
        val loudest = f.bands.indices.maxBy { f.bands[it] }
        assertTrue(30000.0 in Analyzer.edge(loudest, 96000) - 50..Analyzer.edge(loudest + 1, 96000) + 50)
        assertEquals(0f, f.bands[loudest], 1.5f)
        assertEquals(0f, f.peakL, .1f)
        assertEquals(14, f.usedBits)
        assertEquals(4608, f.kbps)
    }

    @Test fun chatsAndRecordingsAreNotMusic() {
        for (f in listOf("Music/", "Music/Arijit Singh/Aashiqui 2/", "Download/", "Music/Live Recordings 1999/", "")) assertTrue(f, usuallyMusic(f))
        for (f in listOf("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Audio/", "WhatsApp/Media/WhatsApp Voice Notes/202652/", "Telegram/Telegram Audio/",
            "Recordings/", "Recordings/Call/", "Music/Voice Recorder/", "Ringtones/", "MIUI/sound_recorder/call_rec/", "CallRecordings/")) assertFalse(f, usuallyMusic(f))
        assertTrue(looksLikeClip("AUD-20261201-WA0004.mp3", 200_000, true))
        assertTrue(looksLikeClip("WhatsApp Audio 2026-12-01 at 10.20.30 AM.mpeg", 200_000, true))
        assertTrue(looksLikeClip("clip.mp3", 9_000, false))
        for (n in listOf("Recording 12.mp3", "recording_20261201.m4a", "REC_0001.mp3", "New Recording 3.m4a", "Voice 003.mp3")) assertTrue(n, looksLikeClip(n, 90_000, false))
        for (n in listOf("Record Dance Mix.mp3", "Recovery.mp3", "Voice of Kerala.mp3", "90aya7.mp3", "Call Me Maybe.mp3")) assertFalse(n, looksLikeClip(n, 90_000, false))
        assertFalse(looksLikeClip("Recording 12.mp3", 90_000, true))
        assertTrue(isChatApp("com.whatsapp.w4b")); assertFalse(isChatApp("com.android.chrome"))
        assertTrue(isChatName("WhatsApp Audio")); assertFalse(isChatName("Podcasts")); assertFalse(isChatName("Aashiqui 2"))
        for (f in listOf("Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Audio/", "WhatsApp Business/Media/WhatsApp Business Documents/")) assertFalse(f, usuallyMusic(f))
        assertFalse(looksLikeClip("Intro.flac", 20_000, true))
        assertFalse(looksLikeClip("Song.mp3", 200_000, false))
    }

    @Test fun releaseNotesArePlain() = assertEquals("•  Fix lyrics", plainNotes("## What's Changed\n* Fix lyrics by @Bee in https://github.com/a/b/pull/2\n\n" +
        "## New Contributors\n* @Bee made their first contribution in https://x.y/1\n\n**Full Changelog**: https://x.y/2"))

    @Test fun clippingIsCounted() {
        val a = Analyzer(48000)
        val x = DoubleArray(9600) { (1.3 * sin(2 * PI * 100 * (it / 2) / 48000)).coerceIn(-1.0, 1.0) }
        a.recording(x, 4800); a.process(x, 4800, 0.0)
        val r = a.at(Long.MAX_VALUE)!!.recording
        // Ten cycles, two flat tops each, on two channels.
        assertEquals(40, r.clips)
        assertEquals(0f, r.peakDb, .01f)
        val b = Analyzer(48000)
        for (i in x.indices) x[i] *= .7
        b.recording(x, 4800); b.process(x, 4800, 0.0)
        assertEquals(0, b.at(Long.MAX_VALUE)!!.recording.clips)
    }

    @Test fun tempoAndMood() {
        fun song(bpm: Int, level: Double, third: Double): Features {
            val rate = 44100
            val e = FeatureExtractor(rate)
            val x = DoubleArray(rate * 20)
            val beat = rate * 60 / bpm
            for (i in x.indices) {
                val t = i.toDouble() / rate
                val hit = exp(-(i % beat) / 2000.0) * sin(2 * PI * 90 * t)
                val chord = sin(2 * PI * 261.6 * t) + sin(2 * PI * 261.6 * third * t) + sin(2 * PI * 392.0 * t)
                x[i] = level * (hit * .6 + chord * .1)
            }
            e.add(x, x.size, 1)
            return e.result()!!
        }
        val fast = song(128, 1.0, 1.26)
        val slow = song(70, .05, 1.189)
        assertEquals(128f, fast.bpm, 2f)
        assertEquals(70f, slow.bpm, 2f)
        assertTrue(fast.major > 0 && slow.major < 0)
        val map = MoodMap(mapOf("fast" to fast, "slow" to slow, "fast2" to fast.copy(bpm = 126f)))
        assertEquals(Mood.Melancholy, map.mood("slow"))
        val fixed = MoodMap(mapOf("fast" to fast, "slow" to slow), corrections = mapOf("slow" to Mood.Happy))
        assertEquals(Mood.Happy, fixed.mood("slow"))
        assertEquals("fast2", Picker(map, emptyMap()).order(listOf("slow", "fast2").map { Candidate(it, it, "") }, listOf(Candidate("fast", "a", "")),
            emptyList(), emptyList(), emptyMap(), emptyMap(), FlowTaste(), 0) { 0.0 }.first().key)
    }

    @Test fun flowFollowsSoundAndHabits() {
        val f = Features(100f, -15f, 2000f, .5f, 3f, 0f)
        val names = (0 until 24).map { "s$it" }
        // Even songs share one sound and odd songs another.
        val heard = names.associateWith { n -> val odd = n.drop(1).toInt() % 2
            Heard(FloatArray(6), ByteArray(64) { ((if (it % 2 == odd) 180 else 20) + (n.hashCode() * (it + 3) and 15)).toByte() }, emptyList()) }
        val p = Picker(MoodMap(names.associateWith { f }, heard), heard)
        assertTrue(p.alike("s2", "s4")!! > .7f && p.alike("s2", "s5")!! < 0)
        val all = names.map { Candidate(it, "artist $it", "") }
        fun pick(habits: Map<String, Habit> = emptyMap(), unlike: List<String> = emptyList()) =
            p.order(all.drop(1), all.take(1), unlike, all.take(1), habits, emptyMap(), FlowTaste(surprise = 0f), 1_000_000_000L) { 0.0 }.map { it.key }
        assertTrue(pick().take(11).all { it.drop(1).toInt() % 2 == 0 })
        val first = pick().first()
        assertNotEquals(first, pick(mapOf(first to Habit(3, 0, 999_000_000L))).first())      // just played
        assertNotEquals(first, pick(mapOf(first to Habit(0, 4, 0L))).first())                 // always skipped
        // The same artist does not come twice in a row.
        val twin = all.map { if (it.key == first) it.copy(artist = "artist s0") else it }
        assertNotEquals(first, p.order(twin.drop(1), twin.take(1), emptyList(), twin.take(1), emptyMap(), emptyMap(), FlowTaste(0f), 0) { 0.0 }.first().key)
    }

    @Test fun keptSongSurvivesANetworkBreak() {
        val data = ByteArray(1_000_000) { (it * 31 shr 3).toByte() }
        val dir = java.nio.file.Files.createTempDirectory("keep").toFile()
        val up = java.util.concurrent.atomic.AtomicBoolean(true); val opened = java.util.concurrent.atomic.AtomicInteger()
        fun connect(): ByteSource {
            if (!up.get()) throw java.io.IOException("no network")
            opened.incrementAndGet(); val inner = BytesSource(data)
            return object : ByteSource by inner {
                override fun read(position: Long, buffer: ByteArray, offset: Int, count: Int): Int {
                    if (!up.get()) throw java.io.IOException("cut"); Thread.sleep(0, 200_000)
                    return inner.read(position, buffer, offset, count)
                }
            }
        }
        val file = java.io.File(dir, "song")
        val k = KeptSong(file, data.size.toLong(), ::connect, 50_000, 8000); k.use()
        val s = k.source { k.release() }
        assertArrayEquals(data.copyOfRange(400_000, 460_000), s.readFully(400_000, 60_000))     // jumped ahead
        up.set(false)
        Thread { Thread.sleep(900); up.set(true) }.start()
        assertArrayEquals(data, s.readFully(0, data.size))
        assertTrue(k.finish { true }); assertTrue(opened.get() >= 2)
        Thread.sleep(100); s.close()
        // The saved copy needs no network at all.
        val again = KeptSong(file, data.size.toLong(), { throw java.io.IOException("no network") }); again.use()
        assertArrayEquals(data, again.source { again.release() }.readFully(0, data.size))
        // Without a network and without a copy, the reader is told, and an interrupt ends the wait.
        val gone = KeptSong(java.io.File(dir, "other"), 1000, { throw java.io.IOException("no network") }, patience = 300); gone.use()
        assertEquals("no network", runCatching { gone.source {}.readFully(0, 10) }.exceptionOrNull()?.message)
        gone.release(); assertFalse(java.io.File(dir, "other.part").exists())
    }

    private fun tone(rate: Int, seconds: Int, level: Double, hz: Double = 440.0) = DoubleArray(rate * seconds * 2) { sin(2 * PI * hz * (it / 2) / rate) * level }
    private fun rms(x: DoubleArray, from: Int = x.size / 2) = sqrt((from until x.size).sumOf { x[it] * x[it] } / (x.size - from))

    @Test fun quietSongsGetLouderAndLoudOnesSofter() {
        for (level in listOf(.03, .1, .3)) {
            val a = AutoLevel(48000); val x = tone(48000, 12, level)
            for (i in 0 until x.size / 2048) { val b = x.copyOfRange(i * 2048, i * 2048 + 2048); a.process(b, 1024); b.copyInto(x, i * 2048) }
            val db = 20 * log10(rms(x, x.size * 3 / 4))
            if (level == .03) assertEquals(20 * log10(.03 / sqrt(2.0)) + 14, db, .6) else assertEquals(-18.0, db, 1.2)
        }
    }

    @Test fun detailLiftsFaintSoundsOnly() {
        val quiet = tone(48000, 2, .008); val loud = tone(48000, 2, .5); val none = loud.copyOf()
        val q0 = rms(quiet); Detail(48000).process(quiet, 96000, 1f); assertTrue(20 * log10(rms(quiet) / q0) > 6)
        val l0 = rms(loud); Detail(48000).process(loud, 96000, 1f); assertEquals(0.0, 20 * log10(rms(loud) / l0), .3)
        Detail(48000).process(none, 96000, 0f); assertEquals(l0, rms(none), 1e-9)       // the ranges add up again
    }

    @Test fun spaceOpensTheSoundButKeepsTheCentre() {
        val r = java.util.Random(3)
        val x = DoubleArray(48000 * 8) { r.nextGaussian() * .1 }
        val mono = DoubleArray(x.size) { x[it / 2 * 2] }
        fun open(y: DoubleArray): Double { var a = 0.0; var b = 0.0; var c = 0.0; for (i in y.size / 2 until y.size step 2) { a += y[i] * y[i + 1]; b += y[i] * y[i]; c += y[i + 1] * y[i + 1] }; return a / sqrt(b * c) }
        val before = rms(mono); Space(48000).process(mono, mono.size / 2, 1f)
        assertTrue("${open(mono)}", open(mono) < .96 && open(mono) > .3)
        val stereo = DoubleArray(x.size) { val m = x[it / 2 * 2]; if (it % 2 == 0) m + x[it / 2 * 2 + 1] * .4 else m - x[it / 2 * 2 + 1] * .4 }
        val narrow = open(stereo); Space(48000).process(stereo, stereo.size / 2, .6f)
        println("space $narrow ${open(stereo)}"); assertTrue(open(stereo) < narrow - .12)
        assertEquals(0.0, 20 * log10(rms(mono) / before), 2.5)
        val bass = tone(48000, 3, .3, 60.0); Space(48000).process(bass, bass.size / 2, 1f)
        assertTrue(open(bass) > .995)
    }

    @Test fun tubeAddsTheRightHarmonics() {
        fun harmonics(kind: TubeKind): List<Double> {
            val x = tone(48000, 2, .5, 1000.0); TubeAmp(48000).process(x, 96000, .6f, kind)
            return (1..3).map { h -> var a = 0.0; var b = 0.0
                for (i in 48000 until 96000) { val w = 2 * PI * 1000 * h * i / 48000; a += x[2 * i] * sin(w); b += x[2 * i] * cos(w) }; hypot(a, b) / 24000 }
        }
        val sweet = harmonics(TubeKind.Sweet); val rich = harmonics(TubeKind.Rich)
        println("tube $sweet $rich")
        assertTrue(sweet[1] > sweet[2] && rich[2] > rich[1])
        assertTrue(sweet[1] / sweet[0] in .005..(.12)); assertTrue(rich[2] / rich[0] in .002..(.12))
    }

    @Test fun natureSoundsAreHeardAndStaySafe() {
        for (n in Nature.entries) {
            val x = DoubleArray(48000 * 2 * 40); val s = NatureSounds(48000)
            for (i in 0 until 400) { val b = DoubleArray(9600); s.process(b, 4800, mapOf(n to 1f)); b.copyInto(x, i * 9600) }
            val peak = x.maxOf { abs(it) }; println("$n rms ${"%.3f".format(rms(x))} peak ${"%.2f".format(peak)}")
            assertTrue("$n", rms(x) > .004 && peak < 1.35 && x.none { it.isNaN() })
        }
    }

    @Test fun everyGrooveAndPresetIsValid() {
        for (g in Groove.entries) listOf(g.kick, g.snare, g.hat, g.extra).forEach { assertEquals("${g.label} $it", 16, it.length) }
        for ((name, p) in factoryPresets) {
            val x = tone(44100, 2, .8, 300.0); SoundChain(44100).process(x, 88200, p, 0.0)
            assertTrue(name, x.none { it.isNaN() } && x.maxOf { abs(it) } <= 1.0 && rms(x) > .05)
        }
    }

    @Test fun earHearsTheSameToneAtAnyRate() {
        for (rate in listOf(16000, 44100, 96000, 192000)) {
            val got = ArrayList<FloatArray>()
            val e = EarFeed(rate, 1) { got += it.copyOf() }
            val x = DoubleArray(rate * 3) { sin(2 * PI * 1000 * it / rate) * .5 }
            e.add(x, x.size, 1)
            assertEquals(3, got.size)
            val y = got[1]; var a = 0.0; var b = 0.0
            for (i in y.indices) { a += y[i] * sin(2 * PI * 1000 * i / 16000); b += y[i] * cos(2 * PI * 1000 * i / 16000) }
            assertEquals("$rate", .5, hypot(a, b) * 2 / y.size, .02)
        }
    }

    @Test fun slowedTapeIsLongerAndDeeper() {
        val r = Resampler()
        val out = ArrayList<Double>()
        var i = 0
        for (size in listOf(1000, 3000, 7, 4096, 36000)) {
            val x = DoubleArray(size * 2) { sin(2 * PI * 1000 * (i + it / 2) / 48000) }
            val n = r.process(x, size, .8)
            for (k in 0 until n) out += r.output[2 * k]
            i += size
        }
        assertEquals(i / .8, out.size.toDouble(), 6.0)
        // 1000 Hz becomes 800 Hz, with no jump between blocks.
        for (k in 10 until out.size) assertTrue(abs(out[k] - out[k - 1]) < 2 * PI * 800 / 48000 * 1.02)
    }

    @Test fun beatsLandOnTheSongsBeats() {
        val rate = 44100
        val x = DoubleArray(rate * 40)
        val beat = rate * 60 / 92
        val first = rate / 3
        for (b in 0 until (x.size - first) / beat) for (k in 0 until 6000) {
            val i = first + b * beat + k
            // Kick on even beats, snare on odd ones.
            if (i < x.size) x[i] += if (b % 2 == 0) sin(k * .012) * exp(-k / 2000.0) else sin(k * .3) * exp(-k / 900.0) * .6
        }
        val e = FeatureExtractor(rate)
        e.add(x, x.size, 1)
        val beats = e.beats()
        assertTrue("${beats.size}", beats.size in 55..62)
        for (b in beats.drop(2).dropLast(2)) {
            val off = (b * rate - first).mod(beat.toDouble()).let { min(it, beat - it) } / rate
            assertTrue("$b is $off s off", off < .045)
        }
        val index = ((beats[4] * rate - first) / beat).roundToInt()
        assertEquals(0, index % 2)

        val out = DoubleArray(rate * 2)
        DrumMachine(rate).process(out, rate, beats[4], 1.0 / rate, beats, LoFi(beats = 1f))
        assertTrue(out.take(2000).maxOf { abs(it) } > .2)
    }

    @Test fun lofiRemovesHighsAndStaysInRange() {
        val chain = SoundChain(48000)
        val x = DoubleArray(96000) { sin(2 * PI * 15000 * (it / 2) / 48000) * .9 }
        chain.process(x, 48000, factoryPresets.first { it.first == "Bedroom" }.second, 0.0)
        val rms = sqrt((40000 until 96000).sumOf { x[it] * x[it] } / 56000)
        assertTrue("$rms", rms < .08)
    }

    @Test fun dsdTurnsIntoTheRightTone() {
        // A small second-order modulator makes a one-second DSD64 file with a 1 kHz tone at half scale.
        val rate = 2822400
        val bytes = rate / 8 / 4096 * 4096
        val bits = ByteArray(bytes)
        var a = 0.0; var b = 0.0
        for (i in 0 until bytes * 8) {
            val x = .5 * sin(2 * PI * 1000 * i / rate)
            val y = if (b >= 0) 1.0 else -1.0
            a += x - y; b += a - y
            if (y > 0) bits[i / 8] = (bits[i / 8].toInt() or (1 shl (i % 8))).toByte()
        }
        val f = java.nio.ByteBuffer.allocate(92 + bytes * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        f.put("DSD ".toByteArray()).putLong(28).putLong(f.capacity().toLong()).putLong(0)
        f.put("fmt ".toByteArray()).putLong(52).putInt(1).putInt(0).putInt(2).putInt(2).putInt(rate).putInt(1).putLong(bytes * 8L).putInt(4096).putInt(0)
        f.put("data".toByteArray()).putLong(12L + bytes * 2)
        for (k in 0 until bytes / 4096) repeat(2) { f.put(bits, k * 4096, 4096) }
        val d = DsdReader(BytesSource(f.array()))
        assertEquals(176400, d.format.rate)
        val out = ArrayList<Double>(); val block = PcmBlock()
        while (d.read(block)) for (i in 0 until block.frames) { out += block.samples[2 * i]; assertEquals(block.samples[2 * i], block.samples[2 * i + 1], 0.0) }
        assertEquals(bytes / 2, out.size)
        // Fit a 1 kHz sine; what is left is noise.
        val x = out.subList(1000, 1000 + 176400 / 2)
        val w = 2 * PI * 1000 / 176400
        val s = x.indices.sumOf { x[it] * sin(w * it) } * 2 / x.size
        val c = x.indices.sumOf { x[it] * cos(w * it) } * 2 / x.size
        assertEquals(.5, hypot(s, c), .005)
        val rest = sqrt(x.indices.sumOf { (x[it] - s * sin(w * it) - c * cos(w * it)).pow(2) } / x.size)
        assertTrue("$rest", rest < .002)
    }

    @Test fun lrc() {
        val l = parseLrc("[offset:+500]\n[ar:x]\n[00:12.50][01:00.00]<00:12.50>Hello <00:13.00>you\nplain")
        assertEquals(listOf(12000L, 59500L), l.map { it.timeMs })
        assertEquals("Hello you", l[0].text)
    }

    @Test fun titles() {
        assertEquals("Kesariya", cleanTitle("03 - Kesariya (From \"Brahmastra\") [24-bit 96kHz]"))
        assertEquals("99 Problems", cleanTitle("99 Problems"))
        assertEquals("Song (Live)", cleanTitle("Song (Live)"))
    }

    @Test fun scripts() {
        assertEquals(Script.Malayalam, scriptOf("എന്റെ പാട്ട്"))
        assertEquals(Script.Devanagari, scriptOf("तुम ही हो (yeah)"))
        assertNull(scriptOf("Tum hi ho"))
        assertEquals("tum hi ho", easyLatin("tuma hī hō", Script.Devanagari))
        assertEquals("mera dil, neela aasmaan", easyLatin("mērā dila, nīlā āsmāna", Script.Devanagari))
    }
}
