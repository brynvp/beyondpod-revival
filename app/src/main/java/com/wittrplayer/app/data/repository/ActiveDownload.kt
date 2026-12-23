package com.wittrplayer.app.data.repository

import android.app.DownloadManager
import com.wittrplayer.app.data.local.entity.EpisodeEntity

/** A download that waits or runs now. */
data class ActiveDownload(val episode: EpisodeEntity, val progress: DownloadProgress)

/** How far a download is, from the columns of Android's DownloadManager. */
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

    companion object {
        fun of(status: Int, reason: Int, bytes: Long, totalBytes: Long) = DownloadProgress(
            stage = when (status) {
                DownloadManager.STATUS_RUNNING -> Stage.RUNNING
                DownloadManager.STATUS_PAUSED  -> when (reason) {
                    DownloadManager.PAUSED_QUEUED_FOR_WIFI     -> Stage.WAITING_FOR_WIFI
                    DownloadManager.PAUSED_WAITING_FOR_NETWORK -> Stage.WAITING_FOR_NETWORK
                    DownloadManager.PAUSED_WAITING_TO_RETRY    -> Stage.RETRYING
                    else                                       -> Stage.WAITING
                }
                // The episode is marked in a moment, by the receiver or by the next check for finished downloads
                DownloadManager.STATUS_SUCCESSFUL, DownloadManager.STATUS_FAILED -> Stage.FINISHING
                else -> Stage.WAITING
            },
            bytes = bytes.coerceAtLeast(0L), totalBytes = totalBytes.coerceAtLeast(0L)   // -1 while unknown
        )
    }
}
