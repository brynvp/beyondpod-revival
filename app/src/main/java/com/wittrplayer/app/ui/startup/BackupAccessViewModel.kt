package com.wittrplayer.app.ui.startup

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wittrplayer.app.data.backup.HiddenBackups
import com.wittrplayer.app.service.logErrors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The offer of [HiddenBackups] on the first start. */
@HiltViewModel
class BackupAccessViewModel @Inject constructor(private val hiddenBackups: HiddenBackups) : ViewModel() {

    private val answered = MutableStateFlow(false)

    val offer: StateFlow<Boolean> = combine(hiddenBackups.offer, answered) { offer, answered -> offer && !answered }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** [uri] is null when the user said no or left the folder picker. */
    fun answer(uri: Uri?) {
        answered.value = true
        viewModelScope.launch { logErrors("WP.Backup", "Answering the offer of earlier backups") { hiddenBackups.answer(uri) } }
    }
}
