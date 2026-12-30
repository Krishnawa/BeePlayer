package com.beeplayer.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.beeplayer.app.*
import kotlin.math.roundToInt

private enum class Page(val title: String, val icon: ImageVector, val tone: Color) {
    Flow("Bee Flow", Icons.Rounded.AutoAwesome, Color(0xFFBFA2FF)), Look("Look and feel", Icons.Rounded.Palette, Color(0xFFFF8FB8)),
    Lyrics("Lyrics and covers", Icons.Rounded.Lyrics, Color(0xFF7FC4FF)), Server("Server songs", Icons.Rounded.Dns, Color(0xFF74E0B4)),
    Library("Library", Icons.Rounded.LibraryMusic, Color(0xFFFFC24B)), Riding("Riding bar", Icons.Rounded.TwoWheeler, Color(0xFFFF8A73)),
    About("About and updates", Icons.Rounded.Info, Color(0xFFB9B2A4))
}

@Composable
private fun Badge(icon: ImageVector, tone: Color) = Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(tone.copy(if (LocalBee.current.dark) .2f else .35f)), Alignment.Center) {
    Icon(icon, null, Modifier.size(22.dp), if (LocalBee.current.dark) tone else LocalContentColor.current)
}

@Composable
private fun LinkRow(icon: ImageVector, tone: Color, title: String, about: String, click: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(onClick = click).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Badge(icon, tone)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) { Text(title, style = MaterialTheme.typography.titleMedium); Quiet(about, maxLines = 1) }
        Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }

@Composable
fun SettingsScreen(theme: String, setTheme: (String) -> Unit, openSound: () -> Unit) {
    var page by remember { mutableStateOf<Page?>(null) }
    BackHandler(page != null) { page = null }
    AnimatedContent(page, label = "settings", transitionSpec = {
        val way = if (targetState != null) 1 else -1
        (fadeIn(tween(280)) + slideInHorizontally(tween(320)) { it / 6 * way }) togetherWith (fadeOut(tween(160)) + slideOutHorizontally(tween(240)) { -it / 8 * way })
    }) { p ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 190.dp), Arrangement.spacedBy(14.dp)) {
            if (p == null) Front(theme, openSound) { page = it }
            else {
                Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlassButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back") { page = null }
                    Text(p.title, Modifier.padding(start = 14.dp), style = MaterialTheme.typography.headlineSmall)
                }
                Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(14.dp)) {
                    when (p) { Page.Flow -> FlowPage(); Page.Look -> LookPage(theme, setTheme); Page.Lyrics -> LyricsPage(); Page.Server -> ServerPage()
                        Page.Library -> LibraryPage(); Page.Riding -> RidingPage(); Page.About -> AboutPage() }
                }
            }
        }
    }
}

@Composable
private fun Front(theme: String, openSound: () -> Unit, open: (Page) -> Unit) {
    ScreenTitle("Settings")
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().glass()) {
        LinkRow(Icons.Rounded.Tune, MaterialTheme.colorScheme.primary, "Sound", if (Sound.pure) "BeePure, untouched" else "BeeRich, ${Sound.presetName}", openSound)
        LinkRow(Page.Flow.icon, Page.Flow.tone, Page.Flow.title, if (!Prefs.flow) "Off" else if (Prefs.flowNow) "On, picks as soon as you play a song" else "On, starts when the list ends") { open(Page.Flow) }
    }
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().glass()) {
        LinkRow(Page.Look.icon, Page.Look.tone, Page.Look.title, "$theme, ${Accents.getOrElse(Prefs.accent) { Accents[0] }.first.lowercase()} colour") { open(Page.Look) }
        LinkRow(Page.Lyrics.icon, Page.Lyrics.tone, Page.Lyrics.title, "English letters, meaning, online search") { open(Page.Lyrics) }
    }
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().glass()) {
        LinkRow(Page.Library.icon, Page.Library.tone, Page.Library.title, "${songCount(Player.songs.size)}, ${Moods.measured} sorted by mood") { open(Page.Library) }
        LinkRow(Page.Server.icon, Page.Server.tone, Page.Server.title, "Keeps the next ${songCount(Prefs.keepAhead)} ready") { open(Page.Server) }
        LinkRow(Page.Riding.icon, Page.Riding.tone, Page.Riding.title, if (Prefs.floatingBar) "On" else "Big buttons over Google Maps") { open(Page.Riding) }
    }
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().glass()) {
        LinkRow(Page.About.icon, Page.About.tone, Page.About.title, "BeePlayer ${BuildConfig.VERSION_NAME}") { open(Page.About) }
    }
}

/** A slider with a word at each end. */
@Composable
private fun Between(title: String, low: String, high: String, value: Float, change: (Float) -> Unit) = Column(Modifier.padding(top = 12.dp)) {
    var now by remember { mutableFloatStateOf(value) }
    Text(title)
    Slider(now, { now = it }, Modifier.height(36.dp), onValueChangeFinished = { change(now) })
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Quiet(low); Quiet(high) }
}

@Composable
private fun <T> Choice(title: String, about: String, all: List<Pair<String, T>>, now: T, pick: (T) -> Unit) = Column(Modifier.padding(top = 12.dp)) {
    Text(title); if (about.isNotEmpty()) Quiet(about)
    Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { all.forEach { (n, v) -> Pill(n, v == now) { pick(v) } } }
}

@Composable
private fun FlowPage() {
    GlassCard {
        SwitchRow("Bee Flow", "Chooses songs that go well with the one you play", Prefs.flow) { Prefs.flow = it; if (it) Player.extend() }
        AnimatedVisibility(Prefs.flow) {
            Column {
                Choice("When it starts", if (Prefs.flowNow) "Tap a song in All songs, search or Recently added, and the next songs match it. Albums, artists and your own lists keep their order." else "It plays your list to the end first, then adds matching songs.",
                    listOf("Right away" to true, "When the list ends" to false), Prefs.flowNow) { Prefs.flowNow = it }
            }
        }
    }
    AnimatedVisibility(Prefs.flow) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            GlassCard {
                Text("Your taste", style = MaterialTheme.typography.titleMedium)
                Between("How close to the song", "Very similar", "Surprise me", Prefs.flowSurprise) { Prefs.flowSurprise = it; Player.pickAgain() }
                Between("What to choose", "Rarely played", "My favourites", Prefs.flowFavourites) { Prefs.flowFavourites = it; Player.pickAgain() }
                Choice("Do not repeat a song for", "", listOf("1 hour" to 1, "3 hours" to 3, "1 day" to 24, "3 days" to 72), Prefs.flowRest) { Prefs.flowRest = it; Player.pickAgain() }
                SwitchRow("Mix the artists", "Avoids the same artist again within three songs", Prefs.flowSpread) { Prefs.flowSpread = it; Player.pickAgain() }
            }
            val next = Player.queue.drop(Player.queue.indexOf(Player.current) + 1).filter { it.key in Player.flowKeys }
            if (Player.current != null && next.isNotEmpty()) GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Coming up", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton({ Player.pickAgain() }) { Text("Pick others") }
                }
                next.forEach { s -> Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(s, Modifier.size(42.dp)); Column(Modifier.padding(start = 12.dp)) { Text(s.title, maxLines = 1); Quiet(Moods.reason(Player.current, s), maxLines = 1) } } }
            }
            GlassCard {
                Text("How it learns", style = MaterialTheme.typography.titleMedium)
                Quiet("BeeEar, a small AI model inside the app, listens to each song and remembers its sound and mood. Bee Flow also counts what you play to the end, what you skip and the songs you love. Skip one of its songs quickly and it changes direction. All of this stays on your phone.", Modifier.padding(top = 4.dp))
                if (Moods.measured < Player.songs.size) Quiet("Songs heard so far: ${Moods.measured} of ${Player.songs.size}", Modifier.padding(top = 8.dp))
            }
        }
    }
}

@Composable
private fun LookPage(theme: String, setTheme: (String) -> Unit) {
    GlassCard {
        Choice("Theme", "", listOf("Dark", "AMOLED", "Light", "System").map { it to it }, theme, setTheme)
        Column(Modifier.padding(top = 16.dp)) {
            Text("Colour")
            Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp)) {
                Accents.forEachIndexed { i, (name, color) ->
                    Column(Modifier.bouncy(name) { Prefs.accent = i }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(46.dp).clip(CircleShape).background(color ?: Color.Gray.copy(.4f)).border(if (Prefs.accent == i) 3.dp else 0.dp, if (Prefs.accent == i) LocalContentColor.current else Color.Transparent, CircleShape), Alignment.Center) {
                            if (color == null) Icon(Icons.Rounded.Image, null)
                        }
                        Quiet(name, Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
    }
    GlassCard {
        Choice("Player cover", "", listOf("Picture" to false, "Turning record" to true), Prefs.vinyl) { Prefs.vinyl = it }
        SwitchRow("Moving covers", "Plays animated covers and lets still ones drift", Prefs.movingCovers) { Prefs.movingCovers = it }
        SwitchRow("Vibration on buttons", "A light tap when you press", Prefs.haptics) { Prefs.haptics = it }
    }
}

@Composable
private fun LyricsPage() {
    GlassCard {
        Text("Lyrics", style = MaterialTheme.typography.titleMedium)
        SwitchRow("English letters first", "Large, above the original words, for languages other than Malayalam", Prefs.englishLetters) { Prefs.englishLetters = it }
        SwitchRow("English meaning", "Translated on this phone", Prefs.englishMeaning) { Prefs.englishMeaning = it }
        SwitchRow("English letters for Malayalam too", "", Prefs.englishForMalayalam) { Prefs.englishForMalayalam = it }
        SwitchRow("Find lyrics online", "From LRCLIB, using the song's title, artist, album and length", Prefs.onlineLyrics) { Prefs.onlineLyrics = it }
        Quiet("To share lyrics, hold a line while the lyrics are open.", Modifier.padding(top = 6.dp))
    }
    GlassCard {
        Text("Covers", style = MaterialTheme.typography.titleMedium)
        SwitchRow("Find missing covers", "From MusicBrainz, using the album and artist", Prefs.onlineCovers) { Prefs.onlineCovers = it; Covers.retryMissing() }
    }
}

@Composable
private fun ServerPage() {
    val context = LocalContext.current
    val used = remember(Keeper.version) { Keeper.used(context) }
    GlassCard {
        Text("Music without breaks", style = MaterialTheme.typography.titleMedium)
        Quiet("The song you play is saved on the phone while it plays, and the next songs before they start. When the network drops, the music carries on and the app reconnects by itself.", Modifier.padding(top = 4.dp))
        Choice("Songs to keep ready", "", listOf(1, 3, 5, 10, 20).map { "$it" to it }, Prefs.keepAhead) { Prefs.keepAhead = it }
        Choice("Space to use on the phone", "Songs you have not heard for the longest time make room for new ones", listOf("500 MB" to 500, "2 GB" to 2000, "5 GB" to 5000, "10 GB" to 10000), Prefs.keepMb) { Prefs.keepMb = it }
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Quiet("Now using ${(used / 1e6).roundToInt()} MB", Modifier.weight(1f)); TextButton({ Keeper.clear(context) }, enabled = used > 0) { Text("Clear") }
        }
    }
}

@Composable
private fun RidingPage() {
    val context = LocalContext.current
    GlassCard {
        SwitchRow("Riding bar", "Big play, next and volume buttons on top of Google Maps and other apps, made for gloves", Prefs.floatingBar) { on ->
            Prefs.floatingBar = on
            if (on && !Settings.canDrawOverlays(context)) runCatching {
                context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + context.packageName)))
            }
        }
        if (Prefs.floatingBar && !Settings.canDrawOverlays(context)) Quiet("Android still needs your permission. Turn this off and on, then allow BeePlayer to show over other apps.")
    }
}

@Composable
private fun LibraryPage() {
    val context = LocalContext.current
    var clearing by remember { mutableStateOf(false) }
    var folders by remember { mutableStateOf(false) }
    GlassCard {
        SwitchRow("Hide files without an artist", "Clears out clips and downloads with random names. Songs without an artist tag go too.", Prefs.needArtist) { Prefs.needArtist = it; Player.scan() }
        Row(Modifier.fillMaxWidth().clickable { folders = true }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("Phone folders"); Quiet("${Player.phoneFolders.count { it.on }} of ${Player.phoneFolders.size} used. Chats and recordings stay out.") }
            Icon(Icons.Rounded.ChevronRight, null)
        }
        if (Prefs.hidden.isNotEmpty()) TextButton({ Prefs.hidden = emptySet() }, contentPadding = PaddingValues(0.dp)) { Text("Show ${if (Prefs.hidden.size == 1) "1 hidden song" else "${Prefs.hidden.size} hidden songs"}") }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(songCount(Player.songs.size)); Quiet("${Moods.measured} sorted by mood") }
            TextButton({ Player.scan(); Network.scan() }) { Text("Scan again") }
        }
    }
    GlassCard {
        Text("Your listening", style = MaterialTheme.typography.titleMedium)
        Quiet("Plays, skips and moods stay on this phone.", Modifier.padding(top = 4.dp))
        TextButton({ clearing = true }, contentPadding = PaddingValues(0.dp)) { Text("Clear listening history") }
    }
    if (folders) AlertDialog({ folders = false }, title = { Text("Phone folders") },
        text = {
            if (Player.phoneFolders.isEmpty()) Text("No sound files found on this phone.")
            else LazyColumn { items(Player.phoneFolders.size, { Player.phoneFolders[it].path }) { i ->
                val f = Player.phoneFolders[i]
                SwitchRow(f.path.trimEnd('/').substringAfterLast('/').ifEmpty { "Main storage" },
                    "${f.path.trimEnd('/')}  ·  ${if (f.count == 1) "1 file" else "${f.count} files"}", f.on) { Player.chooseFolder(f, it) }
            } }
        },
        confirmButton = { TextButton({ folders = false }) { Text("Done") } })
    if (clearing) AlertDialog({ clearing = false }, title = { Text("Clear listening history?") }, text = { Text("Your stats start again from zero, and Bee Flow forgets what you played. This can't be undone.") },
        confirmButton = { TextButton({ Store.of(context).clearPlays(); clearing = false }) { Text("Clear") } }, dismissButton = { TextButton({ clearing = false }) { Text("Cancel") } })
}

@Composable
private fun AboutPage() {
    GlassCard {
        Text("BeePlayer ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleMedium)
        Quiet("The app looks for a new version each time you open it.", Modifier.padding(top = 4.dp, bottom = 12.dp))
        Pill("Check for an update", true, Icons.Rounded.SystemUpdate) { checkForUpdate() }
    }
    GlassCard {
        Text("Made with", style = MaterialTheme.typography.titleMedium)
        Quiet("BeeEar uses YAMNet by Google (Apache 2.0) and LiteRT. Lyrics come from LRCLIB, covers from MusicBrainz and the Cover Art Archive, and translation from Google ML Kit. Server access uses jcifs-ng (LGPL 2.1).", Modifier.padding(top = 4.dp))
    }
}
