package com.wittrplayer.app.service

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.util.concurrent.Futures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The player always holds one episode, as in [PlaybackService]. */
@RunWith(AndroidJUnit4::class)
class SessionPlayerTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val calls = mutableListOf<String>()
    private lateinit var exoPlayer: ExoPlayer
    private lateinit var player: SessionPlayer

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    @Before
    fun create() = onMain {
        exoPlayer = ExoPlayer.Builder(instrumentation.targetContext).build()
        exoPlayer.setMediaItem(MediaItem.fromUri("https://example.com/1.mp3"))
        player = SessionPlayer(
            exoPlayer,
            onNext     = { calls += "next" },
            onPrevious = { calls += "previous" },
            onPlay     = { calls += "play"; Futures.immediateVoidFuture() },
            onPause    = { calls += "pause" },
            onSpeed    = { calls += "speed $it" },
            skipBackMs    = { 10_000 },
            skipForwardMs = { 30_000 }
        )
    }

    @After
    fun release() = onMain { exoPlayer.release() }

    @Test
    fun offersNextAndPrevious_whichThePlayerAloneDoesNot() = onMain {
        assertFalse(exoPlayer.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
        assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
        assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
        assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))
        assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM))
    }

    @Test
    fun nextAndPreviousGoToTheQueue() = onMain {
        player.seekToNext()
        player.seekToNextMediaItem()
        player.seekToPrevious()
        player.seekToPreviousMediaItem()
        assertEquals(listOf("next", "next", "previous", "previous"), calls)
    }

    @Test
    fun seekingInTheEpisodeGoesToThePlayer() = onMain {
        player.seekTo(0, 42_000)   // with the item index, because seekTo(position) needs a loaded file
        assertEquals(42_000, exoPlayer.currentPosition)
        assertEquals(emptyList<String>(), calls)
    }

    /** A headset, a car or a watch asks for "rewind" and "fast forward" without saying how far. */
    @Test
    fun rewindAndFastForward_skipByTheAmountsSetInTheApp() = onMain {
        assertEquals(10_000, player.seekBackIncrement)
        assertEquals(30_000, player.seekForwardIncrement)
    }

    @Test
    fun rewindAndFastForward_moveThePlayerByThoseAmounts() {
        val audio = java.io.File(instrumentation.targetContext.cacheDir, "skip-test.wav").apply { writeBytes(com.wittrplayer.app.data.repository.silence(60)) }
        try {
            onMain {
                exoPlayer.setMediaItem(androidx.media3.common.MediaItem.fromUri(android.net.Uri.fromFile(audio)))
                exoPlayer.prepare()
            }
            var isReady = false
            repeat(100) {
                if (!isReady) {
                    onMain { isReady = exoPlayer.playbackState == Player.STATE_READY }
                    if (!isReady) Thread.sleep(100)
                }
            }
            assertTrue("loaded", isReady)
            onMain {
                player.seekTo(20_000)
                player.seekBack()
                assertEquals(10_000, exoPlayer.currentPosition)
                player.seekBack()
                player.seekBack()
                assertEquals("never before the start", 0, exoPlayer.currentPosition)
                player.seekForward()
                assertEquals(30_000, exoPlayer.currentPosition)
                player.seekForward()
                player.seekForward()
                assertTrue("never past the end", exoPlayer.currentPosition in exoPlayer.duration - 1..exoPlayer.duration)
                assertEquals(emptyList<String>(), calls)
            }
        } finally {
            audio.delete()
        }
    }

    @Test
    fun playLoadsNothingByItself() = onMain {
        player.prepare()
        player.play()
        assertEquals(listOf("play"), calls)
        assertEquals(Player.STATE_IDLE, exoPlayer.playbackState)
        assertFalse(exoPlayer.playWhenReady)
        player.pause()
        assertEquals(listOf("play", "pause"), calls)
    }

    @Test
    fun aNewSpeedGoesToTheService() = onMain {
        player.setPlaybackSpeed(1.5f)
        assertEquals(listOf("speed 1.5"), calls)
    }
}
