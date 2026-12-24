package com.wittrplayer.app.service

import android.content.BroadcastReceiver
import android.util.Log
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import com.wittrplayer.app.data.local.dao.FeedDao
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.DownloadRepository
import com.wittrplayer.app.data.repository.FeedRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ErrorHandlingTest {

    private val feedDao = mockk<FeedDao>(relaxed = true)
    private val feedRepository = mockk<FeedRepository>(relaxed = true)

    @Before
    fun mockLog() {
        mockkStatic(Log::class)
        every { Log.d(any(), any()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any(), any()) } returns 0
    }

    @After
    fun unmockLog() = unmockkStatic(Log::class)

    private fun params(attempt: Int) = mockk<WorkerParameters>(relaxed = true) {
        every { inputData } returns workDataOf()
        every { runAttemptCount } returns attempt
    }

    private suspend fun update(attempt: Int = 0) = FeedUpdateWorker(
        mockk(relaxed = true), params(attempt), feedRepository, mockk<DownloadRepository>(relaxed = true), feedDao,
        mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true)
    ).doWork()

    @Test
    fun `a failing database makes the update worker retry, and give up after three retries`() = runTest {
        coEvery { feedDao.getAllFeedsList() } throws IllegalStateException("disk I/O error")
        assertEquals(Result.retry(), update(attempt = 0))
        assertEquals(Result.failure(), update(attempt = 3))
    }

    @Test
    fun `trouble after the feeds were fetched does not fetch them all again`() = runTest {
        val feeds = listOf(FeedEntity(id = 1, url = "a", title = "A"))
        coEvery { feedDao.getAllFeedsList() } returns feeds
        coEvery { feedDao.getFeedById(1) } returns feeds[0]
        coEvery { feedRepository.refreshFeed(any()) } returns kotlin.Result.success(mockk(relaxed = true))
        val notifications = mockk<UserNotifications>(relaxed = true)
        coEvery { notifications.newEpisodes(any()) } throws IllegalStateException("no notification manager")
        val worker = FeedUpdateWorker(
            mockk(relaxed = true), params(0), feedRepository, mockk<DownloadRepository>(relaxed = true), feedDao,
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), notifications
        )
        assertEquals(Result.success(), worker.doWork())
    }

    @Test
    fun `one failing feed does not stop the others`() = runTest {
        val feeds = listOf(FeedEntity(id = 1, url = "a", title = "A"), FeedEntity(id = 2, url = "b", title = "B"))
        coEvery { feedDao.getAllFeedsList() } returns feeds
        coEvery { feedDao.getFeedById(1) } throws IllegalStateException("broken row")
        coEvery { feedDao.getFeedById(2) } returns feeds[1]
        coEvery { feedRepository.refreshFeed(any()) } returns kotlin.Result.success(null)
        assertEquals(Result.success(), update())
        io.mockk.coVerify { feedRepository.refreshFeed(2) }
    }

    @Test
    fun `stopped work is not reported as failed`() = runTest {
        coEvery { feedDao.getAllFeedsList() } throws CancellationException("stopped")
        assertTrue(runCatching { update() }.exceptionOrNull() is CancellationException)
    }

    @Test
    fun `a receiver that fails still finishes its broadcast`() {
        val pending = mockk<BroadcastReceiver.PendingResult>(relaxed = true)
        val receiver = mockk<BroadcastReceiver> { every { goAsync() } returns pending }
        receiver.launchAsync("T", "Test") { error("broken") }
        verify(timeout = 5_000) { pending.finish() }
        verify { Log.e("T", "Test failed", any()) }
    }
}
