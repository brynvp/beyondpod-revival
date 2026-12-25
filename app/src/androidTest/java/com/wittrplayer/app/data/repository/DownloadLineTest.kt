package com.wittrplayer.app.data.repository

import kotlinx.coroutines.flow.first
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
        bed.runner.watchIntervalMs = 500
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

    /** The server takes each of the [HANGING] requests and then sends nothing. */
    @Test
    fun moreHangingDownloadsThanPlaces_doNotHoldUpTheOthers() = runBlocking {
        val (dead, hanging) = feed("Dead", HANGING, 1, "silent")
        val (alive, working) = feed("Alive", 5, 101, "")
        val watch = launch(Dispatchers.IO) { bed.runner.run() }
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
    fun fiveHangingDownloads_doNotHoldUpTheSixth() = runBlocking {
        val (dead, hanging) = feed("Dead", 5, 1, "silent")
        val (alive, good) = feed("Alive", 1, 101, "")
        bed.downloads.autoDownloadNewEpisodes(dead, mobileAllowed = true)
        val watch = launch(Dispatchers.IO) { bed.runner.run() }
        withTimeout(10_000) { while (bed.server.requests.size < 5) delay(50) }
        bed.downloads.autoDownloadNewEpisodes(alive, mobileAllowed = true)
        awaitDownloaded(good, 10_000)
        assertTrue("waiting its turn is no failure", hanging.none { bed.episode(it).downloadState == DownloadStateEnum.FAILED })
        watch.cancelAndJoin()
    }

    /**
     * While places are free nobody waits, so nobody has to give way. New downloads that arrive one after the other once made a
     * server that is slow to start lose its place again and again, and fail after seconds.
     */
    @Test
    fun withPlacesFree_aDownloadThatGetsNoDataYet_keepsItsPlace() = runBlocking {
        val (dead, hanging) = feed("Dead", 2, 1, "silent")
        bed.downloads.autoDownloadNewEpisodes(dead, mobileAllowed = true)
        val watch = launch(Dispatchers.IO) { bed.runner.run() }
        withTimeout(10_000) { while (bed.server.requests.size < 2) delay(50) }
        val others = (0 until 12).flatMap { n ->
            delay(400)
            val (alive, ids) = feed("Alive$n", 1, 101 + n, "")
            bed.downloads.autoDownloadNewEpisodes(alive, mobileAllowed = true)
            ids
        }
        awaitDownloaded(others, 10_000)
        assertTrue("still trying", hanging.all { bed.episode(it).downloadState == DownloadStateEnum.DOWNLOADING })
        assertEquals("each was asked for once", 2, bed.server.requests.count { "silent" in it })
        watch.cancelAndJoin()
    }

    /** A slow server is no hanging one. */
    @Test
    fun slowDownloads_finish_whileOthersWait() = runBlocking {
        val (feed, slow) = feed("Slow", 7, 1, "drip")
        bed.downloads.autoDownloadNewEpisodes(feed, mobileAllowed = true)
        val watch = launch(Dispatchers.IO) { bed.runner.run() }
        awaitDownloaded(slow, 30_000)
        assertEquals("each was fetched once", 7, bed.server.requests.size)
        watch.cancelAndJoin()
    }

    @Test
    fun hangingDownloadsOfTheUser_doNotHoldUpTheOthersEither() = runBlocking {
        val feed = bed.addFeed()
        val watch = launch(Dispatchers.IO) { bed.runner.run() }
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
        bed.runner.watchIntervalMs = 60_000   // nothing gives way during this test
        bed.downloads.autoDownloadNewEpisodes(alive, mobileAllowed = true)
        val watch = launch(Dispatchers.IO) { bed.runner.run() }
        withTimeout(10_000) { while (bed.server.requests.size < 5) delay(50) }
        delay(1_000)
        assertEquals("waits, because every place is taken", 5, bed.server.requests.size)
        assertEquals(DownloadProgress.Stage.WAITING, bed.downloads.getActiveDownloads().first().single { it.episode.id == ids.single() }.progress.stage)
        bed.downloads.enqueueDownload(ids.single(), mobileAllowed = true)
        awaitDownloaded(ids, 5_000)
        watch.cancelAndJoin()
    }

    /**
     * The work that Android allows without a time limit is for what the user asked for, and for nothing else (the owner's
     * choice of 2026-12-25). Automatic downloads have the ordinary jobs.
     */
    @Test
    fun theWorkForTheUser_downloadsNothingElse() = runBlocking {
        val (auto, automatic) = feed("Auto", 2, 1, "drip")
        bed.downloads.autoDownloadNewEpisodes(auto, mobileAllowed = true)
        val own = bed.addEpisode(bed.addFeed(), 201)
        bed.downloads.enqueueDownload(own, mobileAllowed = true)
        val forUser = launch(Dispatchers.IO) { bed.runner.run(onlyForUser = true) }
        awaitDownloaded(listOf(own), 10_000)
        delay(1_500)
        assertEquals("only what the user asked for", 1, bed.server.requests.size)
        assertTrue("waiting is no failure", automatic.all { bed.episode(it).run { downloadState == DownloadStateEnum.DOWNLOADING && downloadError == null } })

        // An ordinary job comes, and Android ends it again
        val forAll = launch(Dispatchers.IO) { bed.runner.run() }
        withTimeout(10_000) { while (bed.server.sent.values.sum() < TestServer.AUDIO.size + 10_000) delay(50) }
        forAll.cancelAndJoin()
        delay(1_000)
        val sent = bed.server.sent.values.sum()
        delay(1_500)
        assertEquals("the automatic ones stopped with their job", sent, bed.server.sent.values.sum())
        assertTrue(automatic.all { bed.episode(it).run { downloadState == DownloadStateEnum.DOWNLOADING && downloadError == null } })

        // What the user asks for meanwhile still starts at once
        val another = bed.addEpisode(bed.addFeed(), 202)
        bed.downloads.enqueueDownload(another, mobileAllowed = true)
        awaitDownloaded(listOf(another), 10_000)
        forUser.cancelAndJoin()
        bed.finishDownloads()
        awaitDownloaded(automatic, 1_000)
    }

    private suspend fun DownloadRepositoryImpl.getActiveDownloadsNow() = getActiveDownloads().first()

    private companion object { const val HANGING = 20 }
}
