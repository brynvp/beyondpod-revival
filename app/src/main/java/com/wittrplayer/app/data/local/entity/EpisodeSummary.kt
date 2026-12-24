package com.wittrplayer.app.data.local.entity

/**
 * What decides in which list an episode is, and where. A list of thousands of episodes is held in memory as these, and the
 * screen loads the full rows page by page, see EpisodePager. The show notes are most of the size of a full row.
 */
data class EpisodeSummary(
    val id: Long,
    val feedId: Long,
    val title: String,
    val pubDate: Long,
    val mimeType: String,
    val duration: Long,
    val playState: PlayState,
    val playedFraction: Float,
    val playCount: Int,
    val lastPlayed: Long?,
    val isStarred: Boolean,
    val isProtected: Boolean,
    val isArchived: Boolean,
    val downloadState: DownloadStateEnum,
    val downloadError: String? = null,   // this and the next only so that a list notices the change
    val playbackError: String? = null,
    val localFilePath: String?,
    val filePath: String? = null,
    val downloadedAt: Long?,
    val replayPending: Boolean,
    val isInMyEpisodes: Boolean
) {
    /** The same as for [EpisodeEntity]. */
    val isFinished: Boolean get() = playState == PlayState.PLAYED && !replayPending
}
