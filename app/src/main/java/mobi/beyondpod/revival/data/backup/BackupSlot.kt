package mobi.beyondpod.revival.data.backup

import androidx.datastore.preferences.core.Preferences
import mobi.beyondpod.revival.data.settings.AppSettings
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The automatic backups. There are exactly these four files, and each new backup replaces the one before it.
 *
 * @param days how often it is replaced. Null for the one that is made before an update changes the database.
 * @param lastKey when it was made, as far as this installation knows
 */
enum class BackupSlot(private val id: String, val days: Int?, val lastKey: Preferences.Key<Long>?) {
    DAILY("daily", 1, AppSettings.AUTO_BACKUP_DAILY),
    WEEKLY("weekly", 7, AppSettings.AUTO_BACKUP_WEEKLY),
    MONTHLY("monthly", 30, AppSettings.AUTO_BACKUP_MONTHLY),
    BEFORE_UPDATE("before_update", null, null);

    val fileName: String get() = "${BackupFile.APP_NAME}_$id.${BackupFile.EXTENSION}"

    /** The new backup, until it is checked and takes the place of the old one. */
    val newFileName: String get() = "${BackupFile.APP_NAME}_${id}_new.${BackupFile.EXTENSION}"

    /**
     * True when a backup from [last] has to be replaced. The daily one follows the calendar, so a new day always gives a
     * new one, whatever the time was. The others count their periods from the installation of the app.
     */
    fun isDue(last: Long, now: Long, installedAt: Long, zone: ZoneId): Boolean {
        val days = days ?: return false
        if (days == 1) return dateOf(last, zone) != dateOf(now, zone)
        val period = days * DAY
        return Math.floorDiv(last - installedAt, period) != Math.floorDiv(now - installedAt, period)
    }

    /** For example "Yesterday: Sat 19 Dec, 03:12". [appVersion] is the version that the update went to. */
    fun label(createdAt: Long, appVersion: String?, now: Long, zone: ZoneId, locale: Locale): String {
        val date = dateOf(createdAt, zone)
        val today = dateOf(now, zone)
        val name = when (this) {
            DAILY -> when (date) {
                today              -> "Today"
                today.minusDays(1) -> "Yesterday"
                else               -> "Latest"
            }
            BEFORE_UPDATE -> if (appVersion == null) title else "$title to $appVersion"
            else -> title
        }
        val pattern = if (date.year == today.year) "EEE d MMM, HH:mm" else "EEE d MMM yyyy, HH:mm"
        return "$name: ${DateTimeFormatter.ofPattern(pattern, locale).format(Instant.ofEpochMilli(createdAt).atZone(zone))}"
    }

    /** Without a date, for a backup that does not exist yet. */
    val title: String
        get() = when (this) {
            DAILY         -> "Daily"
            WEEKLY        -> "Last week"
            MONTHLY       -> "Last month"
            BEFORE_UPDATE -> "Before update"
        }

    private fun dateOf(time: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()

    private companion object {
        const val DAY = 86_400_000L
    }
}
