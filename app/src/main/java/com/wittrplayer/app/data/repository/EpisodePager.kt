package com.wittrplayer.app.data.repository

import androidx.paging.InvalidatingPagingSourceFactory
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.cachedIn
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow

/**
 * The full rows of a long list of episodes, loaded around the place the user is looking at. The IDs decide what is in the
 * list and in which order, so whoever has them also knows the queue, without loading anything.
 */
class EpisodePager(private val load: suspend (ids: List<Long>) -> List<EpisodeEntity>, scope: CoroutineScope) {

    @Volatile
    private var ids: List<Long> = emptyList()

    private val sources = InvalidatingPagingSourceFactory { EpisodePagingSource(ids, load) }

    val episodes: Flow<PagingData<EpisodeEntity>> = Pager(CONFIG, pagingSourceFactory = sources).flow.cachedIn(scope)

    /** Shows [ids] from now on. Also call this when only the episodes changed: it reads the rows on screen again. */
    fun show(ids: List<Long>) {
        this.ids = ids
        sources.invalidate()
    }

    companion object {
        private const val PAGE = 50

        // With placeholders the list has its full length from the start, so the position survives a reload
        val CONFIG = PagingConfig(
            pageSize = PAGE, prefetchDistance = PAGE, enablePlaceholders = true, initialLoadSize = 2 * PAGE,
            maxSize = 8 * PAGE, jumpThreshold = 4 * PAGE
        )
    }
}

/** Keys are positions in [ids]. */
internal class EpisodePagingSource(
    private val ids: List<Long>,
    private val load: suspend (ids: List<Long>) -> List<EpisodeEntity>
) : PagingSource<Int, EpisodeEntity>() {

    override val jumpingSupported: Boolean get() = true

    override fun getRefreshKey(state: PagingState<Int, EpisodeEntity>): Int? =
        state.anchorPosition?.let { (it - state.config.initialLoadSize / 2).coerceAtLeast(0) }

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, EpisodeEntity> {
        val key = params.key ?: 0
        val (from, to) = when (params) {
            is LoadParams.Prepend -> (key - params.loadSize).coerceAtLeast(0) to key.coerceAtMost(ids.size)
            is LoadParams.Append -> key.coerceAtMost(ids.size) to (key + params.loadSize).coerceAtMost(ids.size)
            is LoadParams.Refresh -> {
                // The list may have become shorter than the place that was on screen
                val start = key.coerceIn(0, (ids.size - params.loadSize).coerceAtLeast(0))
                start to (start + params.loadSize).coerceAtMost(ids.size)
            }
        }
        val wanted = ids.subList(from, to)
        val found = if (wanted.isEmpty()) emptyMap() else load(wanted).associateBy { it.id }
        // An episode was deleted since the IDs were read. The new IDs are on their way.
        if (found.size != wanted.size) return LoadResult.Invalid()
        return LoadResult.Page(
            data = wanted.map(found::getValue),
            prevKey = from.takeIf { it > 0 },
            nextKey = to.takeIf { it < ids.size },
            itemsBefore = from,
            itemsAfter = ids.size - to
        )
    }
}
