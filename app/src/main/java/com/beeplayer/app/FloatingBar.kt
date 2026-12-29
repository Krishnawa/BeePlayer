package com.beeplayer.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.text.TextUtils
import android.view.*
import android.widget.ImageButton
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
        setTextColor(Color.WHITE); textSize = 14f; maxWidth = (120 * dp).toInt(); maxLines = 1
        ellipsize = TextUtils.TruncateAt.END; setPadding((14 * dp).toInt(), 0, (4 * dp).toInt(), 0)
    }
    private val toggle = button(android.R.drawable.ic_media_play, "Play") { Player.toggle() }

    private val bar = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply { setColor(0xE617130A.toInt()); cornerRadius = 30 * dp; setStroke(dp.toInt(), 0x40FFFFFF) }
        addView(title)
        addView(button(android.R.drawable.ic_media_previous, "Previous") { Player.skip(-1) })
        addView(toggle)
        addView(button(android.R.drawable.ic_media_next, "Next") { Player.skip(1) })
        addView(button(android.R.drawable.ic_menu_close_clear_cancel, "Close the bar") { closed = true; hide() })
    }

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

    private fun button(icon: Int, label: String, act: () -> Unit) = ImageButton(context).apply {
        setImageResource(icon); setColorFilter(Color.WHITE); setBackgroundColor(Color.TRANSPARENT); contentDescription = label
        layoutParams = LinearLayout.LayoutParams((52 * dp).toInt(), (56 * dp).toInt())
        setOnClickListener { act() }
    }

    fun update() {
        val song = Player.current
        val wanted = song != null && Prefs.floatingBar && !appOpen && !closed && (shown || Player.playing) && Settings.canDrawOverlays(context)
        if (!wanted) { hide(); return }
        title.text = song!!.title
        toggle.setImageResource(if (Player.playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
        toggle.contentDescription = if (Player.playing) "Pause" else "Play"
        if (!shown) shown = runCatching { windows.addView(bar, place) }.isSuccess
    }

    fun hide() { if (shown) { shown = false; runCatching { windows.removeView(bar) } } }
}
