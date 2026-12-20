package mobi.beyondpod.revival.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mobi.beyondpod.revival.data.local.BeyondPodDatabase
import mobi.beyondpod.revival.data.local.entity.DownloadStateEnum
import mobi.beyondpod.revival.data.local.entity.DownloadStrategy
import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.data.local.entity.FeedEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** My Episodes (§7.5) against a real (in-memory) database: the list, its order, and the queue started from it. */
@RunWith(AndroidJUnit4::class)
class MyEpisodesTest {

    private lateinit var db: BeyondPodDatabase
    private lateinit var repository: EpisodeRepositoryImpl
    private var playlistId = 0L

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext, BeyondPodDatabase::class.java
        ).build()
        repository = EpisodeRepositoryImpl(
            db, db.episodeDao(), db.feedDao(), db.smartPlaylistDao(), db.queueSnapshotDao()
        )
        runBlocking {
            PlaylistRepositoryImpl(db.smartPlaylistDao(), db.episodeDao(), db.feedDao()).seedDefaultPlaylistsIfNeeded()
            playlistId = db.smartPlaylistDao().getMyEpisodesPlaylist()!!.id
        }
    }

    @After
    fun close() = db.close()

    private suspend fun addEpisodes(
        count: Int, feed: FeedEntity = FeedEntity(url = "u${System.nanoTime()}", title = "F")
    ): List<Long> {
        val feedId = db.feedDao().upsertFeed(feed)
        return db.episodeDao().insertEpisodes((1..count).map {
            EpisodeEntity(
                feedId = feedId, guid = "g$it", title = "E$it", url = "https://example.com/$it.mp3", duration = 100_000
            )
        })
    }

    private suspend fun download(id: Long) {
        db.episodeDao().claimDownload(id, isManual = false)
        db.episodeDao().attachDownload(id, dmId = id)
        assertEquals(1, db.episodeDao().markDownloadComplete(id, id, "/$id.mp3", 10, now = id))
    }

    private suspend fun myEpisodes() = repository.getMyEpisodes().first().map { it.id }

    private suspend fun queue() =
        db.queueSnapshotDao().run { getSnapshotItemsList(getActiveSnapshotOnce()!!.id).map { it.episodeId } }

    private suspend fun queueCursor() = queue()[db.queueSnapshotDao().getActiveSnapshotOnce()!!.currentItemIndex]

    @Test
    fun addedEpisodes_goToTheEnd_andKeepTheOrderOfADrag() = runBlocking {
        val (a, b, c, d) = addEpisodes(4)
        for (id in listOf(c, a, b, a)) repository.addToMyEpisodes(id)
        assertEquals(listOf(c, a, b), myEpisodes())

        repository.reorderMyEpisodes(listOf(b, c, a))
        repository.addToMyEpisodes(d)
        assertEquals(listOf(b, c, a, d), myEpisodes())

        // The order of a drag that started before d was added
        repository.reorderMyEpisodes(listOf(a, 999, c, b))
        assertEquals(listOf(a, c, b, d), myEpisodes())
    }

    @Test
    fun removeAndClear_keepTheEpisodes() = runBlocking {
        val (a, b, c) = addEpisodes(3)
        for (id in listOf(a, b, c)) repository.addToMyEpisodes(id)
        repository.removeFromMyEpisodes(b)
        assertEquals(listOf(a, c), myEpisodes())
        repository.clearMyEpisodes()
        assertEquals(emptyList<Long>(), myEpisodes())
        assertEquals(0, db.manualPlaylistDao().getPlaylistItems(playlistId).size)
        for (id in listOf(a, b, c)) assertNotNull(repository.getEpisodeById(id))
    }

    @Test
    fun finishedDownloads_areAddedForNewestFeedsWithTheSettingOn() = runBlocking {
        for (strategy in DownloadStrategy.entries) for (isOn in listOf(true, false)) {
            val (id) = addEpisodes(1, FeedEntity(
                url = "$strategy$isOn", title = "F", downloadStrategy = strategy, autoAddToMyEpisodes = isOn
            ))
            download(id)
            val expected = isOn && strategy in listOf(DownloadStrategy.GLOBAL, DownloadStrategy.DOWNLOAD_NEWEST)
            assertEquals("$strategy, setting $isOn", expected, repository.getEpisodeById(id)!!.isInMyEpisodes)
        }
    }

    @Test
    fun aFinishedEpisode_leavesTheList_butNotTheQueue() = runBlocking {
        val (auto, manual, other) = addEpisodes(3)
        download(auto)
        repository.addToMyEpisodes(manual)
        repository.addToMyEpisodes(other)
        repository.buildQueueSnapshot(playlistId, myEpisodes(), auto).getOrThrow()

        repository.savePlayPosition(auto, 89_000)
        assertEquals(listOf(auto, manual, other), myEpisodes())
        repository.savePlayPosition(auto, 90_000)
        assertEquals(listOf(manual, other), myEpisodes())
        repository.batchMarkPlayed(listOf(manual))
        assertEquals(listOf(other), myEpisodes())
        assertEquals(listOf(auto, manual, other), queue())
        assertEquals(auto, queueCursor())

        // A finished episode that the user adds again stays until it is finished again
        repository.addToMyEpisodes(auto)
        repository.savePlayPosition(auto, 95_000)
        assertEquals(listOf(other, auto), myEpisodes())
        repository.markReplaying(auto)
        repository.savePlayPosition(auto, 95_000)
        assertEquals(listOf(other), myEpisodes())
    }

    @Test
    fun aDeletedDownload_leavesTheList_unlessTheUserAddedTheEpisode() = runBlocking {
        val (auto, manual) = addEpisodes(2)
        repository.addToMyEpisodes(manual)
        download(auto)
        download(manual)
        assertEquals(listOf(manual, auto), myEpisodes())
        for (id in listOf(auto, manual)) db.episodeDao().markDownloadDeleted(id)
        assertEquals(listOf(manual), myEpisodes())
        assertEquals(DownloadStateEnum.DELETED, repository.getEpisodeById(auto)!!.downloadState)
    }

    @Test
    fun theQueueStartedFromTheList_followsTheUser() = runBlocking {
        val (a, b, c, d) = addEpisodes(4)
        for (id in listOf(a, b, c, d)) repository.addToMyEpisodes(id)
        repository.buildQueueSnapshot(playlistId, myEpisodes(), b).getOrThrow()

        repository.reorderMyEpisodes(listOf(d, b, a, c))
        assertEquals(listOf(d, b, a, c), queue())
        assertEquals(b, queueCursor())

        repository.removeFromMyEpisodes(d)
        assertEquals(listOf(b, a, c), queue())
        assertEquals(b, queueCursor())

        repository.removeFromMyEpisodes(b)   // it is playing
        assertEquals(listOf(b, a, c), queue())

        repository.clearMyEpisodes()
        assertNull(db.queueSnapshotDao().getActiveSnapshotOnce())
    }

    @Test
    fun aShuffledQueueAndOneFromElsewhere_stayAsTheyAre() = runBlocking {
        val (a, b, c) = addEpisodes(3)
        for (id in listOf(a, b, c)) repository.addToMyEpisodes(id)

        repository.buildQueueSnapshot(playlistId, listOf(c, a, b)).getOrThrow()
        repository.reorderMyEpisodes(listOf(b, a, c))
        assertEquals(listOf(c, a, b), queue())

        repository.buildQueueSnapshot(null, listOf(b, a, c)).getOrThrow()
        repository.reorderMyEpisodes(listOf(a, b, c))
        repository.removeFromMyEpisodes(a)
        repository.clearMyEpisodes()
        assertEquals(listOf(b, a, c), queue())
    }
}
