package com.wittrplayer.app.ui.frame

import com.wittrplayer.app.ui.screens.feedlist.unplayedLabel
import androidx.compose.ui.semantics.contentDescription
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Tune
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.FeedHealth
import com.wittrplayer.app.ui.components.FeedCover
import com.wittrplayer.app.ui.components.MiddleText
import com.wittrplayer.app.ui.components.FeedMenu
import com.wittrplayer.app.ui.components.FeedMenuRow
import com.wittrplayer.app.ui.components.FeedSelection
import com.wittrplayer.app.ui.components.RemoveSelectedButton
import com.wittrplayer.app.ui.components.StopSelectingButton
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.screens.feedlist.CategoryWithFeeds
import com.wittrplayer.app.ui.theme.LocalFrameColors

/** The two buttons at the bottom of the left panel, and the title of the screen that the second one opens. */
internal const val ADD_PODCAST = "Add podcast"
internal const val MANAGE_PODCASTS = "Manage podcasts"

/**
 * The left panel: every podcast under its category, in the user's own order.
 *
 * @param unplayedCounts for "Show unplayed counts on podcasts": the episodes on the phone that were not played, by podcast. Empty
 *                       while that setting is off
 */
@Composable
fun PodcastsPanel(
    groups: List<CategoryWithFeeds>?, menu: FeedMenu, selection: FeedSelection, onToggle: (categoryId: Long?) -> Unit, onOpen: (route: String) -> Unit,
    onFooterHeight: (Int) -> Unit = {}, unplayedCounts: Map<Long, Int> = emptyMap()
) {
    PanelColumn(Panel.PODCASTS) {
        if (selection.ids == null) PanelHeader(Panel.PODCASTS.title)
        else SelectionHeader(groups.orEmpty().flatMap { it.feeds }.filter { it.id in selection.ids }, selection)
        LazyColumn(Modifier.weight(1f)) {
            if (groups != null && groups.isEmpty()) item {
                Text("No podcasts yet", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(16.dp))
            }
            groups.orEmpty().forEach { group ->
                item(key = "category_${group.category?.id}") { CategoryHeader(group) { onToggle(group.category?.id) } }
                if (group.isExpanded) items(group.feeds, key = { "feed_${it.id}" }) { feed ->
                    PodcastRow(feed, menu, selection, unplayedLabel(unplayedCounts[feed.id])) { onOpen(Screen.FeedEpisodes.createRoute(feed.id)) }
                }
            }
        }
        PanelFooter(onFooterHeight) {
            var isAdding by remember { mutableStateOf(false) }
            val waysToAdd: @Composable () -> Unit = {
                DropdownMenu(expanded = isAdding, onDismissRequest = { isAdding = false }) {
                    @Composable
                    fun way(text: String, icon: ImageVector, screen: Screen) = DropdownMenuItem(
                        text = { Text(text) }, leadingIcon = { Icon(icon, contentDescription = null) },
                        onClick = { isAdding = false; onOpen(screen.route) }
                    )
                    way("Search podcasts", Icons.Default.Search, Screen.PodcastSearch)
                    way("Add podcast by address", Icons.Default.Podcasts, Screen.AddFeed)
                    way("Add folder", Icons.Default.FolderOpen, Screen.AddFolderFeed)
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // In one row while each word of both labels fits in its half, so that a label goes on at the next line only between two
                // words. With large text on a narrow phone they do not fit
                val needed = maxOf(footerTextWidth(ADD_PODCAST, byWord = true), footerTextWidth(MANAGE_PODCASTS, byWord = true)) * 2 + FOOTER_SIDES * 4 + 48.dp
                if (needed <= maxWidth) Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        FooterButton(ADD_PODCAST, Modifier.fillMaxWidth(), wraps = true) { isAdding = true }
                        waysToAdd()
                    }
                    FooterButton(MANAGE_PODCASTS, Modifier.weight(1f), wraps = true) { onOpen(Screen.AllPublished.route) }
                    IconButton(onClick = { onOpen(Screen.Settings.route) }) { Icon(Icons.Default.Settings, contentDescription = "Settings") }
                } else Column {   // below each other, and a label may go on at the next line: "Manage podcasts" was cut short at 200%
                    Box {
                        FooterButton(ADD_PODCAST, Modifier.fillMaxWidth(), Icons.Default.Add, wraps = true) { isAdding = true }
                        waysToAdd()
                    }
                    FooterButton(MANAGE_PODCASTS, Modifier.fillMaxWidth(), Icons.Default.Tune, wraps = true) { onOpen(Screen.AllPublished.route) }
                    FooterButton("Settings", Modifier.fillMaxWidth(), Icons.Default.Settings) { onOpen(Screen.Settings.route) }
                }
            }
        }
    }
}

@Composable
private fun CategoryHeader(group: CategoryWithFeeds, onToggle: () -> Unit) {
    HorizontalDivider(color = LocalFrameColors.current.line)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = if (group.isExpanded) "Collapse" else "Expand", onClick = onToggle)
            .semantics {
                heading()
                stateDescription = if (group.isExpanded) "Expanded" else "Collapsed"
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            group.category?.name ?: "Uncategorized", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)
        )
        Icon(
            if (group.isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null,
            tint = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun PodcastRow(feed: FeedEntity, menu: FeedMenu, selection: FeedSelection, unplayed: String?, onClick: () -> Unit) {
    FeedMenuRow(
        feed, menu, onClick, PaddingValues(start = 16.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
        isSelected = selection.ids?.contains(feed.id), onToggle = { selection.toggle(feed.id) }
    ) {
        FeedCover(feed, 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            MiddleText(feed.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
            FeedHealth.label(feed)?.let { problem ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val muted = MaterialTheme.colorScheme.onSurfaceVariant
                    Icon(Icons.Outlined.Info, contentDescription = null, tint = muted, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(problem, style = MaterialTheme.typography.bodySmall, color = muted)
                }
            }
        }
        // A small number, and nothing at zero
        if (unplayed != null) Text(
            unplayed, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false,
            modifier = Modifier.padding(start = 8.dp).semantics { contentDescription = "$unplayed unplayed on this phone" }
        )
    }
}

/** In place of the title while the user selects entries. */
@Composable
private fun SelectionHeader(selected: List<FeedEntity>, selection: FeedSelection) {
    BackHandler(onBack = selection.stop)
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 6.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        StopSelectingButton(selection.stop)
        Text(
            "${selected.size} selected", fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f).padding(start = 6.dp).semantics { heading() }
        )
        RemoveSelectedButton(selected.size) { selection.remove(selected) }
    }
    HorizontalDivider(color = LocalFrameColors.current.line)
}

// ── Parts of both panels ─────────────────────────────────────────────────────

@Composable
internal fun Artwork(url: Any?, size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (url != null) AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

/** The whole height of a panel, with a strip behind the status bar in the colour of the title bar, so its white icons stay visible. */
@Composable
internal fun PanelColumn(panel: Panel, content: @Composable ColumnScope.() -> Unit) {
    val edge = if (panel == Panel.PODCASTS) WindowInsetsSides.Left else WindowInsetsSides.Right
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(LocalFrameColors.current.bar))
        Column(Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.only(edge)), content = content)
    }
}

@Composable
internal fun PanelHeader(title: String, subtitle: String? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    HorizontalDivider(color = LocalFrameColors.current.line)
}

/**
 * Stays at the bottom of the panel while the list above it scrolls.
 *
 * @param onHeight how high it is with the buttons of Android below it, so that a message can stand above it
 */
@Composable
internal fun PanelFooter(onHeight: (Int) -> Unit = {}, content: @Composable () -> Unit) {
    Column(Modifier.onSizeChanged { onHeight(it.height) }) {
        HorizontalDivider(thickness = 2.dp, color = LocalFrameColors.current.line)
        Column(Modifier.padding(vertical = 4.dp).windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))) { content() }
    }
}

internal val FOOTER_SIDES = 16.dp
/** As large as the text beside it, so it grows with the text size of the phone. */
private val FOOTER_ICON @Composable get() = with(LocalDensity.current) { 20.sp.toDp() }
private val FOOTER_ICON_GAP = 12.dp
private val FOOTER_TEXT @Composable get() = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium)

/**
 * How wide the label of a [FooterButton] is on one line, at the text size of the phone.
 *
 * @param byWord how wide its longest word is, for a label that may go on at the next line between two words
 */
@Composable
internal fun footerTextWidth(text: String, byWord: Boolean = false): Dp {
    val measurer = rememberTextMeasurer()
    val style = FOOTER_TEXT
    val density = LocalDensity.current
    return remember(text, byWord, style, density) {
        val parts = if (byWord) text.split(' ') else listOf(text)
        with(density) { parts.maxOf { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width }.toDp() }
    }
}

/**
 * A button at the bottom of a panel. Its label stays on one line: a word never breaks in the middle, whatever the text size.
 *
 * @param wraps the label may go on at the next line between two words. Only where [footerTextWidth] says that each word fits
 */
@Composable
internal fun FooterButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, wraps: Boolean = false, onClick: () -> Unit) {
    Row(
        modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = FOOTER_SIDES, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(FOOTER_ICON))
            Spacer(Modifier.width(FOOTER_ICON_GAP))
        }
        if (wraps) Text(text, style = FOOTER_TEXT) else Text(text, style = FOOTER_TEXT, softWrap = false, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A way to another screen, at the bottom of a panel. */
internal class FooterItem(val text: String, val icon: ImageVector, val onClick: () -> Unit)

/**
 * In how many columns the buttons stand: in two where every label fits in half the width, else in one. On a phone on its side, in one
 * row when that has room for all of them.
 *
 * @param widths what each button needs for its label on one line, [available] the width of the panel
 */
internal fun footerColumns(widths: List<Float>, available: Float, oneRow: Boolean): Int = when {
    oneRow && widths.sum() <= available            -> widths.size
    widths.all { it * 2 <= available }             -> 2
    else                                           -> 1
}

/** The buttons at the bottom of a panel, each with an icon and a label, evenly spaced in rows. */
@Composable
internal fun FooterGrid(items: List<FooterItem>, oneRow: Boolean) {
    val icon = FOOTER_ICON
    val widths = items.map { footerTextWidth(it.text) + FOOTER_SIDES * 2 + icon + FOOTER_ICON_GAP }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = footerColumns(widths.map { it.value }, maxWidth.value, oneRow)
        Column {
            items.chunked(columns).forEach { row ->
                Row {
                    row.forEach { item -> FooterButton(item.text, if (columns == items.size) Modifier else Modifier.weight(1f), item.icon, onClick = item.onClick) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
