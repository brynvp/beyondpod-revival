package com.wittrplayer.app.ui.screens.feeddetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.FeedHealth
import com.wittrplayer.app.ui.components.FailureText

const val NO_AUDIO_IN_FOLDER = "No audio files found in this folder."

/** What the screen of a podcast says about the podcast itself, apart from its episodes. */
sealed interface FeedStatus {
    data object Fine : FeedStatus
    data object Loading : FeedStatus
    data object Empty : FeedStatus
    data object EmptyFolder : FeedStatus

    /** @param isUpdateError the last update failed, which says nothing about the podcast itself */
    data class Problem(val text: String, val isUpdateError: Boolean) : FeedStatus

    companion object {
        /** "No episodes yet" is only true for a feed that was read and has none. */
        fun of(feed: FeedEntity, hasEpisodes: Boolean): FeedStatus {
            val problem = FeedHealth.describe(feed)
            return when {
                problem != null -> Problem(problem, isUpdateError = feed.problem == null)
                hasEpisodes     -> Fine
                feed.isVirtualFeed   -> EmptyFolder
                feed.lastUpdated > 0L -> Empty
                else            -> Loading
            }
        }
    }
}

/**
 * Shows [status] above or in place of the episodes.
 *
 * @param actions what the user can do about a problem
 */
@Composable
fun FeedStatusMessage(status: FeedStatus, actions: @Composable () -> Unit) {
    when (status) {
        FeedStatus.Fine    -> Unit
        FeedStatus.Empty   -> Centred { Text("No episodes yet", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        FeedStatus.EmptyFolder -> Centred {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(NO_AUDIO_IN_FOLDER)
                Text(
                    "Is the audio in subfolders? Then add this folder again with “Add Folder”.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
                )
            }
        }
        FeedStatus.Loading -> Centred {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(28.dp))
                Text("The episodes are being fetched", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        is FeedStatus.Problem -> Card(Modifier.fillMaxWidth().padding(12.dp)) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)) {
                FailureText(status.text, color = if (status.isUpdateError) MaterialTheme.colorScheme.error else LocalContentColor.current)
                actions()
            }
        }
    }
}

@Composable
private fun Centred(content: @Composable () -> Unit) =
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { content() }
