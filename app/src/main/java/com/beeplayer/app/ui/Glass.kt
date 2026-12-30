package com.beeplayer.app.ui

import android.graphics.Bitmap
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.view.HapticFeedbackConstants
import android.widget.ImageView
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.beeplayer.app.Covers
import com.beeplayer.app.Player
import com.beeplayer.app.Prefs
import com.beeplayer.app.Song

val Honey = Color(0xFFFFC24B)

/** Colours that the material scheme has no name for. */
data class BeeColors(val dark: Boolean, val glassTop: Color, val glassLow: Color, val edgeTop: Color, val edgeLow: Color, val base: Color)
val LocalBee = staticCompositionLocalOf { BeeColors(true, Color.White, Color.White, Color.White, Color.White, Color.Black) }

@Composable
fun BeeTheme(theme: String, accent: Color, content: @Composable () -> Unit) {
    val dark = theme == "Dark" || theme == "AMOLED" || theme == "System" && isSystemInDarkTheme()
    val base = when { theme == "AMOLED" -> Color.Black; dark -> Color(0xFF0B0A08); else -> Color(0xFFF6F2EA) }
    val tint by animateColorAsState(if (dark) accent else accent.darkerForLight(), tween(900), label = "accent")
    val ink = if (dark) Color(0xFFF6F1E7) else Color(0xFF1D1A14)
    val soft = if (dark) Color(0xFFB9B2A4) else Color(0xFF615A4C)
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = tint, onPrimary = if (dark) Color(0xFF17120A) else Color.White,
        secondaryContainer = tint.copy(alpha = .22f), onSecondaryContainer = ink,
        background = base, onBackground = ink, surface = base, onSurface = ink, onSurfaceVariant = soft,
        surfaceVariant = ink.copy(alpha = .12f), outline = ink.copy(alpha = .28f), outlineVariant = ink.copy(alpha = .12f),
        surfaceContainer = if (dark) Color(0xFF1B1813) else Color(0xFFFFFCF5),
        surfaceContainerHigh = if (dark) Color(0xFF211D17) else Color(0xFFFFFCF5),
        surfaceContainerHighest = ink.copy(alpha = .14f))
    val bee = if (dark) BeeColors(true, Color.White.copy(.13f), Color.White.copy(.05f), Color.White.copy(.28f), Color.White.copy(.05f), base)
        else BeeColors(false, Color.White.copy(.72f), Color.White.copy(.42f), Color.White.copy(.95f), Color.Black.copy(.07f), base)
    val t = Typography()
    MaterialTheme(scheme, typography = t.copy(
        headlineLarge = t.headlineLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-.6).sp),
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-.3).sp),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold))) {
        CompositionLocalProvider(LocalBee provides bee, LocalContentColor provides ink, content = content)
    }
}

private fun Color.darkerForLight(): Color {
    val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(toArgb(), it) }
    return Color.hsv(hsv[0], maxOf(.75f, hsv[1]).coerceAtMost(1f), .5f)
}

/** Accent colours to choose from. The first follows the cover. */
val Accents = listOf("Cover" to null, "Honey" to Honey, "Coral" to Color(0xFFFF8A73), "Rose" to Color(0xFFFF8FB8), "Violet" to Color(0xFFBFA2FF),
    "Sky" to Color(0xFF7FC4FF), "Mint" to Color(0xFF74E0B4), "Lime" to Color(0xFFCBE86B))

/** Sinks a little under the finger, springs back, and gives a light tap of vibration. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.bouncy(label: String? = null, long: (() -> Unit)? = null, click: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val size by animateFloatAsState(if (down) .88f else 1f, spring(dampingRatio = .45f, stiffness = 700f), label = "press")
    val view = LocalView.current
    fun tick(kind: Int) { if (Prefs.haptics) view.performHapticFeedback(kind) }
    return graphicsLayer { scaleX = size; scaleY = size }.combinedClickable(source, null, onClickLabel = label,
        onLongClick = long?.let { { tick(HapticFeedbackConstants.LONG_PRESS); it() } }) { tick(HapticFeedbackConstants.CONTEXT_CLICK); click() }
}

/** The strongest lively colour in a cover, light enough to read on dark glass. */
fun accentOf(b: Bitmap?): Color {
    if (b == null) return Honey
    val small = Bitmap.createScaledBitmap(b, 24, 24, true)
    val weight = FloatArray(24); val sat = FloatArray(24); val hue = FloatArray(24)
    val hsv = FloatArray(3)
    for (y in 0 until 24) for (x in 0 until 24) {
        android.graphics.Color.colorToHSV(small.getPixel(x, y), hsv)
        val w = hsv[1] * hsv[1] * hsv[2]
        val k = (hsv[0] / 15).toInt() % 24
        weight[k] += w; sat[k] += w * hsv[1]; hue[k] += w * hsv[0]
    }
    val k = weight.indices.maxBy { weight[it] }
    if (weight[k] < 3f) return Honey
    return Color.hsv((hue[k] / weight[k]).coerceIn(0f, 360f), (sat[k] / weight[k]).coerceIn(.3f, .62f), 1f)
}

/** Frosted glass that takes its colour from the blurred cover behind the whole app. */
@Composable
fun Modifier.glass(shape: Shape = RoundedCornerShape(24.dp)): Modifier {
    val c = LocalBee.current
    return clip(shape).background(Brush.verticalGradient(listOf(c.glassTop, c.glassLow)))
        .border(1.dp, Brush.verticalGradient(listOf(c.edgeTop, c.edgeLow)), shape)
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, padding: Dp = 18.dp, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().glass().padding(padding), content = content)

/** Glass that floats over moving content, which shows through blurred. [layer] holds that content. */
@Composable
fun Modifier.frosted(layer: GraphicsLayer, shape: Shape): Modifier {
    val c = LocalBee.current
    var at by remember { mutableStateOf(Offset.Zero) }
    val blurred = rememberGraphicsLayer()
    return onGloballyPositioned { at = it.positionInRoot() }
        .shadow(18.dp, shape, ambientColor = Color.Black.copy(.5f), spotColor = Color.Black.copy(.5f)).clip(shape)
        .drawBehind {
            drawRect(c.base)
            blurred.renderEffect = BlurEffect(60f, 60f, TileMode.Clamp)
            blurred.record { translate(-at.x, -at.y) { drawLayer(layer) } }
            drawLayer(blurred)
            drawRect(c.base.copy(alpha = .35f))
        }
        .background(Brush.verticalGradient(listOf(c.glassTop, c.glassLow)))
        .border(1.dp, Brush.verticalGradient(listOf(c.edgeTop, c.edgeLow)), shape)
}

/** The blurred cover that lights the whole app. Fades from song to song. */
@Composable
fun Backdrop(strong: Boolean) {
    val song = Player.current
    val art = song?.let { rememberCover(it) }
    val c = LocalBee.current
    val accent = MaterialTheme.colorScheme.primary
    val dim by animateFloatAsState(if (strong) (if (c.dark) .42f else .5f) else (if (c.dark) .74f else .72f), tween(700), label = "dim")
    Box(Modifier.fillMaxSize().background(c.base)) {
        Crossfade(art, animationSpec = tween(1200), label = "backdrop") { a ->
            if (a != null) Image(a.asImageBitmap(), null,
                Modifier.fillMaxSize().scale(1.25f).blur(70.dp, BlurredEdgeTreatment.Rectangle), contentScale = ContentScale.Crop)
            else Canvas(Modifier.fillMaxSize()) {
                drawRect(Brush.radialGradient(listOf(accent.copy(.42f), Color.Transparent), Offset(size.width * .1f, size.height * .06f), size.width * .95f))
                drawRect(Brush.radialGradient(listOf(Color(0xFF8A4FD0).copy(.26f), Color.Transparent), Offset(size.width, size.height * .55f), size.width * .9f))
                drawRect(Brush.radialGradient(listOf(accent.copy(.2f), Color.Transparent), Offset(size.width * .2f, size.height), size.width))
            }
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to c.base.copy(dim * .8f), .5f to c.base.copy(dim), 1f to c.base.copy(minOf(1f, dim * 1.3f)))))
    }
}

@Composable
fun rememberCover(song: Song): Bitmap? {
    val context = LocalContext.current
    val version = Covers.version
    val art by produceState(Covers.peek(song), song.key, version) {
        value = Covers.peek(song)
        if (value == null) value = Covers.small(context, song)
    }
    return art
}

@Composable
fun Cover(song: Song, modifier: Modifier, corner: Dp = 12.dp) {
    val art = rememberCover(song)
    val c = LocalBee.current
    Box(modifier.clip(RoundedCornerShape(corner)).background(Brush.linearGradient(listOf(c.glassTop, c.glassLow))), Alignment.Center) {
        if (art != null) Image(art.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Rounded.MusicNote, null, Modifier.fillMaxSize(.4f), tint = MaterialTheme.colorScheme.primary.copy(.7f))
    }
}

/** The large cover. Plays animated covers, and lets still ones drift slowly. */
@Composable
fun LivingCover(song: Song, modifier: Modifier) {
    val context = LocalContext.current
    val version = Covers.version
    val moving by produceState<Drawable?>(null, song.key, version, Prefs.movingCovers) {
        value = null
        if (Prefs.movingCovers) value = Covers.animated(context, song)
    }
    val playing = Player.playing
    if (Prefs.vinyl) { Vinyl(song, modifier, playing); return }
    val size by animateFloatAsState(if (playing) 1f else .9f, spring(dampingRatio = .7f, stiffness = 180f), label = "cover")
    val drift = rememberInfiniteTransition(label = "drift")
    val t by drift.animateFloat(0f, 1f, infiniteRepeatable(tween(16000, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "drift")
    Box(modifier.scale(size).shadow(30.dp, RoundedCornerShape(28.dp), spotColor = MaterialTheme.colorScheme.primary.copy(.6f)).clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        val live = Prefs.movingCovers && playing
        Cover(song, Modifier.fillMaxSize().graphicsLayer {
            if (live) { scaleX = 1.04f + t * .08f; scaleY = scaleX; translationX = (t - .5f) * this.size.width * .03f }
        }, 0.dp)
        val d = moving
        if (d != null) AndroidView({ ImageView(it).apply { scaleType = ImageView.ScaleType.CENTER_CROP } }, Modifier.fillMaxSize()) { v ->
            if (v.drawable !== d) v.setImageDrawable(d)
            (d as? AnimatedImageDrawable)?.let { if (playing) it.start() else it.stop() }
        }
    }
}

/** The cover as a turning record. It speeds up and slows down like a real one. */
@Composable
private fun Vinyl(song: Song, modifier: Modifier, playing: Boolean) {
    var angle by remember { mutableFloatStateOf(0f) }
    val speed by animateFloatAsState(if (playing) 1f else 0f, tween(1400), label = "platter")
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) withFrameNanos { now -> if (last > 0) angle = (angle + speed * 200f * (now - last) / 1e9f) % 360f; last = now }
    }
    Box(modifier.shadow(30.dp, CircleShape, spotColor = MaterialTheme.colorScheme.primary.copy(.6f)).clip(CircleShape).background(Color(0xFF100F0E)), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2
            for (i in 0..22) drawCircle(Color.White.copy(if (i % 5 == 0) .10f else .045f), r * (.64f + i * .0155f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx() * .7f))
            drawCircle(Brush.sweepGradient(listOf(Color.White.copy(.13f), Color.Transparent, Color.Transparent, Color.White.copy(.13f), Color.Transparent, Color.Transparent, Color.White.copy(.13f))), r)
        }
        Box(Modifier.fillMaxSize(.62f).graphicsLayer { rotationZ = angle }.clip(CircleShape)) { Cover(song, Modifier.fillMaxSize(), 0.dp) }
        Box(Modifier.size(16.dp).clip(CircleShape).background(LocalBee.current.base))
    }
}

// ---- Small parts used on every screen ----

@Composable
fun ScreenTitle(text: String, trailing: @Composable RowScope.() -> Unit = {}) =
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.headlineLarge, modifier = Modifier.weight(1f)); trailing()
    }

@Composable
fun Section(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = modifier.padding(horizontal = 20.dp, vertical = 12.dp))

@Composable
fun Quiet(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodySmall, maxLines: Int = Int.MAX_VALUE) =
    Text(text, modifier, MaterialTheme.colorScheme.onSurfaceVariant, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)

@Composable
fun GlassButton(icon: ImageVector, label: String, size: Dp = 46.dp, tint: Color = LocalContentColor.current, click: () -> Unit) =
    Box(Modifier.size(size).bouncy(click = click).glass(CircleShape), Alignment.Center) {
        Icon(icon, label, Modifier.size(size * .5f), tint)
    }

@Composable
fun Pill(text: String, selected: Boolean = false, icon: ImageVector? = null, click: (() -> Unit)? = null) {
    val accent = MaterialTheme.colorScheme.primary
    val back by animateColorAsState(if (selected) accent else Color.Transparent, label = "pill")
    val ink = if (selected) MaterialTheme.colorScheme.onPrimary else LocalContentColor.current
    Row((if (click != null) Modifier.bouncy(click = click) else Modifier).glass(CircleShape).background(back)
        .heightIn(min = 40.dp).padding(horizontal = 16.dp, vertical = 9.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        if (icon != null) Icon(icon, null, Modifier.size(17.dp), ink)
        Text(text, color = ink, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, click: () -> Unit) =
    Button(click, modifier.heightIn(min = 50.dp), enabled, shape = CircleShape) { Text(text) }

@Composable
fun SwitchRow(title: String, about: String, on: Boolean, change: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().clickable { change(!on) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(title); if (about.isNotEmpty()) Quiet(about) }
        val view = LocalView.current
        Switch(on, { if (Prefs.haptics) view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); change(it) })
    }

fun clock(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
