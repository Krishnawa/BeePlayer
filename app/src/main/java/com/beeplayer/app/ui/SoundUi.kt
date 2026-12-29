package com.beeplayer.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
    var saving by remember { mutableStateOf(false) }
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
                Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                    factoryPresets.forEach { (n, p) -> Pill(n, Sound.presetName == n && !Sound.edited) { Sound.load(n, p) } }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Pill("Save as preset", icon = Icons.Rounded.Add) { saving = true }
                    Sound.custom.forEach { (n, p) ->
                        Pill(n, Sound.presetName == n && !Sound.edited) { Sound.load(n, p) }
                        if (Sound.presetName == n) IconButton({ Sound.deletePreset(n) }) { Icon(Icons.Rounded.Delete, "Delete $n") }
                    }
                }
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
                    Control("Warmth", s.warmth * 100, 0f..100f, "%.0f%%", "Gentle harmonics, like a tube amplifier") { Sound.change(Sound.settings.copy(warmth = it / 100)) }
                }
                GlassCard {
                    Text("Space", style = MaterialTheme.typography.titleMedium)
                    Control("Stereo width", s.width * 100, 0f..200f, "%.0f%%", "100% is as recorded") { Sound.change(Sound.settings.copy(width = it / 100)) }
                    Control("Crossfeed", s.crossfeed * 100, 0f..100f, "%.0f%%", "Makes headphones feel more like speakers") { Sound.change(Sound.settings.copy(crossfeed = it / 100)) }
                    Control("Balance", s.balance * 100, -100f..100f, if (abs(s.balance) < .01f) "Centre" else if (s.balance < 0) "Left %.0f".format(-s.balance * 100) else "Right %.0f".format(s.balance * 100)) {
                        Sound.change(Sound.settings.copy(balance = if (abs(it) < 4) 0f else it / 100))
                    }
                }
                LoFiCard(s)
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
    if (saving) {
        var name by remember { mutableStateOf("") }
        AlertDialog({ saving = false }, title = { Text("Save preset") },
            text = { OutlinedTextField(name, { name = it.take(30) }, label = { Text("Name") }, singleLine = true) },
            confirmButton = { TextButton({ Sound.savePreset(name); saving = false }, enabled = name.isNotBlank() && factoryPresets.none { it.first.equals(name.trim(), true) }) { Text("Save") } },
            dismissButton = { TextButton({ saving = false }) { Text("Cancel") } })
    }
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
            Control("Beats", v.beats * 100, 0f..100f, "%.0f%%", "Soft drums in time with the song. They join in once its beat is found") { set(v.copy(beats = it / 100)) }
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
