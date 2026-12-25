package com.wittrplayer.app.ui.components

import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.PlayState
import org.junit.Assert.assertEquals
import org.junit.Test

class EpisodeCardTextTest {

    private val episode = EpisodeEntity(id = 1, feedId = 1, guid = "g", title = "Title", url = "https://example.com/1.mp3", duration = 60 * 60_000L)

    @Test
    fun `a card says the length, or what is left once the episode was begun`() {
        assertEquals("1 h 0 min", timeText(episode, null))
        assertEquals("48 min left", timeText(episode.copy(playState = PlayState.IN_PROGRESS, playPosition = 12 * 60_000L), null))
        assertEquals("1 h 0 min", timeText(episode.copy(playState = PlayState.PLAYED, playPosition = 59 * 60_000L), null))
        assertEquals("", timeText(episode.copy(duration = 0), null))
    }

    @Test
    fun `the card of the episode in the player follows the player`() {
        assertEquals("30 min left", timeText(episode, 30 * 60_000L))
        assertEquals("1 min left", timeText(episode, 61 * 60_000L))
        assertEquals("20 min left", timeText(episode, 10 * 60_000L, playerDuration = 30 * 60_000L))   // the file is shorter than its feed says
    }

    @Test
    fun `a long name keeps its beginning and its ending`() {
        val name = "The Lighthouse Keeper, a novel in three volumes - Part 12"
        assertEquals(name, MiddleCut.cut(name, name.length))
        assertEquals("The Lighth…- Part 12", MiddleCut.cut(name, 20))
        assertEquals("Th…2", MiddleCut.cut(name, 3))
    }
}
