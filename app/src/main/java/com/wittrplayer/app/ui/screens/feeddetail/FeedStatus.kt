package com.wittrplayer.app.ui.screens.feeddetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wittrplayer.app.data.local.entity.FeedEntity

/** What the screen of a podcast says about the podcast itself, apart from its episodes. */
sealed interface FeedStatus {
    data object Fine : FeedStatus
    data object Loading : FeedStatus
    data object Empty : FeedStatus
    data class Problem(val text: String) : FeedStatus

    companion object {
        /** "No episodes yet" is only true for a feed that was read and has none. */
        fun of(feed: FeedEntity, hasEpisodes: Boolean): FeedStatus {
            val isLoaded = feed.lastUpdated > 0L || feed.isVirtualFeed
            val reason = feed.lastUpdateError
            return when {
                reason != null -> Problem("This podcast could not be ${if (isLoaded) "updated" else "loaded"}: ${reason.removeSuffix(".")}.")
                hasEpisodes    -> Fine
                isLoaded       -> Empty
                else           -> Loading
            }
        }
    }
}

/**
 * Shows [status] above or in place of the episodes.
 *
 * @param onFind searches for the podcast, or null when that is not on offer
 */
@Composable
fun FeedStatusMessage(status: FeedStatus, isRefreshing: Boolean, onRetry: () -> Unit, onFind: (() -> Unit)?) {
    when (status) {
        FeedStatus.Fine    -> Unit
        FeedStatus.Empty   -> Centred { Text("No episodes yet", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        FeedStatus.Loading -> Centred {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(28.dp))
                Text("The episodes are being fetched", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        is FeedStatus.Problem -> Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(status.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onRetry, enabled = !isRefreshing) { Text(if (isRefreshing) "Trying again" else "Retry") }
                if (onFind != null) OutlinedButton(onClick = onFind) { Text("Find this podcast") }
            }
        }
    }
}

@Composable
private fun Centred(content: @Composable () -> Unit) =
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { content() }
