package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.EpisodeEntity

/** A download that waits or runs now. */
data class ActiveDownload(val episode: EpisodeEntity, val progress: DownloadProgress)

/** How far a download is. */
data class DownloadProgress(val stage: Stage, val bytes: Long = 0L, val totalBytes: Long = 0L) {

    enum class Stage(val label: String) {
        STARTING("Starting"),
        WAITING("Waiting"),
        WAITING_FOR_WIFI("Waiting for Wi-Fi"),
        WAITING_FOR_NETWORK("Waiting for a connection"),
        RETRYING("Trying again soon"),
        RUNNING("Downloading"),
        FINISHING("Finishing");

        val isWaiting: Boolean
            get() = this == WAITING || this == WAITING_FOR_WIFI || this == WAITING_FOR_NETWORK || this == RETRYING
    }

    /** From 0 to 1, or null when the size is not known. */
    val fraction: Float?
        get() = if (totalBytes > 0) (bytes.toFloat() / totalBytes).coerceIn(0f, 1f) else null

    /** For example "Downloading, 12.3 of 45.0 MB". */
    val text: String
        get() = when {
            bytes <= 0      -> stage.label
            totalBytes <= 0 -> "${stage.label}, ${megabytes(bytes)} MB"
            else            -> "${stage.label}, ${megabytes(bytes)} of ${megabytes(totalBytes)} MB"
        }

    private fun megabytes(bytes: Long) = "%.1f".format(bytes / 1_000_000.0)
}
