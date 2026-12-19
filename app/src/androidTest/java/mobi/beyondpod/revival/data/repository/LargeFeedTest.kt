package mobi.beyondpod.revival.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import mobi.beyondpod.revival.data.local.BeyondPodDatabase
import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.data.local.entity.FeedEntity
import mobi.beyondpod.revival.data.local.entity.ManualPlaylistEpisodeCrossRef
import mobi.beyondpod.revival.data.local.entity.PlayState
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
    private lateinit var db: BeyondPodDatabase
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
            InstrumentationRegistry.getInstrumentation().targetContext, BeyondPodDatabase::class.java
        ).build()
        repository = EpisodeRepositoryImpl(
            db.episodeDao(), db.feedDao(), db.manualPlaylistDao(), db.smartPlaylistDao(), db.queueSnapshotDao()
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

    @Test
    fun unsubscribe_removesEveryPlaylistEntry() = runBlocking {
        val dao = db.manualPlaylistDao()
        dao.insertCrossRef(ManualPlaylistEpisodeCrossRef(1, ids.first(), 0))
        dao.insertCrossRef(ManualPlaylistEpisodeCrossRef(1, ids.last(), 1))
        dao.insertCrossRef(ManualPlaylistEpisodeCrossRef(1, ids.last() + 1, 2))
        dao.removeEpisodes(ids)
        assertEquals(listOf(ids.last() + 1), dao.getPlaylistItems(1).map { it.episodeId })
    }
}
