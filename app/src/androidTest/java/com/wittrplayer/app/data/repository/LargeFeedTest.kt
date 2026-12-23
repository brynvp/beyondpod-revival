package com.wittrplayer.app.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.PlayState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A feed of 5,000 episodes, the size spec §13 asks for. Run it on Android 8 to 11 (API 26 to 30), where SQLite
 * allows only 999 variables in a statement. From API 31 the limit is 32,766, so the old code passed there.
 */
@RunWith(AndroidJUnit4::class)
class LargeFeedTest {

    private val size = 5_000
    private lateinit var db: WittrPlayerDatabase
    private lateinit var repository: EpisodeRepositoryImpl
    private var feedId = 0L
    private lateinit var ids: List<Long>

    private fun rss(n: Int) = EpisodeEntity(
        feedId = feedId, guid = "g$n", title = "Episode $n", url = "https://example.com/$n.mp3",
        description = "Notes ".repeat(1_000), duration = 60_000L + n, pubDate = 1_700_000_000_000L - n * 86_400_000L
    )

    @Before
    fun open() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext, WittrPlayerDatabase::class.java
        ).build()
        repository = EpisodeRepositoryImpl(
            db, db.episodeDao(), db.feedDao(), db.smartPlaylistDao(), db.queueSnapshotDao()
        )
        feedId = db.feedDao().upsertFeed(FeedEntity(url = "https://example.com/feed", title = "Feed"))
        ids = repository.upsertFromRss(feedId, (1..size).map(::rss))
    }

    @After
    fun close() = db.close()

    @Test
    fun markAllPlayed() = runBlocking {
        repository.batchMarkPlayed(ids)
        assertEquals(size, db.episodeDao().getEpisodesForFeedList(feedId).count { it.playState == PlayState.PLAYED })
    }

    @Test
    fun refresh_archivesOnlyTheEpisodesThatLeftTheRss() = runBlocking {
        val other = db.feedDao().upsertFeed(FeedEntity(url = "https://example.com/other", title = "Other"))
        repository.upsertFromRss(other, listOf(rss(1).copy(feedId = other)))

        val stillListed = repository.upsertFromRss(feedId, (1..size - 1_500).map(::rss))
        db.episodeDao().archiveRemovedEpisodes(feedId, stillListed)

        val episodes = db.episodeDao().getEpisodesForFeedList(feedId)
        assertEquals(stillListed.toSet(), episodes.filter { !it.isArchived }.map { it.id }.toSet())
        assertEquals(1_500, episodes.count { it.isArchived })
        assertEquals(false, db.episodeDao().getEpisodesForFeedList(other).single().isArchived)
    }

    /** The lists hold only the summaries, and load the full rows of the page on screen. */
    @Test
    fun theListOfAFeed_hasEveryEpisode_andLoadsAPageOfIt() = runBlocking {
        repository.batchMarkPlayed(ids.take(1))
        db.episodeDao().archiveRemovedEpisodes(feedId, ids.drop(1))
        val summaries = repository.getSummariesForFeed(feedId).first()
        assertEquals("newest first, and the one that left the RSS last", ids.drop(1) + ids.first(), summaries.map { it.id })
        assertEquals(true to PlayState.PLAYED, summaries.last().let { it.isArchived to it.playState })
        val wanted = summaries.subList(2_000, 2_100).map { it.id }
        val page = repository.getEpisodesByIds(wanted)
        assertEquals(wanted.toSet(), page.map { it.id }.toSet())
        assertEquals(6_000, page.first().description.length)
    }

    @Test
    fun unsubscribe_removesEveryPlaylistEntry() = runBlocking {
        val dao = db.manualPlaylistDao()
        listOf(ids.first(), ids.last(), ids.last() + 1).forEachIndexed { index, id ->
            db.openHelper.writableDatabase.execSQL(
                "INSERT INTO manual_playlist_episodes (playlistId, episodeId, position) VALUES (1, $id, $index)"
            )
        }
        dao.removeEpisodes(ids)
        assertEquals(listOf(ids.last() + 1), dao.getPlaylistItems(1).map { it.episodeId })
    }
}
