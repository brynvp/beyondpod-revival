package mobi.beyondpod.revival.service

import mobi.beyondpod.revival.service.PlaybackSpeedPolicy.Choice
import mobi.beyondpod.revival.service.PlaybackSpeedPolicy.Source
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackSpeedPolicyTest {

    private fun resolve(playlist: Float? = null, feed: Float? = null, global: Float? = null) =
        PlaybackSpeedPolicy.resolve(playlist, feed, global)

    @Test
    fun playlistWinsOverFeedAndGlobal() {
        assertEquals(Choice(2f, Source.PLAYLIST), resolve(playlist = 2f, feed = 1.5f, global = 1.2f))
        assertEquals(Choice(2f, Source.PLAYLIST), resolve(playlist = 2f))
    }

    @Test
    fun feedWinsOverGlobal() =
        assertEquals(Choice(1.5f, Source.FEED), resolve(feed = 1.5f, global = 1.2f))

    @Test
    fun normalSpeedIsAnOverrideToo() {
        assertEquals(Choice(1f, Source.PLAYLIST), resolve(playlist = 1f, feed = 1.5f, global = 2f))
        assertEquals(Choice(1f, Source.FEED), resolve(feed = 1f, global = 2f))
    }

    @Test
    fun globalAppliesWithoutOverrides() = assertEquals(Choice(1.2f, Source.GLOBAL), resolve(global = 1.2f))

    @Test
    fun nothingSetMeansNormalSpeed() = assertEquals(Choice(1f, Source.GLOBAL), resolve())

    @Test
    fun speedsThePlayerCannotPlayAreIgnored() {
        assertEquals(Choice(1.5f, Source.FEED), resolve(playlist = 0f, feed = 1.5f))
        assertEquals(Choice(1f, Source.GLOBAL), resolve(playlist = -1f, feed = Float.NaN, global = 100f))
    }

    @Test
    fun theButtonGoesUpAndStartsAgain() {
        assertEquals(1.2f, PlaybackSpeedPolicy.nextOnButton(1f))
        assertEquals(1.5f, PlaybackSpeedPolicy.nextOnButton(1.3f))   // not one of its own steps
        assertEquals(0.8f, PlaybackSpeedPolicy.nextOnButton(2f))
        assertEquals(0.8f, PlaybackSpeedPolicy.nextOnButton(3f))
    }

    @Test
    fun labels() {
        assertEquals("1×", PlaybackSpeedPolicy.label(1f))
        assertEquals("1.75×", PlaybackSpeedPolicy.label(1.75f))
    }
}
