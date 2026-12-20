package mobi.beyondpod.revival.ui.screens.feeddetail

import mobi.beyondpod.revival.data.local.entity.DownloadStateEnum
import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.data.local.entity.PlayState

/**
 * The episode list of a feed, split for the screen. Every stored episode is in exactly one of the three.
 *
 * @param current   still in the RSS
 * @param older     no longer in the RSS, always shown
 * @param collapsed no longer in the RSS, shown only after "Show older episodes"
 */
data class FeedEpisodeList(
    val current: List<EpisodeEntity>,
    val older: List<EpisodeEntity>,
    val collapsed: List<EpisodeEntity>
) {
    fun shown(isExpanded: Boolean): List<EpisodeEntity> = current + older + if (isExpanded) collapsed else emptyList()

    companion object {
        /** Up to this many older episodes are simply shown. */
        const val MAX_OLDER_SHOWN = 10

        /** Keeps the order of [episodes]. An older episode that the user is busy with is never collapsed. */
        fun of(episodes: List<EpisodeEntity>): FeedEpisodeList {
            val (older, current) = episodes.partition { it.isArchived }
            val (inUse, idle) = older.partition { it.isInUse }
            return if (idle.size <= MAX_OLDER_SHOWN) FeedEpisodeList(current, older, emptyList())
            else FeedEpisodeList(current, inUse, idle)
        }

        private val EpisodeEntity.isInUse: Boolean
            get() = isInMyEpisodes || isStarred || playState == PlayState.IN_PROGRESS ||
                downloadState in setOf(
                    DownloadStateEnum.QUEUED, DownloadStateEnum.DOWNLOADING,
                    DownloadStateEnum.DOWNLOADED, DownloadStateEnum.FAILED
                )
    }
}
