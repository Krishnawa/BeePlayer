package com.beeplayer.app

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.service.media.MediaBrowserService
import android.media.browse.MediaBrowser
import kotlinx.coroutines.*

/** Keeps playback alive in the background, handles media buttons, and serves the library to Android Auto. */
class PlaybackService : MediaBrowserService() {
    private lateinit var session: MediaSession
    private val scope = MainScope()
    private val bar by lazy { FloatingBar(this) }
    private var art: Pair<Song, android.graphics.Bitmap?>? = null
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) = Player.pause()
    }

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
                override fun onPlayFromMediaId(id: String, extras: Bundle?) { whenReady { CarLibrary.play(id) } }
                override fun onPlayFromSearch(query: String?, extras: Bundle?) { whenReady { CarLibrary.search(query.orEmpty()) } }
            })
            isActive = true
        }
        sessionToken = session.sessionToken
        registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        Player.onChange = { show() }
    }

    override fun onGetRoot(client: String, uid: Int, hints: Bundle?): BrowserRoot? {
        // The song list is private: only this app, the system and Google's car and voice apps may read it.
        val known = client == packageName || uid == android.os.Process.SYSTEM_UID ||
            client in setOf("com.google.android.projection.gearhead", "com.google.android.googlequicksearchbox",
                "com.google.android.carassistant", "com.android.systemui", "com.google.android.wearable.app")
        return if (known) BrowserRoot(CarLibrary.ROOT, null) else null
    }

    override fun onLoadChildren(parent: String, result: Result<List<MediaBrowser.MediaItem>>) {
        result.detach()
        whenReady { scope.launch { result.sendResult(CarLibrary.children(this@PlaybackService, parent)) } }
    }

    /** A car can start the app without its screen, so the library may still have to load. */
    private fun whenReady(block: () -> Unit) {
        scope.launch {
            if (!Player.loaded) {
                Player.scan()
                withTimeoutOrNull(8000) { while (!Player.loaded) delay(50) }
            }
            block()
        }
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
        bar.update()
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
                PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO or
                PlaybackState.ACTION_PLAY_FROM_MEDIA_ID or PlaybackState.ACTION_PLAY_FROM_SEARCH)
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
        // Android refuses this while the app is only open in a car and has not started playing.
        runCatching { startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) }
    }

    override fun onDestroy() {
        Player.onChange = {}
        bar.hide()
        Player.pause()
        unregisterReceiver(noisy)
        scope.cancel()
        session.release()
        super.onDestroy()
    }
}
