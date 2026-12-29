package com.beeplayer.app

import android.content.ComponentName
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Reads and plays the library the way a car does. */
class CarTest {
    private val ins = InstrumentationRegistry.getInstrumentation()

    @Test fun carCanBrowseAndPlay() {
        val c = ins.targetContext
        ins.uiAutomation.grantRuntimePermission(c.packageName, "android.permission.READ_MEDIA_AUDIO")
        val ready = CountDownLatch(1)
        lateinit var b: MediaBrowser
        ins.runOnMainSync {
            b = MediaBrowser(c, ComponentName(c, PlaybackService::class.java), object : MediaBrowser.ConnectionCallback() {
                override fun onConnected() = ready.countDown()
            }, null)
            b.connect()
        }
        assertTrue(ready.await(10, TimeUnit.SECONDS))
        fun list(id: String): List<MediaBrowser.MediaItem> {
            val got = CountDownLatch(1); var out = listOf<MediaBrowser.MediaItem>()
            ins.runOnMainSync {
                b.subscribe(id, object : MediaBrowser.SubscriptionCallback() {
                    override fun onChildrenLoaded(p: String, l: MutableList<MediaBrowser.MediaItem>) { out = l; got.countDown() }
                })
            }
            assertTrue(id, got.await(15, TimeUnit.SECONDS))
            Log.i("CarTest", "$id: " + out.joinToString { "${it.description.title} / ${it.description.subtitle}" })
            return out
        }
        assertEquals(4, list(b.root).size)
        assertTrue(list("moods").isNotEmpty())
        val albums = list("albums"); assertTrue(albums.isNotEmpty())
        assertTrue(list("artists").isNotEmpty())
        val songs = list(albums.first().mediaId!!); assertTrue(songs.isNotEmpty())
        val m = MediaController(c, b.sessionToken)
        fun playing(title: String) {
            repeat(50) {
                if (m.playbackState?.state == PlaybackState.STATE_PLAYING && m.metadata?.description?.title == title) return
                Thread.sleep(200)
            }
            fail("wanted $title, got ${m.metadata?.description?.title} in state ${m.playbackState?.state}")
        }
        m.transportControls.playFromMediaId(songs.first().mediaId, null); playing(songs.first().description.title.toString())
        val other = list("recent").first { it.description.title != songs.first().description.title }.description.title.toString()
        m.transportControls.playFromSearch(other, null); playing(other)
        m.transportControls.pause()
    }
}
