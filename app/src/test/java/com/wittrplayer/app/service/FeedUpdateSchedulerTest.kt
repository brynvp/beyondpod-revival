package com.wittrplayer.app.service

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.work.BackoffPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import com.wittrplayer.app.data.settings.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.TimeUnit

class FeedUpdateSchedulerTest {

    private val workManager = mockk<WorkManager>(relaxed = true)

    private fun scheduler(prefs: Preferences): FeedUpdateScheduler {
        val dataStore = mockk<DataStore<Preferences>> { every { data } returns flowOf(prefs) }
        return FeedUpdateScheduler(workManager, dataStore)
    }

    private fun enqueued(policy: ExistingPeriodicWorkPolicy): PeriodicWorkRequest {
        val request = slot<PeriodicWorkRequest>()
        verify(exactly = 1) {
            workManager.enqueueUniquePeriodicWork(FeedUpdateScheduler.WORK_NAME, policy, capture(request))
        }
        return request.captured
    }

    @Test
    fun `first launch schedules an update of all feeds with the default settings`() = runTest {
        scheduler(emptyPreferences()).ensureScheduled()
        val spec = enqueued(ExistingPeriodicWorkPolicy.KEEP).workSpec
        assertEquals(TimeUnit.HOURS.toMillis(4), spec.intervalDuration)
        assertEquals(NetworkType.CONNECTED, spec.constraints.requiredNetworkType)
        assertEquals(FeedUpdateWorker.ALL_FEEDS, spec.input.getLong(FeedUpdateWorker.KEY_FEED_ID, 0))
    }

    @Test
    fun `a changed setting replaces the schedule and keeps the network constraint`() = runTest {
        scheduler(
            preferencesOf(AppSettings.UPDATE_INTERVAL_HOURS to 12, AppSettings.UPDATE_ON_WIFI_ONLY to true)
        ).applySettings()
        val spec = enqueued(ExistingPeriodicWorkPolicy.UPDATE).workSpec
        assertEquals(TimeUnit.HOURS.toMillis(12), spec.intervalDuration)
        assertEquals(NetworkType.UNMETERED, spec.constraints.requiredNetworkType)
    }

    @Test
    fun `a retry waits for the feed alone, backs off, and replaces an older one`() = runTest {
        scheduler(preferencesOf(AppSettings.UPDATE_ON_WIFI_ONLY to true)).scheduleRetry(7, failedAt = 123)
        val request = slot<OneTimeWorkRequest>()
        verify(exactly = 1) {
            workManager.enqueueUniqueWork("retry_feed_7", ExistingWorkPolicy.REPLACE, capture(request))
        }
        val spec = request.captured.workSpec
        assertEquals(7L, spec.input.getLong(FeedUpdateWorker.KEY_FEED_ID, 0))
        assertEquals(123L, spec.input.getLong(FeedUpdateWorker.KEY_FAILED_AT, 0))
        assertEquals("soon, because many problems pass in a moment", TimeUnit.MINUTES.toMillis(2), spec.initialDelay)
        assertEquals(BackoffPolicy.EXPONENTIAL, spec.backoffPolicy)
        assertEquals(TimeUnit.MINUTES.toMillis(10), spec.backoffDelayDuration)
        assertEquals(NetworkType.UNMETERED, spec.constraints.requiredNetworkType)
    }

    @Test
    fun `nothing is scheduled while automatic updates are off`() = runTest {
        val scheduler = scheduler(preferencesOf(AppSettings.AUTO_UPDATE_ENABLED to false))
        scheduler.ensureScheduled()
        scheduler.applySettings()
        verify(exactly = 2) { workManager.cancelUniqueWork(FeedUpdateScheduler.WORK_NAME) }
        verify(exactly = 0) { workManager.enqueueUniquePeriodicWork(any(), any(), any<PeriodicWorkRequest>()) }
    }
}
