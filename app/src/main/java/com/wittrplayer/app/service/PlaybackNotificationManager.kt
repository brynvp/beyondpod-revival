package com.wittrplayer.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import dagger.hilt.android.qualifiers.ApplicationContext
import com.wittrplayer.app.MainActivity
import com.wittrplayer.app.R
import javax.inject.Inject
import javax.inject.Singleton
import android.app.Notification

/**
 * Creates and owns the notification channels required for foreground services.
 * Injected into [WittrPlayerApp] and called once on app start — channels are idempotent.
 */
@Singleton
class PlaybackNotificationManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        const val PLAYBACK_CHANNEL_ID  = "wittrplayer_playback"
        const val DOWNLOAD_CHANNEL_ID  = "wittrplayer_downloads"
        const val UPDATE_CHANNEL_ID    = "wittrplayer_updates"
        const val NEW_EPISODES_CHANNEL_ID = "wittrplayer_new_episodes"
        const val UPDATE_PROBLEMS_CHANNEL_ID = "wittrplayer_update_problems"
        const val MOBILE_DATA_CHANNEL_ID = "wittrplayer_mobile_data"
        const val BACKUP_CHANNEL_ID = "backups"
        private const val STREAM_BLOCKED_ID = 2001
    }

    /** Says that playback stopped because of "Stream on Wi-Fi only", for when the app is not on screen. */
    fun showStreamBlocked(blocked: BlockedStream) {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        fun openApp(requestCode: Int, toSettings: Boolean) = PendingIntent.getActivity(
            context, requestCode,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_SETTINGS, toSettings),
            flags
        )
        val stream = PlaybackService.pendingIntent(context, 0, PlaybackService.streamAnywayIntent(context, blocked))
        val notification = NotificationCompat.Builder(context, MOBILE_DATA_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_widget_pause)
            .setContentTitle("Not streamed over mobile data")
            .setContentText(blocked.title)
            .setStyle(NotificationCompat.BigTextStyle().bigText("${blocked.title}\nStreaming is set to Wi-Fi only."))
            .setContentIntent(openApp(1, toSettings = false))
            .addAction(0, "Stream anyway", stream)
            .addAction(0, "Settings", openApp(2, toSettings = true))
            .setAutoCancel(true)
            .build()
        context.getSystemService<NotificationManager>()?.notify(STREAM_BLOCKED_ID, notification)
    }

    /** Shown for a moment when a widget button starts playback, until the player has its own notification. */
    fun startingNotification(): Notification = NotificationCompat.Builder(context, PLAYBACK_CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_widget_play)
        .setContentTitle(context.getString(R.string.app_name))
        .setSilent(true)
        .build()

    fun cancelStreamBlocked() {
        context.getSystemService<NotificationManager>()?.cancel(STREAM_BLOCKED_ID)
    }

    fun createNotificationChannels() {
        val nm = context.getSystemService<NotificationManager>() ?: return

        nm.createNotificationChannel(
            NotificationChannel(
                PLAYBACK_CHANNEL_ID,
                "Playback",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Media playback controls" }
        )

        nm.createNotificationChannel(
            NotificationChannel(
                DOWNLOAD_CHANNEL_ID,
                "Downloads",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Downloads that finished or failed" }
        )

        nm.createNotificationChannel(
            NotificationChannel(
                UPDATE_CHANNEL_ID,
                "Feed Updates",
                NotificationManager.IMPORTANCE_MIN
            ).apply { description = "Shown while podcasts are updated" }
        )

        nm.createNotificationChannel(
            NotificationChannel(
                NEW_EPISODES_CHANNEL_ID,
                "New episodes",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "New episodes that an update found" }
        )

        nm.createNotificationChannel(
            NotificationChannel(
                UPDATE_PROBLEMS_CHANNEL_ID,
                "Update problems",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Podcasts that could not be updated" }
        )

        nm.createNotificationChannel(
            NotificationChannel(
                MOBILE_DATA_CHANNEL_ID,
                "Mobile data",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "Playback stopped by \"Stream on Wi-Fi only\"" }
        )

        nm.createNotificationChannel(
            NotificationChannel(
                BACKUP_CHANNEL_ID,
                "Backups",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "Automatic backups that failed" }
        )
    }
}
