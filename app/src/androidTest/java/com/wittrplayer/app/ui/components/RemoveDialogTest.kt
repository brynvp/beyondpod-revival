package com.wittrplayer.app.ui.components

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.wittrplayer.app.data.local.entity.FeedEntity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Every button of the question before a podcast is removed. */
class RemoveDialogTest {

    @get:Rule val compose = createComposeRule()
    private val chosen = mutableListOf<String>()

    private fun show(protectedEpisodes: Int, isStopped: Boolean = false) = compose.setContent {
        RemoveDialog(
            FeedFix.Remove(FeedEntity(id = 1, url = "https://example.com", title = "Show", autoUpdate = if (isStopped) false else null), protectedEpisodes),
            onKeep = { chosen += "keep" }, onRemove = { chosen += "remove" }, onClose = { chosen += "close" }
        )
    }

    @Test
    fun protectedEpisodes_giveThreeChoices() {
        show(protectedEpisodes = 2)
        compose.onNodeWithText("Remove “Show”?").assertIsDisplayed()
        compose.onNodeWithText("This podcast has 2 protected episodes.", substring = true).assertIsDisplayed()
        listOf("Keep podcast, stop updates", "Remove anyway", "Cancel").forEach { compose.onNodeWithText(it).assertIsDisplayed().performClick() }
        assertEquals(listOf("keep", "remove", "close"), chosen)
    }

    @Test
    fun withoutProtectedEpisodes_theQuestionIsTheUsualOne() {
        show(protectedEpisodes = 0)
        compose.onAllNodesWithText("Keep podcast, stop updates").assertCountEquals(0)
        compose.onNodeWithText("Unsubscribe from “Show”?").assertIsDisplayed()
        listOf("Unsubscribe", "Cancel").forEach { compose.onNodeWithText(it).performClick() }
        assertEquals(listOf("remove", "close"), chosen)
    }

    @Test
    fun aPodcastWithoutUpdates_cannotBeStoppedAgain() {
        show(protectedEpisodes = 1, isStopped = true)
        compose.onAllNodesWithText("Keep podcast, stop updates").assertCountEquals(0)
        compose.onNodeWithText("Remove anyway").assertIsDisplayed()
    }
}
