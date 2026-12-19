package mobi.beyondpod.revival.service

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import mobi.beyondpod.revival.data.settings.AppSettings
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
    fun `nothing is scheduled while automatic updates are off`() = runTest {
        val scheduler = scheduler(preferencesOf(AppSettings.AUTO_UPDATE_ENABLED to false))
        scheduler.ensureScheduled()
        scheduler.applySettings()
        verify(exactly = 2) { workManager.cancelUniqueWork(FeedUpdateScheduler.WORK_NAME) }
        verify(exactly = 0) { workManager.enqueueUniquePeriodicWork(any(), any(), any<PeriodicWorkRequest>()) }
    }
}
