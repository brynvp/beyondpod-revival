package com.wittrplayer.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wittrplayer.app.data.local.entity.BookProgress
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.ContinueBook
import com.wittrplayer.app.data.repository.FeedHealth
import com.wittrplayer.app.data.repository.FolderLevel
import com.wittrplayer.app.data.repository.FolderRow
import java.util.Locale

/**
 * The subfolders of a folder, with "Continue" above them.
 *
 * @param selection the books that the user ticked to remove them together. A folder that only holds others cannot be ticked
 * @param onOpen a book opens its own screen, also when it holds other books. A folder that only holds others opens the next level
 */
fun LazyListScope.folderRows(
    level: FolderLevel, menu: FeedMenu, onContinue: (FeedEntity) -> Unit, selection: FeedSelection = FeedSelection(), onOpen: (FolderRow) -> Unit
) {
    level.continueWith?.let { item(key = "continue") { ContinueCard(it) { onContinue(it.book) } } }
    items(level.rows, key = { "folder_${it.path}" }, contentType = { "folder" }) { row ->
        val padding = PaddingValues(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp)
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = CARD_GAP, vertical = CARD_GAP / 2)
        ) {
            if (row.book != null) FeedMenuRow(
                row.book, menu, { onOpen(row) }, padding, isSelected = selection.ids?.contains(row.book.id), onToggle = { selection.toggle(row.book.id) }
            ) { FolderRowContent(row) }
            else Row(Modifier.clickable(onClickLabel = "Open") { onOpen(row) }.fillMaxWidth().padding(padding), verticalAlignment = Alignment.CenterVertically) {
                FolderRowContent(row)
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.FolderRowContent(row: FolderRow) {
    FeedCover(row.book, 56.dp)
    Spacer(Modifier.width(12.dp))
    Column(Modifier.weight(1f)) {
        MiddleText(row.name, style = MaterialTheme.typography.titleSmall, maxLines = 3)
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        val problem = row.book?.let(FeedHealth::label)
        val text = listOfNotNull(problem, if (row.booksBelow > 0) bookCount(row.booksBelow) else null, row.progress?.let(::progressText)).joinToString(" • ")
        Text(text, style = MaterialTheme.typography.bodySmall, color = muted)
        row.progress?.takeIf { it.isStarted && !it.isFinished }?.let { ProgressLine(it) }
    }
}

@Composable
private fun ContinueCard(last: ContinueBook, onContinue: () -> Unit) = Card(Modifier.fillMaxWidth().padding(horizontal = CARD_GAP, vertical = CARD_GAP / 2)) {
    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        FeedCover(last.book, 56.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            MiddleText(last.book.title, style = MaterialTheme.typography.titleSmall, maxLines = 4)
            Text(progressText(last.progress), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ProgressLine(last.progress)
        }
        Button(onClick = onContinue, contentPadding = PaddingValues(start = 12.dp, end = 16.dp)) {
            Icon(Icons.Default.PlayArrow, contentDescription = null)
            Text("Continue")
        }
    }
}

/** The text above it says the same to a screen reader. */
@Composable
private fun ProgressLine(progress: BookProgress) =
    LinearProgressIndicator(progress = { progress.fraction }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp).clearAndSetSemantics {})

internal fun bookCount(books: Int) = if (books == 1) "1 book" else "$books books"

/** "12 files, 5 h 3 min", then "34%, 3 h 20 min left", then "Finished". */
internal fun progressText(progress: BookProgress): String {
    val files = if (progress.files == 1) "1 file" else "${progress.files} files"
    return when {
        progress.isFinished      -> "Finished"
        !progress.isStarted      -> listOfNotNull(files, duration(progress.durationMs)).joinToString(", ")
        progress.durationMs > 0  -> "${percent(progress.fraction)}, " + (duration(progress.durationMs - progress.playedMs) ?: "0 min") + " left"
        else                     -> "${progress.finished} of $files finished"
    }
}

/** Never 0% for a book that was begun, nor 100% before the end. */
private fun percent(fraction: Float) = String.format(Locale.getDefault(), "%d%%", (fraction * 100).toInt().coerceIn(1, 99))

private fun duration(ms: Long): String? {
    val minutes = (ms + 30_000) / 60_000
    return when {
        ms <= 0      -> null
        minutes < 1  -> "less than 1 min"
        minutes < 60 -> "$minutes min"
        else         -> "${minutes / 60} h ${minutes % 60} min"
    }
}
