package com.wittrplayer.app.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.EpisodeSortOrder
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.NextEpisode
import com.wittrplayer.app.data.local.entity.PlayState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Turning a list on screen into the queue, against a real (in-memory) database. */
@RunWith(AndroidJUnit4::class)
class QueueBuildTest {

    private lateinit var db: WittrPlayerDatabase
    private lateinit var repository: EpisodeRepositoryImpl

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext, WittrPlayerDatabase::class.java
        ).build()
        repository = EpisodeRepositoryImpl(
            db, db.episodeDao(), db.feedDao(), db.smartPlaylistDao(), db.queueSnapshotDao()
        )
    }

    @After
    fun close() = db.close()

    private suspend fun addEpisodes(title: String, count: Int): List<Long> {
        val feedId = db.feedDao().upsertFeed(FeedEntity(url = "https://example.com/$title", title = title))
        return db.episodeDao().insertEpisodes((1..count).map {
            EpisodeEntity(feedId = feedId, guid = "g$it", title = "$title $it", url = "https://example.com/$it.mp3")
        })
    }

    private suspend fun queue() = db.queueSnapshotDao().getSnapshotItemsList(db.queueSnapshotDao().getActiveSnapshotOnce()!!.id)

    @Test
    fun queue_hasTheListsOrderAndStartsAtTheTappedEpisode() = runBlocking {
        val (a1, a2) = addEpisodes("A", 2)
        val (b1, b2) = addEpisodes("B", 2)

        repository.buildQueueSnapshot(7, listOf(b2, a1, b1, a2), startEpisodeId = b1).getOrThrow()

        val snapshot = db.queueSnapshotDao().getActiveSnapshotOnce()!!
        assertEquals(listOf(b2, a1, b1, a2), queue().map { it.episodeId })
        assertEquals(listOf("B", "A", "B", "A"), queue().map { it.feedTitleSnapshot })
        assertEquals(2, snapshot.currentItemIndex)
        assertEquals(7L, snapshot.sourcePlaylistId)
    }

    @Test
    fun finishing_countsOnePlay_andMarkingAsPlayedNone() = runBlocking {
        val (heard, marked) = addEpisodes("A", 2)
        val dao = db.episodeDao()
        dao.upsertEpisode(dao.getEpisodeById(heard)!!.copy(duration = 100_000))
        suspend fun plays(id: Long) = dao.getEpisodeById(id)!!.let { it.playCount to (it.lastPlayed != null) }

        repository.savePlayPosition(heard, 89_000)
        assertEquals(0 to false, plays(heard))
        val start = System.currentTimeMillis()
        repository.savePlayPosition(heard, 90_000)
        repository.savePlayPosition(heard, 95_000)
        repository.finishPlaying(heard)
        assertEquals(1 to true, plays(heard))
        assertEquals(true, dao.getEpisodeById(heard)!!.lastPlayed!! in start..System.currentTimeMillis())

        repository.markReplaying(heard)
        repository.savePlayPosition(heard, 5_000)
        assertEquals(1 to true, plays(heard))
        repository.finishPlaying(heard)
        assertEquals(2 to true, plays(heard))

        repository.batchMarkPlayed(listOf(marked))
        repository.finishPlaying(marked)
        assertEquals(0 to false, plays(marked))
    }

    @Test
    fun queue_startsAtTheTappedEpisodeWhenAnEarlierOneIsGone() = runBlocking {
        val (first, second) = addEpisodes("A", 2)

        repository.buildQueueSnapshot(null, listOf(999, first, second), startEpisodeId = second).getOrThrow()

        assertEquals(listOf(first to 0, second to 1), queue().map { it.episodeId to it.position })
        assertEquals(1, db.queueSnapshotDao().getActiveSnapshotOnce()!!.currentItemIndex)
    }

    @Test
    fun queue_canHoldAWholeLargeFeed() = runBlocking {
        val ids = addEpisodes("A", 2_500).reversed()

        repository.buildQueueSnapshot(null, ids, startEpisodeId = ids[1_700]).getOrThrow()

        assertEquals(ids, queue().map { it.episodeId })
        assertEquals(1_700, db.queueSnapshotDao().getActiveSnapshotOnce()!!.currentItemIndex)
    }

    @Test
    fun replay_countsAsInProgressUntilItFinishesAgain() = runBlocking {
        val (id, other) = addEpisodes("A", 2)
        db.episodeDao().upsertEpisode(db.episodeDao().getEpisodeById(id)!!.copy(duration = 100_000))
        repository.savePlayPosition(id, 95_000)
        assertEquals(setOf(id), repository.getFinishedIds(listOf(id, other, 999)))

        repository.markReplaying(id)
        repository.savePlayPosition(id, 5_000)
        assertEquals(PlayState.IN_PROGRESS, db.episodeDao().getEpisodeById(id)!!.playState)
        assertEquals(emptySet<Long>(), repository.getFinishedIds(listOf(id)))

        repository.savePlayPosition(id, 95_000)
        assertEquals(setOf(id), repository.getFinishedIds(listOf(id)))
    }

    @Test
    fun aFinishedEpisodeThatIsDownloadedAgain_waitsToBeReplayed() = runBlocking {
        val (id, other) = addEpisodes("A", 2)
        repository.batchMarkPlayed(listOf(id, other))
        db.episodeDao().claimDownload(id, isManual = true)
        assertEquals(setOf(other), repository.getFinishedIds(listOf(id, other)))
    }

    @Test
    fun inTheOrderShown_theQueueFollowsTheList_andSortingAgainLeavesItAlone() = runBlocking {
        val ids = addEpisodes("A", 20)
        val feedId = db.episodeDao().getEpisodeById(ids[0])!!.feedId
        ids.forEachIndexed { i, id -> db.episodeDao().upsertEpisode(db.episodeDao().getEpisodeById(id)!!.copy(pubDate = 1_000L * i)) }
        db.feedDao().writeFeed(db.feedDao().getFeedById(feedId)!!.copy(nextEpisode = NextEpisode.AS_SHOWN))
        suspend fun shown() = FeedSort.sort(repository.getSummariesForFeed(feedId).first(), FeedSort.of(db.feedDao().getFeedById(feedId)))
        suspend fun play(id: Long) = FeedPlayOrder.queueFrom(id, shown(), db.feedDao().getFeedById(feedId)!!.nextEpisode!!)
            .also { repository.buildQueueSnapshot(null, it, id).getOrThrow() }

        db.feedDao().setEpisodeSortOrder(feedId, EpisodeSortOrder.TITLE_ASC)
        play(ids[2])
        assertEquals(ids.subList(2, 17), queue().map { it.episodeId })   // A 3 to A 17, in natural order
        val before = queue() to db.queueSnapshotDao().getActiveSnapshotOnce()

        db.feedDao().setEpisodeSortOrder(feedId, EpisodeSortOrder.PUB_DATE_DESC)
        assertEquals(ids.reversed(), shown().map { it.id })
        assertEquals(before, queue() to db.queueSnapshotDao().getActiveSnapshotOnce())
        play(ids[2])
        assertEquals(listOf(ids[2], ids[1], ids[0]), queue().map { it.episodeId })
    }
}
