package com.wittrplayer.app.ui.screens.myepisodes

import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.wittrplayer.app.AppShell
import com.wittrplayer.app.MainActivity
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.repository.silence
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import com.wittrplayer.app.widget.FeedListWidgetFactory
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * Selecting several episodes in the real app: a long press or "Select" starts it, the bar counts, and each action goes the way it
 * does for one episode. Deleting asks first and says how many, and a protected episode keeps its file.
 */
class SelectEpisodesTest {

    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val db: WittrPlayerDatabase by lazy {
        val dao = EntryPointAccessors.fromApplication(compose.activity, FeedListWidgetFactory.Dependencies::class.java).episodeDao
        dao.javaClass.getDeclaredField("__db").apply { isAccessible = true }.get(dao) as WittrPlayerDatabase
    }
    private var feedId = 0L
    private var ids = emptyList<Long>()
    private lateinit var folder: File

    @Before
    fun fill() = runBlocking {
        feedId = db.feedDao().upsertFeed(FeedEntity(url = "http://127.0.0.1:1/select", title = "Select podcast", autoUpdate = false))
        folder = File(compose.activity.getExternalFilesDir(null), "podcasts/$feedId").apply { mkdirs() }
        // Three on the phone, the second of them protected
        ids = db.episodeDao().insertEpisodes((1..3).map { n ->
            val file = File(folder, "$n.wav").apply { writeBytes(silence(2)) }
            EpisodeEntity(
                feedId = feedId, guid = "g$n", title = "Select episode $n", url = "http://127.0.0.1:1/$n.wav", pubDate = 1_700_000_000_000L + n, duration = 120_000,
                downloadState = DownloadStateEnum.DOWNLOADED, localFilePath = file.path, isProtected = n == 2
            )
        })
        for (id in ids) {
            db.episodeDao().joinMyEpisodes(id, 1)
            db.episodeDao().appendToMyEpisodes(id, false)
        }
        db.episodeDao().reorderMyEpisodes(ids)   // at the top, whatever an emulator has in the list already
        db.queueSnapshotDao().deactivateAllSnapshots()
        compose.runOnUiThread { compose.activity.setContent { WittrPlayerTheme { AppShell(MutableStateFlow<Screen?>(null)) } } }
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Select episode 1")).fetchSemanticsNodes().isNotEmpty() }
    }

    @After
    fun remove() = runBlocking {
        db.queueSnapshotDao().deactivateAllSnapshots()
        db.feedDao().getFeedById(feedId)?.let { db.feedDao().deleteFeed(it) }
        folder.deleteRecursively()
        Unit
    }

    private fun episode(n: Int) = runBlocking { db.episodeDao().getEpisodeById(ids[n - 1])!! }

    /** The card, not the row that Up next has for the same episode once it waits there. */
    private fun card(n: Int) = compose.onNode(hasText("Select episode $n") and hasClickAction())

    private fun longPress(n: Int) {
        card(n).performTouchInput { longClick() }
        compose.waitForIdle()
    }

    private fun tap(n: Int) {
        card(n).performClick()
        compose.waitForIdle()
    }

    private fun act(action: String) {
        compose.onNodeWithContentDescription("Actions for the selected episodes").performClick()
        compose.onNodeWithText(action).performClick()
        compose.waitForIdle()
    }

    private fun waitFor(what: String, condition: () -> Boolean) = compose.waitUntil("$what", 10_000) { condition() }

    @Test
    fun aLongPressStartsSelecting_aTapTicksMore_andBackEndsIt() {
        longPress(1)
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        // Nothing on a card can be hit by accident meanwhile, and a tap ticks instead of opening the details
        compose.onAllNodesWithContentDescription("More options").assertCountEquals(0)
        tap(3)
        compose.onNodeWithText("2 selected").assertIsDisplayed()
        tap(3)
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithContentDescription("Select all").performClick()
        waitFor("everything is ticked") { compose.onAllNodes(hasText(" selected", substring = true)).fetchSemanticsNodes().isNotEmpty() && !isShown("1 selected") }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText("My Episodes").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithContentDescription("More options").fetchSemanticsNodes().size >= 3)
    }

    private fun isShown(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun selectInTheMenuOfACard_startsSelectingWithThatCard() {
        compose.waitForIdle()
        val title = compose.onNodeWithText("Select episode 2").fetchSemanticsNode().boundsInRoot.top
        val menus = compose.onAllNodesWithContentDescription("More options")
        val tops = menus.fetchSemanticsNodes().map { it.boundsInRoot.top }
        menus[tops.indices.filter { tops[it] > title }.minByOrNull { tops[it] }!!].performClick()
        compose.onNodeWithText("Select").performClick()
        compose.onNodeWithText("1 selected").assertIsDisplayed()
    }

    @Test
    fun deleting_asksFirstAndSaysHowMany_andNeverDeletesAProtectedEpisode() {
        longPress(1)
        tap(2)
        tap(3)
        act("Delete download")
        compose.onNodeWithText("Delete 2 downloads?").assertIsDisplayed()
        compose.onNodeWithText("1 protected episode is kept.", substring = true).assertIsDisplayed()
        // Nothing has gone before the answer
        assertEquals(List(3) { DownloadStateEnum.DOWNLOADED }, (1..3).map { episode(it).downloadState })
        compose.onNodeWithText("Delete").performClick()
        waitFor("the two files are gone") { episode(1).downloadState != DownloadStateEnum.DOWNLOADED && episode(3).downloadState != DownloadStateEnum.DOWNLOADED }
        assertEquals(DownloadStateEnum.DOWNLOADED, episode(2).downloadState)
        assertTrue(File(folder, "2.wav").exists())
        assertTrue(!File(folder, "1.wav").exists() && !File(folder, "3.wav").exists())
    }

    @Test
    fun cancellingTheQuestion_deletesNothing() {
        longPress(1)
        act("Delete download")
        compose.onNodeWithText("Delete 1 download?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertEquals(DownloadStateEnum.DOWNLOADED, episode(1).downloadState)
        assertTrue(File(folder, "1.wav").exists())
    }

    @Test
    fun markPlayed_marksTheSelectedOnes_andUndoPutsThemBack() {
        longPress(1)
        tap(3)
        act("Mark played")
        waitFor("both are played") { episode(1).playState == PlayState.PLAYED && episode(3).playState == PlayState.PLAYED }
        assertEquals(PlayState.NEW, episode(2).playState)
        waitFor("Undo is offered") { isShown("Marked 2 episodes as played") }
        compose.onNodeWithText("Undo").performClick()
        waitFor("both are new again, and back in My Episodes") {
            episode(1).playState == PlayState.NEW && episode(3).playState == PlayState.NEW && episode(1).isInMyEpisodes && episode(3).isInMyEpisodes
        }
    }

    @Test
    fun removeFromMyEpisodes_andAddToUpNext_takeAllSelected_inTheOrderOfTheList() {
        longPress(3)
        tap(1)
        act("Add to Up next")
        waitFor("both wait in Up next") {
            runBlocking { db.queueSnapshotDao().getActiveSnapshotOnce()?.let { db.queueSnapshotDao().getSnapshotItemsList(it.id) }.orEmpty().map { it.episodeId } } ==
                listOf(ids[0], ids[2])
        }
        longPress(1)
        tap(2)
        act("Remove from My Episodes")
        waitFor("both left the list") { !episode(1).isInMyEpisodes && !episode(2).isInMyEpisodes }
        assertTrue(episode(3).isInMyEpisodes)
        waitFor("Undo is offered") { isShown("Removed 2 from My Episodes") }
        compose.onNodeWithText("Undo").performClick()
        waitFor("they are back in their places") { runBlocking { db.episodeDao().getMyEpisodesIds().filter { it in ids } } == ids }
    }

    @Test
    fun whileReordering_aLongPressSelectsNothing() {
        compose.onAllNodesWithContentDescription("Menu")[0].performClick()
        compose.onNodeWithText("Reorder").performClick()
        compose.waitForIdle()
        longPress(1)
        compose.onAllNodes(hasText(" selected", substring = true)).assertCountEquals(0)
        // It counts as a tap there, which opens the details as always. Back, and the handles are still there
        compose.waitUntil("the details are open", 10_000) { isShown("Episode details") }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil("back on the list", 10_000) { isShown("Done") }
        compose.onAllNodes(hasText(" selected", substring = true)).assertCountEquals(0)
        assertTrue(compose.onAllNodesWithContentDescription("Drag to reorder", useUnmergedTree = true).fetchSemanticsNodes().size >= 3)
    }
}
