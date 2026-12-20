package mobi.beyondpod.revival.data.backup

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** The names of backup files. [APP_NAME] and [EXTENSION] are the only places to change when the app gets another name. */
object BackupFile {
    const val APP_NAME = "BeyondPod"
    const val EXTENSION = "bpbak"

    /** Keeps Android from adding an extension of its own, as it does for a ZIP file. */
    const val MIME_TYPE = "application/octet-stream"

    private val TIME = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
    private val AUTOMATIC = Regex(Regex.escape(APP_NAME) + "_auto_\\d{8}_\\d{6}\\." + Regex.escape(EXTENSION))

    fun name(now: LocalDateTime) = "${APP_NAME}_backup_${now.format(TIME)}.$EXTENSION"

    fun automaticName(now: LocalDateTime) = "${APP_NAME}_auto_${now.format(TIME)}.$EXTENSION"

    /**
     * The automatic backups in a folder that are too many, when only the newest [keep] stay. Everything else in the
     * folder belongs to the user, backups they made by hand as well.
     */
    fun tooMany(names: List<String>, keep: Int): List<String> =
        names.filter(AUTOMATIC::matches).sortedDescending().drop(keep.coerceAtLeast(1))
}
