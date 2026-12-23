package com.wittrplayer.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import com.wittrplayer.app.data.repository.ImportProgress
import com.wittrplayer.app.data.repository.ImportStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

@HiltViewModel
class ImportSummaryViewModel @Inject constructor(private val status: ImportStatus) : ViewModel() {
    val progress: StateFlow<ImportProgress?> = status.progress
    fun close() = status.close()
}

/**
 * The progress of an import, and then what came of it. Shows nothing without one.
 *
 * @param onOpen opens a podcast that needs attention, or null where that is not possible
 */
@Composable
fun ImportSummary(modifier: Modifier = Modifier, onOpen: ((feedId: Long) -> Unit)?, viewModel: ImportSummaryViewModel = hiltViewModel()) {
    val current by viewModel.progress.collectAsState()
    val progress = current ?: return
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!progress.isFinished) {
                Text("Fetching your podcasts", style = MaterialTheme.typography.titleMedium)
                LinearProgressIndicator(progress = { progress.done.toFloat() / progress.total }, modifier = Modifier.fillMaxWidth())
                Text("${progress.done} of ${progress.total} done. You can use the app in the meantime.", style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            Text("Your import is complete", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            progress.summary.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            progress.problems.forEach { problem ->
                val open = if (onOpen == null) Modifier else Modifier.clickable(onClickLabel = "Open ${problem.title}") { onOpen(problem.feedId) }
                Column(open.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text(problem.title, style = MaterialTheme.typography.titleSmall)
                    Text(problem.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
            if (onOpen != null) TextButton(onClick = viewModel::close) { Text("Close") }
        }
    }
}
