package com.beeplayer.app

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.*
import com.beeplayer.app.engine.*
import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbException
import jcifs.smb.SmbFile
import jcifs.smb.SmbRandomAccessFile
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.util.Properties
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Sign-in for a server. An empty user means guest. */
data class Login(val host: String, val user: String = "", val password: String = "")

data class NetFolder(val id: String, val url: String, val user: String, val secret: String) {
    val host get() = url.removePrefix("smb://").substringBefore('/')
    val name get() = url.trimEnd('/').substringAfterLast('/')
}

data class Entry(val name: String, val url: String, val folder: Boolean)

/** Music folders on Windows, NAS and Linux servers (SMB 2 and 3). */
object Network {
    private val AUDIO = setOf("flac", "wav", "mp3", "m4a", "aac", "ogg", "opus", "alac", "ac3", "eac3", "ec3", "dsf", "dff")
    var folders by mutableStateOf(listOf<NetFolder>()); private set
    var songs by mutableStateOf(listOf<Song>()); private set
    /** What a running scan is doing, or the last problem. Empty when idle. */
    var status by mutableStateOf(""); private set
    var scanning by mutableStateOf(false); private set
    var found by mutableStateOf(mapOf<String, String>()); private set   // name to address

    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val contexts = java.util.concurrent.ConcurrentHashMap<String, CIFSContext>()
    private val prefs get() = app.getSharedPreferences("network", Context.MODE_PRIVATE)

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        runCatching {
            val a = JSONArray(prefs.getString("folders", "[]"))
            folders = (0 until a.length()).map { a.getJSONObject(it) }
                .map { NetFolder(it.getString("id"), it.getString("url"), it.getString("user"), it.getString("secret")) }
        }
        scope.launch {
            val all = folders.flatMap { readIndex(it) }
            withContext(Dispatchers.Main) { songs = all }
        }
    }

    // ---- Connection ----

    private fun context(login: Login): CIFSContext {
        val p = Properties().apply {
            setProperty("jcifs.smb.client.minVersion", "SMB202")
            setProperty("jcifs.smb.client.maxVersion", "SMB311")
            setProperty("jcifs.smb.client.connTimeout", "6000")
            setProperty("jcifs.smb.client.responseTimeout", "12000")
            setProperty("jcifs.smb.client.soTimeout", "20000")
            setProperty("jcifs.smb.client.dfs.disabled", "true")
            setProperty("jcifs.resolveOrder", "DNS")
        }
        val base = BaseContext(PropertyConfiguration(p))
        if (login.user.isEmpty()) return base.withGuestCrendentials()
        val domain = if ('\\' in login.user) login.user.substringBefore('\\') else ""
        return base.withCredentials(NtlmPasswordAuthenticator(domain, login.user.substringAfter('\\'), login.password))
    }

    private fun context(f: NetFolder) = contexts.getOrPut(f.id) { context(Login(f.host, f.user, Vault.open(f.secret))) }

    private fun <T> readable(block: () -> T): T = try { block() } catch (e: SmbException) {
        val m = e.message.orEmpty()
        throw IOException(when {
            e is jcifs.smb.SmbAuthException || "denied" in m.lowercase() || "logon" in m.lowercase() -> "The server refused this user name or password"
            generateSequence<Throwable>(e) { it.cause }.any { it is java.net.UnknownHostException } -> "No server found at this address"
            generateSequence<Throwable>(e) { it.cause }.any { it is java.net.ConnectException || it is java.net.SocketTimeoutException || it is java.net.NoRouteToHostException } ->
                "Could not reach the server. Check that the phone is on the same network"
            else -> m.ifEmpty { "The server did not answer" }
        }, e)
    } catch (e: jcifs.CIFSException) { throw IOException("Could not reach the server. Check that the phone is on the same network", e) }

    /** Lists the shares or folders at [url]. Call off the main thread. */
    fun list(login: Login, url: String = "smb://${login.host}/"): List<Entry> = readable {
        SmbFile(url, context(login)).use { dir ->
            dir.listFiles().mapNotNull { f ->
                val name = f.name.trimEnd('/')
                val folder = f.isDirectory
                if (name.startsWith(".") || name.endsWith("$") || !folder && name.substringAfterLast('.').lowercase() !in AUDIO) null
                else Entry(name, f.path, folder)
            }.sortedWith(compareBy({ !it.folder }, { it.name.lowercase() }))
        }
    }

    fun open(song: Song): ByteSource {
        val url = song.uri
        val folder = folders.firstOrNull { url.startsWith(it.url) } ?: throw IOException("This network folder was removed")
        return readable { SmbSource(SmbRandomAccessFile(SmbFile(url, context(folder)), "r")) }
    }

    /** Reads a small file next to a song, such as its lyrics or cover. */
    fun beside(song: Song, names: List<String>, limit: Long = 20_000_000): ByteArray? {
        val folder = folders.firstOrNull { song.uri.startsWith(it.url) } ?: return null
        return names.firstNotNullOfOrNull { name ->
            runCatching {
                SmbFile(song.uri.substringBeforeLast('/') + "/" + name, context(folder)).use { f ->
                    if (f.exists() && f.length() <= limit) f.inputStream.use { it.readBytes() } else null
                }
            }.getOrNull()
        }
    }

    private class SmbSource(private val file: SmbRandomAccessFile) : ByteSource {
        override val length = file.length()
        override fun read(position: Long, buffer: ByteArray, offset: Int, count: Int): Int = synchronized(file) {
            file.seek(position); file.read(buffer, offset, count)
        }
        override fun close() { runCatching { file.close() } }
    }

    // ---- Folders and scanning ----

    fun add(login: Login, url: String) {
        val clean = url.trimEnd('/') + "/"
        val old = folders.filter { it.url == clean }
        old.forEach { contexts.remove(it.id) }
        val f = NetFolder(UUID.randomUUID().toString(), clean, login.user, Vault.seal(login.password))
        folders = folders - old.toSet() + f
        saveFolders()
        scan(listOf(f))
    }

    fun remove(f: NetFolder) {
        folders = folders - f
        contexts.remove(f.id)
        index(f).delete()
        songs = songs.filter { !it.uri.startsWith(f.url) }
        saveFolders()
    }

    private fun saveFolders() {
        val a = JSONArray()
        folders.forEach { a.put(JSONObject().put("id", it.id).put("url", it.url).put("user", it.user).put("secret", it.secret)) }
        prefs.edit().putString("folders", a.toString()).apply()
    }

    private fun index(f: NetFolder) = File(app.filesDir, "net-${f.id}.json")
    private fun readIndex(f: NetFolder): List<Song> = runCatching {
        val a = JSONArray(index(f).readText())
        (0 until a.length()).map { Song.from(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    fun scan(which: List<NetFolder> = folders) {
        if (scanning || which.isEmpty()) return
        scanning = true
        scope.launch {
            var problem = ""
            for (f in which) {
                try {
                    val result = scanFolder(f)
                    index(f).writeText(JSONArray().also { a -> result.forEach { a.put(it.toJson()) } }.toString())
                    withContext(Dispatchers.Main) {
                        if (f in folders) songs = songs.filter { !it.uri.startsWith(f.url) } + result
                    }
                } catch (e: Exception) { problem = "${f.name}: ${e.message}" }
            }
            withContext(Dispatchers.Main) { scanning = false; status = problem; Player.libraryChanged() }
        }
    }

    private suspend fun scanFolder(f: NetFolder): List<Song> = coroutineScope {
        // Songs that did not change since the last scan keep their details.
        val known = readIndex(f).associateBy { it.key }
        val files = ArrayList<Triple<String, Long, Long>>()
        fun walk(url: String, depth: Int) {
            SmbFile(url, context(f)).use { dir ->
                for (c in dir.listFiles()) {
                    val name = c.name.trimEnd('/')
                    if (name.startsWith(".") || name == "@eaDir" || name.startsWith("#") || isChatName(name)) continue
                    if (c.isDirectory) { if (depth < 12) runCatching { walk(c.path, depth + 1) } }
                    else if (name.substringAfterLast('.', "").lowercase() in AUDIO) files += Triple(c.path, c.length(), c.lastModified() / 1000)
                }
            }
            status = "Found ${files.size} songs in ${f.name}"
        }
        readable { walk(f.url, 0) }
        val done = AtomicInteger()
        val gate = Semaphore(4)
        files.map { (url, size, time) ->
            async {
                gate.withPermit {
                    val old = known["n:$url"]?.takeIf { it.size == size && it.added == time }
                    val song = old ?: describe(f, url, size, time)
                    val n = done.incrementAndGet()
                    if (n % 10 == 0 || n == files.size) status = "Reading song $n of ${files.size}"
                    song
                }
            }
        }.awaitAll()
    }

    private fun describe(f: NetFolder, url: String, size: Long, time: Long): Song {
        val path = url.removePrefix(f.url)
        val file = path.substringAfterLast('/').substringBeforeLast('.')
        val parent = path.substringBeforeLast('/', f.name).substringAfterLast('/')
        // Without tags, use the usual layout: Artist/Album/01 Title, or "Artist - Title".
        val fallback = Song("n:$url", cleanTitle(file), "Unknown artist", parent, 0, 0, url, time, size, path)
        return runCatching {
            val bytes = readable { SmbSource(SmbRandomAccessFile(SmbFile(url, context(f)), "r")) }
            if (url.endsWith(".flac", true)) FlacDecoder(bytes).use { d ->
                val t = d.tags
                fallback.copy(title = t["TITLE"] ?: fallback.title, artist = t["ARTIST", "ALBUMARTIST"] ?: fallback.artist,
                    album = t["ALBUM"] ?: fallback.album, durationMs = d.format.durationMs,
                    track = t["TRACKNUMBER"]?.substringBefore('/')?.toIntOrNull() ?: 0)
            } else if (url.endsWith(".dsf", true) || url.endsWith(".dff", true)) DsdReader(bytes).use { d ->
                fallback.copy(durationMs = d.format.durationMs)
            } else bytes.use { b ->
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(MediaBytes(b))
                    fun tag(k: Int) = r.extractMetadata(k)?.ifBlank { null }
                    fallback.copy(title = tag(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: fallback.title,
                        artist = tag(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: fallback.artist,
                        album = tag(MediaMetadataRetriever.METADATA_KEY_ALBUM) ?: fallback.album,
                        durationMs = tag(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0,
                        track = tag(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)?.substringBefore('/')?.toIntOrNull() ?: 0)
                } finally { r.release() }
            }
        }.getOrDefault(fallback)
    }

    // ---- Finding servers that announce themselves (most NAS boxes, Macs and Linux) ----

    private var listener: NsdManager.DiscoveryListener? = null

    @Suppress("DEPRECATION")
    fun discover(on: Boolean) {
        val nsd = app.getSystemService(NsdManager::class.java) ?: return
        listener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        listener = null
        if (!on) return
        val l = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(s: NsdServiceInfo) {
                runCatching {
                    nsd.resolveService(s, object : NsdManager.ResolveListener {
                        override fun onServiceResolved(r: NsdServiceInfo) {
                            val address = r.host?.hostAddress ?: return
                            if (':' !in address) scope.launch(Dispatchers.Main) { found = found + (r.serviceName to address) }
                        }
                        override fun onResolveFailed(s: NsdServiceInfo, code: Int) {}
                    })
                }
            }
            override fun onServiceLost(s: NsdServiceInfo) {}
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, code: Int) {}
            override fun onStopDiscoveryFailed(t: String, code: Int) {}
        }
        listener = l
        runCatching { nsd.discoverServices("_smb._tcp", NsdManager.PROTOCOL_DNS_SD, l) }
    }
}

/** Encrypts server passwords with a key that cannot leave this phone. */
private object Vault {
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("bee-network", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("bee-network", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    fun seal(text: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    fun open(sealed: String): String = runCatching {
        val b = Base64.decode(sealed, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)) }
        String(c.doFinal(b, 12, b.size - 12))
    }.getOrDefault("")
}
