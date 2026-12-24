package com.wittrplayer.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.wittrplayer.app.data.local.entity.FeedEntity

/**
 * The picture of a podcast or of a folder on the phone. A folder without one has a book or a folder instead, also until it is found
 * (BookCovers).
 *
 * @param feed null for a folder that only holds other folders
 */
@Composable
fun FeedCover(feed: FeedEntity?, size: Dp, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(6.dp)) {
    Box(modifier.size(size).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant), Alignment.Center) {
        if (feed == null || feed.isVirtualFeed) Icon(
            if (feed == null || feed.isBookFolder) Icons.Default.Folder else Icons.AutoMirrored.Filled.MenuBook, contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(size * 0.5f)
        )
        if (feed?.imageUrl != null) AsyncImage(feed.imageUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}
