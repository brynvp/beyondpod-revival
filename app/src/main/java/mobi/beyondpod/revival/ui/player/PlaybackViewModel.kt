package mobi.beyondpod.revival.ui.player

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import mobi.beyondpod.revival.data.local.dao.QueueSnapshotDao
import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.data.repository.EpisodeRepository
import mobi.beyondpod.revival.data.settings.AppSettings
import mobi.beyondpod.revival.service.PlaybackService
import mobi.beyondpod.revival.service.PlaybackSpeedPolicy
import javax.inject.Inject

/**
 * Exposes current playback state for both [MiniPlayer] and [PlayerScreen].
 *
 * Connects to [PlaybackService] via [MediaController] once. Registers a [Player.Listener]
 * to push real-time state updates. Gracefully no-ops if the service is not running.
 *
 * Position polling runs every 500 ms while playing to keep the scrubber smooth.
 */
@HiltViewModel
class PlaybackViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dataStore: DataStore<Preferences>,
    private val episodeRepository: EpisodeRepository,
    private val queueSnapshotDao: QueueSnapshotDao
) : ViewModel() {

    // ── Core playback state (MiniPlayer) ──────────────────────────────────────

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying

    private val _hasActiveEpisode = MutableStateFlow(false)
    val hasActiveEpisode: StateFlow<Boolean> = _hasActiveEpisode

    private val _currentTitle = MutableStateFlow<String?>(null)
    val currentTitle: StateFlow<String?> = _currentTitle

    private val _currentArtist = MutableStateFlow<String?>(null)
    val currentArtist: StateFlow<String?> = _currentArtist

    private val _artworkUri = MutableStateFlow<Uri?>(null)
    val artworkUri: StateFlow<Uri?> = _artworkUri

    // ── Extended state (PlayerScreen) ─────────────────────────────────────────

    private val _currentPosition = MutableStateFlow(0L)
    val currentPosition: StateFlow<Long> = _currentPosition

    private val _duration = MutableStateFlow(0L)
    val duration: StateFlow<Long> = _duration

    private val _currentEpisodeId = MutableStateFlow<Long?>(-1L)
    val currentEpisodeId: StateFlow<Long?> = _currentEpisodeId

    /** The episode that is loaded, as it is in the database now. Null when its feed was removed. */
    val currentEpisode: StateFlow<EpisodeEntity?> = _currentEpisodeId
        .flatMapLatest { id -> if (id == null) flowOf(null) else episodeRepository.getEpisodeFlow(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _episodeDescription = MutableStateFlow("")
    val episodeDescription: StateFlow<String> = _episodeDescription

    private val _episodePubDate = MutableStateFlow<Long?>(null)
    val episodePubDate: StateFlow<Long?> = _episodePubDate

    private val _playbackSpeed = MutableStateFlow(1f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed

    private val _sleepTimerRemainingMs = MutableStateFlow(0L)
    val sleepTimerRemainingMs: StateFlow<Long> = _sleepTimerRemainingMs

    // ── Queue navigation state ─────────────────────────────────────────────────

    /** 0-based index of the currently playing item in the active queue snapshot. -1 if not in queue. */
    private val _queueIndex = MutableStateFlow(-1)
    val queueIndex: StateFlow<Int> = _queueIndex

    /** Total number of items in the active queue snapshot. 0 if no active queue. */
    private val _queueSize = MutableStateFlow(0)
    val queueSize: StateFlow<Int> = _queueSize

    /** True if there is a previous episode in the queue to skip back to. */
    private val _hasPrev = MutableStateFlow(false)
    val hasPrev: StateFlow<Boolean> = _hasPrev

    /** True if there is a next episode in the queue to skip forward to. */
    private val _hasNext = MutableStateFlow(false)
    val hasNext: StateFlow<Boolean> = _hasNext

    // ── Internal ──────────────────────────────────────────────────────────────

    private var controller: MediaController? = null
    private var positionPollingJob: Job? = null
    private var sleepTimerCountdownJob: Job? = null

    init {
        connectController()

        // Observe the active queue snapshot so prev/next/position state stays current.
        // flatMapLatest ensures we drop the old items flow when the snapshot changes.
        viewModelScope.launch {
            queueSnapshotDao.getActiveSnapshot()
                .flatMapLatest { snapshot ->
                    if (snapshot == null) {
                        flowOf(Triple(-1, 0, -1))   // no active queue
                    } else {
                        queueSnapshotDao.getSnapshotItems(snapshot.id)
                            .map { items -> Triple(snapshot.currentItemIndex, items.size, snapshot.id) }
                    }
                }
                .collect { (index, size, _) ->
                    _queueIndex.value = index
                    _queueSize.value  = size
                    _hasPrev.value    = index > 0
                    _hasNext.value    = size > 0 && index < size - 1
                }
        }
    }

    private fun connectController() {
        val token = SessionToken(
            context,
            ComponentName(context, PlaybackService::class.java)
        )
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener(
            {
                runCatching {
                    val mc = future.get()
                    controller = mc
                    syncState(mc)
                    if (mc.isPlaying) startPositionPolling()   // it was playing before the app connected
                    mc.addListener(object : Player.Listener {
                        override fun onIsPlayingChanged(isPlaying: Boolean) {
                            syncState(mc)
                            if (isPlaying) startPositionPolling() else stopPositionPolling()
                        }

                        override fun onMediaItemTransition(item: MediaItem?, reason: Int) = syncState(mc)

                        override fun onPlaybackStateChanged(state: Int) = syncState(mc)

                        override fun onPlaybackParametersChanged(params: PlaybackParameters) {
                            _playbackSpeed.value = params.speed
                        }
                    })
                }
                // If service is not running the Future.get() throws — expected; stay empty.
            },
            ContextCompat.getMainExecutor(context)
        )
    }

    private fun syncState(mc: MediaController) {
        val item = mc.currentMediaItem
        val episodeId = item?.mediaId?.toLongOrNull()
        if (episodeId != _currentEpisodeId.value) {
            _currentEpisodeId.value = episodeId
            fetchEpisodeDescription(episodeId)
        }
        _isPlaying.value = mc.isPlaying
        _hasActiveEpisode.value = item != null
        _currentTitle.value = item?.mediaMetadata?.title?.toString()
        _currentArtist.value = item?.mediaMetadata?.artist?.toString()
        _artworkUri.value = item?.mediaMetadata?.artworkUri
        _duration.value = mc.duration.coerceAtLeast(0L)
        _currentPosition.value = mc.currentPosition.coerceAtLeast(0L)
        _playbackSpeed.value = mc.playbackParameters.speed
    }

    private fun fetchEpisodeDescription(episodeId: Long?) {
        viewModelScope.launch {
            val episode = episodeId?.let { episodeRepository.getEpisodeById(it) }
            _episodeDescription.value = when {
                episode == null                        -> ""
                episode.htmlDescription.isNotBlank()  -> episode.htmlDescription
                else                                   -> episode.description
            }
            _episodePubDate.value = episode?.pubDate
        }
    }

    // ── Position polling ──────────────────────────────────────────────────────

    private fun startPositionPolling() {
        positionPollingJob?.cancel()
        positionPollingJob = viewModelScope.launch {
            while (isActive) {
                controller?.let {
                    _currentPosition.value = it.currentPosition.coerceAtLeast(0L)
                    _duration.value = it.duration.coerceAtLeast(0L)
                }
                delay(500L)
            }
        }
    }

    private fun stopPositionPolling() {
        positionPollingJob?.cancel()
        positionPollingJob = null
    }

    // ── Playback controls ─────────────────────────────────────────────────────

    fun toggleMyEpisodes() {
        val episodeId = currentEpisode.value?.id ?: return
        viewModelScope.launch { episodeRepository.toggleMyEpisodes(episodeId) }
    }

    fun togglePlayPause() {
        controller?.let { mc -> if (mc.isPlaying) mc.pause() else mc.play() }
    }

    fun skipForward() {
        controller?.seekForward()
    }

    fun seek(positionMs: Long) {
        controller?.seekTo(positionMs)
        _currentPosition.value = positionMs
    }

    fun rewind() {
        viewModelScope.launch {
            val skipSec = dataStore.data.map { it[AppSettings.SKIP_BACK_SECONDS] ?: 10 }.first()
            val pos = ((controller?.currentPosition ?: 0L) - skipSec * 1000L).coerceAtLeast(0L)
            controller?.seekTo(pos)
            _currentPosition.value = pos
        }
    }

    fun fastForward() {
        viewModelScope.launch {
            val skipSec = dataStore.data.map { it[AppSettings.SKIP_FORWARD_SECONDS] ?: 30 }.first()
            val pos = (controller?.currentPosition ?: 0L) + skipSec * 1000L
            controller?.seekTo(pos)
            _currentPosition.value = pos
        }
    }

    /** Plays at [speed] and stores it where the current speed is set: the playlist, the feed or the global setting. */
    fun setPlaybackSpeed(speed: Float) {
        controller?.setPlaybackParameters(PlaybackParameters(speed))
        _playbackSpeed.value = speed
    }

    fun skipToNext() {
        context.startService(
            Intent(context, PlaybackService::class.java).apply {
                action = PlaybackService.ACTION_NEXT_EPISODE
            }
        )
    }

    fun skipToPrev() {
        context.startService(
            Intent(context, PlaybackService::class.java).apply {
                action = PlaybackService.ACTION_PREV_EPISODE
            }
        )
    }

    fun cyclePlaybackSpeed() = setPlaybackSpeed(PlaybackSpeedPolicy.nextOnButton(_playbackSpeed.value))

    // ── Sleep timer ───────────────────────────────────────────────────────────

    fun setSleepTimer(durationMs: Long) {
        context.startService(
            Intent(context, PlaybackService::class.java).apply {
                action = PlaybackService.ACTION_SET_SLEEP_TIMER
                putExtra(PlaybackService.EXTRA_SLEEP_DURATION_MS, durationMs)
            }
        )
        startSleepCountdown(durationMs)
    }

    fun cancelSleepTimer() {
        context.startService(
            Intent(context, PlaybackService::class.java).apply {
                action = PlaybackService.ACTION_CANCEL_SLEEP_TIMER
            }
        )
        sleepTimerCountdownJob?.cancel()
        _sleepTimerRemainingMs.value = 0L
    }

    /**
     * Stop playback completely and clear all player state.
     * Sends ACTION_STOP_PLAYBACK to PlaybackService, which calls stopForeground + stopSelf.
     * The MiniPlayer will slide out automatically once hasActiveEpisode → false.
     */
    fun stopPlayback() {
        context.startService(
            Intent(context, PlaybackService::class.java).apply {
                action = PlaybackService.ACTION_STOP_PLAYBACK
            }
        )
        // Cancel local sleep timer countdown if running — service is stopping anyway.
        sleepTimerCountdownJob?.cancel()
        _sleepTimerRemainingMs.value = 0L
    }

    private fun startSleepCountdown(durationMs: Long) {
        sleepTimerCountdownJob?.cancel()
        val endTime = System.currentTimeMillis() + durationMs
        sleepTimerCountdownJob = viewModelScope.launch {
            while (isActive) {
                val remaining = endTime - System.currentTimeMillis()
                if (remaining <= 0L) {
                    _sleepTimerRemainingMs.value = 0L
                    break
                }
                _sleepTimerRemainingMs.value = remaining
                delay(1_000L)
            }
        }
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    override fun onCleared() {
        stopPositionPolling()
        sleepTimerCountdownJob?.cancel()
        controller?.release()
        super.onCleared()
    }
}
