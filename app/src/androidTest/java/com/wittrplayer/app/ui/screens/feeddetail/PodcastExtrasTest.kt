package com.wittrplayer.app.ui.screens.feeddetail

import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.datastore.preferences.core.edit
import com.wittrplayer.app.AppShell
import com.wittrplayer.app.MainActivity
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.EpisodeFilter
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.di.settingsStore
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import com.wittrplayer.app.widget.FeedListWidgetFactory
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * The small additions around a podcast, in the real app: the filter of its list, "Support this show", the number of unplayed
 * episodes in the left panel, and the closed categories that are remembered.
 */
class PodcastExtrasTest {

    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val db: WittrPlayerDatabase by lazy {
        val dao = EntryPointAccessors.fromApplication(compose.activity, FeedListWidgetFactory.Dependencies::class.java).episodeDao
        dao.javaClass.getDeclaredField("__db").apply { isAccessible = true }.get(dao) as WittrPlayerDatabase
    }
    private val settings get() = compose.activity.applicationContext.settingsStore
    private var categoryId = 0L
    private var feedId = 0L
    private var plainId = 0L
    private val changed = listOf(AppSettings.SHOW_UNPLAYED_COUNTS, AppSettings.REMEMBER_CLOSED_CATEGORIES, AppSettings.CLOSED_CATEGORIES)

    @Before
    fun fill() = runBlocking {
        settings.edit { prefs -> changed.forEach { prefs.remove(it) } }
        categoryId = db.categoryDao().addAtEnd(CategoryEntity(name = "Extras category"))
        feedId = db.feedDao().upsertFeed(FeedEntity(
            url = "http://127.0.0.1:1/extras", title = "Extras podcast", primaryCategoryId = categoryId, autoUpdate = false,
            fundingUrl = "https://example.com/donate", fundingText = "Buy the hosts a coffee"
        ))
        plainId = db.feedDao().upsertFeed(FeedEntity(url = "http://127.0.0.1:1/plain", title = "Plain podcast", primaryCategoryId = categoryId, autoUpdate = false))
        // One played and on the phone, two unplayed and on the phone, one unplayed and not downloaded
        db.episodeDao().insertEpisodes(listOf(
            episode(1, PlayState.PLAYED, DownloadStateEnum.DOWNLOADED), episode(2, PlayState.NEW, DownloadStateEnum.DOWNLOADED),
            episode(3, PlayState.IN_PROGRESS, DownloadStateEnum.DOWNLOADED), episode(4, PlayState.NEW, DownloadStateEnum.NOT_DOWNLOADED)
        ))
        db.episodeDao().insertEpisodes(listOf(episode(5, PlayState.PLAYED, DownloadStateEnum.NOT_DOWNLOADED).copy(feedId = plainId)))
        compose.runOnUiThread { compose.activity.setContent { WittrPlayerTheme { AppShell(MutableStateFlow<Screen?>(null)) } } }
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Podcasts")).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun episode(n: Int, playState: PlayState, downloadState: DownloadStateEnum) = EpisodeEntity(
        feedId = feedId, guid = "g$n", title = "Extras episode $n", url = "http://127.0.0.1:1/$n.mp3", pubDate = 1_700_000_000_000L + n, duration = 120_000,
        playState = playState, downloadState = downloadState, localFilePath = "/nowhere/$n.mp3".takeIf { downloadState == DownloadStateEnum.DOWNLOADED }
    )

    @After
    fun remove() = runBlocking {
        settings.edit { prefs -> changed.forEach { prefs.remove(it) } }
        listOf(feedId, plainId).forEach { id -> db.feedDao().getFeedById(id)?.let { db.feedDao().deleteFeed(it) } }
        db.categoryDao().getAllCategoriesList().filter { it.id == categoryId }.forEach { db.categoryDao().deleteCategory(it) }
        Unit
    }

    private fun isShown(text: String) = compose.onAllNodes(hasText(text)).let { nodes -> nodes.fetchSemanticsNodes().indices.any { nodes[it].isDisplayed() } }

    /** Scrolls to it when it is further down a list. */
    private fun find(text: String) = compose.waitUntil("$text is shown", 10_000) {
        isShown(text) || compose.onAllNodes(hasScrollToNodeAction()).let { lists ->
            lists.fetchSemanticsNodes().indices.forEach { runCatching { lists[it].performScrollToNode(hasText(text)) } }
            isShown(text)
        }
    }

    private fun tap(text: String) {
        find(text)
        val nodes = compose.onAllNodes(hasText(text))
        nodes[nodes.fetchSemanticsNodes().indices.first { nodes[it].isDisplayed() }].performClick()
        compose.waitForIdle()
    }

    private fun openPanel() {
        compose.onNodeWithContentDescription("Podcasts").performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Close panel")).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun open(podcast: String) {
        openPanel()
        tap(podcast)
        compose.waitUntil("the podcast is open", 10_000) { compose.onAllNodes(hasContentDescription("Back")).fetchSemanticsNodes().size == 1 }
    }

    private fun menu(item: String) {
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNodeWithText(item).performClick()
        compose.waitForIdle()
    }

    private fun stored() = runBlocking { db.feedDao().getFeedById(feedId)!!.episodeFilter }

    @Test
    fun theFilter_showsWhatItSays_isRememberedWithThePodcast_andSaysThatItIsOn() {
        open("Extras podcast")
        find("Extras episode 1")
        menu("Unplayed only")
        compose.waitUntil("the played one is gone", 10_000) { !isShown("Extras episode 1") && stored() == EpisodeFilter.UNPLAYED }
        compose.onNodeWithText("Unplayed only: 3 of 4").assertIsDisplayed()
        for (n in 2..4) find("Extras episode $n")
        // All of them still count in the tab
        compose.onNodeWithText("Episodes (4)").assertIsDisplayed()

        menu("Downloaded only")
        compose.waitUntil("only what is on the phone", 10_000) { !isShown("Extras episode 4") && stored() == EpisodeFilter.DOWNLOADED }
        compose.onNodeWithText("Downloaded only: 3 of 4").assertIsDisplayed()

        tap("Show all")
        compose.waitUntil("everything is back", 10_000) { stored() == null }
        for (n in 1..4) find("Extras episode $n")
        compose.onAllNodesWithText("Downloaded only: 3 of 4").assertCountEquals(0)
        // The other podcast was never touched
        assertNull(runBlocking { db.feedDao().getFeedById(plainId)!!.episodeFilter })
    }

    @Test
    fun whenNothingMatches_theScreenSaysSo_andOffersShowAll() {
        runBlocking { db.feedDao().setEpisodeFilter(plainId, EpisodeFilter.DOWNLOADED) }
        open("Plain podcast")
        compose.waitUntil("the notice is there", 10_000) { isShown("No downloaded episodes. The podcast has 1 episode.") }
        compose.onAllNodesWithText("Extras episode 5").assertCountEquals(0)
        tap("Show all")
        find("Extras episode 5")
        assertNull(runBlocking { db.feedDao().getFeedById(plainId)!!.episodeFilter })
    }

    @Test
    fun supportThisShow_isThereInThePublishersWords_andNeverForAPodcastWithoutALink() {
        open("Extras podcast")
        find("Buy the hosts a coffee")
    }

    @Test
    fun aPodcastWithoutALink_hasNoSuchButton() {
        open("Plain podcast")
        find("Extras episode 5")
        compose.onAllNodesWithText("Buy the hosts a coffee").assertCountEquals(0)
        compose.onAllNodesWithText("Support this show").assertCountEquals(0)
    }

    @Test
    fun withoutWordsOfThePublisher_theButtonSaysSupportThisShow() {
        runBlocking { db.feedDao().upsertFeed(db.feedDao().getFeedById(plainId)!!.copy(fundingUrl = "https://example.com/plain")) }
        open("Plain podcast")
        find("Support this show")
    }

    @Test
    fun theLeftPanel_showsHowManyAreUnplayedOnThePhone_onlyWhenAsked_andNothingAtZero() {
        assertEquals(mapOf(feedId to 2), runBlocking { db.episodeDao().getUnplayedOnPhoneCounts().first().filter { it.feedId in setOf(feedId, plainId) }.associate { it.feedId to it.count } })
        openPanel()
        find("Extras podcast")
        compose.onAllNodes(hasContentDescription("unplayed on this phone", substring = true)).assertCountEquals(0)   // off by default

        runBlocking { settings.edit { it[AppSettings.SHOW_UNPLAYED_COUNTS] = true } }
        compose.waitUntil("the number is there", 10_000) { compose.onAllNodes(hasContentDescription("2 unplayed on this phone")).fetchSemanticsNodes().isNotEmpty() }
        find("Plain podcast")
        // A number in the row of the podcast with two, none in the row of the one without
        fun numbersBeside(podcast: String): Int {
            val row = compose.onNodeWithText(podcast).fetchSemanticsNode().boundsInRoot
            return compose.onAllNodes(hasContentDescription("unplayed on this phone", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
                .count { it.boundsInRoot.height > 0 && it.boundsInRoot.center.y in row.top..row.bottom }
        }
        assertEquals(0, numbersBeside("Plain podcast"))
        find("Extras podcast")
        assertEquals(1, numbersBeside("Extras podcast"))
    }

    @Test
    fun aClosedCategory_isRemembered_unlessThatIsSwitchedOff() {
        openPanel()
        tap("Extras category")
        compose.waitUntil("it is closed and stored", 10_000) { !isShown("Extras podcast") && runBlocking { settings.data.first()[AppSettings.CLOSED_CATEGORIES] } == setOf("$categoryId") }
        tap("Extras category")
        compose.waitUntil("nothing is closed any more", 10_000) { runBlocking { settings.data.first()[AppSettings.CLOSED_CATEGORIES] }.isNullOrEmpty() }
        find("Extras podcast")

        // Off: it still closes, but nothing is kept for the next start
        runBlocking { settings.edit { it[AppSettings.REMEMBER_CLOSED_CATEGORIES] = false } }
        find("Extras category")
        tap("Extras category")
        compose.waitUntil("it is closed", 10_000) { !isShown("Extras podcast") }
        assertEquals(true, runBlocking { settings.data.first()[AppSettings.CLOSED_CATEGORIES] }.isNullOrEmpty())
    }
}
