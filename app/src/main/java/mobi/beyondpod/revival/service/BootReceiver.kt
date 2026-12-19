package mobi.beyondpod.revival.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Re-applies the update settings to the periodic [FeedUpdateWorker] after device reboot.
 *
 * WorkManager keeps the schedule across reboots, and [FeedUpdateScheduler.ensureScheduled] creates it on first
 * launch. This is a safety net, which also corrects schedules that older versions created without a network
 * constraint. Uses goAsync() so the BroadcastReceiver stays alive during the DataStore read.
 */
@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {

    @Inject lateinit var feedUpdateScheduler: FeedUpdateScheduler

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            try {
                feedUpdateScheduler.applySettings()
            } finally {
                pendingResult.finish()
            }
        }
    }
}
