package com.wittrplayer.app.ui.components

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.wittrplayer.app.service.logErrors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * What the user removed from a list last, for the message with "Undo". Anything that takes an item out of a list calls [show]. Deleting
 * files and unsubscribing cannot be undone, so those ask first instead.
 */
object UndoMessages {
    class Removal(val text: String, val undo: suspend () -> Unit)

    val removal = MutableStateFlow<Removal?>(null)

    // The screen that removed the item can be gone by the time the user taps "Undo"
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    fun show(text: String, undo: suspend () -> Unit) {
        removal.value = Removal(text, undo)
    }

    fun undo(removal: Removal): Job = scope.launch { logErrors("WP.Undo", "Undo") { removal.undo() } }
}

/** Shows [UndoMessages] in [host]. Only one place at a time may do so: the open sheet, or else the screen below it. */
@Composable
fun UndoMessage(host: SnackbarHostState) {
    LaunchedEffect(host) {
        UndoMessages.removal.collectLatest { removal ->   // the next removal replaces the message
            if (removal == null) return@collectLatest
            host.currentSnackbarData?.dismiss()
            val result = host.showSnackbar(removal.text, actionLabel = "Undo", duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) UndoMessages.undo(removal)
            UndoMessages.removal.compareAndSet(removal, null)
        }
    }
}
