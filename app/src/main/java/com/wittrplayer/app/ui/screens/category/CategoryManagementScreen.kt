package com.wittrplayer.app.ui.screens.category

import com.wittrplayer.app.ui.components.CARD_GAP
import com.wittrplayer.app.ui.components.MiddleText
import com.wittrplayer.app.ui.components.CARD_SHAPE
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.wittrplayer.app.ui.frame.AppBar
import com.wittrplayer.app.ui.frame.MoreMenu
import com.wittrplayer.app.data.local.entity.CategoryEntity
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import com.wittrplayer.app.ui.frame.clearOfPlayer

/**
 * Category management screen — create, rename, delete and reorder categories.
 *
 * **Deletion safety (§7.3, CLAUDE.md rule #7):**
 * The delete confirmation dialog states explicitly that feeds are moved to
 * Uncategorized, not deleted. The word "delete" is never used in reference to
 * feeds in this dialog.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryManagementScreen(
    navController: NavController,
    viewModel: CategoryManagementViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    var categoryToDelete by remember { mutableStateOf<CategoryEntity?>(null) }
    var sorting by remember { mutableStateOf<Sorting?>(null) }
    var categoryToRename by remember { mutableStateOf<CategoryEntity?>(null) }

    Scaffold(
        topBar = {
            AppBar(
                "Manage Categories", onBack = { navController.popBackStack() },
                menuButton = {
                    MoreMenu { close ->
                        DropdownMenuItem(text = { Text("Sort categories A to Z") }, onClick = { close(); sorting = Sorting.CATEGORIES })
                        DropdownMenuItem(text = { Text("Sort podcasts A to Z") }, onClick = { close(); sorting = Sorting.PODCASTS })
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showCreateDialog = true }, modifier = Modifier.clearOfPlayer()) {
                Icon(Icons.Default.Add, contentDescription = "Add Category")
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (val state = uiState) {
                is CategoryManagementUiState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }

                is CategoryManagementUiState.Success -> {
                    if (state.categories.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = "No categories yet",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "Tap + to create your first category",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        CategoryList(
                            state.categories, viewModel::reorder, onRename = { categoryToRename = it }, onDelete = { categoryToDelete = it }
                        )
                    }
                }
            }
        }
    }

    sorting?.let { what ->
        AlertDialog(
            onDismissRequest = { sorting = null },
            title = { Text(if (what == Sorting.CATEGORIES) "Sort categories A to Z?" else "Sort podcasts A to Z?") },
            text = {
                Text(
                    if (what == Sorting.CATEGORIES) "This replaces the order you have now. Categories you add later go to the end."
                    else "This replaces the order of the podcasts in every category. Podcasts you add later go to the end."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (what == Sorting.CATEGORIES) viewModel.sortByName() else viewModel.sortPodcastsByName()
                    sorting = null
                }) { Text("Sort") }
            },
            dismissButton = { TextButton(onClick = { sorting = null }) { Text("Cancel") } }
        )
    }

    // ── Create category dialog ────────────────────────────────────────────────
    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = {
                showCreateDialog = false
                viewModel.onNewCategoryNameChange("")
            },
            title = { Text("New Category") },
            text = {
                OutlinedTextField(
                    value = viewModel.newCategoryName,
                    onValueChange = viewModel::onNewCategoryNameChange,
                    label = { Text("Category name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.createCategory()
                        showCreateDialog = false
                    },
                    enabled = viewModel.newCategoryName.isNotBlank()
                ) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showCreateDialog = false
                    viewModel.onNewCategoryNameChange("")
                }) {
                    Text("Cancel")
                }
            }
        )
    }

    // ── A rename to a name that another category has ──────────────────────────
    viewModel.mergeQuestion?.let { question ->
        AlertDialog(
            onDismissRequest = { viewModel.answerMerge(false) },
            title = { Text("Merge with the existing category?") },
            text = {
                Text(
                    "There is already a category \"${question.into.name}\". The podcasts of \"${question.from.name}\" " +
                        "move to it, and \"${question.from.name}\" goes. No podcast is removed."
                )
            },
            confirmButton = { TextButton(onClick = { viewModel.answerMerge(true) }) { Text("Merge") } },
            dismissButton = { TextButton(onClick = { viewModel.answerMerge(false) }) { Text("Cancel") } }
        )
    }

    // ── Rename dialog ─────────────────────────────────────────────────────────
    categoryToRename?.let { category ->
        var nameInput by remember(category.id) { mutableStateOf(category.name) }
        AlertDialog(
            onDismissRequest = { categoryToRename = null },
            title = { Text("Rename Category") },
            text = {
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    label = { Text("Category name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.renameCategory(category, nameInput)
                        categoryToRename = null
                    },
                    enabled = nameInput.isNotBlank()
                ) {
                    Text("Rename")
                }
            },
            dismissButton = {
                TextButton(onClick = { categoryToRename = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // ── Delete confirmation dialog (§7.3 required wording) ───────────────────
    categoryToDelete?.let { category ->
        val state = uiState as? CategoryManagementUiState.Success
        val feedCountNote = state?.let {
            // We don't have a feed count here without extra state; use generic message
            ""
        } ?: ""

        AlertDialog(
            onDismissRequest = { categoryToDelete = null },
            title = { Text("Remove Category") },
            text = {
                Text(
                    // §7.3 required wording: never use "delete" in reference to feeds
                    "This will remove the category \"${category.name}\" and move its podcasts " +
                    "to Uncategorized. The podcasts and their downloads are kept."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteCategory(category.id)
                        categoryToDelete = null
                    }
                ) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { categoryToDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

private enum class Sorting { CATEGORIES, PODCASTS }

/** Rows move with the drag handle, or with "Move up" and "Move down" in their menu. A drag is stored on drop. */
@Composable
internal fun CategoryList(
    categories: List<CategoryEntity>,
    onReorder: (List<CategoryEntity>) -> Unit,
    onRename: (CategoryEntity) -> Unit,
    onDelete: (CategoryEntity) -> Unit
) {
    val rows = remember(categories) { categories.toMutableStateList() }   // follows the finger, not the database
    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to -> rows.add(to.index, rows.removeAt(from.index)) }
    fun move(category: CategoryEntity, by: Int) {
        val from = rows.indexOf(category)
        rows.add(from + by, rows.removeAt(from))
        onReorder(rows.toList())
    }
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp).clearOfPlayer()) {   // room for the button
        itemsIndexed(rows, key = { _, category -> category.id }) { index, category ->
            ReorderableItem(reorderState, key = category.id) { isDragging ->
                val elevation by animateDpAsState(if (isDragging) 6.dp else 0.dp, label = "drag_elevation")
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer, shape = CARD_SHAPE, shadowElevation = elevation,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = CARD_GAP, vertical = CARD_GAP / 2)
                ) {
                    Column {
                        CategoryRow(category, dragHandle = Modifier.draggableHandle(onDragStopped = { onReorder(rows.toList()) })) { close ->
                            if (index > 0) DropdownMenuItem(text = { Text("Move up") }, onClick = { close(); move(category, -1) })
                            if (index < rows.lastIndex) DropdownMenuItem(text = { Text("Move down") }, onClick = { close(); move(category, 1) })
                            DropdownMenuItem(text = { Text("Rename") }, onClick = { close(); onRename(category) })
                            DropdownMenuItem(
                                text = { Text("Remove category", color = MaterialTheme.colorScheme.error) }, onClick = { close(); onDelete(category) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryRow(category: CategoryEntity, dragHandle: Modifier, menu: @Composable (() -> Unit) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.size(14.dp).background(Color(category.color), CircleShape))
        Spacer(Modifier.width(14.dp))
        MiddleText(category.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 2)
        MoreMenu("Options for ${category.name}", menu)
        Box(dragHandle.size(48.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.DragHandle, contentDescription = "Drag to reorder", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
