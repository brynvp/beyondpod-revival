package com.wittrplayer.app.ui.screens.feeddetail

import com.wittrplayer.app.ui.components.EpisodeSelectionBar
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.VolunteerActivism
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.semantics.onClick
import com.wittrplayer.app.data.local.entity.EpisodeFilter
import com.wittrplayer.app.ui.components.TextBesideButton
import com.wittrplayer.app.ui.components.linkIntent
import com.wittrplayer.app.ui.frame.episodes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.wittrplayer.app.ui.components.CARD_GAP
import com.wittrplayer.app.ui.components.MiddleText

import com.wittrplayer.app.ui.navigation.navigateOnce
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import com.wittrplayer.app.ui.components.SectionCard
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import com.wittrplayer.app.ui.frame.AppBar
import com.wittrplayer.app.ui.frame.MoreMenu
import com.wittrplayer.app.data.parser.HtmlText
import com.wittrplayer.app.data.repository.FeedPlayOrder
import com.wittrplayer.app.data.repository.FeedSort
import com.wittrplayer.app.data.repository.FolderFeeds
import com.wittrplayer.app.data.repository.FolderRow
import com.wittrplayer.app.ui.components.FeedCover
import com.wittrplayer.app.ui.components.FeedMenu
import com.wittrplayer.app.ui.components.folderRows
import com.wittrplayer.app.ui.components.rememberFeedMenu
import com.wittrplayer.app.service.NewQueue
import com.wittrplayer.app.service.PlaybackService
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.wittrplayer.app.data.local.entity.NextEpisode
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.settings.SharedSetting
import com.wittrplayer.app.ui.components.OptionPickerDialog
import com.wittrplayer.app.ui.components.EpisodeActions
import com.wittrplayer.app.ui.components.EpisodeListItem
import com.wittrplayer.app.ui.components.pagedEpisodes
import com.wittrplayer.app.ui.components.rememberEpisodeActions
import com.wittrplayer.app.data.network.FeedUrl
import com.wittrplayer.app.data.repository.FeedHealth
import com.wittrplayer.app.ui.components.FeedFixButtons
import com.wittrplayer.app.ui.components.FeedFixDialogs
import com.wittrplayer.app.ui.components.FeedSelection
import com.wittrplayer.app.ui.components.SelectionBar
import com.wittrplayer.app.ui.components.rememberFolderSelection
import com.wittrplayer.app.ui.components.FeedFixViewModel
import com.wittrplayer.app.ui.components.UpdatesStoppedCard
import com.wittrplayer.app.ui.components.TextWithLinks
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.frame.clearOfPlayer

/**
 * Feed detail screen — episode list (tab 0) + feed settings (tab 1).
 *
 * Tab 0 (Episodes):
 *   - Feed header with artwork, author, description, last-updated. The title is in the bar
 *   - LazyColumn of episodes reusing [EpisodeListItem]
 *
 * Tab 1 (Settings):
 *   - Key feed properties from §7.1 FeedPropertiesView (General + Advanced tabs)
 *
 * Menu: Play All, Sort by, Mark All Played, Rescan folder (folder feeds), Assign Category, Unsubscribe (with confirmation dialog)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedDetailScreen(
    navController: NavController,
    startAtSettings: Boolean = false,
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
    val actions = rememberEpisodeActions(navController, canSelect = true)
    // Whether the older episodes that the list folds away are shown. "Select all" takes what is shown
    var showsOlder by rememberSaveable { mutableStateOf(false) }
    val context      = LocalContext.current
    var selectedTab by rememberSaveable { mutableIntStateOf(if (startAtSettings) 1 else 0) }
    // Kept when the screen turns, with what was typed
    var showSort by rememberSaveable { mutableStateOf(false) }
    var showCategoryDialog by rememberSaveable { mutableStateOf(false) }
    var newCategoryName by rememberSaveable { mutableStateOf("") }

    val leave = rememberLeave(navController)
    val fix: FeedFixViewModel = hiltViewModel()
    val menu = rememberFeedMenu({ navController.navigate(it) }, fix)
    // "Select" in a folder, to remove several books at once
    val selecting = rememberFolderSelection((uiState as? FeedDetailUiState.Success)?.level?.rows.orEmpty().mapNotNull { it.book }, menu, fix::askToRemove)
    FeedFixDialogs(
        fix,
        onRemoved = selecting.selection.stop,
        onMerged = { feedId ->
            leave()
            navController.navigate(Screen.FeedEpisodes.createRoute(feedId))
        }
    )

    // Removed here, or from the left panel over this screen
    var wasShown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(uiState) {
        when (uiState) {
            is FeedDetailUiState.Success -> wasShown = true
            is FeedDetailUiState.Error   -> if (wasShown) leave()
            else                         -> Unit
        }
    }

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
        val queue = if (state.feed.isVirtualFeed) FeedPlayOrder.playFolder(state.episodes.shown(isExpanded = true))
        else FeedPlayOrder.playAll(
            state.episodes.shown(isExpanded = false), state.settings.nextEpisode,
            isSerial = state.settings.downloadStrategy == DownloadStrategy.DOWNLOAD_IN_ORDER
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
            val shown = uiState as? FeedDetailUiState.Success
            if (selecting.isSelecting) SelectionBar(selecting.books, selecting.selection)
            else if (actions.selection.isSelecting) EpisodeSelectionBar(actions) { shown?.episodes?.shown(showsOlder).orEmpty().map { it.id } }
            else AppBar(
                shown?.feed?.title ?: "Podcast", onBack = { navController.popBackStack() },
                menuButton = {
                    MoreMenu { close ->
                        val hasSubfolders = shown?.level?.rows?.isNotEmpty() == true
                        val hasFiles = shown == null || !shown.feed.isVirtualFeed || shown.episodes.size > 0
                        if (hasSubfolders && shown.feed.isBookFolder) DropdownMenuItem(text = { Text("Play") }, onClick = { close(); menu.play(shown.feed) })
                        else shown?.takeIf { it.episodes.size > 0 }?.let { state ->
                            DropdownMenuItem(text = { Text("Play All") }, onClick = { close(); playAll(state) })
                        }
                        shown?.takeIf { hasFiles }?.let {
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text("Sort by")
                                        Text(
                                            FeedSort.label(FeedSort.of(it.feed)),
                                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                },
                                onClick = { close(); showSort = true }
                            )
                        }
                        // What the list shows, with a tick at the choice of this podcast
                        shown?.takeIf { hasFiles && it.total > 0 }?.let { state ->
                            for (filter in listOf(null) + EpisodeFilter.entries) DropdownMenuItem(
                                text = { Text(EpisodeFilter.title(filter)) },
                                trailingIcon = {
                                    if (state.feed.episodeFilter == filter) Icon(Icons.Default.Check, contentDescription = "Chosen")
                                },
                                onClick = { close(); viewModel.filterBy(filter) }
                            )
                        }
                        if (hasFiles) DropdownMenuItem(text = { Text("Mark All Played") }, onClick = { close(); viewModel.markAllPlayed() })
                        if (shown?.feed?.isVirtualFeed == true) {
                            DropdownMenuItem(text = { Text("Rescan folder") }, onClick = { close(); viewModel.rescanFolder() })
                        }
                        // A book in a folder is in no list, so a category would do nothing
                        if (shown?.feed?.inFolder == null) DropdownMenuItem(text = { Text("Assign Category") }, onClick = { close(); showCategoryDialog = true })
                        DropdownMenuItem(text = { Text(if (shown?.feed?.isVirtualFeed == true) "Remove" else "Unsubscribe") }, onClick = { close(); shown?.feed?.let(fix::askToRemove) })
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
                                text = { Text(if (state.level?.rows.isNullOrEmpty()) "Episodes (${state.total})" else "Folder") }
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
                                    fix = fix,
                                    menu = selecting.menu,
                                    selection = selecting.selection,
                                    onOpenFolder = { row -> state.level?.let { navController.open(it, row) } },
                                    onSort = { showSort = true },
                                    isExpanded = showsOlder, onExpand = { showsOlder = it },
                                    onEpisodeClick = { shown, episodeId ->
                                        val queue = NewQueue(
                                            if (state.feed.isVirtualFeed) FeedPlayOrder.folderFrom(episodeId, shown)
                                            else FeedPlayOrder.queueFrom(episodeId, shown, state.settings.nextEpisode)
                                        )
                                        context.startService(
                                            PlaybackService.playListIntent(context, queue, episodeId)
                                        )
                                    },
                                    actions = actions
                                )
                            }
                            1 -> SettingsTab(
                                state = state,
                                viewModel = viewModel
                            )
                        }
                    }
                }
            }
        }
    }

    (uiState as? FeedDetailUiState.Success)?.takeIf { showSort }?.let { state ->
        val feed = state.feed
        OptionPickerDialog(
            title     = "Sort by",
            options   = FeedSort.options(feed.isVirtualFeed),
            current   = FeedSort.of(feed),
            label     = FeedSort::label,
            onSelect  = viewModel::sortBy,
            onDismiss = { showSort = false },
            note      = when {
                feed.isVirtualFeed                                 -> "The parts also play in this order."
                state.settings.nextEpisode == NextEpisode.AS_SHOWN -> "The episodes also play in this order. Up next stays as it is now."
                else                                               -> null
            }
        )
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
}

@Composable
private fun EpisodesTab(
    state: FeedDetailUiState.Success,
    viewModel: FeedDetailViewModel,
    fix: FeedFixViewModel,
    menu: FeedMenu,
    selection: FeedSelection,
    onOpenFolder: (FolderRow) -> Unit,
    onSort: () -> Unit,
    isExpanded: Boolean,
    onExpand: (Boolean) -> Unit,
    onEpisodeClick: (shown: List<EpisodeSummary>, episodeId: Long) -> Unit,
    actions: EpisodeActions
) {
    val list = state.episodes
    val current = viewModel.currentRows.collectAsLazyPagingItems()
    val older = viewModel.olderRows.collectAsLazyPagingItems()
    val collapsed = viewModel.collapsedRows.collectAsLazyPagingItems()
    val isRefreshing by viewModel.isRefreshing.collectAsState()

    fun LazyListScope.rows(episodes: LazyPagingItems<EpisodeEntity>, section: String) = pagedEpisodes(episodes, section) { episode ->
        EpisodeListItem(
            episode        = episode,
            onClick        = { onEpisodeClick(list.shown(isExpanded), episode.id) },
            actions        = actions,
            feedImageUrl   = state.feed.imageUrl,
            feedTitle      = state.feed.title
        )
    }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = CARD_GAP / 2).clearOfPlayer()) {
        // Feed header
        item {
            FeedHeader(
                state.feed, newestEpisode = remember(list) { list.shown(isExpanded = true).maxOfOrNull { it.pubDate } },
                onSort = onSort.takeIf { !state.feed.isVirtualFeed || list.size > 0 }
            )
        }

        if (state.feed.isUpdateStopped) item(key = "stopped") { UpdatesStoppedCard { fix.turnOnUpdates(state.feed) } }
        item(key = "status") {
            FeedStatusMessage(FeedStatus.of(state.feed, hasEpisodes = list.size > 0 || !state.level?.rows.isNullOrEmpty())) {
                val retrying by fix.retrying.collectAsState()
                FeedFixButtons(state.feed, isRefreshing || state.feed.id in retrying, onRetry = viewModel::refresh, fix)
            }
        }
        state.level?.let { folderRows(it, menu, onContinue = menu.play, selection = selection, onOpen = onOpenFolder) }
        // A filter is never on without the screen saying so, and never leaves the user with an empty list and no way out
        state.feed.episodeFilter?.takeIf { state.total > 0 }?.let { filter ->
            item(key = "filter") { FilterNotice(filter, shown = list.size, total = state.total) { viewModel.filterBy(null) } }
        }
        if (list.size > 0) {
            rows(current, "current-")
            if (list.older.isNotEmpty() || list.collapsed.isNotEmpty()) {
                item(key = "older") {
                    Text(
                        "Older episodes, no longer listed by the podcast",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp)
                    )
                }
            }
            rows(older, "older-")
            if (list.collapsed.isNotEmpty()) {
                item(key = "toggle") {
                    TextButton(onClick = { onExpand(!isExpanded) }, modifier = Modifier.padding(horizontal = 4.dp)) {
                        Text(if (isExpanded) "Hide older episodes" else "Show older episodes (${list.collapsed.size})")
                    }
                }
                if (isExpanded) rows(collapsed, "hidden-")
            }
        }
    }
}

/** Says that the list is filtered, how much of it is left, and shows everything again. */
@Composable
private fun FilterNotice(filter: EpisodeFilter, shown: Int, total: Int, onShowAll: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = CARD_GAP, vertical = CARD_GAP / 2)
    ) {
        TextBesideButton(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            button = { TextButton(onClick = onShowAll) { Text(EpisodeFilter.SHOW_ALL, softWrap = false) } }
        ) {
            Text(
                if (shown == 0) "${filter.nothingText} The podcast has ${episodes(total)}." else "${filter.title}: $shown of $total",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
    }
}

/** The card at the top: the picture, the whole name, what is wrong or "Updates stopped", and the order of the list. */
@Composable
private fun FeedHeader(feed: FeedEntity, newestEpisode: Long?, onSort: (() -> Unit)?) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = CARD_GAP, vertical = CARD_GAP / 2)
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                FeedCover(feed, 80.dp, shape = RoundedCornerShape(8.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    // The whole name, because the title bar has room for a part of it
                    MiddleText(feed.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, maxLines = 4)
                    if (feed.author.isNotEmpty()) Text(feed.author, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    FeedHealth.label(feed)?.let { label ->
                        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    if (feed.lastUpdated > 0) Text(
                        "${if (feed.isVirtualFeed) "Looked through" else "Updated"} ${formatTimestamp(feed.lastUpdated)}",
                        style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.padding(top = 2.dp)
                    )
                    FeedHealth.lastEpisodeNote(feed, newestEpisode, System.currentTimeMillis())?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
            val description = remember(feed.description) { HtmlText.linked(feed.description) }
            if (description.text.isNotEmpty()) {
                var isExpanded by rememberSaveable { mutableStateOf(false) }
                var isCut by remember { mutableStateOf(false) }
                TextWithLinks(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                    maxLines = if (isExpanded) Int.MAX_VALUE else 4,
                    onTextLayout = { if (!isExpanded) isCut = it.hasVisualOverflow },
                    modifier = Modifier.padding(top = 10.dp)
                )
                if (isCut) TextButton(onClick = { isExpanded = !isExpanded }, contentPadding = PaddingValues(0.dp)) {
                    Text(if (isExpanded) "Show less" else "Read more")
                }
            }
            // Only where the feed carries such a link, in the publisher's own words
            feed.funding?.let { funding ->
                val context = LocalContext.current
                OutlinedButton(
                    onClick = { linkIntent(funding.url)?.let { runCatching { context.startActivity(it) } } },
                    modifier = Modifier.padding(top = 8.dp).heightIn(min = 48.dp).semantics { onClick(label = "Open in the browser", action = null) }
                ) {
                    Icon(Icons.Default.VolunteerActivism, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(funding.label)
                }
            }
            if (onSort != null) TextButton(onClick = onSort, contentPadding = PaddingValues(0.dp), modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Sort by: ${FeedSort.label(FeedSort.of(feed))}")
            }
        }
    }
}

/** The settings of one feed. Each can follow the global one, which its row then shows. */
@Composable
private fun SettingsTab(state: FeedDetailUiState.Success, viewModel: FeedDetailViewModel) {
    val feed = state.feed
    val global = state.global
    var showUrlDialog by remember { mutableStateOf(false) }
    var urlInput      by remember(feed.url) { mutableStateOf(feed.url) }
    fun save(changed: FeedEntity) = viewModel.updateFeedProperties(changed)

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = CARD_GAP / 2).clearOfPlayer()) {
        item {
            SectionCard(title = "General") {
                if (feed.isVirtualFeed) SettingsRow("Folder", feed.virtualFeedFolderPath?.let(FolderFeeds::folderPath).orEmpty())
                else ClickableSettingsRow(
                    label   = "Podcast address",
                    // Only the server: the rest can hold a private key. The dialog has all of it, to change it.
                    value   = FeedUrl.host(feed.url),
                    onClick = { urlInput = feed.url; showUrlDialog = true }
                )
            }
        }

        // The app neither downloads nor deletes the files of a folder feed
        if (!feed.isVirtualFeed) item {
            SectionCard(title = "Downloads") {
                FeedSettingRow(SharedSetting.DOWNLOAD_STRATEGY, feed.downloadStrategy.takeIf { it != DownloadStrategy.GLOBAL }, global.downloadStrategy) {
                    save(feed.copy(downloadStrategy = it ?: DownloadStrategy.GLOBAL))
                }
                FeedSettingRow(SharedSetting.DOWNLOAD_COUNT, feed.downloadCount, global.downloadCount) { save(feed.copy(downloadCount = it)) }
                FeedSettingRow(SharedSetting.KEEP_AT_MOST, feed.maxEpisodesToKeep, global.maxEpisodesToKeep) { save(feed.copy(maxEpisodesToKeep = it)) }
                FeedSettingRow(SharedSetting.DELETE_OLDER_THAN, feed.maxTrackAgeDays, global.deleteOlderThanDays) { save(feed.copy(maxTrackAgeDays = it)) }
                FeedSettingRow(SharedSetting.AUTO_DELETE_PLAYED, feed.autoDeletePlayed, global.autoDeletePlayed) { save(feed.copy(autoDeletePlayed = it)) }
                FeedSettingRow(SharedSetting.DOWNLOAD_ON_WIFI_ONLY, feed.downloadOnlyOnWifi, global.downloadOnWifiOnly) { save(feed.copy(downloadOnlyOnWifi = it)) }
            }
        }
        // Only this strategy adds downloads to My Episodes (§7.5)
        if (!feed.isVirtualFeed && state.settings.downloadStrategy == DownloadStrategy.DOWNLOAD_NEWEST) item {
            SectionCard(title = SharedSetting.MY_EPISODES_HEADING) {
                FeedSettingRow(SharedSetting.ADD_AUTO_DOWNLOADS, feed.autoAddToMyEpisodes, global.addAutoDownloads) { save(feed.copy(autoAddToMyEpisodes = it)) }
            }
        }

        item {
            SectionCard(title = "Playback") {
                FeedSettingRow(SharedSetting.PLAYBACK_SPEED, feed.playbackSpeed, global.playbackSpeed) { save(feed.copy(playbackSpeed = it)) }
                FeedSettingRow(SharedSetting.VOLUME_BOOST, feed.playbackVolumeBoost.takeIf { it > 0 }, global.volumeBoost) { save(feed.copy(playbackVolumeBoost = it ?: 0)) }
                FeedSettingRow(SharedSetting.SKIP_INTRO, feed.skipIntroSeconds, global.skipIntroSeconds) { save(feed.copy(skipIntroSeconds = it)) }
                FeedSettingRow(SharedSetting.SKIP_OUTRO, feed.skipOutroSeconds, global.skipOutroSeconds) { save(feed.copy(skipOutroSeconds = it)) }
                if (feed.isVirtualFeed) {
                    SettingsRow(label = SharedSetting.NEXT_EPISODE.title, value = SharedSetting.NEXT_EPISODE.label(NextEpisode.AS_SHOWN))
                } else if (state.settings.downloadStrategy == DownloadStrategy.DOWNLOAD_IN_ORDER) {
                    SettingsRow(label = SharedSetting.NEXT_EPISODE.title, value = "The next newer one, always")
                } else {
                    FeedSettingRow(SharedSetting.NEXT_EPISODE, feed.nextEpisode, global.nextEpisodeSetting) { save(feed.copy(nextEpisode = it)) }
                }
            }
        }
    }

    // Feed URL edit dialog
    if (showUrlDialog) {
        AlertDialog(
            onDismissRequest = { showUrlDialog = false },
            title = { Text("Change podcast address") },
            text = {
                OutlinedTextField(
                    value         = urlInput,
                    onValueChange = { urlInput = it },
                    label         = { Text("Podcast address") },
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
}

/** @param own null when the feed follows the [global] value. [onSelect] gets null to follow it again. */
@Composable
private fun <T : Any> FeedSettingRow(setting: SharedSetting<T>, own: T?, global: T, onSelect: (T?) -> Unit) {
    var isPicking by remember { mutableStateOf(false) }
    ClickableSettingsRow(setting.title, setting.feedLabel(own, global)) { isPicking = true }
    if (isPicking) {
        OptionPickerDialog(
            title     = setting.title,
            options   = listOf(null) + setting.options,
            current   = own,
            label     = { setting.feedLabel(it, global) },
            onSelect  = onSelect,
            onDismiss = { isPicking = false },
            note      = setting.note
        )
    }
}

/** A setting on a card, with its value below its name: side by side they left each other too little room with large text. */
@Composable
private fun SettingsRow(label: String, value: String, onClick: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(
            value, style = MaterialTheme.typography.bodySmall,
            color = if (onClick != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Like [SettingsRow] but the whole row is tappable. Used for editable per-feed settings. */
@Composable
private fun ClickableSettingsRow(label: String, value: String, onClick: () -> Unit) = SettingsRow(label, value, onClick)

private fun formatTimestamp(epochMs: Long): String {
    val sdf = java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.getDefault())
    return sdf.format(java.util.Date(epochMs))
}
