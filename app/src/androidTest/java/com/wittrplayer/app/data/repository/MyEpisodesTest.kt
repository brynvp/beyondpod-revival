package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.PlayState
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.QueueSnapshotItemEntity
import androidx.datastore.preferences.core.emptyPreferences
import com.wittrplayer.app.data.settings.FeedSettings
import com.wittrplayer.app.data.settings.MyEpisodesPlace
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

    private lateinit var db: WittrPlayerDatabase
    private lateinit var repository: EpisodeRepositoryImpl
    private var playlistId = 0L

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext, WittrPlayerDatabase::class.java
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

    private suspend fun download(
        id: Long, isManual: Boolean = false, place: MyEpisodesPlace? = MyEpisodesPlace.TOP, topIsAfter: Long? = null
    ) {
        val feed = db.feedDao().getFeedById(db.episodeDao().getEpisodeById(id)!!.feedId)
        val addsAutomatic = FeedSettings(feed, emptyPreferences()).addsDownloadsToMyEpisodes
        db.episodeDao().claimDownload(id, isManual)
        assertEquals(1, db.episodeDao().markDownloadComplete(id, "/$id.mp3", 10, now = id, addsAutomatic, place, topIsAfter))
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
    fun manualDownloads_goToTheTop_whateverTheFeedIsSetTo() = runBlocking {
        val (a, b, c, d) = addEpisodes(4, FeedEntity(
            url = "manual", title = "F", downloadStrategy = DownloadStrategy.MANUAL, autoAddToMyEpisodes = false
        ))
        repository.addToMyEpisodes(a)
        download(b, isManual = true)
        assertEquals(listOf(b, a), myEpisodes())
        download(c, isManual = true, place = MyEpisodesPlace.BOTTOM)
        assertEquals(listOf(b, a, c), myEpisodes())
        download(a, isManual = true)   // the user already gave it a place
        assertEquals(listOf(b, a, c), myEpisodes())
        download(d, isManual = true, place = null)
        assertEquals(listOf(b, a, c), myEpisodes())
    }

    @Test
    fun aManualDownload_playsNext_whileMyEpisodesIsPlaying() = runBlocking {
        val (a, b, c, d) = addEpisodes(4)
        for (id in listOf(a, b, c)) repository.addToMyEpisodes(id)
        repository.buildQueueSnapshot(playlistId, myEpisodes(), b).getOrThrow()
        assertEquals(b, db.queueSnapshotDao().currentEpisodeFrom(playlistId))

        download(d, isManual = true, topIsAfter = b)
        assertEquals(listOf(a, b, d, c), myEpisodes())
        val item = QueueSnapshotItemEntity(snapshotId = 0, episodeId = d, position = 0)
        repeat(2) { db.queueSnapshotDao().playNextFrom(playlistId, item) }
        assertEquals(listOf(a, b, d, c), queue())
        assertEquals(b, queueCursor())

        repository.reorderMyEpisodes(listOf(b, c, d, a))   // the queue still follows the list
        assertEquals(listOf(b, c, d, a), queue())

        repository.buildQueueSnapshot(null, listOf(a, b)).getOrThrow()   // a queue from elsewhere is left alone
        db.queueSnapshotDao().playNextFrom(playlistId, item)
        assertEquals(listOf(a, b), queue())
        assertNull(db.queueSnapshotDao().currentEpisodeFrom(playlistId))
    }

    @Test
    fun aPlayedEpisode_comesBackToTheListWhenTheUserDownloadsItAgain() = runBlocking {
        val (a, b) = addEpisodes(2)
        repository.batchMarkPlayed(listOf(a, b))
        download(a, isManual = true)
        download(b)
        assertEquals(listOf(a), myEpisodes())
        db.episodeDao().markDownloadDeleted(a)
        assertEquals(emptyList<Long>(), myEpisodes())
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

    private suspend fun entries() = db.manualPlaylistDao().getPlaylistItems(playlistId)

    @Test
    fun undo_putsTheEpisodeBackAsItWas_alsoInTheQueue() = runBlocking {
        val ids = addEpisodes(4)
        val (a, b, c, d) = ids
        for (id in listOf(a, b, d)) repository.addToMyEpisodes(id)
        download(c)   // joined by itself, and leaves again with its download
        repository.reorderMyEpisodes(ids)
        repository.buildQueueSnapshot(playlistId, ids, a).getOrThrow()
        val before = entries()
        val episodes = ids.map { repository.getEpisodeById(it) }
        for (id in ids) {
            val removed = repository.removeFromMyEpisodes(id)!!
            assertEquals(ids - id, myEpisodes())
            repository.restoreToMyEpisodes(removed)
            repository.restoreToMyEpisodes(removed)
            assertEquals(before, entries())
            assertEquals(episodes, ids.map { repository.getEpisodeById(it) })
            assertEquals(ids, queue())
            assertEquals(a, queueCursor())
        }
        assertNull(repository.removeFromMyEpisodes(999))
    }

    @Test
    fun undo_afterOtherChanges_keepsThem() = runBlocking {
        val (a, b, c, d) = addEpisodes(4)
        for (id in listOf(a, b, c)) repository.addToMyEpisodes(id)
        val removed = repository.removeFromMyEpisodes(c)!!
        repository.removeFromMyEpisodes(b)
        repository.addToMyEpisodes(d)
        repository.restoreToMyEpisodes(removed)
        assertEquals(listOf(a, c, d), myEpisodes())   // after a, the nearest one before it that is left

        val again = repository.removeFromMyEpisodes(a)!!
        repository.addToMyEpisodes(a)                 // the user added it again meanwhile
        repository.restoreToMyEpisodes(again)
        assertEquals(listOf(c, d, a), myEpisodes())
    }

    /** "Mark All Played" on a podcast acts at once and takes its episodes out of My Episodes, so it can be undone. */
    @Test
    fun markAllPlayed_canBeUndone_andKeepsWhatHappenedSince() = runBlocking {
        val ids = addEpisodes(5)
        val other = addEpisodes(1).single()
        listOf(ids[0], other, ids[1], ids[2]).forEach { repository.addToMyEpisodes(it) }
        db.episodeDao().updatePlayState(ids[1], PlayState.IN_PROGRESS)
        db.episodeDao().updatePlayState(ids[3], PlayState.PLAYED)   // finished before: not part of what changes
        val listBefore = myEpisodes()
        suspend fun states() = ids.map { db.episodeDao().getEpisodeById(it)!!.playState }
        val statesBefore = states()

        val marked = repository.markAllPlayed(ids)
        assertEquals(4, marked.count)
        assertEquals(List(5) { PlayState.PLAYED }, states())
        assertEquals(listOf(other), myEpisodes())

        // Meanwhile the user starts one of them again
        db.episodeDao().updatePlayState(ids[4], PlayState.IN_PROGRESS)
        repository.undoMarkPlayed(marked)
        assertEquals(statesBefore.dropLast(1) + PlayState.IN_PROGRESS, states())
        assertEquals("back where they were", listBefore, myEpisodes())
    }
}
