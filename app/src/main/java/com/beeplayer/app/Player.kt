package com.beeplayer.app

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import android.media.*
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import androidx.compose.runtime.*
import com.beeplayer.app.engine.LiveFrame
import com.beeplayer.app.engine.isChatApp
import com.beeplayer.app.engine.looksLikeClip
import com.beeplayer.app.engine.usuallyMusic
import org.json.JSONArray
import kotlin.concurrent.thread

/** A folder on the phone with sound files in it. */
data class PhoneFolder(val path: String, val count: Int, val on: Boolean)

enum class Repeat { Off, All, One }

/** What a connected DAC says it can do. */
data class DacInfo(val name: String, val rates: List<Int>, val maxBits: Int, val bitPerfect: Boolean)

/** Playback state and queue. All public functions are called on the main thread. */
object Player {
    var phoneSongs by mutableStateOf(listOf<Song>()); private set
    var phoneFolders by mutableStateOf(listOf<PhoneFolder>()); private set
    val songs by derivedStateOf { (phoneSongs + Network.songs).let { all -> val h = Prefs.hidden; if (h.isEmpty()) all else all.filter { it.key !in h } } }
    var loaded by mutableStateOf(false); private set
    var current by mutableStateOf<Song?>(null); private set
    var playing by mutableStateOf(false); private set
    var stream by mutableStateOf<StreamInfo?>(null); private set
    var error by mutableStateOf<String?>(null)
    var queue by mutableStateOf(listOf<Song>()); private set
    var repeat by mutableStateOf(Repeat.Off); private set
    /** Set when a DAC is connected and the app should ask how to use it. */
    var dac by mutableStateOf<DacInfo?>(null)
    var sleepAt by mutableLongStateOf(0L); private set       // elapsedRealtime, 0 when off
    var sleepAfterSong by mutableStateOf(false); private set
    var onChange: () -> Unit = {}
    /** Songs in the queue that Bee Flow chose. */
    var flowKeys by mutableStateOf(setOf<String>()); private set
    private var lead: Song? = null                  // the song the listener chose
    private val disliked = ArrayDeque<String>()     // picks that were skipped quickly
    private var avoid = setOf<String>()
    private var choosing = false
    private const val AHEAD = 5
    fun boostDb() = engine?.boostDb() ?: 0f

    private const val FADE = 20
    private val sleep = Runnable { sleepAt = 0; if (playing) engine?.fadeOut(FADE) }
    private var engine: AudioEngine? = null
    private var generation = 0
    private val main = Handler(Looper.getMainLooper())
    private lateinit var app: Context
    private var focus: AudioFocusRequest? = null
    private var pausedByFocus = false
    private var resumeAt = 0L                // where to start when there is no engine
    private var askAboutDac = false
    private var scanning = false
    private var scanAgain = false

    // Read by the audio thread, which must not wait for the main thread.
    @Volatile private var plan = listOf<Song>()
    @Volatile private var planRepeat = Repeat.Off
    @Volatile private var planStop = false

    // The song being timed for the listening history.
    private var timed: Song? = null
    private var timedLossless = false
    private var timedMs = 0L
    private var timedFrom = 0L

    val positionMs: Long get() = engine?.positionMs ?: resumeAt
    fun live(): LiveFrame? = engine?.live()
    fun bitrates(): IntArray = engine?.bitrates() ?: IntArray(0)

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        Prefs.init(app); Keeper.clean(app); Sound.init(app); Network.init(app); Moods.init(app)
        app.getSystemService(AudioManager::class.java).registerAudioDeviceCallback(object : AudioDeviceCallback() {
            private var first = true
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
                // The first call lists what was already connected. Ask only if the DAC opened the app.
                val usb = added.firstOrNull { it.isSink && it.isUsb }
                if (usb != null && (!first || askAboutDac)) { dac = describe(usb); askAboutDac = false }
                first = false
            }
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                if (removed.any { it.isSink && it.isUsb }) { dac = null; if (engine != null) { pause(); drop() } }
                else if (removed.any { it.isSink }) pause()
            }
        }, main)
    }

    fun opened(intent: Intent?) {
        if (intent?.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return
        val usb = app.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.isUsb }
        if (usb != null) dac = describe(usb) else askAboutDac = true
    }

    private fun describe(d: AudioDeviceInfo): DacInfo {
        val modes = if (Build.VERSION.SDK_INT >= 34)
            app.getSystemService(AudioManager::class.java).getSupportedMixerAttributes(d)
                .filter { it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT } else emptyList()
        val rates = (if (modes.isNotEmpty()) modes.map { it.format.sampleRate } else d.sampleRates.toList()).distinct().sorted()
        val bits = (if (modes.isNotEmpty()) modes.map { it.format.encoding } else d.encodings.toList()).maxOfOrNull { AudioEngine.intBits(it) } ?: 0
        return DacInfo(deviceName(d), rates, bits, modes.isNotEmpty())
    }

    /** The listener chose BeePlayer for the DAC: reopen the output so it takes the direct path. */
    fun useDac(pure: Boolean) {
        dac = null
        Sound.choosePure(pure)
        if (current != null) { val was = playing; restart(!was) }
    }

    // ---- Library ----

    fun scan() {
        if (scanning) { scanAgain = true; return }
        scanning = true
        thread(name = "bee-scan") {
            val result = runCatching { query() }
            main.post {
                scanning = false; loaded = true
                result.getOrNull()?.let { (list, folders) -> if (list != phoneSongs) phoneSongs = list; phoneFolders = folders }
                libraryChanged()
                if (scanAgain) { scanAgain = false; scan() }
            }
        }
    }

    fun hide(song: Song) { Prefs.hidden = Prefs.hidden + song.key; removeFromQueue(song) }

    /** The phone folder a song is in, or null for songs on a server. */
    fun folderOf(song: Song) = if (song.onNetwork) null else phoneFolders.firstOrNull { it.path == song.folder.substringBeforeLast('/', "") + "/" || it.path == song.folder.substringBeforeLast('/', "") }

    fun chooseFolder(folder: PhoneFolder, on: Boolean) {
        Prefs.chooseFolder(folder.path, on)
        phoneFolders = phoneFolders.map { if (it.path == folder.path) it.copy(on = on) else it }
        scan()
    }

    fun libraryChanged() {
        restore()
        Moods.measure(songs)
    }

    private fun query(): Pair<List<Song>, List<PhoneFolder>> {
        val out = ArrayList<Song>()
        val counts = sortedMapOf<String, Int>(String.CASE_INSENSITIVE_ORDER)
        val on = HashMap<String, Boolean>()
        val m = MediaStore.Audio.Media.MIME_TYPE
        app.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.TRACK,
                MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.RELATIVE_PATH, MediaStore.Audio.Media.IS_RECORDING,
                MediaStore.Audio.Media.OWNER_PACKAGE_NAME),
            "${MediaStore.Audio.Media.IS_MUSIC} != 0 OR $m IN (?,?,?,?)",
            arrayOf("audio/flac", "audio/x-wav", "audio/wav", "audio/x-flac"), MediaStore.Audio.Media.TITLE)?.use { c ->
            fun text(i: Int, other: String) = c.getString(i)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: other
            while (c.moveToNext()) {
                val folder = text(9, ""); val choice = Prefs.folderChoice(folder)
                counts[folder] = (counts[folder] ?: 0) + 1
                val shown = on.getOrPut(folder) { choice ?: usuallyMusic(folder) }
                if (!shown) continue
                // Someone who turned on a chat or recordings folder gets everything in it. Music folders are always cleaned.
                if (usuallyMusic(folder) && (Prefs.needArtist && text(2, "").isEmpty() || c.getInt(10) != 0 || isChatApp(c.getString(11).orEmpty()) || looksLikeClip(text(8, ""), c.getLong(3), text(2, "").isNotEmpty()))) continue
                val id = c.getLong(0)
                out += Song("m:$id", text(1, "Unknown"), text(2, "Unknown artist"), text(4, "Unknown album"), c.getInt(5) % 1000,
                    c.getLong(3), ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id).toString(),
                    c.getLong(6), c.getLong(7), text(9, "") + text(8, ""))
            }
        }
        return out to counts.map { (path, n) -> PhoneFolder(path, n, on[path] == true) }
    }

    // ---- Playback ----

    /** [mixed] marks a list with no order of its own, such as all songs. Bee Flow may then choose what follows. */
    fun play(song: Song, list: List<Song>, mixed: Boolean = false) {
        queue = if (mixed && Prefs.flow && Prefs.flowNow && repeat == Repeat.Off) listOf(song) else list
        flowKeys = emptySet(); disliked.clear(); lead = song
        share()
        if (!requestFocus()) return
        start(song, 0, false)
        startService()
    }

    private fun startService() { runCatching { app.startForegroundService(Intent(app, PlaybackService::class.java)) } }

    private fun share() { plan = queue; planRepeat = repeat; planStop = sleepAfterSong; keepReady() }

    /** Saves the next network songs on the phone, so that a network problem cannot stop the music. */
    private fun keepReady() {
        val i = queue.indexOf(current).takeIf { it >= 0 } ?: return
        if (current?.onNetwork != true && queue.drop(i + 1).take(Prefs.keepAhead).none { it.onNetwork }) return
        val next = if (repeat == Repeat.One) emptyList() else queue.drop(i + 1).take(Prefs.keepAhead)
        Keeper.ahead(app, listOf(queue[i]) + next)
    }

    /** Called on the audio thread. */
    private fun following(song: Song): Song? {
        if (planStop) return null
        if (planRepeat == Repeat.One) return song
        val list = plan
        val i = list.indexOf(song)
        return list.getOrNull(i + 1) ?: if (planRepeat == Repeat.All) list.firstOrNull() else null
    }

    private fun start(song: Song, fromMs: Long, paused: Boolean) {
        engine?.stop()
        val mine = ++generation
        time(song)
        current = song; playing = !paused; error = null; resumeAt = fromMs
        Moods.first(song); keepReady()
        if (stream != null && fromMs == 0L) stream = null
        fun post(block: () -> Unit) { main.post { if (mine == generation) block() } }
        engine = AudioEngine(app, song, fromMs, paused, Sound.pure, { Sound.settings }, Moods::beats, ::following,
            onSong = { s, info -> post {
                time(s); timedLossless = info.format.lossless
                if (current != s) { current = s; Moods.first(s); keepReady() }
                stream = info; extend(); save(); onChange()
            } },
            onFaded = { post { playing = false; clock(false); onChange() } },
            onEnd = { problem -> post {
                engine = null; resumeAt = 0; playing = false; time(null)
                error = problem
                // The server went away: carry on with a song that is already on the phone.
                val at = queue.indexOf(current)
                val safe = if (problem != null && current?.onNetwork == true && at >= 0)
                    queue.drop(at + 1).firstOrNull { !it.onNetwork || Keeper.saved(app, it) } else null
                if (safe != null) {
                    start(safe, 0, false)
                    error = "The server is not answering. Playing songs that are saved on this phone."
                    return@post
                }
                if (sleepAfterSong) { sleepAfterSong = false; share() }
                onChange()
            } })
        clock(!paused)
        extend()
        onChange()
    }

    /** Opens the output again at the same place, after a change of mode or device. */
    private fun restart(paused: Boolean) { current?.let { start(it, positionMs, paused) } }

    private fun drop() { resumeAt = positionMs; engine?.stop(); engine = null; generation++; stream = null }

    fun pause() {
        pausedByFocus = false
        engine?.paused = true; playing = false; clock(false); save(); onChange()
    }

    fun resume() {
        val song = current ?: return
        if (!requestFocus()) return
        val e = engine
        if (e == null) start(song, resumeAt, false) else { e.paused = false; playing = true; clock(true); onChange() }
        startService()
    }

    fun toggle() = if (playing) pause() else resume()
    fun seek(ms: Long) { engine?.seek(ms) ?: run { resumeAt = ms }; onChange() }

    fun skip(step: Int) {
        val song = current ?: return
        // Like other players, "previous" first goes back to the start of the song.
        if (step < 0 && positionMs > 4000) { seek(0); return }
        val i = queue.indexOf(song) + step
        val next = queue.getOrNull(i) ?: (if (repeat == Repeat.All && queue.isNotEmpty()) queue[Math.floorMod(i, queue.size)] else if (step > 0) queue.firstOrNull() else null) ?: return
        val passed = step > 0 && song.key in flowKeys && positionMs < minOf(45_000, song.durationMs / 3)
        start(next, 0, !playing)
        // A quick skip says "not this". Bee Flow chooses the coming songs again.
        if (passed) { disliked.addLast(song.key); if (disliked.size > 6) disliked.removeFirst(); pickAgain() }
    }

    /** Lets Bee Flow choose different songs for what comes next. */
    fun pickAgain() {
        val i = queue.indexOf(current); if (i < 0) return
        avoid = queue.drop(i + 1).filter { it.key in flowKeys }.map { it.key }.toSet()
        queue = queue.filterIndexed { k, s -> k <= i || s.key !in flowKeys }
        share(); extend()
    }

    fun changeMode(pure: Boolean) {
        if (pure == Sound.pure) return
        Sound.choosePure(pure)
        // Pause on a mode change: the volume may differ.
        if (engine != null) restart(true)
    }

    fun nextRepeat() { repeat = Repeat.entries[(repeat.ordinal + 1) % 3]; share(); extend() }

    /** Shuffles what comes after the current song. */
    fun shuffle() {
        val i = queue.indexOf(current)
        if (i >= 0) { queue = queue.take(i + 1) + queue.drop(i + 1).shuffled(); share() }
    }

    fun playNext(song: Song) {
        val rest = queue - song
        val i = rest.indexOf(current)
        if (current == null || song == current) { if (current == null) play(song, listOf(song)); return }
        queue = rest.take(i + 1) + song + rest.drop(i + 1); share()
    }

    fun removeFromQueue(song: Song) { if (song != current) { queue = queue - song; share() } }

    /** Bee Flow: when the queue is about to end, adds songs that go with it. */
    fun extend() {
        val song = current ?: return
        val i = queue.indexOf(song)
        if (!Prefs.flow || repeat != Repeat.Off || i < 0 || choosing) return
        val missing = AHEAD - (queue.size - 1 - i)
        if (missing <= 0) return
        choosing = true
        val before = queue; val have = before.takeLast(80).mapTo(HashSet()) { it.key }
        val list = songs.filter { it.key !in avoid }.takeIf { l -> l.count { it.key !in have } >= missing } ?: songs
        val like = listOfNotNull(song, lead?.takeIf { it != song }, before.getOrNull(i - 1)?.takeIf { it.key !in disliked && it != lead })
        val bad = disliked.toList()
        thread(name = "bee-flow") {
            val picks = runCatching { Moods.follow(like, before, list, bad, missing) }.getOrDefault(emptyList())
            main.post {
                choosing = false; avoid = emptySet()
                // The listener may have changed the queue in the meantime.
                if (queue === before) { if (picks.isNotEmpty()) { flowKeys = flowKeys + picks.map { it.key }; queue = queue + picks; share() } }
                else extend()
            }
        }
    }

    // ---- Sleep timer ----

    fun sleepIn(minutes: Int) {
        main.removeCallbacks(sleep)
        sleepAfterSong = false; share()
        sleepAt = if (minutes > 0) SystemClock.elapsedRealtime() + minutes * 60_000L else 0
        // The fade ends when the time is up.
        if (minutes > 0) main.postDelayed(sleep, minutes * 60_000L - FADE * 1000)
    }

    fun sleepAfterThisSong() { sleepIn(0); sleepAfterSong = true; share() }

    // ---- Listening history ----

    private fun clock(running: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (timedFrom > 0) timedMs += now - timedFrom
        timedFrom = if (running) now else 0
    }

    private fun time(next: Song?) {
        if (next == timed && next != null && engine != null) return
        val running = timedFrom > 0
        clock(false)
        val song = timed
        if (song != null && timedMs > 5000) {
            val skipped = song.durationMs > 0 && timedMs < minOf(song.durationMs / 3, 60_000)
            val p = Play(song.key, song.title, song.artist, song.album, System.currentTimeMillis() - timedMs, timedMs, skipped, timedLossless)
            thread(name = "bee-history") { runCatching { Store.of(app).add(p) } }
        }
        timed = next; timedMs = 0; timedLossless = false
        if (running && next != null) clock(true)
    }

    // ---- Coming back to where you were ----

    private var restored = false
    private fun save() {
        val i = queue.indexOf(current)
        val near = queue.subList(maxOf(0, i - 50), minOf(queue.size, i + 250).coerceAtLeast(0))
        app.getSharedPreferences("last", Context.MODE_PRIVATE).edit()
            .putString("queue", JSONArray(near.map { it.key }).toString())
            .putString("song", current?.key).putLong("at", positionMs).apply()
    }

    private fun restore() {
        if (restored || current != null) return
        val p = app.getSharedPreferences("last", Context.MODE_PRIVATE)
        val byKey = songs.associateBy { it.key }
        val song = byKey[p.getString("song", null)] ?: return
        restored = true
        runCatching {
            val keys = JSONArray(p.getString("queue", "[]"))
            queue = (0 until keys.length()).mapNotNull { byKey[keys.getString(it)] }
        }
        current = song; resumeAt = p.getLong("at", 0); share()
    }

    private fun requestFocus(): Boolean {
        val audio = app.getSystemService(AudioManager::class.java)
        val request = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioEngine.attributes)
            .setOnAudioFocusChangeListener({ change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_GAIN -> if (pausedByFocus) resume()
                    // A call or a spoken direction: carry on afterwards.
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (playing) { pause(); pausedByFocus = true }
                    AudioManager.AUDIOFOCUS_LOSS -> pause()
                }
            }, main)
            .build().also { focus = it }
        return audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }
}
