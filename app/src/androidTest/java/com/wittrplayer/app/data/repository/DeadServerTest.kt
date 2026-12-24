package com.wittrplayer.app.data.repository

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import com.wittrplayer.app.data.network.Connection
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.isDownloadCancelled
import com.wittrplayer.app.service.FailureReasons
import com.wittrplayer.app.ui.components.ShownDownload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A server that is down, hangs or answers with an error never leaves an episode downloading. */
class DeadServerTest {

    private val bed = DownloadTestBed()

    @Before
    fun hurry() { bed.runner.watchIntervalMs = 100 }

    @After
    fun close() = bed.close()

    private suspend fun active() = bed.downloads.getActiveDownloads().first().map { it.episode.id }
    private suspend fun failed() = bed.downloads.getFailedDownloads().first().map { it.id }.toSet()

    @Test
    fun everyDeadServer_failsTheDownloadWithTheReason_onTheRowAndInDownloads() = runBlocking {
        val feed = bed.addFeed()
        val reasons = mapOf(
            bed.addEpisode(feed, 1, url = TestServer.deadUrl("/1.mp3")) to "cannot be reached",
            bed.addEpisode(feed, 2, "/hang.mp3") to "does not answer",
            bed.addEpisode(feed, 3, "/missing.mp3") to "error 404",
            bed.addEpisode(feed, 4, "/busy.mp3") to "error 503"
        )
        withTimeout(20_000) { reasons.keys.map { async(Dispatchers.IO) { bed.downloads.enqueueDownload(it, mobileAllowed = true) } }.awaitAll() }
        bed.finishDownloads(20_000)
        for ((id, reason) in reasons) {
            val episode = bed.episode(id)
            assertTrue("$reason in ${episode.downloadError}", reason in episode.downloadError.orEmpty())
            assertEquals(ShownDownload.FAILED, ShownDownload.of(episode, isOwnFile = false, isWaiting = false))
        }
        assertEquals(emptyList<Long>(), active())
        assertEquals(reasons.keys, failed())
    }

    /** The link leads through a server that counts listeners, as most do. The reason names that one, not the first. */
    @Test
    fun aServerInTheChainWithoutAnAddress_isNamed_andTheEpisodeRecoversByItself() = runBlocking {
        val feed = bed.addFeed(FeedEntity(
            url = "https://example.com/auto", title = "Auto", downloadStrategy = DownloadStrategy.DOWNLOAD_NEWEST, downloadCount = 2
        ))
        val ids = listOf("nowhere.test", "blocked.test").mapIndexed { i, host ->
            bed.server.redirects["/$i.mp3"] = 302 to "http://$host:9/counted.mp3"
            bed.addEpisode(feed, i, "/$i.mp3") to host
        }
        bed.downloads.autoDownloadNewEpisodes(feed, mobileAllowed = true)
        bed.finishDownloads()
        for ((id, host) in ids) {
            val reason = bed.episode(id).downloadError!!
            assertEquals(host, FailureReasons.hostIn(reason))
            assertEquals(host == "blocked.test", FailureReasons.isBlocked(reason))
            assertEquals(DownloadStateEnum.FAILED, bed.episode(id).downloadState)
        }

        // The user asks for one of them, which fails too. Then the server is back, and the next update downloads both.
        bed.downloads.enqueueDownload(ids.first().first, mobileAllowed = true)
        bed.finishDownloads()
        assertEquals(DownloadStateEnum.FAILED, bed.episode(ids.first().first).downloadState)
        assertTrue(bed.episode(ids.first().first).isManualDownload)
        bed.server.redirects.clear()
        bed.downloads.autoDownloadNewEpisodes(feed, mobileAllowed = true)
        bed.finishDownloads()
        for ((id, _) in ids) assertEquals(DownloadStateEnum.DOWNLOADED, bed.episode(id).downloadState)
    }

    @Test
    fun blockedEpisodes_neitherHoldUpOthers_norTryAgainByThemselves() = runBlocking {
        val feed = bed.addFeed()
        bed.server.redirects["/ads.mp3"] = 302 to "http://blocked.test:9/x.mp3"
        val blocked = (1..12).map { bed.addEpisode(feed, it, "/ads.mp3") }
        blocked.forEach { bed.downloads.enqueueDownload(it, mobileAllowed = true) }
        val working = bed.addEpisode(feed, 20)
        bed.downloads.enqueueDownload(working, mobileAllowed = true)
        bed.finishDownloads()
        val before = bed.server.requests.size
        bed.downloads.autoDownloadNewEpisodes(feed, mobileAllowed = true, isAfterDownload = true)
        bed.finishDownloads()
        assertEquals(before, bed.server.requests.size)
        assertEquals(DownloadStateEnum.DOWNLOADED, bed.episode(working).downloadState)
        assertEquals(blocked.toSet(), failed())
    }

    /** Nothing says "ad blocker" when it is the phone that has no internet. Such a download is no failure, it waits. */
    @Test
    fun withoutInternet_itWaitsForTheConnection() = runBlocking {
        bed.networks.become(Connection.UNMETERED, hasInternet = false)
        val id = bed.addEpisode(bed.addFeed(), 1, url = "http://blocked.test/1.mp3")
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        bed.finishDownloads()
        assertEquals(DownloadStateEnum.DOWNLOADING, bed.episode(id).downloadState)
        assertEquals(DownloadProgress.Stage.WAITING_FOR_NETWORK, bed.downloads.getActiveDownloads().first().single().progress.stage)
        assertNull(bed.episode(id).downloadError)
    }

    @Test
    fun aServerThatStopsHalfway_failsTheDownload() = runBlocking {
        val id = bed.addEpisode(bed.addFeed(), 1, "/stall.mp3")
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        assertEquals(listOf(id), active())
        val running = launch(Dispatchers.IO) { bed.runner.run() }
        withTimeout(10_000) { while (bed.downloads.getActiveDownloads().first().single().progress.bytes < 32_768) delay(20) }
        withTimeout(10_000) { while (active().isNotEmpty()) delay(50) }
        running.cancelAndJoin()
        assertEquals(DownloadStateEnum.FAILED, bed.episode(id).downloadState)
        assertTrue("does not answer" in bed.episode(id).downloadError!!)
        assertFalse(bed.folder(bed.episode(id).feedId).exists())
    }

    @Test
    fun aFailureThatCanPass_isTriedAgainByTheNextUpdate_butNotAfterADownload() = runBlocking {
        val feed = bed.addFeed(FeedEntity(
            url = "https://example.com/auto", title = "Auto", downloadStrategy = DownloadStrategy.DOWNLOAD_NEWEST, downloadCount = 1
        ))
        val id = bed.addEpisode(feed, 1, "/busy.mp3")
        suspend fun requests(isAfterDownload: Boolean): Int {
            val before = bed.server.requests.size
            bed.downloads.autoDownloadNewEpisodes(feed, mobileAllowed = true, isAfterDownload = isAfterDownload)
            bed.finishDownloads()
            assertEquals(DownloadStateEnum.FAILED, bed.episode(id).downloadState)
            return bed.server.requests.size - before
        }
        assertEquals(1, requests(isAfterDownload = false))
        assertEquals(0, requests(isAfterDownload = true))
        assertEquals(1, requests(isAfterDownload = false))
    }

    @Test
    fun aDismissedFailure_leavesTheList() = runBlocking {
        val id = bed.addEpisode(bed.addFeed(), 1, "/missing.mp3")
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        bed.finishDownloads()
        assertEquals(setOf(id), failed())
        bed.downloads.dismissFailedDownload(id)
        assertEquals(emptySet<Long>(), failed())
        assertEquals(ShownDownload.AVAILABLE, ShownDownload.of(bed.episode(id), isOwnFile = false, isWaiting = false))
    }
}
