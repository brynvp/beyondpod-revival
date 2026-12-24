package com.wittrplayer.app.ui.screens.addfeed

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.wittrplayer.app.data.repository.FolderChoice
import com.wittrplayer.app.data.repository.FolderPlan
import com.wittrplayer.app.ui.navigation.Screen

/** The user picks a folder with audio, for example audiobooks. With audio in subfolders the app asks what each of those is. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddFolderFeedScreen(
    navController: NavController,
    viewModel: AddFolderFeedViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()

    LaunchedEffect(uiState) {
        (uiState as? AddFolderUiState.Added)?.let { added ->
            navController.navigate(Screen.FeedEpisodes.createRoute(added.feedId)) {
                popUpTo(Screen.AddFolderFeed.route) { inclusive = true }
            }
            viewModel.reset()
        }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let(viewModel::look) }
    val pick = { folderPicker.launch(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Add Folder", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(Modifier.padding(innerPadding).fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
            when (val state = uiState) {
                is AddFolderUiState.Idle, is AddFolderUiState.Added -> Introduction(pick)
                is AddFolderUiState.Looking  -> Progress(
                    "Looking for audio files", "${count(state.files, "file")} in ${count(state.folders, "folder")} so far", null, viewModel::cancel
                )
                is AddFolderUiState.Adding   -> Progress(
                    "Reading titles and lengths", "${state.done} of ${count(state.total, "file")}",
                    if (state.total == 0) null else state.done / state.total.toFloat(), viewModel::cancel
                )
                is AddFolderUiState.Question -> FolderQuestion(state.plan, onAdd = { viewModel.add(state.plan, it) }, onCancel = viewModel::cancel)
                is AddFolderUiState.Message  -> Message(state, onPick = pick, onDone = { navController.popBackStack() })
            }
        }
    }
}

@Composable
private fun Introduction(onPick: () -> Unit) = Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    Spacer(Modifier.height(32.dp))
    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(72.dp), tint = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(24.dp))
    Text("Play a folder on your phone", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
    Spacer(Modifier.height(12.dp))
    Text(
        "Pick a folder with audio files, such as an audiobook, or a folder with several books in subfolders. " +
            "The files stay where they are. The app never changes or deletes them.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
    )
    Spacer(Modifier.height(32.dp))
    Button(onClick = onPick, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
        Text("Browse Folder")
    }
}

@Composable
private fun Progress(title: String, text: String, part: Float?, onCancel: () -> Unit) =
    Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (part == null) CircularProgressIndicator() else LinearProgressIndicator(progress = { part }, modifier = Modifier.fillMaxWidth())
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = onCancel) { Text("Cancel") }
    }

/** What to do with the subfolders. The numbers come first, so the user sees whether this is the right folder. */
@Composable
internal fun FolderQuestion(plan: FolderPlan, onAdd: (FolderChoice) -> Unit, onCancel: () -> Unit) {
    var choice by rememberSaveable { mutableStateOf(FolderChoice.SEPARATE_BOOKS) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("“${plan.root.name}” has audio in subfolders", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        Text("Found ${count(plan.files.size, "audio file")} in ${count(plan.folderCount, "folder")}.")
        Column(Modifier.selectableGroup()) {
            Choice(
                "Add each folder as its own book", booksText(plan), choice == FolderChoice.SEPARATE_BOOKS
            ) { choice = FolderChoice.SEPARATE_BOOKS }
            Choice(
                "Add everything as one", "One entry with all files, by folder and then by file.", choice == FolderChoice.EVERYTHING_AS_ONE
            ) { choice = FolderChoice.EVERYTHING_AS_ONE }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onCancel) { Text("Cancel") }
            Button(onClick = { onAdd(choice) }, modifier = Modifier.padding(start = 8.dp)) { Text("Add") }
        }
    }
}

@Composable
private fun Choice(title: String, text: String, isSelected: Boolean, onSelect: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(isSelected, role = Role.RadioButton, onClick = onSelect).heightIn(min = 48.dp).padding(vertical = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp)
) {
    RadioButton(selected = isSelected, onClick = null)
    Column {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private const val NAMES_SHOWN = 6

/** "4 books: A, B, C, D." Without "and", which many titles have themselves. */
internal fun booksText(plan: FolderPlan): String {
    val names = plan.books.map { it.title }
    val listed = when {
        names.size > NAMES_SHOWN -> names.take(NAMES_SHOWN).joinToString() + " and ${names.size - NAMES_SHOWN} more"
        else                     -> names.joinToString()
    }
    return "${count(names.size, "book")}: $listed."
}

@Composable
private fun Message(state: AddFolderUiState.Message, onPick: () -> Unit, onDone: () -> Unit) =
    Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(state.title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(state.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (state.isInList) Button(onClick = onDone) { Text("Go to Feeds") }
        else Button(onClick = onPick) { Text("Choose another folder") }
    }
