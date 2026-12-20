package mobi.beyondpod.revival.cast

import com.google.android.gms.cast.MediaStatus
import mobi.beyondpod.revival.cast.CastEndDetector.End
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CastMediaTest {

    @Test
    fun onlyWebAddressesCanBeCast() {
        assertTrue(CastMedia.canCast("https://example.com/1.mp3"))
        assertTrue(CastMedia.canCast("HTTP://example.com/1.mp3"))
        assertFalse(CastMedia.canCast("content://com.android.externalstorage/1.mp3"))
        assertFalse(CastMedia.canCast("/storage/emulated/0/1.mp3"))
    }

    @Test
    fun contentTypeComesFromTheFeed() {
        assertEquals("audio/mpeg", CastMedia.contentType("audio/mpeg", "https://example.com/1"))
        assertEquals("audio/mp4", CastMedia.contentType("audio/x-m4a", "https://example.com/1.m4a"))
        assertEquals("video/mp4", CastMedia.contentType("video/mp4; codecs=avc1", "https://example.com/1"))
    }

    @Test
    fun otherwiseFromTheFileNameAndElseMp3() {
        assertEquals("audio/mp4", CastMedia.contentType("application/octet-stream", "https://example.com/1.M4A?token=a.b"))
        assertEquals("audio/mpeg", CastMedia.contentType("", "https://example.com/play"))
    }

    private val detector = CastEndDetector()
    private fun playing() = detector.onStatus(MediaStatus.PLAYER_STATE_PLAYING, MediaStatus.IDLE_REASON_NONE)
    private fun idle(reason: Int) = detector.onStatus(MediaStatus.PLAYER_STATE_IDLE, reason)

    @Test
    fun anEpisodeFinishesOnce() {
        detector.onLoad()
        assertNull(playing())
        assertEquals(End.FINISHED, idle(MediaStatus.IDLE_REASON_FINISHED))
        assertNull(idle(MediaStatus.IDLE_REASON_FINISHED))
    }

    @Test
    fun theOldStatusDoesNotFinishTheNextEpisode() {
        detector.onLoad()
        playing()
        idle(MediaStatus.IDLE_REASON_FINISHED)
        detector.onLoad()
        assertNull(idle(MediaStatus.IDLE_REASON_FINISHED))
        assertNull(playing())
        assertEquals(End.FINISHED, idle(MediaStatus.IDLE_REASON_FINISHED))
    }

    @Test
    fun stoppingOrReplacingIsNotTheEnd() {
        detector.onLoad()
        playing()
        assertNull(idle(MediaStatus.IDLE_REASON_CANCELED))
        assertNull(idle(MediaStatus.IDLE_REASON_INTERRUPTED))
        detector.onStopped()
        assertNull(idle(MediaStatus.IDLE_REASON_FINISHED))
    }

    @Test
    fun anErrorCountsOnce_alsoBeforeTheEpisodeStarted() {
        detector.onLoad()
        assertEquals(End.FAILED, detector.onError())
        assertNull(detector.onError())
        detector.onLoad()
        playing()
        assertEquals(End.FAILED, idle(MediaStatus.IDLE_REASON_ERROR))
        assertNull(detector.onError())
    }
}
