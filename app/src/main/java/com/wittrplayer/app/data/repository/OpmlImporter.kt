package com.wittrplayer.app.data.repository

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
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject

/** Adds the podcasts and categories in an OPML file that the user picked, and fetches the episodes of the new ones. */
class OpmlImporter @Inject constructor(
    private val importOpml: ImportOpmlUseCase,
    private val workManager: WorkManager,
    private val status: ImportStatus,
    @ApplicationContext private val context: Context
) {
    /** Returns a sentence for the user that says what is in the file. [ImportStatus] then follows the podcasts as they load. */
    suspend fun import(uri: Uri): Result<String> {
        val text = try {
            withContext(Dispatchers.IO) {
                val input = context.contentResolver.openInputStream(uri) ?: throw IOException()
                input.use { it.readBytes().toString(Charsets.UTF_8) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return Result.failure(IOException("The file could not be read."))
        }
        return importOpml(text).fold(
            onSuccess = { (total, added) ->
                if (added > 0) {
                    status.set(ImportNotice.NEW)
                    fetchNewPodcasts()
                }
                Result.success(
                    when {
                        total == 0 -> "There are no podcasts in this file."
                        added == 0 -> "There are no new podcasts in this file."
                        total == 1 -> "There is 1 podcast in this file."
                        else       -> "There are $total podcasts in this file."
                    }
                )
            },
            onFailure = { Result.failure(IOException("This is not a podcast list (OPML).", it)) }
        )
    }

    /** Fills the new podcasts now. The next scheduled update can be hours away. */
    private fun fetchNewPodcasts() {
        val request = OneTimeWorkRequestBuilder<FeedUpdateWorker>()
            .setInputData(workDataOf(
                FeedUpdateWorker.KEY_FEED_ID to FeedUpdateWorker.NEW_FEEDS,
                FeedUpdateWorker.KEY_IS_MANUAL to true
            ))
            .build()
        workManager.enqueueUniqueWork("opml_import_refresh", ExistingWorkPolicy.REPLACE, request)
    }
}
