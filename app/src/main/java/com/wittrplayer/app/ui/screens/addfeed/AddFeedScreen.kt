package com.wittrplayer.app.ui.screens.addfeed

import com.wittrplayer.app.ui.components.CARD_GAP
import com.wittrplayer.app.ui.components.CARD_SHAPE
import com.wittrplayer.app.ui.components.SectionCard
import com.wittrplayer.app.data.network.PrivateFeed
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import com.wittrplayer.app.ui.frame.AppBar
import com.wittrplayer.app.data.parser.HtmlText
import com.wittrplayer.app.service.SubscribeRequests
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.frame.clearOfPlayer

/**
 * Add Feed screen — URL entry, feed preview, and subscription confirm.
 *
 * Flow:
 *   1. User types/pastes a feed URL.
 *   2. "Fetch Preview" shows a card with the title, author and description. Nothing is stored.
 *   3. "Subscribe" confirms: stores the feed, asks for a category and navigates to FeedDetailScreen for the new feed.
 *
 * Spec ref: §7.1 Subscribing, §8.4 AddFeedView
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddFeedScreen(
    navController: NavController,
    viewModel: AddFeedViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val categories by viewModel.categories.collectAsState()
    var newCategoryName by remember { mutableStateOf("") }
    // Local state drives the category dialog — mirrors the FeedDetailScreen pattern.
    // Using local remember state (not StateFlow) guarantees an isolated recomposition
    // that cannot be collapsed with other frame updates.
    var pendingCategoryFeedId by remember { mutableStateOf<Long?>(null) }

    val predefinedCategories = listOf(
        "Science", "History", "Comedy", "Crime", "True Crime",
        "Technology", "Business", "News", "Sports", "Entertainment",
        "Society & Culture", "Health", "Education", "Politics",
        "Arts", "Music", "Kids & Family", "Fiction", "Self-Improvement"
    )

    val link by SubscribeRequests.link.collectAsState()
    LaunchedEffect(link) {
        link?.let {
            SubscribeRequests.link.value = null
            viewModel.openLink(it)
        }
    }

    // Single LaunchedEffect handles both dialog trigger and navigation.
    LaunchedEffect(uiState) {
        when (val state = uiState) {
            is AddFeedUiState.SubscribedPickCategory -> {
                pendingCategoryFeedId = state.feedId
            }
            is AddFeedUiState.Subscribed -> {
                pendingCategoryFeedId = null
                navController.navigate(Screen.FeedEpisodes.createRoute(state.feedId)) {
                    popUpTo(Screen.AddFeed.route) { inclusive = true }
                }
                viewModel.reset()
            }
            else -> Unit
        }
    }

    Scaffold(
        topBar = {
            AppBar("Add Podcast", onBack = { navController.popBackStack() })
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .clearOfPlayer()   // nothing scrolls here, so the screen ends above the floating mini player
                .padding(vertical = CARD_GAP / 2)
                .fillMaxSize()
        ) {
            SectionCard {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(
                text = "Enter the address of a podcast, or a link to it in Apple Podcasts",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = viewModel.urlInput,
                onValueChange = viewModel::onUrlChange,
                label = { Text("Podcast address") },
                placeholder = { Text("https://example.com/podcast.rss") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go
                ),
                keyboardActions = KeyboardActions(
                    onGo = { viewModel.fetchPreview() }
                ),
                isError = uiState is AddFeedUiState.Error,
                supportingText = when {
                    uiState is AddFeedUiState.Error -> { { Text((uiState as AddFeedUiState.Error).message) } }
                    viewModel.outsideLinkTarget != null -> {
                        { Text("This link came from another app or a web page. It leads to ${viewModel.outsideLinkTarget}. Tap Fetch Preview to load it.") }
                    }
                    else -> null
                }
            )

            Spacer(Modifier.height(12.dp))

            Button(
                onClick = viewModel::fetchPreview,
                modifier = Modifier.fillMaxWidth(),
                enabled = uiState !is AddFeedUiState.Loading
            ) {
                if (uiState is AddFeedUiState.Loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Text("Fetch Preview")
                }
            }

            }
            }

            // Preview card shown once feed is fetched
            if (uiState is AddFeedUiState.Preview) {
                val preview = uiState as AddFeedUiState.Preview
                val feed = preview.preview.feed
                Card(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = CARD_GAP, vertical = CARD_GAP / 2),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = CARD_SHAPE
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // Artwork
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center
                            ) {
                                if (feed.imageUrl != null) {
                                    AsyncImage(
                                        model = feed.imageUrl,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Podcasts,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                                    )
                                }
                            }

                            Spacer(Modifier.width(12.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = feed.title,
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    maxLines = 2
                                )
                                if (feed.author.isNotEmpty()) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = feed.author,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        val description = remember(feed.description) { HtmlText.plain(feed.description) }
                        if (description.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3
                            )
                        }

                        if (PrivateFeed.isUnprotected(feed.url)) {
                            Spacer(Modifier.height(8.dp))
                            Text(PrivateFeed.UNPROTECTED_WARNING, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        }

                        if (preview.isSubscribed) {
                            Spacer(Modifier.height(8.dp))
                            Text("You already follow this podcast.", style = MaterialTheme.typography.bodyMedium)
                        }

                        Spacer(Modifier.height(16.dp))

                        Row {
                            OutlinedButton(
                                onClick = viewModel::reset,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Cancel")
                            }
                            Spacer(Modifier.width(12.dp))
                            Button(
                                onClick = viewModel::confirmSubscribe,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(if (preview.isSubscribed) "Open" else "Subscribe")
                            }
                        }
                    }
                }
            }
        }
    }

    // Category picker dialog — driven by local state (not StateFlow) for reliable rendering.
    if (pendingCategoryFeedId != null) {
        val feedId = pendingCategoryFeedId!!
        val unusedSuggestions = predefinedCategories.filter { suggestion ->
            categories.none { it.name.equals(suggestion, ignoreCase = true) }
        }
        AlertDialog(
            onDismissRequest = { viewModel.skipCategory() },
            title = { Text("Add to a category?") },
            text = {
                Column {
                    // Existing categories
                    if (categories.isNotEmpty()) {
                        LazyColumn(modifier = Modifier.heightIn(max = 160.dp)) {
                            items(items = categories, key = { it.id }) { category ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = false,
                                        onClick = {
                                            newCategoryName = ""
                                            viewModel.assignCategoryAndProceed(feedId, category.id)
                                        }
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(category.name)
                                }
                            }
                        }
                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    }

                    // Create new section
                    Text(
                        text = "Create new",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )

                    // Predefined suggestion chips
                    if (unusedSuggestions.isNotEmpty()) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(bottom = 8.dp)
                        ) {
                            items(unusedSuggestions.size) { index ->
                                SuggestionChip(
                                    onClick = {
                                        newCategoryName = ""
                                        viewModel.createCategoryAndProceed(feedId, unusedSuggestions[index])
                                    },
                                    label = { Text(unusedSuggestions[index]) }
                                )
                            }
                        }
                    }

                    // Custom name + Add button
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
                                viewModel.createCategoryAndProceed(feedId, newCategoryName)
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
                TextButton(onClick = { viewModel.skipCategory() }) { Text("Skip") }
            }
        )
    }
}
