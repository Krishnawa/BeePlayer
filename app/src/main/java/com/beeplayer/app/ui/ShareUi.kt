package com.beeplayer.app.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.Paint
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.beeplayer.app.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** One lyric line in up to three forms. */
data class CardLine(val lead: String, val second: String?, val meaning: String?)

enum class CardLook(val label: String) { Cover("Cover"), Glow("Glow"), Night("Night"), Paper("Paper") }

/** Draws the card. 1080 by 1920 fits a WhatsApp status and an Instagram story exactly. */
private fun draw(song: Song, art: Bitmap?, lines: List<CardLine>, look: CardLook, accent: Int, second: Boolean, meaning: Boolean, square: Boolean): Bitmap {
    val w = 1080; val h = if (square) 1080 else 1920
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(out)
    val paper = look == CardLook.Paper
    val ink = if (paper) 0xFF1D1A14.toInt() else Color.WHITE
    val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    fun mix(a: Int, b: Int, t: Float) = Color.rgb((Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(), (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(), (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt())
    fun fillCover(b: Bitmap) { val s = maxOf(w / b.width.toFloat(), h / b.height.toFloat()); val dw = b.width * s; val dh = b.height * s
        c.drawBitmap(b, null, RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), p) }
    when {
        look == CardLook.Cover && art != null -> {
            // Shrinking a lot and growing again in steps is a smooth, strong blur.
            var b = Bitmap.createScaledBitmap(art, 10, 10, true)
            for (n in listOf(24, 60, 150, 400)) b = Bitmap.createScaledBitmap(b, n, n, true)
            fillCover(b); c.drawColor(Color.argb(105, 0, 0, 0))
        }
        paper -> c.drawColor(0xFFF6F0E2.toInt())
        else -> {
            val base = if (look == CardLook.Night) 0xFF0B0A08.toInt() else mix(accent, Color.BLACK, .55f)
            c.drawColor(base)
            fun light(x: Float, y: Float, r: Float, color: Int, a: Int) { p.shader = RadialGradient(x, y, r, Color.argb(a, Color.red(color), Color.green(color), Color.blue(color)), 0, Shader.TileMode.CLAMP); c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p); p.shader = null }
            light(w * .1f, h * .08f, w * 1.1f, accent, if (look == CardLook.Night) 90 else 230); light(w * .95f, h * .75f, w * 1f, mix(accent, 0xFF8A4FD0.toInt(), .7f), if (look == CardLook.Night) 70 else 190)
        }
    }
    val left = 92f; val room = w - 184
    fun text(t: String, size: Float, color: Int, bold: Boolean) = StaticLayout.Builder.obtain(t, 0, t.length, TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size; this.color = color; typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL) }, room).setLineSpacing(0f, 1.08f).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
    val soft = Color.argb(200, Color.red(ink), Color.green(ink), Color.blue(ink))
    val tint = if (paper) mix(accent, Color.BLACK, .5f) else mix(accent, Color.WHITE, .25f)
    val space = h - (if (square) 330 else 620)
    // Makes the words as large as the card allows.
    var scale = 1f; var blocks: List<Pair<StaticLayout, Float>>
    while (true) {
        blocks = lines.flatMap { l -> listOfNotNull(
            text(l.lead, 74 * scale, ink, true) to 34 * scale,
            l.second?.takeIf { second && it.isNotBlank() }?.let { text(it, 46 * scale, tint, false) to 12 * scale },
            l.meaning?.takeIf { meaning && it.isNotBlank() }?.let { text(it, 42 * scale, soft, false) to 10 * scale }) }
        if (blocks.sumOf { (b, g) -> (b.height + g).toDouble() } <= space || scale < .3f) break
        scale *= .93f
    }
    val top = if (square) 70f else 210f
    val total = blocks.sumOf { (b, g) -> (b.height + g).toDouble() }.toFloat()
    var y = top + maxOf(0f, (space - total) / 2)
    blocks.forEach { (b, g) -> y += g; c.save(); c.translate(left, y); b.draw(c); c.restore(); y += b.height }
    // The song, at the bottom.
    val foot = h - if (square) 210f else 330f
    val box = RectF(left, foot, left + 130, foot + 130)
    if (art != null) { c.save(); c.clipPath(Path().apply { addRoundRect(box, 26f, 26f, Path.Direction.CW) })
        val side = minOf(art.width, art.height); c.drawBitmap(art, Rect((art.width - side) / 2, (art.height - side) / 2, (art.width + side) / 2, (art.height + side) / 2), box, p); c.restore() }
    val x = if (art != null) left + 160 else left
    val name = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 44f; color = ink; typeface = Typeface.create("sans-serif", Typeface.BOLD) }
    val by = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 34f; color = soft }
    fun fit(t: String, q: TextPaint) = android.text.TextUtils.ellipsize(t, q, w - x - left, android.text.TextUtils.TruncateAt.END).toString()
    c.drawText(fit(song.title, name), x, foot + 56, name)
    c.drawText(fit(if (song.artist.startsWith("Unknown")) "BeePlayer" else song.artist, by), x, foot + 106, by)
    return out
}

private suspend fun send(context: Context, card: Bitmap, app: String?) {
    val uri = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "cards").apply { mkdirs(); listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 86_400_000) it.delete() } }
        val f = File(dir, "lyrics-${System.currentTimeMillis()}.png")
        f.outputStream().use { card.compress(Bitmap.CompressFormat.PNG, 100, it) }
        FileProvider.getUriForFile(context, "${context.packageName}.files", f)
    }
    val i = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    i.clipData = android.content.ClipData.newRawUri("Lyrics", uri)
    try { context.startActivity(if (app != null) i.setPackage(app) else Intent.createChooser(i, "Share lyrics")) }
    catch (e: android.content.ActivityNotFoundException) { Toast.makeText(context, "This app is not installed", Toast.LENGTH_LONG).show() }
}

private suspend fun save(context: Context, card: Bitmap) = withContext(Dispatchers.IO) {
    val v = ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME, "BeePlayer lyrics ${System.currentTimeMillis()}.png"); put(MediaStore.Images.Media.MIME_TYPE, "image/png"); put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/BeePlayer") }
    val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: return@withContext false
    context.contentResolver.openOutputStream(uri)?.use { card.compress(Bitmap.CompressFormat.PNG, 100, it) } ?: false
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareCard(song: Song, lines: List<CardLine>, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val art = rememberCover(song)
    val accent = MaterialTheme.colorScheme.primary.toArgb()
    var look by remember { mutableStateOf(CardLook.Cover) }
    var square by remember { mutableStateOf(false) }
    val hasSecond = lines.any { !it.second.isNullOrBlank() }; val hasMeaning = lines.any { !it.meaning.isNullOrBlank() }
    var second by remember { mutableStateOf(true) }; var meaning by remember { mutableStateOf(true) }
    val card by produceState<Bitmap?>(null, art, look, square, second, meaning, lines) {
        value = withContext(Dispatchers.Default) { draw(song, art, lines, look, accent, second, meaning, square) }
    }
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
            Text("Share lyrics", style = MaterialTheme.typography.titleLarge)
            Box(Modifier.height(360.dp).aspectRatio(if (square) 1f else 9f / 16f).shadow(18.dp, RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp))) {
                card?.let { Image(it.asImageBitmap(), "Preview of the card", Modifier.fillMaxSize()) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { CardLook.entries.forEach { l -> Pill(l.label, look == l) { look = l } } }
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Pill("Story", !square) { square = false }; Pill("Square", square) { square = true }
                if (hasSecond) Pill("Both scripts", second) { second = !second }
                if (hasMeaning) Pill("Meaning", meaning) { meaning = !meaning }
            }
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                @Composable fun To(name: String, icon: androidx.compose.ui.graphics.vector.ImageVector, act: suspend (Bitmap) -> Unit) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    GlassButton(icon, name, 58.dp) { card?.let { b -> scope.launch { act(b) } } }
                    Quiet(name, Modifier.padding(top = 5.dp))
                }
                To("WhatsApp", Icons.AutoMirrored.Rounded.Chat) { send(context, it, "com.whatsapp") }
                To("Instagram", Icons.Rounded.PhotoCamera) { send(context, it, "com.instagram.android") }
                To("Save", Icons.Rounded.Download) { Toast.makeText(context, if (save(context, it)) "Saved in Pictures, BeePlayer" else "Could not save the picture", Toast.LENGTH_LONG).show() }
                To("More", Icons.Rounded.Share) { send(context, it, null) }
            }
            Quiet("In WhatsApp, choose My status. In Instagram, choose Story.")
        }
    }
}
