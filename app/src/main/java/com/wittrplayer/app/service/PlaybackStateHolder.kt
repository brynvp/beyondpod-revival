package com.wittrplayer.app.service

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Lightweight singleton bridge so DownloadRepositoryImpl can check whether a given episode
 * is currently loaded in PlaybackService before soft-deleting its file.
 *
 * Written by PlaybackService.loadAndPlay() as soon as an episode is claimed for playback.
 * Cleared in PlaybackService.onDestroy() and whenever a claim is abandoned (episode row gone,
 * Wi-Fi-only block, no fallback available).
 *
 * Read by DownloadRepositoryImpl.applyRetentionCleanup() to enforce the
 * "never delete the currently-playing episode" guard (FEED_DOWNLOAD_AUDIT Q9).
 *
 * @Volatile ensures visibility across threads (Dispatchers.IO vs Main).
 */
object PlaybackStateHolder {
    @Volatile var currentlyPlayingEpisodeId: Long = -1L

    /** False while paused or stopped. A playlist with auto-play does not interrupt an episode that is playing. */
    @Volatile var isPlaying: Boolean = false

    /** The running sleep timer, for the player to show. Only PlaybackService changes it. */
    val sleepTimer = MutableStateFlow<SleepTimer>(SleepTimer.Off)

    /**
     * True while the loaded episode has a picture that the app does not show: it plays the sound only. The file itself
     * decides, because feeds and phones also call some audio files video. A Cast device does show the picture.
     */
    val isVideoWithoutPicture = MutableStateFlow(false)

    /** Stores the position of the episode that was stopped last. Wait for it before replacing the database. */
    @Volatile var savingPosition: Job? = null
}
