package mobi.beyondpod.revival.service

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
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import mobi.beyondpod.revival.data.local.dao.FeedDao
import mobi.beyondpod.revival.data.local.entity.FeedEntity
import mobi.beyondpod.revival.data.repository.DownloadRepository
import mobi.beyondpod.revival.data.repository.FeedHttpException
import mobi.beyondpod.revival.data.repository.FeedRepository
import mobi.beyondpod.revival.data.repository.FeedRetryPolicy
import mobi.beyondpod.revival.data.settings.NotificationSetting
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
        every { Log.d(any(), any()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        coEvery { feedDao.getAllFeedsList() } returns listOf(healthy, dead)
        coEvery { feedDao.getFeedById(1) } returns healthy
        coEvery { feedDao.getFeedById(2) } returns dead
    }

    @After
    fun tearDown() = unmockkStatic(Log::class)

    private fun refreshResult(error: Throwable?) = coEvery { feedRepository.refreshFeed(any(), any()) } returns
        (if (error == null) kotlin.Result.success(null) else kotlin.Result.failure(error))

    private suspend fun run(input: Data, attempt: Int = 0): Result {
        val params = mockk<WorkerParameters>(relaxed = true) {
            every { inputData } returns input
            every { runAttemptCount } returns attempt
        }
        return FeedUpdateWorker(mockk(relaxed = true), params, feedRepository, downloads, feedDao, scheduler, notifications).doWork()
    }

    private fun retry(feedId: Long = 1, failedAt: Long = now) =
        workDataOf(FeedUpdateWorker.KEY_FEED_ID to feedId, FeedUpdateWorker.KEY_FAILED_AT to failedAt)

    @Test
    fun `only errors that can pass are retried`() {
        for (error in listOf(SocketTimeoutException(), UnknownHostException(), FeedHttpException(503, "a"), FeedHttpException(429, "a")))
            assertEquals(error.toString(), true, FeedRetryPolicy.shouldRetry(healthy, error, now))
        for (error in listOf(FeedHttpException(404, "a"), FeedHttpException(410, "a"), FeedHttpException(403, "a"), IllegalArgumentException("not a feed"), null))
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
    fun `a retry backs off and gives up after the third`() = runTest {
        refreshResult(SocketTimeoutException())
        assertEquals(listOf(Result.retry(), Result.retry(), Result.failure()), (0..2).map { run(retry(), it) })
        refreshResult(FeedHttpException(404, "a"))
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
        coEvery { feedDao.recordUpdateProblem(any(), any()) } returnsMany listOf(1, 0)
        refreshResult(SocketTimeoutException())
        run(retry(), attempt = 0)
        coVerify(exactly = 0) { notifications.feedUpdateFailed(any(), any()) }
        refreshResult(FeedHttpException(404, "a"))
        repeat(2) { run(retry()) }
        coVerify(exactly = 1) { notifications.feedUpdateFailed("A", "its address no longer works (error 404)") }
    }
}
