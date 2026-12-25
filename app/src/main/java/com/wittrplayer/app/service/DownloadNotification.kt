package com.wittrplayer.app.service

import com.wittrplayer.app.ui.theme.ShownColours
import kotlinx.coroutines.withContext
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.NonCancellable
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import com.wittrplayer.app.MainActivity
import com.wittrplayer.app.data.repository.ActiveDownload
import com.wittrplayer.app.data.repository.DownloadRepository
import com.wittrplayer.app.ui.navigation.Screen
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What the notification says about the downloads that run now.
 *
 * @param percent null when a size is not known
 * @param onlyEpisode the episode, when there is just one
 */
data class DownloadSummary(val title: String, val text: String, val percent: Int?, val onlyEpisode: Long?) {
    companion object {
        /** Null when nothing downloads at the moment. */
        fun of(downloads: List<ActiveDownload>): DownloadSummary? {
            val running = downloads.filterNot { it.progress.stage.isWaiting }.ifEmpty { return null }
            val waiting = downloads.size - running.size
            val bytes = running.sumOf { it.progress.bytes }
            val total = running.sumOf { it.progress.totalBytes }.takeIf { running.all { d -> d.progress.totalBytes > 0 } }
            val size = if (total == null) "" else "${megabytes(bytes)} of ${megabytes(total)} MB"
            return DownloadSummary(
                title = running.singleOrNull()?.episode?.title ?: "Downloading ${running.size} episodes",
                text = listOf(size, if (waiting > 0) "$waiting waiting" else "").filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { "Downloading" },
                percent = total?.let { (bytes * 100 / it).toInt().coerceIn(0, 100) },
                onlyEpisode = downloads.singleOrNull()?.episode?.id
            )
        }

        private fun megabytes(bytes: Long) = (bytes + 500_000) / 1_000_000
    }
}

/**
 * The one notification about downloads that run, for every kind of work in [DownloadJobs]. It makes no sound, and changes at most
 * every [INTERVAL_MS]. The downloads do not depend on it: they also run when the user refused notifications.
 */
@Singleton
class DownloadNotification @Inject constructor(
    @ApplicationContext private val context: Context, private val repository: dagger.Lazy<DownloadRepository>
) {
    private val manager get() = context.getSystemService<NotificationManager>()
    private var users = 0

    /** For work that must have a notification before anything is known. */
    fun starting(): Notification = builder().setContentTitle("Downloading").setProgress(0, 0, true).build()

    /** Shows the progress until [block] returns. */
    suspend fun showWhile(block: suspend () -> Unit) = coroutineScope {
        synchronized(this@DownloadNotification) { users++ }
        val showing = launch { show() }
        try {
            block()
        } finally {
            // Wait for it, or a notification that it was about to show appears after the end and stays
            withContext(NonCancellable) { showing.cancelAndJoin() }
            val isLast = synchronized(this@DownloadNotification) { --users == 0 }
            if (isLast) manager?.cancel(ID)
        }
    }

    private suspend fun show() {
        var last: DownloadSummary? = null
        repository.get().getActiveDownloads().map(DownloadSummary::of).conflate().collect { now ->
            if (now == last) return@collect
            last = now
            if (now == null) manager?.cancel(ID) else manager?.notify(ID, build(now))   // Android keeps the one of a service
            delay(INTERVAL_MS)
        }
    }

    private fun build(summary: DownloadSummary): Notification = builder()
        .setContentTitle(summary.title)
        .setContentText(summary.text)
        .setProgress(100, summary.percent ?: 0, summary.percent == null)
        .addAction(0, if (summary.onlyEpisode != null) "Cancel" else "Cancel all", PendingIntent.getBroadcast(
            context, 0,
            Intent(context, DownloadCancelReceiver::class.java).putExtra(DownloadCancelReceiver.EXTRA_EPISODE, summary.onlyEpisode ?: -1L), FLAGS
        ))
        .build()

    private fun builder() = NotificationCompat.Builder(context, PlaybackNotificationManager.DOWNLOAD_CHANNEL_ID).setColor(ShownColours.current.notification)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentIntent(PendingIntent.getActivity(context, 4, MainActivity.intent(context, Screen.Downloads), FLAGS))
        .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setSilent(true)

    companion object {
        const val ID = 2005
        private const val INTERVAL_MS = 2_000L
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    }
}

/** "Cancel" in the notification. Not an `@AndroidEntryPoint`: see [canUseHilt]. */
class DownloadCancelReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies { val downloadRepository: DownloadRepository }

    override fun onReceive(context: Context, intent: Intent) {
        if (!context.canUseHilt) return
        val downloads = EntryPointAccessors.fromApplication(context.applicationContext, Dependencies::class.java).downloadRepository
        val episodeId = intent.getLongExtra(EXTRA_EPISODE, -1L)
        launchAsync("WP.DownloadCancel", "Cancelling from the notification") {
            if (episodeId > 0) downloads.cancelDownload(episodeId) else downloads.cancelAllDownloads()
        }
    }

    companion object { const val EXTRA_EPISODE = "episode_id" }
}
