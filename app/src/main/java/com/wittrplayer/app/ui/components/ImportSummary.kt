package com.wittrplayer.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wittrplayer.app.data.repository.ImportNotice
import com.wittrplayer.app.data.repository.ImportProgress
import com.wittrplayer.app.data.repository.ImportStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ImportSummaryViewModel @Inject constructor(private val status: ImportStatus) : ViewModel() {
    /** Null without an import, and until it is read. */
    val state: StateFlow<Pair<ImportProgress, ImportNotice>?> = combine(status.progress, status.notice) { progress, notice -> progress?.let { it to notice } }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun markSeen() { viewModelScope.launch { status.markSeen() } }
    fun close() = set(ImportNotice.CLOSED)
    fun reopen() = set(ImportNotice.SEEN)
    private fun set(notice: ImportNotice) { viewModelScope.launch { status.set(notice) } }
}

/**
 * The progress of an import, and then what came of it, until the user closes it. Shows nothing without one.
 *
 * @param onOpen opens a podcast, or null in the welcome, where that is not possible and nothing has to be closed
 * @param showsDialogs false on a screen that shows the questions of [fix] itself, or each would be asked twice
 */
@Composable
fun ImportSummary(
    modifier: Modifier = Modifier, onOpen: ((feedId: Long) -> Unit)?,
    viewModel: ImportSummaryViewModel = hiltViewModel(), fix: FeedFixViewModel = hiltViewModel(), showsDialogs: Boolean = true
) {
    val state by viewModel.state.collectAsState()
    val (progress, notice) = state ?: return
    if (notice == ImportNotice.CLOSED) return
    if (showsDialogs) FeedFixDialogs(fix)
    Card(modifier.fillMaxWidth(), shape = CARD_SHAPE) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!progress.isFinished) {
                val done = progress.total - progress.pending
                Text("Fetching your podcasts", style = MaterialTheme.typography.titleMedium)
                LinearProgressIndicator(progress = { done.toFloat() / progress.total }, modifier = Modifier.fillMaxWidth())
                Text("$done of ${progress.total} done. You can use the app in the meantime.", style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            LaunchedEffect(notice) { if (notice == ImportNotice.NEW) viewModel.markSeen() }
            Text(IMPORT_COMPLETE, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            Text(progress.counts, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            progress.notes.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            val retrying by fix.retrying.collectAsState()
            progress.problems.forEach { (feed, reason) ->
                HorizontalDivider()
                val open = if (onOpen == null) Modifier else Modifier.clickable(onClickLabel = "Open") { onOpen(feed.id) }
                Column {
                    Column(open.fillMaxWidth()) {
                        Text(feed.title, style = MaterialTheme.typography.titleSmall)
                        FailureText(reason, style = MaterialTheme.typography.bodySmall)
                    }
                    FeedFixButtons(feed, feed.id in retrying, onRetry = { fix.retry(feed.id) }, fix)
                }
            }
            if (onOpen != null) {
                HorizontalDivider()
                Text(
                    "You can open this summary again in Settings, under Backup & Restore.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = viewModel::close) { Text(if (progress.problems.isEmpty()) "Close" else "Keep all") }
            }
        }
    }
}

/** Below every screen: an import that finished in the meantime, until the user has seen its summary. */
@Composable
fun ImportFinishedCard(onShow: () -> Unit, viewModel: ImportSummaryViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    val (progress, notice) = state ?: return
    if (notice != ImportNotice.NEW || !progress.isFinished) return
    Card(Modifier.fillMaxWidth().padding(horizontal = CARD_GAP, vertical = CARD_GAP / 2), shape = CARD_SHAPE) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)) {
            Text(IMPORT_COMPLETE, style = MaterialTheme.typography.titleMedium)
            Text(progress.counts, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onShow) { Text("Show") }
                TextButton(onClick = viewModel::markSeen) { Text("Later") }
            }
        }
    }
}

const val IMPORT_COMPLETE = "Your import is complete"
