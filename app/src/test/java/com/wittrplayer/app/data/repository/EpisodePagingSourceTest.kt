package com.wittrplayer.app.data.repository

import androidx.paging.PagingSource.LoadParams
import androidx.paging.PagingSource.LoadResult
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodePagingSourceTest {

    private val ids = (1000L downTo 1L).toList()
    private val loaded = mutableListOf<Int>()

    private fun source(ids: List<Long> = this.ids, missing: Long? = null) = EpisodePagingSource(ids) { wanted ->
        loaded += wanted.size
        // Not in the order asked for, as from the database
        wanted.filter { it != missing }.sorted().map { EpisodeEntity(id = it, feedId = 1, guid = "$it", title = "E$it", url = "u$it") }
    }

    private suspend fun page(source: EpisodePagingSource, params: LoadParams<Int>) = source.load(params) as LoadResult.Page

    @Test
    fun `a page has the episodes in the order of the list, and only those are loaded`() = runTest {
        val page = page(source(), LoadParams.Refresh(500, 100, true))
        assertEquals(ids.subList(500, 600), page.data.map { it.id })
        assertEquals(listOf(500, 600, 500, 400), listOf(page.prevKey, page.nextKey, page.itemsBefore, page.itemsAfter))
        assertEquals(listOf(100), loaded)
    }

    @Test
    fun `the pages before and after join up`() = runTest {
        assertEquals(ids.subList(450, 500), page(source(), LoadParams.Prepend(500, 50, true)).data.map { it.id })
        assertEquals(ids.subList(600, 650), page(source(), LoadParams.Append(600, 50, true)).data.map { it.id })
        val first = page(source(), LoadParams.Prepend(20, 50, true))
        assertEquals(ids.subList(0, 20) to null, first.data.map { it.id } to first.prevKey)
        val last = page(source(), LoadParams.Append(980, 50, true))
        assertEquals(ids.subList(980, 1000) to null, last.data.map { it.id } to last.nextKey)
    }

    @Test
    fun `a list that became shorter shows its end, and an empty one nothing`() = runTest {
        assertEquals(ids.take(30), page(source(ids.take(30)), LoadParams.Refresh(900, 100, true)).data.map { it.id })
        assertEquals(emptyList<Long>(), page(source(emptyList()), LoadParams.Refresh(900, 100, true)).data.map { it.id })
        assertEquals(listOf(30), loaded)
    }

    @Test
    fun `an episode that is gone makes the list load again`() = runTest {
        assertTrue(source(missing = 990).load(LoadParams.Refresh(null, 100, true)) is LoadResult.Invalid)
    }
}
