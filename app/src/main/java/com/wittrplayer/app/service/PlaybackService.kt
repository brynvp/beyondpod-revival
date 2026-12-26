package com.wittrplayer.app.service

import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.SessionError
import com.wittrplayer.app.service.car.CarAccess
import com.wittrplayer.app.service.car.CarAnswer
import com.wittrplayer.app.service.car.CarLibrary
import com.wittrplayer.app.service.car.CarPlay
import com.wittrplayer.app.service.car.CarSession
import com.wittrplayer.app.widget.FeedListWidgetProvider
import java.util.concurrent.TimeUnit
import com.wittrplayer.app.data.network.USER_AGENT
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.OkHttpClient
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.core.app.NotificationCompat
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import com.google.common.collect.ImmutableList
import com.wittrplayer.app.ui.theme.ShownColours
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.wittrplayer.app.data.local.dao.QueueSnapshotDao
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.NextEpisode
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.local.entity.QueueSnapshotItemEntity
import com.wittrplayer.app.data.network.Connection
import com.wittrplayer.app.data.network.LinkCheck
import com.wittrplayer.app.data.network.NetworkPolicy
import com.wittrplayer.app.data.network.currentConnection
import com.wittrplayer.app.data.repository.EpisodeRepository
import com.wittrplayer.app.data.repository.FeedPlayOrder
import com.wittrplayer.app.data.repository.FeedRepository
import com.wittrplayer.app.data.repository.PlaylistRepository
import com.wittrplayer.app.data.repository.FeedSort
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.FeedSettings
import com.wittrplayer.app.data.settings.streamOnWifiOnly
import com.wittrplayer.app.ui.screens.feeddetail.FeedEpisodeList
import com.wittrplayer.app.widget.PlaybackWidgetState
import javax.inject.Inject
import androidx.core.app.ServiceCompat
import androidx.media3.datasource.HttpDataSource
import com.wittrplayer.app.cast.CastDevice
import com.wittrplayer.app.cast.CastSupport
import com.wittrplayer.app.data.settings.tinketyTonk
import com.wittrplayer.app.cast.CastMedia
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.isFinished

private const val TAG = "WP.Playback"

/**
 * Background playback service. Extends [MediaSessionService] to provide:
 * - Background playback via foreground service
 * - Lock screen + notification controls (Media3 DefaultMediaNotificationProvider)
 * - Bluetooth and headset buttons, and Wear (via MediaSession). Not Android Auto, which needs a browse tree
 * - Audio focus (ExoPlayer built-in, setHandleAudioBecomingNoisy)
 * - LoudnessEnhancer volume boost (NEVER player.volume > 1.0f — §7.6 rule)
 * - Sleep timer, see [SleepTimer]
 * - Position saved every 5 s + on every pause (§9 spec)
 * - Chromecast via [CastDevice], which takes the place of ExoPlayer while a Cast device is connected.
 *   It streams the episode from the web, also when the phone has a downloaded file. See [switchToCast].
 *
 * Episodes are identified by their DB id stored as [MediaItem.mediaId].
 */
@OptIn(UnstableApi::class)
@AndroidEntryPoint
class PlaybackService : MediaLibraryService(), CarSession.Host {

    @Inject lateinit var episodeRepository: EpisodeRepository
    @Inject lateinit var feedRepository: FeedRepository
    @Inject lateinit var playlistRepository: PlaylistRepository
    @Inject lateinit var dataStore: DataStore<Preferences>
    @Inject lateinit var queueSnapshotDao: QueueSnapshotDao
    @Inject lateinit var notificationManager: PlaybackNotificationManager
    @Inject lateinit var signOff: SignOff
    @Inject lateinit var linkCheck: LinkCheck
    @Inject lateinit var okHttpClient: OkHttpClient
    @Inject lateinit var carLibrary: CarLibrary

    private lateinit var exoPlayer: ExoPlayer
    /** Null without Google Play services, and always in the "foss" build. */
    private var castDevice: CastDevice? = null
    private var castJob: Job? = null
    private lateinit var mediaSession: MediaLibrarySession
    private val volumeBoost = VolumeBoost()

    /** True while a Cast device is connected. Then its player is the active one, also when nothing is loaded. */
    private var isCasting = false

    /** The setting "Stop playing when I close the app", kept here because Android does not wait for an answer in [onTaskRemoved]. */
    @Volatile private var stopsWhenClosed = false

    /** The [Player] currently backing [mediaSession] — either [exoPlayer] or that of [castDevice]. */
    private val activePlayer: Player get() = if (isCasting) castDevice!!.player else exoPlayer

    /** An error in one task is logged and leaves the service, and whatever is playing, running. */
    private val serviceScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main +
            CoroutineExceptionHandler { _, e -> AppLog.e(TAG, "Playback task failed", e) }
    )
    private var positionSaveJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var resumeJob: Job? = null
    private var loadJob: Job? = null

    /** DB id of the episode currently loaded in the player, or -1 if none. */
    private var currentEpisodeId: Long = -1L

    /**
     * A finished episode that plays again from the start, or -1. It keeps its finished mark until a few seconds
     * have played, so stepping past it with "next" does not lose the mark.
     */
    private var replayingEpisodeId: Long = -1L

    /** Where the loaded episode comes from. Its feed and playlist can have settings of their own. */
    private data class NowPlaying(val episodeId: Long, val feedId: Long, val playlistId: Long?)

    private data class PlaybackOptions(
        val speed: PlaybackSpeedPolicy.Choice = PlaybackSpeedPolicy.resolve(null, null, null),
        val skipIntroSeconds: Int = 0,
        val skipOutroSeconds: Int = 0
    )

    private val nowPlaying = MutableStateFlow<NowPlaying?>(null)
    private var options = PlaybackOptions()
    private val outroDetector = OutroDetector()
    private var outroJob: Job? = null
    /** The length of the episode was not known when it was loaded, so it may be too short for the intro to be skipped. */
    private var isIntroUnchecked = false

    /** What the session controls for [player]. "Next" and "previous" move through the queue, see [SessionPlayer]. */
    private fun sessionPlayer(player: Player): SessionPlayer = sessionPlayers.getOrPut(player) { newSessionPlayer(player) }

    /** One for the phone and one for a Cast device, made once: each listens to its player for as long as it exists. */
    private val sessionPlayers = mutableMapOf<Player, SessionPlayer>()

    private fun newSessionPlayer(player: Player) = SessionPlayer(
        player,
        onNext     = { serviceScope.launch { navigateNextEpisode() } },
        onPrevious = { serviceScope.launch { navigatePrevEpisode() } },
        onPlay     = ::resume,
        onPause    = ::pause,
        onSpeed    = ::changeSpeed,
        skipBackMs    = { skipBackMs },
        skipForwardMs = { skipForwardMs },
        onLoad        = ::playFromCar
    )

    /** The amounts set in the app, for the rewind and fast-forward buttons of other devices. Kept up to date in [onCreate]. */
    @Volatile private var skipBackMs = 10_000L
    @Volatile private var skipForwardMs = 30_000L

    /** Streams that failed one after the other, see [FailureStreak]. */
    private val streamFailures = FailureStreak()

    /** Asked to play, whether or not there is sound at this moment: it may be loading, or wait for a phone call to end. */
    private fun wantsToPlay(): Boolean = activePlayer.playWhenReady &&
        (activePlayer.playbackState == Player.STATE_READY || activePlayer.playbackState == Player.STATE_BUFFERING)

    companion object {
        /** For storing a position. It outlives the service, see [savePosition]. */
        private val saveScope = CoroutineScope(
            SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, e -> AppLog.e(TAG, "Storing the position failed", e) }
        )

        const val ACTION_SET_SLEEP_TIMER    = "com.wittrplayer.app.SET_SLEEP_TIMER"
        const val ACTION_SLEEP_AT_EPISODE_END = "com.wittrplayer.app.SLEEP_AT_EPISODE_END"
        const val ACTION_EXTEND_SLEEP_TIMER = "com.wittrplayer.app.EXTEND_SLEEP_TIMER"
        const val ACTION_CANCEL_SLEEP_TIMER = "com.wittrplayer.app.CANCEL_SLEEP_TIMER"
        const val EXTRA_SLEEP_DURATION_MS   = "sleep_duration_ms"
        /** Use this key when building MediaItems: set mediaId = episodeId.toString() */
        const val MEDIA_ID_KEY              = "episode_id"

        // The buttons of the player widget. Both skip as far as the user has set.
        const val ACTION_TOGGLE_PLAYBACK = "com.wittrplayer.app.TOGGLE_PLAYBACK"
        private const val OWN_ACTIONS = "com.wittrplayer.app."
        const val ACTION_SKIP_BACK       = "com.wittrplayer.app.SKIP_BACK"
        const val ACTION_SKIP_FORWARD    = "com.wittrplayer.app.SKIP_FORWARD"

        /** Stop playback and clear state. Used by DeleteFeedUseCase (G12) when unsubscribing
         *  a feed whose episode is currently playing. */
        const val ACTION_STOP_PLAYBACK   = "com.wittrplayer.app.STOP_PLAYBACK"

        /** Skip to the previous episode in the active queue snapshot.
         *  If playback position > 5 s, restarts the current episode first (double-tap = prev). */
        const val ACTION_PREV_EPISODE = "com.wittrplayer.app.PREV_EPISODE"

        /** Skip to the next episode in the active queue snapshot. */
        const val ACTION_NEXT_EPISODE = "com.wittrplayer.app.NEXT_EPISODE"

        /** Load and play an episode. Required extra: [EXTRA_EPISODE_ID]. Without another extra the queue stays. */
        const val ACTION_PLAY_EPISODE  = "com.wittrplayer.app.PLAY_EPISODE"
        const val EXTRA_EPISODE_ID     = "episode_id"
        /** The user agreed to stream this episode over mobile data. */
        private const val EXTRA_MOBILE_ALLOWED = "mobile_allowed"
        /** Play the episode at this position of the active queue. */
        private const val EXTRA_QUEUE_INDEX    = "queue_index"
        /** Make these episodes the queue, in this order. */
        private const val EXTRA_NEW_QUEUE      = "new_queue"
        /** The playlist that [EXTRA_NEW_QUEUE] came from, if any. */
        private const val EXTRA_NEW_QUEUE_PLAYLIST_ID = "new_queue_playlist_id"
        /** Continue the paused episode, without changing the queue. */
        private const val EXTRA_RESUME         = "resume"

        /** Where in the episode to start, in ms, for a timecode in its notes. */
        private const val EXTRA_START_AT_MS    = "start_at_ms"

        /** Load the episode without playing it: it was paused when the player was closed. */
        private const val EXTRA_PAUSED         = "paused"

        /** The service has to show a notification at once, because [pendingIntent] started it as a foreground service. */
        private const val EXTRA_IN_FOREGROUND  = "in_foreground"

        /**
         * For a button outside the app, such as on a widget or a notification. The app is often in the background then,
         * where Android refuses to start a normal service.
         */
        fun pendingIntent(context: android.content.Context, requestCode: Int, intent: Intent): PendingIntent =
            PendingIntent.getForegroundService(
                context, requestCode, Intent(intent).putExtra(EXTRA_IN_FOREGROUND, true),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        /** Every start command has to come from here: the service ignores one without the key, see [PlaybackCommandKey]. */
        fun intent(context: android.content.Context, action: String): Intent =
            PlaybackCommandKey.sign(context, Intent(context, PlaybackService::class.java).setAction(action))

        private fun playEpisodeIntent(context: android.content.Context, episodeId: Long): Intent =
            intent(context, ACTION_PLAY_EPISODE).putExtra(EXTRA_EPISODE_ID, episodeId)

        /** Plays the episode at [queueIndex] of the active queue. The queue itself does not change. */
        fun playQueueItemIntent(context: android.content.Context, episodeId: Long, queueIndex: Int): Intent =
            playEpisodeIntent(context, episodeId).putExtra(EXTRA_QUEUE_INDEX, queueIndex)

        /**
         * Makes [queue] the new queue, in the order given, and plays it from [episodeId]: the row the user tapped,
         * or the first one for "Play All" and "Shuffle". Every screen that lists episodes uses this, with its rows as
         * shown. A feed is the exception: [FeedPlayOrder] decides which of its episodes is next.
         */
        fun playListIntent(
            context: android.content.Context,
            queue: NewQueue,
            episodeId: Long = queue.episodeIds.first()
        ): Intent = playEpisodeIntent(context, episodeId).putNewQueue(queue)

        /**
         * Plays an episode from [positionMs], for a timecode that the user tapped in its notes. [base] says which episode and in which
         * queue: [playQueueItemIntent] or [playListIntent]. What was playing keeps its position, as with any other start.
         */
        fun playFromIntent(base: Intent, positionMs: Long): Intent = base.putExtra(EXTRA_START_AT_MS, positionMs.coerceAtLeast(0L))

        private fun Intent.putNewQueue(queue: NewQueue): Intent = apply {
            putExtra(EXTRA_NEW_QUEUE, queue.episodeIds.toLongArray())
            queue.playlistId?.let { putExtra(EXTRA_NEW_QUEUE_PLAYLIST_ID, it) }
        }

        private fun Intent.getNewQueue(): NewQueue? = getLongArrayExtra(EXTRA_NEW_QUEUE)?.let { ids ->
            NewQueue(ids.toList(), getLongExtra(EXTRA_NEW_QUEUE_PLAYLIST_ID, -1L).takeIf { it > 0 })
        }

        /**
         * "Undo" after the player was closed: [episodeId] comes back where it was. It plays again when it played ([play]), with the checks
         * of any play button. Otherwise it is loaded and paused, without asking anything and without fetching a stream: the play
         * button does that. The queue stays as it is, which closing left alone too.
         *
         * @param mobileAllowed the user had agreed to stream it over mobile data, which closing the player forgot
         */
        fun reopenIntent(context: android.content.Context, episodeId: Long, play: Boolean, mobileAllowed: Boolean = false): Intent =
            playEpisodeIntent(context, episodeId).putExtra(EXTRA_RESUME, true).putExtra(EXTRA_PAUSED, !play).putExtra(EXTRA_MOBILE_ALLOWED, mobileAllowed)

        /** "Play ..." by voice: finds [query] among the user's podcasts and episodes and plays what fits. Empty goes on with the last episode. */
        const val ACTION_PLAY_FROM_SEARCH = "com.wittrplayer.app.PLAY_FROM_SEARCH"
        private const val EXTRA_QUERY = "query"

        fun playFromSearchIntent(context: android.content.Context, query: String): Intent =
            intent(context, ACTION_PLAY_FROM_SEARCH).putExtra(EXTRA_QUERY, query)

        /** Plays [blocked] after the user allowed mobile data for it. */
        fun streamAnywayIntent(context: android.content.Context, blocked: BlockedStream): Intent =
            playEpisodeIntent(context, blocked.episodeId).apply {
                putExtra(EXTRA_MOBILE_ALLOWED, true)
                blocked.queueIndex?.let { putExtra(EXTRA_QUEUE_INDEX, it) }
                blocked.newQueue?.let { putNewQueue(it) }
                putExtra(EXTRA_RESUME, blocked.resume)
                blocked.startAtMs?.let { playFromIntent(this, it) }
            }
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    override fun onCreate() {
        super.onCreate()

        // The notification of the player gets the colour that the user chose. Where an episode has artwork, Android colours it from that
        setMediaNotificationProvider(object : DefaultMediaNotificationProvider(this) {
            override fun addNotificationActions(
                mediaSession: MediaSession, mediaButtons: ImmutableList<CommandButton>, builder: NotificationCompat.Builder,
                actionFactory: MediaNotification.ActionFactory
            ): IntArray {
                builder.setColor(ShownColours.current.notification)
                return super.addNotificationActions(mediaSession, mediaButtons, builder, actionFactory)
            }
        })

        // Streams go the way downloads go: the same redirects, also between http and https, and the app's user agent.
        // Media3's own connections follow no redirect to the other of the two, so such episodes downloaded but did not stream.
        // The player tries a few times itself, so each try is as short as Media3's own (8 seconds)
        val streamClient = okHttpClient.newBuilder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
        val streams = OkHttpDataSource.Factory(streamClient).setUserAgent(USER_AGENT)
        exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, streams)))
            .setWakeMode(C.WAKE_MODE_NETWORK)   // the Wi-Fi stays awake too while a stream plays with the screen off
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                /* handleAudioFocus= */ true
            )
            .setHandleAudioBecomingNoisy(true)   // until the setting is read, just below
            .build()
            .also { it.addListener(exoListener) }

        // Applies these settings now and whenever the user changes them
        serviceScope.launch {
            dataStore.data.map { it[AppSettings.PAUSE_ON_HEADPHONE_UNPLUG] ?: true }.distinctUntilChanged()
                .collect { exoPlayer.setHandleAudioBecomingNoisy(it) }
        }
        serviceScope.launch {
            dataStore.data.map { it[AppSettings.SKIP_SILENCE] ?: false }.distinctUntilChanged()
                .collect { exoPlayer.skipSilenceEnabled = it }
        }
        serviceScope.launch {
            dataStore.data.map { it[AppSettings.STOP_WHEN_CLOSED] ?: false }.distinctUntilChanged().collect { stopsWhenClosed = it }
        }
        serviceScope.launch {
            dataStore.data.map { (it[AppSettings.SKIP_BACK_SECONDS] ?: 10) to (it[AppSettings.SKIP_FORWARD_SECONDS] ?: 30) }.distinctUntilChanged()
                .collect { (back, forward) ->
                    skipBackMs = back * 1_000L
                    skipForwardMs = forward * 1_000L
                    if (::mediaSession.isInitialized) carsChanged()   // the buttons of a car name the amounts
                }
        }

        // Without Play Services (e.g. emulators without GMS) no Cast session ever becomes available
        logErrors(TAG, "Starting Cast") {
            castDevice = CastSupport.create(this)?.also { it.player.addListener(castListener) }
        }

        // Also when a setting changes while the episode plays
        serviceScope.launch {
            nowPlaying.filterNotNull().flatMapLatest(::optionsFor).distinctUntilChanged().collect(::applyOptions)
        }

        val sessionActivity = packageManager
            .getLaunchIntentForPackage(packageName)
            ?.let { PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE) }

        // A library, for cars (§7.12). CarSession lets nothing else look through it, and keeps PlaybackAccess for the rest
        mediaSession = MediaLibrarySession.Builder(this, sessionPlayer(exoPlayer), CarSession(carLibrary, serviceScope, this))
            .apply { sessionActivity?.let { setSessionActivity(it) } }
            .build()
        // Media3 adds it when the app connects, but a widget starts the service without the app. The session
        // needs to be there for the notification, and that keeps the service in the foreground.
        addSession(mediaSession)

        // A device can be connected already: the session belongs to the app, not to this service
        castDevice?.start(castEvents)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession = mediaSession

    // ── In a car (§7.12) ──────────────────────────────────────────────────────

    private var carJob: Job? = null

    /** True while Android Auto, or a car that runs Android, is connected to the session. */
    private fun isCarConnected(): Boolean = ::mediaSession.isInitialized && mediaSession.connectedControllers.any(CarAccess::isCar)

    override fun carButtons(): List<CommandButton> = CarAccess.buttons((skipBackMs / 1_000).toInt(), (skipForwardMs / 1_000).toInt())

    /**
     * A car shows the buttons of the player's notification, so that has the two skip buttons while a car is connected, and loses them
     * when the last one leaves. Without a car nothing about the notification changes.
     */
    override fun carsChanged() {
        val notification = mediaSession.mediaNotificationControllerInfo ?: return
        mediaSession.setMediaButtonPreferences(notification, if (isCarConnected()) carButtons() else emptyList())
    }

    override fun skipBack() = skip(-skipBackMs)
    override fun skipForward() = skip(skipForwardMs)

    /**
     * What a car asked to play: an entry of its library, or what the driver said ("play ..."). It starts the way a tap in the app does,
     * with the same checks, and its list becomes Up next. When nothing fits, the car says so and what plays goes on.
     *
     * @return true when this takes care of playing, so that the "play" which follows has nothing to do
     */
    private fun playFromCar(items: List<MediaItem>): Boolean {
        val item = items.firstOrNull() ?: return false
        streamFailures.reset()
        val query = item.requestMetadata.searchQuery
        // "Play something": go on with what was playing
        if (query?.isBlank() == true || (query == null && item.mediaId.isEmpty())) {
            resume()
            return true
        }
        carJob?.cancel()
        carJob = serviceScope.launch {
            val answer = try {
                if (query != null) carLibrary.find(query)
                else carLibrary.play(item.mediaId)?.let { CarAnswer(it) } ?: CarAnswer(message = "That episode is no longer there.")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e(TAG, "Finding what the car asked for failed", e)
                CarAnswer(message = "That could not be played.")
            }
            val play = answer.play
            if (play != null) loadAndPlay(play.episodeId, queueIndex = play.queueIndex, newQueue = play.newQueue)
            else tellCar(answer.message ?: "That could not be played.", SessionError.ERROR_BAD_VALUE)
        }
        return true
    }

    /** Says [text] on the car screen, which is all a driver can look at, and in the app as any other message. */
    private fun tellCar(text: String, code: Int = SessionError.ERROR_IO) {
        PlaybackMessages.message.value = text
        mediaSession.sendError(SessionError(code, text))
    }

    /**
     * In a car nobody can answer the question about mobile data on the phone. So the car says that the episode is not downloaded, and
     * the next one that can play without asking plays: of Up next, or of the list that the episode was picked from.
     */
    private fun moveOnInCar(blocked: BlockedStream) {
        pauseIfEnded()
        carJob?.cancel()
        carJob = serviceScope.launch {
            val why = "“${blocked.title}” is not downloaded, and streaming is set to Wi-Fi only."
            val next = nextWithoutAsking(blocked)
            tellCar(if (next != null) "$why Playing the next episode." else "$why Nothing after it can play either.")
            next?.let { loadAndPlay(it.episodeId, queueIndex = it.queueIndex, newQueue = it.newQueue) }
        }
    }

    /** The first unfinished episode after [blocked] that is on the phone, or that the user allowed to stream. Null when there is none. */
    private suspend fun nextWithoutAsking(blocked: BlockedStream): CarPlay? {
        suspend fun canPlay(episodeId: Long): Boolean =
            episodeRepository.getEpisodeById(episodeId)?.let { !it.isFinished && !mustAskToStream(it.id, localSource(it)) } ?: false
        blocked.newQueue?.let { list ->
            val after = list.episodeIds.dropWhile { it != blocked.episodeId }.drop(1)
            return after.firstOrNull { canPlay(it) }?.let { CarPlay(it, newQueue = list) }
        }
        val snapshot = queueSnapshotDao.getActiveSnapshotOnce() ?: return null
        val items = queueSnapshotDao.getSnapshotItemsList(snapshot.id)
        val from = (blocked.queueIndex ?: snapshot.currentItemIndex).takeIf { items.getOrNull(it)?.episodeId == blocked.episodeId }
            ?: items.indexOfFirst { it.episodeId == blocked.episodeId }
        if (from < 0) return null
        return (from + 1..items.lastIndex).firstOrNull { canPlay(items[it].episodeId) }?.let { CarPlay(items[it].episodeId, queueIndex = it) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null && !PlaybackCommandKey.isSigned(this, intent)) {
            // Media3 handles its own intents and the standard media buttons, and ignores the rest. It reads the extras,
            // which another app can fill with something that cannot be read.
            val isReadable = PlaybackCommandKey.isReadable(intent)
            if (isReadable) super.onStartCommand(intent, flags, startId)
            if (!isReadable || intent.action != Intent.ACTION_MEDIA_BUTTON) ignoreStart(intent)
            return START_STICKY
        }
        val inForeground = intent?.getBooleanExtra(EXTRA_IN_FOREGROUND, false) == true
        if (inForeground) logErrors(TAG, "Going to the foreground") {   // refused by Android: then only this press is lost
            ServiceCompat.startForeground(
                this, DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID, notificationManager.startingNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        }
        super.onStartCommand(intent, flags, startId)
        logErrors(TAG, "Action ${intent?.action}") { handleAction(intent) }
        if (inForeground) leaveForegroundUnlessPlaying()
        return START_STICKY
    }

    /**
     * Media3 keeps the service in the foreground through this, during playback and for ten minutes after it, at every update
     * of the notification. Signed, because [ignoreStart] updates the notification again: that was an endless loop.
     */
    override fun startForegroundService(service: Intent): ComponentName? {
        val isOwn = service.component == ComponentName(this, PlaybackService::class.java)
        return super.startForegroundService(if (isOwn) PlaybackCommandKey.sign(this, Intent(service)) else service)
    }

    /**
     * Another app sent a command. If it started the service as a foreground service, Android ends this app unless it
     * shows a notification, so that is done for a moment. While something plays there already is one.
     */
    private fun ignoreStart(intent: Intent) {
        if (intent.action != null) AppLog.w(TAG, "Ignored ${intent.action} from another app")
        if (activePlayer.playWhenReady) return
        logErrors(TAG, "Ignoring a command") {
            ServiceCompat.startForeground(
                this, DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID, notificationManager.startingNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        }
        leaveForegroundUnlessPlaying()
    }

    /** Once an episode plays, Media3 replaces the notification, which has the same ID, and looks after it. */
    private fun leaveForegroundUnlessPlaying() {
        serviceScope.launch {
            resumeJob?.join()   // may start loading an episode
            loadJob?.join()
            if (activePlayer.playWhenReady) return@launch
            ServiceCompat.stopForeground(this@PlaybackService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            if (activePlayer.currentMediaItem == null) stopSelf() else triggerNotificationUpdate()
        }
    }

    /**
     * The user swiped the app away from the recent apps. With "Stop playing when I close the app" that stops the player like "Stop
     * playback" does: the position is saved, the notification goes, and Up next stays. Downloads and feed updates are not part of this
     * service and carry on. An episode on a Cast device plays on, because the device is elsewhere.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (StopWhenClosed.stops(stopsWhenClosed, isCasting)) handleAction(Intent().setAction(ACTION_STOP_PLAYBACK))
        else super.onTaskRemoved(rootIntent)
    }

    private fun handleAction(intent: Intent?) {
        if (intent?.action?.startsWith(OWN_ACTIONS) == true) streamFailures.reset()   // the user asked for something
        when (intent?.action) {
            ACTION_SET_SLEEP_TIMER -> {
                val ms = intent.getLongExtra(EXTRA_SLEEP_DURATION_MS, -1L)
                if (ms > 0) setSleepTimer(SleepTimer.At(SystemClock.elapsedRealtime() + ms))
            }
            ACTION_SLEEP_AT_EPISODE_END -> setSleepTimer(SleepTimer.EndOfEpisode)
            ACTION_EXTEND_SLEEP_TIMER   ->
                setSleepTimer(PlaybackStateHolder.sleepTimer.value.extended(SleepTimer.EXTRA_MINUTES * 60_000L))
            ACTION_CANCEL_SLEEP_TIMER   -> setSleepTimer(SleepTimer.Off)
            // By what the player is asked to do, not by the sound: a stream that is still loading can be stopped too
            ACTION_TOGGLE_PLAYBACK -> if (wantsToPlay()) pause() else resume()
            ACTION_SKIP_BACK       -> serviceScope.launch {
                skip(-1_000L * (dataStore.data.first()[AppSettings.SKIP_BACK_SECONDS] ?: 10))
            }
            ACTION_SKIP_FORWARD    -> serviceScope.launch {
                skip(1_000L * (dataStore.data.first()[AppSettings.SKIP_FORWARD_SECONDS] ?: 30))
            }
            // The same search as for a car, see playFromCar
            ACTION_PLAY_FROM_SEARCH -> playFromCar(
                listOf(MediaItem.Builder().setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery(intent.getStringExtra(EXTRA_QUERY).orEmpty()).build()).build())
            )
            ACTION_PREV_EPISODE    -> serviceScope.launch { navigatePrevEpisode() }
            ACTION_NEXT_EPISODE    -> serviceScope.launch { navigateNextEpisode() }
            ACTION_PLAY_EPISODE    -> {
                val episodeId = intent.getLongExtra(EXTRA_EPISODE_ID, -1L)
                val isResume  = intent.getBooleanExtra(EXTRA_RESUME, false)
                val startAt = intent.getLongExtra(EXTRA_START_AT_MS, -1L).takeIf { it >= 0 }
                val isLoaded = activePlayer.currentMediaItem?.mediaId == episodeId.toString()
                if (startAt != null && isLoaded && activePlayer.playbackState != Player.STATE_IDLE) {
                    // The episode is in the player: go there and play, with the same checks as any play button
                    activePlayer.seekTo(startAt)
                    resume(mobileAllowed = intent.getBooleanExtra(EXTRA_MOBILE_ALLOWED, false))
                } else if (isResume && isLoaded) {
                    resume(mobileAllowed = intent.getBooleanExtra(EXTRA_MOBILE_ALLOWED, false))
                } else if (episodeId > 0) {
                    val isPaused = intent.getBooleanExtra(EXTRA_PAUSED, false)   // only from reopenIntent
                    loadAndPlay(
                        episodeId,
                        startAtMs     = startAt,
                        queueIndex    = intent.getIntExtra(EXTRA_QUEUE_INDEX, -1).takeIf { it >= 0 },
                        newQueue      = intent.getNewQueue(),
                        keepPosition  = isResume,
                        mobileAllowed = intent.getBooleanExtra(EXTRA_MOBILE_ALLOWED, false),
                        play          = !isPaused,
                        isReopening   = isPaused
                    )
                }
            }
            ACTION_STOP_PLAYBACK  -> {
                // The user closed the player (a swipe on the mini player, or "Stop playback"), closed the app with "Stop playing
                // when I close the app", or FeedRepositoryImpl (G12) unsubscribes a feed whose episode is playing. Stop the
                // player and the sleep timer, clear all tracking state, and tear down the foreground service so the media
                // notification disappears immediately. Up next is not touched. While casting this stops the episode on the
                // device, which stays connected.
                setSleepTimer(SleepTimer.Off)
                resumeJob?.cancel()
                loadJob?.cancel()   // an episode that is on its way must not start after this
                castJob?.cancel()
                MobileDataPrompts.forgetAllowedStreams()
                activePlayer.pause()
                val saved = savePosition()
                PlaybackStateHolder.savingPosition = saved
                castDevice?.onStopped()
                activePlayer.stop()
                activePlayer.clearMediaItems()   // the app shows its player for as long as an episode is loaded
                currentEpisodeId = -1L
                nowPlaying.value = null
                PlaybackStateHolder.currentlyPlayingEpisodeId = -1L
                stopPositionSaving()
                @Suppress("DEPRECATION")
                stopForeground(true)   // removes notification immediately (pre-API-33 form, min SDK 26)
                serviceScope.launch {
                    saved?.join()
                    // Unless something plays again by now, or is on its way: the user can stop and start within a moment
                    resumeJob?.join()
                    loadJob?.join()
                    if (activePlayer.currentMediaItem == null) stopSelf()
                }
            }
        }
    }

    override fun onDestroy() {
        // Android can pause and end the service in one go. What a pause stores is in [saveScope], which goes on.
        if (activePlayer.playbackState == Player.STATE_READY || activePlayer.playbackState == Player.STATE_BUFFERING) savePosition()
        PlaybackStateHolder.currentlyPlayingEpisodeId = -1L
        PlaybackStateHolder.isPlaying = false
        PlaybackStateHolder.sleepTimer.value = SleepTimer.Off
        PlaybackStateHolder.isVideoWithoutPicture.value = false
        serviceScope.cancel()
        volumeBoost.release()
        mediaSession.release()
        exoPlayer.removeListener(exoListener)
        exoPlayer.release()
        castDevice?.player?.removeListener(castListener)
        castDevice?.release()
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
     *   4. All fallbacks exhausted → say so and go on with the next one in the queue
     *
     * Mobile data guard (Q11): with "Stream on Wi-Fi only" on, an episode without a local file is not played
     * over a metered connection until the user agrees ([reportBlocked]), once per episode until playback stops.
     * Nothing else changes in that case:
     * the queue and whatever was playing stay as they are.
     *
     * While a Cast device is connected the episode plays there, from its stream URL. An episode that only exists
     * as a file cannot: a message says so and nothing changes.
     *
     * @param queueIndex the episode's position in the active queue; the queue moves there once it can play
     * @param newQueue   replace the active queue with this list once it can play
     * @param keepPosition continue where it was, even when the episode counts as finished. Otherwise a finished
     *                   episode starts again, unless it is playing right now: it counts as finished from 90%.
     * @param startAtMs  start here, whatever was played before: the user tapped a timecode
     * @param isContinuing a play button with nothing loaded goes on with the last episode. One that was paused in its last
     *                   tenth continues there, as it does while the service is alive. Only one that reached its end starts again.
     * @param isReopening with [play] false: the paused episode of a player that was closed comes back. Nothing asks about mobile
     *                   data, because nothing is fetched; a file on the phone is opened, so the player shows how far it is.
     */
    private fun loadAndPlay(
        episodeId: Long,
        queueIndex: Int? = null,
        newQueue: NewQueue? = null,
        keepPosition: Boolean = false,
        mobileAllowed: Boolean = false,
        isContinuing: Boolean = false,
        play: Boolean = true,
        startAtMs: Long? = null,
        isReopening: Boolean = false
    ) {
        resumeJob?.cancel()
        // What was on its way gives way to this one: the last thing that the user asked for plays
        loadJob?.cancel()
        castJob?.cancel()
        if (mobileAllowed) MobileDataPrompts.allowStream(episodeId)
        loadJob = serviceScope.launch {
            // Q9: claim this episode immediately so cleanup skips it even if the DB lookup below is slow.
            // What is loaded keeps its claim when this one does not get to play.
            val previousClaim = currentEpisodeId.takeIf { it > 0 && activePlayer.currentMediaItem != null } ?: -1L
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
                        ?.let { path -> File(path).takeIf { withContext(Dispatchers.IO) { it.exists() } }?.let { Uri.fromFile(it) } }
                    val streamUri = item.episodeUrlSnapshot
                        .takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
                    val playUri = fileUri ?: streamUri

                    if (playUri != null) {
                        val title = item.episodeTitleSnapshot.ifBlank { "Unknown episode" }
                        if (isCasting && (streamUri == null || !CastMedia.canCast(streamUri.toString()))) {
                            PlaybackStateHolder.currentlyPlayingEpisodeId = previousClaim
                            PlaybackMessages.message.value = cannotCast(title)
                            return@launch
                        }
                        if (!isCasting && !isReopening && mustAskToStream(episodeId, playUri.toString())) {
                            PlaybackStateHolder.currentlyPlayingEpisodeId = previousClaim
                            reportBlocked(BlockedStream(episodeId, title, queueIndex, startAtMs = startAtMs))
                            return@launch
                        }
                        clearBlocked()
                        queueIndex?.let { moveQueueTo(it, episodeId) }
                        val meta = MediaMetadata.Builder()
                            .setTitle(title)
                            .setArtist(item.feedTitleSnapshot.ifBlank { null })
                            .build()
                        loadOptions(episodeId, feedId = -1L)
                        currentEpisodeId = episodeId
                        val loadedItem = MediaItem.Builder()
                            .setMediaId(episodeId.toString())
                            .setUri(if (isCasting) streamUri else playUri)
                            .setMediaMetadata(meta)
                        if (isCasting) loadedItem.setMimeType(CastMedia.contentType("", streamUri.toString()))
                        load(loadedItem.build(), positionMs = 0L, play = play, prepare = play || (isReopening && fileUri != null && !isCasting))
                        return@launch
                    }
                }
                // All fallbacks exhausted. Go on with the queue; what was playing plays on when nothing follows.
                PlaybackStateHolder.currentlyPlayingEpisodeId = previousClaim
                queueIndex?.let { moveQueueTo(it, episodeId) }   // so "next" gets past it
                val items = snapshot?.let { queueSnapshotDao.getSnapshotItemsList(it.id) }.orEmpty()
                val hasNext = queueIndex != null && playNextUnfinished(items, queueIndex)
                reportCannotPlay(
                    item?.episodeTitleSnapshot?.ifBlank { null } ?: "The episode", "it is no longer available", hasNext
                )
                return@launch
            }

            if (isCasting && !CastMedia.canCast(episode.url)) {
                PlaybackStateHolder.currentlyPlayingEpisodeId = previousClaim
                PlaybackMessages.message.value = cannotCast(episode.title)
                return@launch
            }
            // A Cast device always fetches the stream itself, over its own connection.
            val source = localSource(episode)
            if (!isCasting && !isReopening && mustAskToStream(episodeId, source)) {
                PlaybackStateHolder.currentlyPlayingEpisodeId = previousClaim
                reportBlocked(BlockedStream(episodeId, episode.title, queueIndex, newQueue, startAtMs = startAtMs))
                return@launch
            }
            clearBlocked()
            newQueue?.let {
                episodeRepository.buildQueueSnapshot(it.playlistId, it.episodeIds, startEpisodeId = episodeId).getOrThrow()
            }
            queueIndex?.let { moveQueueTo(it, episodeId) }

            val playingNow = currentEpisodeId == episodeId && activePlayer.playWhenReady &&
                (activePlayer.playbackState == Player.STATE_READY || activePlayer.playbackState == Player.STATE_BUFFERING)
            val startOver = startAtMs == null && StartOverPolicy.startsOver(
                episode.playState == PlayState.PLAYED, keepPosition, playingNow, isContinuing, episode.playPosition, episode.duration
            )
            loadOptions(episodeId, episode.feedId)
            val savedPosition = if (startOver) 0L else episode.playPosition
            // A timecode is the place the user asked for, also when it is inside the intro
            val startPosition = startAtMs ?: IntroOutroPolicy.startPosition(
                savedPosition, options.skipIntroSeconds, options.skipOutroSeconds, episode.duration
            )
            isIntroUnchecked = startAtMs == null && episode.duration <= 0L && startPosition > savedPosition

            val feed = feedRepository.getFeedById(episode.feedId)
            replayingEpisodeId = if (startOver) episodeId else -1L
            currentEpisodeId  = episodeId
            if (feed?.isVirtualFeed == true) feedRepository.recordStarted(feed.id, episodeId)

            // Per-feed override → global setting → no boost.
            val boostLevel = resolveVolumeBoost(feed?.playbackVolumeBoost ?: 0)
            // Nothing waits from here on, so the device cannot change in between
            // Without playing it is not fetched either: this is the episode to come back to after streams failed
            val isOnPhone = !isCasting && !NetworkPolicy.isHttpUrl(source)   // a download, or a file of a folder
            load(if (isCasting) castItem(episode, feed) else mediaItem(episode, feed, source), startPosition, play = play, prepare = play || (isReopening && isOnPhone))
            if (!isCasting) applyVolumeBoost(boostLevel)
        }
    }

    /** Puts [item] in the active player. */
    private fun load(item: MediaItem, positionMs: Long, play: Boolean, prepare: Boolean = true) {
        // The episode that makes room keeps the place where it is now, not where the last save of every 5 seconds found it
        val before = activePlayer.currentMediaItem?.mediaId?.toLongOrNull()
        if (before != null && before != item.mediaId.toLongOrNull() &&
            (activePlayer.playbackState == Player.STATE_READY || activePlayer.playbackState == Player.STATE_BUFFERING)
        ) {
            val position = activePlayer.currentPosition
            saveScope.launch { episodeRepository.savePlayPosition(before, position) }
        }
        if (isCasting) castDevice?.onLoad()
        activePlayer.playWhenReady = play   // first, because a Cast device decides by it whether to start
        activePlayer.setMediaItem(item, positionMs)
        if (prepare) activePlayer.prepare()   // otherwise the play button does it, see resume
    }

    /** The downloaded file, or else the stream. */
    private suspend fun localSource(episode: EpisodeEntity): String = withContext(Dispatchers.IO) {
        episode.localFilePath?.takeIf { File(it).exists() } ?: episode.url
    }

    private fun mediaItem(episode: EpisodeEntity, feed: FeedEntity?, uri: String): MediaItem = MediaItem.Builder()
        .setMediaId(episode.id.toString())
        .setUri(uri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(episode.title)
                .setArtist(feed?.title)
                .setArtworkUri((episode.imageUrl ?: feed?.imageUrl)?.let { Uri.parse(it) })
                .build()
        )
        .build()

    private fun castItem(episode: EpisodeEntity, feed: FeedEntity?): MediaItem = mediaItem(episode, feed, episode.url)
        .buildUpon().setMimeType(CastMedia.contentType(episode.mimeType, episode.url)).build()

    // ── Pause and resume ──────────────────────────────────────────────────────

    /**
     * Continues the loaded episode, for every play button: the app, headset, Bluetooth, notification and widget.
     * Like a new stream, a paused one asks first when "Stream on Wi-Fi only" is on and the connection is metered,
     * unless the user already chose "Stream anyway" for this episode since playback last stopped.
     * An episode that is already playing is never checked, so losing Wi-Fi does not interrupt it. The same goes
     * for a pause by the system, such as a phone call, after which ExoPlayer continues by itself.
     * A finished episode starts again. With nothing loaded, the last episode is loaded first.
     */
    private fun resume(mobileAllowed: Boolean = false): ListenableFuture<*> {
        streamFailures.reset()
        resumeJob?.cancel()
        val loaded = activePlayer.currentMediaItem
        if (loaded == null) {
            resumeJob = serviceScope.launch { lastPlayed()?.let { (id, queueIndex) -> loadAndPlay(id, queueIndex, isContinuing = true) } }
            return Futures.immediateVoidFuture()
        }
        if (activePlayer.playbackState == Player.STATE_ENDED) {
            loaded.mediaId.toLongOrNull()?.let { loadAndPlay(it, mobileAllowed = mobileAllowed) }
            return Futures.immediateVoidFuture()
        }
        val alreadyPlaying = exoPlayer.playWhenReady &&
            (exoPlayer.playbackState == Player.STATE_READY || exoPlayer.playbackState == Player.STATE_BUFFERING)
        if (isCasting || alreadyPlaying) {
            // A Cast device that stopped by itself needs the episode again
            if (activePlayer.playbackState == Player.STATE_IDLE && currentEpisodeId > 0) {
                loadAndPlay(currentEpisodeId, keepPosition = true)
            } else {
                activePlayer.play()
            }
            return Futures.immediateVoidFuture()
        }
        val item = exoPlayer.currentMediaItem ?: return Futures.immediateVoidFuture()
        val episodeId = item.mediaId.toLong()
        if (mobileAllowed) MobileDataPrompts.allowStream(episodeId)
        val done = SettableFuture.create<Unit>()
        resumeJob = serviceScope.launch {
            // "Delete played episodes" may have removed the file. Media3 rewinds a finished episode before it calls
            // this, so the state alone does not tell.
            if (isFileGone(item)) {
                loadAndPlay(episodeId, mobileAllowed = mobileAllowed)
                return@launch
            }
            val source = item.localConfiguration?.uri?.toString().orEmpty()
            if (mustAskToStream(episodeId, source)) {
                reportBlocked(
                    BlockedStream(
                        episodeId, item.mediaMetadata.title?.toString().orEmpty(), queueCursorAt(episodeId), resume = true
                    )
                )
                return@launch
            }
            clearBlocked()
            if (exoPlayer.currentPosition == 0L && episodeId in episodeRepository.getFinishedIds(listOf(episodeId))) {
                replayingEpisodeId = episodeId
            }
            if (exoPlayer.playbackState == Player.STATE_IDLE) exoPlayer.prepare()   // stopped by an error
            exoPlayer.play()
        }.also { job -> job.invokeOnCompletion { done.set(Unit) } }
        return done
    }

    /**
     * The episode to continue with when the service has just started, and its place in the queue if it has one:
     * where the queue is, or else the episode that the widget shows.
     */
    private suspend fun lastPlayed(): Pair<Long, Int?>? {
        val snapshot = queueSnapshotDao.getActiveSnapshotOnce()
        val item = snapshot?.let { queueSnapshotDao.getSnapshotItemsList(it.id).getOrNull(it.currentItemIndex) }
        if (item != null) return item.episodeId to snapshot.currentItemIndex
        return withContext(Dispatchers.IO) { PlaybackWidgetState.read(this@PlaybackService) }.episodeId.takeIf { it > 0 }?.let { it to null }
    }

    /** With nothing loaded this moves the place where the last episode will continue, as it does when paused. */
    private fun skip(byMs: Long) {
        if (activePlayer.currentMediaItem != null) {
            activePlayer.seekTo((activePlayer.currentPosition + byMs).coerceAtLeast(0))
            return
        }
        resumeJob?.cancel()
        resumeJob = serviceScope.launch {
            val episode = lastPlayed()?.let { (id, _) -> episodeRepository.getEpisodeById(id) } ?: return@launch
            val end = if (episode.duration > 0) episode.duration else Long.MAX_VALUE
            episodeRepository.savePlayPosition(episode.id, (episode.playPosition + byMs).coerceIn(0, end))
        }
    }

    private suspend fun isFileGone(item: MediaItem): Boolean {
        val uri = item.localConfiguration?.uri ?: return false
        return (uri.scheme == null || uri.scheme == "file") &&
            withContext(Dispatchers.IO) { !File(uri.path.orEmpty()).exists() }
    }

    private fun pause() {
        resumeJob?.cancel()
        activePlayer.pause()
    }

    /** Otherwise a finished episode starts again by itself, without asking, as soon as something seeks in it. */
    private fun pauseIfEnded() {
        if (exoPlayer.playbackState == Player.STATE_ENDED) exoPlayer.pause()
    }

    /** An episode finished and nothing follows it. */
    private fun stopAtEnd() {
        MobileDataPrompts.forgetAllowedStreams()
        pauseIfEnded()
    }

    // ── Speed, intro and outro ────────────────────────────────────────────────

    /** The settings for an episode, and every change to them. See [PlaybackSpeedPolicy] for the order of the speeds. */
    private fun optionsFor(playing: NowPlaying): Flow<PlaybackOptions> = combine(
        dataStore.data,
        feedRepository.getFeedByIdFlow(playing.feedId),
        playing.playlistId?.let(playlistRepository::getPlaylistFlow) ?: flowOf(null)
    ) { prefs, feed, playlist ->
        val settings = FeedSettings(feed, prefs)
        PlaybackOptions(
            speed = PlaybackSpeedPolicy.resolve(playlist?.playbackSpeedOverride, feed?.playbackSpeed, prefs[AppSettings.GLOBAL_PLAYBACK_SPEED]),
            skipIntroSeconds = settings.skipIntroSeconds,
            skipOutroSeconds = settings.skipOutroSeconds
        )
    }

    /** Call once the queue is at the episode and before it plays, so it never starts at the speed of the last one. */
    private suspend fun loadOptions(episodeId: Long, feedId: Long) {
        val playlistId = queueSnapshotDao.getActiveSnapshotOnce()?.sourcePlaylistId
            .takeIf { queueCursorAt(episodeId) != null }
        val playing = NowPlaying(episodeId, feedId, playlistId)
        applyOptions(optionsFor(playing).first())
        nowPlaying.value = playing
    }

    private fun applyOptions(new: PlaybackOptions) {
        options = new
        val speed = if (isCasting) {
            new.speed.speed.coerceIn(castDevice!!.speeds)
        } else {
            new.speed.speed
        }
        if (activePlayer.playbackParameters.speed != speed) activePlayer.setPlaybackSpeed(speed)
    }

    /** A new speed is stored where the current one is set: the playlist, the feed or the global setting. */
    private fun changeSpeed(requested: Float) {
        val speed = requested.coerceIn(PlaybackSpeedPolicy.SPEEDS.first(), PlaybackSpeedPolicy.SPEEDS.last())
        activePlayer.setPlaybackSpeed(speed)
        val playing = nowPlaying.value
        val playlistId = playing?.playlistId
        val source = options.speed.source
        serviceScope.launch {
            if (source == PlaybackSpeedPolicy.Source.PLAYLIST && playlistId != null) {
                playlistRepository.setPlaybackSpeed(playlistId, speed)
            } else if (source == PlaybackSpeedPolicy.Source.FEED && playing != null) {
                feedRepository.setPlaybackSpeed(playing.feedId, speed)
            } else {
                dataStore.edit { it[AppSettings.GLOBAL_PLAYBACK_SPEED] = speed }
            }
        }
    }

    /** The start of the loaded episode, after the intro if that is skipped. */
    private fun startOfEpisode(): Long = IntroOutroPolicy.startPosition(
        0L, options.skipIntroSeconds, options.skipOutroSeconds, activePlayer.duration
    )

    private fun finishEarly() {
        if (isCasting) {
            castDevice?.onStopped()
            activePlayer.stop()
            onEpisodeFinished()
        } else {
            exoPlayer.seekTo(exoPlayer.duration)   // the player then reports the end as usual
        }
    }

    /** Finishes the episode when playback reaches the outro. */
    private fun startWatchingForOutro() {
        outroJob?.cancel()
        outroJob = serviceScope.launch {
            while (isActive) {
                val outroStart = IntroOutroPolicy.outroStart(
                    options.skipIntroSeconds, options.skipOutroSeconds, activePlayer.duration
                )
                if (outroDetector.hasReached(activePlayer.currentPosition, outroStart)) finishEarly()
                delay(if (options.skipOutroSeconds > 0) 500L else 5_000L)   // the setting can change while playing
            }
        }
    }

    // ── Cast session management ───────────────────────────────────────────────

    private val castEvents = object : CastDevice.Listener {
        override fun onConnected() = logErrors(TAG, "Switching to the Cast device") { switchToCast() }
        override fun onDisconnected() = logErrors(TAG, "Switching back to the phone") { switchToLocal() }
        override fun onEnded(end: CastDevice.End) = when (end) {
            CastDevice.End.FINISHED -> onEpisodeFinished()
            CastDevice.End.FAILED   -> { serviceScope.launch { skipFailedEpisode("the Cast device cannot open it") }; Unit }
        }
    }

    /**
     * A Cast device is connected. The loaded episode continues there at the same position, and stays paused if it was.
     * With nothing loaded the device waits for the next episode that is played, which [loadAndPlay] sends there.
     *
     * The queue stays in the database and this service sends one episode at a time, as it does on the phone. So next,
     * previous, the speed per feed and everything else that depends on the queue work the same.
     */
    private fun switchToCast() {
        val cast = castDevice ?: return
        if (isCasting) return
        val episodeId = exoPlayer.currentMediaItem?.mediaId?.toLongOrNull()
        val position = exoPlayer.currentPosition
        val wasPlaying = exoPlayer.playWhenReady && exoPlayer.playbackState != Player.STATE_ENDED
        exoPlayer.pause()   // also stores the position
        isCasting = true
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        mediaSession.player = sessionPlayer(cast.player)

        castJob?.cancel()
        castJob = serviceScope.launch {
            // After a lost connection the device has been playing on. Only the device knows how far it is.
            val remoteId = if (wasPlaying) null else cast.loadedEpisodeId()
            if (remoteId != null && (episodeId == null || episodeId == remoteId)) {
                val episode = episodeRepository.getEpisodeById(remoteId) ?: return@launch
                cast.onLoad()
                currentEpisodeId = remoteId
                PlaybackStateHolder.currentlyPlayingEpisodeId = remoteId
                loadOptions(remoteId, episode.feedId)
                if (cast.player.isPlaying) startPositionSaving(remoteId)
                return@launch
            }
            val episode = episodeId?.let { episodeRepository.getEpisodeById(it) } ?: return@launch
            if (!CastMedia.canCast(episode.url)) {
                currentEpisodeId = -1L
                PlaybackStateHolder.currentlyPlayingEpisodeId = -1L
                PlaybackMessages.message.value = cannotCast(episode.title)
                return@launch
            }
            load(castItem(episode, feedRepository.getFeedById(episode.feedId)), position, play = wasPlaying)
        }
    }

    /**
     * The Cast device is disconnected. The episode stays loaded at its position, but paused: the connection can drop
     * by itself, and then the phone must not start to play out loud or use mobile data. [resume] does the rest.
     */
    private fun switchToLocal() {
        if (!isCasting) return
        castJob?.cancel()
        val episodeId = currentEpisodeId
        val position = castDevice?.player?.currentPosition ?: 0L
        val hasPosition = castDevice?.player?.playbackState.let { it == Player.STATE_READY || it == Player.STATE_BUFFERING }
        stopPositionSaving()
        outroJob?.cancel()
        castDevice?.onStopped()
        isCasting = false
        PlaybackStateHolder.isPlaying = false
        mediaSession.player = sessionPlayer(exoPlayer)
        notifyWidget(isPlaying = false)
        if (episodeId <= 0 || !hasPosition) return

        serviceScope.launch {
            episodeRepository.savePlayPosition(episodeId, position)
            val episode = episodeRepository.getEpisodeById(episodeId) ?: return@launch
            val item = mediaItem(episode, feedRepository.getFeedById(episode.feedId), localSource(episode))
            if (isCasting || exoPlayer.currentMediaItem != null) return@launch   // something else started meanwhile
            exoPlayer.playWhenReady = false
            exoPlayer.setMediaItem(item, position)
            applyOptions(options)
        }
    }

    private fun cannotCast(title: String) =
        "\"$title\" is a file on this phone, which a Cast device cannot play. Disconnect to listen to it here."

    // ── Queue navigation ──────────────────────────────────────────────────────

    /**
     * Skip to the previous episode in the queue.
     *
     * Classic double-tap behaviour: if more than 5 s into the current episode, the first tap
     * restarts it. Only a tap within the first 5 s actually goes back one slot.
     * If already at index 0 and within 5 s, restarts it (no wrap-around).
     * The start is after the intro, for a feed that skips it.
     */
    private suspend fun navigatePrevEpisode() {
        if (activePlayer.currentPosition > startOfEpisode() + 5_000L) {
            activePlayer.seekTo(startOfEpisode())
            return
        }
        val snapshot = queueSnapshotDao.getActiveSnapshotOnce() ?: return
        val items    = queueSnapshotDao.getSnapshotItemsList(snapshot.id)
        val prevIndex = snapshot.currentItemIndex - 1
        if (prevIndex < 0) {
            // Already at the start — just restart the episode
            activePlayer.seekTo(startOfEpisode())
            return
        }
        loadAndPlay(items[prevIndex].episodeId, prevIndex)
    }

    /**
     * Skip to the next episode in the queue.
     * No-ops if already at the last item (no wrap-around — matches BP 4.x behaviour).
     * A finished episode plays again: the user asked for that row. Only [playNextUnfinished] passes over it.
     */
    private suspend fun navigateNextEpisode() {
        val snapshot  = queueSnapshotDao.getActiveSnapshotOnce() ?: return
        val items     = queueSnapshotDao.getSnapshotItemsList(snapshot.id)
        val nextIndex = snapshot.currentItemIndex + 1
        if (nextIndex >= items.size) return   // end of queue — stop cleanly
        loadAndPlay(items[nextIndex].episodeId, nextIndex)
    }

    /**
     * Continues by itself with the first episode after [index] that is not finished. Episodes that no longer exist
     * count as not finished: the file or URL kept in the queue may still play.
     *
     * @return false when there is none
     */
    private suspend fun playNextUnfinished(items: List<QueueSnapshotItemEntity>, index: Int): Boolean {
        val finished = episodeRepository.getFinishedIds(items.drop(index + 1).map { it.episodeId })
        val next = (index + 1..items.lastIndex).firstOrNull { items[it].episodeId !in finished } ?: return false
        loadAndPlay(items[next].episodeId, next)
        return true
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

    private suspend fun mustAskToStream(episodeId: Long, source: String): Boolean =
        !MobileDataPrompts.isStreamAllowed(episodeId) && NetworkPolicy.mustAskToStream(source, dataStore.data.first().streamOnWifiOnly, currentConnection())

    /** Asks in the app when it is on screen, and otherwise (screen off, headset, widget) with a notification. */
    private fun reportBlocked(blocked: BlockedStream) {
        if (isCarConnected()) return moveOnInCar(blocked)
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

    /** True when the active network has Wi-Fi or Ethernet transport. Only used to judge playback errors. */
    private fun isOnWifi(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
               caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    // ── Tinkety tonk ──────────────────────────────────────────────────────────

    /** Plays the sign-off when the setting asks for it at this [end], never while casting. Returns whether it played. */
    private suspend fun sayTinketyTonk(end: SignOffPolicy.End): Boolean {
        if (!SignOffPolicy.shouldSay(dataStore.data.first().tinketyTonk, end, isCasting)) return false
        AppLog.d(TAG, "Saying tinkety tonk: $end")
        logErrors(TAG, "Saying tinkety tonk") { signOff.play() }
        return true
    }

    // ── Sleep timer ───────────────────────────────────────────────────────────

    private fun setSleepTimer(timer: SleepTimer) {
        sleepTimerJob?.cancel()
        PlaybackStateHolder.sleepTimer.value = timer
        if (timer !is SleepTimer.At) return   // onEpisodeFinished looks at the end of an episode
        sleepTimerJob = serviceScope.launch {
            delay(timer.remaining(SystemClock.elapsedRealtime()))
            PlaybackStateHolder.sleepTimer.value = SleepTimer.Off
            // By what the player is asked to do: a stream that loads for a moment, the pause between two episodes or a
            // phone call would otherwise let the night go on
            val isLoading = loadJob?.isActive == true
            if (!activePlayer.playWhenReady || activePlayer.playbackState == Player.STATE_IDLE && !isLoading) return@launch   // IDLE: stopped by an error
            if (isLoading) {   // the next episode is on its way
                loadJob?.cancel()
                PlaybackStateHolder.currentlyPlayingEpisodeId = currentEpisodeId
            }
            pause()
            sayTinketyTonk(SignOffPolicy.End.SLEEP_TIMER)
        }
    }

    // ── Position saving ───────────────────────────────────────────────────────

    private fun startPositionSaving(episodeId: Long) {
        positionSaveJob?.cancel()
        positionSaveJob = serviceScope.launch {
            while (isActive) {
                delay(5_000L)
                if (activePlayer.isPlaying) {
                    if (replayingEpisodeId == episodeId) {
                        replayingEpisodeId = -1L
                        episodeRepository.markReplaying(episodeId)
                    }
                    episodeRepository.savePlayPosition(episodeId, activePlayer.currentPosition)
                }
            }
        }
    }

    private fun savePosition(): Job? {
        val episodeId = currentEpisodeId.takeIf { it > 0 } ?: return null
        // A Cast device that has stopped reports position 0. The last one that was stored is at most 5 seconds old.
        if (isCasting && activePlayer.playbackState == Player.STATE_IDLE) return null
        val position = activePlayer.currentPosition
        // Not in the scope of the service: Android can pause and end it in one go, and the place must still be stored.
        // An episode that was deleted meanwhile is left alone by savePlayPosition.
        return saveScope.launch { episodeRepository.savePlayPosition(episodeId, position) }
    }

    private fun stopPositionSaving() {
        positionSaveJob?.cancel()
        positionSaveJob = null
    }

    // ── Widget state bridge ───────────────────────────────────────────────────

    /**
     * Write current playback state to SharedPreferences and broadcast a widget update.
     * Called on every play/pause toggle and on episode transitions. After a stop the widget keeps showing the
     * last episode, which its play button continues.
     */
    private fun notifyWidget(isPlaying: Boolean) {
        serviceScope.launch(Dispatchers.IO) {
            val shownId = currentEpisodeId.takeIf { it > 0 } ?: PlaybackWidgetState.read(this@PlaybackService).episodeId
            val episode = if (shownId > 0) episodeRepository.getEpisodeById(shownId) else null
            val feed = episode?.let { feedRepository.getFeedById(it.feedId) }
            PlaybackWidgetState.write(
                context      = this@PlaybackService,
                episodeId    = if (currentEpisodeId > 0 || episode != null) shownId else -1L,
                episodeTitle = episode?.title ?: "",
                feedTitle    = feed?.title ?: "",
                artUrl       = episode?.let { it.imageUrl ?: feed?.imageUrl },   // as the notification shows it
                isPlaying    = isPlaying
            )
            logErrors(TAG, "Updating the list widget") { FeedListWidgetProvider.notifyUpdate(this@PlaybackService) }
            sendBroadcast(Intent(PlaybackWidgetState.ACTION_WIDGET_UPDATE).apply {
                setPackage(packageName)
            })
        }
    }

    // ── After an episode ──────────────────────────────────────────────────────

    /** Marks the episode as played when it finished by itself, then goes on with the next one if that is enabled. */
    private fun onEpisodeFinished() {
        if (currentEpisodeId <= 0) return
        val episodeId = currentEpisodeId
        serviceScope.launch {
            episodeRepository.finishPlaying(episodeId)

            // Auto-delete played — remove file immediately if the setting is on and
            // the episode is not protected (deleteDownload enforces the isProtected veto).
            val feed = episodeRepository.getEpisodeById(episodeId)?.let { feedRepository.getFeedById(it.feedId) }
            // Not while it waits in Up next once more: nothing automatic deletes an episode that is there
            val waitsAgain = episodeId in queueSnapshotDao.getWaitingEpisodeIds()
            if (!waitsAgain && feed?.keepsAllDownloads != true && FeedSettings(feed, dataStore.data.first()).autoDeletePlayed) {   // see CleanupPolicy
                episodeRepository.deleteEpisodeFile(episodeId)
            }

            val isSleepTime = PlaybackStateHolder.sleepTimer.value == SleepTimer.EndOfEpisode
            if (isSleepTime) setSleepTimer(SleepTimer.Off)

            // "Tinkety tonk" after every episode comes before the next one starts, and only once at the end of the queue
            val saidAfterEpisode = sayTinketyTonk(SignOffPolicy.End.EPISODE)
            if (currentEpisodeId != episodeId) return@launch   // the user started something else meanwhile
            // Paused during the sign-off, by the user or by the sleep timer: then nothing follows
            if (saidAfterEpisode && !isCasting && !exoPlayer.playWhenReady) return@launch
            suspend fun stopAtEnd() {
                this@PlaybackService.stopAtEnd()
                if (!saidAfterEpisode) sayTinketyTonk(if (isSleepTime) SignOffPolicy.End.SLEEP_TIMER else SignOffPolicy.End.QUEUE)
            }

            if (isSleepTime) {
                stopAtEnd()
                return@launch
            }

            val continuous = dataStore.data.first()[AppSettings.CONTINUOUS_PLAYBACK] ?: true
            if (!continuous) {
                stopAtEnd()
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
                    AppLog.w(TAG, "Snapshot cursor mismatch: cursor=$snapshotIndex episodeId=$episodeId — falling back to search")
                    items.indexOfFirst { it.episodeId == episodeId }
                }
                if (currentIndex >= 0) {
                    // "Go on with the next episode" of the playlist the queue was started from
                    val playlist = snapshot.sourcePlaylistId?.let { playlistRepository.getPlaylistById(it) }
                    if (playlist?.continueOnComplete == false) {
                        stopAtEnd()
                        return@launch
                    }
                    // Episode was playing from the queue — advance, or stop at the end (no wraparound).
                    if (!playNextUnfinished(items, currentIndex)) stopAtEnd()
                    return@launch
                }
                // Episode not found in queue — fall through to feed-based advance below.
            }

            // Fallback: no active queue, or episode played outside queue.
            // Use the feed's play order.
            val finished = episodeRepository.getEpisodeById(episodeId) ?: return@launch
            if (feed?.isVirtualFeed == true) {   // the parts of a book go on as its screen shows them
                val shown = FeedSort.sort(episodeRepository.getSummariesForFeed(feed.id).first(), FeedSort.of(feed))
                val nextId = FeedPlayOrder.nextInFolder(episodeId, shown)
                if (nextId != null) loadAndPlay(nextId) else stopAtEnd()
                return@launch
            }
            val nextEpisode = FeedSettings(feed, dataStore.data.first()).nextEpisode
            if (nextEpisode == NextEpisode.AS_SHOWN) {
                val list = FeedEpisodeList.of(FeedSort.sort(episodeRepository.getSummariesForFeed(finished.feedId).first(), FeedSort.of(feed)))
                val nextId = FeedPlayOrder.nextShown(episodeId, list.shown(isExpanded = list.collapsed.any { it.id == episodeId }))
                if (nextId != null) loadAndPlay(nextId) else stopAtEnd()
                return@launch
            }
            suspend fun after(episode: EpisodeEntity) = if (nextEpisode == NextEpisode.NEWER)
                episodeRepository.getNextNewerEpisode(episode.feedId, episode.pubDate)
            else
                episodeRepository.getNextOlderEpisode(episode.feedId, episode.pubDate)
            var next = after(finished)
            while (next?.isFinished == true) next = after(next)

            if (next != null) loadAndPlay(next.id) else stopAtEnd()
        }
    }

    /**
     * Says why the episode cannot play and goes on with the next item in the queue, rather than stalling.
     * Does NOT mark the failed episode as PLAYED. Without a next item the player stays stopped.
     */
    private suspend fun skipFailedEpisode(reason: String) {
        val failedId = currentEpisodeId
        if (failedId <= 0) return
        episodeRepository.setPlaybackError(failedId, reason)
        val title = episodeRepository.getEpisodeById(failedId)?.title
            ?: activePlayer.currentMediaItem?.mediaMetadata?.title?.toString() ?: "The episode"
        val snapshot = queueSnapshotDao.getActiveSnapshotOnce()
        val items = snapshot?.let { queueSnapshotDao.getSnapshotItemsList(it.id) }.orEmpty()
        val cursor = snapshot?.currentItemIndex ?: -1
        val currentIndex = if (items.getOrNull(cursor)?.episodeId == failedId) cursor
                           else items.indexOfFirst { it.episodeId == failedId }
        val hasNext = currentIndex >= 0 && playNextUnfinished(items, currentIndex)
        reportCannotPlay(title, reason, hasNext)
    }

    /**
     * The second stream in a row that could not be reached. The player stops and goes back to [firstId], the first of them,
     * so the place in Up next is kept. It is loaded without being fetched; the play button tries it again.
     */
    private suspend fun stopAfterFailures(firstId: Long, reason: String) {
        val failedId = currentEpisodeId
        if (failedId <= 0) return
        episodeRepository.setPlaybackError(failedId, reason)
        val title = episodeRepository.getEpisodeById(failedId)?.title ?: "The episode"
        AppLog.w(TAG, "Cannot play episode $failedId either: $reason. Stopping at episode $firstId")
        PlaybackMessages.message.value = FailureReasons.sentence("Cannot play \"$title\"", reason) +
            " The episode before it could not be played either, so your internet connection may not be working. Press play to try again."
        val snapshot = queueSnapshotDao.getActiveSnapshotOnce()
        val items = snapshot?.let { queueSnapshotDao.getSnapshotItemsList(it.id) }.orEmpty()
        val cursor = (snapshot?.currentItemIndex ?: -1).coerceAtMost(items.lastIndex)
        val index = (cursor downTo 0).firstOrNull { items[it].episodeId == firstId }
        if (episodeRepository.getEpisodeById(firstId) != null) loadAndPlay(firstId, queueIndex = index, keepPosition = true, play = false)
    }

    private fun reportCannotPlay(title: String, reason: String, hasNext: Boolean) {
        AppLog.w(TAG, "Cannot play episode $currentEpisodeId: $reason, next=$hasNext")
        val text = FailureReasons.sentence("Cannot play \"$title\"", reason) + if (hasNext) " Going on with the next episode." else ""
        if (isCarConnected()) tellCar(text) else PlaybackMessages.message.value = text
    }

    // ── Player events ─────────────────────────────────────────────────────────

    private val exoListener = PlayerListener { !isCasting }
    private val castListener = PlayerListener { isCasting }

    /** Events count only from the player in use: the other one is being emptied or loaded. */
    private inner class PlayerListener(private val isActive: () -> Boolean) : Player.Listener {

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isActive()) return
            PlaybackStateHolder.isPlaying = isPlaying
            if (isPlaying) {
                streamFailures.reset()
                if (currentEpisodeId > 0) {
                    val playingId = currentEpisodeId
                    serviceScope.launch { episodeRepository.setPlaybackError(playingId, null) }
                    startPositionSaving(playingId)
                }
                startWatchingForOutro()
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
                outroJob?.cancel()
                stopPositionSaving()
                // Save position immediately on pause — guard against ghost writes on deleted episodes.
                savePosition()
            }
            notifyWidget(isPlaying)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (!isActive()) return
            if (isCasting && mediaItem == null) return   // ended, or the next one is on its way
            currentEpisodeId = mediaItem?.mediaId?.toLongOrNull() ?: -1L
            outroDetector.reset()
            notifyWidget(activePlayer.isPlaying)
        }

        override fun onTracksChanged(tracks: Tracks) {
            PlaybackStateHolder.isVideoWithoutPicture.value = !isCasting && tracks.containsType(C.TRACK_TYPE_VIDEO)
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int
        ) {
            if (isActive() && reason == Player.DISCONTINUITY_REASON_SEEK) outroDetector.reset()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (!isActive()) return
            // A Cast device takes the speed only once the episode is loaded
            if (isCasting && playbackState == Player.STATE_READY) applyOptions(options)
            val isLoaded = playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED
            if (isLoaded && isIntroUnchecked && activePlayer.duration > 0) {
                isIntroUnchecked = false
                if (startOfEpisode() == 0L) {   // shorter than its intro, so it may even have "ended" already
                    activePlayer.seekTo(0L)
                    return
                }
            }
            if (playbackState == Player.STATE_ENDED) onEpisodeFinished()
        }

        override fun onPlayerError(error: PlaybackException) {
            // Stop unconditionally — leaves the player in STATE_IDLE with no automatic retry.
            AppLog.w(TAG, "Playback error ${error.errorCodeName}", error)
            activePlayer.stop()

            // Through OkHttp a server that sends nothing shows as "connection failed", with the timeout deeper down
            val causes = generateSequence<Throwable>(error) { it.cause }.take(10).toList()
            val errorCode = if (causes.any { it is java.net.SocketTimeoutException }) PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT else error.errorCode
            // Q12: network-aware error handling + queue skip on content errors.
            val isNetworkError = errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                    || errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
            if (isNetworkError && currentConnection() == Connection.NONE) {
                reportOffline()
                return
            }
            // Content error (bad URL, HTTP 404, codec failure) OR a network error
            // where we still have connectivity (server-side problem).
            val status = generateSequence<Throwable>(error) { it.cause }
                .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
            val reason = FailureReasons.forPlayback(errorCode, status)
            val url = activePlayer.currentMediaItem?.localConfiguration?.uri?.toString()
            val didNotConnect = errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
            // A Cast device has a DNS server of its own, so the phone cannot tell for it
            if (!didNotConnect || isCasting || url == null || !NetworkPolicy.isHttpUrl(url)) {
                onCannotPlay(reason, isNetworkError)
                return
            }
            val failedId = currentEpisodeId
            serviceScope.launch {
                val found = linkCheck.follow(url).problem
                // The user can have pressed play again by now, or started something else
                if (currentEpisodeId != failedId || activePlayer.playbackState != Player.STATE_IDLE) return@launch
                when {
                    found == FailureReasons.NO_CONNECTION                        -> reportOffline()
                    found != null && FailureReasons.hostIn(found) != null -> onCannotPlay(found, isNetworkError)
                    else                                                         -> onCannotPlay(reason, isNetworkError)
                }
            }
        }

        /** The next episode would fail as well. This one stays loaded, so play continues it once the connection is back. */
        private fun reportOffline() {
            PlaybackMessages.message.value = "No connection. Press play to continue when you are online again."
        }

        private fun onCannotPlay(reason: String, isNetworkError: Boolean) {
            if (isNetworkError && !isOnWifi() && !FailureReasons.isBlocked(reason)) {
                // The server, or poor mobile reception. In that case the whole queue would fail one by one.
                val failedId = currentEpisodeId
                val title = activePlayer.currentMediaItem?.mediaMetadata?.title ?: "the episode"
                PlaybackMessages.message.value = FailureReasons.sentence("Cannot play \"$title\"", reason) +
                    " Your connection may also be too weak. Press play to try again."
                serviceScope.launch { episodeRepository.setPlaybackError(failedId, reason) }
                return
            }
            // On Wi-Fi it can be this one server. But when the next stream fails too, with nothing played in between, it is
            // more likely the internet behind the Wi-Fi, and every episode of Up next would fail in turn.
            val backTo = if (isNetworkError && !FailureReasons.isBlocked(reason)) streamFailures.failed(currentEpisodeId) else null
            serviceScope.launch { if (backTo != null) stopAfterFailures(backTo, reason) else skipFailedEpisode(reason) }
        }
    }
}
