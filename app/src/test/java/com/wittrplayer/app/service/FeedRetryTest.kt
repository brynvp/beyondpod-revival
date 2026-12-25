package com.wittrplayer.app.service

import android.content.Context
import android.util.Log
import androidx.work.Data
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.test.runTest
import com.wittrplayer.app.data.local.dao.FeedDao
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.DownloadRepository
import com.wittrplayer.app.data.network.Connection
import com.wittrplayer.app.data.network.FeedHttpException
import com.wittrplayer.app.data.network.currentConnection
import com.wittrplayer.app.data.network.hasWorkingInternet
import com.wittrplayer.app.data.repository.FeedRepository
import com.wittrplayer.app.data.repository.FeedRetryPolicy
import com.wittrplayer.app.data.settings.NotificationSetting
import com.wittrplayer.app.data.local.entity.FeedProblem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class FeedRetryTest {

    private val day = 86_400_000L
    private val now = System.currentTimeMillis()
    private val healthy = FeedEntity(id = 1, url = "a", title = "A", lastUpdated = now - day, createdAt = now - 90 * day)
    private val dead = healthy.copy(id = 2, lastUpdated = now - 4 * day)

    private val feedDao = mockk<FeedDao>(relaxed = true)
    private val feedRepository = mockk<FeedRepository>()
    private val downloads = mockk<DownloadRepository>(relaxed = true)
    private val scheduler = mockk<FeedUpdateScheduler>(relaxed = true)
    private val notifications = mockk<UserNotifications>(relaxed = true)

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        mockkStatic("com.wittrplayer.app.data.network.NetworkPolicyKt")
        every { any<Context>().currentConnection() } returns Connection.UNMETERED
        every { any<Context>().hasWorkingInternet() } returns true
        every { Log.d(any(), any()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any(), any()) } returns 0
        coEvery { feedDao.getAllFeedsList() } returns listOf(healthy, dead)
        coEvery { feedDao.getFeedById(1) } returns healthy
        coEvery { feedDao.getFeedById(2) } returns dead
    }

    @After
    fun tearDown() = unmockkAll()

    private fun refreshResult(error: Throwable?) = coEvery { feedRepository.refreshFeed(any(), any()) } returns
        (if (error == null) kotlin.Result.success(null) else kotlin.Result.failure(error))

    private suspend fun run(input: Data, attempt: Int = 0): Result {
        val params = mockk<WorkerParameters>(relaxed = true) {
            every { inputData } returns input
            every { runAttemptCount } returns attempt
        }
        return FeedUpdateWorker(mockk(relaxed = true), params, feedRepository, downloads, feedDao, mockk(relaxed = true), mockk(relaxed = true), scheduler, notifications).doWork()
    }

    private fun retry(feedId: Long = 1, failedAt: Long = now) =
        workDataOf(FeedUpdateWorker.KEY_FEED_ID to feedId, FeedUpdateWorker.KEY_FAILED_AT to failedAt)

    @Test
    fun `only errors that can pass are retried`() {
        for (error in listOf(SocketTimeoutException(), UnknownHostException(), FeedHttpException(503), FeedHttpException(429)))
            assertEquals(error.toString(), true, FeedRetryPolicy.shouldRetry(healthy, error, now))
        for (error in listOf(FeedHttpException(404), FeedHttpException(410), FeedHttpException(403), IllegalArgumentException("not a feed"), null))
            assertEquals(error.toString(), false, FeedRetryPolicy.shouldRetry(healthy, error, now))
    }

    @Test
    fun `a dead feed is left to the scheduled updates, a new one gets its chance`() {
        assertEquals(false, FeedRetryPolicy.shouldRetry(dead, SocketTimeoutException(), now))
        val imported = healthy.copy(lastUpdated = 0, createdAt = now - day)
        assertEquals(true, FeedRetryPolicy.shouldRetry(imported, SocketTimeoutException(), now))
    }

    @Test
    fun `a failed update schedules a retry for that feed only, and does not repeat the others`() = runTest {
        refreshResult(SocketTimeoutException())
        assertEquals(Result.success(), run(workDataOf()))
        coVerify(exactly = 1) { scheduler.scheduleRetry(1, any()) }
        coVerify(exactly = 0) { scheduler.scheduleRetry(2, any()) }
        coVerify(exactly = 0) { downloads.autoDownloadNewEpisodes(any(), any(), any()) }
    }

    @Test
    fun `a successful update schedules nothing`() = runTest {
        refreshResult(null)
        assertEquals(Result.success(), run(workDataOf()))
        coVerify(exactly = 0) { scheduler.scheduleRetry(any(), any()) }
        coVerify(exactly = 2) { downloads.autoDownloadNewEpisodes(any(), any(), any()) }
    }

    @Test
    fun `a podcast whose updates are stopped is only checked when the user refreshes that one`() = runTest {
        refreshResult(null)
        val stopped = healthy.copy(autoUpdate = false)
        coEvery { feedDao.getAllFeedsList() } returns listOf(stopped, dead)
        coEvery { feedDao.getFeedById(1) } returns stopped
        run(workDataOf())
        run(workDataOf(FeedUpdateWorker.KEY_IS_MANUAL to true))
        run(retry())
        coVerify(exactly = 0) { feedRepository.refreshFeed(1, any()) }
        coVerify(exactly = 2) { feedRepository.refreshFeed(2, any()) }
        run(workDataOf(FeedUpdateWorker.KEY_FEED_ID to 1L, FeedUpdateWorker.KEY_IS_MANUAL to true))
        coVerify(exactly = 1) { feedRepository.refreshFeed(1, any()) }
    }

    @Test
    fun `a retry backs off and gives up after the fourth`() = runTest {
        refreshResult(SocketTimeoutException())
        assertEquals(listOf(Result.retry(), Result.retry(), Result.retry(), Result.failure()), (0..3).map { run(retry(), it) })
        refreshResult(FeedHttpException(404))
        assertEquals(Result.failure(), run(retry(), attempt = 0))
        coVerify(exactly = 0) { scheduler.scheduleRetry(any(), any()) }
    }

    @Test
    fun `a retry that works also downloads`() = runTest {
        refreshResult(null)
        assertEquals(Result.success(), run(retry(), attempt = 1))
        coVerify(exactly = 1) { downloads.autoDownloadNewEpisodes(1, any(), any()) }
    }

    @Test
    fun `a retry does nothing when the feed was updated since, or is gone`() = runTest {
        coEvery { feedDao.getFeedById(9) } returns null
        assertEquals(Result.success(), run(retry(failedAt = now - 2 * day)))
        assertEquals(Result.success(), run(retry(feedId = 9)))
        coVerify(exactly = 0) { feedRepository.refreshFeed(any(), any()) }
    }

    @Test
    fun `new episodes of all feeds are reported together, but not after a refresh by the user`() = runTest {
        val found = NewEpisodes("A", 2, null)
        coEvery { feedRepository.refreshFeed(1, any()) } returns kotlin.Result.success(found)
        coEvery { feedRepository.refreshFeed(2, any()) } returns kotlin.Result.success(null)
        run(workDataOf(FeedUpdateWorker.KEY_IS_MANUAL to true))
        coVerify(exactly = 0) { notifications.newEpisodes(any()) }
        run(workDataOf())
        coVerify(exactly = 1) { notifications.newEpisodes(listOf(found)) }
    }

    @Test
    fun `a failing feed is reported when no retry follows, and once until it works again`() = runTest {
        coEvery { notifications.isOn(NotificationSetting.FEED_UPDATE_FAILED) } returns true
        coEvery { feedDao.markUpdateFailed(any()) } returnsMany listOf(1, 0)
        refreshResult(SocketTimeoutException())
        run(retry(), attempt = 0)
        coVerify(exactly = 0) { notifications.feedUpdateFailed(any(), any()) }
        refreshResult(FeedHttpException(404))
        repeat(2) { run(retry()) }
        coVerify(exactly = 1) { notifications.feedUpdateFailed("A", "its address no longer works (error 404)") }
    }

    @Test
    fun `the podcast itself shows the reason, with the notification off as well`() = runTest {
        refreshResult(FeedHttpException(410))
        run(workDataOf(FeedUpdateWorker.KEY_FEED_ID to 1L))
        coVerify { feedDao.recordFailure(1, "a", healthy.lastUpdated, FeedProblem.CLOSED, any(), any(), null) }
        coVerify(exactly = 0) { notifications.feedUpdateFailed(any(), any()) }
    }

    @Test
    fun `a problem that can pass shows only where the user waits for episodes`() = runTest {
        refreshResult(SocketTimeoutException())
        run(workDataOf(FeedUpdateWorker.KEY_FEED_ID to 1L))
        coVerify(exactly = 0) { feedDao.recordFailure(any(), any(), any(), any(), any(), any(), isNull(inverse = true)) }
        run(workDataOf(FeedUpdateWorker.KEY_FEED_ID to 1L, FeedUpdateWorker.KEY_IS_MANUAL to true))
        coEvery { feedDao.getFeedById(1) } returns healthy.copy(lastUpdated = 0, createdAt = now)
        run(workDataOf(FeedUpdateWorker.KEY_FEED_ID to 1L))
        coVerify(exactly = 2) { feedDao.recordFailure(1, any(), any(), null, null, null, isNull(inverse = true)) }
        coVerify(exactly = 0) { feedDao.markUpdateFailed(any()) }
    }

    @Test
    fun `an import gives every podcast a result, also one that was merged before its turn`() = runTest {
        val feeds = listOf(1L, 2L, 3L).map { healthy.copy(id = it, title = "Feed $it", lastUpdated = 0) }
        coEvery { feedDao.getAllFeedsList() } returns feeds + healthy.copy(id = 4, lastUpdated = 1)
        coEvery { feedDao.getFeedById(1) } returns feeds[0]
        coEvery { feedDao.getFeedById(2) } returns null
        coEvery { feedDao.getFeedById(3) } returns feeds[2]
        coEvery { feedRepository.refreshFeed(1, any()) } returns kotlin.Result.failure(FeedHttpException(410))
        coEvery { feedRepository.refreshFeed(3, any()) } throws IllegalStateException("unexpected")
        run(workDataOf(FeedUpdateWorker.KEY_FEED_ID to FeedUpdateWorker.NEW_FEEDS, FeedUpdateWorker.KEY_IS_MANUAL to true))
        coVerify(exactly = 1) { feedDao.recordFailure(1, "a", 0, FeedProblem.CLOSED, any(), any(), null) }
        coVerify(exactly = 0) { feedDao.recordFailure(2, any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 1) { feedDao.recordFailure(3, "a", 0, null, null, null, "its address does not give a podcast feed that the app can read") }
        coVerify(exactly = 0) { notifications.feedUpdateFailed(any(), any()) }
    }

    @Test
    fun `a podcast with a certain problem waits a week, unless the user refreshes`() = runTest {
        refreshResult(null)
        fun closed(checkedAt: Long) = healthy.copy(id = 2, problem = FeedProblem.CLOSED, problemCheckedAt = checkedAt)
        coEvery { feedDao.getAllFeedsList() } returns listOf(healthy, closed(checkedAt = now - 6 * day))
        run(workDataOf())
        coVerify(exactly = 1) { feedRepository.refreshFeed(1, any()) }
        coVerify(exactly = 0) { feedRepository.refreshFeed(2, any()) }
        run(workDataOf(FeedUpdateWorker.KEY_IS_MANUAL to true))
        run(workDataOf(FeedUpdateWorker.KEY_FEED_ID to 2L, FeedUpdateWorker.KEY_IS_MANUAL to true))
        coVerify(exactly = 2) { feedRepository.refreshFeed(2, any()) }
        coEvery { feedDao.getAllFeedsList() } returns listOf(closed(checkedAt = now - 7 * day))
        run(workDataOf())
        coVerify(exactly = 3) { feedRepository.refreshFeed(2, any()) }
    }

    @Test
    fun `only a refresh of the podcast itself confirms at once that it is gone`() = runTest {
        refreshResult(FeedHttpException(404))
        run(workDataOf(FeedUpdateWorker.KEY_IS_MANUAL to true))
        coVerify(exactly = 0) { feedDao.recordFailure(any(), any(), any(), FeedProblem.NOT_FOUND, any(), any(), any()) }
        run(workDataOf(FeedUpdateWorker.KEY_FEED_ID to 1L, FeedUpdateWorker.KEY_IS_MANUAL to true))
        coVerify(exactly = 1) { feedDao.recordFailure(1, any(), any(), FeedProblem.NOT_FOUND, any(), any(), null) }
    }
}
