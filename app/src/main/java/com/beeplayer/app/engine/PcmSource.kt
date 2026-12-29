package com.beeplayer.app.engine

import java.io.Closeable

data class TrackFormat(
    val codec: String,
    val lossless: Boolean,
    val rate: Int,
    val channels: Int,
    /** Bit depth of the file, 0 for lossy codecs, which have none. */
    val bits: Int,
    val durationMs: Long,
    /** True when decoding kept every bit of the file. */
    val exact: Boolean
)

/** Interleaved samples in -1..1. A double holds every integer format up to 32 bits exactly. */
class PcmBlock {
    var samples = DoubleArray(0)
    var frames = 0
    var positionUs = 0L
    /** Bytes this block took in the file, for the live bitrate. */
    var fileBytes = 0
    /** All sample values OR-ed together, left-aligned to 32 bits. Shows how many bits are really used. */
    var bitMask = 0
    fun reserve(size: Int) { if (samples.size < size) samples = DoubleArray(size) }
}

interface PcmSource : Closeable {
    val format: TrackFormat
    val tags: Tags get() = Tags()
    /** Fills [block] with the next samples. Returns false at the end. */
    fun read(block: PcmBlock): Boolean
    fun seek(ms: Long)
}

class Tags(private val values: Map<String, String> = emptyMap(), val pictureAt: Long = -1, val pictureSize: Int = 0) {
    operator fun get(vararg names: String): String? =
        names.firstNotNullOfOrNull { values[it.uppercase()]?.trim()?.ifEmpty { null } }
    val replayGainDb: Double? get() =
        get("REPLAYGAIN_TRACK_GAIN")?.lowercase()?.removeSuffix("db")?.trim()?.toDoubleOrNull()
}
