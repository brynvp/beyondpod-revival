package com.wittrplayer.app.ui.screens.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.wittrplayer.app.data.local.entity.QueueSnapshotItemEntity
import com.wittrplayer.app.data.repository.DownloadTestBed
import com.wittrplayer.app.ui.components.EpisodeActions
import com.wittrplayer.app.ui.components.EpisodeActionsViewModel
import com.wittrplayer.app.ui.SWIPES
import com.wittrplayer.app.ui.frame.PanelFrame
import com.wittrplayer.app.ui.frame.PanelState
import com.wittrplayer.app.ui.frame.rememberPanelState
import com.wittrplayer.app.ui.swipeOver
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class UpNextListTest {

    @get:Rule val compose = createComposeRule()

    private val bed = DownloadTestBed()

    @After
    fun close() = bed.close()

    private val items = (0..3).map { n ->
        QueueItem(
            QueueSnapshotItemEntity(id = 100L + n, snapshotId = 1, episodeId = n.toLong(), position = n, episodeTitleSnapshot = "Title $n", feedTitleSnapshot = "Podcast"),
            episode = null
        )
    }
    private val events = mutableListOf<String>()

    private val actions =
        EpisodeActions(EpisodeActionsViewModel(bed.episodeRepository, bed.downloads, bed.feeds), bed.context, emptySet(), emptySet()) {}

    private lateinit var panels: PanelState

    /** In the frame, as in the app: that is what takes the sideways swipes. */
    private fun show(upNext: UpNext) = compose.setContent {
        panels = rememberPanelState()
        PanelFrame(panels, panel = {}, messages = {}) {
            UpNextList(
                upNext,
                actions,
                onPlay = { events += "play ${it.snapshotItem.episodeId}" },
                onRemove = { events += "remove ${it.snapshotItem.episodeId}" },
                onReorder = { rows -> events += "order ${rows.map { it.snapshotItem.episodeId }}" },
                onClear = { events += "clear" }
            )
        }
    }

    private fun choose(row: Int, item: String) {
        compose.onAllNodesWithContentDescription("More options")[row].performClick()
        compose.onNodeWithText(item).performClick()
        compose.waitForIdle()
    }

    @Test
    fun theCurrentEpisodeIsMarked_andOnlyWhatFollowsIsShown() {
        show(UpNext.of(1, items, currentIndex = 1))
        compose.onNodeWithText("Title 0").assertDoesNotExist()
        compose.onAllNodesWithContentDescription("Now playing").assertCountEquals(1)
        compose.onNodeWithText("Title 1").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("Drag to reorder").assertCountEquals(2)   // not the current one

        compose.onNodeWithText("Title 3").performClick()
        assertEquals(listOf("play 3"), events)

        compose.onNodeWithText("Clear").performClick()
        compose.onNodeWithText("Clear Up next?").assertIsDisplayed()
    }

    @Test
    fun aSwipeChangesNothing_andTheMenuRemoves() {
        show(UpNext.of(1, items, currentIndex = 1))
        for ((name, swipe) in SWIPES) for (row in 1..3) {
            compose.swipeOver(compose.onNodeWithText("Title $row"), swipe)
            compose.runOnIdle { panels.close() }
            compose.waitForIdle()
            assertEquals("$name on $row", emptyList<String>(), events)
            compose.onNodeWithText("Title $row").assertIsDisplayed()
        }
        compose.onAllNodesWithContentDescription("More options").assertCountEquals(2)   // not the current one
        compose.onAllNodesWithContentDescription("More options").onFirst().performClick()
        compose.onNodeWithText("Remove from Up next").performClick()
        assertEquals(listOf("remove 2"), events)
    }

    @Test
    fun theMenuPlaysAndMoves_andOffersOnlyWhatIsPossible() {
        show(UpNext.of(1, items, currentIndex = 0))
        choose(1, "Play now")
        choose(1, "Move up")
        choose(1, "Move down")   // the one that was above it before
        assertEquals(listOf("play 2", "order [2, 1, 3]", "order [2, 3, 1]"), events)
        compose.onAllNodesWithContentDescription("More options")[0].performClick()
        compose.onNodeWithText("Move up").assertDoesNotExist()
        compose.onNodeWithText("Move down").assertIsDisplayed()
    }

    @Test
    fun draggingTheHandle_reorders_andNeverMovesAPanel() {
        show(UpNext.of(1, items, currentIndex = 0))
        val rowHeight = compose.onNodeWithText("Title 2").fetchSemanticsNode().boundsInRoot.top - compose.onNodeWithText("Title 1").fetchSemanticsNode().boundsInRoot.top
        val handles = compose.onAllNodesWithContentDescription("Drag to reorder", useUnmergedTree = true)   // the row has it too, merged
        handles[0].performTouchInput {   // down, and far to the side as a thumb does
            down(center)
            repeat(20) { moveBy(Offset(rowHeight / 40, rowHeight * 1.2f / 20), 16) }
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf("order [2, 1, 3]"), events)
        handles[0].performTouchInput {   // only sideways
            down(center)
            repeat(20) { moveBy(Offset(width / 4f, 0f), 16) }
            up()
        }
        compose.waitForIdle()
        assertEquals(null, panels.open)
    }

    @Test
    fun withNothingInIt_itSaysWhatToDo() {
        show(UpNext())
        compose.onNodeWithText("Nothing. Play an episode to start.").assertIsDisplayed()
        compose.onNodeWithText("Clear").assertDoesNotExist()
    }

    @Test
    fun atTheLastEpisode_itSaysThatNothingFollows() {
        show(UpNext.of(1, items, currentIndex = 3))
        compose.onNodeWithContentDescription("Now playing").assertIsDisplayed()
        compose.onNodeWithText("Nothing. Playback stops after this episode.").assertIsDisplayed()
        compose.onNodeWithText("Clear").assertDoesNotExist()
    }
}
