package mobi.beyondpod.revival.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/**
 * Re-applies the update settings to the periodic [FeedUpdateWorker] after device reboot.
 *
 * WorkManager keeps the schedule across reboots, and [FeedUpdateScheduler.ensureScheduled] creates it on first
 * launch. This is a safety net, which also corrects schedules that older versions created without a network
 * constraint. Uses goAsync() so the BroadcastReceiver stays alive during the DataStore read.
 *
 * Not an `@AndroidEntryPoint`: see [canUseHilt].
 */
class BootReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        val feedUpdateScheduler: FeedUpdateScheduler
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED || !context.canUseHilt) return

        val feedUpdateScheduler = EntryPointAccessors.fromApplication(context, Dependencies::class.java).feedUpdateScheduler
        launchAsync("BP.BootReceiver", "Scheduling feed updates") { feedUpdateScheduler.applySettings() }
    }
}
