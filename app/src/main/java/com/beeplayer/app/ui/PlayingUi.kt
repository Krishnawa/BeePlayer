package com.beeplayer.app.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.beeplayer.app.*
import com.beeplayer.app.engine.*
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.ln

fun qualityText(f: TrackFormat) = listOfNotNull(f.codec, if (f.bits > 0) "${f.bits}-bit" else null, khz(f.rate)).joinToString(" ")

@Composable
fun rememberPosition(everyMs: Long = 250): Long {
    var position by remember { mutableLongStateOf(Player.positionMs) }
    LaunchedEffect(Unit) { while (true) { position = Player.positionMs; delay(everyMs) } }
    return position
}

/** The signal as it is being heard, refreshed on each screen frame. */
@Composable
private fun rememberLive(): LiveFrame? {
    var live by remember { mutableStateOf<LiveFrame?>(null) }
    LaunchedEffect(Unit) { while (true) { withFrameMillis { live = if (Player.playing) Player.live() else null }; delay(20) } }
    return live
}

@Composable
private fun Header(title: String, close: () -> Unit, trailing: @Composable RowScope.() -> Unit = {}) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        GlassButton(Icons.Rounded.KeyboardArrowDown, "Close", click = close)
        Text(title, Modifier.weight(1f).padding(horizontal = 14.dp), style = MaterialTheme.typography.headlineSmall, maxLines = 1)
        trailing()
    }

@Composable
fun NowPlaying(close: () -> Unit, open: (Overlay) -> Unit) {
    val song = Player.current ?: return
    val context = LocalContext.current
    val position = rememberPosition()
    var drag by remember { mutableStateOf<Float?>(null) }
    var menu by remember { mutableStateOf(false) }
    var sleep by remember { mutableStateOf(false) }
    var fixMood by remember { mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.primary
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) Covers.choose(context, song, it) }

    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            GlassButton(Icons.Rounded.KeyboardArrowDown, "Close", click = close)
            ModeSwitch()
            Box {
                GlassButton(Icons.Rounded.MoreHoriz, "More") { menu = true }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Choose a cover, still or animated") }, { menu = false; pickCover.launch(arrayOf("image/*")) })
                    DropdownMenuItem({ Text("Use the original cover") }, { menu = false; Covers.choose(context, song, null) })
                }
            }
        }
        var swipe by remember { mutableFloatStateOf(0f) }
        Box(Modifier.weight(1f).padding(vertical = 14.dp).pointerInput(Unit) {
            detectHorizontalDragGestures(onDragEnd = { if (abs(swipe) > 120) Player.skip(if (swipe < 0) 1 else -1); swipe = 0f }) { _, d -> swipe += d }
        }, Alignment.Center) {
            AnimatedContent(song, contentKey = { it.key }, label = "cover", transitionSpec = { fadeIn(tween(600)) togetherWith fadeOut(tween(400)) }) { s ->
                Box(Modifier.fillMaxSize(), Alignment.Center) { LivingCover(s, Modifier.aspectRatio(1f, matchHeightConstraintsFirst = false)) }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(song.title, Modifier.basicMarquee(), style = MaterialTheme.typography.headlineSmall, maxLines = 1)
                Quiet("${song.artist}  ·  ${song.album}", style = MaterialTheme.typography.bodyLarge, maxLines = 1)
            }
            val loved = song.key in Prefs.loved
            val beat by animateFloatAsState(if (loved) 1f else .86f, spring(dampingRatio = .35f, stiffness = 500f), label = "heart")
            Box(Modifier.size(48.dp).bouncy { Prefs.love(song.key, !loved) }.scale(beat), Alignment.Center) {
                Icon(if (loved) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (loved) "Remove heart" else "Love this song", Modifier.size(30.dp), if (loved) accent else quiet)
            }
        }
        val mood = Moods.map.mood(song.key)
        val tags = remember(song.key, Moods.measured) { Moods.tags(song) }
        if (mood != null) Row(Modifier.fillMaxWidth().padding(top = 8.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
            Tag(mood.label, moodIcon(mood)) { fixMood = true }
            tags.forEach { Tag(it) }
        }
        QualityStrip(Modifier.padding(top = 12.dp)) { open(Overlay.Quality) }

        val length = (Player.stream?.format?.durationMs?.takeIf { it > 0 } ?: song.durationMs).coerceAtLeast(1)
        WaveBar(drag ?: (position.toFloat() / length).coerceIn(0f, 1f), Player.playing, Modifier.padding(top = 4.dp), { drag = it }) { drag?.let { Player.seek((it * length).toLong()) }; drag = null }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Quiet(clock(drag?.let { (it * length).toLong() } ?: position)); Quiet(clock(length))
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Tap(Icons.Rounded.Shuffle, "Shuffle upcoming songs", tint = quiet) { Player.shuffle() }
            Tap(Icons.Rounded.SkipPrevious, "Previous", 42) { Player.skip(-1) }
            PlayButton(78.dp)
            Tap(Icons.Rounded.SkipNext, "Next", 42) { Player.skip(1) }
            IconButton({ Player.nextRepeat() }) {
                Icon(if (Player.repeat == Repeat.One) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    when (Player.repeat) { Repeat.Off -> "Repeat off"; Repeat.All -> "Repeat queue"; Repeat.One -> "Repeat song" },
                    tint = if (Player.repeat == Repeat.Off) quiet else accent)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp).glass(CircleShape).padding(horizontal = 8.dp, vertical = 2.dp), Arrangement.SpaceEvenly) {
            Tap(Icons.Rounded.Lyrics, "Lyrics", 24) { open(Overlay.Lyrics) }
            Tap(Icons.Rounded.Tune, "Sound", 24) { open(Overlay.Sound) }
            Tap(Icons.Rounded.GraphicEq, "Quality", 24) { open(Overlay.Quality) }
            Tap(Icons.Rounded.Bedtime, "Sleep timer", 24, if (Player.sleepAt > 0 || Player.sleepAfterSong) accent else LocalContentColor.current) { sleep = true }
            Tap(Icons.AutoMirrored.Rounded.QueueMusic, "Queue", 24) { open(Overlay.Queue) }
        }
    }
    if (sleep) SleepDialog { sleep = false }
    if (fixMood) MoodDialog(song) { fixMood = false }
}

@Composable
private fun Tag(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, click: (() -> Unit)? = null) =
    Row((if (click != null) Modifier.bouncy(click = click) else Modifier).clip(CircleShape).background(LocalContentColor.current.copy(.09f)).padding(horizontal = 11.dp, vertical = 6.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
        if (icon != null) Icon(icon, null, Modifier.size(14.dp), MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }

/** A play button that turns from a circle into a soft square, with a glow that follows the loudness. */
@Composable
fun PlayButton(size: androidx.compose.ui.unit.Dp) {
    val accent = MaterialTheme.colorScheme.primary
    val playing = Player.playing
    val corner by animateFloatAsState(if (playing) .34f else .5f, spring(dampingRatio = .5f, stiffness = 300f), label = "shape")
    val live = rememberLive()
    val loud by animateFloatAsState(live?.let { ((maxOf(it.rmsL, it.rmsR) + 36) / 30).coerceIn(0f, 1f) } ?: 0f, tween(90), label = "glow")
    val shape = RoundedCornerShape(size * corner)
    Box(Modifier.size(size).bouncy { Player.toggle() }, Alignment.Center) {
        Box(Modifier.fillMaxSize().graphicsLayer { scaleX = 1f + loud * .22f; scaleY = scaleX; alpha = .35f * loud }.clip(shape).background(accent))
        Box(Modifier.fillMaxSize().clip(shape).background(Brush.linearGradient(listOf(accent, accent.copy(alpha = .8f)))), Alignment.Center) {
            AnimatedContent(playing, label = "play", transitionSpec = { (fadeIn(tween(160)) + androidx.compose.animation.scaleIn(initialScale = .5f)) togetherWith fadeOut(tween(100)) }) {
                Icon(if (it) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (it) "Pause" else "Play", Modifier.size(size * .56f), MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
}

@Composable
private fun Tap(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, size: Int = 26, tint: Color = LocalContentColor.current, click: () -> Unit) =
    Box(Modifier.size((size + 22).dp).bouncy(click = click), Alignment.Center) { Icon(icon, label, Modifier.size(size.dp), tint) }

@Composable
fun ModeSwitch() = Row(Modifier.glass(CircleShape).padding(3.dp)) {
    listOf("BeePure" to true, "BeeRich" to false).forEach { (name, pure) ->
        val on = Sound.pure == pure
        val back by animateColorAsState(if (on) MaterialTheme.colorScheme.primary else Color.Transparent, label = "mode")
        Text(name, Modifier.clip(CircleShape).background(back).clickable { Player.changeMode(pure) }.padding(horizontal = 16.dp, vertical = 9.dp),
            color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
    }
}

/** Format, live bitrate and a small spectrum. Opens the full quality view. */
@Composable
private fun QualityStrip(modifier: Modifier, open: () -> Unit) {
    val stream = Player.stream
    val live = rememberLive()
    val accent = MaterialTheme.colorScheme.primary
    Row(modifier.fillMaxWidth().glass(RoundedCornerShape(18.dp)).clickable(onClick = open).padding(horizontal = 14.dp, vertical = 10.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stream?.format?.let { qualityText(it) } ?: "Ready", style = MaterialTheme.typography.labelLarge, maxLines = 1)
            Quiet(stream?.output?.let { "${it.path.label}  ·  ${it.device}" } ?: "Play to see the live quality", maxLines = 1)
        }
        Canvas(Modifier.size(84.dp, 30.dp)) {
            val bands = live?.bands
            val n = 14
            val w = size.width / n
            for (i in 0 until n) {
                val v = bands?.let { b -> (0 until 5).maxOf { b[(i * 5 + it).coerceAtMost(b.size - 1)] } }?.let { ((it + 90) / 80).coerceIn(.06f, 1f) } ?: .06f
                drawRoundRect(accent, Offset(i * w + 1.dp.toPx(), size.height * (1 - v)), Size(w - 2.dp.toPx(), size.height * v), CornerRadius(2.dp.toPx()))
            }
        }
        Text(live?.kbps?.takeIf { it > 0 }?.toString() ?: "–", style = MaterialTheme.typography.titleMedium)
        Quiet("kbps")
    }
}

// ---- Quality ----

@Composable
fun QualityScreen(close: () -> Unit) {
    val stream = Player.stream
    val live = rememberLive()
    val f = stream?.format
    var history by remember { mutableStateOf(IntArray(0)) }
    LaunchedEffect(Unit) { while (true) { history = Player.bitrates(); delay(250) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 30.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Header("Live quality", close) }
        if (f == null) { item { Quiet("Play a song to see its quality as you listen.", Modifier.padding(24.dp)) }; return@LazyColumn }
        item {
            Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Tile("Sample rate", khz(f.rate), if (f.lossless) "Holds sound up to ${khz(f.rate / 2)}" else f.codec, Modifier.weight(1f))
                    Tile("Bit depth", if (f.bits > 0) "${f.bits}-bit" else "Lossy", when {
                        f.bits == 0 -> "${f.codec} has no fixed depth"
                        live == null || live.usedBits == 0 -> "Measuring"
                        live.usedBits < f.bits -> "Only ${live.usedBits} bits in use"
                        else -> "All ${f.bits} bits in use"
                    }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Tile("Bitrate now", live?.kbps?.takeIf { it > 0 }?.let { "$it kbps" } ?: "–", "${f.codec}, ${if (f.lossless) "lossless" else "compressed"}", Modifier.weight(1f))
                    Tile("Channels", when (f.channels) { 1 -> "Mono"; 2 -> "Stereo"; else -> "${f.channels}" },
                        if (f.channels > 2) "Mixed down to stereo" else "", Modifier.weight(1f))
                }
            }
        }
        item { SignalPath(stream) }
        item {
            GlassCard(Modifier.padding(horizontal = 16.dp)) {
                Text("Frequencies", style = MaterialTheme.typography.titleMedium)
                Quiet(live?.takeIf { it.topHz > 0 }?.let { "Highest sound heard so far: about ${"%.1f".format(it.topHz / 1000)} kHz" } ?: "Loudness from low to high sounds")
                Spectrum(live, stream.output.rate, Modifier.fillMaxWidth().height(190.dp).padding(top = 14.dp))
            }
        }
        item {
            GlassCard(Modifier.padding(horizontal = 16.dp)) {
                Text("Bitrate, last minute", style = MaterialTheme.typography.titleMedium)
                val shown = history.filter { it > 0 }
                Quiet(if (shown.isEmpty()) "Measuring" else "From ${shown.min()} to ${shown.max()} kbps")
                BitrateGraph(history, Modifier.fillMaxWidth().height(130.dp).padding(top = 14.dp))
            }
        }
        live?.recording?.let { r -> item { RecordingCheck(r) } }
        item {
            GlassCard(Modifier.padding(horizontal = 16.dp)) {
                Text("Levels", style = MaterialTheme.typography.titleMedium)
                Level("Left", live?.peakL, live?.rmsL); Level("Right", live?.peakR, live?.rmsR)
                Quiet("The bar shows average loudness and the line shows peaks, in dB below the maximum.", Modifier.padding(top = 8.dp))
                if (!Sound.pure && live != null && live.reductionDb > .1f)
                    Quiet("The limiter is lowering peaks by ${"%.1f".format(live.reductionDb)} dB.", Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun RecordingCheck(r: Recording) = GlassCard(Modifier.padding(horizontal = 16.dp)) {
    Text("Recording check", style = MaterialTheme.typography.titleMedium)
    Quiet("About the song's own recording, from what has played so far")
    Fact("Clipping", if (r.clips == 0) "None" else if (r.clips == 1) "1 time" else "${r.clips} times",
        "Moments recorded too loud, where the tops of the waves are cut flat. Many of them sound harsh.", r.clips > 0)
    Fact("Peak", "%.1f dB".format(r.peakDb), "The loudest moment. 0 dB is the maximum.")
    Fact("Loudness", "%.1f dB".format(r.loudnessDb), "The average level. Closer to 0 is louder.")
    Fact("Dynamics", "%.1f dB".format(r.dynamicsDb), "The gap between the loudest moment and the average. More gives punch and contrast.")
}

@Composable
private fun Fact(name: String, value: String, about: String, warn: Boolean = false) =
    Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) { Text(name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold); Quiet(about) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (warn) Icon(Icons.Rounded.Warning, null, Modifier.padding(end = 5.dp).size(16.dp), MaterialTheme.colorScheme.error)
            Text(value, style = MaterialTheme.typography.titleSmall)
        }
    }

@Composable
private fun Tile(name: String, value: String, note: String, modifier: Modifier) =
    Column(modifier.glass(RoundedCornerShape(22.dp)).padding(16.dp)) {
        Quiet(name)
        Text(value, style = MaterialTheme.typography.headlineSmall, maxLines = 1)
        if (note.isNotEmpty()) Quiet(note, maxLines = 1)
    }

@Composable
private fun SignalPath(s: StreamInfo) = GlassCard(Modifier.padding(horizontal = 16.dp)) {
    Text("Signal path", style = MaterialTheme.typography.titleMedium)
    val steps = listOf(
        Triple(Icons.Rounded.AudioFile, "File", qualityText(s.format)),
        Triple(Icons.Rounded.Memory, if (Sound.pure) "BeeCore, untouched" else "BeeCore, ${Sound.presetName}", when {
            !Sound.pure -> "64-bit processing at ${khz(s.output.rate)}"
            s.format.exact -> "Decoded bit for bit"
            else -> "Decoded by the phone"
        }),
        Triple(if (s.output.path == com.beeplayer.app.Path.System) Icons.Rounded.PhoneAndroid else Icons.Rounded.Usb, s.output.path.label, "${s.output.bits}, ${khz(s.output.rate)}"),
        Triple(Icons.Rounded.Headphones, s.output.device, s.output.note))
    steps.forEachIndexed { i, (icon, title, about) ->
        Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(14.dp)) {
            Icon(icon, null, Modifier.size(22.dp), if (i == 2 && s.output.path == com.beeplayer.app.Path.System) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
            Column { Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold); Quiet(about) }
        }
    }
}

private fun DrawScope.label(m: TextMeasurer, text: String, x: Float, y: Float, color: Color, style: TextStyle, center: Boolean = true) {
    val t = m.measure(text, style.copy(color = color))
    val left = (if (center) x - t.size.width / 2 else x).coerceIn(0f, maxOf(0f, size.width - t.size.width))
    drawText(t, topLeft = Offset(left, y))
}

@Composable
private fun Spectrum(live: LiveFrame?, rate: Int, modifier: Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val line = MaterialTheme.colorScheme.outlineVariant
    val m = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall
    // Bars fall slowly, so the eye can follow them.
    val shown = remember(rate) { FloatArray(Analyzer.BANDS) { Analyzer.FLOOR } }
    Canvas(modifier) {
        val foot = 18.dp.toPx()
        val h = size.height - foot
        val left = 44.dp.toPx()   // room for the scale, so bars never cover it
        val wide = size.width - left
        fun y(db: Float) = h * (db / Analyzer.FLOOR).coerceIn(0f, 1f)
        for (db in listOf(0f, -40f, -80f)) {
            drawLine(line, Offset(left, y(db)), Offset(size.width, y(db)))
            label(m, "${db.toInt()} dB", 0f, y(db) + 1.dp.toPx(), ink, style, false)
        }
        val w = wide / Analyzer.BANDS
        for (i in shown.indices) {
            val v = live?.bands?.get(i) ?: Analyzer.FLOOR
            shown[i] = maxOf(v, shown[i] - 2.2f)
            val top = y(shown[i])
            if (h - top > 1) drawRoundRect(accent, Offset(left + i * w + .5.dp.toPx(), top), Size(w - 1.dp.toPx(), h - top), CornerRadius(1.5.dp.toPx()))
        }
        val end = rate / 2f
        fun x(f: Float) = left + wide * (ln(f / 20f) / ln(end / 20f))
        val marks = listOf(100f to "100", 1000f to "1k", 5000f to "5k") + (if (end > 30000) listOf(20000f to "20k", end to "${(end / 1000).toInt()}k") else listOf(end to "${(end / 1000).toInt()} kHz"))
        marks.forEach { (f, t) -> label(m, t, x(f), h + 3.dp.toPx(), ink, style) }
        if (end > 30000) drawLine(ink.copy(alpha = .6f), Offset(x(20000f), 0f), Offset(x(20000f), h), 1.dp.toPx())
    }
}

@Composable
private fun BitrateGraph(values: IntArray, modifier: Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val line = MaterialTheme.colorScheme.outlineVariant
    val m = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall
    Canvas(modifier) {
        val foot = 16.dp.toPx()
        val h = size.height - foot
        val most = (values.maxOrNull() ?: 0).coerceAtLeast(100)
        val step = listOf(50, 100, 200, 500, 1000, 2000, 5000, 10000, 20000).first { it * 2 >= most || it == 20000 }
        for (i in 0..2) {
            val y = h - h * i / 2f
            drawLine(line, Offset(0f, y), Offset(size.width, y))
            if (i > 0) label(m, "${step * i} kbps", 0f, y + 1.dp.toPx(), ink, style, false)
        }
        label(m, "1 min ago", 0f, h + 2.dp.toPx(), ink, style, false); label(m, "now", size.width, h + 2.dp.toPx(), ink, style)
        if (values.size < 2) return@Canvas
        val path = androidx.compose.ui.graphics.Path()
        values.forEachIndexed { i, v ->
            val x = size.width * (1 - (values.size - 1 - i) / 239f); val y = h - h * (v / (step * 2f)).coerceIn(0f, 1f)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, accent, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        path.lineTo(size.width, h); path.lineTo(size.width * (1 - (values.size - 1) / 239f), h); path.close()
        drawPath(path, Brush.verticalGradient(listOf(accent.copy(.28f), Color.Transparent), endY = h))
    }
}

@Composable
private fun Level(name: String, peak: Float?, rms: Float?) {
    val accent = MaterialTheme.colorScheme.primary
    val back = MaterialTheme.colorScheme.outlineVariant
    val ink = LocalContentColor.current
    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Quiet(name, Modifier.width(42.dp))
        Canvas(Modifier.weight(1f).height(12.dp)) {
            fun x(db: Float) = size.width * ((db + 60) / 60).coerceIn(0f, 1f)
            drawRoundRect(back, cornerRadius = CornerRadius(4.dp.toPx()))
            if (rms != null) drawRoundRect(accent, size = Size(x(rms), size.height), cornerRadius = CornerRadius(4.dp.toPx()))
            if (peak != null) drawLine(ink, Offset(x(peak), 0f), Offset(x(peak), size.height), 2.dp.toPx())
        }
        Quiet(peak?.let { "%.1f dB".format(it) } ?: "–", Modifier.width(66.dp).padding(start = 8.dp))
    }
}

// ---- Queue ----

@Composable
fun QueueScreen(close: () -> Unit) {
    val queue = Player.queue
    val state = rememberLazyListState(maxOf(0, queue.indexOf(Player.current)))
    Column {
        Header("Queue", close)
        Column(Modifier.padding(horizontal = 24.dp)) {
            SwitchRow("Bee Flow", "Adds songs that go well with the one you play", Prefs.flow) { Prefs.flow = it; if (it) Player.extend() }
            if (Prefs.flow && queue.any { it.key in Player.flowKeys }) Pill("Pick others", icon = Icons.Rounded.AutoAwesome) { Player.pickAgain() }
            Spacer(Modifier.height(8.dp))
        }
        LazyColumn(state = state, contentPadding = PaddingValues(bottom = 30.dp)) {
            itemsIndexed(queue) { _, song ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        SongRow(song, queue, clock(song.durationMs), about = if (song.key in Player.flowKeys) "${song.artist}  ·  ${Moods.reason(Player.current?.takeIf { it != song }, song)}" else null)
                    }
                    if (song != Player.current) IconButton({ Player.removeFromQueue(song) }) {
                        Icon(Icons.Rounded.Close, "Remove", Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                    } else Spacer(Modifier.width(48.dp))
                }
            }
        }
    }
}

@Composable
private fun SleepDialog(close: () -> Unit) {
    var minutes by remember { mutableFloatStateOf(30f) }
    AlertDialog(close, title = { Text("Sleep timer") }, text = {
        Column {
            val left = ((Player.sleepAt - android.os.SystemClock.elapsedRealtime()) / 60_000).coerceAtLeast(0)
            Quiet(when { Player.sleepAfterSong -> "Stops after this song"; Player.sleepAt > 0 -> "Stops in about ${left + 1} min"; else -> "Music fades out over the last 20 seconds." })
            Text("${minutes.toInt()} minutes", Modifier.padding(top = 14.dp), style = MaterialTheme.typography.headlineSmall)
            Slider(minutes, { minutes = it }, valueRange = 5f..180f, steps = 34)
            TextButton({ Player.sleepAfterThisSong(); close() }) { Text("Stop after this song") }
            if (Player.sleepAt > 0 || Player.sleepAfterSong) TextButton({ Player.sleepIn(0); close() }) { Text("Turn off") }
        }
    }, confirmButton = { TextButton({ Player.sleepIn(minutes.toInt()); close() }) { Text("Start") } },
        dismissButton = { TextButton(close) { Text("Cancel") } })
}

// ---- Lyrics ----

@Composable
fun LyricsScreen(close: () -> Unit) {
    // Stays on one song while lines are being chosen, even when the next song starts.
    var held by remember { mutableStateOf<Song?>(null) }
    val song = held ?: Player.current ?: return
    val context = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    var lyrics by remember(song.key) { mutableStateOf<Lyrics?>(null) }
    var state by remember(song.key) { mutableStateOf("Finding lyrics…") }
    var offset by remember(song.key) { mutableLongStateOf(LyricsFinder.offset(context, song)) }
    var options by remember { mutableStateOf(false) }
    val meanings = remember(song.key, version) { mutableStateMapOf<Int, String>() }
    var translating by remember(song.key) { mutableStateOf("") }
    var target by remember { mutableStateOf(song) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            LyricsFinder.choose(context, target, uri); version++
        }
    }
    LaunchedEffect(song.key, version, Prefs.onlineLyrics) {
        try {
            lyrics = LyricsFinder.find(context, song)
            state = if (lyrics == null) "No lyrics found for this song." else ""
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { state = "Could not reach the lyrics service. Check your connection." }
    }
    val found = lyrics
    val english = found?.script != null && (found.script != Script.Malayalam || Prefs.englishForMalayalam)
    val letters = remember(found, english, Prefs.englishLetters) {
        if (english && Prefs.englishLetters) found!!.lines.map { runCatching { English.letters(it.text) }.getOrNull() } else null
    }
    LaunchedEffect(found, english, Prefs.englishMeaning) {
        meanings.clear(); translating = ""
        val script = found?.script
        if (script != null && english && Prefs.englishMeaning && English.canTranslate(script)) {
            translating = "Getting English from ${script.label}…"
            translating = try { English.meaning(found.lines.map { it.text }, script) { i, t -> meanings[i] = t }; "" }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { "English meaning needs one download of the ${script.label} dictionary. Check your connection." }
        }
    }
    val position = rememberPosition(100) + offset
    val active = if (found?.synced == true && song == Player.current) found.lines.indexOfLast { it.timeMs <= position } else -1
    val list = rememberLazyListState()
    val chosen = remember(song.key, version) { mutableStateListOf<Int>() }
    var share by remember(song.key) { mutableStateOf<List<CardLine>?>(null) }
    BackHandler(chosen.isNotEmpty()) { chosen.clear() }
    LaunchedEffect(chosen.isEmpty(), share == null) { held = if (chosen.isNotEmpty() || share != null) song else null }
    LaunchedEffect(active) { if (chosen.isEmpty() && active >= 0 && !list.isScrollInProgress) list.animateScrollToItem(active, -list.layoutInfo.viewportSize.height / 3) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassButton(Icons.Rounded.KeyboardArrowDown, "Close", click = close)
            Cover(song, Modifier.padding(start = 12.dp).size(44.dp))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                Quiet(translating.ifEmpty { found?.let { "${it.from}${if (it.synced) "" else ", not timed"}" } ?: song.artist }, maxLines = 2)
            }
            if (found != null) { GlassButton(Icons.Rounded.IosShare, "Share lyrics") {
                // Starts with the line that is sung now.
                if (chosen.isEmpty()) chosen += (if (active >= 0 && found.lines[active].text.isNotBlank()) active else found.lines.indexOfFirst { it.text.isNotBlank() }).coerceAtLeast(0)
            }; Spacer(Modifier.width(8.dp)) }
            GlassButton(Icons.Rounded.Tune, "Lyrics options") { options = true }
        }
        if (found == null) Column(Modifier.weight(1f).fillMaxWidth().padding(28.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text(state, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(14.dp))
            Pill("Choose a lyrics file (.lrc)") { target = song; pick.launch(arrayOf("*/*")) }
        } else LazyColumn(Modifier.weight(1f).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
            drawContent()
            // Lines fade in and out at the edges.
            drawRect(Brush.verticalGradient(0f to Color.Transparent, .14f to Color.Black, .8f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
        }, list, PaddingValues(vertical = 120.dp)) {
            itemsIndexed(found.lines) { i, line ->
                val latin = letters?.getOrNull(i)?.takeIf { it.isNotBlank() }?.replaceFirstChar { it.uppercase() }
                // English letters lead, so anyone can sing along. Malayalam stays first in Malayalam.
                val lead = latin != null && found.script != Script.Malayalam
                fun choose() {
                    if (line.text.isBlank()) return
                    if (i in chosen) chosen.remove(i) else if (chosen.size < 5) chosen += i
                    else android.widget.Toast.makeText(context, "A card holds up to 5 lines", android.widget.Toast.LENGTH_SHORT).show()
                }
                LyricLine(if (lead) latin!! else line.text, if (lead) line.text else latin, meanings[i], if (chosen.isNotEmpty() || active < 0 && !found.synced) 0 else abs(i - active), i in chosen, { choose() }) {
                    if (chosen.isNotEmpty()) choose() else if (found.synced) Player.seek(line.timeMs - offset)
                }
            }
        }
        if (found != null && chosen.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).glass(CircleShape).padding(8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Quiet(if (chosen.size == 1) "1 line. Tap more to add them" else "${chosen.size} lines", Modifier.weight(1f).padding(start = 10.dp))
            Pill("Cancel") { chosen.clear() }
            Pill("Make card", true, Icons.Rounded.IosShare) {
                share = chosen.sorted().map { i ->
                    val latin = letters?.getOrNull(i)?.takeIf { it.isNotBlank() }?.replaceFirstChar { it.uppercase() }
                    val lead = latin != null && found.script != Script.Malayalam
                    CardLine(if (lead) latin!! else found.lines[i].text, if (lead) found.lines[i].text else latin, meanings[i])
                }
            }
        }
        share?.let { ShareCard(song, it) { share = null; chosen.clear() } }
        Row(Modifier.fillMaxWidth().padding(8.dp), Arrangement.Center, Alignment.CenterVertically) {
            IconButton({ Player.skip(-1) }) { Icon(Icons.Rounded.SkipPrevious, "Previous", Modifier.size(32.dp)) }
            PlayButton(60.dp)
            IconButton({ Player.skip(1) }) { Icon(Icons.Rounded.SkipNext, "Next", Modifier.size(32.dp)) }
        }
    }
    if (options) AlertDialog({ options = false }, title = { Text("Lyrics") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Timing"); Quiet(if (offset == 0L) "As written" else "%+.1f s".format(offset / 1000.0)) }
                IconButton({ offset -= 200; LyricsFinder.setOffset(context, song, offset) }) { Icon(Icons.Rounded.Remove, "Later") }
                IconButton({ offset += 200; LyricsFinder.setOffset(context, song, offset) }) { Icon(Icons.Rounded.Add, "Earlier") }
            }
            SwitchRow("English letters", "Large, above the original words, for Indian languages other than Malayalam", Prefs.englishLetters) { Prefs.englishLetters = it }
            SwitchRow("English meaning", "Translated on this phone", Prefs.englishMeaning) { Prefs.englishMeaning = it }
            SwitchRow("English letters for Malayalam too", "", Prefs.englishForMalayalam) { Prefs.englishForMalayalam = it }
            SwitchRow("Find lyrics online", "Sends the song's title, artist, album and length to LRCLIB", Prefs.onlineLyrics) { Prefs.onlineLyrics = it }
            TextButton({ options = false; target = song; pick.launch(arrayOf("*/*")) }) { Text("Choose a lyrics file (.lrc)") }
            if (LyricsFinder.chosen(context, song) != null) TextButton({ LyricsFinder.choose(context, song, null); version++; options = false }) { Text("Stop using my file") }
        }
    }, confirmButton = { TextButton({ options = false }) { Text("Done") } })
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LyricLine(text: String, second: String?, meaning: String?, away: Int, chosen: Boolean, long: () -> Unit, click: () -> Unit) {
    val here = away == 0
    val fade by animateFloatAsState(when { here -> 1f; away == 1 -> .55f; away <= 3 -> .38f; else -> .25f }, tween(400), label = "fade")
    val grow by animateFloatAsState(if (here) 1f else .92f, spring(stiffness = 200f), label = "grow")
    val soft by animateDpAsState(if (away <= 1) 0.dp else minOf(away, 4).dp * .6f, tween(400), label = "blur")
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(20.dp)).background(if (chosen) MaterialTheme.colorScheme.primary.copy(.22f) else Color.Transparent)
        .combinedClickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null, onLongClick = long, onClick = click)
        .padding(horizontal = 18.dp, vertical = 11.dp).graphicsLayer { alpha = fade; scaleX = grow; scaleY = grow; transformOrigin = TransformOrigin(0f, .5f) }
        .then(if (soft > .1.dp) Modifier.blur(soft, BlurredEdgeTreatment.Unbounded) else Modifier)) {
        Text(text.ifEmpty { "♪" }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        if (!second.isNullOrBlank()) Text(second, Modifier.padding(top = 3.dp), MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
        if (!meaning.isNullOrBlank()) Text(meaning, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyLarge)
    }
}
