package mobi.beyondpod.revival.service

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.annotation.DrawableRes
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import mobi.beyondpod.revival.MainActivity
import mobi.beyondpod.revival.R
import mobi.beyondpod.revival.data.settings.NotificationSetting
import mobi.beyondpod.revival.data.settings.isOn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The notifications that the user can switch on and off in Settings. Each [NotificationSetting] has one notification,
 * which collects everything that happened since the user last dismissed or opened it.
 */
@Singleton
class UserNotifications @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dataStore: DataStore<Preferences>
) {
    private class Shown(val lines: List<String>, val at: Long)

    private val shown = mutableMapOf<NotificationSetting, Shown>()

    suspend fun isOn(setting: NotificationSetting): Boolean = dataStore.data.first().isOn(setting)

    /** @param found the feeds with new episodes */
    suspend fun newEpisodes(found: List<NewEpisodes>) {
        if (found.isEmpty()) return
        add(NotificationSetting.NEW_EPISODES, found.map { it.describe() }, R.drawable.ic_widget_play) { "New episodes" }
    }

    suspend fun downloadComplete(episodeTitle: String) =
        add(NotificationSetting.DOWNLOAD_COMPLETE, listOf(episodeTitle), android.R.drawable.stat_sys_download_done) {
            if (it == 1) "Episode downloaded" else "$it episodes downloaded"
        }

    suspend fun downloadFailed(episodeTitle: String, reason: String) =
        add(NotificationSetting.DOWNLOAD_FAILED, listOf("$episodeTitle: $reason"), android.R.drawable.stat_notify_error) {
            if (it == 1) "Download failed" else "$it downloads failed"
        }

    suspend fun feedUpdateFailed(feedTitle: String, reason: String) =
        add(NotificationSetting.FEED_UPDATE_FAILED, listOf("$feedTitle: $reason"), android.R.drawable.stat_notify_error) {
            if (it == 1) "Podcast could not be updated" else "$it podcasts could not be updated"
        }

    suspend fun backupFailed(reason: String) =
        add(NotificationSetting.BACKUP_FAILED, listOf(reason), android.R.drawable.stat_notify_error) { "Automatic backup failed" }

    private suspend fun add(
        setting: NotificationSetting, new: List<String>, @DrawableRes icon: Int, title: (count: Int) -> String
    ) {
        if (!isOn(setting)) return
        val manager = context.getSystemService<NotificationManager>() ?: return
        synchronized(shown) {
            val lines = (new + (stillShown(manager, setting) - new.toSet())).take(MAX_LINES)
            val style = NotificationCompat.InboxStyle().also { lines.forEach(it::addLine) }
            val notification = NotificationCompat.Builder(context, setting.channelId)
                .setSmallIcon(icon)
                .setContentTitle(title(lines.size))
                .setContentText(lines.first())
                .setStyle(if (lines.size == 1) NotificationCompat.BigTextStyle().bigText(lines.first()) else style)
                .setContentIntent(openApp())
                .addExtras(Bundle().apply { putStringArray(EXTRA_LINES, lines.toTypedArray()) })
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build()
            manager.notify(FIRST_ID + setting.ordinal, notification)
            shown[setting] = Shown(lines, SystemClock.elapsedRealtime())
        }
    }

    /** What the notification lists now. Empty once the user has dismissed it. */
    private fun stillShown(manager: NotificationManager, setting: NotificationSetting): List<String> {
        val last = shown[setting]
        // Android takes a moment to list a notification that was only just posted
        if (last != null && SystemClock.elapsedRealtime() - last.at < 2_000L) return last.lines
        val active = manager.activeNotifications.firstOrNull { it.id == FIRST_ID + setting.ordinal } ?: return emptyList()
        return active.notification.extras.getStringArray(EXTRA_LINES)?.toList().orEmpty()
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context, 3,
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private companion object {
        const val FIRST_ID = 2100
        const val MAX_LINES = 50
        const val EXTRA_LINES = "mobi.beyondpod.revival.LINES"
    }
}

/** New episodes that an update found in one feed. [episodeTitle] is only known when there is a single one. */
data class NewEpisodes(val feedTitle: String, val count: Int, val episodeTitle: String?) {
    fun describe(): String = if (count == 1) "$feedTitle: ${episodeTitle ?: "1 new episode"}" else "$feedTitle: $count new episodes"
}
