package com.wittrplayer.app.ui.screens.playlist

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import com.google.gson.Gson
import com.wittrplayer.app.ui.components.UndoMessages
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.wittrplayer.app.data.local.entity.BlockEpisodeOrder
import com.wittrplayer.app.data.local.entity.BlockSource
import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.EpisodeSortOrder
import com.wittrplayer.app.data.local.entity.LogicalConnector
import com.wittrplayer.app.data.local.entity.OnEmptyAction
import com.wittrplayer.app.data.local.entity.PlaylistRuleMode
import com.wittrplayer.app.data.local.entity.RuleField
import com.wittrplayer.app.data.local.entity.RuleOperator
import com.wittrplayer.app.data.local.entity.SmartPlaylistBlock
import com.wittrplayer.app.data.local.entity.SmartPlaylistEntity
import com.wittrplayer.app.data.local.entity.SmartPlaylistRule
import com.wittrplayer.app.data.repository.CategoryRepository
import com.wittrplayer.app.data.repository.EpisodePager
import com.wittrplayer.app.data.repository.EpisodeRepository
import com.wittrplayer.app.data.repository.FeedRepository
import com.wittrplayer.app.data.repository.PlaylistRepository
import com.wittrplayer.app.data.repository.PlaylistRules
import com.wittrplayer.app.domain.usecase.playlist.EvaluateSmartPlaylistUseCase
import com.wittrplayer.app.ui.navigation.Screen
import javax.inject.Inject

sealed interface SmartPlaylistDetailUiState {
    data object Loading : SmartPlaylistDetailUiState
    data class Success(
        val playlist: SmartPlaylistEntity
    ) : SmartPlaylistDetailUiState
    data class Error(val message: String) : SmartPlaylistDetailUiState
}

/**
 * ViewModel for SmartPlaylistDetailScreen.
 *
 * Manages two tabs:
 *   1. Episodes tab — live evaluation via [EvaluateSmartPlaylistUseCase]
 *   2. Editor tab — mode toggle + rules/blocks editing + playlist settings
 *
 * Rule modes (CLAUDE.md rule #3):
 *   SEQUENTIAL_BLOCKS ("Standard") — original BeyondPod model, default for new playlists.
 *   FILTER_RULES ("Advanced") — predicate-based, WittrPlayer extension.
 *
 * Playing goes through [PlaybackService.playListIntent], which makes the list the queue (CLAUDE.md rule #1).
 */
@HiltViewModel
class SmartPlaylistDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val playlistRepository: PlaylistRepository,
    episodeRepository: EpisodeRepository,
    feedRepository: FeedRepository,
    categoryRepository: CategoryRepository,
    private val evaluateSmartPlaylistUseCase: EvaluateSmartPlaylistUseCase
) : ViewModel() {

    val playlistId: Long = checkNotNull(savedStateHandle[Screen.Playlist.ARG_PLAYLIST_ID])

    private val gson = Gson()

    // ── Live state (loaded from DB + evaluation) ──────────────────────────────

    /** Follows the stored playlist, so a change shows as soon as it is saved. */
    private val playlist: Flow<SmartPlaylistEntity?> =
        playlistRepository.getPlaylistFlow(playlistId).distinctUntilChanged()

    val uiState: StateFlow<SmartPlaylistDetailUiState> = playlist
        .map { if (it == null) SmartPlaylistDetailUiState.Error("Playlist not found") else SmartPlaylistDetailUiState.Success(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SmartPlaylistDetailUiState.Loading)

    private val pager = EpisodePager(episodeRepository::getEpisodesByIds, viewModelScope)

    /** The rows of [evaluatedEpisodes], for the screen. */
    val rows: Flow<PagingData<EpisodeEntity>> = pager.episodes

    /** The episodes of the playlist as it is stored now, or null while they are loading. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val evaluatedEpisodes: StateFlow<List<EpisodeSummary>?> = playlist
        .flatMapLatest { if (it == null) flowOf(emptyList()) else evaluateSmartPlaylistUseCase(it) }
        .onEach { episodes -> pager.show(episodes.map { it.id }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** By name: the picker shows them without their categories. */
    val feeds: StateFlow<List<FeedEntity>> = feedRepository.getAllFeeds().map { feeds -> feeds.sortedBy { it.title.lowercase() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val categories: StateFlow<List<CategoryEntity>> = categoryRepository.getAllCategories()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // ── Editor mutable state ──────────────────────────────────────────────────

    var editName by mutableStateOf("")
        private set
    var editMode by mutableStateOf(PlaylistRuleMode.SEQUENTIAL_BLOCKS)
        private set
    var editBlocks by mutableStateOf<List<SmartPlaylistBlock>>(emptyList())
        private set
    var editRules by mutableStateOf<List<SmartPlaylistRule>>(emptyList())
        private set
    var editMaxItems by mutableStateOf("0")
        private set
    var editSortOrder by mutableStateOf(EpisodeSortOrder.PUB_DATE_DESC)
        private set
    var editAutoPlay by mutableStateOf(false)
        private set
    var editContinueOnComplete by mutableStateOf(true)
        private set
    var editSpeed by mutableStateOf<Float?>(null)
        private set
    var editOnEmptyAction by mutableStateOf(OnEmptyAction.DO_NOTHING)
        private set

    private var initialized = false

    /** Everything the editor can change, to tell whether something was changed since it was loaded or saved. */
    private data class Edits(
        val name: String, val mode: PlaylistRuleMode, val blocks: List<SmartPlaylistBlock>, val rules: List<SmartPlaylistRule>,
        val maxItems: String, val sortOrder: EpisodeSortOrder, val autoPlay: Boolean, val continueOnComplete: Boolean,
        val speed: Float?, val onEmptyAction: OnEmptyAction
    )

    private fun edits() = Edits(
        editName, editMode, editBlocks, editRules, editMaxItems, editSortOrder, editAutoPlay, editContinueOnComplete, editSpeed, editOnEmptyAction
    )

    private var storedEdits by mutableStateOf<Edits?>(null)

    /** The editor holds changes that "Save" has not stored. Leaving asks first, or they would be lost without a word. */
    val hasUnsavedChanges: Boolean get() = storedEdits.let { it != null && it != edits() }

    init {
        viewModelScope.launch {
            val playlist = playlistRepository.getPlaylistById(playlistId) ?: return@launch
            if (!initialized) {
                initialized = true
                editName = playlist.name
                editMode = playlist.ruleMode
                when (playlist.ruleMode) {
                    PlaylistRuleMode.SEQUENTIAL_BLOCKS -> editBlocks = PlaylistRules.parseBlocks(playlist.rulesJson)
                    PlaylistRuleMode.FILTER_RULES      -> editRules = PlaylistRules.parseRules(playlist.rulesJson)
                }
                editMaxItems = playlist.maxItems.toString()
                editSortOrder = playlist.episodeSortOrder.takeIf { it != EpisodeSortOrder.MANUAL } ?: EpisodeSortOrder.PUB_DATE_DESC
                editAutoPlay = playlist.autoPlay
                editContinueOnComplete = playlist.continueOnComplete
                editOnEmptyAction = playlist.onEmptyAction
                editSpeed = playlist.playbackSpeedOverride
                storedEdits = edits()
            }
        }
    }

    // ── Editor actions ────────────────────────────────────────────────────────

    fun onNameChange(value: String) { editName = value }
    fun onMaxItemsChange(value: String) { editMaxItems = value }
    fun onSortOrderChange(value: EpisodeSortOrder) { editSortOrder = value }
    fun onAutoPlayChange(value: Boolean) { editAutoPlay = value }
    fun onContinueOnCompleteChange(value: Boolean) { editContinueOnComplete = value }
    fun onSpeedChange(value: Float?) { editSpeed = value }
    fun onOnEmptyActionChange(value: OnEmptyAction) { editOnEmptyAction = value }

    /** Toggle between Standard (SEQUENTIAL_BLOCKS) and Advanced (FILTER_RULES). */
    fun toggleMode() {
        editMode = if (editMode == PlaylistRuleMode.SEQUENTIAL_BLOCKS)
            PlaylistRuleMode.FILTER_RULES
        else
            PlaylistRuleMode.SEQUENTIAL_BLOCKS
    }

    // ── Sequential Blocks editing ─────────────────────────────────────────────

    fun addBlock() {
        editBlocks = editBlocks + SmartPlaylistBlock(
            count = 5,
            source = BlockSource.ALL_FEEDS,
            order = BlockEpisodeOrder.NEWEST
        )
    }

    fun removeBlock(index: Int) {
        val block = editBlocks[index]
        editBlocks = editBlocks.toMutableList().apply { removeAt(index) }
        UndoMessages.show("Block removed") { editBlocks = editBlocks.toMutableList().apply { add(index.coerceAtMost(size), block) } }
    }

    fun updateBlock(index: Int, block: SmartPlaylistBlock) {
        editBlocks = editBlocks.toMutableList().apply { set(index, block) }
    }

    // ── Filter Rules editing ──────────────────────────────────────────────────

    fun addRule() {
        editRules = editRules + SmartPlaylistRule(
            field = RuleField.PLAY_STATE,
            operator = RuleOperator.IS,
            value = "NEW",
            logicalConnector = LogicalConnector.AND
        )
    }

    fun removeRule(index: Int) {
        val rule = editRules[index]
        editRules = editRules.toMutableList().apply { removeAt(index) }
        UndoMessages.show("Rule removed") { editRules = editRules.toMutableList().apply { add(index.coerceAtMost(size), rule) } }
    }

    fun updateRule(index: Int, rule: SmartPlaylistRule) {
        editRules = editRules.toMutableList().apply { set(index, rule) }
    }

    // ── Save ──────────────────────────────────────────────────────────────────

    private val _saved = MutableSharedFlow<Unit>()

    /** Emits after every save. */
    val saved: SharedFlow<Unit> = _saved.asSharedFlow()

    fun savePlaylist() {
        viewModelScope.launch {
            val playlist = playlistRepository.getPlaylistById(playlistId) ?: return@launch
            val saving = edits()
            if (playlist.isDefault) {   // the editor shows nothing else for My Episodes
                playlistRepository.updatePlaylist(
                    playlist.copy(continueOnComplete = editContinueOnComplete, playbackSpeedOverride = editSpeed)
                )
                storedEdits = saving
                _saved.emit(Unit)
                return@launch
            }
            val rulesJson = when (editMode) {
                PlaylistRuleMode.SEQUENTIAL_BLOCKS -> gson.toJson(editBlocks)
                PlaylistRuleMode.FILTER_RULES -> gson.toJson(editRules)
            }
            playlistRepository.updatePlaylist(
                playlist.copy(
                    name = editName.ifBlank { playlist.name },
                    ruleMode = editMode,
                    rulesJson = rulesJson,
                    maxItems = editMaxItems.toIntOrNull() ?: 0,
                    episodeSortOrder = editSortOrder,
                    autoPlay = editAutoPlay,
                    continueOnComplete = editContinueOnComplete,
                    onEmptyAction = editOnEmptyAction,
                    playbackSpeedOverride = editSpeed
                )
            )
            storedEdits = saving
            _saved.emit(Unit)
        }
    }
}
