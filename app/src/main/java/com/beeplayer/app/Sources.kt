package com.beeplayer.app

import android.content.Context
import android.media.*
import android.net.Uri
import com.beeplayer.app.engine.*
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

private class LocalSource(context: Context, uri: Uri) : ByteSource {
    private val fd = context.contentResolver.openAssetFileDescriptor(uri, "r") ?: throw IOException("File not found")
    private val stream = FileInputStream(fd.fileDescriptor)
    private val start = fd.startOffset
    override val length = if (fd.length >= 0) fd.length else stream.channel.size()
    override fun read(position: Long, buffer: ByteArray, offset: Int, count: Int) =
        stream.channel.read(ByteBuffer.wrap(buffer, offset, count), start + position)
    override fun close() { stream.close(); fd.close() }
}

fun openBytes(context: Context, song: Song): ByteSource =
    if (song.onNetwork) (if (Keeper.saved(context, song)) Keeper.source(context, song) else null) ?: Network.open(song) else LocalSource(context, Uri.parse(song.uri))

/**
 * Opens a song with BeeCore's own decoder when it has one, or with the phone's decoder.
 * With [keep], a network song is saved on the phone while it is read.
 */
fun openPcm(context: Context, song: Song, keep: Boolean = false): PcmSource {
    fun bytes() = if (!song.onNetwork) openBytes(context, song) else
        (if (keep) Keeper.source(context, song) else null) ?: PrefetchSource(openBytes(context, song), ahead = if (keep) 32 else 6)
    val first = bytes()
    val head = try { first.readFully(0, 4) } catch (e: Exception) { first.close(); throw e }
    val magic = String(head, Charsets.ISO_8859_1)
    if (magic == "fLaC" || magic.startsWith("ID3") && song.extension == "FLAC") return FlacDecoder(first)
    if (magic == "DSD " || magic == "FRM8") return DsdReader(first)
    if (magic == "RIFF" || magic == "RF64") {
        try { return WavReader(first) } catch (_: IOException) { return CodecSource(bytes()) }
    }
    return CodecSource(first)
}

class MediaBytes(private val source: ByteSource) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int) =
        if (size == 0) 0 else source.read(position, buffer, offset, size)
    override fun getSize() = source.length
    override fun close() {}
}

/** MP3, AAC, Opus, Vorbis, ALAC and others, through the phone's decoders. */
private class CodecSource(private val bytes: ByteSource) : PcmSource {
    private val extractor = MediaExtractor()
    private var codec: MediaCodec? = null
    private var output: MediaFormat
    private val info = MediaCodec.BufferInfo()
    private var inputDone = false
    private var ended = false
    private var pendingBytes = 0
    override var format: TrackFormat; private set

    init {
        try {
            extractor.setDataSource(MediaBytes(bytes))
            val index = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")
            } ?: throw IOException("No audio in this file")
            extractor.selectTrack(index)
            output = extractor.getTrackFormat(index)
            val mime = output.getString(MediaFormat.KEY_MIME)!!
            val lossless = mime == "audio/alac" || mime == "audio/raw" || mime == "audio/flac"
            val name = when {
                mime == "audio/mpeg" -> "MP3"; mime.startsWith("audio/mp4a") -> "AAC"; mime == "audio/raw" -> "PCM"
                mime == "audio/eac3" || mime == "audio/eac3-joc" -> "Dolby Digital Plus"; mime == "audio/ac3" -> "Dolby Digital"
                else -> mime.substringAfter('/').uppercase()
            }
            val bits = if (lossless) output.getInteger("bits-per-sample", 16) else 0
            format = TrackFormat(name, lossless, output.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                output.getInteger(MediaFormat.KEY_CHANNEL_COUNT), bits,
                if (output.containsKey(MediaFormat.KEY_DURATION)) output.getLong(MediaFormat.KEY_DURATION) / 1000 else 0, false)
            if (mime != "audio/raw") {
                val request = MediaFormat(output)
                request.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_FLOAT)
                codec = try { MediaCodec.createDecoderByType(mime) } catch (e: Exception) {
                    throw IOException("This phone has no decoder for $name files")
                }.apply { configure(request, null, null, 0); start() }
            }
        } catch (e: Exception) { close(); throw e }
    }

    override fun read(block: PcmBlock): Boolean {
        val c = codec
        if (c == null) {
            val raw = ByteBuffer.allocateDirect(1 shl 18)
            val n = extractor.readSampleData(raw, 0)
            if (n < 0) return false
            raw.position(0); raw.limit(n)
            pendingBytes = n
            fill(block, raw, extractor.sampleTime)
            extractor.advance()
            return true
        }
        while (!ended) {
            if (!inputDone) {
                val i = c.dequeueInputBuffer(2000)
                if (i >= 0) {
                    val n = extractor.readSampleData(c.getInputBuffer(i)!!, 0)
                    if (n < 0) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                    else { pendingBytes += n; c.queueInputBuffer(i, 0, n, extractor.sampleTime, 0); extractor.advance() }
                }
            }
            val o = c.dequeueOutputBuffer(info, 2000)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                output = c.outputFormat
                format = format.copy(rate = output.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                    channels = output.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
            } else if (o >= 0) {
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) ended = true
                val has = info.size > 0
                if (has) {
                    val b = c.getOutputBuffer(o)!!
                    b.position(info.offset); b.limit(info.offset + info.size)
                    fill(block, b, info.presentationTimeUs)
                }
                c.releaseOutputBuffer(o, false)
                if (has) return true
            }
        }
        return false
    }

    private fun fill(block: PcmBlock, b: ByteBuffer, timeUs: Long) {
        b.order(ByteOrder.LITTLE_ENDIAN)
        val encoding = output.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        val width = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> 2; AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
            AudioFormat.ENCODING_PCM_8BIT -> 1; else -> 4
        }
        val count = b.remaining() / width
        block.reserve(count)
        for (i in 0 until count) block.samples[i] = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> b.short / 32768.0
            AudioFormat.ENCODING_PCM_8BIT -> ((b.get().toInt() and 0xff) - 128) / 128.0
            AudioFormat.ENCODING_PCM_24BIT_PACKED ->
                ((b.get().toInt() and 0xff) or ((b.get().toInt() and 0xff) shl 8) or (b.get().toInt() shl 16)) / 8388608.0
            AudioFormat.ENCODING_PCM_32BIT -> b.int / 2147483648.0
            else -> b.float.toDouble()
        }
        block.frames = count / format.channels
        block.positionUs = timeUs
        block.fileBytes = pendingBytes; pendingBytes = 0
        block.bitMask = 0
    }

    override fun seek(ms: Long) {
        extractor.seekTo(ms * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        codec?.flush()
        inputDone = false; ended = false; pendingBytes = 0
    }

    override fun close() {
        runCatching { codec?.release() }
        runCatching { extractor.release() }
        bytes.close()
    }
}
