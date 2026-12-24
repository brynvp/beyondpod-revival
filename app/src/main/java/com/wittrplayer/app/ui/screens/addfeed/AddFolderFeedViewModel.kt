package com.wittrplayer.app.ui.screens.addfeed

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wittrplayer.app.data.repository.BookCovers
import com.wittrplayer.app.data.repository.FolderAdded
import com.wittrplayer.app.data.repository.FolderChoice
import com.wittrplayer.app.data.repository.FolderFeeds
import com.wittrplayer.app.data.repository.FolderPlan
import com.wittrplayer.app.data.repository.FolderUnavailableException
import com.wittrplayer.app.service.AppLog
import com.wittrplayer.app.ui.screens.feeddetail.NO_AUDIO_IN_FOLDER
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

sealed interface AddFolderUiState {
    data object Idle : AddFolderUiState
    data class Looking(val folders: Int, val files: Int) : AddFolderUiState
    data class Question(val plan: FolderPlan) : AddFolderUiState
    data class Adding(val done: Int, val total: Int) : AddFolderUiState

    /** One entry in the list, which the app then shows. */
    data class Added(val feedId: Long) : AddFolderUiState
    data class Message(val title: String, val text: String, val isInList: Boolean) : AddFolderUiState
}

/** Looks through the folder that the user picked and adds it. Nothing is stored before [add] is done. */
@HiltViewModel
class AddFolderFeedViewModel @Inject constructor(
    private val folders: FolderFeeds,
    private val covers: BookCovers,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow<AddFolderUiState>(AddFolderUiState.Idle)
    val uiState: StateFlow<AddFolderUiState> = _uiState.asStateFlow()

    private var job: Job? = null

    /** The folder that the app got access to just now, until something of it is in the list. */
    private var newAccess: Uri? = null

    fun look(treeUri: Uri) = start {
        _uiState.value = AddFolderUiState.Looking(0, 0)
        val name = withContext(Dispatchers.IO) {
            keepAccess(treeUri)
            DocumentFile.fromTreeUri(context, treeUri)?.name ?: FolderFeeds.folderName(treeUri.toString())
        }
        val plan = folders.look(treeUri.toString(), name) { folders, files -> _uiState.value = AddFolderUiState.Looking(folders, files) }
        when {
            plan.files.isEmpty() -> {
                dropAccess()
                _uiState.value = AddFolderUiState.Message(NO_AUDIO_IN_FOLDER, "Nothing was added.", isInList = false)
            }
            plan.needsChoice     -> _uiState.value = AddFolderUiState.Question(plan)
            else                 -> store(plan, null, false)
        }
    }

    /** @param moveBooks the user agreed to move the books that are in the list already */
    fun add(plan: FolderPlan, choice: FolderChoice, moveBooks: Boolean) = start { store(plan, choice, moveBooks) }

    private suspend fun store(plan: FolderPlan, choice: FolderChoice?, moveBooks: Boolean) {
        _uiState.value = AddFolderUiState.Adding(0, plan.files.size)
        val added = folders.add(plan, choice, moveBooks) { done, total -> _uiState.value = AddFolderUiState.Adding(done, total) }
        if (added.feedIds.isEmpty()) dropAccess() else newAccess = null
        covers.load()
        _uiState.value = resultOf(added)
    }

    private fun resultOf(added: FolderAdded): AddFolderUiState = when {
        added.feedIds.size == 1 -> AddFolderUiState.Added(added.feedIds.single())
        added.files == 0        -> AddFolderUiState.Message(
            "Everything in this folder is in your list already.", "Nothing was added. Your positions and what you played are kept.", isInList = true
        )
        else -> AddFolderUiState.Message(
            if (added.books == 0) "Added ${count(added.files, "new file")}." else "Added ${count(added.books, "book")} with ${count(added.files, "file")}.",
            "Files and subfolders that you put there later are added at the next update.", isInList = true
        )
    }

    /** Also stops the look through the folder. Nothing was stored yet. */
    fun cancel() {
        job?.cancel()
        dropAccess()
        _uiState.value = AddFolderUiState.Idle
    }

    fun reset() { _uiState.value = AddFolderUiState.Idle }

    private fun start(block: suspend () -> Unit) {
        job?.cancel()
        job = viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("WP.Folder", "A folder could not be added", e)
                dropAccess()
                _uiState.value = AddFolderUiState.Message(
                    "This folder could not be added.", (e as? FolderUnavailableException)?.message ?: "Something went wrong. Nothing was added.", isInList = false
                )
            }
        }
    }

    /** Without this, the access would end with the app. */
    private fun keepAccess(treeUri: Uri) {
        dropAccess()
        val hadIt = context.contentResolver.persistedUriPermissions.any { it.uri == treeUri && it.isReadPermission }
        try {
            context.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (!hadIt) newAccess = treeUri
        } catch (_: SecurityException) { /* some file apps give none, then it works until the app closes */ }
    }

    private fun dropAccess() {
        val uri = newAccess ?: return
        newAccess = null
        runCatching { context.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    override fun onCleared() = dropAccess()
}

internal fun count(n: Int, what: String) = "$n $what${if (n == 1) "" else "s"}"
