package com.wittrplayer.app.data.repository

import androidx.datastore.preferences.core.Preferences
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.local.entity.NextEpisode
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.settings.AppSettings

/**
 * Which episode follows another one when a feed is played: the newer one, the older one, or the one below it in the list.
 * FeedSettings.nextEpisode says which. A folder has parts instead, which always play as the list shows them. Only for episodes played
 * from their feed. A playlist and My Episodes play in the order they show.
 */
object FeedPlayOrder {

    /** The most episodes of a feed that go in the queue at once. A feed can have thousands. */
    const val MAX_QUEUE = 15

    /**
     * The queue when [tappedId] is tapped in the list of its feed: that episode and the ones that follow it. Nothing
     * from before it.
     *
     * @param shown the list as the screen shows it
     */
    fun queueFrom(tappedId: Long, shown: List<EpisodeSummary>, next: NextEpisode): List<Long> =
        inOrder(shown, next).map { it.id }.dropWhile { it != tappedId }.take(MAX_QUEUE)

    /**
     * The queue for "Play All" on a feed: the newest unfinished episodes, in play order. A serial feed starts at its
     * oldest unfinished episode instead, and one that plays in the order shown at the top of the list.
     */
    fun playAll(shown: List<EpisodeSummary>, next: NextEpisode, isSerial: Boolean): List<Long> {
        val unfinished = inOrder(shown, next).filterNot { it.isFinished }
        return (if (next == NextEpisode.NEWER && !isSerial) unfinished.takeLast(MAX_QUEUE) else unfinished.take(MAX_QUEUE)).map { it.id }
    }

    /** The episode to play after [finishedId] when there is no queue and the feed plays in the order shown. */
    fun nextShown(finishedId: Long, shown: List<EpisodeSummary>): Long? =
        shown.dropWhile { it.id != finishedId }.drop(1).firstOrNull { !it.isFinished }?.id

    /**
     * The queue when [tappedId] is tapped in a folder: that part and everything below it in the list. A book can have more parts than
     * [MAX_QUEUE], and it must not stop halfway.
     */
    fun folderFrom(tappedId: Long, shown: List<EpisodeSummary>): List<Long> =
        shown.dropWhile { it.id != tappedId }.filter { it.id == tappedId || it.hasFile }.map { it.id }

    /** The queue for "Play All" on a folder: from the first part that is not finished. */
    fun playFolder(shown: List<EpisodeSummary>): List<Long> = shown.filter { it.hasFile && !it.isFinished }.map { it.id }

    /**
     * The queue for "Play" on a folder: from the part that was played last, or the one after it when that is finished, to the end. Without
     * one it starts at the first part that is not finished. Empty when all of them are.
     *
     * @param lastPlayedId null, or a part that is gone, when it is not known. Then the last part that was started counts
     */
    fun continueFolder(shown: List<EpisodeSummary>, lastPlayedId: Long?): List<Long> {
        val last = shown.firstOrNull { it.id == lastPlayedId } ?: shown.lastOrNull { it.playState == PlayState.IN_PROGRESS }
        val next = last?.let { if (it.hasFile && !it.isFinished) it.id else nextInFolder(it.id, shown) }
            ?: shown.firstOrNull { it.hasFile && !it.isFinished }?.id
            ?: return emptyList()
        return folderFrom(next, shown)
    }

    /** The part to play after [finishedId] when there is no queue. */
    fun nextInFolder(finishedId: Long, shown: List<EpisodeSummary>): Long? =
        shown.dropWhile { it.id != finishedId }.drop(1).firstOrNull { it.hasFile && !it.isFinished }?.id

    private val EpisodeSummary.hasFile: Boolean get() = downloadState != DownloadStateEnum.DELETED

    /** Newer and older go by date alone: archived episodes are at the end of the list on screen, whatever their date. */
    private fun inOrder(shown: List<EpisodeSummary>, next: NextEpisode): List<EpisodeSummary> {
        if (next == NextEpisode.AS_SHOWN) return shown
        val newestFirst = shown.sortedByDescending { it.pubDate }   // stable, so equal dates keep the list's order
        return if (next == NextEpisode.NEWER) newestFirst.asReversed() else newestFirst
    }
}

/** "Next episode in a feed". The newer one is the default. */
val Preferences.nextEpisode: NextEpisode
    get() = NextEpisode.entries.firstOrNull { it.name == this[AppSettings.NEXT_EPISODE] }
        ?: if (this[AppSettings.AUTOPLAY_NEWER_NEXT] == false) NextEpisode.OLDER else NextEpisode.NEWER
