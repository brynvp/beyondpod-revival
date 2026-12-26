package com.wittrplayer.app.ui.player

import androidx.media3.common.util.Util
import android.content.ComponentName
import android.content.Context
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import com.google.common.util.concurrent.ListenableFuture
import com.wittrplayer.app.data.parser.HtmlText
import com.wittrplayer.app.data.local.dao.QueueSnapshotDao
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.repository.EpisodeRepository
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.MiniPlayerSize
import com.wittrplayer.app.data.settings.miniPlayerSize
import com.wittrplayer.app.data.settings.isMiniPlayerFloating
import com.wittrplayer.app.ui.components.UndoMessages
import com.wittrplayer.app.service.MobileDataPrompts
import com.wittrplayer.app.data.settings.ListArtwork
import com.wittrplayer.app.data.settings.myEpisodesArtwork
import com.wittrplayer.app.service.PlaybackService
import com.wittrplayer.app.service.PlaybackSpeedPolicy
import javax.inject.Inject
import android.os.SystemClock
import com.wittrplayer.app.service.PlaybackStateHolder
import com.wittrplayer.app.service.SleepTimer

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

    /** Which picture My Episodes and Up next show. */
    val listArtwork: StateFlow<ListArtwork> = dataStore.data.map { it.myEpisodesArtwork }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ListArtwork.PODCAST)

    val miniPlayerSize: StateFlow<MiniPlayerSize> = dataStore.data.map { it.miniPlayerSize }
        .stateIn(viewModelScope, SharingStarted.Eagerly, MiniPlayerSize.LARGE)   // known before the first episode shows the mini player

    /** The look of the mini player: a card over the bottom of the screen, or else the bar below it. */
    val isMiniPlayerFloating: StateFlow<Boolean> = dataStore.data.map { it.isMiniPlayerFloating }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    // ── Extended state (PlayerScreen) ─────────────────────────────────────────

    /** The user's own amounts, in seconds, for the numbers on the two skip buttons. */
    val skipBackSeconds: StateFlow<Int> = dataStore.data.map { it[AppSettings.SKIP_BACK_SECONDS] ?: 10 }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 10)
    val skipForwardSeconds: StateFlow<Int> = dataStore.data.map { it[AppSettings.SKIP_FORWARD_SECONDS] ?: 30 }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 30)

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

    val isVideoWithoutPicture: StateFlow<Boolean> = PlaybackStateHolder.isVideoWithoutPicture

    val sleepTimer: StateFlow<SleepTimer> = PlaybackStateHolder.sleepTimer

    /** What is left of a sleep timer with a duration, else 0. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val sleepTimerRemainingMs: StateFlow<Long> = sleepTimer.transformLatest { timer ->
        while (timer is SleepTimer.At) {
            emit(timer.remaining(SystemClock.elapsedRealtime()))
            delay(1_000L)
        }
        emit(0L)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    // ── Queue navigation state ─────────────────────────────────────────────────

    /** True if there is a previous episode in the queue to skip back to. */
    private val _hasPrev = MutableStateFlow(false)
    val hasPrev: StateFlow<Boolean> = _hasPrev

    /** True if there is a next episode in the queue to skip forward to. */
    private val _hasNext = MutableStateFlow(false)
    val hasNext: StateFlow<Boolean> = _hasNext

    /** The episode that follows in the queue, or null. */
    private val _nextTitle = MutableStateFlow<String?>(null)
    val nextTitle: StateFlow<String?> = _nextTitle

    // ── Internal ──────────────────────────────────────────────────────────────

    private var controller: MediaController? = null
    /** The connection to the player, also while it is still being made. */
    private var connection: ListenableFuture<MediaController>? = null
    private var positionPollingJob: Job? = null

    init {
        connectController()

        // Observe the active queue snapshot so prev/next/position state stays current.
        // flatMapLatest ensures we drop the old items flow when the snapshot changes.
        viewModelScope.launch {
            queueSnapshotDao.getActiveSnapshot()
                .flatMapLatest { snapshot ->
                    if (snapshot == null) flowOf(-1 to emptyList())
                    else queueSnapshotDao.getSnapshotItems(snapshot.id).map { snapshot.currentItemIndex to it }
                }
                .collect { (index, items) ->
                    _hasPrev.value   = index > 0
                    _hasNext.value   = index + 1 in items.indices
                    _nextTitle.value = items.getOrNull(index + 1)?.episodeTitleSnapshot
                }
        }
    }

    private fun connectController() {
        val token = SessionToken(
            context,
            ComponentName(context, PlaybackService::class.java)
        )
        val future = MediaController.Builder(context, token).buildAsync()
        connection = future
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
        closed?.let { message ->
            // Something plays again, from wherever: there is nothing left to undo, and the offer goes
            if (item == null) closedPlayerIsGone = true
            else if (closedPlayerIsGone) {
                closed = null
                UndoMessages.removal.compareAndSet(message, null)
            }
        }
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
                episode.htmlDescription.isNotBlank()  -> HtmlText.plain(episode.htmlDescription)
                else                                   -> HtmlText.plain(episode.description)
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

    fun togglePlayPause() {
        // By what the player is asked to do: a stream that is still loading can be paused too
        controller?.let { mc -> if (Util.shouldShowPlayButton(mc)) mc.play() else mc.pause() }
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
        context.startService(PlaybackService.intent(context, PlaybackService.ACTION_NEXT_EPISODE))
    }

    fun skipToPrev() {
        context.startService(PlaybackService.intent(context, PlaybackService.ACTION_PREV_EPISODE))
    }

    fun cyclePlaybackSpeed() = setPlaybackSpeed(PlaybackSpeedPolicy.nextOnButton(_playbackSpeed.value))

    // ── Sleep timer ───────────────────────────────────────────────────────────

    fun setSleepTimer(minutes: Int) {
        context.startService(
            PlaybackService.intent(context, PlaybackService.ACTION_SET_SLEEP_TIMER)
                .putExtra(PlaybackService.EXTRA_SLEEP_DURATION_MS, minutes * 60_000L)
        )
    }

    fun sleepAtEpisodeEnd() = send(PlaybackService.ACTION_SLEEP_AT_EPISODE_END)
    fun extendSleepTimer() = send(PlaybackService.ACTION_EXTEND_SLEEP_TIMER)
    fun cancelSleepTimer() = send(PlaybackService.ACTION_CANCEL_SLEEP_TIMER)

    private fun send(action: String) {
        context.startService(PlaybackService.intent(context, action))
    }

    /**
     * Stop playback completely and clear all player state.
     * Sends ACTION_STOP_PLAYBACK to PlaybackService, which calls stopForeground + stopSelf.
     * The MiniPlayer will slide out automatically once hasActiveEpisode → false.
     */
    private fun stopPlayback() {
        context.startService(PlaybackService.intent(context, PlaybackService.ACTION_STOP_PLAYBACK))
    }

    /** The offer to undo the last [closePlayer], while it shows. */
    private var closed: UndoMessages.Removal? = null
    /** The player of [closed] is gone, so an episode that is loaded from now on is a new start. */
    private var closedPlayerIsGone = false

    /**
     * Closes the player (§7.6): a swipe to the left on the mini player, its "Close player" for a screen reader, and "Stop playback" in the
     * menu of the full player. Playback pauses, the position is saved, the notification goes and both players hide. Up next stays. "Undo"
     * brings the episode back where it was: playing if it played, paused if it was paused. Anything that plays brings the player back
     * too, and takes the offer away.
     */
    fun closePlayer() {
        val episodeId = _currentEpisodeId.value?.takeIf { it > 0 && _hasActiveEpisode.value }
        // By what the player was asked to do: a stream that was still loading plays again as well
        val wasPlaying = controller?.let { !Util.shouldShowPlayButton(it) } ?: false
        val mobileAllowed = episodeId != null && MobileDataPrompts.isStreamAllowed(episodeId)   // stopping forgets it
        stopPlayback()
        if (episodeId == null) return
        closedPlayerIsGone = false
        UndoMessages.show(PLAYER_CLOSED) {
            PlaybackStateHolder.savingPosition?.join()   // the place to come back to
            if (!_hasActiveEpisode.value) context.startService(PlaybackService.reopenIntent(context, episodeId, wasPlaying, mobileAllowed))
        }
        closed = UndoMessages.removal.value
    }

    companion object {
        const val PLAYER_CLOSED = "Player closed"
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    override fun onCleared() {
        stopPositionPolling()
        // Also right when the connection is still being made: it is then closed once it is there
        connection?.let { MediaController.releaseFuture(it) }
        super.onCleared()
    }
}
