package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.service.FailureReasons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A download that hangs, waits or fails never holds up another one. */
class DownloadLineTest {

    private val bed = DownloadTestBed()

    @Before
    fun hurry() {
        bed.downloads.checkTimeoutMs = 1_500
        bed.downloads.watchIntervalMs = 500
    }

    @After
    fun close() = bed.close()

    /** A feed that downloads its [count] episodes by itself. */
    private suspend fun feed(name: String, count: Int, firstNumber: Int, path: String): Pair<Long, List<Long>> {
        val feed = bed.addFeed(FeedEntity(
            url = "https://example.com/$name", title = name, downloadStrategy = DownloadStrategy.DOWNLOAD_NEWEST, downloadCount = count,
            maxEpisodesToKeep = 0
        ))
        return feed to List(count) { bed.addEpisode(feed, firstNumber + it, "/$path${firstNumber + it}.mp3") }
    }

    private suspend fun awaitDownloaded(ids: List<Long>, millis: Long) = withTimeout(millis) {
        while (ids.any { bed.episode(it).downloadState != DownloadStateEnum.DOWNLOADED }) delay(100)
    }

    /** Android downloads about a dozen files at once. All of [HANGING] pass the check, and then send nothing. */
    @Test
    fun moreHangingDownloadsThanPlaces_doNotHoldUpTheOthers() = runBlocking {
        val (dead, hanging) = feed("Dead", HANGING, 1, "silent")
        val (alive, working) = feed("Alive", 5, 101, "")
        val watch = launch(Dispatchers.IO) { bed.downloads.watchDownloads() }
        bed.downloads.autoDownloadNewEpisodes(dead, mobileAllowed = true)
        bed.downloads.autoDownloadNewEpisodes(alive, mobileAllowed = true)
        assertTrue("the hanging ones are all there", hanging.all { bed.episode(it).downloadState == DownloadStateEnum.DOWNLOADING })

        // What the user asks for does not wait for any of them
        val own = bed.addEpisode(bed.addFeed(), 201)
        bed.downloads.enqueueDownload(own, mobileAllowed = true)
        awaitDownloaded(listOf(own), 10_000)
        assertTrue("others still wait", bed.downloads.getActiveDownloadsNow().size > HANGING / 2)

        awaitDownloaded(working, 60_000)
        withTimeout(90_000) { while (hanging.any { bed.episode(it).downloadState != DownloadStateEnum.FAILED }) delay(200) }
        assertTrue(hanging.all { FailureReasons.isTemporary(bed.episode(it).downloadError) })
        watch.cancelAndJoin()
    }

    @Test
    fun hangingDownloadsOfTheUser_doNotHoldUpTheOthersEither() = runBlocking {
        val feed = bed.addFeed()
        val watch = launch(Dispatchers.IO) { bed.downloads.watchDownloads() }
        val hanging = (1..HANGING).map { bed.addEpisode(feed, it, "/silent$it.mp3") }
        hanging.map { launch(Dispatchers.IO) { bed.downloads.enqueueDownload(it, mobileAllowed = true) } }.forEach { it.join() }
        val own = bed.addEpisode(feed, 201)
        bed.downloads.enqueueDownload(own, mobileAllowed = true)
        awaitDownloaded(listOf(own), 30_000)
        watch.cancelAndJoin()
    }

    @Test
    fun aWaitingAutomaticDownload_startsAtOnceWhenTheUserAsksForIt() = runBlocking {
        val (dead, _) = feed("Dead", 8, 1, "silent")
        val (alive, ids) = feed("Alive", 1, 101, "")
        bed.downloads.autoDownloadNewEpisodes(dead, mobileAllowed = true)
        bed.downloads.autoDownloadNewEpisodes(alive, mobileAllowed = true)
        assertEquals("waits, because every place is taken", null, bed.episode(ids.single()).downloadId)
        bed.downloads.enqueueDownload(ids.single(), mobileAllowed = true)
        assertTrue(bed.episode(ids.single()).downloadId != null)
    }

    private suspend fun DownloadRepositoryImpl.getActiveDownloadsNow() = bed.episodes.getAllDownloadingEpisodes() + bed.episodes.getClaimedEpisodes()

    private companion object { const val HANGING = 20 }
}
