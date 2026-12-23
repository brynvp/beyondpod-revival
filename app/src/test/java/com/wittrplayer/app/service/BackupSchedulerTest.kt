package com.wittrplayer.app.service

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.work.ExistingPeriodicWorkPolicy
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupSchedulerTest {

    private val workManager = mockk<WorkManager>(relaxed = true)

    private fun scheduler(prefs: Preferences) =
        BackupScheduler(workManager, mockk<DataStore<Preferences>> { every { data } returns flowOf(prefs) })

    private fun periodic(name: String) = slot<PeriodicWorkRequest>().also {
        verify(exactly = 1) { workManager.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.KEEP, capture(it)) }
    }.captured.workSpec

    @Test
    fun `without any setting, backups are made when the phone charges or is idle`() = runTest {
        scheduler(emptyPreferences()).schedule()
        val charging = periodic(BackupScheduler.WHEN_CHARGING).constraints
        val idle = periodic(BackupScheduler.WHEN_IDLE).constraints
        assertEquals(true to false, charging.requiresCharging() to charging.requiresDeviceIdle())
        assertEquals(false to true, idle.requiresCharging() to idle.requiresDeviceIdle())
        verify { workManager.cancelUniqueWork("automatic_backup") }   // the schedule of earlier builds
    }

    @Test
    fun `missing backups do not wait, and that work leaves the others alone`() = runTest {
        scheduler(emptyPreferences()).schedule()
        val request = slot<OneTimeWorkRequest>()
        verify(exactly = 1) { workManager.enqueueUniqueWork(BackupScheduler.MISSING, any(), capture(request)) }
        val spec = request.captured.workSpec
        assertFalse(spec.hasConstraints())
        assertTrue(spec.input.getBoolean(BackupWorker.KEY_ONLY_MISSING, false))
        assertFalse(periodic(BackupScheduler.WHEN_IDLE).input.getBoolean(BackupWorker.KEY_ONLY_MISSING, false))
    }

    @Test
    fun `switched off, no backups are scheduled, but one from before an update can still be stored`() = runTest {
        scheduler(preferencesOf(AppSettings.AUTO_BACKUP_ENABLED to false)).schedule()
        for (name in listOf(BackupScheduler.WHEN_CHARGING, BackupScheduler.WHEN_IDLE)) {
            verify { workManager.cancelUniqueWork(name) }
        }
        verify(exactly = 0) { workManager.enqueueUniquePeriodicWork(any(), any(), any()) }
        verify(exactly = 1) { workManager.enqueueUniqueWork(any<String>(), any(), any<OneTimeWorkRequest>()) }
        verify(exactly = 1) { workManager.enqueueUniqueWork(BackupScheduler.MISSING, any(), any<OneTimeWorkRequest>()) }
    }
}
