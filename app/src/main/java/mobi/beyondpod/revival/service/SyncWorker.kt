package mobi.beyondpod.revival.service

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import mobi.beyondpod.revival.data.repository.SyncRepository

/**
 * Performs a gpodder.net / Nextcloud background sync.
 * Full implementation in Phase 7. Stub delegates to [SyncRepository.syncNow].
 */
@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val syncRepository: SyncRepository
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return try {
            syncRepository.syncNow().getOrThrow()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("BP.Sync", "Sync failed, attempt $runAttemptCount", e)
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
