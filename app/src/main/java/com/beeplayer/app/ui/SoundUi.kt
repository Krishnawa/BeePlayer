package com.beeplayer.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.beeplayer.app.Player
import com.beeplayer.app.Sound
import com.beeplayer.app.engine.*
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

private fun hz(f: Float) = if (f >= 1000) "${"%.1f".format(f / 1000).removeSuffix(".0")}k" else "${f.roundToInt()}"

@Composable
fun SoundScreen(close: () -> Unit) {
    val s = Sound.settings
    var band by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassButton(Icons.Rounded.KeyboardArrowDown, "Close", click = close)
            Text("Sound", Modifier.weight(1f).padding(horizontal = 14.dp), style = MaterialTheme.typography.headlineSmall)
            ModeSwitch()
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp, 6.dp, 16.dp, 30.dp), Arrangement.spacedBy(14.dp)) {
            AnimatedVisibility(Sound.pure) {
                GlassCard {
                    Text("BeePure is on", style = MaterialTheme.typography.titleMedium)
                    Quiet("Songs play exactly as recorded, so these controls are resting. Switch to BeeRich to use them. Changing the mode pauses the music: check your volume before you press play.", Modifier.padding(top = 4.dp))
                }
            }
            Column(Modifier.alpha(if (Sound.pure) .45f else 1f), Arrangement.spacedBy(14.dp)) {
                PresetCard()
                MagicCard(s)
                GlassCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Equalizer", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        if (Sound.edited) Quiet("${Sound.presetName}, changed")
                        TextButton({ Sound.change(s.copy(bands = SoundSettings.defaultBands())) }) { Text("Reset") }
                    }
                    Curve(s, band, Modifier.fillMaxWidth().height(130.dp))
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.SpaceBetween) {
                        s.bands.forEachIndexed { i, b ->
                            Fader(b, i == band, { band = i }) { g -> Sound.change(s.copy(bands = s.bands.toMutableList().also { it[i] = b.copy(gain = g) })) }
                        }
                    }
                    s.bands.getOrNull(band)?.let { b -> BandEditor(band, b) { n -> Sound.change(Sound.settings.copy(bands = Sound.settings.bands.toMutableList().also { it[band] = n })) } }
                }
                GlassCard {
                    Text("Tone", style = MaterialTheme.typography.titleMedium)
                    Control("Bass", s.bass, -12f..12f, "%+.1f dB") { Sound.change(Sound.settings.copy(bass = it)) }
                    Control("Bass reaches up to", s.bassFreq, 40f..250f, "%.0f Hz") { Sound.change(Sound.settings.copy(bassFreq = it)) }
                    Control("Treble", s.treble, -12f..12f, "%+.1f dB") { Sound.change(Sound.settings.copy(treble = it)) }
                    Control("Treble starts at", s.trebleFreq, 3000f..14000f, "%.0f Hz") { Sound.change(Sound.settings.copy(trebleFreq = it)) }
                    Control("Warmth", s.warmth * 100, 0f..100f, "%.0f%%", "Gentle harmonics, a light touch of tube sound") { Sound.change(Sound.settings.copy(warmth = it / 100)) }
                }
                TubeCard(s)
                GlassCard {
                    Text("Space", style = MaterialTheme.typography.titleMedium)
                    Control("Stereo width", s.width * 100, 0f..200f, "%.0f%%", "100% is as recorded") { Sound.change(Sound.settings.copy(width = it / 100)) }
                    Control("Crossfeed", s.crossfeed * 100, 0f..100f, "%.0f%%", "Makes headphones feel more like speakers") { Sound.change(Sound.settings.copy(crossfeed = it / 100)) }
                    Control("Balance", s.balance * 100, -100f..100f, if (abs(s.balance) < .01f) "Centre" else if (s.balance < 0) "Left %.0f".format(-s.balance * 100) else "Right %.0f".format(s.balance * 100)) {
                        Sound.change(Sound.settings.copy(balance = if (abs(it) < 4) 0f else it / 100))
                    }
                }
                LoFiCard(s)
                NatureCard(s)
                GlassCard {
                    Text("Volume and safety", style = MaterialTheme.typography.titleMedium)
                    Control("Volume before output", s.preamp, -24f..12f, "%+.1f dB") { Sound.change(Sound.settings.copy(preamp = it)) }
                    SwitchRow("Automatic headroom", "Lowers the volume by as much as the tone controls raise it", s.autoHeadroom) { Sound.change(s.copy(autoHeadroom = it)) }
                    SwitchRow("Limiter", "Stops loud peaks from distorting", s.limiter) { Sound.change(s.copy(limiter = it)) }
                    SwitchRow("Even volume between songs", "Uses ReplayGain when a FLAC file has it", s.replayGain) { Sound.change(s.copy(replayGain = it)) }
                }
            }
        }
    }
}

/** Choose, change, copy, rename and remove presets. */
@Composable
private fun PresetCard() {
    val name = Sound.presetName
    var ask by remember { mutableStateOf<String?>(null) }       // "new" or "rename"
    var removing by remember { mutableStateOf(false) }
    val mine = !Sound.builtIn(name) && Sound.presets.any { it.first == name }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val row = androidx.compose.foundation.lazy.rememberLazyListState()
        val all = Sound.presets
        // Keeps the chosen preset in view.
        LaunchedEffect(name) { all.indexOfFirst { it.first == name }.takeIf { i -> i >= 0 && row.layoutInfo.visibleItemsInfo.none { it.index == i && it.offset >= 0 && it.offset + it.size <= row.layoutInfo.viewportEndOffset } }?.let { row.animateScrollToItem(it) } }
        androidx.compose.foundation.lazy.LazyRow(state = row, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(all.size, { all[it].first }) { i -> val (n, p) = all[i]; Pill(if (Sound.changedBuiltIn(n)) "$n *" else n, name == n) { Sound.load(n, p) } }
        }
        GlassCard(padding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.titleMedium)
                    Quiet(if (Sound.edited) "Changed, not saved yet" else if (Sound.changedBuiltIn(name)) "Your version of a built-in preset" else if (mine) "Your preset" else "Built-in preset")
                }
                if (Sound.edited) Pill("Save", true, Icons.Rounded.Check) { Sound.savePreset(name) }
            }
            Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                if (Sound.edited) Pill("Undo", icon = Icons.AutoMirrored.Rounded.Undo) { Sound.presets.firstOrNull { it.first == name }?.let { Sound.load(it.first, it.second) } }
                Pill("Duplicate", icon = Icons.Rounded.ContentCopy) { Sound.savePreset(Sound.freeName(name)) }
                Pill("Save as new", icon = Icons.Rounded.Add) { ask = "new" }
                if (mine) Pill("Rename", icon = Icons.Rounded.Edit) { ask = "rename" }
                if (mine) Pill("Delete", icon = Icons.Rounded.Delete) { removing = true }
                if (Sound.changedBuiltIn(name)) Pill("Use the original", icon = Icons.Rounded.Restore) { Sound.deletePreset(name) }
            }
        }
    }
    ask?.let { what ->
        var text by remember { mutableStateOf(if (what == "rename") name else "") }
        AlertDialog({ ask = null }, title = { Text(if (what == "rename") "Rename preset" else "Save as a new preset") },
            text = { OutlinedTextField(text, { text = it.take(24) }, label = { Text("Name") }, singleLine = true) },
            confirmButton = { TextButton({ if (what == "rename") Sound.rename(name, text) else Sound.savePreset(text); ask = null }, enabled = text.isNotBlank() && (Sound.presets.none { it.first == text.trim() })) { Text("Save") } },
            dismissButton = { TextButton({ ask = null }) { Text("Cancel") } })
    }
    if (removing) AlertDialog({ removing = false }, title = { Text("Delete $name?") }, text = { Text("This can't be undone.") },
        confirmButton = { TextButton({ removing = false; Sound.deletePreset(name); factoryPresets[0].let { Sound.load(it.first, it.second) } }) { Text("Delete") } }, dismissButton = { TextButton({ removing = false }) { Text("Cancel") } })
}

/** 3D sound, faint details and automatic volume. */
@Composable
private fun MagicCard(s: SoundSettings) = GlassCard {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f).padding(start = 12.dp)) { Text("Bee Magic", style = MaterialTheme.typography.titleMedium); Quiet("Listens to the song and brings it to life") }
        val on = s.space > 0 || s.detail > 0 || s.autoLevel
        Switch(on, { Sound.change(Sound.settings.copy(space = if (it) .6f else 0f, detail = if (it) .55f else 0f, autoLevel = it)) })
    }
    Control("3D sound", s.space * 100, 0f..100f, "%.0f%%", "Puts the music around you and keeps the voice in front. Best with headphones") { Sound.change(Sound.settings.copy(space = it / 100)) }
    Control("Hidden details", s.detail * 100, 0f..100f, "%.0f%%", "Raises faint instruments and soft endings, and leaves loud sounds alone") { Sound.change(Sound.settings.copy(detail = it / 100)) }
    var boost by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) { while (true) { boost = Player.boostDb(); kotlinx.coroutines.delay(500) } }
    SwitchRow("Automatic volume", if (s.autoLevel && !Sound.pure && Player.playing) "This song: ${"%+.1f".format(boost)} dB" else "Makes quiet songs louder and very loud songs softer", s.autoLevel) { Sound.change(Sound.settings.copy(autoLevel = it)) }
}

@Composable
private fun TubeCard(s: SoundSettings) = GlassCard {
    SwitchRow("Tube amplifier", "Plays the song through a model of a real tube amplifier", s.tube > 0) { Sound.change(Sound.settings.copy(tube = if (it) .6f else 0f)) }
    AnimatedVisibility(s.tube > 0) {
        Column {
            Control("Drive", s.tube * 100, 1f..100f, "%.0f%%", "Higher works the tubes harder: warmer, thicker and softer on peaks") { Sound.change(Sound.settings.copy(tube = it / 100)) }
            Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { TubeKind.entries.forEach { k -> Pill(k.label, s.tubeKind == k) { Sound.change(Sound.settings.copy(tubeKind = k)) } } }
            Quiet(s.tubeKind.about, Modifier.padding(top = 8.dp))
        }
    }
}

private fun natureIcon(n: Nature) = when (n) {
    Nature.Rain -> Icons.Rounded.WaterDrop; Nature.Thunder -> Icons.Rounded.Thunderstorm; Nature.Wind -> Icons.Rounded.Air; Nature.Stream -> Icons.Rounded.Waves
    Nature.Sea -> Icons.Rounded.Sailing; Nature.Fire -> Icons.Rounded.LocalFireDepartment; Nature.Night -> Icons.Rounded.NightsStay; Nature.Birds -> Icons.Rounded.FlutterDash
    Nature.White -> Icons.Rounded.Grain; Nature.Pink -> Icons.Rounded.BlurOn; Nature.Brown -> Icons.Rounded.Lens
}

/** Background sounds. Tap one to turn it on, then set how strong it is. */
@Composable
private fun NatureCard(s: SoundSettings) = GlassCard {
    fun set(n: Nature, v: Float?) = Sound.change(Sound.settings.copy(nature = Sound.settings.nature.toMutableMap().also { if (v == null) it.remove(n) else it[n] = v }))
    Text("Nature and noise", style = MaterialTheme.typography.titleMedium)
    Quiet("Mix them with any song. They stop when the music stops.")
    Nature.entries.chunked(4).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(top = 14.dp)) {
            row.forEach { n ->
                val on = n in s.nature
                val back by androidx.compose.animation.animateColorAsState(if (on) MaterialTheme.colorScheme.primary else LocalContentColor.current.copy(.09f), label = "nature")
                Column(Modifier.weight(1f).bouncy(n.label) { set(n, if (on) null else .5f) }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(52.dp).clip(RoundedCornerShape(if (on) 18.dp else 26.dp)).background(back), Alignment.Center) {
                        Icon(natureIcon(n), null, tint = if (on) MaterialTheme.colorScheme.onPrimary else LocalContentColor.current)
                    }
                    Text(n.label, Modifier.padding(top = 5.dp), style = MaterialTheme.typography.labelSmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 2)
                }
            }
            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    Nature.entries.filter { it in s.nature }.forEach { n -> Control(n.label, s.nature[n]!! * 100, 1f..100f, "%.0f%%") { set(n, it / 100) } }
}

@Composable
private fun LoFiCard(s: SoundSettings) = GlassCard {
    val l = s.lofi
    fun set(n: LoFi) = Sound.change(Sound.settings.copy(lofi = n))
    SwitchRow("Lo-fi", "Turns any song into lo-fi while it plays", l != null) { Sound.change(s.copy(lofi = if (it) LoFi() else null)) }
    AnimatedVisibility(l != null) {
        val v = l ?: LoFi()
        Column {
            Control("Slow", v.speed * 100, 70f..100f, "%.0f%% speed") { set(v.copy(speed = if (it > 99.4f) 1f else it / 100)) }
            Control("Soften", v.soften * 100, 0f..100f, "%.0f%%") { set(v.copy(soften = it / 100)) }
            Control("Wobble", v.wobble * 100, 0f..100f, "%.0f%%") { set(v.copy(wobble = it / 100)) }
            Control("Dust", v.dust * 100, 0f..100f, "%.0f%%") { set(v.copy(dust = it / 100)) }
            Control("Room", v.room * 100, 0f..100f, "%.0f%%") { set(v.copy(room = it / 100)) }
            Control("Beats", v.beats * 100, 0f..100f, "%.0f%%", "Drums in time with the song. They join in once its beat is found") { set(v.copy(beats = it / 100)) }
            AnimatedVisibility(v.beats > 0) {
                Column {
                    Quiet("Drum beat", Modifier.padding(top = 10.dp))
                    Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { Groove.entries.forEach { g -> Pill(g.label, v.groove == g) { set(v.copy(groove = g)) } } }
                    Quiet("Drum sound", Modifier.padding(top = 10.dp))
                    Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { Kit.entries.forEach { k -> Pill(k.label, v.kit == k) { set(v.copy(kit = k)) } } }
                    Control("Swing", v.swing * 100, 0f..100f, "%.0f%%", "How late the off-beats come") { set(v.copy(swing = it / 100)) }
                    SwitchRow("Drum fills", "A small roll every eight bars", v.fills) { set(v.copy(fills = it)) }
                }
            }
        }
    }
}

@Composable
private fun Control(name: String, value: Float, range: ClosedFloatingPointRange<Float>, format: String, about: String = "", change: (Float) -> Unit) =
    Column(Modifier.padding(top = 10.dp)) {
        Row { Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(if ('%' in format) format.format(value) else format, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge) }
        if (about.isNotEmpty()) Quiet(about)
        Slider(value.coerceIn(range), change, Modifier.height(34.dp), valueRange = range)
    }

/** Drawn from the same filters that process the sound. */
@Composable
private fun Curve(s: SoundSettings, band: Int, modifier: Modifier) {
    val points = remember(s.bands, s.bass, s.bassFreq, s.treble, s.trebleFreq) { toneCurve(s) }
    val accent = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val ink = LocalContentColor.current
    Canvas(modifier) {
        val most = maxOf(12f, points.maxOf { abs(it) } * 1.1f)
        fun y(db: Float) = size.height / 2 * (1 - db / most)
        for (db in listOf(-most / 2, 0f, most / 2)) drawLine(grid, Offset(0f, y(db)), Offset(size.width, y(db)), (if (db == 0f) 1.5f else 1f).dp.toPx())
        val p = Path()
        points.forEachIndexed { i, v -> val x = size.width * i / (points.size - 1); if (i == 0) p.moveTo(x, y(v)) else p.lineTo(x, y(v)) }
        drawPath(p, accent, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        s.bands.getOrNull(band)?.let { b ->
            val t = (ln(b.freq / 20f) / ln(1000f)).coerceIn(0f, 1f)
            val at = Offset(size.width * t, y(points[(t * (points.size - 1)).roundToInt()]))
            drawCircle(ink, 6.dp.toPx(), at); drawCircle(accent, 4.dp.toPx(), at)
        }
        p.lineTo(size.width, size.height / 2); p.lineTo(0f, size.height / 2); p.close()
        drawPath(p, accent.copy(alpha = .16f))
    }
}

@Composable
private fun RowScope.Fader(b: Band, selected: Boolean, select: () -> Unit, change: (Float) -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.outlineVariant
    val ink = LocalContentColor.current
    val send by rememberUpdatedState(change)
    val pick by rememberUpdatedState(select)
    Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if (selected) accent.copy(.14f) else Color.Transparent).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text("%+.0f".format(b.gain).let { if (it == "-0" || it == "+0") "0" else it }, style = MaterialTheme.typography.labelSmall)
        Canvas(Modifier.fillMaxWidth().height(150.dp).padding(vertical = 8.dp).pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                pick()
                fun set(y: Float) = send((12 - 24 * (y / size.height).coerceIn(0f, 1f)).let { if (abs(it) < .5f) 0f else (it * 10).roundToInt() / 10f })
                var moved = false
                verticalDrag(down.id) { moved = true; set(it.position.y); it.consume() }
                if (!moved && currentEvent.changes.none { it.isConsumed }) set(down.position.y)
            }
        }) {
            val x = size.width / 2
            val y = size.height * (12 - b.gain) / 24
            drawLine(track, Offset(x, 0f), Offset(x, size.height), 4.dp.toPx(), StrokeCap.Round)
            drawLine(accent, Offset(x, size.height / 2), Offset(x, y), 4.dp.toPx(), StrokeCap.Round)
            drawCircle(if (b.on) accent else track, 8.dp.toPx(), Offset(x, y)); drawCircle(ink, 3.dp.toPx(), Offset(x, y))
        }
        Text(hz(b.freq), style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

@Composable
private fun BandEditor(index: Int, b: Band, change: (Band) -> Unit) {
    var types by remember { mutableStateOf(false) }
    Column(Modifier.padding(top = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Band ${index + 1}", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Box {
                Pill(b.type.label) { types = true }
                DropdownMenu(types, { types = false }) { BandType.entries.forEach { t -> DropdownMenuItem({ Text(t.label) }, { change(b.copy(type = t)); types = false }) } }
            }
            Switch(b.on, { change(b.copy(on = it)) }, Modifier.padding(start = 10.dp))
        }
        // Frequency moves on a musical scale: each step sounds equally large.
        Row(Modifier.padding(top = 8.dp)) { Text("Frequency", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text("${hz(b.freq)} Hz", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge) }
        Slider((ln(b.freq / 20f) / ln(1000f)).coerceIn(0f, 1f), { change(b.copy(freq = 20f * 1000f.pow(it))) }, Modifier.height(34.dp))
        Control("Gain", b.gain, -12f..12f, "%+.1f dB") { change(b.copy(gain = (it * 10).roundToInt() / 10f)) }
        Control("Focus (Q)", b.q, .3f..8f, "%.2f", "Higher touches a narrower range") { change(b.copy(q = it)) }
    }
}
