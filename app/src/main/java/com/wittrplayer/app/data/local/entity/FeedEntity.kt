package com.wittrplayer.app.data.local.entity

import com.wittrplayer.app.data.parser.Funding
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "feeds",
    indices = [
        Index("primaryCategoryId"),   // §13 mandatory — feeds by category look-up
        Index("downloadStrategy"),    // §13 mandatory — batch download strategy scans
        Index("url"),
        Index("urlKey", unique = true)
    ]
)
data class FeedEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,                          // Canonical RSS/Atom URL
    // What makes the address unique, see FeedUrl.key. FeedDao sets it whenever it stores an address.
    @ColumnInfo(defaultValue = "")
    val urlKey: String = "",
    val title: String,
    val description: String = "",
    val imageUrl: String? = null,
    val author: String = "",
    val website: String = "",
    val language: String = "",

    // IMPORTANT: Each feed can belong to UP TO 2 categories (BeyondPod original behaviour).
    // Primary category drives display position in navigator. Secondary is additive only.
    // Stored in FeedCategoryCrossRef join table — these fields are denormalised caches only.
    val primaryCategoryId: Long? = null,      // Drives navigator placement
    val secondaryCategoryId: Long? = null,    // Optional second category membership

    // True = virtual folder feed. Its episodes are the user's own files, so every function that downloads, deletes or
    // reconciles files must leave these feeds alone.
    val isVirtualFeed: Boolean = false,
    val virtualFeedFolderPath: String? = null,// Folder path for virtual feeds
    // The folder that the user picked to add every book in it. The app looks there for new books
    val folderRoot: String? = null,
    // The user chose "Add everything as one". Otherwise only parts such as "CD1" belong to the folder, see AudioBooks
    @ColumnInfo(defaultValue = "0")
    val includesSubfolders: Boolean = false,
    // "Add as a folder" (§7.1): one entry in the lists that holds the books in its subfolders. In a book this is the ID of that entry, and
    // its place there, such as "Douglas Adams/Book 1". The entry itself has the place "", see isBookFolder.
    val inFolder: Long? = null,
    val pathInFolder: String? = null,
    // For "Continue" with a folder on the phone: when a file of it was last started, and which one
    val lastPlayedAt: Long? = null,
    val lastPlayedEpisodeId: Long? = null,
    val sortOrder: Int = 0,                   // The place in the lists, from 1. New feeds go to the end
    val priority: Int = 0,                    // 0=Normal, 1=High — affects SmartPlay ordering tiebreaks

    // HTTP Authentication (per-feed for premium/paywalled feeds)
    // authPassword is NOT stored in FeedEntity — it lives in EncryptedSharedPreferences.
    val authUsername: String? = null,
    val hasAuthPassword: Boolean = false,

    // Update settings (per-feed, can override global)
    // false = the user stopped the updates of this podcast, null = it follows the global setting. See isUpdateStopped
    val autoUpdate: Boolean? = null,
    val updateIntervalMinutes: Int? = null,   // null = use category/global
    val updateSchedule: String? = null,       // JSON: scheduled update times

    // Download settings (per-feed). FeedSettings combines these and the playback settings with the global ones.
    val downloadStrategy: DownloadStrategy = DownloadStrategy.GLOBAL,
    val downloadCount: Int? = null,           // null = use global setting
    val maxEpisodesToKeep: Int? = null,       // null = use global; 0 = keep all
    val downloadOnlyOnWifi: Boolean? = null,  // null = use global
    val allowCleanupForManual: Boolean = false,
    // "Add new downloads to My Episodes" (§7.5). Only used by the strategies that download the newest episodes.
    val autoAddToMyEpisodes: Boolean? = null, // null = use global
    val autoDeletePlayed: Boolean? = null,    // null = use global
    // "After an episode, play", null = use global. The column is older than the third choice, see [NextEpisode.stored].
    @ColumnInfo(name = "newerEpisodeNext") val nextEpisode: NextEpisode? = null,

    // Playback settings (per-feed override)
    val playbackSpeed: Float? = null,         // null = use global; range 0.5x–4.0x
    val skipIntroSeconds: Int? = null,        // Skip first N seconds of every episode; null = use global
    val skipOutroSeconds: Int? = null,        // Skip last N seconds; null = use global
    // Volume boost — implemented via Android LoudnessEnhancer (NOT player.volume > 1.0f).
    // 0 = use global setting, 1 = no boost (0dB), 2–10 = increasing gain (~1dB per step, max 10dB).
    val playbackVolumeBoost: Int = 0,

    // "Sort by" on the screen of the podcast (null = not chosen, see FeedSort)
    val episodeSortOrder: EpisodeSortOrder? = null,
    // What that screen shows of the episodes (null = all of them)
    val episodeFilter: EpisodeFilter? = null,
    // The publisher's link for support (podcast:funding) and their wording for it, as the feed has them now. See Funding
    val fundingUrl: String? = null,
    val fundingText: String? = null,

    // Display
    val displayType: Int = 0,                 // 0=Card Type 1, 1=Card Type 2, 2=Card Type 3
    val showDescription: Boolean = true,
    val useCustomImage: Boolean = false,
    val customImagePath: String? = null,

    // Feed state
    val lastUpdated: Long = 0L,               // epoch millis
    val lastUpdateFailed: Boolean = false,
    val lastUpdateError: String? = null,
    // What is wrong with the podcast itself, once that is certain. FeedHealth decides, and a refresh that works clears it.
    val problem: FeedProblem? = null,
    val failingSince: Long? = null,           // since when every answer pointed to such a problem
    val problemCheckedAt: Long? = null,       // when it was last confirmed
    // What the server said about the version of the feed that is stored (FeedMark), and when the feed was last fetched in full.
    // With them an update asks whether anything changed, see FeedFetchPolicy.
    val etag: String? = null,
    val lastModified: String? = null,
    val lastFullFetchAt: Long? = null,
    val useGoogleProxy: Boolean = false,

    // "Delete episodes older than": null = use global, 99999 = never (BeyondPod's sentinel value)
    val maxTrackAgeDays: Int? = null,

    // Feed fingerprinting / duplicate detection method
    //   -1 = virtual folder feed
    //    1 = hash-based fingerprinting
    //    2 = GUID-based fingerprinting (default for RSS feeds)
    val fingerprintType: Int = 2,

    // speedIndex: 0-based index into speed lookup table; -1 = use global
    val audioSettingsSpeedIndex: Int = -1,

    // Tracking
    val createdAt: Long = System.currentTimeMillis(),
    val isHidden: Boolean = false,

    // gpodder sync
    val gpodderSubscribed: Boolean = true
) {
    /** The user keeps this podcast as it is: no more feed checks and no automatic downloads, until they turn updates on again. */
    val isUpdateStopped: Boolean get() = autoUpdate == false

    /** An entry that holds books. Its own episodes are the files directly in it. */
    val isBookFolder: Boolean get() = inFolder == null && pathInFolder != null

    /** Nothing is deleted automatically: files of a podcast that is gone or stopped may never be downloaded again. */
    val keepsAllDownloads: Boolean get() = isVirtualFeed || problem != null || isUpdateStopped

    /** "Support this show", when the feed carries a link for it that can be opened. Never for a folder on the phone. */
    val funding: Funding? get() = if (isVirtualFeed) null else Funding.of(fundingUrl, fundingText)
}

/**
 * Download strategy controls how this feed's episodes are auto-downloaded.
 *
 * GLOBAL            — inherit from global/category settings
 * DOWNLOAD_NEWEST   — always get the N most recent episodes (good for news feeds).
 * DOWNLOAD_IN_ORDER — start with OLDEST episodes and work forward (good for serial content).
 * STREAM_NEWEST     — create streamable references instead of downloading files.
 * MANUAL            — no automatic downloading; user triggers all downloads manually.
 */
enum class DownloadStrategy {
    GLOBAL, DOWNLOAD_NEWEST, DOWNLOAD_IN_ORDER, STREAM_NEWEST, MANUAL
}
