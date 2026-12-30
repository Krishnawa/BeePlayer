package com.beeplayer.app.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import com.beeplayer.app.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

enum class Overlay { None, Playing, Lyrics, Queue, Quality, Sound }

@Composable
fun Root() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("ui", Context.MODE_PRIVATE) }
    var theme by remember { mutableStateOf(prefs.getString("theme", "Dark")!!) }
    val art = Player.current?.let { rememberCover(it) }
    val accent = Accents.getOrNull(Prefs.accent)?.second ?: remember(art) { accentOf(art) }
    BeeTheme(theme, accent) {
        val dark = LocalBee.current.dark
        val view = LocalView.current
        SideEffect {
            WindowCompat.getInsetsController((view.context as android.app.Activity).window, view).apply {
                isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark
            }
        }
        App(theme) { theme = it; prefs.edit().putString("theme", it).apply() }
    }
}

@Composable
private fun App(theme: String, setTheme: (String) -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    var overlay by remember { mutableStateOf(Overlay.None) }
    // Kept here so the chosen library view survives opening the player.
    val library = remember { LibraryState() }
    val layer = rememberGraphicsLayer()
    val back = { overlay = if (overlay == Overlay.Playing || Player.current == null) Overlay.None else Overlay.Playing }
    BackHandler(overlay != Overlay.None, back)
    BackHandler(overlay == Overlay.None && tab != 0) { tab = 0 }

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().drawWithContent {
            layer.record { this@drawWithContent.drawContent() }
            drawLayer(layer)
        }) {
            Backdrop(overlay != Overlay.None)
            AnimatedVisibility(overlay == Overlay.None, enter = fadeIn(tween(350)), exit = fadeOut(tween(250))) {
                AnimatedContent(tab, Modifier.statusBarsPadding(), label = "tab",
                    transitionSpec = { fadeIn(tween(320)) togetherWith fadeOut(tween(180)) }) { t ->
                    when (t) {
                        0 -> Home { tab = 3 }
                        1 -> Library(library)
                        2 -> NetworkScreen()
                        3 -> StatsScreen()
                        else -> SettingsScreen(theme, setTheme) { overlay = Overlay.Sound }
                    }
                }
            }
        }
        AnimatedVisibility(overlay == Overlay.None, Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(350)) + slideInVertically { it / 2 }, exit = fadeOut(tween(200)) + slideOutVertically { it / 2 }) {
            Column(Modifier.navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                Player.current?.let { song ->
                    MiniPlayer(song, Modifier.frosted(layer, RoundedCornerShape(24.dp))) { overlay = Overlay.Playing }
                }
                NavBar(tab, Modifier.frosted(layer, CircleShape)) { tab = it }
            }
        }
        AnimatedVisibility(overlay != Overlay.None, enter = fadeIn(tween(350)) + slideInVertically(tween(420)) { it / 5 },
            exit = fadeOut(tween(250)) + slideOutVertically(tween(300)) { it / 5 }) {
            // Remember the last screen, so it does not vanish while it fades out.
            var shown by remember { mutableStateOf(overlay) }
            if (overlay != Overlay.None) shown = overlay
            Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) {}.systemBarsPadding()) {
                AnimatedContent(shown, label = "overlay", transitionSpec = {
                    (fadeIn(tween(380)) + scaleIn(tween(380), .97f)) togetherWith fadeOut(tween(200))
                }) { o ->
                    when (o) {
                        Overlay.Playing -> NowPlaying(back) { overlay = it }
                        Overlay.Lyrics -> LyricsScreen(back)
                        Overlay.Queue -> QueueScreen(back)
                        Overlay.Quality -> QualityScreen(back)
                        Overlay.Sound -> SoundScreen(back)
                        Overlay.None -> {}
                    }
                }
            }
        }
        ErrorNote(Modifier.align(Alignment.TopCenter))
    }
    DacDialog()
    UpdateDialog()
}

@Composable
private fun NavBar(tab: Int, modifier: Modifier, pick: (Int) -> Unit) {
    val items = listOf("Home" to Icons.Rounded.Home, "Library" to Icons.Rounded.LibraryMusic, "Network" to Icons.Rounded.Dns,
        "Stats" to Icons.Rounded.BarChart, "Settings" to Icons.Rounded.Settings)
    Row(modifier.fillMaxWidth().padding(6.dp), Arrangement.SpaceBetween) {
        items.forEachIndexed { i, (name, icon) ->
            val on = i == tab
            val ink by animateColorAsState(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, label = "nav")
            Column(Modifier.weight(1f).clip(CircleShape)
                .background(if (on) MaterialTheme.colorScheme.primary.copy(.16f) else Color.Transparent)
                .bouncy { pick(i) }.padding(vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(icon, null, Modifier.size(22.dp), ink)
                Text(name, color = ink, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}

@Composable
private fun MiniPlayer(song: Song, modifier: Modifier, open: () -> Unit) {
    var part by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(song.key) { while (true) { part = Player.positionMs / song.durationMs.coerceAtLeast(1).toFloat(); delay(500) } }
    // Swipe up to open, or sideways to change the song.
    Column(modifier.fillMaxWidth().clickable(onClick = open).pointerInput(Unit) {
        var x = 0f; var y = 0f
        detectDragGestures({ x = 0f; y = 0f }, { if (y < -60 && -y > kotlin.math.abs(x)) open() else if (kotlin.math.abs(x) > 140) Player.skip(if (x < 0) 1 else -1) }) { c, d -> x += d.x; y += d.y; c.consume() }
    }) {
        Row(Modifier.padding(start = 10.dp, end = 6.dp, top = 9.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(song, Modifier.size(46.dp), 14.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                Quiet(Player.stream?.format?.let { "${qualityText(it)}  ·  ${song.artist}" } ?: song.artist, maxLines = 1)
            }
            IconButton({ Player.toggle() }) {
                Icon(if (Player.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (Player.playing) "Pause" else "Play", Modifier.size(32.dp))
            }
            IconButton({ Player.skip(1) }) { Icon(Icons.Rounded.SkipNext, "Next", Modifier.size(28.dp)) }
        }
        Box(Modifier.fillMaxWidth(part.coerceIn(0f, 1f)).height(2.dp).background(MaterialTheme.colorScheme.primary))
    }
}

@Composable
private fun ErrorNote(modifier: Modifier) {
    val error = Player.error
    LaunchedEffect(error) { if (error != null) { delay(7000); Player.error = null } }
    AnimatedVisibility(error != null, modifier.statusBarsPadding().padding(12.dp), enter = fadeIn() + slideInVertically(), exit = fadeOut()) {
        var text by remember { mutableStateOf("") }
        if (error != null) text = error
        Row(Modifier.clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.errorContainer).clickable { Player.error = null }
            .padding(14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Icon(Icons.Rounded.ErrorOutline, null, tint = MaterialTheme.colorScheme.onErrorContainer)
            Text(text, color = MaterialTheme.colorScheme.onErrorContainer)
        }
    }
}

/** Shown when a USB DAC is plugged in. */
@Composable
private fun DacDialog() {
    val dac = Player.dac ?: return
    AlertDialog({ Player.dac = null },
        icon = { Icon(Icons.Rounded.Usb, null, Modifier.size(34.dp), MaterialTheme.colorScheme.primary) },
        title = { Text("Play through ${dac.name}?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (dac.rates.isNotEmpty()) Text("Up to ${khz(dac.rates.max())}" + if (dac.maxBits > 0) " at ${dac.maxBits} bits" else "")
                Quiet(if (dac.bitPerfect) "This phone can send songs to it bit for bit." else
                    "This phone does not offer a bit-perfect path to it, so sound goes through Android's mixer.")
                Quiet("Start with the volume low. In BeePure the phone's volume buttons may work differently.")
            }
        },
        confirmButton = { TextButton({ Player.useDac(true) }) { Text("BeePure") } },
        dismissButton = { Row { TextButton({ Player.dac = null }) { Text("Not now") }; TextButton({ Player.useDac(false) }) { Text("BeeRich") } } })
}

/** Checks GitHub each time the app opens, and offers a newer release. */
private var checkAgain by mutableIntStateOf(0)
/** Asked for in Settings. Says so when there is nothing new. */
fun checkForUpdate() { checkAgain++ }

@Composable
private fun UpdateDialog() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var update by remember { mutableStateOf<Update?>(null) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var problem by remember { mutableStateOf("") }
    var file by remember { mutableStateOf<File?>(null) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val watch = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_START && update == null)
                scope.launch { update = runCatching { Updater.check() }.getOrNull() }
        }
        owner.lifecycle.addObserver(watch)
        onDispose { owner.lifecycle.removeObserver(watch) }
    }
    LaunchedEffect(checkAgain) {
        if (checkAgain == 0) return@LaunchedEffect
        val found = runCatching { Updater.check() }
        update = found.getOrNull()
        if (update == null) android.widget.Toast.makeText(context, if (found.isSuccess) "You have the latest version" else "Could not reach GitHub. Check your connection.", android.widget.Toast.LENGTH_LONG).show()
    }
    val u = update ?: return
    fun install(apk: File) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            problem = "Allow BeePlayer to install updates, then come back and tap Install."
            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:${context.packageName}")))
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    AlertDialog({ if (progress == null) update = null },
        icon = { Icon(Icons.Rounded.SystemUpdate, null, Modifier.size(34.dp), MaterialTheme.colorScheme.primary) },
        title = { Text("BeePlayer ${u.version} is ready") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(u.notes.take(600).ifEmpty { "A newer version is available. You have ${BuildConfig.VERSION_NAME}." })
                progress?.let { LinearProgressIndicator({ it }, Modifier.fillMaxWidth()) }
                if (problem.isNotEmpty()) Quiet(problem)
            }
        },
        confirmButton = {
            TextButton({
                val ready = file
                if (ready != null) install(ready) else {
                    problem = ""; progress = 0f
                    scope.launch {
                        try { file = Updater.download(context, u) { progress = it }; install(file!!) }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { problem = "The download failed. Check your connection and try again." }
                        progress = null
                    }
                }
            }, enabled = progress == null) { Text(if (file != null) "Install" else "Download") }
        },
        dismissButton = { TextButton({ update = null }, enabled = progress == null) { Text("Later") } })
}
