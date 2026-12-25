package com.wittrplayer.app.ui.screens.downloads

import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.local.entity.FeedEntity
import java.util.Locale

/**
 * The downloads of one podcast in "On this phone".
 *
 * @param feed null when it is not in the list of podcasts any more
 * @param episodes newest download first
 * @param oldest when the oldest of them was downloaded
 */
data class DownloadGroup(val feedId: Long, val feed: FeedEntity?, val episodes: List<EpisodeSummary>, val bytes: Long, val oldest: Long) {
    val title: String get() = feed?.title?.takeIf { it.isNotBlank() } ?: "Podcast without a name"
}

enum class GroupSort(val label: String) { SIZE("Size"), NAME("Name"), OLDEST("Oldest download") }

/** What a clean-up would delete. [kept] protected episodes stay, whatever the user answers. */
data class CleanUp(val title: String, val episodeIds: List<Long>, val bytes: Long, val kept: Int) {
    /** "12 episodes, 1.4 GB" */
    val amount: String get() = "${if (episodeIds.size == 1) "1 episode" else "${episodeIds.size} episodes"}, ${DownloadGroups.size(bytes)}"
}

/** How the Downloads screen groups what is on the phone, and what its two clean-up actions take. Folders of the user are never in it. */
object DownloadGroups {

    fun of(downloaded: List<EpisodeSummary>, sizes: Map<Long, Long>, feeds: Map<Long, FeedEntity>, sort: GroupSort): List<DownloadGroup> {
        val groups = downloaded.groupBy { it.feedId }.map { (feedId, episodes) ->
            DownloadGroup(feedId, feeds[feedId], episodes, episodes.sumOf { sizes[it.id] ?: 0L }, episodes.minOf { it.downloadedAt ?: 0L })
        }
        val byName = compareBy<DownloadGroup>({ it.title.lowercase(Locale.getDefault()) }, { it.feedId })
        return when (sort) {
            GroupSort.SIZE   -> groups.sortedWith(compareByDescending<DownloadGroup> { it.bytes }.then(byName))
            GroupSort.NAME   -> groups.sortedWith(byName)
            GroupSort.OLDEST -> groups.sortedWith(compareBy<DownloadGroup> { it.oldest }.then(byName))
        }
    }

    /** "Delete played downloads": what the user finished, of all podcasts. A played episode that was downloaded again is not finished. */
    fun played(downloaded: List<EpisodeSummary>, sizes: Map<Long, Long>): CleanUp =
        cleanUp("Delete played downloads?", downloaded.filter { it.isFinished }, sizes)

    /** "Delete all downloads of this podcast". */
    fun all(group: DownloadGroup, sizes: Map<Long, Long>): CleanUp = cleanUp("Delete all downloads of ${group.title}?", group.episodes, sizes)

    /** A protected episode is never among them (rule 4). */
    private fun cleanUp(title: String, candidates: List<EpisodeSummary>, sizes: Map<Long, Long>): CleanUp {
        val (kept, deleted) = candidates.partition { it.isProtected }
        return CleanUp(title, deleted.map { it.id }, deleted.sumOf { sizes[it.id] ?: 0L }, kept.size)
    }

    /** "850 MB", "1.4 GB". In steps of a thousand, as phones show storage. */
    fun size(bytes: Long): String = when {
        bytes >= 1_000_000_000 -> String.format(Locale.getDefault(), "%.1f GB", bytes / 1_000_000_000.0)
        bytes >= 1_000_000     -> "${bytes / 1_000_000} MB"
        bytes > 0              -> "less than 1 MB"
        else                   -> "0 MB"
    }
}
