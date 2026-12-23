package com.wittrplayer.app.data.local

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import com.wittrplayer.app.data.local.entity.QueueSnapshotEntity
import com.wittrplayer.app.data.local.entity.QueueSnapshotItemEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Saving the queue order after a drag, against a real (in-memory) database. */
@RunWith(AndroidJUnit4::class)
class QueueReorderTest {

    private lateinit var db: WittrPlayerDatabase
    private val dao get() = db.queueSnapshotDao()

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext, WittrPlayerDatabase::class.java
        ).build()
    }

    @After
    fun close() = db.close()

    /** Episode 20 is in the queue twice. The cursor is on its second copy. */
    private suspend fun queue(): QueueSnapshotEntity {
        val items = listOf(10L, 20L, 30L, 20L).mapIndexed { index, episodeId ->
            QueueSnapshotItemEntity(snapshotId = 0, episodeId = episodeId, position = index)
        }
        dao.replaceActiveSnapshot(QueueSnapshotEntity(currentItemIndex = 3), items)
        return dao.getActiveSnapshotOnce()!!
    }

    @Test
    fun reorder_keepsTheSnapshotAndTheCurrentItem() = runBlocking {
        val before = queue()
        val (a, b, c, d) = dao.getSnapshotItemsList(before.id).map { it.id }

        dao.reorderActiveSnapshot(listOf(d, a, b, c))

        val after = dao.getSnapshotItemsList(before.id)
        assertEquals(listOf(d, a, b, c), after.map { it.id })
        assertEquals(listOf(0, 1, 2, 3), after.map { it.position })
        assertEquals(before.copy(currentItemIndex = 0), dao.getActiveSnapshotOnce())
    }

    @Test
    fun reorder_copesWithAQueueThatChangedMeanwhile() = runBlocking {
        val before = queue()
        val (a, b, c, d) = dao.getSnapshotItemsList(before.id).map { it.id }

        dao.reorderActiveSnapshot(listOf(c, 999, a))   // 999 is gone, b and d were not on screen

        assertEquals(listOf(c, a, b, d), dao.getSnapshotItemsList(before.id).map { it.id })
        assertEquals(3, dao.getActiveSnapshotOnce()!!.currentItemIndex)
    }

    @Test
    fun aDragInUpNext_keepsTheCurrentItemAndWhatCameBefore_alsoWhenPlaybackMovedOn() = runBlocking {
        val before = queue()
        val (a, b, c, d) = dao.getSnapshotItemsList(before.id).map { it.id }
        dao.updateCurrentIndex(1)

        dao.reorderAfterCurrent(listOf(d, c))
        assertEquals(listOf(a, b, d, c), dao.getSnapshotItemsList(before.id).map { it.id })

        dao.updateCurrentIndex(2)   // d plays now, but the list on screen still had it
        dao.reorderAfterCurrent(listOf(c, d))
        assertEquals(listOf(a, b, d, c), dao.getSnapshotItemsList(before.id).map { it.id })
        assertEquals(2, dao.getActiveSnapshotOnce()!!.currentItemIndex)
    }

    @Test
    fun clearingUpNext_keepsTheCurrentItem() = runBlocking {
        val before = queue()
        dao.updateCurrentIndex(1)
        dao.removeAfterCurrent()
        assertEquals(listOf(10L, 20L), dao.getSnapshotItemsList(before.id).map { it.episodeId })
        assertEquals(before.copy(currentItemIndex = 1), dao.getActiveSnapshotOnce())
    }

    @Test
    fun removingAnItem_keepsItsOtherCopyAndTheCurrentItem() = runBlocking {
        val before = queue()
        val (a, b, c, d) = dao.getSnapshotItemsList(before.id).map { it.id }
        suspend fun remove(id: Long): Pair<List<Long>, Int> {
            dao.removeItem(id)
            val items = dao.getSnapshotItemsList(before.id)
            assertEquals(items.indices.toList(), items.map { it.position })
            return items.map { it.id } to dao.getActiveSnapshotOnce()!!.currentItemIndex
        }

        assertEquals(listOf(a, c, d) to 2, remove(b))   // before the current one
        assertEquals(listOf(a, c, d) to 2, remove(b))   // a second swipe that arrives late
        assertEquals(listOf(a, c) to 1, remove(d))      // the current one, at the end
        dao.updateCurrentIndex(0)
        assertEquals(listOf(a) to 0, remove(c))         // after the current one
        assertEquals(emptyList<Long>() to 0, remove(a))
    }
}
