package com.beeplayer.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.beeplayer.app.*
import com.beeplayer.app.engine.Mood
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Room for the floating bars at the bottom. */
val BottomRoom = PaddingValues(bottom = 190.dp)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongRow(song: Song, list: List<Song>, trailing: String = "", mixed: Boolean = false, about: String? = null) {
    var menu by remember { mutableStateOf(false) }
    var mood by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val here = song.key == Player.current?.key
    Box {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp).clip(RoundedCornerShape(18.dp))
            .background(if (here) MaterialTheme.colorScheme.primary.copy(.14f) else Color.Transparent)
            .combinedClickable(onLongClick = { menu = true }) { Player.play(song, list, mixed) }
            .padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(song, Modifier.size(50.dp))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (here) MaterialTheme.colorScheme.primary else LocalContentColor.current)
                Quiet(about ?: song.artist, maxLines = 1)
            }
            if (song.key in Prefs.loved) Icon(Icons.Rounded.Favorite, "Loved", Modifier.padding(end = 6.dp).size(14.dp), MaterialTheme.colorScheme.primary)
            if (song.onNetwork) {
                val saved = remember(song, Keeper.version) { Keeper.saved(context, song) }
                Icon(if (saved) Icons.Rounded.DownloadDone else Icons.Rounded.Dns, if (saved) "Saved on this phone" else "On the network", Modifier.size(15.dp), MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Quiet(trailing.ifEmpty { song.extension }, Modifier.padding(start = 8.dp), MaterialTheme.typography.labelSmall)
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text("Play next") }, { Player.playNext(song); menu = false })
            DropdownMenuItem({ Text("Play similar songs") }, {
                menu = false
                scope.launch { val like = withContext(Dispatchers.Default) { Moods.similar(song, Player.songs) }; Player.play(song, listOf(song) + like) }
            })
            val loved = song.key in Prefs.loved
            DropdownMenuItem({ Text(if (loved) "Remove heart" else "Love this song") }, { Prefs.love(song.key, !loved); menu = false })
            DropdownMenuItem({ Text("Mood: ${Moods.map.mood(song.key)?.label ?: "not known yet"}") }, { menu = false; mood = true })
            DropdownMenuItem({ Text("Hide this song") }, { menu = false; Player.hide(song) })
            Player.folderOf(song)?.let { f ->
                DropdownMenuItem({ Text("Hide this folder"); }, { menu = false; Player.chooseFolder(f, false) },
                    trailingIcon = { Quiet(f.path.trimEnd('/').substringAfterLast('/').ifEmpty { "Main storage" }, maxLines = 1) })
            }
        }
        if (mood) MoodDialog(song) { mood = false }
    }
}

/** Lets the listener correct a mood. */
@Composable
fun MoodDialog(song: Song, close: () -> Unit) = AlertDialog(close, title = { Text("What mood is this song?") }, text = {
    Column {
        Quiet("${song.title}. Your choice wins over the app's guess.", Modifier.padding(bottom = 8.dp))
        Mood.entries.forEach { m ->
            Row(Modifier.fillMaxWidth().clip(CircleShape).clickable { Moods.correct(song, m); close() }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(moodIcon(m), null, Modifier.size(24.dp), MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f).padding(start = 14.dp)) { Text(m.label); Quiet(m.hint) }
                if (Moods.map.mood(song.key) == m) Icon(Icons.Rounded.Check, "Now")
            }
        }
    }
}, confirmButton = { TextButton(close) { Text("Close") } },
    dismissButton = if (Moods.corrected(song) == null) null else ({ TextButton({ Moods.correct(song, null); close() }) { Text("Let the app decide") } }))

fun moodIcon(m: Mood) = when (m) { Mood.Happy -> Icons.Rounded.WbSunny; Mood.Energetic -> Icons.Rounded.Bolt; Mood.Calm -> Icons.Rounded.Spa; Mood.Melancholy -> Icons.Rounded.WaterDrop }

@Composable
fun Home(openStats: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    val songs = Player.songs
    val plays by produceState(emptyList<Play>(), Player.current?.key) { value = withContext(Dispatchers.IO) { Store.of(context).plays() } }
    val recent = remember(songs) { songs.sortedByDescending { it.added }.take(30) }
    val hits = remember(songs, query) {
        if (query.isBlank()) emptyList() else songs.filter { s -> listOf(s.title, s.artist, s.album).any { it.contains(query.trim(), true) } }
    }
    val suggested = remember(plays, Moods.measured) { Moods.suggestion(plays) }
    fun playMood(m: Mood) = scope.launch {
        val list = withContext(Dispatchers.Default) { Moods.playlist(m, songs) }
        if (list.isNotEmpty()) Player.play(list.first(), list)
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = BottomRoom) {
        item { ScreenTitle("BeePlayer") }
        item { SearchField(query) { query = it } }
        if (query.isNotBlank()) {
            item { Section(if (hits.size == 1) "1 result" else "${hits.size} results") }
            items(hits, key = { it.key }) { SongRow(it, hits, mixed = true) }
        } else {
            item {
                Section("Play a mood")
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(listOf(suggested) + (Mood.entries - suggested), key = { it.name }) { m ->
                        val count = remember(songs, Moods.map, m) { songs.count { Moods.map.mood(it.key) == m } }
                        MoodCard(m, count, m == suggested) { playMood(m) }
                    }
                }
                if (Moods.measured < songs.size) Quiet("Listening to your library to learn its moods: ${Moods.measured} of ${songs.size} songs",
                    Modifier.padding(horizontal = 20.dp, vertical = 10.dp))
            }
            val again = plays.filter { !it.skipped }.groupBy { it.key }.entries.sortedByDescending { it.value.size }.take(12)
                .mapNotNull { e -> songs.firstOrNull { it.key == e.key } }
            if (again.size >= 3) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Section("Your favourites", Modifier.weight(1f))
                    TextButton(openStats) { Text("Stats") }; Spacer(Modifier.width(10.dp))
                }
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(again, key = { it.key }) { s ->
                        Column(Modifier.width(132.dp).clickable { Player.play(s, again) }) {
                            Cover(s, Modifier.size(132.dp), 20.dp)
                            Text(s.title, Modifier.padding(top = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            Quiet(s.artist, maxLines = 1)
                        }
                    }
                }
            }
            item { Section("Recently added") }
            if (songs.isEmpty() && Player.loaded) item {
                GlassCard(Modifier.padding(horizontal = 16.dp)) {
                    Text("No music yet", style = MaterialTheme.typography.titleMedium)
                    Quiet("Copy songs to this phone, or add a folder from your server in the Network tab.", Modifier.padding(top = 4.dp))
                }
            }
            items(recent, key = { it.key }) { SongRow(it, recent, mixed = true) }
        }
    }
}

@Composable
private fun SearchField(query: String, change: (String) -> Unit) =
    OutlinedTextField(query, change, Modifier.fillMaxWidth().padding(horizontal = 16.dp).glass(CircleShape),
        placeholder = { Text("Search your music") }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
        trailingIcon = { if (query.isNotEmpty()) IconButton({ change("") }) { Icon(Icons.Rounded.Close, "Clear") } },
        shape = CircleShape, singleLine = true,
        colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = Color.Transparent, focusedBorderColor = MaterialTheme.colorScheme.primary.copy(.6f)))

@Composable
private fun MoodCard(m: Mood, count: Int, now: Boolean, click: () -> Unit) {
    Column(Modifier.width(158.dp).bouncy { if (count > 0) click() }.glass().padding(16.dp)) {
        Icon(moodIcon(m), null, Modifier.size(28.dp), MaterialTheme.colorScheme.primary)
        Text(m.label, Modifier.padding(top = 18.dp), style = MaterialTheme.typography.titleMedium)
        Quiet(if (now) "Suggested for now" else m.hint, maxLines = 1)
        Quiet(songCount(count))
    }
}

class LibraryState {
    var section by mutableIntStateOf(0)
    var group by mutableStateOf<String?>(null)
    var sort by mutableStateOf(runCatching { SortBy.valueOf(Prefs.ui.getString("sort", "Title")!!) }.getOrDefault(SortBy.Title))
    var descending by mutableStateOf(Prefs.ui.getBoolean("descending", false))
    fun sortBy(s: SortBy) {
        // Choosing the same order again turns it around. Dates and quality start with the highest.
        descending = if (s == sort) !descending else s in setOf(SortBy.Added, SortBy.Quality)
        sort = s
        Prefs.ui.edit().putString("sort", s.name).putBoolean("descending", descending).apply()
    }
}

@Composable
fun Library(state: LibraryState) {
    val songs = Player.songs
    val names = listOf("Songs", "Albums", "Artists", "Folders")
    val key: (Song) -> String = { when (state.section) { 1 -> it.album; 2 -> it.artist
        else -> it.folder.substringBeforeLast('/', "").ifEmpty { if (it.onNetwork) it.uri.trimEnd('/').substringBeforeLast('/').substringAfterLast('/') else "Music" } } }
    val group = state.group
    Column {
        ScreenTitle("Library") { if (state.section == 0) SortMenu(state) }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            names.forEachIndexed { i, n -> Pill(n, state.section == i) { state.section = i; state.group = null } }
        }
        Spacer(Modifier.height(10.dp))
        when {
            state.section == 0 -> {
                val list = remember(songs, state.sort, state.descending) { songs.sortedFor(state.sort, state.descending) }
                PlayAll(list)
                LazyColumn(Modifier.fillMaxSize(), contentPadding = BottomRoom) {
                    items(list, key = { it.key }) { s ->
                        SongRow(s, list, when (state.sort) {
                            SortBy.Length -> clock(s.durationMs)
                            SortBy.Quality -> "${s.extension} ${s.kbps} kbps"
                            else -> ""
                        }, mixed = true)
                    }
                }
            }
            group != null -> {
                BackHandler { state.group = null }
                val list = remember(songs, group, state.section) {
                    songs.filter { key(it) == group }.sortedWith(if (state.section == 2) compareBy({ it.album }, { it.track }, { it.title }) else compareBy({ it.track }, { it.title }))
                }
                Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ state.group = null }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                    Text(group.substringAfterLast('/'), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                PlayAll(list)
                LazyColumn(Modifier.fillMaxSize(), contentPadding = BottomRoom) { items(list, key = { it.key }) { SongRow(it, list, clock(it.durationMs)) } }
            }
            else -> {
                val groups = remember(songs, state.section) { songs.groupBy(key).toList().sortedBy { it.first.lowercase() } }
                LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(10.dp, 0.dp, 10.dp, 190.dp)) {
                    items(groups, key = { it.first }) { (name, list) ->
                        Column(Modifier.clip(RoundedCornerShape(24.dp)).clickable { state.group = name }.padding(8.dp)) {
                            Cover(list.first(), Modifier.fillMaxWidth().aspectRatio(1f).then(if (state.section == 2) Modifier.clip(CircleShape) else Modifier), 22.dp)
                            Text(name.substringAfterLast('/'), Modifier.padding(top = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Quiet(if (state.section == 1) list.first().artist else songCount(list.size), maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayAll(list: List<Song>) {
    if (list.isEmpty()) return
    Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Pill("Play", true, Icons.Rounded.PlayArrow) { Player.play(list.first(), list) }
        Pill("Shuffle", false, Icons.Rounded.Shuffle) { val s = list.shuffled(); Player.play(s.first(), s) }
        Quiet(songCount(list.size), Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun SortMenu(state: LibraryState) {
    var open by remember { mutableStateOf(false) }
    Box {
        Pill(state.sort.label, icon = if (state.descending) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward) { open = true }
        DropdownMenu(open, { open = false }) {
            SortBy.entries.forEach { s ->
                DropdownMenuItem({ Text(s.label) }, { state.sortBy(s); open = false },
                    trailingIcon = { if (s == state.sort) Icon(if (state.descending) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward, null) })
            }
        }
    }
}

@Composable
fun NetworkScreen() {
    var adding by remember { mutableStateOf(false) }
    if (adding) { AddServer { adding = false }; return }
    val list = Network.songs
    LazyColumn(Modifier.fillMaxSize(), contentPadding = BottomRoom) {
        item { ScreenTitle("Network") }
        item {
            Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp)) {
                Network.folders.forEach { f ->
                    Row(Modifier.fillMaxWidth().glass().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.FolderShared, null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                            Text(f.name, style = MaterialTheme.typography.titleMedium)
                            Quiet("${f.host}  ·  ${songCount(list.count { it.uri.startsWith(f.url) })}")
                        }
                        IconButton({ Network.scan(listOf(f)) }, enabled = !Network.scanning) { Icon(Icons.Rounded.Refresh, "Scan again") }
                        IconButton({ Network.remove(f) }) { Icon(Icons.Rounded.Close, "Remove folder") }
                    }
                }
                if (Network.folders.isEmpty()) GlassCard {
                    Text("Play from your server", style = MaterialTheme.typography.titleMedium)
                    Quiet("Pick a shared music folder on a Windows, NAS or Linux server. Songs stream in full quality and join your library.", Modifier.padding(top = 6.dp))
                }
                BigButton(if (Network.folders.isEmpty()) "Add a network folder" else "Add another folder", Modifier.fillMaxWidth()) { adding = true }
                AnimatedVisibility(Network.status.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (Network.scanning) CircularProgressIndicator(Modifier.padding(end = 10.dp).size(16.dp), strokeWidth = 2.dp)
                        Quiet(Network.status)
                    }
                }
            }
        }
        items(list, key = { it.key }) { SongRow(it, list, clock(it.durationMs)) }
    }
}

/** Sign in to a server, then walk to the music folder. */
@Composable
private fun AddServer(close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var login by remember { mutableStateOf<Login?>(null) }
    var trail by remember { mutableStateOf(listOf<String>()) }      // folder addresses, outermost first
    var entries by remember { mutableStateOf(listOf<Entry>()) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf("") }

    fun open(l: Login, path: List<String>) {
        busy = true; problem = ""
        scope.launch {
            try {
                val list = withContext(Dispatchers.IO) { if (path.isEmpty()) Network.list(l) else Network.list(l, path.last()) }
                login = l; trail = path; entries = list
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { problem = e.message ?: "Could not open this folder" }
            busy = false
        }
    }
    val back = { val l = login; if (l == null) close() else if (trail.isEmpty()) login = null else open(l, trail.dropLast(1)) }
    BackHandler(onBack = back)
    DisposableEffect(Unit) { Network.discover(true); onDispose { Network.discover(false) } }

    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = BottomRoom) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(back, Modifier.padding(start = 6.dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                Text(if (login == null) "Add a server" else trail.lastOrNull()?.trimEnd('/')?.substringAfterLast('/') ?: login!!.host,
                    style = MaterialTheme.typography.headlineSmall)
            }
        }
        val l = login
        if (l == null) item {
            GlassCard(Modifier.padding(16.dp)) {
                if (Network.found.isNotEmpty()) {
                    Quiet("Found on your network")
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                        Network.found.forEach { (name, address) -> Pill(name, host == address, Icons.Rounded.Dns) { host = address } }
                    }
                }
                Field("Server address, such as 192.168.1.10", host, KeyboardType.Uri) { host = it }
                Field("User name (empty for guest)", user) { user = it }
                Field("Password", password, KeyboardType.Password) { password = it }
                BigButton(if (busy) "Connecting…" else "Connect", Modifier.fillMaxWidth().padding(top = 12.dp), host.isNotBlank() && !busy) {
                    val h = host.trim().removePrefix("smb://").removePrefix("\\\\").trim('/', '\\')
                    // An address with a share, such as server/music, opens that share.
                    val rest = h.replace('\\', '/').substringAfter('/', "")
                    val name = h.replace('\\', '/').substringBefore('/')
                    open(Login(name, user.trim(), password), if (rest.isEmpty()) emptyList() else listOf("smb://$name/$rest/"))
                }
                if (problem.isNotEmpty()) Text(problem, Modifier.padding(top = 10.dp), color = MaterialTheme.colorScheme.error)
                Quiet("Your password is encrypted and stays on this phone.", Modifier.padding(top = 10.dp))
            }
        } else {
            if (trail.isNotEmpty()) item {
                val count = entries.count { !it.folder }
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    BigButton("Use this folder", Modifier.fillMaxWidth(), !Network.scanning) { Network.add(l, trail.last()); close() }
                    Quiet(if (count > 0) "${songCount(count)} here. Folders inside are included too." else "All songs in the folders inside are included.", Modifier.padding(top = 6.dp))
                }
            }
            if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(20.dp)) }
            if (problem.isNotEmpty()) item { Text(problem, Modifier.padding(20.dp), color = MaterialTheme.colorScheme.error) }
            items(entries, key = { it.url }) { e ->
                Row(Modifier.fillMaxWidth().clickable(enabled = e.folder && !busy) { open(l, trail + e.url) }.padding(horizontal = 24.dp, vertical = 13.dp),
                    Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                    Icon(if (e.folder) Icons.Rounded.Folder else Icons.Rounded.MusicNote, null,
                        tint = if (e.folder) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (entries.isEmpty() && !busy) item { Quiet("Nothing here.", Modifier.padding(24.dp)) }
        }
    }
}

@Composable
private fun Field(label: String, value: String, type: KeyboardType = KeyboardType.Text, change: (String) -> Unit) =
    OutlinedTextField(value, change, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text(label) }, singleLine = true,
        shape = RoundedCornerShape(16.dp), keyboardOptions = KeyboardOptions(keyboardType = type, autoCorrectEnabled = false),
        visualTransformation = if (type == KeyboardType.Password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
