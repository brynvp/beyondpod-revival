package com.wittrplayer.app.data.repository

import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** An import that was interrupted goes on at the next start, and never runs twice. */
class OpmlImporterTest {

    private val workManager = mockk<WorkManager>(relaxed = true)
    private val status = mockk<ImportStatus>()
    private val importer = OpmlImporter(mockk(), workManager, status, mockk())

    private fun importWith(pending: Int) = ImportProgress(
        total = 3, pending = pending, ready = 3 - pending, empty = emptyList(), attention = emptyList(), merged = emptyList(),
        known = 0, noAddress = emptyList(), removed = 0, moved = 0
    )

    @Test
    fun `podcasts that still wait are fetched, by the work that may be there already`() = runTest {
        every { status.progress } returns flowOf(importWith(pending = 2))
        importer.continueImport()
        verify(exactly = 1) { workManager.enqueueUniqueWork(OpmlImporter.WORK_NAME, ExistingWorkPolicy.KEEP, any<OneTimeWorkRequest>()) }
    }

    @Test
    fun `without an import, or with a finished one, nothing starts`() = runTest {
        for (progress in listOf(null, importWith(pending = 0))) {
            every { status.progress } returns flowOf(progress)
            importer.continueImport()
        }
        verify(exactly = 0) { workManager.enqueueUniqueWork(any<String>(), any<ExistingWorkPolicy>(), any<OneTimeWorkRequest>()) }
    }
}
