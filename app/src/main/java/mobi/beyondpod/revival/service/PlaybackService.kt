package mobi.beyondpod.revival.service

import android.app.PendingIntent
import android.content.Intent
import android.util.Log
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.media3.cast.CastPlayer
import androidx.media3.cast.SessionAvailabilityListener
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.android.gms.cast.framework.CastContext
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import mobi.beyondpod.revival.data.local.dao.EpisodeDao
import mobi.beyondpod.revival.data.local.dao.QueueSnapshotDao
import mobi.beyondpod.revival.data.local.entity.QueueSnapshotEntity
import mobi.beyondpod.revival.data.local.entity.QueueSnapshotItemEntity
import mobi.beyondpod.revival.data.network.NetworkPolicy
import mobi.beyondpod.revival.data.network.currentConnection
import mobi.beyondpod.revival.data.repository.EpisodeRepository
import mobi.beyondpod.revival.data.repository.FeedRepository
import mobi.beyondpod.revival.data.settings.AppSettings
import mobi.beyondpod.revival.data.settings.streamOnWifiOnly
import mobi.beyondpod.revival.widget.PlaybackWidgetState
import javax.inject.Inject

private const val TAG = "BP.Playback"

/**
 * Background playback service. Extends [MediaSessionService] to provide:
 * - Background playback via foreground service
 * - Lock screen + notification controls (Media3 DefaultMediaNotificationProvider)
 * - Android Auto / Bluetooth AVRCP (via MediaSession)
 * - Audio focus (ExoPlayer built-in, setHandleAudioBecomingNoisy)
 * - LoudnessEnhancer volume boost (NEVER player.volume > 1.0f — §7.6 rule)
 * - Sleep timer (coroutine-based countdown)
 * - Position saved every 5 s + on every pause (§9 spec)
 * - Chromecast via [CastPlayer] — drops in as a [Player] replacement when a Cast session starts.
 *   Local file URIs cannot be cast; [switchToCast] refuses if the current source is a local file.
 *
 * Episode episodes are identified by their DB id stored as [MediaItem.mediaId].
 */
@AndroidEntryPoint
class PlaybackService : MediaSessionService() {

    @Inject lateinit var episodeRepository: EpisodeRepository
    @Inject lateinit var feedRepository: FeedRepository
    @Inject lateinit var dataStore: DataStore<Preferences>
    @Inject lateinit var queueSnapshotDao: QueueSnapshotDao
    @Inject lateinit var episodeDao: EpisodeDao
    @Inject lateinit var notificationManager: PlaybackNotificationManager

    private lateinit var exoPlayer: ExoPlayer
    private var castPlayer: CastPlayer? = null
    private lateinit var mediaSession: MediaSession
    private val volumeBoost = VolumeBoost()

    /** True while a Cast session is active and CastPlayer is the active player. */
    private var isCasting = false

    /** The [Player] currently backing [mediaSession] — either [exoPlayer] or [castPlayer]. */
    private val activePlayer: Player get() = if (isCasting) castPlayer!! else exoPlayer

    /** An error in one task is logged and leaves the service, and whatever is playing, running. */
    private val serviceScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main +
            CoroutineExceptionHandler { _, e -> Log.e(TAG, "Playback task failed", e) }
    )
    private var positionSaveJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var resumeJob: Job? = null

    /** DB id of the episode currently loaded in the player, or -1 if none. */
    private var currentEpisodeId: Long = -1L

    /**
     * The stream URL of the currently loaded episode (never a local file path).
     * Kept so [switchToCast] can hand off to CastPlayer without re-querying the DB.
     */
    private var currentStreamUrl: String? = null

    /** What the session controls for [player]. "Next" and "previous" move through the queue, see [SessionPlayer]. */
    private fun sessionPlayer(player: Player) = SessionPlayer(
        player,
        onNext     = { serviceScope.launch { navigateNextEpisode() } },
        onPrevious = { serviceScope.launch { navigatePrevEpisode() } },
        onPlay     = ::resume,
        onPause    = ::pause
    )

    companion object {
        const val ACTION_SET_SLEEP_TIMER    = "mobi.beyondpod.revival.SET_SLEEP_TIMER"
        const val ACTION_CANCEL_SLEEP_TIMER = "mobi.beyondpod.revival.CANCEL_SLEEP_TIMER"
        const val EXTRA_SLEEP_DURATION_MS   = "sleep_duration_ms"
        /** Use this key when building MediaItems: set mediaId = episodeId.toString() */
        const val MEDIA_ID_KEY              = "episode_id"

        // Widget control actions (received from PlayerWidgetProvider button taps)
        const val ACTION_TOGGLE_PLAYBACK = "mobi.beyondpod.revival.TOGGLE_PLAYBACK"
        const val ACTION_SKIP_BACK       = "mobi.beyondpod.revival.SKIP_BACK"
        const val ACTION_SKIP_FORWARD    = "mobi.beyondpod.revival.SKIP_FORWARD"

        /** Stop playback and clear state. Used by DeleteFeedUseCase (G12) when unsubscribing
         *  a feed whose episode is currently playing. */
        const val ACTION_STOP_PLAYBACK   = "mobi.beyondpod.revival.STOP_PLAYBACK"

        // Settings-aware rewind / fast-forward (reads SKIP_BACK_SECONDS / SKIP_FORWARD_SECONDS)
        const val ACTION_REWIND          = "mobi.beyondpod.revival.REWIND"
        const val ACTION_FAST_FORWARD    = "mobi.beyondpod.revival.FAST_FORWARD"

        /** Skip to the previous episode in the active queue snapshot.
         *  If playback position > 5 s, restarts the current episode first (double-tap = prev). */
        const val ACTION_PREV_EPISODE = "mobi.beyondpod.revival.PREV_EPISODE"

        /** Skip to the next episode in the active queue snapshot. */
        const val ACTION_NEXT_EPISODE = "mobi.beyondpod.revival.NEXT_EPISODE"

        /** Load and play a single episode. Required extra: [EXTRA_EPISODE_ID]. */
        const val ACTION_PLAY_EPISODE  = "mobi.beyondpod.revival.PLAY_EPISODE"
        const val EXTRA_EPISODE_ID     = "episode_id"
        /** The user agreed to stream this episode over mobile data. */
        private const val EXTRA_MOBILE_ALLOWED = "mobile_allowed"
        /** Play the episode at this position of the active queue, instead of building a new queue from its feed. */
        private const val EXTRA_QUEUE_INDEX    = "queue_index"
        /** Make these episodes the queue, in this order, instead of building one from the episode's feed. */
        private const val EXTRA_NEW_QUEUE      = "new_queue"
        /** Continue the paused episode, without changing the queue. */
        private const val EXTRA_RESUME         = "resume"

        /** Convenience — build and fire the play-episode intent. */
        fun playEpisodeIntent(context: android.content.Context, episodeId: Long): Intent =
            Intent(context, PlaybackService::class.java).apply {
                action = ACTION_PLAY_EPISODE
                putExtra(EXTRA_EPISODE_ID, episodeId)
            }

        /** Plays the episode at [queueIndex] of the active queue. The queue itself does not change. */
        fun playQueueItemIntent(context: android.content.Context, episodeId: Long, queueIndex: Int): Intent =
            playEpisodeIntent(context, episodeId).putExtra(EXTRA_QUEUE_INDEX, queueIndex)

        /** Makes [episodeIds] the new queue, in the order given, and plays the first one. Must not be empty. */
        fun playAllIntent(context: android.content.Context, episodeIds: List<Long>): Intent =
            playEpisodeIntent(context, episodeIds.first()).apply {
                putExtra(EXTRA_NEW_QUEUE, episodeIds.toLongArray())
            }

        /** Plays [blocked] after the user allowed mobile data for it. */
        fun streamAnywayIntent(context: android.content.Context, blocked: BlockedStream): Intent =
            playEpisodeIntent(context, blocked.episodeId).apply {
                putExtra(EXTRA_MOBILE_ALLOWED, true)
                blocked.queueIndex?.let { putExtra(EXTRA_QUEUE_INDEX, it) }
                blocked.newQueue?.let { putExtra(EXTRA_NEW_QUEUE, it.toLongArray()) }
                putExtra(EXTRA_RESUME, blocked.resume)
            }
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    override fun onCreate() {
        super.onCreate()

        // Read headphone-unplug preference synchronously at service start.
        // DataStore is backed by a local file so this read is fast enough for onCreate.
        var pauseOnUnplug = true
        var skipSilence = false
        logErrors(TAG, "Reading the playback settings") {
            val prefs = runBlocking { dataStore.data.first() }
            pauseOnUnplug = prefs[AppSettings.PAUSE_ON_HEADPHONE_UNPLUG] ?: true
            skipSilence = prefs[AppSettings.SKIP_SILENCE] ?: false
        }

        exoPlayer = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                /* handleAudioFocus= */ true
            )
            .setHandleAudioBecomingNoisy(pauseOnUnplug)
            .build()
            .also { player ->
                player.addListener(playerListener)
                player.skipSilenceEnabled = skipSilence
            }

        // CastContext may be unavailable on devices without Play Services (e.g. emulators without GMS).
        // Wrap in try/catch so the app continues to work in that environment.
        try {
            val castContext = CastContext.getSharedInstance(this)
            castPlayer = CastPlayer(castContext).also { cp ->
                cp.addListener(playerListener)
                cp.setSessionAvailabilityListener(castSessionListener)
            }
        } catch (e: Exception) {
            // Play Services not available — Cast silently disabled
            castPlayer = null
        }

        val sessionActivity = packageManager
            .getLaunchIntentForPackage(packageName)
            ?.let { PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE) }

        mediaSession = MediaSession.Builder(this, sessionPlayer(exoPlayer))
            .apply { sessionActivity?.let { setSessionActivity(it) } }
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = mediaSession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        logErrors(TAG, "Action ${intent?.action}") { handleAction(intent) }
        return START_STICKY
    }

    private fun handleAction(intent: Intent?) {
        when (intent?.action) {
            ACTION_SET_SLEEP_TIMER -> {
                val ms = intent.getLongExtra(EXTRA_SLEEP_DURATION_MS, -1L)
                if (ms > 0) startSleepTimer(ms)
            }
            ACTION_CANCEL_SLEEP_TIMER -> cancelSleepTimer()
            ACTION_TOGGLE_PLAYBACK -> if (activePlayer.isPlaying) pause() else resume()
            ACTION_SKIP_BACK       -> activePlayer.seekTo((activePlayer.currentPosition - 10_000L).coerceAtLeast(0))
            ACTION_SKIP_FORWARD    -> activePlayer.seekTo(activePlayer.currentPosition + 30_000L)
            ACTION_REWIND          -> serviceScope.launch {
                val skipSec = dataStore.data.first()[AppSettings.SKIP_BACK_SECONDS] ?: 10
                activePlayer.seekTo((activePlayer.currentPosition - skipSec * 1000L).coerceAtLeast(0))
            }
            ACTION_FAST_FORWARD    -> serviceScope.launch {
                val skipSec = dataStore.data.first()[AppSettings.SKIP_FORWARD_SECONDS] ?: 30
                activePlayer.seekTo(activePlayer.currentPosition + skipSec * 1000L)
            }
            ACTION_PREV_EPISODE    -> serviceScope.launch { navigatePrevEpisode() }
            ACTION_NEXT_EPISODE    -> serviceScope.launch { navigateNextEpisode() }
            ACTION_PLAY_EPISODE    -> {
                val episodeId = intent.getLongExtra(EXTRA_EPISODE_ID, -1L)
                val isResume  = intent.getBooleanExtra(EXTRA_RESUME, false)
                if (isResume && exoPlayer.currentMediaItem?.mediaId == episodeId.toString()) {
                    resume(mobileAllowed = intent.getBooleanExtra(EXTRA_MOBILE_ALLOWED, false))
                } else if (episodeId > 0) {
                    val queueIndex = intent.getIntExtra(EXTRA_QUEUE_INDEX, -1).takeIf { it >= 0 }
                    val newQueue   = intent.getLongArrayExtra(EXTRA_NEW_QUEUE)?.toList()
                    // Without a queue or a position in it, build a feed-ordered snapshot so prev/next
                    // navigate within this feed chronologically (older ← ⏮ playing ⏭ → newer).
                    loadAndPlay(
                        episodeId, queueIndex,
                        newQueue       = newQueue,
                        buildFeedQueue = queueIndex == null && newQueue == null && !isResume,
                        mobileAllowed  = intent.getBooleanExtra(EXTRA_MOBILE_ALLOWED, false)
                    )
                }
            }
            ACTION_STOP_PLAYBACK  -> {
                // Called by FeedRepositoryImpl (G12) when unsubscribing a feed whose episode
                // is currently playing. Stop the player, clear all tracking state, and tear
                // down the foreground service so the media notification disappears immediately.
                resumeJob?.cancel()
                activePlayer.stop()
                currentEpisodeId = -1L
                currentStreamUrl = null
                PlaybackStateHolder.currentlyPlayingEpisodeId = -1L
                stopPositionSaving()
                @Suppress("DEPRECATION")
                stopForeground(true)   // removes notification immediately (pre-API-33 form, min SDK 26)
                stopSelf()
            }
        }
    }

    override fun onDestroy() {
        PlaybackStateHolder.currentlyPlayingEpisodeId = -1L
        serviceScope.cancel()
        volumeBoost.release()
        mediaSession.release()
        exoPlayer.removeListener(playerListener)
        exoPlayer.release()
        castPlayer?.setSessionAvailabilityListener(null)
        castPlayer?.removeListener(playerListener)
        castPlayer?.release()
        super.onDestroy()
    }

    // ── Single episode playback ───────────────────────────────────────────────

    /**
     * Look up [episodeId] in the DB, resolve the playback URI, and start playing.
     *
     * Resilience fallback chain (QE1 — FEED_DOWNLOAD_AUDIT):
     *   1. Live DB lookup → happy path (episode row exists)
     *   2. Episode row gone (feed unsubscribed) → try [QueueSnapshotItemEntity.localFilePathSnapshot]
     *   3. File snapshot missing → try [QueueSnapshotItemEntity.episodeUrlSnapshot]
     *   4. All fallbacks exhausted → abandon silently (snackbar wired when notification system added)
     *
     * Mobile data guard (Q11): with "Stream on Wi-Fi only" on, an episode without a local file is not played
     * over a metered connection until the user agrees ([reportBlocked]). Nothing else changes in that case:
     * the queue and whatever was playing stay as they are.
     *
     * If a Cast session is active **and** the episode has a stream URL (not local-only),
     * playback is routed to [castPlayer]; otherwise [exoPlayer] is used. Local files cannot
     * be cast — Chromecast requires a publicly reachable HTTP URL.
     *
     * @param queueIndex     the episode's position in the active queue; the queue moves there once it can play
     * @param newQueue       replace the active queue with these episodes once it can play
     * @param buildFeedQueue replace the active queue with the episode's feed once it can play
     */
    private fun loadAndPlay(
        episodeId: Long,
        queueIndex: Int? = null,
        newQueue: List<Long>? = null,
        buildFeedQueue: Boolean = false,
        mobileAllowed: Boolean = false
    ) {
        resumeJob?.cancel()
        serviceScope.launch {
            // Q9: claim this episode immediately so cleanup skips it even if the DB lookup below is slow.
            val previousClaim = PlaybackStateHolder.currentlyPlayingEpisodeId
            PlaybackStateHolder.currentlyPlayingEpisodeId = episodeId

            val episode = episodeRepository.getEpisodeById(episodeId)

            // QE1: episode row gone (e.g. feed was unsubscribed after queue was built).
            // Try the frozen snapshot fields as a resilience fallback.
            if (episode == null) {
                val snapshot = queueSnapshotDao.getActiveSnapshotOnce()
                val item = snapshot?.let { snap ->
                    queueSnapshotDao.getSnapshotItemsList(snap.id)
                        .find { it.episodeId == episodeId }
                }
                if (item != null) {
                    val fileUri = item.localFilePathSnapshot
                        ?.let { path -> File(path).takeIf { it.exists() }?.let { Uri.fromFile(it) } }
                    val streamUri = item.episodeUrlSnapshot
                        .takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
                    val playUri = fileUri ?: streamUri

                    if (playUri != null) {
                        val title = item.episodeTitleSnapshot.ifBlank { "Unknown episode" }
                        if (!mobileAllowed && mustAskToStream(playUri.toString())) {
                            PlaybackStateHolder.currentlyPlayingEpisodeId = previousClaim
                            reportBlocked(BlockedStream(episodeId, title, queueIndex))
                            return@launch
                        }
                        clearBlocked()
                        queueIndex?.let { moveQueueTo(it, episodeId) }
                        val meta = MediaMetadata.Builder()
                            .setTitle(title)
                            .setArtist(item.feedTitleSnapshot.ifBlank { null })
                            .build()
                        val exoItem = MediaItem.Builder()
                            .setMediaId(episodeId.toString())
                            .setUri(playUri)
                            .setMediaMetadata(meta)
                            .build()
                        currentEpisodeId = episodeId
                        currentStreamUrl = streamUri?.toString()
                        exoPlayer.setMediaItem(exoItem)
                        exoPlayer.prepare()
                        exoPlayer.play()
                        return@launch
                    }
                }
                // All fallbacks exhausted — release the claim and bail.
                // TODO: surface "File not available" snackbar once notification system lands (Task #11).
                PlaybackStateHolder.currentlyPlayingEpisodeId = -1L
                queueIndex?.let { moveQueueTo(it, episodeId) }   // so "next" gets past it
                return@launch
            }

            // Prefer the downloaded file, fall back to the stream. A Chromecast always fetches the stream
            // itself, over its own connection.
            val source = episode.localFilePath?.takeIf { File(it).exists() } ?: episode.url
            if (!isCasting && !mobileAllowed && mustAskToStream(source)) {
                PlaybackStateHolder.currentlyPlayingEpisodeId = previousClaim
                reportBlocked(BlockedStream(episodeId, episode.title, queueIndex, newQueue))
                return@launch
            }
            clearBlocked()
            newQueue?.let { episodeRepository.buildQueueSnapshot(null, it).getOrThrow() }
            if (buildFeedQueue) buildFeedQueueSnapshot(feedId = episode.feedId, startEpisodeId = episodeId)
            queueIndex?.let { moveQueueTo(it, episodeId) }

            val feed = feedRepository.getFeedById(episode.feedId)
            currentEpisodeId  = episodeId
            currentStreamUrl  = episode.url  // always the remote stream URL, never local path

            // Artwork: episode image preferred, fall back to feed image
            val artworkUriStr = episode.imageUrl ?: feed?.imageUrl

            val metadata = MediaMetadata.Builder()
                .setTitle(episode.title)
                .setArtist(feed?.title)
                .setArtworkUri(artworkUriStr?.let { Uri.parse(it) })
                .build()

            if (isCasting && currentStreamUrl != null) {
                // Cast path — stream URL only, local files cannot be served to Chromecast
                val castItem = MediaItem.Builder()
                    .setMediaId(episodeId.toString())
                    .setUri(currentStreamUrl!!)
                    .setMimeType(MimeTypes.AUDIO_MPEG)
                    .setMediaMetadata(metadata)
                    .build()
                castPlayer!!.setMediaItem(castItem)
                if (episode.playPosition > 0) castPlayer!!.seekTo(episode.playPosition)
                castPlayer!!.prepare()
                castPlayer!!.play()
            } else {
                // Local path
                val exoItem = MediaItem.Builder()
                    .setMediaId(episodeId.toString())
                    .setUri(source)
                    .setMediaMetadata(metadata)
                    .build()
                exoPlayer.setMediaItem(exoItem)
                if (episode.playPosition > 0) exoPlayer.seekTo(episode.playPosition)
                exoPlayer.prepare()
                // Resolve and apply volume boost: per-feed override → global setting → no boost.
                val boostLevel = resolveVolumeBoost(feed?.playbackVolumeBoost ?: 0)
                if (!isCasting) applyVolumeBoost(boostLevel)
                exoPlayer.play()
            }
        }
    }

    // ── Pause and resume ──────────────────────────────────────────────────────

    /**
     * Continues the loaded episode, for every play button: the app, headset, Bluetooth, notification and widget.
     * Like a new stream, a paused one asks first when "Stream on Wi-Fi only" is on and the connection is metered.
     * An episode that is already playing is never checked, so losing Wi-Fi does not interrupt it. The same goes
     * for a pause by the system, such as a phone call, after which ExoPlayer continues by itself.
     */
    private fun resume(mobileAllowed: Boolean = false): ListenableFuture<*> {
        resumeJob?.cancel()
        val alreadyPlaying = exoPlayer.playWhenReady &&
            (exoPlayer.playbackState == Player.STATE_READY || exoPlayer.playbackState == Player.STATE_BUFFERING)
        if (isCasting || alreadyPlaying) {
            if (activePlayer.playbackState == Player.STATE_IDLE) activePlayer.prepare()
            activePlayer.play()
            return Futures.immediateVoidFuture()
        }
        val item = exoPlayer.currentMediaItem ?: return Futures.immediateVoidFuture()
        val done = SettableFuture.create<Unit>()
        resumeJob = serviceScope.launch {
            val source = item.localConfiguration?.uri?.toString().orEmpty()
            if (!mobileAllowed && mustAskToStream(source)) {
                val episodeId = item.mediaId.toLong()
                reportBlocked(
                    BlockedStream(
                        episodeId, item.mediaMetadata.title?.toString().orEmpty(), queueCursorAt(episodeId), resume = true
                    )
                )
                return@launch
            }
            clearBlocked()
            if (exoPlayer.playbackState == Player.STATE_IDLE) exoPlayer.prepare()   // stopped by an error
            exoPlayer.play()
        }.also { job -> job.invokeOnCompletion { done.set(Unit) } }
        return done
    }

    private fun pause() {
        resumeJob?.cancel()
        activePlayer.pause()
    }

    /** Otherwise a finished episode starts again by itself, without asking, as soon as something seeks in it. */
    private fun pauseIfEnded() {
        if (exoPlayer.playbackState == Player.STATE_ENDED) exoPlayer.pause()
    }

    // ── Cast session management ───────────────────────────────────────────────

    /**
     * Called by [castSessionListener] when a Cast session becomes available.
     * Saves the current ExoPlayer position, pauses it, then hands the stream off to CastPlayer.
     * If the current source is a local file (no stream URL available), casting is skipped.
     */
    private fun switchToCast() {
        val streamUrl = currentStreamUrl
        if (streamUrl == null) return  // nothing playing yet — Cast will handle next loadAndPlay

        val position = exoPlayer.currentPosition
        exoPlayer.pause()
        isCasting = true

        // Update MediaSession to use CastPlayer
        mediaSession.player = sessionPlayer(castPlayer!!)

        serviceScope.launch {
            val episode = if (currentEpisodeId > 0) episodeRepository.getEpisodeById(currentEpisodeId) else null
            val feed    = if (episode != null) feedRepository.getFeedById(episode.feedId) else null
            val artworkUriStr = episode?.imageUrl ?: feed?.imageUrl

            val metadata = MediaMetadata.Builder()
                .setTitle(episode?.title)
                .setArtist(feed?.title)
                .setArtworkUri(artworkUriStr?.let { Uri.parse(it) })
                .build()

            val castItem = MediaItem.Builder()
                .setMediaId(currentEpisodeId.toString())
                .setUri(streamUrl)
                .setMimeType(MimeTypes.AUDIO_MPEG)
                .setMediaMetadata(metadata)
                .build()

            castPlayer!!.setMediaItem(castItem)
            castPlayer!!.seekTo(position)
            castPlayer!!.prepare()
            castPlayer!!.play()
        }
    }

    /**
     * Called by [castSessionListener] when the Cast session ends or is suspended.
     * Saves the CastPlayer position and resumes ExoPlayer from there.
     */
    private fun switchToLocal() {
        val position = castPlayer?.currentPosition ?: 0L
        castPlayer?.stop()
        isCasting = false

        // Update MediaSession to use ExoPlayer
        mediaSession.player = sessionPlayer(exoPlayer)

        val episodeId = currentEpisodeId
        if (episodeId < 0) return

        serviceScope.launch {
            val episode = episodeRepository.getEpisodeById(episodeId) ?: return@launch
            val feed    = feedRepository.getFeedById(episode.feedId)
            val artworkUriStr = episode.imageUrl ?: feed?.imageUrl

            val metadata = MediaMetadata.Builder()
                .setTitle(episode.title)
                .setArtist(feed?.title)
                .setArtworkUri(artworkUriStr?.let { Uri.parse(it) })
                .build()

            // Resume with local file if available, otherwise stream
            val uri = episode.localFilePath
                ?.takeIf { File(it).exists() }
                ?: episode.url

            // The Chromecast used its own connection. Continuing here would use this phone's mobile data.
            if (mustAskToStream(uri)) {
                episodeRepository.savePlayPosition(episodeId, position)
                exoPlayer.clearMediaItems()   // still holds the episode at the position before casting
                PlaybackStateHolder.currentlyPlayingEpisodeId = -1L
                reportBlocked(BlockedStream(episodeId, episode.title, queueCursorAt(episodeId), resume = true))
                return@launch
            }

            val exoItem = MediaItem.Builder()
                .setMediaId(episodeId.toString())
                .setUri(uri)
                .setMediaMetadata(metadata)
                .build()

            exoPlayer.setMediaItem(exoItem)
            exoPlayer.seekTo(position)
            exoPlayer.prepare()
            exoPlayer.play()
        }
    }

    private val castSessionListener = object : SessionAvailabilityListener {
        override fun onCastSessionAvailable() = logErrors(TAG, "Switching to the Chromecast") { switchToCast() }
        override fun onCastSessionUnavailable() = logErrors(TAG, "Switching back to the phone") { switchToLocal() }
    }

    // ── Queue snapshot building ───────────────────────────────────────────────

    /**
     * Build a feed-ordered queue snapshot and position the cursor at [startEpisodeId].
     *
     * Episodes are ordered pubDate ASC (oldest = index 0, newest = index N) so that
     * the existing next=index+1 / prev=index-1 navigation gives chronological movement:
     *   ⏭ next → newer episode   ⏮ prev → older episode
     *
     * Called every time ACTION_PLAY_EPISODE is received so the snapshot always reflects
     * the feed the user is currently browsing. Replaces any previously active snapshot.
     *
     * @param feedId        Feed whose episodes populate the snapshot.
     * @param startEpisodeId Episode to position the cursor at (the one being played now).
     */
    private suspend fun buildFeedQueueSnapshot(feedId: Long, startEpisodeId: Long) {
        val feedTitle = feedRepository.getFeedById(feedId)?.title ?: ""
        val episodes  = episodeDao.getEpisodesForFeedListAsc(feedId)
        if (episodes.isEmpty()) return

        val items = episodes.mapIndexed { index, ep ->
            QueueSnapshotItemEntity(
                snapshotId            = 0L,   // assigned by replaceActiveSnapshot
                episodeId             = ep.id,
                position              = index,
                episodeTitleSnapshot  = ep.title,
                feedTitleSnapshot     = feedTitle,
                episodeUrlSnapshot    = ep.url,
                localFilePathSnapshot = ep.localFilePath
            )
        }

        val startIndex = items.indexOfFirst { it.episodeId == startEpisodeId }
            .coerceAtLeast(0)   // fallback to 0 if episode not found (shouldn't happen)

        val snapshot = QueueSnapshotEntity(
            isActive               = true,
            currentItemIndex       = startIndex,
            currentItemPositionMs  = 0L
        )
        queueSnapshotDao.replaceActiveSnapshot(snapshot, items)
    }

    // ── Queue navigation ──────────────────────────────────────────────────────

    /**
     * Skip to the previous episode in the queue.
     *
     * Classic double-tap behaviour: if more than 5 s into the current episode, the first tap
     * restarts it (seekTo 0). Only a tap within the first 5 s actually goes back one slot.
     * If already at index 0 and within 5 s, restarts from 0 (no wrap-around).
     */
    private suspend fun navigatePrevEpisode() {
        if (activePlayer.currentPosition > 5_000L) {
            activePlayer.seekTo(0L)
            return
        }
        val snapshot = queueSnapshotDao.getActiveSnapshotOnce() ?: return
        val items    = queueSnapshotDao.getSnapshotItemsList(snapshot.id)
        val prevIndex = snapshot.currentItemIndex - 1
        if (prevIndex < 0) {
            // Already at the start — just restart the episode
            activePlayer.seekTo(0L)
            return
        }
        loadAndPlay(items[prevIndex].episodeId, prevIndex)
    }

    /**
     * Skip to the next episode in the queue.
     * No-ops if already at the last item (no wrap-around — matches BP 4.x behaviour).
     */
    private suspend fun navigateNextEpisode() {
        val snapshot  = queueSnapshotDao.getActiveSnapshotOnce() ?: return
        val items     = queueSnapshotDao.getSnapshotItemsList(snapshot.id)
        val nextIndex = snapshot.currentItemIndex + 1
        if (nextIndex >= items.size) return   // end of queue — stop cleanly
        loadAndPlay(items[nextIndex].episodeId, nextIndex)
    }

    // ── Volume boost (LoudnessEnhancer — §7.6) ────────────────────────────────

    /**
     * Resolves the effective volume boost level for the current episode.
     *
     * Priority: per-feed override (if non-zero) → global DataStore setting → 1 (no boost).
     * 0 = "use global default" on both the feed and global level means no boost (1).
     *
     * @param feedBoostOverride The feed's [FeedEntity.playbackVolumeBoost] value (0 = global default).
     * @return Resolved boost level (1 = 0 dB, 2–10 = ~1 dB per step).
     */
    private suspend fun resolveVolumeBoost(feedBoostOverride: Int): Int {
        if (feedBoostOverride > 0) return feedBoostOverride
        val global = dataStore.data.first()[AppSettings.VOLUME_BOOST_GLOBAL] ?: 0
        return if (global > 0) global else 1
    }

    /** Only applies to ExoPlayer: the effect needs a real audio session id. */
    private fun applyVolumeBoost(boostLevel: Int) {
        if (exoPlayer.audioSessionId == C.AUDIO_SESSION_ID_UNSET) return
        volumeBoost.apply(exoPlayer.audioSessionId, boostLevel)
    }

    // ── Network helpers ───────────────────────────────────────────────────────

    private suspend fun mustAskToStream(source: String): Boolean =
        NetworkPolicy.mustAskToStream(source, dataStore.data.first().streamOnWifiOnly, currentConnection())

    /** Asks in the app when it is on screen, and otherwise (screen off, headset, widget) with a notification. */
    private fun reportBlocked(blocked: BlockedStream) {
        pauseIfEnded()
        MobileDataPrompts.blockedStream.value = blocked
        if (MobileDataPrompts.blockedStream.subscriptionCount.value == 0) notificationManager.showStreamBlocked(blocked)
    }

    /** Another episode plays now, or the user agreed, so the question is out of date. */
    private fun clearBlocked() {
        MobileDataPrompts.blockedStream.value = null
        notificationManager.cancelStreamBlocked()
    }

    /**
     * Moves the queue cursor just before the episode loads, so a crash in between still resumes at the right
     * item. The episode can be somewhere else when the queue changed after the user tapped it or was asked.
     * Does nothing when it is no longer in the queue.
     */
    private suspend fun moveQueueTo(index: Int, episodeId: Long) {
        val snapshot = queueSnapshotDao.getActiveSnapshotOnce() ?: return
        val items = queueSnapshotDao.getSnapshotItemsList(snapshot.id)
        val current = if (items.getOrNull(index)?.episodeId == episodeId) index
                      else items.indexOfFirst { it.episodeId == episodeId }
        if (current >= 0) queueSnapshotDao.updatePlaybackPosition(index = current, positionMs = 0L)
    }

    /** The queue's current position, or null when [episodeId] is not the episode there. */
    private suspend fun queueCursorAt(episodeId: Long): Int? {
        val snapshot = queueSnapshotDao.getActiveSnapshotOnce() ?: return null
        val item = queueSnapshotDao.getSnapshotItemsList(snapshot.id).getOrNull(snapshot.currentItemIndex)
        return snapshot.currentItemIndex.takeIf { item?.episodeId == episodeId }
    }

    /** True when the active network has WiFi or Ethernet transport. Only used to judge playback errors. */
    private fun isOnWifi(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
               caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    // ── Sleep timer ───────────────────────────────────────────────────────────

    private fun startSleepTimer(durationMs: Long) {
        sleepTimerJob?.cancel()
        sleepTimerJob = serviceScope.launch {
            delay(durationMs)
            pause()
        }
    }

    private fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
    }

    // ── Position saving ───────────────────────────────────────────────────────

    private fun startPositionSaving(episodeId: Long) {
        positionSaveJob?.cancel()
        positionSaveJob = serviceScope.launch {
            while (isActive) {
                delay(5_000L)
                if (activePlayer.isPlaying) {
                    // Guard: stop the timer if the episode was deleted while playing
                    if (episodeRepository.getEpisodeById(episodeId) == null) {
                        stopPositionSaving()
                        return@launch
                    }
                    episodeRepository.savePlayPosition(episodeId, activePlayer.currentPosition)
                }
            }
        }
    }

    private fun stopPositionSaving() {
        positionSaveJob?.cancel()
        positionSaveJob = null
    }

    // ── Widget state bridge ───────────────────────────────────────────────────

    /**
     * Write current playback state to SharedPreferences and broadcast a widget update.
     * Called on every play/pause toggle and on episode transitions.
     */
    private fun notifyWidget(isPlaying: Boolean) {
        serviceScope.launch(Dispatchers.IO) {
            val episode = if (currentEpisodeId > 0) {
                episodeRepository.getEpisodeById(currentEpisodeId)
            } else null
            PlaybackWidgetState.write(
                context      = this@PlaybackService,
                episodeId    = currentEpisodeId,
                episodeTitle = episode?.title ?: "",
                feedTitle    = "",  // feed title resolved lazily in the widget
                artUrl       = episode?.imageUrl,
                isPlaying    = isPlaying
            )
            sendBroadcast(Intent(PlaybackWidgetState.ACTION_WIDGET_UPDATE).apply {
                setPackage(packageName)
            })
        }
    }

    // ── Player event listener (shared by ExoPlayer and CastPlayer) ────────────

    private val playerListener = object : Player.Listener {

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                if (currentEpisodeId > 0) startPositionSaving(currentEpisodeId)
                // LoudnessEnhancer must be re-created when audioSessionId changes (after prepare)
                // Only applies to ExoPlayer; skip silently when casting
                if (!isCasting) {
                    // Re-apply volume boost after audioSessionId changes (happens after exoPlayer.prepare()).
                    // currentEpisodeId is set before play starts — use it to look up the feed override.
                    serviceScope.launch {
                        val episode = if (currentEpisodeId > 0) episodeRepository.getEpisodeById(currentEpisodeId) else null
                        val feed    = episode?.let { feedRepository.getFeedById(it.feedId) }
                        val boost   = resolveVolumeBoost(feed?.playbackVolumeBoost ?: 0)
                        applyVolumeBoost(boost)
                    }
                }
            } else {
                stopPositionSaving()
                // Save position immediately on pause — guard against ghost writes on deleted episodes.
                if (currentEpisodeId > 0) {
                    val episodeIdSnapshot = currentEpisodeId
                    val position = activePlayer.currentPosition
                    serviceScope.launch {
                        // Only write if the row still exists (episode may have been deleted while playing).
                        if (episodeRepository.getEpisodeById(episodeIdSnapshot) != null) {
                            episodeRepository.savePlayPosition(episodeIdSnapshot, position)
                        }
                    }
                }
            }
            notifyWidget(isPlaying)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            currentEpisodeId = mediaItem?.mediaId?.toLongOrNull() ?: -1L
            notifyWidget(activePlayer.isPlaying)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            // Mark episode played when it finishes naturally, then auto-advance if enabled
            if (playbackState == Player.STATE_ENDED && currentEpisodeId > 0) {
                val episodeId = currentEpisodeId
                serviceScope.launch {
                    episodeRepository.markPlayed(episodeId)

                    // Auto-delete played — remove file immediately if the setting is on and
                    // the episode is not protected (deleteDownload enforces the isProtected veto).
                    val autoDelete = dataStore.data.first()[AppSettings.AUTO_DELETE_PLAYED] ?: false
                    if (autoDelete) {
                        episodeRepository.deleteEpisodeFile(episodeId)
                    }

                    val continuous = dataStore.data.first()[AppSettings.CONTINUOUS_PLAYBACK] ?: true
                    if (!continuous) {
                        pauseIfEnded()
                        return@launch
                    }

                    // QE4: Queue-first auto-advance (architecture rule #1 — queue is the source
                    // of truth for playback order). Only fall back to feed-based advance when
                    // the episode was played outside of a queue (e.g. tapped directly in feed).
                    val snapshot = queueSnapshotDao.getActiveSnapshotOnce()
                    if (snapshot != null) {
                        val items = queueSnapshotDao.getSnapshotItemsList(snapshot.id)
                        // Use the snapshot cursor as primary — it is the authoritative playback
                        // position and handles duplicate episodes correctly. Fall back to search
                        // only if the cursor has drifted (shouldn't happen, but defensive).
                        val snapshotIndex = snapshot.currentItemIndex
                        val currentIndex = if (snapshotIndex in items.indices &&
                                                items[snapshotIndex].episodeId == episodeId) {
                            snapshotIndex
                        } else {
                            Log.w(TAG, "Snapshot cursor mismatch: cursor=$snapshotIndex episodeId=$episodeId — falling back to search")
                            items.indexOfFirst { it.episodeId == episodeId }
                        }
                        if (currentIndex >= 0) {
                            // Episode was playing from the queue — advance to next queue item.
                            val nextIndex = currentIndex + 1
                            if (nextIndex < items.size) {
                                loadAndPlay(items[nextIndex].episodeId, nextIndex)
                            } else {
                                pauseIfEnded()   // end of queue — stop cleanly (no wraparound)
                            }
                            return@launch
                        }
                        // Episode not found in queue — fall through to feed-based advance below.
                    }

                    // Fallback: no active queue, or episode played outside queue.
                    // Use feed order (AUTOPLAY_NEWER_NEXT setting).
                    val finished = episodeRepository.getEpisodeById(episodeId) ?: return@launch
                    val newerNext = dataStore.data.first()[AppSettings.AUTOPLAY_NEWER_NEXT] ?: true
                    val next = if (newerNext)
                        episodeRepository.getNextNewerEpisode(finished.feedId, finished.pubDate)
                    else
                        episodeRepository.getNextOlderEpisode(finished.feedId, finished.pubDate)

                    if (next != null) loadAndPlay(next.id) else pauseIfEnded()
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            // Stop unconditionally — leaves the player in STATE_IDLE with no automatic retry.
            activePlayer.stop()

            // Q12: network-aware error handling + queue skip on content errors.
            val isNetworkError = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                    || error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT

            when {
                isNetworkError && !isOnWifi() -> {
                    // Truly offline — stay stopped so the user can resume manually when
                    // connectivity returns. TODO: surface snackbar (Task #11).
                }
                else -> {
                    // Content error (bad URL, HTTP 404, codec failure) OR a network error
                    // where we still have connectivity (server-side problem).
                    // Skip to the next item in the active queue rather than stalling the session.
                    // Does NOT mark the failed episode as PLAYED.
                    serviceScope.launch {
                        val failedId = currentEpisodeId
                        if (failedId <= 0) return@launch
                        val snapshot = queueSnapshotDao.getActiveSnapshotOnce() ?: return@launch
                        val items = queueSnapshotDao.getSnapshotItemsList(snapshot.id)
                        val snapshotIndex = snapshot.currentItemIndex
                        val currentIndex = if (snapshotIndex in items.indices &&
                                                items[snapshotIndex].episodeId == failedId) {
                            snapshotIndex
                        } else {
                            Log.w(TAG, "Snapshot cursor mismatch: cursor=$snapshotIndex episodeId=$failedId — falling back to search")
                            items.indexOfFirst { it.episodeId == failedId }
                        }
                        if (currentIndex >= 0 && currentIndex + 1 < items.size) {
                            val nextIndex = currentIndex + 1
                            loadAndPlay(items[nextIndex].episodeId, nextIndex)
                        }
                        // else: no next item — player stays stopped cleanly.
                    }
                }
            }
        }
    }
}
