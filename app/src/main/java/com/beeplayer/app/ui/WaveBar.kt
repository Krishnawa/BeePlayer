package com.beeplayer.app.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

/** The place in the song, as a wave that moves while music plays and goes flat when it stops. */
@Composable
fun WaveBar(part: Float, playing: Boolean, modifier: Modifier = Modifier, drag: (Float) -> Unit, done: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val rest = MaterialTheme.colorScheme.outlineVariant
    var held by remember { mutableStateOf(false) }
    val high by animateFloatAsState(if (playing && !held) 1f else 0f, tween(500), label = "wave")
    val knob by animateFloatAsState(if (held) 1f else 0f, spring(dampingRatio = .5f), label = "knob")
    val run = rememberInfiniteTransition(label = "wave")
    val shift by run.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "shift")
    val onDrag by rememberUpdatedState(drag); val onDone by rememberUpdatedState(done)
    Canvas(modifier.fillMaxWidth().height(40.dp).semantics {
        contentDescription = "Place in the song"
        progressBarRangeInfo = ProgressBarRangeInfo(part, 0f..1f)
        setProgress { onDrag(it.coerceIn(0f, 1f)); onDone(); true }
    }.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            held = true
            fun at(x: Float) = onDrag((x / size.width).coerceIn(0f, 1f))
            at(down.position.x); down.consume()
            horizontalDrag(down.id) { at(it.position.x); it.consume() }
            held = false; onDone()
        }
    }) {
        val y = size.height / 2; val x = size.width * part.coerceIn(0f, 1f)
        val gap = 9.dp.toPx(); val wide = 4.5.dp.toPx(); val wave = 30.dp.toPx(); val tall = 4.dp.toPx() * high
        if (x + gap < size.width) drawLine(rest, Offset(x + gap, y), Offset(size.width, y), wide, StrokeCap.Round)
        val p = Path()
        var i = 0f
        while (i <= maxOf(0f, x - gap)) {
            val v = y + sin(i / wave * 2 * PI.toFloat() - shift) * tall * minOf(1f, i / wave)
            if (i == 0f) p.moveTo(0f, v) else p.lineTo(i, v); i += 3f
        }
        drawPath(p, accent, style = Stroke(wide, cap = StrokeCap.Round))
        val h = (13 + 6 * knob).dp.toPx()
        drawLine(accent, Offset(x.coerceIn(3f, size.width - 3f), y - h), Offset(x.coerceIn(3f, size.width - 3f), y + h), 5.dp.toPx(), StrokeCap.Round)
    }
}
