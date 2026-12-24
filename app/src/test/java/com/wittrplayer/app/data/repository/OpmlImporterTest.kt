package com.wittrplayer.app.data.repository

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import com.wittrplayer.app.domain.usecase.feed.ImportOpmlUseCase
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test
    fun `a second import is refused while the first is reading its file or loading its podcasts`() = runTest {
        val useCase = mockk<ImportOpmlUseCase>()
        val first = CompletableDeferred<Result<OpmlResult>>()
        coEvery { useCase(any()) } coAnswers { first.await() }
        coEvery { status.set(any()) } returns Unit
        every { status.progress } returns flowOf(null)
        val context = mockk<Context> { every { contentResolver.openInputStream(any()) } answers { "<opml/>".byteInputStream() } }
        val importer = OpmlImporter(useCase, workManager, status, context)

        val running = async(Dispatchers.Default) { importer.import(mockk()) }
        coVerify(timeout = 5_000) { useCase(any()) }
        assertEquals(OpmlImporter.STILL_RUNNING, importer.import(mockk()).exceptionOrNull()?.message)
        first.complete(Result.success(OpmlResult(3, 3)))
        assertTrue(running.await().isSuccess)

        every { status.progress } returns flowOf(importWith(pending = 1))
        assertEquals(OpmlImporter.STILL_RUNNING, importer.import(mockk()).exceptionOrNull()?.message)
        coVerify(exactly = 1) { useCase(any()) }
        every { status.progress } returns flowOf(importWith(pending = 0))
        assertTrue(importer.import(mockk()).isSuccess)
    }
}
