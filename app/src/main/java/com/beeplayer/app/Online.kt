package com.beeplayer.app

import android.content.Context
import android.net.Uri
import com.beeplayer.app.engine.*
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

object Prefs {
    lateinit var ui: android.content.SharedPreferences
    var onlineLyrics by flag("onlineLyrics", true)
    var englishLetters by flag("englishLetters", true)
    var englishMeaning by flag("englishMeaning", true)
    var englishForMalayalam by flag("englishForMalayalam", false)
    var onlineCovers by flag("onlineCovers", true)
    var movingCovers by flag("movingCovers", true)
    var flow by flag("flow", true)
    var needArtist by flag("needArtist", false)
    var floatingBar by flag("floatingBar", false)

    fun init(context: Context) { if (!::ui.isInitialized) ui = context.applicationContext.getSharedPreferences("ui", Context.MODE_PRIVATE) }

    /** Songs the user hid one by one. */
    private val hiddenState by lazy { androidx.compose.runtime.mutableStateOf(ui.getStringSet("hidden", null)?.toSet() ?: emptySet()) }
    var hidden: Set<String>
        get() = hiddenState.value
        set(v) { hiddenState.value = v; ui.edit().putStringSet("hidden", v).apply() }

    /** The user's own choice for a phone folder, or null to let the app decide. */
    fun folderChoice(folder: String): Boolean? = if (ui.contains("folder:$folder")) ui.getBoolean("folder:$folder", true) else null
    fun chooseFolder(folder: String, on: Boolean) = ui.edit().putBoolean("folder:$folder", on).apply()

    /** Songs marked with a heart. */
    private val lovedState by lazy { androidx.compose.runtime.mutableStateOf(ui.getStringSet("loved", null)?.toSet() ?: emptySet()) }
    val loved: Set<String> get() = lovedState.value
    fun love(key: String, on: Boolean) {
        lovedState.value = if (on) loved + key else loved - key
        ui.edit().putStringSet("loved", loved).apply()
    }

    /** Bee Flow picks right after a song from a mixed list, not only when the list ends. */
    var flowNow by flag("flowNow", true)
    var flowSurprise by number("flowSurprise", .25f)
    var flowFavourites by number("flowFavourites", .5f)
    var flowSpread by flag("flowSpread", true)
    var flowRest by whole("flowRest", 3)
    var keepAhead by whole("keepAhead", 3)
    var keepMb by whole("keepMb", 2000)
    var accent by whole("accent", 0)
    var vinyl by flag("vinyl", false)
    var haptics by flag("haptics", true)

    private fun number(name: String, default: Float) = object : kotlin.properties.ReadWriteProperty<Any?, Float> {
        val state by lazy { androidx.compose.runtime.mutableStateOf(ui.getFloat(name, default)) }
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = state.value
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Float) { state.value = value; ui.edit().putFloat(name, value).apply() }
    }

    private fun whole(name: String, default: Int) = object : kotlin.properties.ReadWriteProperty<Any?, Int> {
        val state by lazy { androidx.compose.runtime.mutableStateOf(ui.getInt(name, default)) }
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = state.value
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Int) { state.value = value; ui.edit().putInt(name, value).apply() }
    }

    private fun flag(name: String, default: Boolean) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        val state by lazy { androidx.compose.runtime.mutableStateOf(ui.getBoolean(name, default)) }
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = state.value
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) {
            state.value = value; ui.edit().putBoolean(name, value).apply()
        }
    }
}

fun hash(text: String): String =
    MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

/** Returns the body, or null for "not found". Throws when the network or server fails. */
private fun get(url: String): ByteArray? {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 10_000; c.readTimeout = 20_000
    c.setRequestProperty("User-Agent", "BeePlayer/${BuildConfig.VERSION_NAME}")
    try {
        if (c.responseCode == 404) return null
        if (c.responseCode != 200) throw java.io.IOException("The service answered ${c.responseCode}")
        return c.inputStream.use { it.readBytes() }
    } finally { c.disconnect() }
}

data class Lyrics(val lines: List<Line>, val synced: Boolean, val from: String, val script: Script?)

object LyricsFinder {
    private fun prefs(c: Context) = c.getSharedPreferences("lyrics", Context.MODE_PRIVATE)
    fun chosen(c: Context, song: Song): String? = prefs(c).getString(song.key, null)
    fun choose(c: Context, song: Song, uri: Uri?) = prefs(c).edit().putString(song.key, uri?.toString()).apply()
    fun offset(c: Context, song: Song) = prefs(c).getLong("offset:${song.key}", 0)
    fun setOffset(c: Context, song: Song, ms: Long) = prefs(c).edit().putLong("offset:${song.key}", ms).apply()

    private fun of(text: String?, from: String): Lyrics? {
        if (text.isNullOrBlank()) return null
        val script = scriptOf(text)
        val synced = parseLrc(text)
        if (synced.size > 1) return Lyrics(synced, true, from, script)
        val plain = text.lines().map { Line(0, it.trim()) }.dropWhile { it.text.isEmpty() }
        return if (plain.isEmpty()) null else Lyrics(plain, false, from, script)
    }

    /** The listener's own file first, then lyrics in the song or beside it, then the saved or online copy. */
    suspend fun find(c: Context, song: Song): Lyrics? = withContext(Dispatchers.IO) {
        chosen(c, song)?.let { uri ->
            of(runCatching { c.contentResolver.openInputStream(Uri.parse(uri))!!.bufferedReader().use { it.readText() } }.getOrNull(), "Your file")
        }?.let { return@withContext it }
        val inside = if (song.extension != "FLAC") null else of(runCatching {
            FlacDecoder(openBytes(c, song)).use { it.tags["SYNCEDLYRICS", "LYRICS", "UNSYNCEDLYRICS"] }
        }.getOrNull(), "In the song")
        if (inside?.synced == true) return@withContext inside
        if (song.onNetwork) {
            val name = song.uri.substringAfterLast('/').substringBeforeLast('.')
            of(Network.beside(song, listOf("$name.lrc"), 1_000_000)?.decodeToString(), "Beside the song")?.let { return@withContext it }
        }
        online(c, song) ?: inside
    }

    private fun online(c: Context, song: Song): Lyrics? {
        val saved = File(File(c.filesDir, "lyrics").apply { mkdirs() }, hash("${song.artist}|${song.title}|${song.durationMs / 1000}"))
        if (saved.exists() && (saved.length() > 0 || System.currentTimeMillis() - saved.lastModified() < 7 * 86_400_000L))
            return of(saved.readText(), "LRCLIB")
        if (!Prefs.onlineLyrics || song.artist.startsWith("Unknown")) return null
        val title = cleanTitle(song.title)
        val artist = song.artist.split(Regex("[,;/&]| feat\\.? | ft\\.? ", RegexOption.IGNORE_CASE)).first().trim()
        val seconds = song.durationMs / 1000
        fun JSONObject.words() = optString("syncedLyrics").takeIf { !isNull("syncedLyrics") && it.isNotBlank() }
            ?: optString("plainLyrics").takeIf { !isNull("plainLyrics") && it.isNotBlank() }
        var text = get("https://lrclib.net/api/get?track_name=${enc(title)}&artist_name=${enc(song.artist)}&album_name=${enc(song.album)}&duration=$seconds")
            ?.let { JSONObject(it.decodeToString()).words() }
        if (text == null || !text.contains('[')) {
            val hits = get("https://lrclib.net/api/search?track_name=${enc(title)}&artist_name=${enc(artist)}")
                ?.let { JSONArray(it.decodeToString()) } ?: JSONArray()
            // Only a recording of the same length has lyrics that stay in time.
            val best = (0 until hits.length()).map { hits.getJSONObject(it) }
                .filter { abs(it.optDouble("duration", -99.0) - seconds) <= 4 && it.words() != null }
                .sortedWith(compareBy({ it.isNull("syncedLyrics") }, { abs(it.optDouble("duration") - seconds) })).firstOrNull()
            text = best?.words() ?: text
        }
        saved.writeText(text ?: "")
        return of(text, "LRCLIB")
    }
}

/** English beside lyrics in other Indian languages. Both steps run on the phone. */
object English {
    private val latin by lazy { android.icu.text.Transliterator.getInstance("Any-Latin") }

    fun letters(text: String): String? {
        val script = scriptOf(text) ?: return null
        return easyLatin(synchronized(latin) { latin.transliterate(text) }, script)
    }

    fun canTranslate(script: Script?) = script?.language != null && TranslateLanguage.fromLanguageTag(script.language) != null

    /** Translates each line. The first use of a language downloads its dictionary, about 30 MB. */
    suspend fun meaning(lines: List<String>, script: Script, onLine: (Int, String) -> Unit) {
        val translator = Translation.getClient(TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.fromLanguageTag(script.language!!)!!)
            .setTargetLanguage(TranslateLanguage.ENGLISH).build())
        try {
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).wait()
            val done = HashMap<String, String>()
            lines.forEachIndexed { i, t ->
                if (scriptOf(t) != null) onLine(i, done[t] ?: translator.translate(t).wait().also { done[t] = it })
            }
        } finally { translator.close() }
    }

    private suspend fun <T> com.google.android.gms.tasks.Task<T>.wait(): T = suspendCancellableCoroutine { k ->
        addOnSuccessListener { k.resume(it) }.addOnFailureListener { k.resumeWithException(it) }
            .addOnCanceledListener { k.cancel() }
    }
}

/** Finds missing album covers in MusicBrainz and the Cover Art Archive. */
object CoverFinder {
    private val turn = Mutex()

    suspend fun find(c: Context, song: Song): File? {
        if (song.album.startsWith("Unknown") || song.artist.startsWith("Unknown")) return null
        val file = File(File(c.filesDir, "covers").apply { mkdirs() }, "web-" + hash("${song.artist}|${song.album}"))
        if (file.exists()) return file.takeIf { it.length() > 0 }
        if (!Prefs.onlineCovers) return null
        return turn.withLock {
            withContext(Dispatchers.IO) {
                if (file.exists()) return@withContext file.takeIf { it.length() > 0 }
                runCatching {
                    delay(1100)     // MusicBrainz allows one request a second
                    fun quote(s: String) = "\"" + s.replace("\\", "").replace("\"", "") + "\""
                    val q = "release:${quote(cleanTitle(song.album))} AND artist:${quote(song.artist)}"
                    val found = get("https://musicbrainz.org/ws/2/release/?fmt=json&limit=4&query=${enc(q)}")
                        ?.let { JSONObject(it.decodeToString()).getJSONArray("releases") } ?: JSONArray()
                    val art = (0 until found.length()).map { found.getJSONObject(it) }.filter { it.optInt("score") >= 85 }
                        .firstNotNullOfOrNull { get("https://coverartarchive.org/release/${it.getString("id")}/front-500") }
                    val part = File(file.path + ".part")
                    part.writeBytes(art ?: ByteArray(0))
                    part.renameTo(file)
                }
                file.takeIf { it.length() > 0 }
            }
        }
    }
}

data class Update(val version: String, val notes: String, val apk: String, val size: Long)

/** Looks for a newer release on GitHub each time the app opens. */
object Updater {
    /**
     * GitHub's data service allows few requests per internet address, and mobile networks share one address
     * between many people. When it refuses, the ordinary web page still says which release is the newest.
     */
    suspend fun check(): Update? = withContext(Dispatchers.IO) { runCatching { ask() }.getOrElse { askWebPage() } }

    private fun askWebPage(): Update? {
        val c = URL("https://github.com/${BuildConfig.REPO}/releases/latest").openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 20_000
        try {
            c.inputStream.close()       // follows the redirect to .../releases/tag/v1.2.3
            val page = c.url.toString()
            if ("/releases/tag/v" !in page) return null
            val version = page.substringAfterLast("/v")
            if (!version.all { it.isDigit() || it == '.' } || !isNewer(version, BuildConfig.VERSION_NAME)) return null
            return Update(version, "", page.replace("/releases/tag/", "/releases/download/") + "/BeePlayer-$version.apk", 0)
        } finally { c.disconnect() }
    }

    private fun ask(): Update? {
        val r = get("https://api.github.com/repos/${BuildConfig.REPO}/releases/latest") ?: return null
        val j = JSONObject(r.decodeToString())
        val version = j.getString("tag_name").removePrefix("v")
        if (!isNewer(version, BuildConfig.VERSION_NAME)) return null
        val assets = j.getJSONArray("assets")
        return (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.getString("name").endsWith(".apk") }
            ?.let { Update(version, com.beeplayer.app.engine.plainNotes(j.optString("body")), it.getString("browser_download_url"), it.getLong("size")) }
    }

    suspend fun download(c: Context, u: Update, progress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(c.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
        val file = File(dir, "BeePlayer-${u.version.filter { it.isDigit() || it == '.' }}.apk")
        val http = URL(u.apk).openConnection() as HttpURLConnection
        http.connectTimeout = 10_000; http.readTimeout = 20_000
        try {
            val size = if (u.size > 0) u.size else http.contentLengthLong
            http.inputStream.use { input ->
                file.outputStream().use { out ->
                    val b = ByteArray(1 shl 16); var done = 0L
                    while (true) {
                        ensureActive()
                        val n = input.read(b); if (n < 0) break
                        out.write(b, 0, n); done += n
                        if (size > 0) progress(done / size.toFloat())
                    }
                    if (size > 0 && done != size) throw java.io.IOException("The download was cut off")
                }
            }
        } finally { http.disconnect() }
        file
    }
}

fun isNewer(there: String, here: String): Boolean {
    fun parts(s: String) = s.split('.', '-').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
    val a = parts(there); val b = parts(here)
    for (i in 0 until maxOf(a.size, b.size)) {
        val d = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
        if (d != 0) return d > 0
    }
    return false
}
