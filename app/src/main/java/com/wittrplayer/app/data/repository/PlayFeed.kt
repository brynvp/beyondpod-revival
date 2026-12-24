package com.wittrplayer.app.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.wittrplayer.app.data.local.dao.EpisodeDao
import com.wittrplayer.app.data.local.dao.FeedDao
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.settings.FeedSettings
import com.wittrplayer.app.ui.screens.feeddetail.FeedEpisodeList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** What "Play" in the menu of a podcast or folder does. */
sealed interface PlayChoice {
    /** @param episodeIds what Up next gets, the first one to play now */
    data class Play(val episodeIds: List<Long>) : PlayChoice

    /** A folder with several books, of which none was begun. */
    data object OpenFolder : PlayChoice
    data object NothingLeft : PlayChoice
}

class PlayFeed @Inject constructor(private val feeds: FeedDao, private val episodes: EpisodeDao, private val settings: DataStore<Preferences>) {

    suspend fun choose(feed: FeedEntity): PlayChoice = withContext(Dispatchers.Default) {
        if (!feed.isBookFolder) return@withContext queueOf(feed)
        val books = feeds.getBooksIn(feed.id)
        val progress = episodes.getBookProgress(feed.id).first().associateBy { it.feedId }
        val last = BookFolder.lastPlayed(books + feed, progress)?.book
        // With one book there is nothing to choose
        val only = (books + feed).filter { it.id in progress }.singleOrNull()
        (last ?: only)?.let { queueOf(it) } ?: PlayChoice.OpenFolder
    }

    private suspend fun queueOf(feed: FeedEntity): PlayChoice {
        val list = FeedEpisodeList.of(FeedSort.sort(episodes.getSummariesForFeed(feed.id).first(), FeedSort.of(feed)))
        val ids = if (feed.isVirtualFeed) FeedPlayOrder.continueFolder(list.shown(isExpanded = true), feed.lastPlayedEpisodeId)
        else FeedSettings(feed, settings.data.first()).let { applied ->
            FeedPlayOrder.playAll(
                list.shown(isExpanded = false), applied.nextEpisode, isSerial = applied.downloadStrategy == DownloadStrategy.DOWNLOAD_IN_ORDER
            )
        }
        return if (ids.isEmpty()) PlayChoice.NothingLeft else PlayChoice.Play(ids)
    }
}
