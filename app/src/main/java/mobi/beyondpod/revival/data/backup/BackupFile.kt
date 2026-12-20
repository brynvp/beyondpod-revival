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

    /** For a backup that the user makes by hand. [BackupSlot] has the names of the automatic ones. */
    fun name(now: LocalDateTime) = "${APP_NAME}_backup_${now.format(TIME)}.$EXTENSION"
}
