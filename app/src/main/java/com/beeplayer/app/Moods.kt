package com.beeplayer.app

import android.content.Context
import androidx.compose.runtime.*
import com.beeplayer.app.engine.*
import kotlinx.coroutines.*
import java.time.LocalTime
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

/** Listens to the library in the background, sorts it by mood, and picks what comes next. */
object Moods {
    var map by mutableStateOf(MoodMap(emptyMap())); private set
    var measured by mutableIntStateOf(0); private set
    private val features = ConcurrentHashMap<String, Features>()
    private val failed = ConcurrentHashMap.newKeySet<String>()
    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private val beatTimes = ConcurrentHashMap<String, DoubleArray>()
    private val beatJobs = ConcurrentHashMap.newKeySet<String>()

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        scope.launch(Dispatchers.IO) {
            Store.of(app).features().forEach { (k, v) -> if (v != null) features[k] = v else failed += k }
            publish()
        }
    }

    private suspend fun publish() {
        val m = MoodMap(features.toMap())
        withContext(Dispatchers.Main) { map = m; measured = features.size }
    }

    fun measure(songs: List<Song>) {
        job?.cancel()
        job = scope.launch(Dispatchers.IO) {
            delay(3000)     // let the app open first
            var since = 0
            for (s in songs) {
                if (!isActive) break
                if (features.containsKey(s.key) || s.key in failed) continue
                val f = try { measureOne(s) } catch (e: CancellationException) { throw e } catch (e: java.io.IOException) {
                    if (s.onNetwork) continue   // the server may be away; try again next time
                    null
                } catch (e: Exception) { null }
                if (f != null) features[s.key] = f else failed += s.key
                Store.of(app).putFeatures(s.key, f)
                if (++since % 8 == 0) publish()
                delay(150)
            }
            if (since > 0) publish()
        }
    }

    private suspend fun measureOne(song: Song): Features? = openPcm(app, song).use { p ->
        // The middle of a song says more than its intro.
        if (p.format.durationMs > 90_000) p.seek(p.format.durationMs * 2 / 5)
        val e = FeatureExtractor(p.format.rate)
        val b = PcmBlock()
        var left = p.format.rate * 30L
        while (left > 0 && p.read(b)) { yield(); e.add(b.samples, b.frames, p.format.channels); left -= b.frames }
        e.result()
    }

    /** Beat times for lo-fi drums. The first call starts the search and returns null until it is done. */
    fun beats(song: Song): DoubleArray? {
        beatTimes[song.key]?.let { return it }
        if (beatJobs.add(song.key)) scope.launch(Dispatchers.IO) {
            val found = runCatching {
                openPcm(app, song).use { p ->
                    val e = FeatureExtractor(p.format.rate)
                    val b = PcmBlock()
                    while (p.read(b)) e.add(b.samples, b.frames, p.format.channels)
                    e.beats()
                }
            }.getOrDefault(DoubleArray(0))
            if (beatTimes.size > 50) beatTimes.clear()
            beatTimes[song.key] = found
        }
        return null
    }

    /** The mood played most around this hour, or a sensible guess before there is any history. */
    fun suggestion(plays: List<Play>): Mood {
        val hour = LocalTime.now().hour
        val zone = java.time.ZoneId.systemDefault()
        val votes = plays.filter { !it.skipped }.mapNotNull { p ->
            val h = java.time.Instant.ofEpochMilli(p.at).atZone(zone).hour
            val apart = Math.floorMod(h - hour, 24).let { min(it, 24 - it) }
            if (apart <= 2) map.mood(p.key)?.let { it to 3 - apart } else null
        }.groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }
        if (votes.values.sum() >= 12) return votes.maxBy { it.value }.key
        return when (hour) { in 5..10 -> Mood.Happy; in 11..18 -> Mood.Energetic; else -> Mood.Calm }
    }

    /** A set of up to [count] songs in one mood. Each song follows well from the one before it. */
    fun playlist(mood: Mood, songs: List<Song>, habits: Map<String, Habit>, count: Int = 40): List<Song> {
        val byKey = songs.filter { map.mood(it.key) == mood }.associateBy { it.key }
        val left = byKey.keys.toMutableSet()
        val out = ArrayList<Song>()
        var last: String? = null
        while (left.isNotEmpty() && out.size < count) {
            val k = map.next(last, left, habits, System.currentTimeMillis()).first()
            out += byKey[k]!!; left -= k; last = k
        }
        return out
    }

    fun nextLike(song: Song, songs: List<Song>, avoid: Set<String>, habits: Map<String, Habit>): Song? {
        val pool = songs.filter { it.key !in avoid && it.key != song.key }.associateBy { it.key }
        return map.next(song.key, pool.keys, habits, System.currentTimeMillis()).firstOrNull()?.let { pool[it] }
    }
}
