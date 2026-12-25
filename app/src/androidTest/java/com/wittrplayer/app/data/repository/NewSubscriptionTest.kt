package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import androidx.datastore.preferences.core.edit
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.settings.AppSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** What a new subscription downloads with the settings nobody changed, from a feed with a long back catalogue. */
class NewSubscriptionTest {

    private val bed = DownloadTestBed()

    @Before
    fun serveFeed(): Unit = runBlocking {
        val items = (EPISODES downTo 1).joinToString("") { n ->
            val date = LocalDate.of(2020, 1, 1).plusDays(n.toLong()).atStartOfDay().atOffset(ZoneOffset.UTC)
            """<item><title>Test episode $n</title><guid>g$n</guid><pubDate>${DateTimeFormatter.RFC_1123_DATE_TIME.format(date)}</pubDate>
                <enclosure url="${bed.server.url("/$n.mp3")}" type="audio/mpeg"/></item>"""
        }
        bed.server.pages["/feed.rss"] = """<?xml version="1.0"?><rss version="2.0"><channel><title>Long feed</title>$items</channel></rss>"""
        PlaylistRepositoryImpl(bed.db.smartPlaylistDao(), bed.episodes, bed.db.feedDao()).seedDefaultPlaylistsIfNeeded()
    }

    @After
    fun close() = bed.close()

    @Test
    fun theDefaults_downloadOnlyTheLatestEpisode_andAddItToMyEpisodes() = runBlocking {
        val feed = bed.feeds.subscribeToFeed(bed.server.url("/feed.rss")).getOrThrow()
        with(bed.db.feedDao().getFeedById(feed.id)!!) {
            assertEquals(DownloadStrategy.GLOBAL, downloadStrategy)
            assertEquals(listOf(null, null, null), listOf(downloadCount, maxEpisodesToKeep, downloadOnlyOnWifi))
        }
        assertEquals(EPISODES, bed.episodes.getEpisodesForFeedList(feed.id).size)

        // As FeedUpdateWorker does after the subscription
        bed.feeds.refreshFeed(feed.id).getOrThrow()
        bed.downloads.autoDownloadNewEpisodes(feed.id, isManualRefresh = true, mobileAllowed = true)
        val active = bed.downloads.getActiveDownloads().first().map { it.episode }
        assertEquals(listOf("g$EPISODES"), active.map { it.guid })
        bed.finishDownloads()

        // The next scheduled update
        bed.downloads.autoDownloadNewEpisodes(feed.id, mobileAllowed = true)

        assertEquals(emptyList<Long>(), bed.downloads.getActiveDownloads().first().map { it.episode.id })
        assertEquals(listOf(active.single().id), bed.downloads.getDownloadedSummaries().first().map { it.id })
        assertEquals(listOf(active.single().id), bed.episodeRepository.getMyEpisodes().first().map { it.id })
        assertEquals(
            EPISODES - 1,
            bed.episodes.getEpisodesForFeedList(feed.id).count { it.downloadState == DownloadStateEnum.NOT_DOWNLOADED }
        )
    }

    private suspend fun started(strategy: DownloadStrategy): List<String> {
        bed.settings.edit { it[AppSettings.GLOBAL_DOWNLOAD_STRATEGY] = strategy.name }
        val feed = bed.feeds.subscribeToFeed(bed.server.url("/feed.rss")).getOrThrow()
        bed.downloads.autoDownloadNewEpisodes(feed.id, mobileAllowed = true)
        return bed.downloads.getActiveDownloads().first().map { it.episode.guid }
    }

    @Test
    fun aGlobalStrategyOfManual_downloadsNothing() = runBlocking { assertEquals(emptyList<String>(), started(DownloadStrategy.MANUAL)) }

    @Test
    fun aGlobalStrategyOfInOrder_startsAtTheOldest() = runBlocking { assertEquals(listOf("g1"), started(DownloadStrategy.DOWNLOAD_IN_ORDER)) }

    @Test
    fun aFeedsOwnAgeLimit_deletesOnlyItsOwnDownloads() = runBlocking {
        val episodes = listOf(7, null).map { days ->
            val feedId = bed.addFeed(FeedEntity(url = "https://example.com/$days", title = "F", maxTrackAgeDays = days))
            val id = bed.addEpisode(feedId, 1)   // from 1970
            bed.episodes.claimDownload(id, false)
            bed.episodes.markDownloadComplete(id, "/no/such/file.mp3", 10, now = 1, addsAutomatic = false)
            id
        }
        assertEquals(1, bed.downloads.runGlobalRetentionCleanup())
        assertEquals(
            listOf(DownloadStateEnum.DELETED, DownloadStateEnum.DOWNLOADED), episodes.map { bed.episode(it).downloadState }
        )
    }

    @Test
    fun switchingToManual_keepsWhatTheUserIsDownloading() = runBlocking {
        val feedId = bed.addFeed(FeedEntity(url = "https://example.com/f", title = "F"))
        val (own, automatic) = listOf(true, false).mapIndexed { i, isManual ->
            bed.addEpisode(feedId, i + 1).also {
                bed.episodes.claimDownload(it, isManual)
            }
        }
        bed.downloads.cancelFeedDownloads(feedId)
        assertEquals(DownloadStateEnum.DOWNLOADING, bed.episode(own).downloadState)
        assertEquals(DownloadStateEnum.NOT_DOWNLOADED, bed.episode(automatic).downloadState)
    }

    private companion object { const val EPISODES = 320 }

    /** Until the welcome is over the app contacts no server by itself, so the starter podcast waits for it. */
    @Test
    fun theStarterPodcast_comesOnlyAfterTheWelcome_andNotNextToAnImportedList() = runBlocking {
        bed.server.pages["/starter"] = """<?xml version="1.0"?><rss version="2.0"><channel><title>Starter</title>
            <item><title>One</title><guid>1</guid><enclosure url="${bed.server.url("/1.mp3")}" type="audio/mpeg"/></item></channel></rss>"""
        val starter = StarterFeed(bed.feeds, bed.db.feedDao(), bed.settings).apply { url = bed.server.url("/starter") }

        org.junit.Assert.assertNull(starter.addOnFirstStart())
        org.junit.Assert.assertEquals("nothing was asked for", emptyList<String>(), bed.server.requests.toList())
        org.junit.Assert.assertNull("and it is not counted as done", bed.settings.data.first()[AppSettings.STARTER_FEED_DONE])

        bed.settings.edit { it[AppSettings.ONBOARDING_DONE] = true }
        val added = starter.addAfterWelcome()
        org.junit.Assert.assertEquals("Starter", bed.db.feedDao().getFeedById(added!!)!!.title)
        org.junit.Assert.assertNull("once only", starter.addOnFirstStart())
    }
}
