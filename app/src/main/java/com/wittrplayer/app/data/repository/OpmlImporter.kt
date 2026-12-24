package com.wittrplayer.app.data.repository

import com.wittrplayer.app.service.AppLog
import android.content.Context
import android.net.Uri
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.wittrplayer.app.domain.usecase.feed.ImportOpmlUseCase
import com.wittrplayer.app.service.FeedUpdateWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** Adds the podcasts and categories in an OPML file that the user picked, and fetches the episodes of the new ones. */
@Singleton
class OpmlImporter @Inject constructor(
    private val importOpml: ImportOpmlUseCase,
    private val workManager: WorkManager,
    private val status: ImportStatus,
    @ApplicationContext private val context: Context
) {
    private val lock = Mutex()

    /**
     * Returns a sentence for the user that says what is in the file. [ImportStatus] then follows the podcasts as they load. Until they
     * all have, another import is refused.
     */
    suspend fun import(uri: Uri): Result<String> {
        if (!lock.tryLock()) return Result.failure(IOException(STILL_RUNNING))
        try {
            if (isLoading()) {
                fetchNewPodcasts(ExistingWorkPolicy.KEEP)   // in case Android ended the work
                return Result.failure(IOException(STILL_RUNNING))
            }
            return importFile(uri)
        } finally {
            lock.unlock()
        }
    }

    private suspend fun isLoading() = (status.progress.first()?.pending ?: 0) > 0

    private suspend fun importFile(uri: Uri): Result<String> {
        val text = try {
            withContext(Dispatchers.IO) {
                val input = context.contentResolver.openInputStream(uri) ?: throw IOException()
                input.use(OpmlSource::read)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: OpmlSource.WrongFileException) {
            return Result.failure(e)
        } catch (_: Exception) {
            return Result.failure(IOException("The file could not be read."))
        }
        return importOpml(text).fold(
            onSuccess = { (total, added) ->
                if (total > 0) status.set(ImportNotice.NEW)
                if (added > 0) fetchNewPodcasts(ExistingWorkPolicy.REPLACE)
                val result = status.progress.first()
                Result.success(
                    when {
                        total == 0 -> "There are no podcasts in this file."
                        added == 0 && result?.known == total -> result.notes.joinToString(" ")
                        added == 0 -> "There are no new podcasts in this file."
                        total == 1 -> "There is 1 podcast in this file."
                        else       -> "There are $total podcasts in this file."
                    }
                )
            },
            onFailure = {
                // Only a file that cannot be read as a list is none. Anything else went wrong in the app
                if (it is org.xml.sax.SAXException) Result.failure(IOException(OpmlSource.NOT_A_LIST, it))
                else Result.failure<String>(IOException("The podcasts in this file could not be stored. Try again.", it)).also { _ ->
                    AppLog.e("WP.Import", "Storing a podcast list failed", it)
                }
            }
        )
    }

    /** Fills the new podcasts now. The next scheduled update can be hours away. */
    private fun fetchNewPodcasts(policy: ExistingWorkPolicy) {
        val request = OneTimeWorkRequestBuilder<FeedUpdateWorker>()
            .setInputData(workDataOf(
                FeedUpdateWorker.KEY_FEED_ID to FeedUpdateWorker.NEW_FEEDS,
                FeedUpdateWorker.KEY_IS_MANUAL to true
            ))
            .build()
        workManager.enqueueUniqueWork(WORK_NAME, policy, request)
    }

    /**
     * Call at app start. WorkManager itself goes on with an import that was interrupted. This is for the moment between storing
     * the podcasts and starting that work. KEEP: work that is there already is never started twice.
     */
    suspend fun continueImport() {
        if (isLoading()) fetchNewPodcasts(ExistingWorkPolicy.KEEP)
    }

    companion object {
        const val WORK_NAME = "opml_import_refresh"
        const val STILL_RUNNING = "Another import is still running. Try again when it is finished."
    }
}
