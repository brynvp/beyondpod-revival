package com.wittrplayer.app.ui.screens.feedlist

import com.wittrplayer.app.ui.frame.MANAGE_PODCASTS
import com.wittrplayer.app.ui.navigation.navigateOnce
import com.wittrplayer.app.ui.frame.AppBar
import com.wittrplayer.app.ui.frame.MoreMenu
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wittrplayer.app.data.repository.FeedHealth
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.ui.components.FeedCover
import com.wittrplayer.app.ui.components.FeedFixDialogs
import com.wittrplayer.app.ui.components.FeedFixViewModel
import com.wittrplayer.app.ui.components.FeedMenu
import com.wittrplayer.app.ui.components.FeedMenuRow
import com.wittrplayer.app.ui.components.FeedSelection
import com.wittrplayer.app.ui.components.ImportSummary
import com.wittrplayer.app.ui.components.RemoveSelectedButton
import com.wittrplayer.app.ui.components.CARD_GAP
import com.wittrplayer.app.ui.components.CARD_SHAPE
import com.wittrplayer.app.ui.components.MiddleText
import androidx.compose.material3.Surface
import com.wittrplayer.app.ui.components.rememberFeedMenu
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.frame.clearOfPlayer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedListScreen(
    navController: NavController,
    viewModel: FeedListViewModel = hiltViewModel()
) {
    val uiState      by viewModel.uiState.collectAsState()
    val isRefreshing by viewModel.isRefreshing.collectAsState()
    var showAddMenu  by remember { mutableStateOf(false) }
    val selected     by viewModel.selected.collectAsState()

    val fix: FeedFixViewModel = hiltViewModel()
    FeedFixDialogs(fix, onRemoved = viewModel::stopSelecting)
    val menu = rememberFeedMenu({ navController.navigate(it) }, fix, select = { viewModel.toggleSelected(it.id) })
    val selection = FeedSelection(selected, viewModel::toggleSelected, viewModel::stopSelecting, fix::askToRemove)
    BackHandler(enabled = selected != null, onBack = viewModel::stopSelecting)

    Scaffold(
        topBar = {
            val ticked = selected
            if (ticked != null) {
                val feeds = (uiState as? FeedListUiState.Success)?.groups.orEmpty().flatMap { it.feeds }.filter { it.id in ticked }
                AppBar("${feeds.size} selected", onBack = viewModel::stopSelecting, actions = { RemoveSelectedButton(feeds.size) { fix.askToRemove(feeds) } })
            } else AppBar(
                MANAGE_PODCASTS, onBack = { navController.popBackStack() },
                menuButton = {
                    MoreMenu { close ->
                        DropdownMenuItem(
                            text = { Text("Search podcasts") }, onClick = { close(); navController.navigate(Screen.PodcastSearch.route) }
                        )
                        DropdownMenuItem(
                            text = { Text("Manage categories") }, onClick = { close(); navController.navigate(Screen.CategoryManagement.route) }
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            Box(Modifier.clearOfPlayer()) {
                FloatingActionButton(
                    onClick = { showAddMenu = true },
                    modifier = Modifier.semantics { contentDescription = "Add" }
                ) {
                    Icon(Icons.Default.Add, contentDescription = null)
                }
                DropdownMenu(
                    expanded = showAddMenu,
                    onDismissRequest = { showAddMenu = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Add Podcast") },
                        leadingIcon = { Icon(Icons.Default.Podcasts, contentDescription = null) },
                        onClick = {
                            showAddMenu = false
                            navController.navigate(Screen.AddFeed.route)
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Add Folder") },
                        leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                        onClick = {
                            showAddMenu = false
                            navController.navigate(Screen.AddFolderFeed.route)
                        }
                    )
                }
            }
        }
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh    = viewModel::refresh,
            modifier     = Modifier.padding(innerPadding)
        ) {
            when (val state = uiState) {
                is FeedListUiState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.semantics {
                            contentDescription = "Loading podcasts"
                        })
                    }
                }

                is FeedListUiState.Error -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(state.message, style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = viewModel::refresh) { Text("Retry") }
                        }
                    }
                }

                is FeedListUiState.Success -> {
                    if (state.groups.isEmpty()) {
                        EmptyFeedList(onAddFeed = { navController.navigate(Screen.AddFeed.route) })
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp).clearOfPlayer()) {   // the menu of the last row stays clear of the button
                            item(key = "import") {
                                // Never without a height: the list would keep its place at the next item, and a summary that
                                // appears a moment later would be out of sight above it
                                Box(Modifier.fillMaxWidth().heightIn(min = 1.dp)) {
                                    ImportSummary(Modifier.padding(horizontal = CARD_GAP, vertical = CARD_GAP / 2), showsDialogs = false, onOpen = { navController.navigate(Screen.FeedEpisodes.createRoute(it)) })
                                }
                            }
                            for (group in state.groups) {
                                item(key = "header_${group.category?.id ?: "uncategorized"}") {
                                    CategoryHeader(
                                        group    = group,
                                        onToggle = { viewModel.toggleCategory(group.category?.id) }
                                    )
                                }

                                if (group.isExpanded) {
                                    items(
                                        items = group.feeds,
                                        key   = { "feed_${it.id}" }
                                    ) { feed ->
                                        FeedRow(
                                            feed    = feed,
                                            menu    = menu,
                                            selection = selection,
                                            onClick = {
                                                navController.navigateOnce(Screen.FeedEpisodes.createRoute(feed.id))
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryHeader(
    group: CategoryWithFeeds,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val category = group.category
    val label = "${category?.name ?: "Uncategorized"}, ${group.feeds.size} podcast${if (group.feeds.size == 1) "" else "s"}, ${if (group.isExpanded) "expanded" else "collapsed"}"
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClickLabel = if (group.isExpanded) "Collapse category" else "Expand category", onClick = onToggle)
            .semantics { contentDescription = label }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (category != null) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .background(Color(category.color), CircleShape)
            )
            Spacer(Modifier.width(12.dp))
        } else {
            Icon(
                imageVector    = Icons.Default.Folder,
                contentDescription = null,
                modifier       = Modifier.size(18.dp),
                tint           = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(8.dp))
        }

        MiddleText(
            category?.name ?: "Uncategorized", Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.primary
        )
        Text(
            text  = "${group.feeds.size}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector    = if (group.isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            contentDescription = null,  // described by semantics above
            tint           = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun FeedRow(
    feed: FeedEntity,
    menu: FeedMenu,
    selection: FeedSelection,
    onClick: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer, shape = CARD_SHAPE,
        modifier = Modifier.fillMaxWidth().padding(horizontal = CARD_GAP, vertical = CARD_GAP / 2)
    ) {
        FeedMenuRow(
            feed, menu, onClick, PaddingValues(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            isSelected = selection.ids?.contains(feed.id), onToggle = { selection.toggle(feed.id) }
        ) {
            FeedCover(feed, 50.dp)
            Spacer(Modifier.width(12.dp))
            FeedRowText(feed)
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.FeedRowText(feed: FeedEntity) {
    run {
        Column(modifier = Modifier.weight(1f)) {
            MiddleText(feed.title, style = MaterialTheme.typography.titleSmall, maxLines = 2)

            val problem = FeedHealth.label(feed)
            if (problem != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            } else if (feed.author.isNotEmpty()) {
                Text(
                    text     = feed.author,
                    style    = MaterialTheme.typography.bodySmall,
                    color    = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun EmptyFeedList(onAddFeed: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("No podcasts yet", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onAddFeed) { Text("Add your first podcast") }
        }
    }
}
