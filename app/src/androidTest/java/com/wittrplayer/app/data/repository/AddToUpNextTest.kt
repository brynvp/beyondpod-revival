package com.wittrplayer.app.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.QueueSnapshotItemEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** "Add to Up next" on a card: at the end of what waits, once, and never in the way of the episode that plays. */
@RunWith(AndroidJUnit4::class)
class AddToUpNextTest {

    private lateinit var db: WittrPlayerDatabase
    private val dao get() = db.queueSnapshotDao()

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, WittrPlayerDatabase::class.java).build()
    }

    @After
    fun close() = db.close()

    private fun item(episodeId: Long) = QueueSnapshotItemEntity(snapshotId = 0, episodeId = episodeId, position = 0, episodeTitleSnapshot = "Episode $episodeId")

    private suspend fun queue() = dao.getActiveSnapshotOnce()!!.let { it.currentItemIndex to dao.getSnapshotItemsList(it.id).map { item -> item.episodeId } }

    private suspend fun start(vararg episodeIds: Long, at: Int) {
        dao.replaceActiveSnapshot(com.wittrplayer.app.data.local.entity.QueueSnapshotEntity(sourcePlaylistId = 7), episodeIds.mapIndexed { i, id -> item(id).copy(position = i) })
        dao.updateCurrentIndex(at)
    }

    @Test
    fun anEpisode_goesToTheEnd_andTheCursorStays() = runBlocking {
        start(1, 2, 3, at = 1)
        val added = dao.addAtEnd(item(9))
        assertEquals(1 to listOf(1L, 2L, 3L, 9L), queue())
        assertEquals(7L, dao.getActiveSnapshotOnce()!!.sourcePlaylistId)   // the same queue, so the panel does not start over

        dao.removeItem(added!!)   // "Undo"
        assertEquals(1 to listOf(1L, 2L, 3L), queue())
    }

    @Test
    fun anEpisodeThatWaitsOrPlays_isNotAddedTwice_butOneThatWasPlayedIs() = runBlocking {
        start(1, 2, 3, at = 1)
        assertNull(dao.addAtEnd(item(3)))
        assertNull(dao.addAtEnd(item(2)))
        dao.addAtEnd(item(1))
        assertEquals(1 to listOf(1L, 2L, 3L, 1L), queue())
    }

    @Test
    fun withNothingInUpNext_itStartsOne_behindTheEpisodeInThePlayer() = runBlocking {
        dao.addAtEnd(item(5))
        assertEquals(0 to listOf(5L), queue())

        dao.deleteAllSnapshots()
        dao.addAtEnd(item(5), playing = item(4))
        assertEquals(0 to listOf(4L, 5L), queue())

        // A queue that has run out counts as none
        start(1, 2, at = 2)
        dao.addAtEnd(item(5), playing = item(5))
        assertEquals(0 to listOf(5L), queue())
    }
}
