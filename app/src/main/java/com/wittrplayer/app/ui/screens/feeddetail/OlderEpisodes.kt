package com.wittrplayer.app.ui.screens.feeddetail

import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.local.entity.PlayState

/**
 * The episode list of a feed, split for the screen. Every stored episode is in exactly one of the three.
 *
 * @param current   still in the RSS
 * @param older     no longer in the RSS, always shown
 * @param collapsed no longer in the RSS, shown only after "Show older episodes"
 */
data class FeedEpisodeList(
    val current: List<EpisodeSummary>,
    val older: List<EpisodeSummary>,
    val collapsed: List<EpisodeSummary>
) {
    val size: Int get() = current.size + older.size + collapsed.size

    fun shown(isExpanded: Boolean): List<EpisodeSummary> = current + older + if (isExpanded) collapsed else emptyList()

    companion object {
        /** Up to this many older episodes are simply shown. */
        const val MAX_OLDER_SHOWN = 10

        /** Keeps the order of [episodes]. An older episode that the user is busy with is never collapsed. */
        fun of(episodes: List<EpisodeSummary>): FeedEpisodeList {
            val (older, current) = episodes.partition { it.isArchived }
            val (inUse, idle) = older.partition { it.isInUse }
            return if (idle.size <= MAX_OLDER_SHOWN) FeedEpisodeList(current, older, emptyList())
            else FeedEpisodeList(current, inUse, idle)
        }

        private val EpisodeSummary.isInUse: Boolean
            get() = isInMyEpisodes || isStarred || playState == PlayState.IN_PROGRESS ||
                downloadState in setOf(
                    DownloadStateEnum.QUEUED, DownloadStateEnum.DOWNLOADING,
                    DownloadStateEnum.DOWNLOADED, DownloadStateEnum.FAILED
                )
    }
}
