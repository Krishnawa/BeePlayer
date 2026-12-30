package com.beeplayer.app.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.beeplayer.app.*
import com.beeplayer.app.engine.Mood
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun span(ms: Long): String { val m = ms / 60_000; return if (m >= 60) "${m / 60} h ${m % 60} min" else if (m == 0L && ms > 0) "under 1 min" else "$m min" }

@Composable
fun StatsScreen() {
    val context = LocalContext.current
    var days by remember { mutableIntStateOf(7) }
    val plays by produceState<List<Play>?>(null, days, Player.current?.key) {
        val since = LocalDate.now().minusDays(days - 1L).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        value = withContext(Dispatchers.IO) { Store.of(context).plays(since) }
    }
    val list = plays ?: return
    val s = remember(list, days) { statsOf(list, days) }
    val moods = remember(list, Moods.measured) {
        list.mapNotNull { p -> Moods.map.mood(p.key)?.let { it to p.ms } }.groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = BottomRoom, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { ScreenTitle("Your listening") }
        item { Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) { listOf(7 to "Week", 30 to "Month", 365 to "Year").forEach { (d, n) -> Pill(n, days == d) { days = d } } } }
        if (list.isEmpty()) item { GlassCard(Modifier.padding(horizontal = 16.dp)) { Text("Nothing here yet"); Quiet("After your first song, your listening time, top songs and moods appear here. It all stays on this phone.") } }
        else {
            item {
                GlassCard(Modifier.padding(horizontal = 16.dp)) {
                    Quiet("Time listened")
                    Text(span(s.totalMs), style = MaterialTheme.typography.headlineLarge)
                    Quiet("${songCount(s.songs)}  ·  ${(s.losslessShare * 100).toInt()}% in lossless quality")
                    val bars = if (days <= 30) s.days.map { it.first.format(DateTimeFormatter.ofPattern(if (days == 7) "EEE" else "d MMM")) to it.second }
                        else s.days.groupBy { it.first.withDayOfMonth(1) }.toSortedMap().map { (m, v) -> m.format(DateTimeFormatter.ofPattern("MMM")) to v.sumOf { it.second } }
                    Bars(bars, Modifier.fillMaxWidth().height(150.dp).padding(top = 14.dp), if (days == 30) 7 else if (days == 365) 3 else 1)
                }
            }
            if (moods.isNotEmpty()) item {
                GlassCard(Modifier.padding(horizontal = 16.dp)) {
                    Text("Your moods", style = MaterialTheme.typography.titleMedium)
                    val total = moods.values.sum().toFloat()
                    Mood.entries.sortedByDescending { moods[it] ?: 0 }.forEach { m -> Share(m.label, (moods[m] ?: 0) / total, "${((moods[m] ?: 0) * 100 / total).toInt()}%") }
                }
            }
            if (s.topArtists.isNotEmpty()) item {
                GlassCard(Modifier.padding(horizontal = 16.dp)) {
                    Text("Top artists", style = MaterialTheme.typography.titleMedium)
                    val most = s.topArtists.first().second.coerceAtLeast(1).toFloat()
                    s.topArtists.forEach { (a, ms) -> Share(a, ms / most, span(ms)) }
                }
            }
            if (s.topSongs.isNotEmpty()) item {
                GlassCard(Modifier.padding(horizontal = 16.dp)) {
                    Text("Top songs", style = MaterialTheme.typography.titleMedium)
                    s.topSongs.forEachIndexed { i, (p, n) ->
                        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Quiet("${i + 1}", Modifier.width(26.dp))
                            Column(Modifier.weight(1f)) { Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis); Quiet(p.artist, maxLines = 1) }
                            Quiet(if (n == 1) "1 play" else "$n plays")
                        }
                    }
                }
            }
            item {
                GlassCard(Modifier.padding(horizontal = 16.dp)) {
                    Text("Time of day", style = MaterialTheme.typography.titleMedium)
                    Bars((0 until 24).map { "%02d".format(it) to s.hours[it] }, Modifier.fillMaxWidth().height(110.dp).padding(top = 14.dp), 6)
                }
            }
        }
    }
}

@Composable
private fun Share(name: String, part: Float, value: String) {
    val accent = MaterialTheme.colorScheme.primary
    val back = MaterialTheme.colorScheme.outlineVariant
    Column(Modifier.padding(top = 12.dp)) {
        Row { Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis); Quiet(value) }
        Canvas(Modifier.fillMaxWidth().padding(top = 5.dp).height(6.dp)) {
            drawRoundRect(back, cornerRadius = CornerRadius(3.dp.toPx()))
            if (part > 0) drawRoundRect(accent, size = Size(size.width * part.coerceIn(0f, 1f), size.height), cornerRadius = CornerRadius(3.dp.toPx()))
        }
    }
}

/** Tap a bar to read its value. */
@Composable
private fun Bars(values: List<Pair<String, Long>>, modifier: Modifier, labelEvery: Int) {
    var picked by remember(values) { mutableIntStateOf(-1) }
    val accent = MaterialTheme.colorScheme.primary
    val line = MaterialTheme.colorScheme.outlineVariant
    val most = values.maxOfOrNull { it.second }?.coerceAtLeast(60_000) ?: 60_000
    Column(modifier) {
        Quiet(values.getOrNull(picked)?.let { "${it.first}: ${span(it.second)}" } ?: "Most: ${span(most)}")
        Canvas(Modifier.fillMaxWidth().weight(1f).padding(top = 4.dp).pointerInput(values) { detectTapGestures { picked = (it.x / size.width * values.size).toInt().coerceIn(values.indices) } }) {
            val w = size.width / values.size
            val bar = (w - 2.dp.toPx()).coerceAtMost(26.dp.toPx())
            drawLine(line, Offset(0f, size.height), Offset(size.width, size.height))
            values.forEachIndexed { i, (_, v) ->
                val h = size.height * v / most
                if (h > 0) drawRoundRect(if (picked < 0 || picked == i) accent else accent.copy(alpha = .4f), Offset(i * w + (w - bar) / 2, size.height - h), Size(bar, h), CornerRadius(minOf(4.dp.toPx(), bar / 2)))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            values.chunked(labelEvery).forEach { c -> Box(Modifier.weight(c.size.toFloat()), if (labelEvery == 1) Alignment.Center else Alignment.CenterStart) { Quiet(c.first().first, style = MaterialTheme.typography.labelSmall, maxLines = 1) } }
        }
    }
}

@Composable
fun SettingsScreen(theme: String, setTheme: (String) -> Unit, openSound: () -> Unit) {
    val context = LocalContext.current
    var clearing by remember { mutableStateOf(false) }
    var folders by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 190.dp), Arrangement.spacedBy(14.dp)) {
        ScreenTitle("Settings")
        Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().glass().clickable(onClick = openSound).padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Tune, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) { Text("Sound", style = MaterialTheme.typography.titleMedium); Quiet(if (Sound.pure) "BeePure, untouched" else "BeeRich, ${Sound.presetName}") }
            Icon(Icons.Rounded.ChevronRight, null)
        }
        GlassCard(Modifier.padding(horizontal = 16.dp)) {
            Text("Look", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.padding(vertical = 10.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { listOf("Dark", "AMOLED", "Light", "System").forEach { n -> Pill(n, theme == n) { setTheme(n) } } }
            SwitchRow("Moving covers", "Plays animated covers and lets still ones drift", Prefs.movingCovers) { Prefs.movingCovers = it }
        }
        GlassCard(Modifier.padding(horizontal = 16.dp)) {
            Text("Online", style = MaterialTheme.typography.titleMedium)
            SwitchRow("Find lyrics", "From LRCLIB, using the song's title, artist, album and length", Prefs.onlineLyrics) { Prefs.onlineLyrics = it }
            SwitchRow("Find missing covers", "From MusicBrainz, using the album and artist", Prefs.onlineCovers) { Prefs.onlineCovers = it; Covers.retryMissing() }
        }
        GlassCard(Modifier.padding(horizontal = 16.dp)) {
            Text("Library", style = MaterialTheme.typography.titleMedium)
            SwitchRow("Bee Flow", "Keeps playing similar songs when the queue ends", Prefs.flow) { Prefs.flow = it }
            SwitchRow("Floating bar", "Big play, next and volume buttons on top of Google Maps and other apps", Prefs.floatingBar) { on ->
                Prefs.floatingBar = on
                if (on && !android.provider.Settings.canDrawOverlays(context)) runCatching {
                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:" + context.packageName)))
                }
            }
            SwitchRow("Hide files without an artist", "Clears out clips and downloads with random names. Songs without an artist tag go too.", Prefs.needArtist) { Prefs.needArtist = it; Player.scan() }
            Row(Modifier.fillMaxWidth().clickable { folders = true }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Phone folders"); Quiet("${Player.phoneFolders.count { it.on }} of ${Player.phoneFolders.size} used. Chats and recordings stay out.") }
                Icon(Icons.Rounded.ChevronRight, null)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(songCount(Player.songs.size)); Quiet("${Moods.measured} sorted by mood") }
                TextButton({ Player.scan(); Network.scan() }) { Text("Scan again") }
            }
            TextButton({ clearing = true }, contentPadding = PaddingValues(0.dp)) { Text("Clear listening history") }
        }
        Quiet("BeePlayer ${BuildConfig.VERSION_NAME}", Modifier.padding(horizontal = 24.dp))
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
        confirmButton = { TextButton({ folders = false }) { Text("Done") } },
        dismissButton = if (Prefs.hidden.isEmpty()) null else ({ TextButton({ Prefs.hidden = emptySet() }) { Text("Show ${if (Prefs.hidden.size == 1) "1 hidden song" else "${Prefs.hidden.size} hidden songs"}") } }))
    if (clearing) AlertDialog({ clearing = false }, title = { Text("Clear listening history?") }, text = { Text("Your stats start again from zero. This can't be undone.") },
        confirmButton = { TextButton({ Store.of(context).clearPlays(); clearing = false }) { Text("Clear") } }, dismissButton = { TextButton({ clearing = false }) { Text("Cancel") } })
}
