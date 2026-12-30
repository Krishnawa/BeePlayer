package com.beeplayer.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.media.AudioManager
import android.provider.Settings
import android.text.TextUtils
import android.view.*
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/** A small playback bar that stays on top of other apps, such as a map while driving. */
@SuppressLint("ClickableViewAccessibility")
class FloatingBar(private val context: Context) {
    companion object {
        /** True while BeePlayer's own screen is open. The bar would only be in the way there. */
        var appOpen = false
            set(v) { field = v; if (v) closed = false; Player.onChange() }
        private var closed = false
        private const val HONEY = 0xFFFFC24B.toInt()
        private const val INK = 0xFF17130A.toInt()
    }

    private val windows = context.getSystemService(WindowManager::class.java)
    private val dp = context.resources.displayMetrics.density
    private var shown = false
    private val place = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        x = Prefs.ui.getInt("barX", 0); y = Prefs.ui.getInt("barY", (180 * dp).toInt())
    }

    private val title = TextView(context).apply {
        setTextColor(Color.WHITE); textSize = 16f; maxLines = 1; gravity = Gravity.CENTER_VERTICAL
        ellipsize = TextUtils.TruncateAt.END; setPadding((20 * dp).toInt(), 0, (8 * dp).toInt(), 0)
    }
    private val toggle = button(R.drawable.ic_play, "Play", 104, HONEY, INK) { Player.toggle() }

    // Made for riding gloves: only what a rider needs, in buttons far larger than the usual 48 dp.
    private val bar = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply { setColor(0xF017130A.toInt()); cornerRadius = 32 * dp; setStroke(dp.toInt(), 0x40FFFFFF) }
        setPadding((8 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt())
        addView(LinearLayout(context).apply {
            addView(title, LinearLayout.LayoutParams(0, (48 * dp).toInt(), 1f))
            addView(button(R.drawable.ic_close, "Close the bar", 48, Color.TRANSPARENT, Color.WHITE, 48) { closed = true; hide() })
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(LinearLayout(context).apply {
            addView(button(R.drawable.ic_quieter, "Quieter", 60, 0x26FFFFFF, Color.WHITE) { volume(AudioManager.ADJUST_LOWER) })
            addView(toggle)
            addView(button(R.drawable.ic_next, "Next", 104, 0x40FFFFFF, Color.WHITE) { Player.skip(1) })
            addView(button(R.drawable.ic_louder, "Louder", 60, 0x26FFFFFF, Color.WHITE) { volume(AudioManager.ADJUST_RAISE) })
        })
    }

    private fun volume(way: Int) = context.getSystemService(AudioManager::class.java)
        .adjustStreamVolume(AudioManager.STREAM_MUSIC, way, AudioManager.FLAG_SHOW_UI)

    init {
        // The title is the handle: drag it to move the bar, tap it to open BeePlayer.
        var fromX = 0f; var fromY = 0f; var x = 0; var y = 0; var moved = false
        title.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { fromX = e.rawX; fromY = e.rawY; x = place.x; y = place.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - fromX; val dy = e.rawY - fromY
                    if (abs(dx) + abs(dy) > 12 * dp) moved = true
                    if (moved) { place.x = x + dx.toInt(); place.y = (y + dy.toInt()).coerceAtLeast(0); windows.updateViewLayout(bar, place) }
                }
                MotionEvent.ACTION_UP ->
                    if (moved) Prefs.ui.edit().putInt("barX", place.x).putInt("barY", place.y).apply()
                    else context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            true
        }
    }

    private fun button(icon: Int, label: String, width: Int, back: Int, ink: Int, height: Int = 92, act: () -> Unit) = ImageButton(context).apply {
        setImageResource(icon); setColorFilter(ink); contentDescription = label
        scaleType = ImageView.ScaleType.FIT_CENTER
        val inset = ((if (height < 60) 12 else if (width < 80) 14 else 20) * dp).toInt(); setPadding(inset, inset, inset, inset)
        background = RippleDrawable(ColorStateList.valueOf(0x66FFFFFF), GradientDrawable().apply { setColor(back); cornerRadius = 26 * dp }, null)
        layoutParams = LinearLayout.LayoutParams((width * dp).toInt(), (height * dp).toInt()).apply { setMargins((3 * dp).toInt(), 0, (3 * dp).toInt(), 0) }
        setOnClickListener { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); act() }
    }

    fun update() {
        val song = Player.current
        val wanted = song != null && Prefs.floatingBar && !appOpen && !closed && (shown || Player.playing) && Settings.canDrawOverlays(context)
        if (!wanted) { hide(); return }
        title.text = song!!.title
        toggle.setImageResource(if (Player.playing) R.drawable.ic_pause else R.drawable.ic_play)
        toggle.contentDescription = if (Player.playing) "Pause" else "Play"
        if (!shown) shown = runCatching { windows.addView(bar, place) }.isSuccess
    }

    fun hide() { if (shown) { shown = false; runCatching { windows.removeView(bar) } } }
}
