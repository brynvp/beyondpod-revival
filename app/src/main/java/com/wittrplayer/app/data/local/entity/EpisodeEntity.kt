package com.wittrplayer.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "episodes",
    foreignKeys = [ForeignKey(
        entity = FeedEntity::class,
        parentColumns = ["id"],
        childColumns = ["feedId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [
        Index("feedId"),
        Index("guid"),
        Index("pubDate"),
        Index("playState"),
        Index("downloadState"),   // getDownloadedSummaries() global scan
        Index("downloadedAt"),    // sort order for downloaded episodes
        Index("isStarred"),       // getStarredEpisodes() global scan
        Index("lastPlayed"),      // getRecentlyPlayed() sort order
        // Compound indices for efficient feed-scoped queries (§13 mandatory)
        Index(value = ["feedId", "pubDate"]),
        Index(value = ["feedId", "playState"]),
        Index(value = ["feedId", "downloadState"]),
        Index(value = ["feedId", "guid"], unique = true),
        Index(value = ["feedId", "url"]),
        Index("downloadId"),
        Index("isInMyEpisodes")
    ]
)
data class EpisodeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val feedId: Long,
    val guid: String,                         // RSS GUID, unique within a feed. Never empty: the address if there is none
    val title: String,
    val description: String = "",
    val htmlDescription: String = "",         // Raw HTML show notes
    val descriptionLinks: String? = null,     // where the links in [description] go, see LinkedText
    val pubDate: Long = 0L,                   // epoch millis
    val url: String,                          // Enclosure / stream URL
    val mimeType: String = "audio/mpeg",
    val fileSizeBytes: Long = 0L,
    val duration: Long = 0L,                  // millis, 0 = unknown
    val imageUrl: String? = null,             // Episode artwork (overrides feed art)
    val author: String = "",
    val chapterUrl: String? = null,           // Podcast namespace chapters URL
    val transcriptUrl: String? = null,
    val link: String? = null,                 // Web page of the episode, for sharing

    // Playback state
    // ARCHIVED = episode no longer appears in feed XML but was previously downloaded/known.
    val playState: PlayState = PlayState.NEW,
    val playPosition: Long = 0L,              // millis resume position (saved every 5s + on pause)
    val playedFraction: Float = 0f,           // 0.0–1.0 — used for "Played Portion" sort order
    val playCount: Int = 0,                  // How often it was played until 90% or the end
    val lastPlayed: Long? = null,            // When that last happened
    val isStarred: Boolean = false,           // "Favourite" in v4+
    // isProtected = the original BeyondPod "locked" flag.
    // TRUE = never auto-delete under any circumstances, regardless of cleanup rules or episode age.
    // Overrides ALL cleanup policies. No exceptions.
    val isProtected: Boolean = false,
    val isArchived: Boolean = false,          // Episode no longer in feed; local copy still exists
    val lastAccessed: Long? = null,

    // Download state
    val downloadState: DownloadStateEnum = DownloadStateEnum.NOT_DOWNLOADED,
    val localFilePath: String? = null,
    val filePath: String? = null,             // Only in a folder feed: the place in the folder, for example "CD1/01.mp3"
    val downloadedAt: Long? = null,
    // The ID of a download in Android's DownloadManager, which the app used until 2026-12-24. Only means something at the
    // first start after an update from such a version, see SystemDownloads. Null for every download since.
    val downloadId: Long? = null,
    val downloadError: String? = null,        // Why the last download failed, in words. Only means something while FAILED
    val playbackError: String? = null,        // Why it could not be played, in words, until it plays again
    val downloadProgress: Int = 0,            // 0–100
    // True when the user started this download, false when auto-download did. Set on every enqueue.
    // Automatic cleanup never deletes a manual download before it is played (§0.4 "User always wins").
    @ColumnInfo(defaultValue = "0")
    val isManualDownload: Boolean = false,
    // True when a manual download started on an episode that was already PLAYED, until it is played again.
    // Without it, cleanup would delete an old favourite as soon as it finished downloading again.
    @ColumnInfo(defaultValue = "0")
    val replayPending: Boolean = false,
    // The user agreed to mobile data for this download, although "Download on Wi-Fi only" is on
    @ColumnInfo(defaultValue = "0")
    val downloadMobileAllowed: Boolean = false,
    // How often in a row the connection broke, and when to try again. See DownloadRunner.
    @ColumnInfo(defaultValue = "0")
    val downloadAttempts: Int = 0,
    val downloadRetryAt: Long? = null,
    // How often feed updates tried a failed download of the user again, since the user last asked for it
    @ColumnInfo(defaultValue = "0")
    val downloadRetries: Int = 0,
    // Not used. What an unfinished download has is in its PartFile.
    val downloadBytesDownloaded: Long = 0L,
    val downloadTotalBytes: Long = 0L,

    // INTENTIONALLY NO isInQueue / queuePosition FIELDS ON THIS ENTITY.
    // The active queue is owned exclusively by QueueSnapshotEntity + QueueSnapshotItemEntity.
    // To determine whether an episode is in the current queue, query the active snapshot.

    // Metadata
    val isInMyEpisodes: Boolean = false,
    val addedToMyEpisodes: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Episode play states. All transitions are reversible.
 *   NEW → IN_PROGRESS (playback starts)
 *   IN_PROGRESS → PLAYED (playback reaches ≥90% or user marks played)
 *   IN_PROGRESS → NEW (user marks unplayed)
 *   PLAYED → NEW (user marks unplayed)
 *   ANY → SKIPPED (user explicitly skips without playing)
 */
enum class PlayState { NEW, IN_PROGRESS, PLAYED, SKIPPED }

/**
 * A feed that streams its newest episodes marks them QUEUED. Nothing is downloading, so the user can still download such
 * an episode.
 */
val EpisodeEntity.isQueuedForStreaming: Boolean
    get() = downloadState == DownloadStateEnum.QUEUED

/** Waiting or downloading now. */
val EpisodeEntity.isOnItsWay: Boolean
    get() = downloadState == DownloadStateEnum.DOWNLOADING

/** What [EpisodeEntity.downloadError] says after the user cancelled the download. */
const val DOWNLOAD_CANCELLED = "you cancelled it"

/** Stored as FAILED, which keeps auto-download from starting it again, but it is no problem to warn about. */
val EpisodeEntity.isDownloadCancelled: Boolean
    get() = downloadState == DownloadStateEnum.FAILED && downloadError == DOWNLOAD_CANCELLED

/** The state for a list to show: one that only waits to be streamed, or was cancelled, is simply not downloaded. */
val EpisodeEntity.shownDownloadState: DownloadStateEnum
    get() = if (isQueuedForStreaming || isDownloadCancelled) DownloadStateEnum.NOT_DOWNLOADED else downloadState

/** False for a played episode that the user downloaded again: that one waits to be replayed. */
val EpisodeEntity.isFinished: Boolean
    get() = playState == PlayState.PLAYED && !replayPending

enum class DownloadStateEnum {
    NOT_DOWNLOADED,
    QUEUED,           // Only marked for streaming, see isQueuedForStreaming
    DOWNLOADING,      // Waits for its turn or downloads now, see DownloadRunner
    DOWNLOADED,       // Complete, localFilePath is valid
    FAILED,           // The last attempt failed, downloadError says why
    DELETED           // Was downloaded, file explicitly deleted; record kept for history
}

/** What [com.wittrplayer.app.data.repository.DownloadRunner] needs to know about an episode that is DOWNLOADING. */
data class DownloadClaim(
    val id: Long, val feedId: Long, val isManualDownload: Boolean, val downloadMobileAllowed: Boolean, val downloadAttempts: Int,
    val downloadRetryAt: Long?
)
