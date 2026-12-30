package com.beeplayer.app

import android.content.Context
import android.media.*
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import com.beeplayer.app.engine.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.roundToLong

enum class Path(val label: String) { BitPerfect("Bit-perfect"), Direct("Direct to DAC"), System("Android mixer") }

data class OutputInfo(val path: Path, val device: String, val rate: Int, val bits: String, val note: String)
data class StreamInfo(val format: TrackFormat, val output: OutputInfo)

/**
 * BeeCore playback. Decodes the queue on its own thread and writes it to one AudioTrack, so songs
 * with the same format follow each other without a gap.
 */
class AudioEngine(
    private val context: Context,
    first: Song,
    startMs: Long,
    startPaused: Boolean,
    private val pure: Boolean,
    private val settings: () -> SoundSettings,
    /** Beat times of a song in seconds, or null while they are not known. */
    private val beatsOf: (Song) -> DoubleArray?,
    private val nextAfter: (Song) -> Song?,
    private val onSong: (Song, StreamInfo) -> Unit,
    private val onFaded: () -> Unit,
    private val onEnd: (error: String?) -> Unit
) {
    @Volatile var positionMs = startMs; private set
    @Volatile var paused = startPaused
    @Volatile private var stopped = false
    @Volatile private var seekMs = if (startMs > 0) startMs else -1L
    @Volatile private var fadeFrames = 0
    @Volatile private var output: Output? = null

    private val audio = context.getSystemService(AudioManager::class.java)
    private val opener = Executors.newSingleThreadExecutor()
    private val thread = Thread({ run(first) }, "beecore").apply { priority = Thread.MAX_PRIORITY; start() }

    fun seek(ms: Long) { seekMs = ms; positionMs = ms }
    fun stop() {
        stopped = true
        if (Thread.currentThread() == thread) return
        thread.join(400)
        // Waiting for the network: do not make the listener wait too.
        if (thread.isAlive) { thread.interrupt(); thread.join(1000) }
    }
    /** Fades to silence over [seconds], then calls onFaded. */
    fun fadeOut(seconds: Int) { fadeFrames = (output?.rate ?: 48000) * seconds }
    fun live(): LiveFrame? = output?.let { it.analyzer.at(it.head()) }
    /** What automatic volume adds now, in dB. */
    fun boostDb() = output?.chain?.boostDb ?: 0f
    fun bitrates(): IntArray = output?.let { it.analyzer.bitrates(it.head()) } ?: IntArray(0)

    /** Part of the output that belongs to one song at one speed. */
    private class Segment(val start: Long, val baseMs: Long, val speed: Float, val song: Song, val info: StreamInfo)

    private inner class Output(val rate: Int, val sourceBits: Int, exact: Boolean, channels: Int) {
        private var usb: AudioDeviceInfo? = null
        private var encoding = AudioFormat.ENCODING_PCM_FLOAT
        private val mask = AudioFormat.CHANNEL_OUT_STEREO
        val chain = SoundChain(rate)
        val resampler = Resampler()
        val drums = DrumMachine(rate)
        val analyzer = Analyzer(rate)
        private val track: AudioTrack
        private val random = java.util.SplittableRandom()
        private var buffer = ByteBuffer.allocateDirect(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
        val info: OutputInfo
        var written = 0L; private set
        @Volatile private var wraps = 0L
        @Volatile private var lastHead = 0L

        init {
            var path = Path.System
            val device = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.isUsb }
            var note = when {
                device == null -> "Connect a USB DAC for bit-perfect sound"
                Build.VERSION.SDK_INT < 34 -> "Bit-perfect needs Android 14 or newer"
                else -> {
                    val modes = audio.getSupportedMixerAttributes(device).filter {
                        it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
                            it.format.channelMask == mask && intBits(it.format.encoding) > 0
                    }
                    val fits = modes.filter { it.format.sampleRate == rate && intBits(it.format.encoding) >= sourceBits }
                    // Pure needs no more bits than the file has. Processed sound uses the most the DAC takes.
                    val choice = if (pure) fits.minByOrNull { intBits(it.format.encoding) }
                        else fits.maxByOrNull { intBits(it.format.encoding) }
                    when {
                        modes.isEmpty() -> "This phone does not offer a bit-perfect path to this DAC"
                        choice == null -> "The DAC does not accept ${khz(rate)} at $sourceBits bits on this phone"
                        !audio.setPreferredMixerAttributes(attributes, device, choice) -> "Android refused the direct path"
                        else -> {
                            usb = device
                            encoding = choice.format.encoding
                            val clean = pure && exact && channels <= 2 && sourceBits > 0
                            path = if (clean) Path.BitPerfect else Path.Direct
                            when {
                                clean -> "Every bit of the file goes to the DAC"
                                !pure -> "BeeRich sound at the song's own sample rate, past the Android mixer"
                                channels > 2 -> "Mixed down to stereo, past the Android mixer"
                                else -> "Straight to the DAC. ${if (sourceBits == 0) "This file is not lossless" else "Decoded by the phone"}"
                            }
                        }
                    }
                }
            }
            val format = AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(encoding).build()
            val frame = bytesPer(encoding) * 2
            val min = AudioTrack.getMinBufferSize(rate, mask, encoding)
            track = try {
                AudioTrack.Builder().setAudioAttributes(attributes).setAudioFormat(format)
                    .setBufferSizeInBytes(maxOf(min * 2, rate * 3 / 10 * frame) / frame * frame)
                    .setTransferMode(AudioTrack.MODE_STREAM).build()
            } catch (e: Exception) {
                release()
                throw IllegalStateException("This phone cannot play ${khz(rate)}", e)
            }
            (usb ?: device)?.let { track.setPreferredDevice(it) }
            if (path == Path.System && device == null) {
                val mixer = audio.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 0
                if (mixer in 1 until rate) note = "Android's usual output is ${khz(mixer)}. $note"
            }
            info = OutputInfo(path, deviceName(usb ?: device ?: track.routedDevice ?: defaultDevice()), rate,
                intBits(encoding).let { if (it == 0) "32-bit float" else "$it-bit" }, note)
        }

        private fun defaultDevice(): AudioDeviceInfo? =
            if (Build.VERSION.SDK_INT >= 33) audio.getAudioDevicesForAttributes(attributes).firstOrNull() else null

        /** Frames that have left the buffer. AudioTrack counts them in 32 bits, which wrap after hours of 192 kHz. */
        fun head(): Long = synchronized(this) {
            val now = runCatching { track.playbackHeadPosition.toLong() and 0xffffffffL }.getOrDefault(lastHead)
            if (now < lastHead) wraps += 1L shl 32
            lastHead = now
            wraps + now
        }

        fun matches(f: TrackFormat) = f.rate == rate && f.bits == sourceBits

        fun flush() {
            track.pause(); track.flush()
            synchronized(this) { wraps = 0; lastHead = 0 }
            written = 0
            drums.reset()
            analyzer.clear()
        }

        fun pause() { if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause() }
        fun play() { if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play() }

        fun encode(x: DoubleArray, frames: Int): ByteBuffer {
            val count = frames * 2
            val size = count * bytesPer(encoding)
            if (buffer.capacity() < size) buffer = ByteBuffer.allocateDirect(size * 2).order(ByteOrder.LITTLE_ENDIAN)
            val out = buffer
            out.clear()
            val bits = intBits(encoding)
            if (bits == 0) for (i in 0 until count) out.putFloat(x[i].toFloat())
            else {
                val full = 1L shl (bits - 1)
                // Processed sound has more detail than 16 or 24 bits hold. Dither keeps it as faint noise, not distortion.
                val dither = !pure && bits < 32
                for (i in 0 until count) {
                    var v = x[i] * full
                    if (dither) v += random.nextDouble() - random.nextDouble()
                    val n = v.roundToLong().coerceIn(-full, full - 1).toInt()
                    when (bits) {
                        16 -> out.putShort(n.toShort())
                        24 -> { out.put(n.toByte()); out.put((n shr 8).toByte()); out.put((n shr 16).toByte()) }
                        else -> out.putInt(n)
                    }
                }
            }
            out.flip()
            return out
        }

        fun write(pcm: ByteBuffer): Int {
            val n = track.write(pcm, pcm.remaining(), AudioTrack.WRITE_NON_BLOCKING)
            check(n >= 0) { "The audio output stopped ($n)" }
            written += n / (bytesPer(encoding) * 2)
            return n
        }

        fun finish() = track.stop()
        private fun release() {
            if (Build.VERSION.SDK_INT >= 34) usb?.let { audio.clearPreferredMixerAttributes(attributes, it) }
        }
        fun close() { runCatching { track.release() }; runCatching { release() } }
    }

    private fun run(first: Song) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
        val wake = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bee:audio")
        @Suppress("DEPRECATION")
        val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "bee:stream")
        val segments = ArrayDeque<Segment>()
        var shown: Segment? = null
        var source: PcmSource? = null
        var coming: Pair<Song, Future<PcmSource>>? = null
        var error: String? = null
        val block = PcmBlock()
        var stereo = DoubleArray(0)
        var fade = 1.0

        fun track() {
            val o = output ?: return
            if (seekMs >= 0) return
            val head = o.head()
            while (segments.size > 1 && segments[1].start <= head) segments.removeFirst()
            val s = segments.firstOrNull() ?: return
            positionMs = s.baseMs + ((head - s.start) * 1000.0 / o.rate * s.speed).toLong().coerceAtLeast(0)
            if (shown?.song !== s.song || shown?.info != s.info) { shown = s; onSong(s.song, s.info) }
        }

        fun drain(o: Output) {
            o.finish()
            val until = System.currentTimeMillis() + 3000
            while (!stopped && seekMs < 0 && o.head() < o.written && System.currentTimeMillis() < until) {
                track(); Thread.sleep(10)
            }
        }

        try {
            wake.acquire(6 * 60 * 60 * 1000L)
            var song = first
            if (song.onNetwork) wifi.acquire()
            source = openPcm(context, song, true)
            var fresh = true      // the next block starts a new song or a new position
            var speed = 1f
            while (!stopped) {
                val target = seekMs
                if (target >= 0) {
                    seekMs = -1
                    // The listener may still be hearing the previous song while the next one decodes.
                    val heard = segments.firstOrNull()?.song ?: song
                    if (heard !== song) { source?.close(); song = heard; source = openPcm(context, song, true) }
                    source!!.seek(target)
                    output?.flush()
                    output?.analyzer?.newTrack()
                    segments.clear(); fresh = true
                }
                if (paused) { output?.pause(); Thread.sleep(20); continue }

                val s = source!!
                if (!s.read(block)) {
                    val next = nextAfter(song)
                    if (next == null) {
                        output?.let { drain(it) }
                        if (seekMs >= 0) { output?.close(); output = null; segments.clear(); continue }
                        break
                    }
                    val ready = coming?.takeIf { it.first == next }?.second ?: opener.submit(Callable { openPcm(context, next, true) })
                    if (coming?.second !== ready) coming?.second?.let { closeLater(it) }
                    coming = null
                    if (next.onNetwork && !wifi.isHeld) wifi.acquire()
                    val opened = try { ready.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }
                    s.close(); source = opened; song = next; fresh = true
                    output?.analyzer?.newTrack()
                    continue
                }
                val f = s.format
                var out = output
                if (out != null && !out.matches(f)) {
                    drain(out); out.close(); output = null; segments.clear(); out = null
                    if (seekMs >= 0) continue
                }
                val o = out ?: Output(f.rate, f.bits, f.exact, f.channels).also { output = it }

                // Open the next song early, so a slow network does not cause a gap.
                if (coming == null && f.durationMs > 0 && f.durationMs - block.positionUs / 1000 < 20_000)
                    nextAfter(song)?.let { n -> coming = n to opener.submit(Callable { openPcm(context, n, true) }) }

                var frames = block.frames
                if (stereo.size < frames * 2) stereo = DoubleArray(frames * 2)
                toStereo(block.samples, f.channels, frames, stereo)
                val sound = settings()
                o.analyzer.recording(stereo, frames)
                val wantSpeed = if (pure) 1f else sound.speed
                if (fresh || wantSpeed != speed) {
                    if (fresh) o.chain.newSong()
                    speed = wantSpeed; fresh = false
                    segments.addLast(Segment(o.written, block.positionUs / 1000, speed, song, StreamInfo(f, o.info)))
                }
                o.analyzer.source(frames, block.fileBytes, block.bitMask, f.bits, f.rate)
                var pcm = stereo
                if (!pure) {
                    if (speed != 1f) { frames = o.resampler.process(stereo, frames, speed.toDouble()); pcm = o.resampler.output }
                    val beats = sound.lofi?.takeIf { it.beats > 0 }?.let { beatsOf(song) }
                    if (beats != null) o.drums.process(pcm, frames, block.positionUs / 1e6, speed.toDouble() / o.rate, beats, sound.lofi!!)
                    o.chain.process(pcm, frames, sound, s.tags.replayGainDb ?: 0.0)
                }
                if (fadeFrames > 0) {
                    val step = 1.0 / fadeFrames
                    for (i in 0 until frames) { fade = maxOf(0.0, fade - step); pcm[2 * i] *= fade; pcm[2 * i + 1] *= fade }
                }
                o.analyzer.process(pcm, frames, o.chain.reductionDb)
                val data = o.encode(pcm, frames)
                while (data.hasRemaining() && !stopped && seekMs < 0) {
                    if (paused) { o.pause(); Thread.sleep(20); continue }
                    o.play()
                    val n = o.write(data)
                    track()
                    if (n == 0) Thread.sleep(5)
                }
                if (fade == 0.0) { fadeFrames = 0; fade = 1.0; paused = true; o.pause(); onFaded() }
            }
        } catch (_: InterruptedException) {
        } catch (e: Throwable) {
            error = e.message ?: "Cannot play this file"
        } finally {
            coming?.second?.let { closeLater(it) }
            opener.shutdown()
            runCatching { source?.close() }
            output?.close(); output = null
            if (wifi.isHeld) wifi.release()
            if (wake.isHeld) wake.release()
            if (!stopped) onEnd(error)
        }
    }

    private fun closeLater(f: Future<PcmSource>) {
        runCatching { opener.execute { runCatching { f.get().close() } } }
    }

    private fun toStereo(x: DoubleArray, channels: Int, frames: Int, out: DoubleArray) {
        when (channels) {
            1 -> for (i in 0 until frames) { out[2 * i] = x[i]; out[2 * i + 1] = x[i] }
            2 -> System.arraycopy(x, 0, out, 0, frames * 2)
            else -> for (i in 0 until frames) {
                // Front left and right, centre, then surrounds. The scale leaves room for the sum.
                val at = i * channels
                val centre = if (channels == 4) 0.0 else x[at + 2] * .707
                val rear = if (channels >= 6) 4 else if (channels >= 4) channels - 2 else -1
                val l = x[at] + centre + if (rear > 0) x[at + rear] * .707 else 0.0
                val r = x[at + 1] + centre + if (rear > 0) x[at + rear + 1] * .707 else 0.0
                out[2 * i] = l * .414; out[2 * i + 1] = r * .414
            }
        }
    }

    companion object {
        val attributes: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        private fun bytesPer(encoding: Int) = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> 2; AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3; else -> 4
        }
        fun intBits(encoding: Int) = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> 16; AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
            AudioFormat.ENCODING_PCM_32BIT -> 32; else -> 0
        }
    }
}

val AudioDeviceInfo.isUsb get() = type == AudioDeviceInfo.TYPE_USB_DEVICE || type == AudioDeviceInfo.TYPE_USB_HEADSET

fun khz(rate: Int) = "${if (rate % 1000 == 0) "${rate / 1000}" else "${rate / 1000.0}"} kHz"

fun deviceName(d: AudioDeviceInfo?): String = when (d?.type) {
    null -> "Phone output"
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Phone speaker"
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired headphones"
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET -> "${d.productName} (Bluetooth)"
    AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET ->
        d.productName.toString().removePrefix("USB-Audio - ").ifBlank { "USB DAC" }
    else -> d.productName.toString()
}
