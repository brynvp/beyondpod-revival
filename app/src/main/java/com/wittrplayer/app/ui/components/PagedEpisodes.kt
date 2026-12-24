package com.wittrplayer.app.ui.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemContentType
import com.wittrplayer.app.data.local.entity.EpisodeEntity

/**
 * The rows of a long episode list. One that is not loaded yet takes up the space of a usual row.
 *
 * @param section a name for this part of the list, when the list has more than one. An episode can be in two parts for a
 *                moment, while it moves from one to the other and one of them still shows what it had, and a list ends the
 *                app when two of its rows have the same key.
 */
fun LazyListScope.pagedEpisodes(episodes: LazyPagingItems<EpisodeEntity>, section: String = "", row: @Composable (EpisodeEntity) -> Unit) = items(
    count = episodes.itemCount,
    key = { index -> episodes.peek(index)?.let { "$section${it.id}" } ?: "$section-not-loaded-$index" },
    contentType = episodes.itemContentType { "episode" }
) { index ->
    val episode = episodes[index]
    if (episode == null) Spacer(Modifier.fillMaxWidth().height(112.dp)) else row(episode)
}
