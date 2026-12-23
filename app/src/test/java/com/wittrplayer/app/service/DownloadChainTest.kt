package com.wittrplayer.app.service

import android.util.Log
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import com.wittrplayer.app.data.repository.DownloadRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class DownloadChainTest {

    private val workManager = mockk<WorkManager>(relaxed = true)
    private val repository = mockk<DownloadRepository>(relaxed = true)
    private val chain = DownloadChain(repository, workManager)

    @Before
    fun mockLog() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } returns 0
    }

    @After
    fun unmockLog() = unmockkStatic(Log::class)

    @Test
    fun `a quick feed is finished inside the broadcast`() = runTest {
        coEvery { repository.autoDownloadNewEpisodes(7, any(), any(), isAfterDownload = true) } coAnswers { delay(5_000) }
        chain.startNext(7)
        verify(exactly = 0) { workManager.enqueueUniqueWork(any<String>(), any(), any<OneTimeWorkRequest>()) }
    }

    @Test
    fun `a slow feed is handed to WorkManager long before the broadcast times out`() = runTest {
        coEvery { repository.autoDownloadNewEpisodes(7, any(), any(), isAfterDownload = true) } coAnswers { delay(600_000) }
        chain.startNext(7)
        assertEquals(25_000L, currentTime)

        val request = slot<OneTimeWorkRequest>()
        verify(exactly = 1) {
            workManager.enqueueUniqueWork("refresh_feed_7", ExistingWorkPolicy.KEEP, capture(request))
        }
        assertEquals(7L, request.captured.workSpec.input.getLong(FeedUpdateWorker.KEY_FEED_ID, 0))
    }
}
