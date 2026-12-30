package com.beeplayer.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.beeplayer.app.engine.Features
import com.beeplayer.app.engine.Habit
import com.beeplayer.app.engine.Heard
import com.beeplayer.app.engine.Mood
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class Play(val key: String, val title: String, val artist: String, val album: String,
    val at: Long, val ms: Long, val skipped: Boolean, val lossless: Boolean)

/** Listening history and measured song features. It never leaves the phone. */
class Store private constructor(context: Context) : SQLiteOpenHelper(context, "bee.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE plays(key TEXT, title TEXT, artist TEXT, album TEXT, at INTEGER, ms INTEGER, skipped INTEGER, lossless INTEGER)")
        db.execSQL("CREATE INDEX plays_at ON plays(at)")
        db.execSQL("CREATE TABLE features(key TEXT PRIMARY KEY, bpm REAL, energy REAL, bright REAL, beat REAL, onsets REAL, major REAL)")
        onUpgrade(db, 1, 2)
    }
    override fun onUpgrade(db: SQLiteDatabase, from: Int, to: Int) {
        db.execSQL("CREATE TABLE heard(key TEXT PRIMARY KEY, moods TEXT, style BLOB, tags TEXT)")
        db.execSQL("CREATE TABLE moodfix(key TEXT PRIMARY KEY, mood TEXT)")
    }

    /** What BeeEar heard in a song. */
    fun putHeard(key: String, h: Heard) {
        writableDatabase.insertWithOnConflict("heard", null, ContentValues().apply {
            put("key", key); put("moods", h.moods.joinToString(" ")); put("style", h.style); put("tags", h.tags.joinToString("|"))
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun heard(): Map<String, Heard> = buildMap {
        readableDatabase.rawQuery("SELECT * FROM heard", null).use { c ->
            while (c.moveToNext()) put(c.getString(0), Heard(c.getString(1).split(' ').map { it.toFloat() }.toFloatArray(),
                c.getBlob(2), c.getString(3).split('|').filter { it.isNotEmpty() }))
        }
    }

    fun fixMood(key: String, m: Mood?) {
        if (m == null) writableDatabase.delete("moodfix", "key = ?", arrayOf(key))
        else writableDatabase.insertWithOnConflict("moodfix", null, ContentValues().apply { put("key", key); put("mood", m.name) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun moodFixes(): Map<String, Mood> = buildMap {
        readableDatabase.rawQuery("SELECT * FROM moodfix", null).use { c -> while (c.moveToNext()) put(c.getString(0), Mood.valueOf(c.getString(1))) }
    }

    /** How much each artist is played, from 0 to 1. */
    fun artistLove(): Map<String, Double> {
        val n = HashMap<String, Int>()
        readableDatabase.rawQuery("SELECT artist, SUM(1 - 2 * skipped) FROM plays GROUP BY artist", null).use { c -> while (c.moveToNext()) n[c.getString(0)] = c.getInt(1) }
        val most = n.values.maxOrNull()?.coerceAtLeast(5) ?: 5
        return n.mapValues { (it.value / most.toDouble()).coerceIn(-1.0, 1.0) }
    }

    fun add(p: Play) {
        writableDatabase.insert("plays", null, ContentValues().apply {
            put("key", p.key); put("title", p.title); put("artist", p.artist); put("album", p.album)
            put("at", p.at); put("ms", p.ms); put("skipped", p.skipped); put("lossless", p.lossless)
        })
    }

    fun plays(since: Long = 0): List<Play> = buildList {
        readableDatabase.rawQuery("SELECT * FROM plays WHERE at >= ? ORDER BY at", arrayOf("$since")).use { c ->
            while (c.moveToNext()) add(Play(c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                c.getLong(4), c.getLong(5), c.getInt(6) == 1, c.getInt(7) == 1))
        }
    }

    fun clearPlays() { writableDatabase.delete("plays", null, null) }

    fun habits(): Map<String, Habit> = buildMap {
        readableDatabase.rawQuery("SELECT key, SUM(1 - skipped), SUM(skipped), MAX(at) FROM plays GROUP BY key", null).use { c ->
            while (c.moveToNext()) put(c.getString(0), Habit(c.getInt(1), c.getInt(2), c.getLong(3)))
        }
    }

    /** [f] is null when the song cannot be measured, so it is not tried again. */
    fun putFeatures(key: String, f: Features?) {
        writableDatabase.insertWithOnConflict("features", null, ContentValues().apply {
            put("key", key); put("bpm", f?.bpm ?: 0f); put("energy", f?.energy ?: 0f); put("bright", f?.brightness ?: 0f)
            put("beat", f?.beat ?: 0f); put("onsets", f?.onsets ?: 0f); put("major", f?.major ?: 0f)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun features(): Map<String, Features?> = buildMap {
        readableDatabase.rawQuery("SELECT * FROM features", null).use { c ->
            while (c.moveToNext()) put(c.getString(0), if (c.getFloat(1) == 0f) null else
                Features(c.getFloat(1), c.getFloat(2), c.getFloat(3), c.getFloat(4), c.getFloat(5), c.getFloat(6)))
        }
    }

    companion object {
        @Volatile private var one: Store? = null
        fun of(context: Context) = one ?: synchronized(this) { one ?: Store(context.applicationContext).also { one = it } }
    }
}

data class Stats(
    val totalMs: Long, val songs: Int, val losslessShare: Float,
    val days: List<Pair<LocalDate, Long>>,
    val topSongs: List<Pair<Play, Int>>, val topArtists: List<Pair<String, Long>>,
    val hours: LongArray
)

fun statsOf(plays: List<Play>, days: Int, today: LocalDate = LocalDate.now()): Stats {
    val zone = ZoneId.systemDefault()
    val perDay = plays.groupBy { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() }
    val hours = LongArray(24)
    plays.forEach { hours[Instant.ofEpochMilli(it.at).atZone(zone).hour] += it.ms }
    val total = plays.sumOf { it.ms }
    return Stats(total, plays.count { !it.skipped }, if (total > 0) plays.filter { it.lossless }.sumOf { it.ms } / total.toFloat() else 0f,
        (days - 1 downTo 0).map { d -> today.minusDays(d.toLong()).let { it to (perDay[it]?.sumOf { p -> p.ms } ?: 0L) } },
        plays.filter { !it.skipped }.groupBy { it.key }.map { it.value.last() to it.value.size }.sortedByDescending { it.second }.take(10),
        plays.groupBy { it.artist }.map { it.key to it.value.sumOf { p -> p.ms } }.sortedByDescending { it.second }.take(8),
        hours)
}
