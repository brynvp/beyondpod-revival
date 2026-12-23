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
import androidx.paging.compose.itemKey
import com.wittrplayer.app.data.local.entity.EpisodeEntity

/** The rows of a long episode list. One that is not loaded yet takes up the space of a usual row. */
fun LazyListScope.pagedEpisodes(episodes: LazyPagingItems<EpisodeEntity>, row: @Composable (EpisodeEntity) -> Unit) = items(
    count = episodes.itemCount,
    key = episodes.itemKey { it.id },
    contentType = episodes.itemContentType { "episode" }
) { index ->
    val episode = episodes[index]
    if (episode == null) Spacer(Modifier.fillMaxWidth().height(112.dp)) else row(episode)
}
