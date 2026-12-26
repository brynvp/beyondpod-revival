package com.wittrplayer.app.data.local.entity

/**
 * What the screen of a podcast shows of its episodes, the user's choice in its menu. Stored with the podcast by name, null for
 * "Show all", so never rename one: databases and backups have them.
 */
enum class EpisodeFilter(val title: String, val nothingText: String) {
    /** Not finished: new, begun, or downloaded again to hear once more. */
    UNPLAYED("Unplayed only", "No unplayed episodes."),

    /** On the phone. */
    DOWNLOADED("Downloaded only", "No downloaded episodes.");

    fun matches(episode: EpisodeSummary): Boolean = when (this) {
        UNPLAYED   -> !(episode.playState == PlayState.PLAYED && !episode.replayPending)
        DOWNLOADED -> episode.downloadState == DownloadStateEnum.DOWNLOADED
    }

    companion object {
        const val SHOW_ALL = "Show all"

        /** [episodes] as they are, or the ones that [filter] lets through, in the same order. */
        fun apply(episodes: List<EpisodeSummary>, filter: EpisodeFilter?): List<EpisodeSummary> =
            if (filter == null) episodes else episodes.filter(filter::matches)

        /** The name of the choice, also of "Show all". */
        fun title(filter: EpisodeFilter?): String = filter?.title ?: SHOW_ALL
    }
}
