package com.wittrplayer.app.ui.screens.onboarding

import android.net.Uri
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wittrplayer.app.data.backup.BackupStorage
import com.wittrplayer.app.data.repository.ImportStatus
import com.wittrplayer.app.data.repository.OpmlImporter
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.OnboardingStep
import com.wittrplayer.app.data.settings.downloadOnWifiOnly
import com.wittrplayer.app.data.settings.onboardingStep
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** How far the import of a podcast list is. */
sealed interface ImportState {
    data object Idle : ImportState
    data object Running : ImportState
    data class Done(val message: String) : ImportState
    data class Failed(val message: String) : ImportState
}

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val opmlImporter: OpmlImporter,
    importStatus: ImportStatus,
    storage: BackupStorage
) : ViewModel() {

    /** Null until the settings are read. */
    val isDone: StateFlow<Boolean?> = dataStore.data.map { it[AppSettings.ONBOARDING_DONE] == true }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Where the user is. Null until the settings are read. */
    val step: StateFlow<OnboardingStep?> = dataStore.data.map { it.onboardingStep }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** An import was made, maybe before Android closed the app. Null until that is known. */
    val hasImport: StateFlow<Boolean?> = importStatus.progress.map { it != null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun goTo(step: OnboardingStep) {
        viewModelScope.launch { dataStore.edit { it[AppSettings.ONBOARDING_STEP] = step.name } }
    }

    val isWifiOnly: StateFlow<Boolean> = dataStore.data.map { it.downloadOnWifiOnly }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings.DEFAULT_DOWNLOAD_ON_WIFI_ONLY)

    /** Android 8 and 9: the app asks for access to Download after the welcome, see DownloadAccessOffer. */
    val asksForDownload: Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && !storage.hasDownloadAccess

    private val _import = MutableStateFlow<ImportState>(ImportState.Idle)
    val import: StateFlow<ImportState> = _import

    fun setWifiOnly(isOn: Boolean) {
        viewModelScope.launch { dataStore.edit { it[AppSettings.DOWNLOAD_ON_WIFI_ONLY] = isOn } }
    }

    fun importOpml(uri: Uri) {
        if (_import.value is ImportState.Running) return
        _import.value = ImportState.Running
        viewModelScope.launch {
            _import.value = opmlImporter.import(uri).fold(
                onSuccess = { ImportState.Done(it) },
                onFailure = { ImportState.Failed(it.message.orEmpty()) }
            )
        }
    }

    /** The user went through the welcome or skipped it. It never comes back. */
    fun finish() {
        viewModelScope.launch {
            dataStore.edit {
                it[AppSettings.ONBOARDING_DONE] = true
                it.remove(AppSettings.ONBOARDING_STEP)
            }
        }
    }
}
