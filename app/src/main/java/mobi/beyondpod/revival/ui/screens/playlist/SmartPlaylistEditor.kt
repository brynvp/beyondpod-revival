package mobi.beyondpod.revival.ui.screens.playlist

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import mobi.beyondpod.revival.data.local.entity.BlockEpisodeOrder
import mobi.beyondpod.revival.data.local.entity.BlockSource
import mobi.beyondpod.revival.data.local.entity.EpisodeSortOrder
import mobi.beyondpod.revival.data.local.entity.LogicalConnector
import mobi.beyondpod.revival.data.local.entity.OnEmptyAction
import mobi.beyondpod.revival.data.local.entity.PlayState
import mobi.beyondpod.revival.data.local.entity.PlaylistRuleMode
import mobi.beyondpod.revival.data.local.entity.RuleField
import mobi.beyondpod.revival.data.local.entity.RuleOperator
import mobi.beyondpod.revival.data.local.entity.SmartPlaylistBlock
import mobi.beyondpod.revival.data.local.entity.SmartPlaylistRule
import mobi.beyondpod.revival.data.repository.isValid
import mobi.beyondpod.revival.data.repository.operators
import mobi.beyondpod.revival.service.PlaybackSpeedPolicy

/**
 * Editor tab of a playlist: mode toggle Standard/Advanced (CLAUDE.md rule #3), blocks or rules, and settings.
 * Every option shown here must work in the mode it is shown in. My Episodes is the user's own list (§7.5), so it has
 * no rules, size or sort order to edit.
 */
@Composable
internal fun SmartPlaylistEditor(viewModel: SmartPlaylistDetailViewModel, isMyEpisodes: Boolean) {
    val feeds by viewModel.feeds.collectAsState()
    val categories by viewModel.categories.collectAsState()
    val feedNames = feeds.associate { it.id to it.title }
    val categoryNames = categories.associate { it.id to it.name }
    val isStandard = viewModel.editMode == PlaylistRuleMode.SEQUENTIAL_BLOCKS

    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = viewModel.editName,
                onValueChange = viewModel::onNameChange,
                label = { Text("Playlist name") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                enabled = !isMyEpisodes
            )
            Spacer(Modifier.height(16.dp))
            if (isMyEpisodes) {
                Text(
                    text = "My Episodes is your own list, so it has no rules. Add episodes from their menu. " +
                        "On the My Episodes screen you can remove them and change their order.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(16.dp))
            }
        }

        if (!isMyEpisodes) {
            item { ModeSection(isStandard, viewModel::toggleMode) }

            if (isStandard) {
                item { SectionTitle("Blocks") }
                itemsIndexed(viewModel.editBlocks) { index, block ->
                    BlockRow(
                        block = block,
                        feedNames = feedNames,
                        categoryNames = categoryNames,
                        onUpdate = { viewModel.updateBlock(index, it) },
                        onDelete = { viewModel.removeBlock(index) }
                    )
                    Spacer(Modifier.height(8.dp))
                }
                item { AddButton("Add Block", viewModel::addBlock) }
            } else {
                item { SectionTitle("Rules") }
                itemsIndexed(viewModel.editRules) { index, rule ->
                    RuleRow(
                        rule = rule,
                        index = index,
                        feedNames = feedNames,
                        categoryNames = categoryNames,
                        onUpdate = { viewModel.updateRule(index, it) },
                        onDelete = { viewModel.removeRule(index) }
                    )
                    Spacer(Modifier.height(8.dp))
                }
                item { AddButton("Add Rule", viewModel::addRule) }
            }
        }

        item {
            HorizontalDivider()
            Spacer(Modifier.height(12.dp))
            SectionTitle("Settings")

            if (!isMyEpisodes) {
                OutlinedTextField(
                    value = viewModel.editMaxItems,
                    onValueChange = { text -> viewModel.onMaxItemsChange(text.filter { it.isDigit() }.take(6)) },
                    label = { Text("Max items (0 = unlimited)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                Spacer(Modifier.height(8.dp))

                // In Standard mode the blocks set the order
                if (!isStandard) {
                    Dropdown(
                        label = "Sort order",
                        selected = viewModel.editSortOrder,
                        options = EpisodeSortOrder.entries - EpisodeSortOrder.MANUAL,
                        display = { it.toDisplay() },
                        onSelect = viewModel::onSortOrderChange
                    )
                    Spacer(Modifier.height(8.dp))
                }

                Dropdown(
                    label = "If no episodes match",
                    selected = viewModel.editOnEmptyAction,
                    options = OnEmptyAction.entries,
                    display = { if (it == OnEmptyAction.DO_NOTHING) "Do nothing" else "Play all unplayed" },
                    onSelect = viewModel::onOnEmptyActionChange
                )
                Spacer(Modifier.height(8.dp))

                ToggleRow(
                    label = "Auto-play",
                    subtitle = "Start playing when this playlist is opened, unless something is playing already",
                    checked = viewModel.editAutoPlay,
                    onCheckedChange = viewModel::onAutoPlayChange
                )
            }

            Dropdown(
                label = "Playback speed",
                selected = viewModel.editSpeed,
                options = listOf(null) + PlaybackSpeedPolicy.SPEEDS,
                display = { if (it == null) "The speed of each podcast" else PlaybackSpeedPolicy.label(it) },
                onSelect = viewModel::onSpeedChange
            )
            Spacer(Modifier.height(8.dp))

            ToggleRow(
                label = "Continue on complete",
                subtitle = "Go on with the next episode of this playlist when one finishes",
                checked = viewModel.editContinueOnComplete,
                onCheckedChange = viewModel::onContinueOnCompleteChange
            )

            Spacer(Modifier.height(16.dp))
            Button(onClick = viewModel::savePlaylist, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Save, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Save")
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ModeSection(isStandard: Boolean, onToggle: () -> Unit) {
    SectionTitle("Mode")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = if (isStandard) "Standard (Sequential Blocks)" else "Advanced (Filter Rules)",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onToggle) { Text(if (isStandard) "Switch to Advanced" else "Switch to Standard") }
    }
    Text(
        text = if (isStandard) "Each block adds its episodes after those of the block above it."
               else "The playlist contains every episode that matches the rules, read from top to bottom.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
    )
    Spacer(Modifier.height(16.dp))
    HorizontalDivider()
    Spacer(Modifier.height(12.dp))
}

// ── Sequential block row ──────────────────────────────────────────────────────

@Composable
private fun BlockRow(
    block: SmartPlaylistBlock,
    feedNames: Map<Long, String>,
    categoryNames: Map<Long, String>,
    onUpdate: (SmartPlaylistBlock) -> Unit,
    onDelete: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
        RowHeader(title = "Block", deleteLabel = "Remove block", onDelete = onDelete)

        Dropdown(
            label = "Source",
            selected = block.source,
            options = BlockSource.entries,
            display = { it.toDisplay() },
            // A feed ID means nothing as a category ID
            onSelect = { if (it != block.source) onUpdate(block.copy(source = it, sourceId = null)) }
        )
        Spacer(Modifier.height(4.dp))

        when (block.source) {
            BlockSource.ALL_FEEDS -> Unit
            BlockSource.FEED -> SourcePicker("Feed", block.sourceId, feedNames) { onUpdate(block.copy(sourceId = it)) }
            BlockSource.CATEGORY ->
                SourcePicker("Category", block.sourceId, categoryNames) { onUpdate(block.copy(sourceId = it)) }
        }

        Dropdown(
            label = "Order",
            selected = block.order,
            options = BlockEpisodeOrder.entries,
            display = { it.toDisplay() },
            onSelect = { onUpdate(block.copy(order = it)) }
        )
        Spacer(Modifier.height(4.dp))

        OutlinedTextField(
            value = if (block.count > 0) block.count.toString() else "",
            onValueChange = { text ->
                onUpdate(block.copy(count = text.filter { it.isDigit() }.take(6).toIntOrNull() ?: 0))
            },
            label = { Text("Number of episodes") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            isError = block.count <= 0,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
        )
        Spacer(Modifier.height(4.dp))

        ToggleRow(
            label = "Downloaded only",
            subtitle = null,
            checked = block.onlyDownloaded,
            onCheckedChange = { onUpdate(block.copy(onlyDownloaded = it)) }
        )
    }
    HorizontalDivider(thickness = 0.5.dp)
}

// ── Filter rule row ───────────────────────────────────────────────────────────

@Composable
private fun RuleRow(
    rule: SmartPlaylistRule,
    index: Int,
    feedNames: Map<Long, String>,
    categoryNames: Map<Long, String>,
    onUpdate: (SmartPlaylistRule) -> Unit,
    onDelete: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
        RowHeader(title = if (index == 0) "Where" else null, deleteLabel = "Remove rule", onDelete = onDelete) {
            Dropdown(
                label = "Connector",
                selected = rule.logicalConnector,
                options = LogicalConnector.entries,
                display = { it.name },
                onSelect = { onUpdate(rule.copy(logicalConnector = it)) },
                modifier = Modifier.weight(1f)
            )
        }

        Dropdown(
            label = "Field",
            selected = rule.field,
            options = RuleField.entries,
            display = { it.toDisplay() },
            onSelect = {
                if (it != rule.field) onUpdate(rule.copy(field = it, operator = it.operators.first(), value = it.defaultValue()))
            }
        )
        Spacer(Modifier.height(4.dp))

        Dropdown(
            label = "Operator",
            selected = rule.operator,
            options = rule.field.operators,
            display = { it.toDisplay() },
            onSelect = { onUpdate(rule.copy(operator = it)) },
            isError = rule.operator !in rule.field.operators
        )
        Spacer(Modifier.height(4.dp))

        val choices = rule.field.valueChoices()
        val update: (String) -> Unit = { onUpdate(rule.copy(value = it)) }
        when {
            rule.field == RuleField.FEED_ID ->
                SourcePicker("Feed", rule.value.toLongOrNull(), feedNames) { update(it.toString()) }
            rule.field == RuleField.CATEGORY_ID ->
                SourcePicker("Category", rule.value.toLongOrNull(), categoryNames) { update(it.toString()) }
            choices != null -> Dropdown(
                label = "Value",
                selected = rule.value,
                options = choices.keys.toList(),
                display = { choices[it] ?: it },
                onSelect = update,
                isError = rule.value !in choices
            )
            else -> OutlinedTextField(
                value = rule.value,
                onValueChange = update,
                label = { Text(rule.field.valueLabel()) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                isError = !rule.isValid()
            )
        }
    }
    HorizontalDivider(thickness = 0.5.dp)
}

// ── Shared parts ──────────────────────────────────────────────────────────────

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.primary
    )
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun AddButton(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Default.Add, contentDescription = null)
        Spacer(Modifier.width(4.dp))
        Text(text)
    }
    Spacer(Modifier.height(16.dp))
}

/** Shows [title], or [content] when that is null, with a delete button. */
@Composable
private fun RowHeader(
    title: String?,
    deleteLabel: String,
    onDelete: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {}
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (title != null) Text(title, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f)) else content()
        IconButton(onClick = onDelete) {
            Icon(
                Icons.Default.Delete,
                contentDescription = deleteLabel,
                tint = MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
            )
        }
    }
}

/** Picks a feed or category by name. [names] maps the IDs that exist to their names. */
@Composable
private fun SourcePicker(label: String, selectedId: Long?, names: Map<Long, String>, onSelect: (Long) -> Unit) {
    val what = label.lowercase()
    Dropdown(
        label = label,
        selected = selectedId,
        options = names.keys.toList(),
        display = { id ->
            names[id] ?: when {
                id != null      -> "This $what no longer exists"
                names.isEmpty() -> "There is no $what yet"
                else            -> "Choose a $what"
            }
        },
        onSelect = { if (it != null) onSelect(it) },
        isError = selectedId !in names
    )
    Spacer(Modifier.height(4.dp))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Dropdown(
    label: String,
    selected: T,
    options: List<T>,
    display: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    isError: Boolean = false
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = modifier.fillMaxWidth()
    ) {
        OutlinedTextField(
            value = display(selected),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            isError = isError,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth()
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(display(option)) },
                    onClick = { onSelect(option); expanded = false }
                )
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, subtitle: String?, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

// ── Names ─────────────────────────────────────────────────────────────────────

private fun BlockSource.toDisplay() = when (this) {
    BlockSource.ALL_FEEDS -> "All feeds"
    BlockSource.FEED -> "Feed"
    BlockSource.CATEGORY -> "Category"
}

private fun BlockEpisodeOrder.toDisplay() = when (this) {
    BlockEpisodeOrder.NEWEST -> "Newest first"
    BlockEpisodeOrder.OLDEST -> "Oldest first"
    BlockEpisodeOrder.RANDOM -> "Random"
}

private fun RuleField.toDisplay() = when (this) {
    RuleField.PLAY_STATE -> "Play state"
    RuleField.IS_STARRED -> "Starred"
    RuleField.IS_DOWNLOADED -> "Downloaded"
    RuleField.IS_PROTECTED -> "Protected"
    RuleField.FEED_ID -> "Feed"
    RuleField.CATEGORY_ID -> "Category"
    RuleField.PUB_DATE -> "Publish date"
    RuleField.DURATION -> "Duration"
    RuleField.IS_IN_MY_EPISODES -> "In My Episodes"
    RuleField.TITLE_CONTAINS -> "Title"
    RuleField.FILE_TYPE -> "File type"
    RuleField.PLAYED_FRACTION -> "Played fraction"
    RuleField.LAST_PLAYED -> "Last finished on"
    RuleField.PLAY_COUNT -> "Times played"
}

/** The values to choose from, with their names, or null for a field that takes text. */
private fun RuleField.valueChoices(): Map<String, String>? = when (this) {
    // SKIPPED is left out: nothing in the app marks an episode as skipped
    RuleField.PLAY_STATE -> mapOf(
        PlayState.NEW.name to "New", PlayState.IN_PROGRESS.name to "In progress", PlayState.PLAYED.name to "Played"
    )
    RuleField.IS_STARRED, RuleField.IS_DOWNLOADED, RuleField.IS_PROTECTED, RuleField.IS_IN_MY_EPISODES ->
        mapOf("true" to "Yes", "false" to "No")
    RuleField.FILE_TYPE -> mapOf("audio" to "Audio", "video" to "Video")
    else -> null
}

private fun RuleField.defaultValue(): String = valueChoices()?.keys?.first().orEmpty()

private fun RuleField.valueLabel() = when (this) {
    RuleField.PUB_DATE, RuleField.LAST_PLAYED -> "Date (YYYY-MM-DD)"
    RuleField.PLAY_COUNT -> "Number"
    RuleField.DURATION -> "Seconds"
    RuleField.PLAYED_FRACTION -> "Fraction (0.0 to 1.0)"
    else -> "Text"
}

private fun RuleOperator.toDisplay() = when (this) {
    RuleOperator.IS -> "is"
    RuleOperator.IS_NOT -> "is not"
    RuleOperator.IS_BEFORE -> "is before"
    RuleOperator.IS_AFTER -> "is after"
    RuleOperator.CONTAINS -> "contains"
    RuleOperator.DOES_NOT_CONTAIN -> "does not contain"
    RuleOperator.GREATER_THAN -> "greater than"
    RuleOperator.LESS_THAN -> "less than"
}

private fun EpisodeSortOrder.toDisplay() = when (this) {
    EpisodeSortOrder.PUB_DATE_DESC, EpisodeSortOrder.MANUAL -> "Newest first"
    EpisodeSortOrder.PUB_DATE_ASC -> "Oldest first"
    EpisodeSortOrder.DURATION_DESC -> "Longest first"
    EpisodeSortOrder.DURATION_ASC -> "Shortest first"
    EpisodeSortOrder.FEED_TITLE_ASC -> "Feed A–Z"
    EpisodeSortOrder.FEED_TITLE_DESC -> "Feed Z–A"
    EpisodeSortOrder.TITLE_ASC -> "Title A–Z"
    EpisodeSortOrder.TITLE_DESC -> "Title Z–A"
    EpisodeSortOrder.DOWNLOAD_DATE_DESC -> "Last downloaded first"
    EpisodeSortOrder.PLAYED_PORTION_ASC -> "Closest to finished first"
    EpisodeSortOrder.FILE_NAME_ASC -> "File name"
    EpisodeSortOrder.LAST_PLAYED_DESC -> "Last finished first"
    EpisodeSortOrder.PLAY_COUNT_DESC -> "Most played first"
}
