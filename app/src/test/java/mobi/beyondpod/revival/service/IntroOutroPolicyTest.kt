package mobi.beyondpod.revival.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IntroOutroPolicyTest {

    private val hour = 3_600_000L

    @Test
    fun aNewEpisodeStartsAfterTheIntro() = assertEquals(30_000L, IntroOutroPolicy.startPosition(0, 30, 0, hour))

    @Test
    fun stoppedInTheIntroContinuesAfterIt() = assertEquals(30_000L, IntroOutroPolicy.startPosition(10_000, 30, 0, hour))

    @Test
    fun stoppedLaterContinuesThere() = assertEquals(600_000L, IntroOutroPolicy.startPosition(600_000, 30, 60, hour))

    @Test
    fun withoutIntroNothingChanges() = assertEquals(0L, IntroOutroPolicy.startPosition(0, 0, 60, hour))

    @Test
    fun unknownDurationStillSkipsTheIntro() = assertEquals(30_000L, IntroOutroPolicy.startPosition(0, 30, 60, 0))

    @Test
    fun outroStartsBeforeTheEnd() = assertEquals(hour - 60_000, IntroOutroPolicy.outroStart(30, 60, hour))

    @Test
    fun noOutroWithoutSettingOrDuration() {
        assertNull(IntroOutroPolicy.outroStart(30, 0, hour))
        assertNull(IntroOutroPolicy.outroStart(0, 60, -1))
    }

    @Test
    fun aShortEpisodePlaysInFull() {
        assertEquals(0L, IntroOutroPolicy.startPosition(0, 30, 60, 90_000))
        assertNull(IntroOutroPolicy.outroStart(30, 60, 90_000))
    }

    @Test
    fun playingIntoTheOutroCountsOnce() {
        val detector = OutroDetector()
        assertFalse(detector.hasReached(900, 1_000))
        assertTrue(detector.hasReached(1_000, 1_000))
        assertFalse(detector.hasReached(1_100, 1_000))
    }

    @Test
    fun seekingIntoTheOutroDoesNotCount() {
        val detector = OutroDetector()
        assertFalse(detector.hasReached(900, 1_000))
        detector.reset()
        assertFalse(detector.hasReached(1_500, 1_000))
        detector.reset()
        assertFalse(detector.hasReached(500, 1_000))   // back before it: the outro counts again
        assertTrue(detector.hasReached(1_000, 1_000))
    }

    @Test
    fun startingInTheOutroDoesNotCount() = assertFalse(OutroDetector().hasReached(1_500, 1_000))
}
