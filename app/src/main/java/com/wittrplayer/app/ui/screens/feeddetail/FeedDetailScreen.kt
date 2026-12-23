package com.wittrplayer.app.ui.screens.feeddetail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import com.wittrplayer.app.data.repository.FeedPlayOrder
import com.wittrplayer.app.service.IntroOutroPolicy
import com.wittrplayer.app.service.NewQueue
import com.wittrplayer.app.service.PlaybackService
import com.wittrplayer.app.service.PlaybackSpeedPolicy
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.wittrplayer.app.ui.components.ALL_FINISHED_MESSAGE
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import coil3.compose.AsyncImage
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.settings.MyEpisodesPlace
import com.wittrplayer.app.ui.components.CLEANUP_DEFERRED_NOTE
import com.wittrplayer.app.ui.components.OptionPickerDialog
import com.wittrplayer.app.ui.components.EpisodeActions
import com.wittrplayer.app.ui.components.EpisodeListItem
import com.wittrplayer.app.ui.components.pagedEpisodes
import com.wittrplayer.app.ui.components.rememberEpisodeActions
import com.wittrplayer.app.ui.navigation.Screen

/**
 * Feed detail screen — episode list (tab 0) + feed settings (tab 1).
 *
 * Tab 0 (Episodes):
 *   - Feed header with artwork, title, description, last-updated
 *   - LazyColumn of episodes reusing [EpisodeListItem]
 *
 * Tab 1 (Settings):
 *   - Key feed properties from §7.1 FeedPropertiesView (General + Advanced tabs)
 *
 * Overflow menu: Mark All Played, Rescan folder (folder feeds), Assign Category, Unsubscribe (with confirmation dialog)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedDetailScreen(
    navController: NavController,
    viewModel: FeedDetailViewModel = hiltViewModel()
) {
    val uiState           by viewModel.uiState.collectAsState()
    val isRefreshing      by viewModel.isRefreshing.collectAsState()
    val categories        by viewModel.categories.collectAsState()
    val problem           by viewModel.problem.collectAsState()
    val message           by viewModel.message.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            viewModel.messageShown()
        }
    }
    val actions = rememberEpisodeActions(navController)
    val context      = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }
    var showMenu by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showCategoryDialog by remember { mutableStateOf(false) }
    var newCategoryName by remember { mutableStateOf("") }

    problem?.let { text ->
        AlertDialog(
            onDismissRequest = viewModel::dismissProblem,
            title = { Text("Not saved") },
            text = { Text(text) },
            confirmButton = { TextButton(onClick = viewModel::dismissProblem) { Text("OK") } }
        )
    }

    val scope = rememberCoroutineScope()
    fun playAll(state: FeedDetailUiState.Success) {
        val queue = FeedPlayOrder.playAll(
            state.episodes.shown(isExpanded = false), state.isNewerNext,
            isSerial = state.feed.downloadStrategy == DownloadStrategy.DOWNLOAD_IN_ORDER
        )
        if (queue.isEmpty()) scope.launch { snackbar.showSnackbar(ALL_FINISHED_MESSAGE) }
        else context.startService(PlaybackService.playListIntent(context, NewQueue(queue)))
    }

    val predefinedCategories = listOf(
        "Science", "History", "Comedy", "Crime", "True Crime",
        "Technology", "Business", "News", "Sports", "Entertainment",
        "Society & Culture", "Health", "Education", "Politics",
        "Arts", "Music", "Kids & Family", "Fiction", "Self-Improvement"
    )

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    val title = (uiState as? FeedDetailUiState.Success)?.feed?.title ?: "Feed"
                    Text(title, fontWeight = FontWeight.SemiBold, maxLines = 1)
                },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    (uiState as? FeedDetailUiState.Success)?.takeIf { it.episodes.size > 0 }?.let { state ->
                        FilledTonalIconButton(onClick = { playAll(state) }) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Play All")
                        }
                    }
                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "More")
                    }
                    DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Mark All Played") },
                            onClick = {
                                viewModel.markAllPlayed()
                                showMenu = false
                            }
                        )
                        if ((uiState as? FeedDetailUiState.Success)?.feed?.isVirtualFeed == true) {
                            DropdownMenuItem(
                                text = { Text("Rescan folder") },
                                onClick = {
                                    viewModel.rescanFolder()
                                    showMenu = false
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Assign Category") },
                            onClick = {
                                showCategoryDialog = true
                                showMenu = false
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Unsubscribe") },
                            onClick = {
                                showDeleteDialog = true
                                showMenu = false
                            }
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (val state = uiState) {
                is FeedDetailUiState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }

                is FeedDetailUiState.Error -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(state.message)
                    }
                }

                is FeedDetailUiState.Success -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        TabRow(selectedTabIndex = selectedTab) {
                            Tab(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                text = { Text("Episodes (${state.episodes.size})") }
                            )
                            Tab(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                text = { Text("Settings") }
                            )
                        }

                        when (selectedTab) {
                            0 -> PullToRefreshBox(
                                isRefreshing = isRefreshing,
                                onRefresh    = viewModel::refresh,
                                modifier     = Modifier.weight(1f)
                            ) {
                                EpisodesTab(
                                    state = state,
                                    viewModel = viewModel,
                                    onEpisodeClick = { shown, episodeId ->
                                        val queue = NewQueue(FeedPlayOrder.queueFrom(episodeId, shown, state.isNewerNext))
                                        context.startService(
                                            PlaybackService.playListIntent(context, queue, episodeId)
                                        )
                                        navController.navigate(Screen.FullPlayer.route)
                                    },
                                    actions = actions
                                )
                            }
                            1 -> SettingsTab(
                                feed = state.feed,
                                viewModel = viewModel,
                                onOpenSettings = { navController.navigate(Screen.Settings.route) }
                            )
                        }
                    }
                }
            }
        }
    }

    // Assign Category dialog
    if (showCategoryDialog) {
        val currentCategoryId = (uiState as? FeedDetailUiState.Success)?.feed?.primaryCategoryId
        // Suggestions: predefined names not yet created by the user
        val unusedSuggestions = predefinedCategories.filter { suggestion ->
            categories.none { it.name.equals(suggestion, ignoreCase = true) }
        }
        AlertDialog(
            onDismissRequest = {
                showCategoryDialog = false
                newCategoryName = ""
            },
            title = { Text("Assign Category") },
            text = {
                Column {
                    // ── Existing categories ──────────────────────────────────
                    LazyColumn(modifier = Modifier.heightIn(max = 200.dp)) {
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = currentCategoryId == null,
                                    onClick = {
                                        viewModel.assignCategory(null)
                                        showCategoryDialog = false
                                        newCategoryName = ""
                                    }
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Uncategorized")
                            }
                        }
                        items(items = categories, key = { it.id }) { category ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = currentCategoryId == category.id,
                                    onClick = {
                                        viewModel.assignCategory(category.id)
                                        showCategoryDialog = false
                                        newCategoryName = ""
                                    }
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(category.name)
                            }
                        }
                    }

                    // ── Create new category ──────────────────────────────────
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    Text(
                        text = "Create new",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )

                    // Predefined suggestions (chips) — only names not yet created
                    if (unusedSuggestions.isNotEmpty()) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(bottom = 8.dp)
                        ) {
                            items(unusedSuggestions.size) { index ->
                                SuggestionChip(
                                    onClick = {
                                        viewModel.createAndAssignCategory(unusedSuggestions[index])
                                        showCategoryDialog = false
                                        newCategoryName = ""
                                    },
                                    label = { Text(unusedSuggestions[index]) }
                                )
                            }
                        }
                    }

                    // Custom name text field + Add button
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = newCategoryName,
                            onValueChange = { newCategoryName = it },
                            label = { Text("Custom name") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        TextButton(
                            onClick = {
                                viewModel.createAndAssignCategory(newCategoryName)
                                showCategoryDialog = false
                                newCategoryName = ""
                            },
                            enabled = newCategoryName.isNotBlank()
                        ) {
                            Text("Add")
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = {
                    showCategoryDialog = false
                    newCategoryName = ""
                }) { Text("Cancel") }
            }
        )
    }

    // Unsubscribe confirmation dialog
    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Unsubscribe") },
            text = {
                val feedTitle = (uiState as? FeedDetailUiState.Success)?.feed?.title ?: "this feed"
                Text("Remove $feedTitle from your subscriptions? Downloaded episodes will also be deleted.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteFeed { navController.popBackStack() }
                        showDeleteDialog = false
                    }
                ) {
                    Text("Unsubscribe", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun EpisodesTab(
    state: FeedDetailUiState.Success,
    viewModel: FeedDetailViewModel,
    onEpisodeClick: (shown: List<EpisodeSummary>, episodeId: Long) -> Unit,
    actions: EpisodeActions
) {
    val list = state.episodes
    val current = viewModel.currentRows.collectAsLazyPagingItems()
    val older = viewModel.olderRows.collectAsLazyPagingItems()
    val collapsed = viewModel.collapsedRows.collectAsLazyPagingItems()
    var isExpanded by rememberSaveable { mutableStateOf(false) }

    fun LazyListScope.rows(episodes: LazyPagingItems<EpisodeEntity>) = pagedEpisodes(episodes) { episode ->
        EpisodeListItem(
            episode        = episode,
            onClick        = { onEpisodeClick(list.shown(isExpanded), episode.id) },
            actions        = actions,
            feedImageUrl   = state.feed.imageUrl,
            feedTitle      = state.feed.title,
            modifier       = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
        )
        HorizontalDivider(
            modifier = Modifier.padding(start = 76.dp),
            thickness = 0.5.dp
        )
    }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        // Feed header
        item {
            FeedHeader(feed = state.feed)
            HorizontalDivider()
        }

        if (list.size == 0) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("No episodes yet", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f))
                }
            }
        } else {
            rows(current)
            if (list.older.isNotEmpty() || list.collapsed.isNotEmpty()) {
                item(key = "older") {
                    Text(
                        "Older episodes, no longer in the feed",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp)
                    )
                }
            }
            rows(older)
            if (list.collapsed.isNotEmpty()) {
                item(key = "toggle") {
                    TextButton(onClick = { isExpanded = !isExpanded }, modifier = Modifier.padding(horizontal = 4.dp)) {
                        Text(if (isExpanded) "Hide older episodes" else "Show older episodes (${list.collapsed.size})")
                    }
                }
                if (isExpanded) rows(collapsed)
            }
        }
    }
}

@Composable
private fun FeedHeader(feed: FeedEntity) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(80.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            if (feed.imageUrl != null) {
                AsyncImage(
                    model = feed.imageUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = feed.title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
            )
            if (feed.author.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = feed.author,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
            }
            if (feed.lastUpdated > 0) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Updated ${formatTimestamp(feed.lastUpdated)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                )
            }
        }
    }

    if (feed.description.isNotEmpty()) {
        Text(
            text = feed.description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
            modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp),
            maxLines = 4
        )
    }
}

@Composable
private fun SettingsTab(feed: FeedEntity, viewModel: FeedDetailViewModel, onOpenSettings: () -> Unit) {
    val manualDownloadPlace by viewModel.manualDownloadPlace.collectAsState()
    var showStrategyDialog by remember { mutableStateOf(false) }
    var showKeepDialog     by remember { mutableStateOf(false) }
    var showSpeedDialog    by remember { mutableStateOf(false) }
    var showIntroDialog    by remember { mutableStateOf(false) }
    var showOutroDialog    by remember { mutableStateOf(false) }
    var showUrlDialog      by remember { mutableStateOf(false) }
    var urlInput           by remember(feed.url) { mutableStateOf(feed.url) }

    // Cycle-through option lists — null = "Global default"
    val downloadCountOptions = listOf(null, 1, 3, 5, 10, 20)
    val keepCountOptions     = listOf(null, 1, 3, 5, 10, 20, 50, 0)
    val wifiOptions: List<Boolean?> = listOf(null, true, false)

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SettingsSectionHeader("General")
            ClickableSettingsRow(
                label   = "Feed URL",
                value   = feed.url,
                onClick = { urlInput = feed.url; showUrlDialog = true }
            )
        }

        item {
            Spacer(Modifier.height(16.dp))
            SettingsSectionHeader("Download")

            // Download strategy — tap to open dialog
            ClickableSettingsRow(
                label = "Download strategy",
                value = feed.downloadStrategy.toDisplayName(),
                onClick = { showStrategyDialog = true }
            )

            // Download latest — tap to cycle
            ClickableSettingsRow(
                label = "Download latest",
                value = when (feed.downloadCount) {
                    null -> "Global default"
                    0    -> "Disabled"
                    1    -> "Always keep 1"
                    else -> "Always keep ${feed.downloadCount}"
                },
                onClick = {
                    val idx = downloadCountOptions.indexOf(feed.downloadCount)
                    val next = downloadCountOptions[(idx + 1) % downloadCountOptions.size]
                    viewModel.updateFeedProperties(feed.copy(downloadCount = next))
                }
            )

            // Keep at most — tap to open dialog
            ClickableSettingsRow(
                label = "Keep at most",
                value = keepCountLabel(feed.maxEpisodesToKeep),
                onClick = { showKeepDialog = true }
            )

            // Download only on WiFi — tap to cycle null/true/false
            ClickableSettingsRow(
                label = "Download only on WiFi",
                value = when (feed.downloadOnlyOnWifi) {
                    true  -> "Yes"
                    false -> "No"
                    null  -> "Global default"
                },
                onClick = {
                    val idx = wifiOptions.indexOf(feed.downloadOnlyOnWifi)
                    val next = wifiOptions[(idx + 1) % wifiOptions.size]
                    viewModel.updateFeedProperties(feed.copy(downloadOnlyOnWifi = next))
                }
            )

            // Only these strategies add downloads to My Episodes (§7.5)
            if (feed.downloadStrategy == DownloadStrategy.GLOBAL || feed.downloadStrategy == DownloadStrategy.DOWNLOAD_NEWEST) {
                ClickableSettingsRow(
                    label = "Add automatic downloads to My Episodes",
                    value = if (feed.autoAddToMyEpisodes) "Yes" else "No",
                    onClick = {
                        viewModel.updateFeedProperties(feed.copy(autoAddToMyEpisodes = !feed.autoAddToMyEpisodes))
                    }
                )
            }
            ClickableSettingsRow(
                label = "Add manual downloads to My Episodes",
                value = when (manualDownloadPlace) {
                    MyEpisodesPlace.TOP    -> "At the top (global setting)"
                    MyEpisodesPlace.BOTTOM -> "At the bottom (global setting)"
                    null                   -> "No (global setting)"
                },
                onClick = onOpenSettings
            )
        }

        item {
            Spacer(Modifier.height(16.dp))
            SettingsSectionHeader("Playback")
            ClickableSettingsRow(
                label = "Playback speed",
                value = speedLabel(feed.playbackSpeed),
                onClick = { showSpeedDialog = true }
            )
            if (feed.downloadStrategy == DownloadStrategy.DOWNLOAD_IN_ORDER) {
                SettingsRow(label = "Next episode", value = "Newer (in order)")
            } else {
                ClickableSettingsRow(
                    label = "Next episode",
                    value = when (feed.newerEpisodeNext) {
                        true  -> "Newer"
                        false -> "Older"
                        null  -> "Global default"
                    },
                    onClick = {
                        val next = when (feed.newerEpisodeNext) {
                            null  -> true
                            true  -> false
                            false -> null
                        }
                        viewModel.updateFeedProperties(feed.copy(newerEpisodeNext = next))
                    }
                )
            }
            ClickableSettingsRow("Skip intro", secondsLabel(feed.skipIntroSeconds)) { showIntroDialog = true }
            ClickableSettingsRow("Skip outro", secondsLabel(feed.skipOutroSeconds)) { showOutroDialog = true }
            ClickableSettingsRow(
                label = "Volume boost",
                value = when (feed.playbackVolumeBoost) {
                    0    -> "Global default"
                    1    -> "Off"
                    else -> "+${feed.playbackVolumeBoost - 1} dB"
                },
                onClick = {
                    // Cycle: 0 (global) → 1 (off) → 2 → 3 → … → 10 → back to 0
                    val next = (feed.playbackVolumeBoost + 1) % 11
                    viewModel.updateFeedProperties(feed.copy(playbackVolumeBoost = next))
                }
            )
        }
    }

    // Feed URL edit dialog
    if (showUrlDialog) {
        AlertDialog(
            onDismissRequest = { showUrlDialog = false },
            title = { Text("Edit Feed URL") },
            text = {
                OutlinedTextField(
                    value         = urlInput,
                    onValueChange = { urlInput = it },
                    label         = { Text("RSS feed URL") },
                    singleLine    = false,
                    minLines      = 2,
                    modifier      = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val trimmed = urlInput.trim()
                        if (trimmed.isNotEmpty()) {
                            viewModel.updateFeedProperties(feed.copy(url = trimmed))
                        }
                        showUrlDialog = false
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showUrlDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showKeepDialog) {
        OptionPickerDialog(
            title     = "Keep at most",
            options   = keepCountOptions,
            current   = feed.maxEpisodesToKeep,
            label     = ::keepCountLabel,
            onSelect  = { viewModel.updateFeedProperties(feed.copy(maxEpisodesToKeep = it)) },
            onDismiss = { showKeepDialog = false },
            note      = CLEANUP_DEFERRED_NOTE
        )
    }

    if (showSpeedDialog) {
        OptionPickerDialog(
            title     = "Playback speed",
            options   = listOf(null) + PlaybackSpeedPolicy.SPEEDS,
            current   = feed.playbackSpeed,
            label     = ::speedLabel,
            onSelect  = { viewModel.updateFeedProperties(feed.copy(playbackSpeed = it)) },
            onDismiss = { showSpeedDialog = false },
            note      = "A playlist with its own speed comes first."
        )
    }
    if (showIntroDialog) {
        OptionPickerDialog(
            title     = "Skip intro",
            options   = IntroOutroPolicy.SECONDS,
            current   = feed.skipIntroSeconds,
            label     = ::secondsLabel,
            onSelect  = { viewModel.updateFeedProperties(feed.copy(skipIntroSeconds = it)) },
            onDismiss = { showIntroDialog = false },
            note      = "Start every episode after this many seconds."
        )
    }
    if (showOutroDialog) {
        OptionPickerDialog(
            title     = "Skip outro",
            options   = IntroOutroPolicy.SECONDS,
            current   = feed.skipOutroSeconds,
            label     = ::secondsLabel,
            onSelect  = { viewModel.updateFeedProperties(feed.copy(skipOutroSeconds = it)) },
            onDismiss = { showOutroDialog = false },
            note      = "Finish every episode this many seconds before its end."
        )
    }

    // Download strategy dialog
    if (showStrategyDialog) {
        val strategies = DownloadStrategy.entries
        AlertDialog(
            onDismissRequest = { showStrategyDialog = false },
            title = { Text("Download Strategy") },
            text = {
                LazyColumn {
                    items(items = strategies, key = { it.name }) { strategy ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.updateFeedProperties(feed.copy(downloadStrategy = strategy))
                                    showStrategyDialog = false
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = feed.downloadStrategy == strategy,
                                onClick  = null  // row click handles selection
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(strategy.toDisplayName())
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showStrategyDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(bottom = 4.dp)
    )
}

@Composable
private fun SettingsRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f)
        )
    }
    HorizontalDivider(thickness = 0.5.dp)
}

/** Like [SettingsRow] but the whole row is tappable. Used for editable per-feed settings. */
@Composable
private fun ClickableSettingsRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f)
        )
    }
    HorizontalDivider(thickness = 0.5.dp)
}

private fun speedLabel(speed: Float?): String = speed?.let(PlaybackSpeedPolicy::label) ?: "Global default"

private fun secondsLabel(seconds: Int): String = if (seconds == 0) "Off" else "$seconds seconds"

private fun keepCountLabel(count: Int?): String = when (count) {
    null -> "Global default"
    0    -> "No limit"
    1    -> "1 auto-download"
    else -> "$count auto-downloads"
}

private fun DownloadStrategy.toDisplayName(): String = when (this) {
    DownloadStrategy.GLOBAL           -> "Global default"
    DownloadStrategy.DOWNLOAD_NEWEST  -> "Download newest"
    DownloadStrategy.DOWNLOAD_IN_ORDER -> "Download in order"
    DownloadStrategy.STREAM_NEWEST    -> "Stream newest"
    DownloadStrategy.MANUAL           -> "Manual"
}

private fun formatTimestamp(epochMs: Long): String {
    val sdf = java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.getDefault())
    return sdf.format(java.util.Date(epochMs))
}
