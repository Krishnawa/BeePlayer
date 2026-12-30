package com.beeplayer.app

import android.content.Context
import androidx.compose.runtime.*
import com.beeplayer.app.engine.*
import kotlinx.coroutines.*
import java.time.LocalTime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import kotlin.math.min

/** Listens to the library in the background, sorts it by mood, and picks what comes next. */
object Moods {
    var map by mutableStateOf(MoodMap(emptyMap())); private set
    var measured by mutableIntStateOf(0); private set
    @Volatile private var picker = Picker(MoodMap(emptyMap()), emptyMap())
    private val features = ConcurrentHashMap<String, Features>()
    private val heard = ConcurrentHashMap<String, Heard>()
    private val fixes = ConcurrentHashMap<String, Mood>()
    private val failed = ConcurrentHashMap.newKeySet<String>()
    private val hurry = ConcurrentLinkedDeque<Song>()
    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private val beatTimes = ConcurrentHashMap<String, DoubleArray>()
    private val beatJobs = ConcurrentHashMap.newKeySet<String>()
    private val loaded = CompletableDeferred<Unit>()

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        scope.launch(Dispatchers.IO) {
            val store = Store.of(app)
            store.features().forEach { (k, v) -> if (v != null) features[k] = v else failed += k }
            heard.putAll(store.heard()); fixes.putAll(store.moodFixes())
            publish()
            loaded.complete(Unit)
        }
    }

    private suspend fun publish() {
        val h = heard.toMap(); val m = MoodMap(features.toMap(), h, fixes.toMap()); val p = Picker(m, h)
        withContext(Dispatchers.Main) { map = m; picker = p; measured = features.size }
    }

    fun tags(song: Song) = heard[song.key]?.tags ?: emptyList()

    /** The listener says what mood a song has. Null goes back to BeeEar's opinion. */
    fun correct(song: Song, mood: Mood?) {
        if (mood == null) fixes.remove(song.key) else fixes[song.key] = mood
        scope.launch(Dispatchers.IO) { Store.of(app).fixMood(song.key, mood); publish() }
    }
    fun corrected(song: Song) = fixes[song.key]

    private fun waiting(s: Song) = s.key !in failed && (!features.containsKey(s.key) || !heard.containsKey(s.key) && Ear.of(app) != null)

    fun measure(songs: List<Song>) {
        job?.cancel()
        job = scope.launch(Dispatchers.IO) {
            loaded.await()
            delay(3000)     // let the app open first
            var since = 0
            suspend fun one(s: Song) {
                if (!waiting(s)) return
                val f = try { measureOne(s) } catch (e: CancellationException) { throw e } catch (e: java.io.IOException) {
                    if (s.onNetwork) return   // the server may be away; try again next time
                    null
                } catch (e: Exception) { null }
                if (f != null) { features[s.key] = f.first; f.second?.let { heard[s.key] = it; Store.of(app).putHeard(s.key, it) } } else failed += s.key
                Store.of(app).putFeatures(s.key, f?.first)
                if (++since % 8 == 0) publish()
            }
            for (s in songs) {
                // Songs that just started to play go first, so that Bee Flow knows them.
                while (true) { one(hurry.pollFirst() ?: break); publish() }
                if (!isActive) break
                if (waiting(s)) { one(s); delay(100) }
            }
            if (since > 0) publish()
        }
    }

    private suspend fun measureOne(song: Song): Pair<Features, Heard?>? = openPcm(app, song).use { p ->
        val rate = p.format.rate; val length = p.format.durationMs
        val e = FeatureExtractor(rate)
        val ear = Ear.of(app)?.Session()
        val b = PcmBlock()
        suspend fun listen(from: Long, seconds: Int, every: Int, measure: Boolean) {
            if (from > 0) p.seek(from)
            val feed = ear?.let { EarFeed(rate, every, it.hear) }
            var left = rate.toLong() * seconds
            while (left > 0 && p.read(b)) {
                yield()
                if (measure) e.add(b.samples, b.frames, p.format.channels)
                feed?.add(b.samples, b.frames, p.format.channels); left -= b.frames
            }
        }
        // The middle of a song says more than its intro. BeeEar also hears a verse before and after it.
        listen(if (length > 90_000) length * 2 / 5 else 0, 30, 2, true)
        if (length > 90_000) { listen(length / 6, 6, 1, false); listen(length * 3 / 4, 6, 1, false) }
        e.result()?.let { it to ear?.result() }
    }

    /** Beat times for lo-fi drums. The first call starts the search and returns null until it is done. */
    fun beats(song: Song): DoubleArray? {
        beatTimes[song.key]?.let { return it }
        if (beatJobs.add(song.key)) scope.launch(Dispatchers.IO) {
            val found = runCatching {
                openPcm(app, song, true).use { p ->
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

    private fun Song.facts() = Candidate(key, artist, album)

    /** What the listener likes: plays and skips, with loved songs counted extra. */
    private fun habits(): Map<String, Habit> {
        val h = runCatching { Store.of(app).habits() }.getOrDefault(emptyMap())
        return h + Prefs.loved.associateWith { k -> (h[k] ?: Habit(0, 0, 0)).let { it.copy(plays = it.plays + 6) } }
    }

    /** Continues a list of songs. Reads the history, so call it off the main thread. */
    fun follow(like: List<Song>, queue: List<Song>, songs: List<Song>, unlike: List<String>, count: Int): List<Song> {
        val h = habits(); val love = runCatching { Store.of(app).artistLove() }.getOrDefault(emptyMap())
        val taste = FlowTaste(Prefs.flowSurprise, Prefs.flowFavourites, Prefs.flowSpread, Prefs.flowRest)
        val byKey = songs.associateBy { it.key }
        val used = queue.takeLast(80).mapTo(HashSet()) { it.key }
        val row = queue.takeLast(4).map { it.facts() }.toMutableList()
        val out = ArrayList<Song>()
        while (out.size < count) {
            val pool = songs.filter { it.key !in used }.map { it.facts() }
            // The first song sets the direction. The last pick has a small say, so the music can move on.
            val lead = like.map { it.facts() } + listOfNotNull(out.lastOrNull()?.facts())
            val k = picker.order(pool, lead, unlike, row, h, love, taste, System.currentTimeMillis()).firstOrNull() ?: break
            out += byKey[k.key]!!; used += k.key; row += k
        }
        return out
    }

    /** A set of up to [count] songs in one mood. Each song follows well from the one before it. */
    fun playlist(mood: Mood, songs: List<Song>, count: Int = 40): List<Song> {
        val centre = when (mood) { Mood.Happy -> .75f to .75f; Mood.Energetic -> .25f to .8f; Mood.Calm -> .75f to .2f; Mood.Melancholy -> .25f to .2f }
        // The clearest examples of the mood come first. Songs at the border fill up small libraries.
        val fit = songs.filter { map.mood(it.key) == mood }.sortedBy { s -> map.places[s.key]!!.let { (x, y) -> kotlin.math.hypot(x - centre.first, y - centre.second) } }
        if (fit.isEmpty()) return emptyList()
        val pool = fit.take(maxOf(count * 2, fit.size * 2 / 3))
        val first = follow(pool.shuffled().take(3), emptyList(), pool, emptyList(), 1).firstOrNull() ?: pool.first()
        return listOf(first) + follow(listOf(first), listOf(first), pool, emptyList(), count - 1)
    }

    fun similar(song: Song, songs: List<Song>, count: Int = 30) = follow(listOf(song), listOf(song), songs, emptyList(), count)

    /** Why Bee Flow chose [to], in a few words. */
    fun reason(from: Song?, to: Song): String {
        if (from == null) return "Picked by Bee Flow"
        val shared = tags(from).intersect(tags(to).toSet()).firstOrNull()
        val alike = picker.alike(from.key, to.key) ?: 0f
        return when {
            from.artist == to.artist && !to.artist.startsWith("Unknown") -> "More from ${to.artist}"
            to.key in Prefs.loved -> "A song you love"
            shared != null && alike > .2f -> "Similar sound: ${shared.lowercase()}"
            alike > .3f -> "Similar sound"
            map.mood(to.key) != null && map.mood(to.key) == map.mood(from.key) -> "Also ${map.mood(to.key)!!.label.lowercase()}"
            else -> "Something different"
        }
    }

    /** Makes sure that BeeEar hears this song soon. */
    fun first(song: Song) { if (::app.isInitialized && loaded.isCompleted && !heard.containsKey(song.key)) hurry.addFirst(song) }
}
