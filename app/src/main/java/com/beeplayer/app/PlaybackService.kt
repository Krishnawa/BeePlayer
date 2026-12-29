package com.beeplayer.app

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.IBinder
import kotlinx.coroutines.*

/** Keeps playback alive in the background and handles media buttons. */
class PlaybackService : Service() {
    private lateinit var session: MediaSession
    private val scope = MainScope()
    private var art: Pair<Song, android.graphics.Bitmap?>? = null
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) = Player.pause()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Player.init(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("play", "Playback", NotificationManager.IMPORTANCE_LOW))
        session = MediaSession(this, "bee").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = Player.resume()
                override fun onPause() = Player.pause()
                override fun onSkipToNext() = Player.skip(1)
                override fun onSkipToPrevious() = Player.skip(-1)
                override fun onSeekTo(pos: Long) { Player.seek(pos) }
            })
            isActive = true
        }
        registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        Player.onChange = { show() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "toggle" -> Player.toggle()
            "next" -> Player.skip(1)
            "prev" -> Player.skip(-1)
        }
        show()
        return START_NOT_STICKY
    }

    private fun action(name: String, icon: Int, label: String) = Notification.Action.Builder(
        android.graphics.drawable.Icon.createWithResource(this, icon), label,
        PendingIntent.getService(this, name.hashCode(),
            Intent(this, PlaybackService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)
    ).build()

    private fun show() {
        val song = Player.current
        if (song != null && art?.first != song) {
            art = song to null
            scope.launch {
                val b = Covers.small(this@PlaybackService, song)
                if (art?.first == song) { art = song to b; show() }
            }
        }
        if (song != null) session.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, song.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, song.artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, song.album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, song.durationMs)
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art?.second).build())
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO)
            .setState(if (Player.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                Player.positionMs, if (Sound.pure) 1f else Sound.settings.speed)
            .build())
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, "play")
            .setSmallIcon(R.drawable.ic_bee)
            .setLargeIcon(art?.second)
            .setOngoing(Player.playing)
            .setContentTitle(song?.title ?: "BeePlayer")
            .setContentText(song?.artist ?: "")
            .setContentIntent(open)
            .addAction(action("prev", android.R.drawable.ic_media_previous, "Previous"))
            .addAction(action("toggle",
                if (Player.playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play, "Play/Pause"))
            .addAction(action("next", android.R.drawable.ic_media_next, "Next"))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
        startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
    }

    override fun onDestroy() {
        Player.onChange = {}
        Player.pause()
        unregisterReceiver(noisy)
        scope.cancel()
        session.release()
        super.onDestroy()
    }
}
