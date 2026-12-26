package com.wittrplayer.app.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import com.wittrplayer.app.data.settings.MiniPlayerSize
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.screens.settings.FLOATING_MINI_PLAYER_NOTE
import com.wittrplayer.app.ui.screens.settings.FLOATING_MINI_PLAYER_TITLE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two looks of the mini player in the real app. The bar stands below the screens, from edge to edge. The floating card stands over
 * the bottom of a screen with a gap around it: the screen goes on behind it, and still everything on a screen can be scrolled clear of it.
 * Messages stand above the player in both.
 */
class FloatingPlayerTest : PlayingApp() {

    private val gap get() = 10f * compose.density.density

    private fun scrollEverythingToItsEnd() {
        val lists = compose.onAllNodes(hasScrollAction())
        for (index in lists.fetchSemanticsNodes().indices) repeat(3) {
            val node = runCatching { lists[index].fetchSemanticsNode() }.getOrNull() ?: return@repeat
            if (!node.layoutInfo.isPlaced || node.config.getOrNull(SemanticsActions.ScrollBy) == null) return@repeat
            runCatching { lists[index].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) } }
            compose.waitForIdle()
        }
    }

    /** What can be tapped on the screen and stands behind the mini player. Its own buttons do not count. */
    private fun behindThePlayer(): List<String> {
        val player = compose.onNodeWithTag("mini_player").fetchSemanticsNode()
        val card = player.boundsInRoot
        fun isOfPlayer(node: SemanticsNode) = generateSequence(node) { it.parent }.any { it.id == player.id }
        return compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { node ->
            val bounds = node.boundsInRoot
            node.layoutInfo.isPlaced && !isOfPlayer(node) && bounds.height > 0 && bounds.width > 0 &&
                minOf(bounds.bottom, card.bottom) - maxOf(bounds.top, card.top) > 2f && minOf(bounds.right, card.right) - maxOf(bounds.left, card.left) > 2f
        }.map { node ->
            val text = node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString { it.text }
            val description = node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)?.joinToString()
            "${text ?: description ?: "something"} at ${node.boundsInRoot}"
        }
    }

    @Test
    fun off_itIsTheBarAtTheBottom_on_itIsACardWithAGapAround_atOnce_inBothSizes() {
        play()
        for (size in MiniPlayerSize.entries) {
            setLook(floating = false, size)
            waitForPlayer()
            val bar = player()
            assertEquals("the bar goes from edge to edge", root().left, bar.left)
            assertEquals(root().right, bar.right)
            assertEquals("and down to the bottom", root().bottom, bar.bottom)

            setLook(floating = true, size)
            compose.waitUntil("the look changes at once", 5_000) { player().left > root().left }
            waitForPlayer()
            val card = player()
            assertEquals("a gap at the left", gap, card.left - root().left, 1.5f)
            assertEquals("a gap at the right", gap, root().right - card.right, 1.5f)
            assertTrue("a gap below it, above the buttons of Android: $card in ${root()}", root().bottom - card.bottom >= gap - 1.5f)
            // The same content in both: the title, what is left, and the buttons of this size
            assertTrue(isShown("1 min left") || isShown("2 min left"))
            assertEquals(1, shownCount("Fast forward"))
            assertEquals(if (size == MiniPlayerSize.LARGE) 1 else 0, shownCount("Rewind"))
            // As tall as the bar, less the room that the bar keeps for the buttons of Android
            assertTrue("the card is not taller than the bar: $card and $bar", card.height <= bar.height + 1f)
        }
    }

    @Test
    fun aListScrollsBehindTheCard_andItsLastItemScrollsClearOfIt() {
        play()
        setLook(floating = true)
        waitForPlayer()
        val card = player()
        // My Episodes has twelve cards, more than fit: at the top of the list one of them stands behind the player
        val behind = (1..12).mapNotNull { n ->
            compose.onAllNodes(hasText("Player episode $n")).fetchSemanticsNodes().firstOrNull()?.takeIf { it.layoutInfo.isPlaced }?.boundsInRoot
        }
        assertTrue("the list goes on below the top of the card: $behind and $card", behind.any { it.bottom > card.top } || behindThePlayer().isNotEmpty())

        scrollEverythingToItsEnd()
        assertTrue("the last episode is on screen", isShown("Player episode 12"))
        assertEquals("nothing of the list is behind the card at its end", emptyList<String>(), behindThePlayer())

        // The list of a podcast
        tapDescription("Podcasts")
        compose.waitUntil(10_000) { shownCount("Close panel") == 1 }
        tap("Player podcast")
        compose.waitUntil("the podcast is open", 10_000) { shownCount("Back") == 1 && shownCount("Close panel") == 0 }
        waitForPlayer()
        scrollEverythingToItsEnd()
        assertEquals("nothing of the podcast's list is behind the card at its end", emptyList<String>(), behindThePlayer())
    }

    @Test
    fun aMessageStandsAboveThePlayer_inBothLooks() {
        play()
        for (floating in listOf(false, true)) {
            setLook(floating)
            waitForPlayer()
            // Removing an episode from My Episodes offers "Undo"
            val number = if (floating) 3 else 2
            val title = compose.onAllNodes(hasText("Player episode $number")).fetchSemanticsNodes().first().boundsInRoot.top
            val menus = compose.onAllNodes(hasContentDescription("More options"))
            val tops = menus.fetchSemanticsNodes().map { it.boundsInRoot.top }
            menus[tops.indices.filter { tops[it] > title }.minByOrNull { tops[it] }!!].performClick()
            tap("Remove from My Episodes")
            compose.waitUntil("the message is there", 5_000) { isShown("Undo") }
            val message = compose.onAllNodes(hasText("Undo")).fetchSemanticsNodes().first().boundsInRoot
            assertTrue("the message stands above the player: $message and ${player()}", message.bottom <= player().top + 1f)
            tap("Undo")
            compose.waitUntil("the message is gone", 10_000) { !isShown("Undo") }
        }
    }

    @Test
    fun onEveryScreen_whatCanBeTapped_scrollsClearOfTheCard_alsoWithLargeText() {
        play()
        setLook(floating = true)
        val found = mutableListOf<String>()
        fun look(where: String) {
            waitForPlayer()
            scrollEverythingToItsEnd()
            behindThePlayer().forEach { found += "${(fontScale * 100).toInt()}% $where: $it" }
            compose.brokenWords().forEach { found += "${(fontScale * 100).toInt()}% $where breaks a word: $it" }
        }
        for (scale in listOf(1f, 2f)) {
            compose.runOnIdle { fontScale = scale }
            compose.waitUntil("My Episodes at $scale", 10_000) { shownCount("Podcasts") == 1 }
            look("My Episodes")

            tapDescription("Podcasts")
            compose.waitUntil(10_000) { shownCount("Close panel") == 1 }
            tap("Player podcast")
            compose.waitUntil("the podcast is open", 10_000) { shownCount("Back") == 1 && shownCount("Close panel") == 0 }
            look("a podcast")
            tap("Settings")
            compose.waitUntil("its settings are open", 10_000) { shownCount("Back") == 1 }
            look("the settings of a podcast")
            back()
            compose.waitUntil(10_000) { shownCount("Close panel") == 1 }
            back()
            compose.waitUntil(10_000) { shownCount("Close panel") == 0 }

            // The list is at its end from the look above
            tap("Player episode 12")
            compose.waitUntil("the details are open", 10_000) { shownCount("Back") == 1 }
            look("Episode details")
            back()

            for ((destination, title) in listOf(
                Screen.AllPublished to "Manage podcasts", Screen.Downloads to "Downloads", Screen.SmartPlaylists to "Smart Playlists",
                Screen.Settings to "Settings", Screen.PodcastSearch to "Search Podcasts", Screen.AddFeed to "Add Podcast",
                Screen.AddFolderFeed to "Add Folder", Screen.CategoryManagement to "Manage Categories", Screen.BackupRestore to "Backup & Restore",
                Screen.About to "About", Screen.Help to "Help", Screen.Licences to "Open-source licences"
            )) {
                compose.runOnIdle { screen.value = destination }
                compose.waitUntil("$title is open", 10_000) { isShown(title) && shownCount("Back") == 1 }
                look(title)
            }
            compose.runOnIdle { screen.value = Screen.MyEpisodes }
            compose.waitUntil("back on My Episodes", 10_000) { shownCount("Podcasts") == 1 }
        }
        assertEquals("behind the floating mini player:\n" + found.distinct().joinToString("\n"), 0, found.distinct().size)
    }

    @Test
    fun theSettingIsNextToTheSize_withItsExplanation_andSwitchesTheLook() {
        play()
        waitForPlayer()
        assertEquals("the bar until the user chooses", root().left, player().left)
        compose.runOnIdle { screen.value = Screen.Settings }
        compose.waitUntil("Settings is open", 10_000) { isShown("Settings") && shownCount("Back") == 1 }
        val lists = compose.onAllNodes(hasScrollToNodeAction())
        compose.waitUntil("the setting is found", 10_000) {
            isShown(FLOATING_MINI_PLAYER_TITLE) || lists.fetchSemanticsNodes().indices.any {
                runCatching { lists[it].performScrollToNode(hasText(FLOATING_MINI_PLAYER_TITLE)) }.isSuccess && isShown(FLOATING_MINI_PLAYER_TITLE)
            }
        }
        assertTrue(isShown(FLOATING_MINI_PLAYER_NOTE))
        val size = compose.onAllNodes(hasText("Mini player")).fetchSemanticsNodes().first().boundsInRoot
        val look = compose.onAllNodes(hasText(FLOATING_MINI_PLAYER_TITLE)).fetchSemanticsNodes().first().boundsInRoot
        assertTrue("right below the size of the mini player: $size and $look", look.top >= size.top && look.top - size.bottom < 60 * compose.density.density)
        // The row itself, not a place on the screen: on a small phone half of it can be below the edge of the list
        fun press() = compose.onAllNodes(hasText(FLOATING_MINI_PLAYER_TITLE))[0].performSemanticsAction(SemanticsActions.OnClick)
        press()
        compose.waitUntil("the look changes at once", 5_000) { player().left > root().left }
        press()
        compose.waitUntil("and back", 5_000) { player().left == root().left }
    }
}
