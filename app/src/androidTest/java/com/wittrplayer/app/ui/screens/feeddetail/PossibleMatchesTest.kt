package com.wittrplayer.app.ui.screens.feeddetail

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.google.gson.Gson
import com.wittrplayer.app.data.repository.DownloadTestBed
import com.wittrplayer.app.data.repository.LatestEpisode
import com.wittrplayer.app.data.repository.PodcastSearchRepository
import com.wittrplayer.app.data.repository.PodcastSearchResult
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Two podcasts with the same name can be told apart, and none is chosen for the user. */
class PossibleMatchesTest {

    @get:Rule val compose = createComposeRule()

    private fun match(id: Long, publisher: String, latest: LatestEpisode? = null) =
        PodcastSearchResult("The Show", publisher, "", "https://example.com/$id", "", id, latest)

    @Test
    fun publisherAndLatestEpisode_areShown_andTheUserConfirms() {
        val used = mutableListOf<PodcastSearchResult>()
        val matches = listOf(match(1, "Radio One", LatestEpisode("Goodbye", 1_600_000_000_000L)), match(2, "Someone Else"))
        compose.setContent { FindPodcastDialog("The Show", FindPodcast.Found(matches), onUse = { used += it }, onClose = {}) }
        compose.onNodeWithText("Possible matches").assertIsDisplayed()
        compose.onNodeWithText("Sep 13, 2020: Goodbye", substring = true).assertIsDisplayed()
        compose.onNode(hasClickAction() and hasText("Someone Else")).assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Latest episode not known").assertIsDisplayed()
        assertEquals(emptyList<PodcastSearchResult>(), used)
        compose.onNodeWithText("Use it").performClick()
        assertEquals(listOf(matches[1]), used)
    }

    @Test
    fun theDirectory_givesTheLatestEpisodes_orNone() = runBlocking {
        val bed = DownloadTestBed()
        try {
            val search = PodcastSearchRepository(OkHttpClient(), Gson()).apply { lookupUrl = bed.server.url("/lookup") }
            bed.server.pages["/lookup?id=1,2&entity=podcastEpisode&limit=1"] = """{"resultCount":3,"results":[
                {"wrapperType":"track","kind":"podcast","collectionId":1,"trackName":"The Show"},
                {"wrapperType":"podcastEpisode","kind":"podcast-episode","collectionId":1,"trackName":"Goodbye","releaseDate":"2020-09-13T12:26:40Z"}]}"""
            val found = search.withLatestEpisodes(listOf(match(1, "Radio One"), match(2, "Someone Else")))
            assertEquals(listOf(LatestEpisode("Goodbye", 1_600_000_000_000L), null), found.map { it.latestEpisode })

            search.lookupUrl = bed.server.url("/busy")
            assertEquals(listOf(match(1, "Radio One")), search.withLatestEpisodes(listOf(match(1, "Radio One"))))
        } finally {
            bed.close()
        }
    }
}
