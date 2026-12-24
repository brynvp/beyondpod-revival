package com.wittrplayer.app.ui.screens.player

import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.local.entity.QueueSnapshotItemEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class UpNextSummaryTest {

    private fun item(minutes: Int, played: Int = 0, state: PlayState = PlayState.NEW) = QueueItem(
        QueueSnapshotItemEntity(id = 1, snapshotId = 1, episodeId = 1, position = 0, episodeTitleSnapshot = "", feedTitleSnapshot = ""),
        EpisodeEntity(feedId = 1, guid = "g", title = "t", url = "u", pubDate = 0, duration = minutes * 60_000L, playPosition = played * 60_000L, playState = state)
    )

    @Test
    fun `it adds up what is left, with the current episode where the player is`() {
        val upNext = UpNext.of(1, listOf(item(500), item(60), item(40, played = 10, PlayState.IN_PROGRESS), item(30, played = 30, PlayState.PLAYED)), 1)
        assertEquals("3 episodes · 2 h 0 min", upNext.summary())
        assertEquals("3 episodes · 1 h 45 min", upNext.summary(position = 15 * 60_000L))
    }

    @Test
    fun `it says so when a length is not known`() {
        assertEquals("2 episodes · more than 45 min", UpNext.of(1, listOf(item(45), item(0)), 0).summary())
        assertEquals("1 episode", UpNext.of(1, listOf(item(0)), 0).summary())
        assertEquals("0 episodes", UpNext().summary())
    }

    @Test
    fun `times are whole minutes, never zero`() {
        assertEquals(listOf("1 min", "1 min", "2 min", "59 min", "1 h 0 min"), listOf(0L, 60_000L, 60_001L, 3_540_000L, 3_600_000L).map(::playingTime))
    }
}
