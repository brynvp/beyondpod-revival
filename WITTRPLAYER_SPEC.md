# WittrPlayer — Full Technical Specification

> **For Claude Code**: This document is the authoritative blueprint for the WittrPlayer Android app. Build every feature described here unless explicitly marked `[FUTURE]`. Where implementation detail is not prescribed, use idiomatic modern Android. Never deviate from the architecture or data model without strong reason.

---

## 0. Design Philosophy (Read Before Writing Any Code)

BeyondPod was not merely a podcast app. It was a **deterministic, user-controlled, offline-first media system**. Every architectural decision must be tested against these three principles:

### 0.1 Queue-First, Not Feed-First

The active playback queue is the primary object in the system — not the feed list, not episode subscriptions. The user's current listening session is sacred. Feed updates, new downloads, rule changes, and network events must **never mutate the in-progress queue without explicit user action**. Once a queue is built (manually or by SmartPlay), it is a frozen snapshot. The feeds database is just the reservoir from which queues are drawn.

The queue is an internal mechanism. The user sees it only as "Up next", in the right panel.

**The model the user sees**

| Place | What it is |
|---|---|
| Feed | Every episode the podcast has |
| Downloads | What is on the phone and what is coming next, according to the download settings (global, or the feed's own) |
| My Episodes | What the user is going to listen to, in order. New automatic downloads land here, and manual ones when that setting is on. The user can add, remove and reorder |
| Up next | What the player plays after the current episode. It is the right panel (§10), not a screen of its own |

### 0.2 Rules-Driven, Not Subscription-Driven

The system is programmable. Users define rules; the app executes them deterministically. The same rules on the same data must always produce the same queue. There are no recommendations, no algorithmic surprises, no "you might also like". The SmartPlay engine is programmable radio — the user writes the programme.

### 0.3 Offline-First with Deterministic Behaviour

The app must be fully functional with no network connection. Queue, downloads, playback, settings, history — all must work offline. No feature should silently degrade or produce different results based on network state. Streaming-only episodes must be clearly distinguished from downloaded episodes so users know exactly what is available offline.

### 0.4 Corollaries (Claude Code Must Honour These)

- **No surprises**: if an action has a side effect, it must be visible and reversible
- **User always wins**: manual edits always override rule-generated state; the system must never "fight back"
- **Isprotected = inviolable**: a user-protected episode is never auto-deleted under any circumstance. It stays visible and playable
  until the user removes its podcast and confirms that the protected episodes and their files go too
- **Position fidelity**: playback position is saved every 5 seconds and on every pause; data loss of listening progress is a critical bug

---

## Table of Contents

1. [Project Overview](#1-project-overview)
2. [Architecture](#2-architecture)
3. [Module & Package Structure](#3-module--package-structure)
4. [Dependencies (build.gradle.kts)](#4-dependencies)
5. [Data Layer — Room Entities & DAOs](#5-data-layer)
6. [Repository Layer](#6-repository-layer)
7. [Feature Specifications](#7-feature-specifications)
   - 7.1 Feed (Podcast) Management
   - 7.2 Episode Management
   - 7.3 Categories & Virtual Folders
   - 7.4 Smart Playlists
   - 7.5 My Episodes Queue
   - 7.6 Playback Engine
   - 7.7 Download Manager
   - 7.8 Feed Discovery & Search
   - 7.9 Import / Export (OPML & Backup)
   - 7.10 Cross-Device Sync
   - 7.11 Home Screen Widgets
   - 7.12 Android Auto / Car Mode
   - 7.13 Notifications
   - 7.14 Settings
8. [UI Screens & Navigation](#8-ui-screens--navigation)
9. [Services & Background Work](#9-services--background-work)
10. [Permissions & Intent Filters](#10-permissions--intent-filters)
11. [First-Run Onboarding Flow](#11-first-run-onboarding-flow)
12. [Theming & Design System](#12-theming--design-system)
13. [Testing Strategy](#13-testing-strategy)

---

## 1. Project Overview

### What We Are Building

WittrPlayer is a **free, open-source, GPL-licensed** Android podcast manager that faithfully recreates BeyondPod 4.x — one of the most capable podcast apps ever built for Android before it was abandoned. The codebase will be hosted on GitHub, community-maintained, and built entirely with modern Android tech.

### Goals

- Exact functional parity with BeyondPod 4.3.321 (the final release)
- No ads and no paywalls. No telemetry, analytics or tracking today; any would be the owner's explicit decision, something the user switches
  on, and never in the foss build
- GPL-3.0-or-later license, fully open source
- Minimum SDK: API 26 (Android 8.0); Target SDK: API 34
- Kotlin-first, Jetpack Compose UI, single-module to start

### App Identity

| Property | Value |
|---|---|
| Application ID | `com.wittrplayer.app` |
| App Name | `WittrPlayer` |
| Version Name | `5.0.0` |
| Min SDK | 26 |
| Target SDK | 34 |
| License | GPL-3.0-or-later (MIT until 2026-12-23) |

### Key Non-Goals (v1.0)

- No Feedly integration (Feedly API deprecated for free use)
- No Google Cast in v1.0 (add as `[FUTURE]` stub)
- No in-app browser/plugin system

---

## 2. Architecture

### Pattern: Clean Architecture + MVVM

```
┌─────────────────────────────────────────┐
│              UI Layer                   │
│   Compose Screens + ViewModels          │
│   (com.wittrplayer.app.ui.*)            │
├─────────────────────────────────────────┤
│           Domain Layer                  │
│   UseCases + Domain Models              │
│   (com.wittrplayer.app.domain.*)        │
├─────────────────────────────────────────┤
│            Data Layer                   │
│   Repositories + Room + Network         │
│   (com.wittrplayer.app.data.*)          │
├─────────────────────────────────────────┤
│         Infrastructure                  │
│   Services, WorkManager, Widgets        │
│   (com.wittrplayer.app.service.*)       │
└─────────────────────────────────────────┘
```

### Key Architectural Decisions

**State management**: Each screen has a dedicated ViewModel. UI state is modelled as a sealed `UiState<T>` (Loading, Success, Error). All state flows downward as `StateFlow`; all events flow upward as lambdas or `SharedFlow`.

**Navigation**: Single-Activity with Jetpack Navigation Compose. The `NavHost` lives in `MainActivity`. Deep links from intent filters route into the nav graph.

**Dependency Injection**: Hilt (Dagger). All ViewModels use `@HiltViewModel`. All repositories are `@Singleton`. WorkManager workers use `HiltWorker`.

**Async**: Kotlin Coroutines + Flow everywhere. No RxJava. Repository functions return `Flow<T>` for streams and `suspend fun` for one-shots.

**Database**: Room with TypeConverters for enums and complex types. Migrations must be written explicitly — no `fallbackToDestructiveMigration` in production.

**Networking**: OkHttp 4.x + Retrofit for REST. Custom RSS/Atom parser (no third-party RSS lib — too many edge cases). Rome or custom SAX parser for feed parsing.

**Playback**: AndroidX Media3 (ExoPlayer). `MediaSessionService` for background playback.

**Image loading**: Coil 2.x.

---

## 3. Module & Package Structure

### Single Module (v1.0), Logical Package Separation

```
app/
└── src/main/
    ├── java/com/wittrplayer/app/
    │   ├── WittrPlayerApp.kt                 # Hilt application, initialises WorkManager
    │   │
    │   ├── ui/
    │   │   ├── MainActivity.kt               # Single activity, NavHost
    │   │   ├── navigation/
    │   │   │   ├── WittrPlayerNavGraph.kt    # NavHost + all destinations
    │   │   │   └── Screen.kt                 # sealed class for routes
    │   │   ├── screens/
    │   │   │   ├── splash/
    │   │   │   ├── main/                     # MasterView — feed list + episode list
    │   │   │   ├── player/                   # Full-screen player
    │   │   │   ├── feedprops/                # Feed Properties
    │   │   │   ├── categoryprops/            # Category Properties
    │   │   │   ├── smartplaylist/            # Smart Playlist Editor
    │   │   │   ├── playlist/                 # My Episodes / Playlist view
    │   │   │   ├── discover/                 # Discover/Add Feed
    │   │   │   ├── impexp/                   # Import/Export (OPML, Backup)
    │   │   │   ├── settings/                 # Settings screens (nested)
    │   │   │   ├── sync/                     # Cross-Device Sync settings
    │   │   │   ├── downloadqueue/            # Download queue activity
    │   │   │   └── firstrun/                 # First-run wizard
    │   │   ├── components/
    │   │   │   ├── EpisodeCard.kt            # Shared episode card composable
    │   │   │   ├── MiniPlayer.kt             # Persistent mini-player bar
    │   │   │   ├── EpisodeListItem.kt        # Episode row
    │   │   │   └── ...
    │   │   └── theme/
    │   │       ├── Theme.kt
    │   │       ├── Color.kt
    │   │       └── Type.kt
    │   │
    │   ├── domain/
    │   │   ├── model/                        # Pure Kotlin domain models (no Android)
    │   │   │   ├── Feed.kt
    │   │   │   ├── Episode.kt
    │   │   │   ├── Category.kt
    │   │   │   ├── SmartPlaylist.kt
    │   │   │   ├── SmartPlaylistRule.kt
    │   │   │   ├── PlaybackState.kt
    │   │   │   ├── DownloadState.kt
    │   │   │   └── SyncState.kt
    │   │   └── usecase/
    │   │       ├── feed/
    │   │       ├── episode/
    │   │       ├── playlist/
    │   │       ├── playback/
    │   │       ├── download/
    │   │       └── sync/
    │   │
    │   ├── data/
    │   │   ├── local/
    │   │   │   ├── WittrPlayerDatabase.kt
    │   │   │   ├── entity/                   # Room @Entity classes
    │   │   │   ├── dao/                      # Room @Dao interfaces
    │   │   │   └── converter/                # TypeConverters
    │   │   ├── remote/
    │   │   │   ├── feed/
    │   │   │   │   ├── FeedFetcher.kt        # OkHttp feed downloader
    │   │   │   │   └── FeedParser.kt         # RSS/Atom parser
    │   │   │   └── sync/
    │   │   │       └── GpodderApiService.kt  # gpodder.net REST client
    │   │   ├── repository/
    │   │   │   ├── FeedRepository.kt
    │   │   │   ├── EpisodeRepository.kt
    │   │   │   ├── CategoryRepository.kt
    │   │   │   ├── PlaylistRepository.kt
    │   │   │   ├── DownloadRepository.kt
    │   │   │   └── SyncRepository.kt
    │   │   └── prefs/
    │   │       └── AppPreferences.kt         # DataStore Preferences
    │   │
    │   ├── service/
    │   │   ├── playback/
    │   │   │   ├── PlaybackService.kt        # Media3 MediaSessionService
    │   │   │   └── PlaybackNotificationManager.kt
    │   │   ├── download/
    │   │   │   └── DownloadJobs.kt           # Has Android run the app while something downloads (data: DownloadRunner, FileDownloader)
    │   │   ├── update/
    │   │   │   └── FeedUpdateWorker.kt       # Scheduled feed refresh
    │   │   └── sync/
    │   │       └── SyncWorker.kt
    │   │
    │   ├── widget/
    │   │   ├── PlayerWidgetProvider.kt       # AppWidgetProvider base
    │   │   └── WidgetUpdateReceiver.kt
    │   │
    │   └── receiver/
    │       ├── BootReceiver.kt               # Reschedule WorkManager on boot
    │       └── BluetoothReceiver.kt          # Bluetooth connect/disconnect handling
    │
    └── res/
        ├── layout/                           # XML for widgets only (AppWidgetProvider)
        ├── xml/
        │   ├── widget_*.xml                  # AppWidgetProviderInfo for each size
        │   └── backup_rules.xml
        └── values/
```

---

## 4. Dependencies

```kotlin
// build.gradle.kts (app)

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
}

dependencies {
    // Compose BOM
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.activity.compose)
    debugImplementation(libs.compose.ui.tooling)

    // Navigation
    implementation(libs.navigation.compose)

    // Lifecycle + ViewModel
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.hilt.work)
    ksp(libs.hilt.ext.compiler)

    // Room
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // DataStore
    implementation(libs.datastore.preferences)

    // Media3 (ExoPlayer)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.ui)
    implementation(libs.media3.datasource.okhttp)

    // Networking
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.retrofit)
    implementation(libs.retrofit.gson)

    // Coil
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    // WorkManager
    implementation(libs.work.runtime.ktx)

    // Coroutines
    implementation(libs.kotlinx.coroutines.android)

    // Gson
    implementation(libs.gson)

    // AndroidX Core
    implementation(libs.core.ktx)
    implementation(libs.appcompat)

    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.room.testing)
    testImplementation(libs.mockk)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.compose.ui.test.junit4)
}
```

---

## 5. Data Layer

### 5.1 Room Entities

#### FeedEntity

```kotlin
@Entity(tableName = "feeds", indices = [Index("urlKey", unique = true), Index("url")])
data class FeedEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,                          // Canonical RSS/Atom URL
    val urlKey: String,                       // url without scheme, default port, final slash and fragment, host in lower case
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

    val isVirtualFeed: Boolean = false,       // True = virtual folder feed
    val virtualFeedFolderPath: String? = null,// Folder path for virtual feeds
    val folderRoot: String? = null,           // The folder that the user picked, for a book in one of its subfolders
    val includesSubfolders: Boolean = false,  // Everything below the folder is one entry
    val inFolder: Long? = null,               // The folder entry that a book is in. Null = in the list itself
    val pathInFolder: String? = null,         // Its place there, "Author/Book 1". "" for the folder entry itself (isBookFolder)
    val lastPlayedAt: Long? = null,           // Folders only: when a file of it was last started, for "Continue"
    val lastPlayedEpisodeId: Long? = null,    // and which one
    val sortOrder: Int = 0,                   // User-defined sort position within category
    val priority: Int = 0,                    // 0=Normal, 1=High — affects SmartPlay ordering tiebreaks

    // HTTP Authentication (per-feed for premium/paywalled feeds)
    // Original BeyondPod stored per-feed passwords in SharedPreferences under the key
    //   "PRIVATE_FEED_DATA:{feedId}" where feedId was a UUID string.
    // WittrPlayer stores authUsername in FeedEntity (plaintext — username is not sensitive) and
    // authPassword in EncryptedSharedPreferences under key "feed_password_{feedId}" where
    // feedId is the WittrPlayer Long primary key. Never store plaintext passwords in Room.
    val authUsername: String? = null,
    // authPassword is NOT stored in FeedEntity — it lives in EncryptedSharedPreferences.
    // FeedEntity carries only a flag indicating that a password is set.
    val hasAuthPassword: Boolean = false,

    // Update settings (per-feed, can override global)
    val autoUpdate: Boolean? = null,          // false = the user stopped the updates, null = global. See §7.1
    val updateIntervalMinutes: Int? = null,   // null = use category/global
    val updateSchedule: String? = null,       // JSON: scheduled update times

    // Download settings (per-feed)
    // downloadStrategy controls how auto-download works for this feed
    val downloadStrategy: DownloadStrategy = DownloadStrategy.GLOBAL,
    val downloadCount: Int? = null,           // null = use global setting
    val maxEpisodesToKeep: Int? = null,       // null = use global; 0 = keep all
    val downloadOnlyOnWifi: Boolean? = null,  // null = use global
    val allowCleanupForManual: Boolean = false, // Apply cleanup to manually-downloaded episodes too
    val autoAddToMyEpisodes: Boolean = true,    // Finished downloads join My Episodes (newest strategies only, §7.5)

    // Playback settings (per-feed override)
    @ColumnInfo(name = "newerEpisodeNext")
    val nextEpisode: NextEpisode? = null,     // null = use global; stored as 0 = older, 1 = newer, 2 = in the order shown
    val playbackSpeed: Float? = null,         // null = use global; range 0.5x–4.0x
    val skipIntroSeconds: Int = 0,            // Skip first N seconds of every episode
    val skipOutroSeconds: Int = 0,            // Skip last N seconds
    // Volume boost — implemented via Android LoudnessEnhancer (NOT player.volume > 1.0f).
    // 0 = use global setting, 1 = no boost (0dB), 2–10 = increasing gain (~1dB per step, max 10dB).
    // Map to LoudnessEnhancer.setTargetGain(gainMillibels) in PlaybackService. See §7.6.
    val playbackVolumeBoost: Int = 0,

    // Episode sort order override (null = use global preference)
    val episodeSortOrder: EpisodeSortOrder? = null,

    // Display
    val displayType: Int = 0,                 // 0=Card Type 1, 1=Card Type 2, 2=Card Type 3
    val showDescription: Boolean = true,
    val useCustomImage: Boolean = false,
    val customImagePath: String? = null,

    // Feed state
    val lastUpdated: Long = 0L,               // epoch millis
    val lastUpdateFailed: Boolean = false,
    val lastUpdateError: String? = null,
    val problem: FeedProblem? = null,         // CLOSED, NOT_FOUND, REFUSED or NO_EPISODES, see §7.1
    val failingSince: Long? = null,
    val problemCheckedAt: Long? = null,
    val useGoogleProxy: Boolean = false,

    // Episode retention / age limits (per-feed, override global)
    // maxTrackAgeDays: max age in days before episodes are eligible for cleanup.
    // 99999 = keep forever (BeyondPod's sentinel value — confirmed in real DB).
    // Interacts with maxEpisodesToKeep: BOTH must be satisfied to trigger cleanup.
    val maxTrackAgeDays: Int = 99999,

    // Feed fingerprinting / duplicate detection method (from original DB fingerprintType field)
    //   -1 = virtual folder feed (no fingerprinting)
    //    1 = hash-based fingerprinting (byte content hash)
    //    2 = GUID-based fingerprinting (RSS GUID field)
    // WittrPlayer default is GUID-based (2) for RSS feeds; virtual feeds use -1.
    val fingerprintType: Int = 2,

    // Playback speed store — mirrors original audioSettings field format "speedIndex|"
    // speedIndex is a 0-based index into the speed lookup table:
    //   [0.5, 0.6, 0.7, 0.8, 0.9, 1.0, 1.1, 1.2, 1.3, 1.4, 1.5, 1.75, 2.0, 2.5, 3.0]
    // -1 = use global setting (stored in playbackSpeed field as Float for convenience)
    val audioSettingsSpeedIndex: Int = -1,

    // Tracking
    val createdAt: Long = System.currentTimeMillis(),
    val isHidden: Boolean = false,

    // gpodder sync
    val gpodderSubscribed: Boolean = true
)

/**
 * Download strategy controls how this feed's episodes are auto-downloaded.
 *
 * GLOBAL            — inherit from global/category settings
 * DOWNLOAD_NEWEST   — always get the N most recent episodes (good for news feeds).
 *                     Episode cleanup runs BEFORE downloading new ones.
 * DOWNLOAD_IN_ORDER — start with OLDEST episodes and work forward (good for serial content,
 *                     audiobooks, courses). Cleanup does NOT run automatically.
 * STREAM_NEWEST     — create streamable references instead of downloading files. Episodes
 *                     play from URL on-demand; requires internet connection.
 * MANUAL            — no automatic downloading; user triggers all downloads manually.
 *                     Cleanup can optionally be enabled via allowCleanupForManual.
 */
enum class DownloadStrategy {
    GLOBAL, DOWNLOAD_NEWEST, DOWNLOAD_IN_ORDER, STREAM_NEWEST, MANUAL
}
```

#### FeedCategoryCrossRef

```kotlin
/**
 * Supports BeyondPod's original feature: each feed can belong to up to 2 categories.
 * Primary category (isPrimary = true) drives navigator placement.
 * Secondary category makes the feed visible in a second category's episode list.
 *
 * FK policy: CASCADE on feedId (feed deleted → remove cross-ref rows).
 * NO cascade on categoryId — deleting a category must NOT delete feeds or cross-ref rows
 * automatically. The CategoryRepository must manually delete cross-ref rows before deleting
 * the CategoryEntity, then null out primaryCategoryId/secondaryCategoryId on affected FeedEntity
 * rows. This is the "move to Uncategorized" behaviour. See §7.3 Category Deletion. (QA #3a.)
 */
@Entity(
    tableName = "feed_category_cross_ref",
    primaryKeys = ["feedId", "categoryId"],
    foreignKeys = [ForeignKey(
        entity = FeedEntity::class,
        parentColumns = ["id"],
        childColumns = ["feedId"],
        onDelete = ForeignKey.CASCADE   // Cross-ref removed when feed is deleted — correct
    )]
    // NOTE: No FK on categoryId — deliberate. Category deletion is handled manually in
    // CategoryRepository.deleteCategory() to preserve feeds (move to Uncategorized).
)
data class FeedCategoryCrossRef(
    val feedId: Long,
    val categoryId: Long,
    val isPrimary: Boolean = true
)
```

#### EpisodeEntity

```kotlin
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
        Index("feedId", "guid", unique = true),   // since database version 14
        Index("feedId", "url"),
        Index("downloadId"),
        Index("isInMyEpisodes")
    ]
)
data class EpisodeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val feedId: Long,
    val guid: String,                         // RSS GUID — uniqueness key
    val title: String,
    val description: String = "",
    val htmlDescription: String = "",         // Raw HTML show notes
    val pubDate: Long = 0L,                   // epoch millis
    val url: String,                          // Enclosure / stream URL
    val mimeType: String = "audio/mpeg",
    val fileSizeBytes: Long = 0L,
    val duration: Long = 0L,                  // millis, 0 = unknown
    val imageUrl: String? = null,             // Episode artwork (overrides feed art)
    val author: String = "",
    val chapterUrl: String? = null,           // Podcast namespace chapters URL
    val transcriptUrl: String? = null,

    // Playback state
    // ARCHIVED = episode no longer appears in feed XML but was previously downloaded/known.
    //            It can still be downloaded and played, for as long as the publisher's link works.
    val playState: PlayState = PlayState.NEW,
    val playPosition: Long = 0L,              // millis resume position (saved every 5s + on pause)
    val playedFraction: Float = 0f,           // 0.0–1.0 — used for "Played Portion" sort order
    val playCount: Int = 0,
    val lastPlayed: Long? = null,
    val isStarred: Boolean = false,           // "Favourite" in v4+ (was "Lock" in v3)
    // isProtected = the original BeyondPod "locked" flag (tracks.locked column in original DB).
    // TRUE = never auto-delete under any circumstances, regardless of cleanup rules or episode age.
    // Set by user explicitly. Overrides ALL cleanup policies. Survives "delete all played" actions.
    // Must be honoured absolutely — this is a user promise, not a hint. Only "Remove anyway" (§7.1) deletes protected episodes.
    val isProtected: Boolean = false,
    val isArchived: Boolean = false,          // Episode no longer in feed; local copy still exists
    val lastAccessed: Long? = null,           // Last time file was accessed (for storage analytics)

    // Download state
    val downloadState: DownloadStateEnum = DownloadStateEnum.NOT_DOWNLOADED,
    val localFilePath: String? = null,
    val downloadedAt: Long? = null,
    val downloadId: Long? = null,             // Only for downloads that a version before database 22 gave to Android's DownloadManager
    val downloadMobileAllowed: Boolean = false, // The user agreed to mobile data for this download
    val downloadAttempts: Int = 0,            // How often in a row its connection broke
    val downloadRetryAt: Long? = null,        // Not before this time
    val downloadProgress: Int = 0,            // 0–100 (derived from downloadBytesDownloaded/downloadTotalBytes)
    // Partial download tracking — enables resume via HTTP Range header (OkHttp).
    // downloadBytesDownloaded: exact bytes written to disk so far (NOT a percentage).
    //   This maps to original DB column `downloadPortion` which also stores raw bytes.
    //   When downloadBytesDownloaded == fileSizeBytes, the download is complete.
    //   On resume: send `Range: bytes={downloadBytesDownloaded}-` header.
    val downloadBytesDownloaded: Long = 0L,
    val downloadTotalBytes: Long = 0L,        // 0 if unknown (server didn't provide Content-Length)

    // INTENTIONALLY NO isInQueue / queuePosition FIELDS ON THIS ENTITY.
    // The active queue is owned exclusively by QueueSnapshotEntity + QueueSnapshotItemEntity.
    // Episode-level queue flags are a contradiction of the snapshot model: they would become
    // stale the instant a new snapshot is generated, creating a permanent consistency hazard.
    // To determine whether an episode is in the current queue, query the active snapshot:
    //   SELECT * FROM queue_snapshot_items WHERE snapshotId = (active) AND episodeId = :id
    // Do not re-introduce these fields. (QA finding #1, confirmed correct.)

    // Metadata
    val isInMyEpisodes: Boolean = false,
    val addedToMyEpisodes: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Episode play states. Transitions:
 *   NEW → IN_PROGRESS (playback starts)
 *   IN_PROGRESS → PLAYED (playback reaches ≥90% or user marks played)
 *   IN_PROGRESS → NEW (user marks unplayed)
 *   PLAYED → NEW (user marks unplayed — fully reversible)
 *   ANY → SKIPPED (user explicitly skips without playing)
 * Archived is a separate flag (isArchived), not a play state.
 * All transitions are reversible. None are permanent.
 */
enum class PlayState { NEW, IN_PROGRESS, PLAYED, SKIPPED }

enum class DownloadStateEnum {
    NOT_DOWNLOADED,
    QUEUED,           // In WorkManager queue, not started
    DOWNLOADING,      // Actively downloading (progress tracked)
    DOWNLOADED,       // Complete, localFilePath is valid
    FAILED,           // Last attempt failed; retryCount tracked in DownloadQueueEntity
    DELETED           // Was downloaded, file explicitly deleted; record kept for history
}
```

#### Episode Identity & Deduplication Strategy

> **Critical** (QA finding #4): Podcast GUIDs are notoriously unreliable in the wild — publishers reuse them, omit them, or change them when re-uploading episodes. The original BeyondPod supported multiple fingerprinting modes (`fingerprintType` field: -1=virtual, 1=hash, 2=GUID). WittrPlayer must implement a priority-ordered multi-key deduplication strategy at every episode ingestion point (feed refresh, OPML import, legacy backup import).

**Identity resolution priority order (applied in `EpisodeRepository.upsertFromRss()` by `EpisodeMatcher`):**

Each step runs over the whole RSS document before the next one starts, and a stored episode is matched at most once.

**A GUID that several items share.** Some feeds give every item the same GUID: a fixed text, or the address of the website. Where items with one GUID
have different audio, the GUID identifies nothing, and the podcast would show a single episode. Those items get their audio address as their ID before
matching (decided 2026-12-25). The episode that was stored for such a feed is then found by its address (priority 2) and keeps what the user did with it.
A match updates the stored row, so its play state, position and download survive. It never creates a second row.

```
Priority 1 — GUID match (most reliable when present and stable)
  Match: episodes.guid == incoming.guid AND episodes.feedId == feedId
  Use when: fingerprintType == 2 (GUID-based) AND guid is non-empty AND guid != url

Priority 2 — URL match (episode enclosure URL is usually stable)
  Match: episodes.url == incoming.url AND episodes.feedId == feedId
  Use when: GUID match fails OR guid is absent/empty
  Note: some publishers host files on CDNs with changing URLs — this will miss those

Priority 3 — Title + Duration heuristic (fallback for unreliable GUIDs)
  Match: normalise(episodes.title) == normalise(incoming.title)
         AND feedId == feedId
         AND ABS(episodes.duration - incoming.duration) < 5000ms (5-second tolerance)
  Use when: Priority 1 and 2 both fail
  Risk: may produce false positives for serial content with same-named episodes. Titles with different episode
  numbers never match, and a title that the feed uses more than once also needs a publish date within 12 hours

Priority 4 — File hash (supporting evidence only, highest cost — virtual feeds only)
  Match: SHA-256 of local file == SHA-256 of incoming file
  Use when: fingerprintType == 1 (hash-based) AND local file exists
  Only applies to virtual feeds (isVirtualFeed = true). An RSS item has no file to hash before it is downloaded
  Never rely on the hash alone: dynamically inserted ads give the same episode different bytes on each download

Priority 5 — No match → treat as new episode
  Create new EpisodeEntity record
```

**`EpisodeEntity.guid` population rules:**
- If RSS item has `<guid>` element: use it as-is
- If `<guid>` is absent: use the enclosure URL as guid (common fallback)
- An item without an enclosure URL is not an episode and is skipped
- Never leave guid empty — it is the primary dedup index, and (feedId, guid) is unique

**Normalisation for title comparison:**
- Lowercase, trim whitespace, collapse internal whitespace to single space
- Strip common prefixes: episode numbers e.g. "#123", "EP123", "Ep. 123 —"
- Strip HTML entities

**Old episodes keep their history.** An episode that leaves the RSS is archived, and its row is never deleted while
the feed exists. After 180 days only the show notes and artwork of archived, played episodes are cleared (never for
starred, protected or downloaded ones). The identity fields and the play state stay, so an episode that returns to
the RSS is recognised as played instead of coming back as new.

This strategy mirrors what the original BeyondPod's `fingerprintType` field controlled, but makes the decision logic explicit rather than leaving it as an opaque integer.

#### CategoryEntity

```kotlin
@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val color: Int = 0xFF2196F3.toInt(),      // ARGB
    val sortOrder: Int = 0,
    val isExpanded: Boolean = true,           // In nav drawer
    val parentCategoryId: Long? = null,       // For nested categories (future)

    // Per-category update schedule (overrides global)
    val autoUpdate: Boolean = true,
    val updateIntervalMinutes: Int? = null,   // null = use global
    val updateSchedule: String? = null,       // JSON schedule
    val downloadOnlyOnWifi: Boolean? = null,

    // Category-level auto-download defaults
    val autoDownload: Boolean? = null,
    val downloadCount: Int? = null,
    val maxEpisodesToKeep: Int? = null
)
```

#### SmartPlaylistEntity

```kotlin
@Entity(tableName = "smart_playlists")
data class SmartPlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val sortOrder: Int = 0,
    val isDefault: Boolean = false,           // The "My Episodes" default playlist

    // IMPORTANT — legacy import note for SmartPlaylist:
    // In original BeyondPod's `smartplaylist` table, the `categoryId` column stores the
    // CATEGORY NAME as a string (e.g., "News"), NOT an integer ID. This is a quirk of the
    // original implementation. During legacy .bpbak import, resolve category name → WittrPlayer
    // CategoryEntity.id before populating SmartPlaylistBlock.sourceId.
    // In WittrPlayer's own data model, all IDs are Long primary keys (no name-as-ID).

    // Rules JSON — see SmartPlaylistRule below. Two modes:
    //
    //   SEQUENTIAL_BLOCKS — PRIMARY / LEGACY-COMPATIBLE MODE.
    //     This is how the original BeyondPod SmartPlay worked. Confirmed in real DB:
    //     `smartplaylist` table has numEpisodes, sortOrder, feedId, categoryId — all
    //     Sequential Block semantics. No evidence of filter-predicate fields in original.
    //     Imported legacy playlists ALWAYS use this mode. It is the "programmable radio" model.
    //     Users familiar with BeyondPod will recognise this. Show it first in the editor UI.
    //
    //   FILTER_RULES — ADVANCED / WITTRPLAYER-NATIVE MODE.
    //     More expressive predicate-based system. Not in original BeyondPod. WittrPlayer extension.
    //     New playlists created from scratch in WittrPlayer default to SEQUENTIAL_BLOCKS for
    //     backward-compatible mental model, but users can switch to FILTER_RULES in the editor.
    //
    // UI labeling: present SEQUENTIAL_BLOCKS as "Standard" and FILTER_RULES as "Advanced".
    // ruleMode defaults to SEQUENTIAL_BLOCKS so the first-run experience mirrors original app.
    val ruleMode: PlaylistRuleMode = PlaylistRuleMode.SEQUENTIAL_BLOCKS,
    val rulesJson: String = "[]",

    val maxItems: Int = 0,                    // 0 = unlimited
    val episodeSortOrder: EpisodeSortOrder = EpisodeSortOrder.PUB_DATE_DESC,
    val autoPlay: Boolean = false,
    val continueOnComplete: Boolean = true,   // Auto-advance to next episode
    val onEmptyAction: OnEmptyAction = OnEmptyAction.DO_NOTHING,
    val iconResName: String? = null,

    // Per-playlist playback overrides (if non-null, override global/feed settings for this session)
    val playbackSpeedOverride: Float? = null,
    val volumeBoostOverride: Int? = null,     // 0 = no boost, 1–10
    val skipSilenceOverride: Boolean? = null
)

/**
 * SEQUENTIAL_BLOCKS = "Standard" mode. Original BeyondPod's model. Primary/legacy-compatible.
 *   Execution: blocks run in order, each contributing N episodes from a source.
 *   Mental model: "programmable radio schedule" — block 1 plays, then block 2, etc.
 *   Use this for: all imported legacy playlists; all new user playlists by default.
 *
 * FILTER_RULES = "Advanced" mode. WittrPlayer extension. Predicate-based episode pool filtering.
 *   Execution: all rules evaluated against episode pool, result sorted by episodeSortOrder.
 *   Mental model: "smart query" — returns the N episodes that match all conditions.
 *   Use this for: power users who need AND/OR predicate logic across feed/date/state/duration.
 *
 * QA finding #1: Sequential Blocks is the proven original model. Filter Rules is an enhancement.
 * Label them "Standard" and "Advanced" in the UI. Never call Sequential Blocks "legacy" to users.
 */
enum class PlaylistRuleMode { SEQUENTIAL_BLOCKS, FILTER_RULES }

/**
 * What to do when SmartPlay rule evaluation returns zero episodes.
 */
enum class OnEmptyAction {
    DO_NOTHING,          // Leave queue empty, show empty state
    FALLBACK_ALL_UNPLAYED // Fall back to all unplayed episodes across all feeds
}

enum class EpisodeSortOrder {
    PUB_DATE_DESC, PUB_DATE_ASC,
    DURATION_DESC, DURATION_ASC,
    FEED_TITLE_ASC, FEED_TITLE_DESC,
    TITLE_ASC, TITLE_DESC,
    DOWNLOAD_DATE_DESC,
    PLAYED_PORTION_ASC,  // Episodes closest to completion first (resume listening)
    FILE_NAME_ASC,
    LAST_PLAYED_DESC,    // Last finished first
    PLAY_COUNT_DESC,
    MANUAL               // User-defined order in ManualPlaylistEpisodeCrossRef
}
```

#### SmartPlaylistRuleEntity (embedded in rulesJson)

**Two rule models exist. Both are supported.**

**Model A — Sequential Blocks (original BeyondPod SmartPlay)**

This is how the original SmartPlay worked. Rules are ordered execution blocks. Each block says "get N episodes from [source] in [order]". The queue is built by executing blocks in sequence. This is the "programmable radio" model.

```kotlin
/**
 * One block in a sequential SmartPlay programme.
 * Example programme: [
 *   SmartPlaylistBlock(count=2, source=CATEGORY, sourceId=3, order=NEWEST),  // 2 newest from Tech
 *   SmartPlaylistBlock(count=1, source=FEED, sourceId=12, order=OLDEST),     // 1 oldest from BBC
 *   SmartPlaylistBlock(count=3, source=ALL, sourceId=null, order=RANDOM),    // 3 random
 * ]
 */
data class SmartPlaylistBlock(
    val count: Int,                           // Number of episodes to get
    val source: BlockSource,
    val sourceId: Long? = null,               // feedId or categoryId; null if source=ALL
    val order: BlockEpisodeOrder,
    val onlyDownloaded: Boolean = false       // Only include downloaded episodes
)

enum class BlockSource { ALL_FEEDS, FEED, CATEGORY }
enum class BlockEpisodeOrder { NEWEST, OLDEST, RANDOM }
```

**Model B — Filter Rules (enhanced, this implementation's default)**

More expressive. Rules are predicates combined with AND/OR. The episode pool matching all rules is sorted by `EpisodeSortOrder` and limited by `maxItems`. This model is a superset of Model A's capabilities.

```kotlin
data class SmartPlaylistRule(
    val field: RuleField,
    val operator: RuleOperator,
    val value: String,
    val logicalConnector: LogicalConnector = LogicalConnector.AND
)

enum class RuleField {
    PLAY_STATE,          // Value: "NEW" | "IN_PROGRESS" | "PLAYED" | "SKIPPED"
    IS_STARRED,          // Value: "true" | "false"
    IS_DOWNLOADED,       // Value: "true" | "false"
    IS_PROTECTED,        // Value: "true" | "false"
    FEED_ID,             // Value: feed.id as string
    CATEGORY_ID,         // Value: category.id as string
    PUB_DATE,            // Value: ISO date string "YYYY-MM-DD"
    DURATION,            // Value: seconds as string
    IS_IN_MY_EPISODES,   // Value: "true" | "false"
    TITLE_CONTAINS,      // Value: substring
    FILE_TYPE,           // Value: "audio" | "video"
    PLAYED_FRACTION,     // Value: float 0.0–1.0 as string
    LAST_PLAYED,         // Value: ISO date string "YYYY-MM-DD"
    PLAY_COUNT           // Value: whole number as string
}

enum class RuleOperator {
    IS, IS_NOT,
    IS_BEFORE, IS_AFTER,           // For dates
    CONTAINS, DOES_NOT_CONTAIN,    // For strings
    GREATER_THAN, LESS_THAN        // For numbers/duration
}

enum class LogicalConnector { AND, OR }
```

#### QueueSnapshotEntity (Queue Immutability — Critical)

```kotlin
/**
 * A queue snapshot is an immutable ordered list of episode IDs generated at a point in time.
 *
 * DESIGN PRINCIPLE (§0.1): The active queue is NEVER a live database query. It is always
 * a frozen snapshot. Feed updates, new downloads, and rule changes DO NOT affect the
 * in-progress queue. The user must explicitly trigger "Regenerate Queue" to rebuild it.
 *
 * There is only ever ONE active snapshot (the currently playing queue).
 * Previous snapshots are deleted when a new one is generated.
 */
@Entity(tableName = "queue_snapshots")
data class QueueSnapshotEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourcePlaylistId: Long? = null,       // Which SmartPlaylist generated this (null = manual)
    val generatedAt: Long = System.currentTimeMillis(),
    val isActive: Boolean = true,             // Only one snapshot is active at a time
    val currentItemIndex: Int = 0,            // Index into QueueSnapshotItemEntity list
    val currentItemPositionMs: Long = 0L      // Playback position in current item
)

@Entity(
    tableName = "queue_snapshot_items",
    foreignKeys = [ForeignKey(
        entity = QueueSnapshotEntity::class,
        parentColumns = ["id"],
        childColumns = ["snapshotId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index("snapshotId"), Index("position")]
)
/**
 * One item in a queue snapshot.
 *
 * FILE-BACKED QUEUE RESILIENCE (QA finding #2):
 * The original BeyondPod stored the queue as absolute device file paths (PlayList.bin.autobak),
 * not episode IDs. This was not a design choice to emulate — it's an implementation artefact.
 * However, it had an important emergent property: the queue was resilient to metadata drift.
 * If a feed's GUID changed, or the episode record was corrupted, the queue still played the file.
 *
 * WittrPlayer uses episode IDs internally (correct modernisation), but replicates the resilience via
 * localFilePathSnapshot: a cached copy of the file path at snapshot generation time.
 *
 * Playback fallback logic in PlaybackService:
 *   1. Try to resolve episodeId → EpisodeEntity → localFilePath (happy path)
 *   2. If episode not found OR localFilePath is null/missing:
 *      try localFilePathSnapshot (file was downloaded at snapshot time, episode DB record stale)
 *   3. If both fail: mark item as unplayable, skip to next, show "File not available" snackbar
 *
 * This matches original BeyondPod's queue durability characteristics.
 */
data class QueueSnapshotItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val snapshotId: Long,
    val episodeId: Long,                      // References episodes.id (NOT a FK — episode may be deleted)
    val position: Int,                        // 0-based order in queue
    val episodeTitleSnapshot: String = "",    // Cached title — survives episode deletion/metadata change
    val feedTitleSnapshot: String = "",       // Cached feed title — survives feed deletion
    val localFilePathSnapshot: String? = null,// Cached file path at snapshot creation time.
                                              // Used as fallback if episode DB record goes stale.
                                              // Set to null for stream-only (no local file) episodes.
    val episodeUrlSnapshot: String = ""       // Cached stream URL — fallback for stream-only episodes
)
```

#### ManualPlaylistEpisodeCrossRef

```kotlin
@Entity(
    tableName = "manual_playlist_episodes",
    primaryKeys = ["playlistId", "episodeId"]
)
data class ManualPlaylistEpisodeCrossRef(
    val playlistId: Long,
    val episodeId: Long,
    val position: Int,
    val isAutoAdded: Boolean = false   // Added by a finished download, not by the user (§7.5)
)
```

#### DownloadQueueEntity

```kotlin
@Entity(tableName = "download_queue")
data class DownloadQueueEntity(
    @PrimaryKey val episodeId: Long,
    val queuePosition: Int,
    val addedAt: Long = System.currentTimeMillis(),
    val retryCount: Int = 0
)
```

#### SyncStateEntity

```kotlin
@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey val id: Int = 1,             // Singleton row
    val provider: SyncProvider = SyncProvider.NONE,
    val username: String? = null,
    val serverUrl: String = "https://gpodder.net",
    val deviceId: String = "",
    val lastSyncTimestamp: Long = 0L,
    val syncEnabled: Boolean = false,
    val syncEpisodeState: Boolean = true,    // Sync play position/state
    val syncSubscriptions: Boolean = true
)

enum class SyncProvider { NONE, GPODDER, NEXTCLOUD_GPODDERSYNC }
```

#### EpisodePlayHistoryEntity

```kotlin
/**
 * Audit log of play events. One row per play/pause/complete event.
 * Maps to the original BeyondPod `episode_history` table.
 * Used for:
 *   - "Recently Played" lists
 *   - gPodder sync episode actions (play/pause/complete must be timestamped)
 *   - Future scrobbling (Last.fm / ListenBrainz)
 *
 * entryType values (mirror original BeyondPod constants):
 *   0 = PLAY_START   — user started playback
 *   1 = PLAY_PAUSE   — user paused
 *   2 = PLAY_END     — reached end of episode (PLAYED state transition)
 *   3 = PLAY_SEEK    — user seeked (optional, for analytics)
 */
@Entity(
    tableName = "episode_history",
    indices = [Index("episodeId"), Index("eventTimestamp")]
)
data class EpisodePlayHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val episodeId: Long,                      // References episodes.id (NOT a FK — survive episode delete)
    val episodeGuid: String,                  // Cached GUID for gPodder sync matching
    val feedUrl: String,                      // Cached feed URL for gPodder sync matching
    val episodeUrl: String,                   // Cached episode URL for gPodder sync
    val eventTimestamp: Long = System.currentTimeMillis(), // Epoch millis
    val entryType: Int = 0,                   // 0=START, 1=PAUSE, 2=END, 3=SEEK
    val positionMs: Long = 0L                 // Playback position at time of event (millis)
)
```

#### ChangeHistoryEntity

```kotlin
/**
 * Records subscription changes (subscribe/unsubscribe) for gPodder sync diff upload.
 * Original BeyondPod had a `change_history` table for this purpose (confirmed in backup DB).
 * Changes accumulate until next sync, then are uploaded and cleared.
 *
 * changeType: "ADD" = subscribed, "REMOVE" = unsubscribed
 */
@Entity(tableName = "change_history")
data class ChangeHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val feedUrl: String,
    val changeType: String,                   // "ADD" | "REMOVE"
    val changedAt: Long = System.currentTimeMillis(),
    val syncedAt: Long? = null                // null = pending upload; set when successfully synced
)
```

#### ScheduledTaskEntity

```kotlin
/**
 * Stores user-defined scheduled update tasks separate from WorkManager's periodic constraints.
 * Original BeyondPod had a `scheduled_tasks` table (confirmed in backup DB, though 0 rows in
 * user's backup — feature existed but wasn't used by this user).
 *
 * WittrPlayer delegates actual execution to WorkManager, but stores user intent here so it can be
 * preserved across WorkManager cancellations (e.g., app updates, device reboots).
 *
 * taskType: "FEED_UPDATE" | "CATEGORY_UPDATE" | "FULL_UPDATE"
 * cronExpression: standard 5-field cron (e.g., "0 6 * * *" = daily at 06:00)
 */
@Entity(tableName = "scheduled_tasks")
data class ScheduledTaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val taskType: String = "FULL_UPDATE",
    val targetId: Long? = null,               // feedId or categoryId; null = all feeds
    val cronExpression: String? = null,       // null = use global update interval from settings
    val isEnabled: Boolean = true,
    val lastExecutedAt: Long? = null,
    val workManagerTag: String? = null        // WorkManager unique work name for cancellation
)
```

### 5.2 Room DAOs

#### FeedDao

```kotlin
@Dao
interface FeedDao {
    @Query("SELECT * FROM feeds WHERE isHidden = 0 ORDER BY sortOrder ASC, title ASC")
    fun getAllFeeds(): Flow<List<FeedEntity>>

    // Feeds in a category = feeds where this is primary OR secondary category
    @Query("""
        SELECT f.* FROM feeds f
        INNER JOIN feed_category_cross_ref x ON f.id = x.feedId
        WHERE x.categoryId = :categoryId AND f.isHidden = 0
        ORDER BY f.sortOrder ASC, f.title ASC
    """)
    fun getFeedsByCategory(categoryId: Long): Flow<List<FeedEntity>>

    @Query("SELECT * FROM feeds WHERE id = :feedId")
    suspend fun getFeedById(feedId: Long): FeedEntity?

    @Query("SELECT * FROM feeds WHERE url = :url LIMIT 1")
    suspend fun getFeedByUrl(url: String): FeedEntity?

    @Upsert
    suspend fun upsertFeed(feed: FeedEntity): Long

    @Delete
    suspend fun deleteFeed(feed: FeedEntity)

    @Query("UPDATE feeds SET lastUpdated = :timestamp, lastUpdateFailed = 0 WHERE id = :feedId")
    suspend fun markFeedUpdated(feedId: Long, timestamp: Long)

    @Query("UPDATE feeds SET sortOrder = :place WHERE id = :feedId")
    suspend fun setPlace(feedId: Long, place: Int)

    // Category cross-ref operations
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFeedCategoryRef(ref: FeedCategoryCrossRef)

    @Query("DELETE FROM feed_category_cross_ref WHERE feedId = :feedId")
    suspend fun clearFeedCategories(feedId: Long)

    @Query("SELECT * FROM feed_category_cross_ref WHERE feedId = :feedId")
    suspend fun getCategoriesForFeed(feedId: Long): List<FeedCategoryCrossRef>
}
```

#### EpisodeDao

```kotlin
@Dao
interface EpisodeDao {
    @Query("SELECT * FROM episodes WHERE feedId = :feedId ORDER BY pubDate DESC")
    fun getEpisodesForFeed(feedId: Long): Flow<List<EpisodeEntity>>

    @Query("""
        SELECT * FROM episodes
        WHERE feedId = :feedId AND playState != 'PLAYED'
        ORDER BY pubDate DESC
        LIMIT :limit
    """)
    fun getUnplayedEpisodesForFeed(feedId: Long, limit: Int = 50): Flow<List<EpisodeEntity>>

    @Query("SELECT * FROM episodes WHERE id = :episodeId")
    suspend fun getEpisodeById(episodeId: Long): EpisodeEntity?

    @Query("SELECT * FROM episodes WHERE guid = :guid AND feedId = :feedId LIMIT 1")
    suspend fun getEpisodeByGuid(guid: String, feedId: Long): EpisodeEntity?

    @Upsert
    suspend fun upsertEpisode(episode: EpisodeEntity): Long

    @Query("UPDATE episodes SET playState = :state WHERE id = :episodeId")
    suspend fun updatePlayState(episodeId: Long, state: PlayState)

    @Query("UPDATE episodes SET playPosition = :position WHERE id = :episodeId")
    suspend fun updatePlayPosition(episodeId: Long, position: Long)

    // NOTE: updateQueueState() and getQueuedEpisodes() using isInQueue/queuePosition have been
    // REMOVED. Queue membership is determined solely by querying the active QueueSnapshotEntity.
    // Use QueueSnapshotDao for all queue read/write operations. (QA finding #1.)

    @Query("UPDATE episodes SET downloadState = :state, localFilePath = :path WHERE id = :episodeId")
    suspend fun updateDownloadState(episodeId: Long, state: DownloadStateEnum, path: String?)

    // Queue membership query — join through snapshot, not episode-level flags
    @Query("""
        SELECT e.* FROM episodes e
        INNER JOIN queue_snapshot_items qi ON e.id = qi.episodeId
        INNER JOIN queue_snapshots qs ON qi.snapshotId = qs.id
        WHERE qs.isActive = 1
        ORDER BY qi.position ASC
    """)
    fun getQueuedEpisodes(): Flow<List<EpisodeEntity>>

    // Check if a specific episode is in the active queue
    @Query("""
        SELECT COUNT(*) FROM queue_snapshot_items qi
        INNER JOIN queue_snapshots qs ON qi.snapshotId = qs.id
        WHERE qs.isActive = 1 AND qi.episodeId = :episodeId
    """)
    suspend fun isEpisodeInActiveQueue(episodeId: Long): Int  // > 0 means in queue

    @Query("SELECT * FROM episodes WHERE downloadState = 'DOWNLOADED' ORDER BY downloadedAt DESC")
    fun getDownloadedEpisodes(): Flow<List<EpisodeEntity>>

    @Query("SELECT * FROM episodes WHERE isStarred = 1 ORDER BY pubDate DESC")
    fun getStarredEpisodes(): Flow<List<EpisodeEntity>>

    @Query("""
        SELECT e.* FROM episodes e
        WHERE e.playState = 'NEW'
        AND e.feedId IN (
            SELECT f.id FROM feeds f
            INNER JOIN feed_category_cross_ref x ON f.id = x.feedId
            WHERE x.categoryId = :categoryId
        )
        ORDER BY e.pubDate DESC
        LIMIT :limit
    """)
    fun getNewEpisodesForCategory(categoryId: Long, limit: Int = 100): Flow<List<EpisodeEntity>>

    @Query("DELETE FROM episodes WHERE feedId = :feedId AND playState = 'PLAYED' AND localFilePath IS NULL")
    suspend fun deletePlayedNonDownloadedEpisodes(feedId: Long)

    @Query("""
        DELETE FROM episodes WHERE feedId = :feedId
        AND downloadState = 'DOWNLOADED'
        AND isProtected = 0
        AND id NOT IN (
            SELECT id FROM episodes WHERE feedId = :feedId
            ORDER BY pubDate DESC LIMIT :keepCount
        )
    """)
    suspend fun trimOldDownloads(feedId: Long, keepCount: Int)

    // Partial download resume support
    @Query("UPDATE episodes SET downloadBytesDownloaded = :bytes WHERE id = :episodeId")
    suspend fun updateDownloadProgress(episodeId: Long, bytes: Long)

    // Mark as archived (episode no longer appears in feed RSS)
    @Query("UPDATE episodes SET isArchived = 1 WHERE feedId = :feedId AND id NOT IN (:activeGuids)")
    suspend fun archiveRemovedEpisodes(feedId: Long, activeGuids: List<Long>)

    // Played fraction update (for "Played Portion" sort)
    @Query("UPDATE episodes SET playedFraction = :fraction WHERE id = :episodeId")
    suspend fun updatePlayedFraction(episodeId: Long, fraction: Float)

    // Batch operations support
    @Query("UPDATE episodes SET playState = :state WHERE id IN (:episodeIds)")
    suspend fun batchUpdatePlayState(episodeIds: List<Long>, state: PlayState)

    // Batch remove from queue — operates on queue_snapshot_items, not episode fields
    // Use QueueSnapshotDao.removeItemsFromActiveSnapshot(episodeIds) instead.
    // (batchRemoveFromQueue with isInQueue/queuePosition has been removed — QA finding #1.)

    // Duplicate detection: find episodes with same feedId + title + approximately same duration
    @Query("""
        SELECT * FROM episodes
        WHERE feedId = :feedId AND title = :title
        AND ABS(duration - :durationMs) < 5000
        LIMIT 2
    """)
    suspend fun findPotentialDuplicates(feedId: Long, title: String, durationMs: Long): List<EpisodeEntity>
}
```

#### CategoryDao

```kotlin
@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories ORDER BY sortOrder ASC, name ASC")
    fun getAllCategories(): Flow<List<CategoryEntity>>

    @Upsert
    suspend fun upsertCategory(category: CategoryEntity): Long

    @Delete
    suspend fun deleteCategory(category: CategoryEntity)

    @Query("SELECT * FROM categories WHERE id = :id")
    suspend fun getCategoryById(id: Long): CategoryEntity?
}
```

#### SmartPlaylistDao

```kotlin
@Dao
interface SmartPlaylistDao {
    @Query("SELECT * FROM smart_playlists ORDER BY sortOrder ASC, name ASC")
    fun getAllPlaylists(): Flow<List<SmartPlaylistEntity>>

    @Query("SELECT * FROM smart_playlists WHERE id = :id")
    suspend fun getPlaylistById(id: Long): SmartPlaylistEntity?

    @Upsert
    suspend fun upsertPlaylist(playlist: SmartPlaylistEntity): Long

    @Delete
    suspend fun deletePlaylist(playlist: SmartPlaylistEntity)
}
```

#### QueueSnapshotDao

```kotlin
/**
 * All queue mutations go through this DAO. EpisodeDao must never write queue state.
 * The queue is ALWAYS a snapshot — never a live query over episodes.
 */
@Dao
interface QueueSnapshotDao {
    // Get the active snapshot + its ordered items
    @Query("SELECT * FROM queue_snapshots WHERE isActive = 1 LIMIT 1")
    fun getActiveSnapshot(): Flow<QueueSnapshotEntity?>

    @Query("""
        SELECT * FROM queue_snapshot_items
        WHERE snapshotId = :snapshotId
        ORDER BY position ASC
    """)
    fun getSnapshotItems(snapshotId: Long): Flow<List<QueueSnapshotItemEntity>>

    // Atomic snapshot replacement — deactivate all old snapshots, insert new one + items
    @Transaction
    suspend fun replaceActiveSnapshot(
        snapshot: QueueSnapshotEntity,
        items: List<QueueSnapshotItemEntity>
    ) {
        deactivateAllSnapshots()
        val newId = insertSnapshot(snapshot)
        insertItems(items.map { it.copy(snapshotId = newId) })
    }

    @Query("UPDATE queue_snapshots SET isActive = 0")
    suspend fun deactivateAllSnapshots()

    @Insert
    suspend fun insertSnapshot(snapshot: QueueSnapshotEntity): Long

    @Insert
    suspend fun insertItems(items: List<QueueSnapshotItemEntity>)

    // Update current position pointer (called every 5s during playback)
    @Query("""
        UPDATE queue_snapshots
        SET currentItemIndex = :index, currentItemPositionMs = :positionMs
        WHERE isActive = 1
    """)
    suspend fun updatePlaybackPosition(index: Int, positionMs: Long)

    // Remove specific episodes from the active snapshot (e.g., the user removes them)
    @Query("""
        DELETE FROM queue_snapshot_items
        WHERE snapshotId = (SELECT id FROM queue_snapshots WHERE isActive = 1 LIMIT 1)
        AND episodeId IN (:episodeIds)
    """)
    suspend fun removeItemsFromActiveSnapshot(episodeIds: List<Long>)

    // Reorder: update position values for all items in active snapshot
    @Query("UPDATE queue_snapshot_items SET position = :position WHERE id = :itemId")
    suspend fun updateItemPosition(itemId: Long, position: Int)
}
```

### 5.3 WittrPlayerDatabase

```kotlin
@Database(
    entities = [
        FeedEntity::class,
        FeedCategoryCrossRef::class,
        EpisodeEntity::class,
        CategoryEntity::class,
        SmartPlaylistEntity::class,
        ManualPlaylistEpisodeCrossRef::class,
        QueueSnapshotEntity::class,
        QueueSnapshotItemEntity::class,
        DownloadQueueEntity::class,
        SyncStateEntity::class,
        EpisodePlayHistoryEntity::class,      // Play event audit log (episode_history)
        ChangeHistoryEntity::class,           // Subscription change log (gPodder sync diffs)
        ScheduledTaskEntity::class            // User-defined scheduled update tasks
    ],
    version = 1,
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class WittrPlayerDatabase : RoomDatabase() {
    abstract fun feedDao(): FeedDao
    abstract fun episodeDao(): EpisodeDao
    abstract fun categoryDao(): CategoryDao
    abstract fun smartPlaylistDao(): SmartPlaylistDao
    abstract fun queueSnapshotDao(): QueueSnapshotDao  // All queue mutations go here

    companion object {
        const val DATABASE_NAME = "wittrplayer.db"
    }
}
```

---

## 6. Repository Layer

Each repository is the single source of truth for its domain. Repositories talk to both local (Room) and remote (network) data sources and coordinate between them.

### FeedRepository

```
Interface responsibilities:
- subscribeToFeed(url: String): Result<Feed>         → fetch, parse, store feed
- getAllFeeds(): Flow<List<Feed>>
- getFeed(id: Long): Flow<Feed?>
- updateFeedProperties(feed: Feed): Result<Unit>
- deleteFeed(id: Long, deleteDownloads: Boolean)
- refreshFeed(id: Long): Result<Unit>               → re-fetch RSS, upsert episodes
- refreshAllFeeds(): Result<Unit>
- moveFeedToCategory(feedId: Long, categoryId: Long?)
- importFromOpml(opmlContent: String): Result<OpmlResult>  → podcasts in the file, and how many are new
- exportToOpml(): Result<String>
```

### EpisodeRepository

```
- getEpisodesForFeed(feedId: Long): Flow<List<Episode>>
- getEpisode(id: Long): Flow<Episode?>
- markPlayed(episodeId: Long)
- markUnplayed(episodeId: Long)
- savePlayPosition(episodeId: Long, positionMs: Long)
- toggleStar(episodeId: Long)
- toggleProtected(episodeId: Long)            // Set/unset isProtected flag
- addToQueue(episodeId: Long)
- removeFromQueue(episodeId: Long)
- reorderQueue(episodeIds: List<Long>)
- getQueue(): Flow<List<Episode>>
- batchMarkPlayed(episodeIds: List<Long>)
- batchMarkUnplayed(episodeIds: List<Long>)
- batchAddToQueue(episodeIds: List<Long>)
- batchDeleteFiles(episodeIds: List<Long>)
- buildQueueSnapshot(playlist: SmartPlaylist): Result<QueueSnapshot>  // Creates frozen snapshot
- getActiveQueueSnapshot(): Flow<QueueSnapshot?>
- getSmartPlaylistEpisodes(playlist: SmartPlaylist): Flow<List<Episode>>
- deleteEpisodeFile(episodeId: Long)
- searchEpisodes(query: String): Flow<List<Episode>>  // Title + description search
```

### DownloadRepository

```
- enqueueDownload(episodeId: Long)
- cancelDownload(episodeId: Long)
- getDownloadQueue(): Flow<List<Episode>>
- getDownloadedEpisodes(): Flow<List<Episode>>
- deleteDownload(episodeId: Long)
- batchEnqueueDownloads(episodeIds: List<Long>)
- batchDeleteDownloads(episodeIds: List<Long>)     // Respects isProtected
- moveDownloadsToFolder(targetPath: String): Result<Int>
- autoDownloadNewEpisodes(feedId: Long)            // Runs cleanup FIRST, then downloads
- getStorageStats(): Flow<StorageStats>            // Per-feed disk usage for analytics
- getTotalDownloadedBytes(): Flow<Long>
```

### SyncRepository

```
- getSyncState(): Flow<SyncState>
- configureSyncProvider(provider: SyncProvider, username: String, password: String, serverUrl: String?): Result<Unit>
- syncNow(): Result<SyncResult>
- uploadSubscriptions(): Result<Unit>
- downloadSubscriptions(): Result<List<String>>    → returns feed URLs
- uploadEpisodeActions(): Result<Unit>
- downloadEpisodeActions(): Result<Unit>
```

---

## 7. Feature Specifications

### 7.1 Feed (Podcast) Management

#### Subscribing

1. User can subscribe by:
   - Entering a URL directly (RSS, Atom, `.xml`, `.rss`)
   - Searching the built-in podcast directory (iTunes Search API: `https://itunes.apple.com/search?media=podcast&term=...`)
   - Handling `itpc://`, `pcast://`, `feed://`, `rss://`, `beyondpod://` URI schemes
   - OPML file import
   - "Subscribe on Android" (`subscribeonandroid.com`) links

2. On subscribing:
   - Validate URL. If not a direct feed, attempt feed discovery (check `<link rel="alternate">` tags, common paths like `/feed`, `/rss`)
   - Fetch and parse feed
   - Show feed preview before confirming subscription. Nothing is stored until the user confirms, so cancelling leaves nothing
   - On confirm, store `FeedEntity` + all episodes as `EpisodeEntity` in one transaction (all initial episodes come in as `PlayState.NEW`)

   Limits when a feed is read (`FeedFetcher`, `FeedParser`, `XmlBytes`): at most 64 MB and five minutes; what does not begin as XML is refused after its
   first bytes, so the address of an episode is never loaded as a feed; the encoding comes from the byte order mark, else the XML declaration, else the
   server, else UTF-8; white space before the declaration is skipped; entities are never fetched; an enclosure becomes an episode only when its address is
   http or https. An update of a feed writes only the episodes whose RSS columns changed.

3. Feed discovery search UI (AddFeedView):
   - Search field at top
   - Results grid showing podcast artwork + title + author
   - Tapping a result shows FeedPreview dialog
   - FeedPreview shows: artwork, title, description, recent episode list, Subscribe button

#### Podcasts That Move or Disappear

- A permanent redirect (301, 308) or `itunes:new-feed-url` changes the stored address. Category, settings and history stay. When another podcast in the
  list has that address already, the two become one
- A podcast has at most one status, and only when that is certain:

| Status | When | Text |
|---|---|---|
| Closed | 410 | This podcast's feed has been closed by its publisher. |
| Not found | 404, a web page instead of a feed, or no such server while online | Can't find this podcast at its address. It may have moved or ended. |
| No episodes | The feed loads without anything to play | This feed has no episodes to play. The podcast may have ended or moved to a subscription service. |
| Access refused | 401 or 403 | This podcast's server refused access. It may need a subscription or a new private link. |

- Trouble that can pass (offline, timeout, 429, 5xx) and a blocked server only show as an update error. A podcast that worked is closed at once, but not found
  or refused only after seven days, or when the user refreshes it. Until then it shows an update error. A closed, not found or refused podcast is checked once a
  week; a refresh by the user always works, and the status goes when the feed loads with episodes
- "Find this podcast" shows "Possible matches" with artwork, publisher, and the title and date of the latest episode. The user picks one and confirms. The app
  remembers the old address, so an old OPML file does not bring the dead podcast back
- The list of podcasts marks it with a few words. The screen of the podcast has the text, "Find this podcast", "Try again" and "Remove". The app never
  unsubscribes, deletes or changes an address because of a status, and cleanup leaves the downloads of such a podcast alone
- **Removing a podcast with protected episodes** asks first. The dialog says how many there are, downloaded or not, and offers "Keep podcast, stop
  updates" (the first choice), "Remove anyway", which deletes the protected episodes and their files too, and "Cancel". The files of a folder feed stay, and
  the dialog says so. Without protected episodes the dialog has "Unsubscribe" ("Remove" for a folder) and "Cancel"
- **Removing several at once** has one dialog, which says how many entries go, how many of them have protected episodes and how many episodes that is. The
  choices are the same: keep those and stop their updates while the others go, remove all anyway, or cancel
- **Stopped updates**: no feed checks, automatic downloads or automatic cleanup for that podcast, and automatic downloads under way are cancelled. All its
  episodes stay visible and playable, and the user can still download. The list says "Updates stopped". The podcast's screen says so too, with "Turn on
  updates", which also looks for new episodes at once
- A podcast that loads and has published nothing for a year shows "Last episode: March 2021" on its screen
- Links in show notes and descriptions of podcasts open in the browser or mail app. Only http, https and mailto. Lists and previews show plain text
- A podcast that did not load shows the reason and "Try again". "No episodes yet" is only for a feed that was read and is empty
- When the podcast is gone (error 404 or 410, a web page in its place, or a server that could not be found for three days), its screen offers "Find this
  podcast": a search by title, in which the user picks and confirms. Never for a private feed

#### Feed List (Left Panel and Manage podcasts)

**The left panel, "Podcasts",** opens over every main screen (§10):
- The categories in the user's own order, each with its podcasts: artwork and name. A tap on a category collapses it. With "Remember which
  categories are closed" (Settings > Interface, on by default) it stays closed at the next start, here and in Manage podcasts
  (`CLOSED_CATEGORIES`, about this phone and so not in backups); without it, until the app is closed. A tap on a podcast opens its episodes
  and closes the panel
- With "Show unplayed counts on podcasts" (off by default), a small number after the name: the episodes of the podcast that are on the phone
  and not finished, "99+" at most, nothing at zero. A folder counts the books in it. Nothing is counted while the setting is off
- Under the name, only when there is something to say: "Updates stopped" or the status of a podcast with a problem
- Fixed at the bottom: "Add podcast" (search, by address, a folder), "Manage podcasts" and the cog for Settings, in one row, where a label may go on
  at the next line between two words. When a whole word no longer fits at the text size of the phone, the three stand below each other, each
  with an icon, and Settings as a word
- Names take up to two lines; one that is longer is shortened in the middle, so that its ending stays visible. The books in a folder are not in the list, only the folder is

**The menu of a podcast or folder**, the same in the left panel, in Manage podcasts and in the view of a folder. A long press on the row opens it, and so does the
button with three dots:
- Play: for a podcast what "Play All" does. For a folder with several books it continues the last one, or opens the folder when none was begun
- Update, with a message when it is done. Edit opens the settings of the podcast. Remove asks first
- Select: tick several entries and remove them together. Back or the cross ends it. Also in the view of a folder, for its books; a folder that
  only holds other folders cannot be ticked
- A long press needs a finger that stays where it is, so scrolling and swiping a panel work on a row as everywhere else

**Manage podcasts** is the screen with the same list and the work on it: add, refresh, the summary of an import, and Manage Categories.
- Categories and podcasts have the user's own order (`sortOrder`), the same everywhere. New ones go to the end, and Uncategorized is always last
- Category management, from its menu: add, rename, remove, reorder by dragging or with "Move up" and "Move down", and "Sort A to Z" as a one-time action

**Not built, from the original BeyondPod navigator:**
- Feed thumbnail (50dp circle)
- Feed title
- Badge showing count of new episodes (red pill)

#### Feed Properties (FeedPropertiesView)

Three tabs: **General**, **Advanced**, **Schedule**

**General tab:**
- Feed title (editable)
- Feed URL (read-only + copy button)
- Primary category (dropdown)
- Secondary category (dropdown, optional — original BeyondPod supported 2 categories per feed)
- Custom artwork (tap to pick image or use `.feedimage` file in folder for virtual feeds)
- Description (read-only)
- Website link
- Feed priority: Normal / High (affects SmartPlay tiebreaking)

**Authentication section (General tab, collapsible):**
- HTTP/HTTPS Username
- HTTP/HTTPS Password
- (For premium feeds requiring Basic Auth)

**Advanced tab:**
- Override global update settings (toggle)
  - Update interval (dropdown: Manual, 15 min, 30 min, 1h, 2h, 4h, 6h, 12h, 24h)
- Download strategy (dropdown, replaces simple auto-download toggle):
  - Global Default
  - Download Newest — always get the N most recent
  - Download In Order — start from oldest, work forward
  - Stream Newest — create streamable refs, no local files
  - Manual — user controls all downloads
- Episodes to download: 1–20 spinner (for Download Newest / In Order)
- Episodes to keep: 1–50 / Keep All (for Download Newest only)
- Download only on WiFi (toggle)
- Allow cleanup for manual downloads (toggle, Advanced) — apply cleanup rules to manually-downloaded episodes
- Override playback settings
  - Playback speed (0.5x–4.0x in 0.1 steps; original range was 0.3x–3.0x, extended here)
  - Skip intro seconds (0–120)
  - Skip outro seconds (0–120)
  - Volume boost: 1 (no boost) to 10 (max boost) — requires speed adjustment enabled
  - Episode sort order override: Global / Newest / Oldest / Name / Duration / Played Portion / File Name
- Card display type (Type 1 / Type 2 / Type 3)
- Mark new episodes as: New / In Progress / Played
- Use Google proxy for feed (toggle) — helps with Cloudflare-blocked feeds

**Schedule tab:**
- Per-feed update schedule (days of week × time slots grid)
- Independent from global schedule

#### Folders on the Phone (Virtual Feeds)

A folder with audio files is an entry in the list of podcasts, and its files are the episodes. This is how the app plays audiobooks. `FeedEntity.isVirtualFeed = true`,
and `virtualFeedFolderPath` is the address of the folder. There is no RSS. The app never changes, moves or deletes the user's files.

**Adding a folder** (Feeds > Add > Add Folder):
- Pick a folder with Android's folder picker. The app looks through all levels, shows how many files and folders it has found so far, and can be cancelled
- Audio in the folder itself only: add it at once, without a question
- Audio in subfolders: show the number of files and folders, and ask
  - "Add as a folder" (the default): one entry with the name of the folder. Opening it shows its subfolders, see "The view of a folder"
  - "Add each folder as its own book": one entry per folder that holds audio, named after the folder. The top folder is one of them when it has
    audio of its own. Books with the same name get the name of the folder above in brackets
  - "Add everything as one": one entry, ordered by folder and then by file
- Folders called "CD1", "CD 2", "Disc 1", "Disk 1" or "Part 1" are parts of the book above, never books
- No audio: "No audio files found in this folder.", and nothing is added
- Cancelling while titles and lengths are read adds nothing
- Adding a folder again, or one that overlaps, adds only what is new. A file is in the list once and stays with the entry that has it. Positions and played state stay.
  The choice made the first time applies again. Only for separate books the app asks once more, because that is how they get into one folder
- "Add as a folder" with books that are in the list already asks: "Move these 9 books into this folder?". Moving changes only where they are shown: position,
  played state, protected state and order stay. "No" changes nothing

**The view of a folder** ("Add as a folder"):
- Its subfolders in natural order (2 before 10), then the audio files directly in it. Any number of levels. Back goes up one level, and the title is the name of the folder
- A folder with audio is a book, with its own episodes, position, progress and "Sort by". It can hold other books as well. A folder without audio only holds others
- The row of a book shows its picture, the number of files and their length, and once it is begun how far the user is. The row of a folder shows the same for all its books
- "Continue" is for the book on that level or below it that was played last and is not finished. It goes on at the part played last
- Playing a book queues that book only, in the order shown, and stops at its end
- Stored as feeds: the folder entry (`pathInFolder = ""`) and each book (`inFolder`, `pathInFolder`). The levels follow from the places of the books (`BookFolder`)

**Pictures** (`BookCovers`): an image in the folder ("cover", "folder" or "front" first), else the artwork in one of its audio files, else a book or folder icon.
They are read in the background. The app keeps a copy of 600 pixels at most in its own files and never writes in the user's folder. "Rescan folder" looks again.

**Updating** (with every feed update, and with "Rescan folder"):
- New files join their book. New subfolders become new books, or join the one entry, depending on the choice. A book that the user removed does not come back
- A folder entry looks through all its books in one go, and reads the tags of new files only. "Rescan folder" in a book reads them all again. A book whose folder is gone says so and keeps everything; the others go on
- A file that is gone: `downloadState = DELETED`, shown as "File removed". `playState`, position and `isProtected` stay. When the file is back, so is the episode
- A folder that is missing, or that the app has lost access to: say so on its screen, with "Try again" and "Remove". Everything else stays as it was. An unreadable
  folder is never treated as an empty one

#### Filter

The menu of the screen of a podcast has "Show all", "Unplayed only" and "Downloaded only", with a tick at the current one.
- `FeedEntity.episodeFilter` keeps the choice per podcast (`EpisodeFilter`, null for "Show all"), also in the full backup. A refresh never writes it
- Unplayed means not finished: new, begun, or downloaded again to hear once more. Downloaded means on the phone
- While a filter is on, a notice under the card of the podcast says so and how much is left ("Unplayed only: 3 of 40"), with "Show all". When
  nothing matches, it says that and how many episodes the podcast has, with the same button. The tab keeps the number of all episodes
- The list that is shown is the list that plays: a tap on an episode, "Play All" and "Select all" take what the filter leaves

#### Support this show

Where a feed carries a link for support (the `podcast:funding` tag of the podcast, not of an episode), the card of the podcast has a button with
the publisher's own wording, or "Support this show" when the feed gives none. It opens in the browser.
- `Funding.of` decides what may be shown: only an http or https address; the wording as plain text on one line, at most 128 characters. The first
  tag that passes counts
- `feeds.fundingUrl` and `fundingText` hold what the feed says now (`FeedRssUpdate`), so a link that the publisher takes out goes at the next
  update. Never for a podcast without the tag, and never for a folder on the phone

#### Sort By

The menu of every podcast has "Sort by", with the current order below it: Newest first, Oldest first and Title A to Z. Folders also have File name.
- `FeedEntity.episodeSortOrder` keeps the choice per podcast, also in the full backup. Null is the default: File name for a folder, Newest first for a podcast
- File names and titles are in natural order: 2 comes before 10
- Sorting never changes My Episodes, Up next or what is playing
- A folder plays in the order shown, from the tapped part to the end. For a podcast, "After an episode, play" decides, see §7.6

Note: `DownloadStateEnum.DELETED` means "was downloaded, file is gone — record kept for history". This is distinct from `NOT_DOWNLOADED` (never downloaded) and `FAILED` (download attempt failed). The DELETED state must be visually distinguished in the UI (greyed-out download badge, no play button).

### 7.2 Episode Management

#### Episode Cards

Three card display styles per feed (configurable in Feed Properties):

**Type 1 (Standard):** Two lines — title + pub date + feed name. Download/play button on right. Three sizes: Small, Medium, Large.

**Type 2 (Compact):** Single dense row. Title + status icons. Good for high-density lists.

**Type 3 (Large/Article):** Shows episode artwork, title, description excerpt, and action buttons. Best for content-heavy podcast discovery.

#### Selecting several episodes

A long press on a card, or "Select" in its menu, starts selecting, in My Episodes, on the screen of a podcast or folder, in a playlist and in
Downloads. Not in Up next, whose rows are dragged.
- While it goes on, a tap on a card ticks it, the card has no buttons, and the title bar says how many are ticked ("3 selected"), with "Select all"
  (every episode of the list as shown, also those further down) and a menu of actions. Back or the arrow ends it
- Actions (`BulkAction`): Download, Delete download, Mark played, Mark unplayed, Add to My Episodes, Remove from My Episodes, Add to Up next. Each
  leaves out the episodes it would do nothing for, and goes the way it does for one episode
- "Delete download" asks first and says how many. A protected episode is never deleted; the question says how many are kept
- "Mark played", "Remove from My Episodes" and "Add to Up next" each offer one "Undo" for all of them. Up next gets them in the order of the list
- A download on mobile data asks once, as for one episode
- A long press that moves is a scroll or a swipe for the panels, not a selection. While My Episodes has handles ("Reorder"), there is no selecting

#### Episode Context Menu (menu button of the row)

- Play
- Add to My Episodes / Remove from My Episodes
- Download / Cancel Download / Delete Download
- Mark as Played / Mark as Unplayed
- Star / Unstar
- **Protect / Unprotect** — protects episode from ALL automatic deletion (toggle; shows padlock icon when protected)
- Share (share URL)
- Open Show Notes
- Go to Feed

#### Episode States (Complete)

| State | Description |
|---|---|
| **New** | Blue dot indicator; not yet played |
| **In Progress** | Partially played; shows progress arc on icon |
| **Played** | Fully played (≥90% or manually marked) |
| **Skipped** | User explicitly skipped without playing |
| **Archived** | No longer in the feed's RSS. Greyed out, below the other episodes; can still be downloaded and played. More than 10 of them are hidden behind "Show older episodes", except those in use (downloaded, started, favourite, in My Episodes or failed) |
| **Protected** | Additional flag (any state); gold padlock icon; immune to all auto-deletion |

#### Batch Operations (Multi-Select)

Long-press any episode card to enter **multi-select mode**. A selection count badge appears in the action bar.

Batch actions (applied to all selected):
- Download selected
- Delete files for selected
- Mark all as Played
- Mark all as Unplayed
- Add all to My Episodes queue
- Remove all from My Episodes queue
- Protect / Unprotect all

"Select All" and "Select None" buttons appear in action bar.

#### Pinch-to-Zoom Gesture (Episode List)

- **Pinch out (expand)**: switch filter to "Show All" episodes
- **Pinch in (contract)**: switch filter to "New/Unplayed Only"

This matches original BeyondPod behaviour and provides a quick toggle without opening the filter menu.

#### Mark as Read on Scroll (Advanced Setting, off by default)

When enabled (Settings > Advanced), episodes are automatically marked as "read/played" when scrolled past in the list if they have been visible for more than a configurable threshold (default: 2 seconds visible at normal scroll speed). This applies to text-heavy / news feeds where a user skims without listening.

#### Episode List Filters (per feed)

- All Episodes
- New Only
- Played
- Downloaded
- Starred
- In Progress

#### Episode List Sort (per feed)

- Newest First (default)
- Oldest First
- Duration (short/long)
- Title A–Z / Z–A

#### No swipe actions

A sideways swipe over a row never changes anything, on any screen. Every action is in the menu of the row. (Decided on 2026-12-24, after
swipes meant for the navigation menu removed episodes.) The one swipe that acts is not on a row: to the left on the mini player, which
closes the player and offers "Undo" (§7.6, decided on 2026-12-26).

Removing an item from a list shows a message with "Undo", which puts it back in its place. Deleting files and unsubscribing ask first.

### 7.3 Categories & Virtual Folders

#### Categories

Categories are top-level groupings for feeds (equivalent to folders). Every feed is in at most one category. Uncategorised feeds appear under an implicit "Uncategorised" group.

**Category Properties (CategoryPropertiesActivity):**
- Name
- Color (color picker — 16 preset colors + custom)
- Update schedule (days × times grid, independent of global)
- Per-category defaults for auto-download, keep count, WiFi-only

**Category operations:**
- Create, rename, reorder (drag in navigator), delete
- "Mark All Played" in category context menu
- "Download All" for category

**Category Deletion — edge case behaviour (QA finding #3a):**

When a category is deleted, the feeds it contained are **never deleted**. They are reassigned to the system "Uncategorized" group. Deletion must not cascade to feeds — only the `CategoryEntity` row and the `FeedCategoryCrossRef` rows for that category are removed.

```
On category delete:
  1. DELETE FROM feed_category_cross_ref WHERE categoryId = :deletedCategoryId
  2. Any FeedEntity whose primaryCategoryId = :deletedCategoryId gets primaryCategoryId = null
     (and secondaryCategoryId = null if it also matched)
  3. DELETE FROM categories WHERE id = :deletedCategoryId
  4. Feeds with no remaining category membership appear under "Uncategorized" in the navigator
```

The confirmation dialog when deleting a category must state: "This will remove the category and move its N feeds to Uncategorized. Downloaded episodes and subscriptions will not be affected." Never use the word "delete" in reference to feeds in this dialog — it must be clear feeds are preserved.

#### Navigator Hierarchy

```
📁 Category A          ← CategoryEntity (expandable)
  🎙️ Feed 1  [3]      ← FeedEntity (badge = new episode count)
  🎙️ Feed 2
📁 Category B
  🎙️ Feed 3  [1]
🎙️ Uncategorised Feed  ← feed with no category
```

#### Category View

Tapping a category (not a feed) opens an episode list showing new episodes across all feeds in that category. Same filter/sort options as per-feed list.

### 7.4 Smart Playlists

Smart Playlists are **rule-based, dynamically populated** episode lists. They are one of BeyondPod's signature features.

#### Rule Engine

Rules are evaluated against `EpisodeEntity` records in Room. A SmartPlaylist holds an array of `SmartPlaylistRule` objects (stored as JSON).

**Available rule fields and operators:**

| Field | Operators | Value type |
|---|---|---|
| `PLAY_STATE` | IS, IS_NOT | NEW, IN_PROGRESS, PLAYED (nothing sets SKIPPED, so the editor leaves it out) |
| `IS_STARRED` | IS, IS_NOT | true/false |
| `IS_DOWNLOADED` | IS, IS_NOT | true/false |
| `IS_PROTECTED` | IS, IS_NOT | true/false |
| `FEED_ID` | IS, IS_NOT | feed ID |
| `CATEGORY_ID` | IS, IS_NOT | category ID |
| `PUB_DATE` | IS_BEFORE, IS_AFTER | ISO date string |
| `DURATION` | GREATER_THAN, LESS_THAN | seconds |
| `IS_IN_MY_EPISODES` | IS, IS_NOT | true/false |
| `TITLE_CONTAINS` | CONTAINS, DOES_NOT_CONTAIN | string |
| `FILE_TYPE` | IS, IS_NOT | audio, video |
| `PLAYED_FRACTION` | GREATER_THAN, LESS_THAN | 0.0 to 1.0 |
| `LAST_PLAYED` | IS_BEFORE, IS_AFTER | ISO date string; an episode that was never finished matches neither |
| `PLAY_COUNT` | GREATER_THAN, LESS_THAN | whole number |

Rules combine with AND/OR logical connectors. Multiple rules form a chain evaluated left-to-right with short-circuit logic. `PlaylistEvaluator` holds all of this.

- A category rule matches feeds that have the category as their primary or their secondary category.
- Dates are compared by day in the user's time zone. The day itself is neither before nor after.
- A rule without a usable value, or with an operator its field does not have, matches nothing.
- An episode counts as one play, with that moment as its last played date, when it is played until 90% or the end. Marking it as played by hand does not count.
- Sorting by feed goes by the feed's title. Episodes of one feed then follow newest first.
- A change to the playlist, an episode, a feed or a category updates the list at once.

**Options per mode:** max items applies in both modes. The sort order applies only in Advanced mode, because in Standard mode the blocks set the order. A playlist has no manual order, so `EpisodeSortOrder.MANUAL` is not offered; a playlist that still has it sorts newest first.

**Example: "New Tech Episodes" playlist:**
```
PLAY_STATE IS NEW
AND CATEGORY_ID IS 2  (Tech category)
AND IS_DOWNLOADED IS true
```

#### Smart Playlist Editor (SmartPlaylistEditorView)

- Playlist name (editable text field; fixed for My Episodes, which shows none of the options below except "Continue on complete")
- Rule list (each rule is an `SmartPlaylistEntryItem` row: field picker + operator picker + value field + delete button)
- "Add Rule" button
- Max items (number field; 0 = unlimited)
- Sort order (dropdown)
- Auto-play toggle
- Continue on complete toggle
- Preview button — shows a count of matching episodes

#### Built-in Default Playlists (pre-seeded on first run)

1. **My Episodes** — `IS_IN_MY_EPISODES IS true`, sorted by date added
2. **New Episodes** — `PLAY_STATE IS NEW`, sorted by pub date desc
3. **In Progress** — `PLAY_STATE IS IN_PROGRESS`, sorted by last played desc
4. **Downloaded** — `IS_DOWNLOADED IS true`, sorted by download date desc
5. **Starred** — `IS_STARRED IS true`, sorted by pub date desc

Only "My Episodes" has `isDefault = true` (§7.5). The other four are ordinary `SmartPlaylistEntity` records, which users can edit and delete.

#### Smart Playlist Display

Smart playlists appear in:
- Their own screen, opened with "Playlists" in the right panel
- As shortcuts on the home screen (user can add)

Tapping a playlist opens `PlaylistView` which shows the live-evaluated episode list with all standard episode actions.

#### Queue Immutability (Critical — §0.1)

When a SmartPlaylist is triggered for playback, the system calls `EpisodeRepository.buildQueueSnapshot()` which:

1. Evaluates the rules against the current database state
2. Produces an ordered list of episode IDs
3. Persists this as a `QueueSnapshotEntity` + `QueueSnapshotItemEntity` rows
4. Sets the snapshot as active
5. Deletes any previous snapshot

**From this point forward, the active queue is the snapshot — not a live query.** Feed updates, new downloads, rule changes, or new episodes from network sync DO NOT alter the snapshot. The user sees a stable, predictable queue.

To play from the playlist as it is now, the user taps "Play" or an episode in it again. That replaces the snapshot.

**Changes the user makes in Up next (reorder, remove, clear) modify the snapshot rows directly.** They do not affect the SmartPlaylist rules. The system never "fights back" to restore the rule-generated order.

#### SmartPlay Rule Edge Cases

If rule evaluation returns zero episodes:
- `OnEmptyAction.DO_NOTHING`: queue is built as empty. Show "No episodes match" empty state with option to edit rules.
- `OnEmptyAction.FALLBACK_ALL_UNPLAYED`: fall back to all unplayed episodes across all feeds, sorted by pub date desc.

Individual rule blocks (Sequential Block mode) that return zero results are silently skipped — the playlist is built from the remaining blocks that do match.

#### Playlist Auto-Play

When `autoPlay = true` on a SmartPlaylist, the app will auto-start playback of the first episode when the playlist is opened and not currently playing. When an episode finishes, if `continueOnComplete = true`, it advances to the next item in the snapshot. With `false`, playback stops there. The setting belongs to the playlist the queue was started from, and the global "Continuous playback" setting still has to be on. Auto-play happens once each time the playlist is opened, leaves out finished episodes and, like any other start, asks first when "Stream on Wi-Fi only" blocks the stream.

### 7.5 My Episodes Queue

> **First-class system entity — not just a SmartPlaylist** (QA finding #5)

**My Episodes** is implemented via `SmartPlaylistEntity(isDefault = true)` but its *behaviour* is fundamentally different from regular SmartPlaylists in five critical ways. Claude Code must honour all five distinctions — treating My Episodes as a plain SmartPlaylist will break the core BeyondPod user experience.

#### What Makes My Episodes Different

**1. Manual curation, not rule-driven**
My Episodes accepts manual episode additions ("Add to My Episodes" action). It is a user-curated, ordered list. It can *also* be populated by rules (if the user configures it that way), but it is never *only* rule-driven. A regular SmartPlaylist is purely rule-derived — its contents cannot be manually edited.

**2. It is the active playback queue**
My Episodes IS the queue. When you play My Episodes, the `QueueSnapshotEntity` is generated from its current contents *in order*. Its episode order defines the playback order. No other SmartPlaylist can claim this role — only the `isDefault = true` playlist drives the queue.

**3. It is indestructible**
My Episodes cannot be deleted by the user. The "Delete playlist" action must be disabled/hidden for `isDefault = true` entries. Attempting to delete it programmatically must throw an `IllegalStateException`.

**4. It persists across queue regeneration**
Regular SmartPlaylist queue snapshots are ephemeral — regenerating the queue replaces them entirely. My Episodes has a *persistent* state: it remembers which episodes the user added and their order, even across queue rebuilds. Think of it as the "source of truth" manual list; the `QueueSnapshotEntity` is a derived execution of it.

**5. Auto-population from new downloads**
When a feed downloads the newest episodes, by its own strategy or the global one, and a download finishes, the episode is added to the end of My Episodes. The setting "Episodes the app downloads for me" (on by default), under the heading "What goes into My Episodes", turns this off, globally or for one feed (`FeedEntity.autoAddToMyEpisodes`). Regular SmartPlaylists do not receive episodes automatically.

Downloads that the user starts join My Episodes too, from any feed. The global settings "Episodes I download myself" (on by default), under the same heading, and "Place of manual downloads" (top by default) decide whether and where. While My Episodes is playing, "top" is the place right after the current episode, in the list and in the queue, so the download plays next. An episode that is already in the list keeps its place.

**When an episode leaves the list by itself**
- A finished episode leaves My Episodes, whoever added it: at 90% played, at the end, or when it is marked as played. An episode that is added again afterwards stays until it is finished again.
- An episode that joined because it was downloaded also leaves when its download is deleted, by the user or by cleanup (`ManualPlaylistEpisodeCrossRef.isAutoAdded`). An episode that the user added stays and can still be streamed.

Neither changes the active queue, so playback goes on as before.

#### My Episodes Data Model Clarification

The `isInMyEpisodes: Boolean` and `addedToMyEpisodes: Long?` fields on `EpisodeEntity` are the source of truth for My Episodes membership. The `ManualPlaylistEpisodeCrossRef` table tracks order within My Episodes.

```
My Episodes membership = EpisodeEntity.isInMyEpisodes == true
My Episodes order      = ManualPlaylistEpisodeCrossRef.position WHERE playlistId = MY_EPISODES_ID
Queue execution        = QueueSnapshotEntity generated from My Episodes contents in order
```

#### Behavioural Distinction: My Episodes vs SmartPlaylist vs Queue

| Dimension | My Episodes | Regular SmartPlaylist | Active Queue (Snapshot) |
|---|---|---|---|
| Populated by | Manual + optional auto-add | Rules only | Generated from either |
| User-editable order | Yes (the menu of a card, or "Reorder") | No (order = sort rule) | Yes (drag = reorder snapshot) |
| Persists after rebuild | Yes (it IS the source) | N/A (re-evaluated) | No (replaced on rebuild) |
| Deletable | No | Yes | Implicitly on regeneration |
| Can be deleted by rule changes | No | Contents change on re-eval | No (frozen snapshot) |
| Drives playback | Yes (via snapshot) | Yes (via snapshot) | Yes (directly) |

#### Queue Operations (My Episodes)

- Reordering (updates `ManualPlaylistEpisodeCrossRef.position` and `QueueSnapshotItemEntity.position` in active snapshot atomically), in two ways:
  "Move up", "Move down" and "Move to top" in the menu of a card, and "Reorder" in the menu of the screen. "Reorder" shows a handle on every card
  in place of "Add to Up next" and the menu, until "Done" (a button above the list, the menu, or Back). A card has no handle otherwise
- The queue follows a new order only when it was started from My Episodes and still has its order. A shuffled queue stays as it is.
- The episode menu removes an episode, with "Undo" — removes from `ManualPlaylistEpisodeCrossRef` AND sets `EpisodeEntity.isInMyEpisodes = false`. Does NOT delete the episode. It also leaves a queue that was started from My Episodes, unless the queue is at that episode now.
- "Clear My Episodes" — asks first, then clears all `ManualPlaylistEpisodeCrossRef` rows for My Episodes + deactivates the active snapshot if it was started from My Episodes. Sets `isInMyEpisodes = false` for all affected episodes.
- "Add all new from feed X" — batch-inserts eligible episodes into `ManualPlaylistEpisodeCrossRef` + sets `isInMyEpisodes = true`

**Queue persistence:**
Queue order is stored in `QueueSnapshotItemEntity.position` (integer) within the active `QueueSnapshotEntity`. Reordering calls `QueueSnapshotDao.updateItemPosition()` for each affected item. EpisodeEntity carries no queue-position state. (QA finding #1.)

**Playlist header actions (PlaylistHeaderActionBar):**
- Play All (from top)
- Shuffle (generates snapshot in shuffled order — does NOT reorder My Episodes itself)
- Clear My Episodes
- Add More (opens feed/category picker)

### 7.6 Playback Engine

#### Media3 / ExoPlayer Integration

Playback is handled by `PlaybackService` which extends `MediaSessionService`. This enables:
- Background playback
- Lock screen controls
- Notification controls
- Android Auto integration
- Bluetooth AVRCP

`PlaybackService` maintains a `MediaSession` and `ExoPlayer` instance. The `ExoPlayer` queue mirrors the current Smart Playlist or manual queue.

#### Playback Features

**Variable Speed Playback:**
- Range: 0.5x, 0.6x, 0.7x, 0.8x, 0.9x, 1.0x, 1.1x, 1.2x, 1.3x, 1.4x, 1.5x, 1.75x, 2.0x, 2.5x, 3.0x, 4.0x
  *(Note: original BeyondPod range was 0.3x–3.0x. This spec extends it for modern users.)*
- Per-feed speed override supported
- Per-playlist speed override supported (SmartPlaylistEntity.playbackSpeedOverride)
- Speed persists across restarts (saved in AppPreferences)
- **Three configurable preset speed buttons** in the speed popup (user-configurable, default: 1.0x / 1.5x / 2.0x)
- Shown as "Speed" charm/button on full player

**Skip Silence:**
- Uses ExoPlayer `SilenceSkippingAudioProcessor`
- Toggle in player controls (and in Settings > Playback)
- Saved as user preference; per-playlist override available
- **Configurable parameters (in Settings > Playback > Skip Silence Options):**
  - Minimum silence duration: 500ms / 1000ms / 1500ms / 2000ms (default 1000ms)
  - Aggressiveness: Low / Medium / High (maps to silence threshold amplitude: -60dB / -50dB / -40dB)

**Sleep Timer:**
- End of current episode
- 5, 10, 15, 30, 45, 60, 90, 120 minutes
- Custom duration (number picker)
- Timer shown as countdown in player
- "Shake to reset" option (accelerometer-based, opt-in)

**Skip/Rewind:**
- Configurable forward/rewind intervals: 10, 15, 20, 30, 45, 60, 90, 120 seconds
- Double-tap skip on player
- Headset button configuration (single press / double press / long press → configurable action)

**Headset Button Actions (configurable per press type):**
- Play/Pause
- Next Episode
- Previous Episode
- Skip Forward
- Rewind
- Speed Up
- Speed Down

**Volume Boost (LoudnessEnhancer):**

> **Implementation directive (QA finding #2):** ExoPlayer/Media3's `player.volume` property maxes at 1.0f (100%). Setting it above 1.0 causes clipping distortion and is not supported. Software gain beyond 0dB **must** be implemented using Android's `LoudnessEnhancer` audio effect.

Implementation:
```kotlin
// In PlaybackService, after ExoPlayer is prepared and audio session is available:
val loudnessEnhancer = LoudnessEnhancer(exoPlayer.audioSessionId)

fun applyVolumeBoost(boostLevel: Int) {
    // boostLevel: 0 = global default, 1 = no boost (0dB), 2–10 = increasing gain
    // Map to millibels: level 1 → 0mB (0dB), level 10 → 1000mB (10dB)
    // Linear mapping: gainMillibels = (boostLevel - 1) * 111 (≈1dB per step from level 2)
    val gainMillibels = if (boostLevel <= 1) 0 else ((boostLevel - 1) * 111).coerceAtMost(1000)
    loudnessEnhancer.setTargetGain(gainMillibels)
    loudnessEnhancer.enabled = gainMillibels > 0
}
```

Scale definition:
| UI level | Gain (dB) | Gain (mB) |
|---|---|---|
| 1 (no boost) | 0 dB | 0 |
| 2 | ~1.1 dB | 111 |
| 5 | ~4.4 dB | 444 |
| 10 (max) | ~10 dB | 1000 |

Notes:
- `LoudnessEnhancer` requires API 19+ (satisfied by our API 26 min)
- Must be re-created when `exoPlayer.audioSessionId` changes (e.g., after `prepare()`)
- Dispose with `loudnessEnhancer.release()` in `onDestroy()`
- The `LoudnessEnhancer` applies a perceptual loudness model (ITU-R BS.1770), which is better than naive linear gain — lower risk of clipping than `player.volume = 2.0f`
- At boost level 10 (+10dB) there is still a clipping risk with very loud source material; document this in the UI tooltip ("High boost levels may distort with loud audio")
- Re-apply boost after every `player.prepare()` call since audio session ID may change

**Volume Navigation:**
- Volume up/down hardware buttons can optionally control playback position (skip forward/back) instead of volume
- Toggle in Settings

**Audio Focus:**
- Follows Android audio focus guidelines
- Duck on notification sounds (reduce volume, don't pause) — configurable; "Pause on Notification" option available
- Pause on incoming call
- Resume after call ends (configurable)
- Pause when headphones disconnected (configurable)
- **Resume on headphone reconnect** (configurable): when wired headphones are reconnected, auto-resume after a configurable delay (0 = disabled, or 1–30 seconds)
- **Resume on Bluetooth reconnect** (configurable): when a Bluetooth device reconnects, auto-resume after configurable delay (default 5 seconds; accounts for Bluetooth handshake time)

**Playback Failure Handling:**

The player must never crash silently. For every failure type there is a defined recovery path:

| Failure | Recovery |
|---|---|
| Local file missing/not found | Stream the episode instead. If that fails too, say why and skip to next in queue. The next feed update downloads the file again |
| Local file corrupt (decode error) | Say why and skip to next in queue |
| Stream URL unreachable (no network) | Stop, show "No connection". The episode stays loaded, and play continues it |
| Stream URL returns 4xx/5xx | Say why and skip to next in queue |
| Stream fails mid-playback | Pause, show retry prompt; after 3 auto-retries, skip to next |
| Download fails | A broken connection is tried again four times. Then mark `FAILED` and store the reason in `downloadError`, which the episode details show. For a download the user asked for, also show a message at once |
| Partial file detected on download start | Go on from it only if the server confirms that the file is still the same (§7.7), else start again |

**Metadata Publishing (Bluetooth / AVRCP / Scrobbling):**
- Publish current episode title + feed name + artwork to Bluetooth AVRCP 1.3 (Android 4.3+ native via MediaSession)
- "Publish Current Episode" setting (Advanced): legacy method for older devices/car stereos
- Last.FM scrobbling: when enabled, publish episode play events to Last.FM via their API (configurable in Settings > Advanced)

**Continuous Play:**
- When episode ends, auto-advance to next in current playlist/queue

**After an episode, play** (`FeedPlayOrder`):
- Playing an episode from its feed queues that episode and the ones that follow it in the feed's direction, 15 in total. Never the whole back catalogue, and never episodes before the tapped one.
- The direction is towards the newer episode, which is up the list: part 2 of a show follows part 1.
- "Play All" in a feed queues the 15 newest unfinished episodes in that direction. A feed that downloads in order starts at its oldest unfinished episode.
- The global setting "After an episode, play" (newer by default, older, or in the order shown) changes this, and each feed can override it.
- "The next in the list" goes down the list, in the order of the podcast's "Sort by". "Play All" then takes the first 15 unfinished episodes of the list.
- Changing "Sort by" or this setting does not change what is in Up next.
- A feed with `DOWNLOAD_IN_ORDER` (a serial) always plays from old to new.
- Newer and older go by date, whatever "Sort by" shows. A folder is different: it plays down the list as shown, to the end, without the limit of 15. It never goes on into another book.
- Playlists and My Episodes play in the order they show.
- Configurable "end of playlist" action: Stop / Loop / Play Next Playlist

**Chapter Support:**
- Parses `<podcast:chapters>` namespace URL
- Fetches chapters JSON
- Shows chapter list in full player
- Skip to next/previous chapter

**Video Playback:**
- Full-screen video player (`MovieView`)
- "Play audio only" option for video podcasts (strips video, plays audio via ExoPlayer)
- Remembers preference per feed

#### Player UI

**Up next (the right panel, §10):**
- The number of episodes and the time that is left of all of them together, "more than" when the length of one is not known
- The episode that is playing, clearly marked and in a fixed place, then what follows
- Drag to reorder, or "Move up" and "Move down" in the menu. The menu also has "Play now" and "Remove from Up next" (with "Undo"). "Clear" removes
  everything after the current episode
- The full player shows the title of the next episode, which opens the panel too
- "Add to Up next" on the card of an episode puts it at the end, once. The same button takes it out again, and both offer "Undo". With nothing
  in Up next it starts one, behind the episode in the player. It never changes what plays now

**Mini Player (at the bottom of every screen):**
- Appears when an episode is loaded (even paused)
- Two looks, in Settings > Interface > Floating mini player (a switch, off by default, in backups as `FLOATING_MINI_PLAYER`). The change shows at once
  - Off, the bar: from edge to edge at the bottom. It takes its own room: nothing of a screen is ever behind it
  - On, the floating card: round corners, a shadow, and a gap of 10dp at both sides, below it and above it. It is solid, in the colours of the
    bar, so its text is as readable. It stands over the bottom of the screen, above the buttons of Android, and the screen goes on behind it:
    a list shows below and beside the card. Everything that scrolls on a screen ends with room for the card (`LocalPlayerSpace`,
    `clearOfPlayer`), so its last item can be scrolled clear of it; a button at the bottom of a screen stands above the card, and a screen
    that does not scroll ends above it. A new screen needs the same
- Both looks have both sizes, the same content and the progress line
- A message such as "Undo" stands above the player in both looks, never behind it
- Two sizes, in Settings > Interface > Mini player. Large (the default, 96dp): artwork of 66dp, a title of two lines, skip back, play/pause and skip
  forward. Small (64dp): artwork of 44dp, a title of one line, play/pause and skip forward. Both grow with the text size of the phone
- Both show the progress and how many minutes are left
- A tap opens the full player. So does dragging it up: the player comes along with the finger
- A swipe to the left that starts on the mini player closes the player, in both looks. The mini player follows the finger. It closes when it
  was dragged 40% of its width, or flicked to the left after 15% of it; a shorter or slower swipe goes back to its place, and so does one
  that ends with a flick to the right. "Close player" is the same for a screen reader, as an action on the mini player
- Closing pauses, saves the position, takes the notification of the player away and hides both players. Up next stays as it is. "Player
  closed" offers "Undo" for a few seconds, which brings the episode back where it was: playing if it played, loaded and paused if it was
  paused (then nothing asks about mobile data and no stream is fetched; the play button does that). The answer "Stream anyway" of before is kept
- The player comes back as soon as anything plays: an episode in the app, the widget, a car, or a play button elsewhere while the app is
  still running. The offer to undo goes then
- "Stop playback" in the menu of the full player does exactly what the swipe does
- The other drags on the mini player keep their meaning: to the right opens the Podcasts panel, up opens the full player. A slanting drag is
  the one it leans to, decided once when the finger has moved far enough (`playerGesture`); exactly between up and sideways counts as up
- While casting, closing does what "Stop playback" always did there: the episode stops on the Cast device, its position is saved, and the
  device stays connected, so the next episode that is played goes to it. "Undo" plays it on the device again
- "Stop playing when I close the app" (§7.6) does not depend on the look, and shows no "Undo": the app is closed

**Full player:**
- It is a sheet over the screen, not a screen of the navigation (`PlayerSheet`). It comes up from the mini player and goes back into it, and the
  screen below stays as it was. Nothing fades through anything
- Opening: a tap on the mini player, or dragging the mini player up. Closing: dragging the player down, Back (button or gesture), or the arrow
  in its title bar. A fling counts; otherwise a quarter of the way is enough, and a short or slow drag goes back to where it began
- Its up and down never take a sideways swipe (the panels), the progress slider, or scrolling: a player that is higher than the screen scrolls
  first and goes down only from its top
- With animations switched off on the phone, it arrives at once
- From top to bottom: the artwork, as large as the screen allows; the title, over up to three lines; the podcast and the date; the progress
  slider with the time played and the time left; previous episode, skip back, play or pause, skip forward, next episode; the speed (a tap for
  the next one, a long press to choose) and the sleep timer; "Up next" and "Notes"; the title of the next episode
- The two skip buttons show the user's own amounts, in seconds
- "Up next" and "Notes" stand side by side, and below each other when the text of the phone is too large for that
- On its way up or down its title bar is as high as at the top: it gives up the room for the status bar as far as the player is down
- Cast and Up next are in its title bar, as on every screen. Its menu has the actions of the episode and "Stop playback"
- Only the slider and the two times follow the player twice a second. The rest is drawn again when something about the episode changes

**Episode details:**
- One title bar, with Back and the menu of the episode
- A card with the artwork, the whole title, the name of the podcast (a tap opens the podcast), the date and the length. Under it the buttons
  "Play" or "Pause", "Download" ("Try again", "Cancel download", "Delete download"), and "Add to My Episodes" or "Remove from My Episodes". Then
  where the episode is and why a download or playback failed. A file in a folder of the user has no download button
- A card with the notes. Paragraphs and lists stay as they are, each item of a list with a mark. The text can be selected and copied
- Links in the notes can be tapped: links of the feed's HTML and addresses that are written out, also for episodes stored before. Only http,
  https and mailto open
- An address without http or https is a link when it is clearly a web address (`LinkedText.isWebAddress`): it starts with "www.", or it is
  the name of a server with a known ending ("example.com", "example.co.uk") that stops there or goes on with a path ("example.com/page").
  It opens with https. Endings that are also words ("it", "is", "to", "me") count only with a path, as in "youtu.be/x". Never a file name
  ("episode.mp3"), an abbreviation ("e.g."), a number, a mail address, or a new sentence that lacks its space ("the end.It was")
- Times such as 13:17 or 1:02:30 can be tapped when they are inside the episode's length (`Timecodes`): the episode plays from there. Whatever
  else was playing keeps the place where it was. When "Stream on Wi-Fi only" asks first, "Stream anyway" starts at the time that was tapped. A time of day ("10:30 am"), a ratio or a part of a longer number is left alone, and so is
  every time in an episode whose length the feed does not give
- The screen ends above the mini player, like every screen, or with room for the floating one

**Transport Controls Car Mode (player_transport_controls_car_mode):**
- Simplified, larger buttons: Rewind 30 | Play/Pause | Skip Forward 30 | Next Episode
- No seekbar (safety)
- Adapts automatically when Android Driving Mode is active

### 7.7 Download Manager

#### Download Architecture

The app downloads over its own connections (`DownloadRunner`, `FileDownloader`).

**What runs where** (decided 2026-12-25). The work that Android allows without a time limit because the user asked for something, a user-initiated job
from Android 14 and a foreground service before, downloads only what the user asked for. Automatic downloads run in ordinary background jobs, which get
about ten minutes at a time. The cost: while a long download of the user runs with the phone asleep, automatic downloads no longer ride along, and wait
for their own jobs.

**Why not Android's `DownloadManager`.** Until 2026-12-24 the app used it. On Android 17 it downloads one file at a time for the whole phone, so one server
that hangs, or one slow file, holds up every download of every app. The app cannot change that, and gave up healthy downloads that only waited for
their turn. Android 11 downloads them side by side.

Each download:
1. `DownloadRepositoryImpl.enqueue` checks that the episode is not in a folder feed, that the address is http or https, and the Wi-Fi-only setting
2. It claims the episode with one conditional UPDATE to `DOWNLOADING`. That fails when it is already downloading or downloaded, so nothing is downloaded twice.
   The database is the line: whatever ends the app, the claim is still there afterwards
3. `DownloadRunner` starts it when it is its turn. At least 50 MB of storage has to stay free
4. The file grows in `files/unfinished/`. Next to it is a small file that says what is known about it. It has no address, only a hash
5. A complete file moves to `files/podcasts/{feedId}/`, with the episode ID in its name. Only then the episode becomes `DOWNLOADED`, with `localFilePath` and
   `downloadedAt`, and auto-download looks at the feed again

A download that fails is marked `FAILED`. When the user asked for it, a message says why.

**What runs the downloads** (`DownloadJobs`):

| Downloads | Android 14 and later | Android 8 to 13 | Limits |
|---|---|---|---|
| Started by the user | A user-initiated job | A foreground service | No time limit. Both can only start while the app is on the screen |
| Automatic, and the rest | A background job | A background job | About ten minutes at a time. Fewer for an app that is rarely used. Waits while the phone sleeps deeply |

When Android ends such work, the downloads pause and go on in the next job. That never counts as a failure. Nothing is scheduled when nothing is in the line.

**A download never holds up another one.** Five automatic downloads run at a time, and those of the user start at once. A download without new data for 15
seconds goes to the end of the line when an automatic one waits for its place, and fails after three turns. One without new data for two minutes fails. Only a download that gets no place counts as waiting: while places are free nobody gives way. A download that starts again is counted from zero.
Only downloads that run are measured. Waiting for a turn, Wi-Fi, the internet or a new attempt is no failure.

**When the connection breaks:**
- The phone has no internet: the download waits, without counting attempts, and goes on when it is back
- The phone has internet: again after 30 seconds, 1, 2 and 4 minutes, then `FAILED`. An attempt that brought new data starts the count again

**Going on with a partial file.** Many podcasts put other advertisements in each download, so two attempts can give different files. The rest is only added when
the server confirms that the file is the same: the first answer had a strong ETag or a Last-Modified, the request sends it as `If-Range`, and the answer (206)
repeats it, with the same size and the right position. In all other cases the download starts again from the beginning.

**When a file is complete:** exactly the size that the server gave. Without a size, HTTP/2 and chunked answers mark their own end. An old-fashioned answer
without either ends when the server closes the connection. It counts as complete, unless it is more than 10% smaller than the feed says. Then
a second attempt has to end at the same size. A web page, an error message or an empty answer is never stored as an episode.

**The first start after an update from a version with `DownloadManager`** (`SystemDownloads`): finished files stay where they are, unfinished downloads are removed
from the system with their partial files, and start again once. Android can start a download once more while it is removed and create its file again, so the app looks
again until none comes back. It never deletes a file that an episode has.

**Failures that can pass** (no answer, a lost connection, a server problem) are tried again at the next feed update, manual downloads too. The reason names
the server that failed.

**Blocked servers.** Episode links often lead through tracking servers, which ad blockers block. When a download or a stream cannot connect, the app follows
the link to the server that failed and looks at the answer of the phone's own DNS:

| Answer | Text |
|---|---|
| 0.0.0.0, `::` or a loopback address | "Your network is blocking X, which this podcast uses to deliver episodes. This is usually an ad blocker or Private DNS. Allow X there, or try another network." |
| No address, with working internet | "Can't find X. An ad blocker may be blocking it, or the podcast's address may be wrong." |
| No working internet | The text about the missing connection |

X is the name of the server, which "Copy address" copies. A full address is never shown, copied or logged. The app does not go around the block.

**The app can be ended at any moment.** At app start `DownloadRunner.tidy` records a file that moved to its place just before, and deletes partial files that no
episode needs. The partial file of a failed download stays for a week, so the next attempt can go on with it.

**Folder feeds never take part.** Their episodes are the user's own files: the app does not download, reconcile,
clean up or delete them, not even when unsubscribing.

**Unsubscribing deletes the downloads.** A podcast with protected episodes is only removed when the user confirmed that those go too (§7.1), so no file stays that
the app cannot play. Folders marked by earlier versions, which left the files of protected episodes behind, are still skipped by the cleanup.

#### Network Settings

Two separate global settings, each with its key, default and accessor defined once in `AppSettings.kt`:

| Setting | Default | Applies to |
|---|---|---|
| Download on Wi-Fi only | On | Manual and automatic downloads. A feed can override it (`downloadOnlyOnWifi`) |
| Stream on Wi-Fi only | Off | Playing an episode that is not downloaded. There is no override per feed |

- "Wi-Fi only" means an unmetered connection for both. Mobile data and Wi-Fi marked as metered are blocked.
  A running download that may not use mobile data pauses as soon as the phone leaves Wi-Fi.
- **Nothing the user starts fails silently.** A blocked download or stream asks first, with a button that opens
  Settings. When the app is not on screen, a blocked stream (for example the next episode in the queue) posts a
  notification with the same choices. After a manual refresh, a message says that new episodes will download on
  Wi-Fi. Scheduled updates wait for Wi-Fi without a message.
- A blocked stream changes nothing else: the queue and the current episode stay as they are.
- Files on the device always play, and casting is not blocked, because the Chromecast uses its own connection.
- The check is made when an episode starts. A stream that is already playing is not stopped when Wi-Fi drops.
- The settings used to be one. A value the user had chosen carries over to both, including from an older settings
  backup. Users who never changed it get the defaults.

#### Downloads screen

From top to bottom:

1. One line: the space that the downloads use, and what is free on the storage that holds them
2. "Needs attention", only when there is something: downloads that failed or were blocked, each with the reason, "Try again" and "Dismiss"
3. "Downloading now": what runs or waits, with the progress, "Cancel", and why it waits: for Wi-Fi, for a connection, for its turn
4. "On this phone": the finished downloads by podcast, each with its number of episodes and their size. A group is closed until the user
   opens it. Its episodes are cards as everywhere; playing one makes the group Up next. Groups sort by size (the default), name or oldest download
5. Two clean-up actions, which use the same step as "Delete download": "Delete played downloads" in the menu, and "Delete all downloads of
   this podcast" in an open group. Both say how many episodes and how much space before the user confirms, and how many protected episodes
   stay. A protected episode is never deleted, also not one that was protected after the question. Played means finished: a played episode
   that was downloaded again is kept

The menu also has "Cancel all downloads". Folders that the user added are not on this screen: those files are their own.

- The state here and in the rows of episode lists comes from the same source. A row shows one download state, in one place

**Servers that are down or do not answer.** A server has 30 seconds to accept a connection. A download that gets no
new data for two minutes is stopped. The episode then shows as failed, with the reason in "Episode details" and a way to try again. Streaming
that fails also leaves its reason on the episode. A temporary problem is tried again at the next feed update.

#### Auto-Download Rules

Evaluated each time a feed is updated. **Critical ordering: cleanup runs BEFORE new downloads.**

```
For each feed after update:
  1. Determine the settings that apply (`FeedSettings`: the feed's own, else the global ones)

  DOWNLOAD_NEWEST strategy:
    a. [CLEANUP FIRST] Delete downloads outside the age and keep limits (see Automatic Cleanup)
    b. Take the downloadCount newest episodes, capped by the keep and age limits
    c. Claim those that are NOT_DOWNLOADED

  DOWNLOAD_IN_ORDER strategy:
    a. NO automatic cleanup (user manages manually, or Delete After Played setting)
    b. Find oldest N episodes (by pubDate ASC) that are NOT_DOWNLOADED
    c. Enqueue until downloadCount unplayed episodes are ready

  STREAM_NEWEST strategy:
    a. Mark latest downloadCount episodes as downloadState = QUEUED (streamable)
    b. No actual file download; just ensure URL is known

  MANUAL strategy:
    a. No automatic action
    b. If allowCleanupForManual = true, still run cleanup step
```

**Automatic Cleanup** (`CleanupPolicy`):
- "Delete episodes older than" goes by publish date. "Downloads to keep per podcast" keeps the newest episodes of a feed. Both are global, with an override per feed, separately for each.
- A download has to be within both limits, so a feed can have fewer episodes than "Downloads to keep per podcast". Automatic downloads never fetch an episode that is
  already past the age limit.
- **An episode the user downloaded is never deleted before it has been played.** Once it is played, both limits
  apply as for any other download. Downloading a played episode again protects it until it is played again.
- `isProtected` episodes and the episode that is playing are never deleted.
- "Downloads to keep per podcast" counts the newest downloads whether or not their episode is still in the feed, so a podcast whose feed lists 3 episodes can keep 5.
- An episode that waits in Up next is not removed while it is there, also beyond a limit. That is not `isProtected`: it ends when the episode leaves Up next.
- An automatic download that still waits is given up when newer episodes have taken its place. One that the user asked for never is.
- A download of the user that failed for a reason that can pass is tried again at ten feed updates, then only when the user asks.
- DOWNLOAD_IN_ORDER feeds, virtual folder feeds, and MANUAL feeds without `allowCleanupForManual` are never cleaned
  up. STREAM_NEWEST feeds follow the age limit only.

**Duplicate Detection:**
See Episode Identity & Deduplication Strategy in §5.1. A duplicate updates the metadata of the stored episode and
never creates a new record.

#### Storage Management

- Default folder: app-specific external storage
- User can change folder via folder picker
- Move files dialog: moves all existing downloads to new folder, updates `localFilePath` in DB
- "Free Space" indicator in Settings showing available storage

### 7.8 QuickPlay — Voice & Shortcut Playback

QuickPlay allows users to instantly start a SmartPlay-like session using a spoken or typed phrase, without navigating the UI. It is activated by:
- Voice search (Google Assistant / `MEDIA_PLAY_FROM_SEARCH` intent)
- Home screen shortcuts
- Third-party automation apps (Tasker, Llama) via broadcast intent
- In-app quick search bar

#### QuickPlay Syntax

Phrases are parsed against a simple grammar:

```
[order] in [source]
examples:
  "Newest in Technology"   → newest episodes from the Technology category
  "Oldest in BBC News"     → oldest episodes from the feed named "BBC News"
  "Random in all"          → random episodes from all feeds
  "Play episode stem cells"→ search all episodes for "stem cells" in title, play first match
```

Parsing logic:
1. Detect order word: "newest" | "latest" | "oldest" | "random" (default: newest)
2. Detect source after "in": match against category names, then feed names, then "all"
3. If "episode" keyword present: perform title search across all episodes
4. Build queue snapshot and start playback

#### QuickPlay Shortcuts

Users can create named home screen shortcuts (via long-press → "Add Shortcut"):
- Shortcut label (user-defined)
- Action: start specific SmartPlay list OR QuickPlay phrase
- Icon: customisable from material icon set

Shortcuts fire `Intent.ACTION_VIEW` with `wittrplayer://quickplay?phrase=...` which is handled by `ShortcutHandler` activity.

**Tasker / Automation Integration:**
The app listens for `com.wittrplayer.app.command.QUICK_PLAY` broadcast with extra `phrase` (String). This enables full automation of playlist creation from external apps.

### 7.9 Feed Discovery & Search

#### iTunes Podcast Directory Search

URL: `https://itunes.apple.com/search?media=podcast&term={query}&limit=25`

Returns JSON with `results[]` containing `feedUrl`, `trackName`, `artistName`, `artworkUrl600`, `genres`, `country`, `primaryGenreName`.

UI (AddFeedView):
- Search bar with voice search support
- Results in scrollable grid (2 columns on phone, 4 on tablet)
- Each card: artwork + podcast name + author
- Tapping card → FeedPreviewActivity

#### Browse by Category (Publishers)

Powered by iTunes categories API or a curated hardcoded list of popular feeds per genre.

Grid of genre chips: Technology, News, Comedy, True Crime, Business, Education, Health, Science, Arts, Sports, Society, Religion, Music, Kids, TV & Film, Government.

Tapping genre → publisher/feed list for that genre.

#### FeedPreviewActivity

Shows a preview of the podcast before subscribing:
- Header: artwork, title, author, website link
- Description
- Episode list (5 most recent, non-interactive)
- Subscribe button → triggers `FeedRepository.subscribeToFeed(url)`

### 7.9 Import / Export

#### OPML Import

- Open `.opml` file (via file picker or intent)
- Parse OPML XML
- Take every podcast entry, with its address (`xmlUrl`, in any capitals) and its name (`text`, else `title`, else the name in the feed itself)
- Groups become categories, in the order of the file. White space in names is tidied, and equal names are one category. A podcast in a group inside another
  group belongs to the inner one. "Uncategorized" is no category, and neither is a single group "feeds" around everything (Pocket Casts). An empty group is kept
- A podcast in two groups is subscribed once, with the first as its main category and the second as its secondary one
- New categories and podcasts go after the ones that are there, in the order of the file, whichever podcast loads first
- A podcast that is in the list already is skipped, and nothing about it changes. Only when it has no category, it gets the one of the file. It is the same podcast
  when the address is the same (without the scheme, capitals in the host and a closing slash) or redirects to it for good, never because of its title
- Categories with the same name are one, whatever the capitals
- The summary counts skipped podcasts as "already in your list" and says how many were moved into a category. Without anything new it says "All podcasts in this
  file are already in your list."
- A second import is refused with a message until the first has finished
- One bad entry never stops the import. A backup of another app is refused with "This is a backup from another app. Export an OPML file from that app and
  import that instead."
- Store all podcasts at once, then fetch them in the background, up to 6 at a time
- Show how many are fetched, then a summary that counts every podcast in the file once: ready, no episodes, needs attention, duplicates (by name), already
  in the list, without a web address, and removed since. Podcasts with a problem are listed with the reason, "Find this podcast", "Try again" and "Remove"
- The summary shows in the welcome, in Backup & Restore and above the list of podcasts until the user closes it with "Keep all". Backup & Restore opens it
  again. When the import finished in the background, a card below any screen says so once
- Import into existing categories if OPML has `<outline>` groupings that match existing category names

#### OPML Export

- Generate standard OPML 2.0 XML
- Group feeds under `<outline>` elements matching category names, in the order of the lists, with `text`, `title`, `type`, `xmlUrl` and `htmlUrl`
- A podcast with two categories is in both groups, the second time with `wittrplayer:secondary="true"`. Folder feeds are left out
- Save where the user picks, suggested name `subscriptions.opml`
- Share intent (share file, email, etc.)

#### Backup / Restore (.wpbak) — WittrPlayer Format

A full backup is one **ZIP archive** with the extension `.wpbak`. The user picks where to save it and which one to restore, with Android's
file picker. The extension and the name of the app in file names come from one place, `BackupFile`. Restore goes by what is in a file, not
its name, so `.bpbak` backups from before the app was called WittrPlayer restore as well.

**Contents (format version 2):**
```
WittrPlayer_backup_YYYYMMDD_HHMMSS.wpbak (ZIP)
├── BackupManifest.txt         # BackupFormatVersion, AppVersion, DatabaseVersion, BackupDate, FeedCount, EpisodeCount
├── categories.json
├── feeds.json
├── feed_categories.json
├── smart_playlists.json
├── episodes.json              # everything about an episode, including its play state
├── playlist_episodes.json     # My Episodes and other manual playlists, in their order
├── queue.json                 # the active queue
├── queue_items.json
└── settings.json              # the app's settings
```

- Each JSON file has the rows of one table, by column name, with their IDs. A column that an older backup lacks gets its default. A column that
  the app does not know is ignored.
- Never included: audio files, download numbers of Android, the folder for automatic backups, and passwords.
- The addresses of private podcasts are included. The screen says so, because such an address can hold an access token.

**Versions:**
- Version 3 is the backup from before an update. It has the manifest, `settings.json` and `database.db`: the database itself, as the old version
  of the app left it. To restore it, the app runs its migrations on a copy and turns that into version 2. A database that is newer than the
  app is refused.
- A higher format version is refused, with a message to update the app.
- Version 1, from builds before 2026-12-20, still restores. It holds no episodes, only play states by feed address and GUID, so the
  episodes appear after the next update. Its queue and settings cannot be restored.
- Backups of the original BeyondPod are refused (see below).
- A file that is damaged, or misses a part, is refused as well. Nothing changes then.

**Restore process:**
1. Check the file, then show its date and the number of podcasts and episodes, and ask.
2. Stop playback and updates. Store a safety copy of the current data in the app's own folder.
3. Replace everything in one database transaction, then the settings. There is no merging.
4. An episode counts as downloaded only when its file is on this phone, in the folder the app downloads to. Otherwise it is marked as not
   downloaded. Auto-download then follows its normal rules.
5. Update all feeds.

"Undo the last restore" puts the safety copy back, for 7 days. Downloaded files that the restored data does not use stay until then. After
that they are deleted, except for files of folder feeds and files that are in use again.

**Automatic backup:** on by default. There are exactly four files, and each new backup replaces the one before it:

| File | Replaced | Name on the restore screen |
|---|---|---|
| `<App>_daily.wpbak` | on every new date | "Today: ...", "Yesterday: ..." or "Latest: ..." |
| `<App>_weekly.wpbak` | every 7 days, counted from the installation | "Last week: ..." |
| `<App>_monthly.wpbak` | every 30 days, counted from the installation | "Last month: ..." |
| `<App>_before_update.wpbak` | before an update changes the database | "Before update to x.y: ..." |

- The first three are made at the first start. After that they are replaced while the phone charges or is idle.
- They are in `Download/<App>/Backups`, which needs no permission and stays when the app is uninstalled. The user can pick another folder, for
  example one that a cloud app keeps in sync, and go back.
- Android 8 and 9 have no such access to Download. There, the default is the app's own folder, which Android deletes together with the app. The
  screen says so.
- After reinstalling, the app cannot see the files of the earlier installation in Download. On the first start, when the folder is there but shows
  none of its files, the app offers once to open it with the folder picker (Android 11 and later). Automatic backups wait for the answer. With that access it sees, restores and replaces
  those files. Without it, "Restore from a file..." opens them, and the new files get a number, as in `<App>_daily (1).wpbak`.
- A new backup never overwrites a file directly. It is written next to the old one, read back and compared. Then the old one is deleted and the new
  one gets its name. If anything fails, the old one stays and the failure is logged.
- An empty library never replaces a backup with podcasts.
- When the app finds backups that it does not know, for example in a folder from another installation, it waits for the next period to replace them.
- The backup from before an update is made before Room opens the database. If the folder does not work or is slow, the app keeps the backup itself and
  stores it later. A failure never stops the update.
- "Back up now" replaces the daily backup, also while automatic backups are off.
- A failure gives one notification until a backup succeeds again. It can be switched off. The reason shows in the settings.

**Android's own backup** (Auto Backup and moving to a new phone) includes the database and the settings, and nothing else. Android skips it when
they are larger than 25 MB. On the first start after such a restore, downloads without a file are marked as not downloaded.

**Cloud Sync support**: the user can pick a folder or file of a cloud app that supports Android's file picker. Anything more is `[FUTURE]`.

---

#### Legacy BeyondPod 4.x Import (.bpbak) — OUT OF SCOPE FOR v1

> **Out of scope for v1.** Do not implement this section. OPML import is the only migration path from the original BeyondPod: users export OPML from the old app and import it here. The importer was removed from the code on 2026-12-19. The rest of this section is kept as a reference to the old format only.

> **Background**: The original BeyondPod app used an entirely different internal `.bpbak` format — SQLite database + XML + binary files. Users migrating from the abandoned app may have backups in this format.

**Detection**: If the `.bpbak` ZIP contains `beyondpod.db.autobak`, it is a backup of the original app. The app refuses it and points to OPML.

**Original BeyondPod .bpbak internal structure** (confirmed from real backup — `BeyondPod_Backup_2026-01-07.bpbak`):
```
BeyondPod_Backup_YYYYMMDD_HHMMSS.bpbak (ZIP)
├── BackupManifest.txt            # Plain text: version, date, device, file list
├── beyondpod.db.autobak          # Full SQLite database (copy of the live app database)
├── Settings.xml.autobak          # XML SharedPreferences: all app settings as key/value pairs
├── PlayList.bin.autobak          # Binary: active queue stored as device-absolute file paths
└── beyondpod_widget_info.autobak # Binary widget state (ignore on import)
```

**Legacy BackupManifest.txt format:**
```
BackupDate=Wed, 07 Jan 2026 16:53:53 GMT+01:00
BeyondPodVersion=4.3.321
DeviceModel=Samsung SM-S911B
BackupFiles=beyondpod.db.autobak|Settings.xml.autobak|PlayList.bin.autobak|...
```

**Legacy SQLite schema mapping** (`beyondpod.db.autobak` → WittrPlayer entities):

| Legacy table.column | WittrPlayer entity.field | Transform |
|---|---|---|
| `feeds.feedId` (UUID string) | — | Temp import key only; not stored in WittrPlayer |
| `feeds.name` | `FeedEntity.title` | Direct copy |
| `feeds.url` | `FeedEntity.url` | Canonical RSS URL; dedup key |
| `feeds.imageUrl` | `FeedEntity.imageUrl` | |
| `feeds.category` | `FeedCategoryCrossRef` | Pipe-string `"Primary\|Secondary"` → split on `\|` → look up category by name → insert cross-ref rows |
| `feeds.custDownload` | `FeedEntity.downloadStrategy` | Integer → `DownloadStrategy` enum |
| `feeds.maxDownload` | `FeedEntity.downloadCount` | |
| `feeds.maxTracks` | `FeedEntity.maxEpisodesToKeep` | |
| `feeds.maxTrackAge` | `FeedEntity.maxTrackAgeDays` | 99999 = keep forever |
| `feeds.trackSort` | `FeedEntity.episodeSortOrder` | Integer → `EpisodeSortOrder` enum |
| `feeds.fingerprintType` | `FeedEntity.fingerprintType` | -1=virtual, 1=hash, 2=GUID |
| `feeds.audioSettings` | `FeedEntity.playbackSpeed` | Format: `"speedIndex\|"` — speedIndex is 0-based index into speed table `[0.5, 0.6, 0.7, 0.8, 0.9, 1.0, 1.1, 1.2, 1.3, 1.4, 1.5, 1.75, 2.0, 2.5, 3.0]` |
| `feeds.username` | `FeedEntity.authUsername` | |
| `feeds.type` | `FeedEntity.isVirtualFeed` | 1=virtual folder, 3=RSS |
| `feeds.path` | `FeedEntity.virtualFeedFolderPath` | Only when type=1 |
| `tracks.orgRssItemID` | `EpisodeEntity.guid` | RSS GUID; primary dedup key |
| `tracks.name` | `EpisodeEntity.title` | |
| `tracks.url` | `EpisodeEntity.url` | Stream URL |
| `tracks.path` | `EpisodeEntity.localFilePath` | Absolute device path → mark `downloadState=DOWNLOADED` if path non-null, else `NOT_DOWNLOADED` |
| `tracks.totalTime` | `EpisodeEntity.duration` | Seconds → millis (×1000) |
| `tracks.playedTime` | `EpisodeEntity.playPosition` | Seconds → millis (×1000) |
| `tracks.played` | `EpisodeEntity.playState` | 0 + playedTime=0 → NEW; 0 + playedTime>0 → IN_PROGRESS; 1 → PLAYED |
| `tracks.downloadSize` | `EpisodeEntity.fileSizeBytes` | Bytes |
| `tracks.downloadPortion` | `EpisodeEntity.downloadBytesDownloaded` | Bytes downloaded; equals `downloadSize` when fully downloaded (partial download resume) |
| `tracks.locked` | `EpisodeEntity.isProtected` | 0=false, 1=true. **Honour this**: locked episodes must never be auto-deleted. |
| `tracks.showNotes` | `EpisodeEntity.htmlDescription` | Raw HTML |
| `tracks.description` | `EpisodeEntity.description` | Plain text |
| `tracks.pubDate` | `EpisodeEntity.pubDate` | Epoch millis |
| `tracks.parentFeedID` | join key | UUID string → resolve to WittrPlayer `FeedEntity.id` via UUID→Long mapping built during import |
| `categories` | `CategoryEntity` | Single table row, pipe-delimited: `"name^sortOrder\|"` — split on `\|`, then `^`, create one `CategoryEntity` per segment |
| `smartplaylist.playlistName` | `SmartPlaylistEntity.name` | |
| `smartplaylist.feedId` | `SmartPlaylistBlock.sourceId` | null = all feeds in category; UUID → resolve to WittrPlayer feed PK |
| `smartplaylist.categoryId` | `SmartPlaylistBlock.sourceId` | **Stored as category NAME string** (not integer); resolve to WittrPlayer `CategoryEntity.id` via name lookup (see Category Name Resolution below) |
| `smartplaylist.numEpisodes` | `SmartPlaylistBlock.count` | |
| `smartplaylist.sortOrder` | `SmartPlaylistBlock.order` | Map to `BlockEpisodeOrder` enum |
| `episode_history` | `EpisodePlayHistoryEntity` | Import all rows (play event audit log) |

**Category Name Resolution at import time (QA finding #3):**

Because the original `smartplaylist.categoryId` stores a category NAME (not an integer), category renaming creates a mapping fragility. The resolution algorithm at import time must be:

```
fun resolveCategoryByName(rawName: String, importedCategories: List<CategoryEntity>): Long? {
    // Step 1: Exact match (fastest, handles most cases)
    importedCategories.firstOrNull { it.name == rawName }?.id?.let { return it }

    // Step 2: Case-insensitive match (handles BeyondPod's inconsistent casing)
    importedCategories.firstOrNull {
        it.name.equals(rawName, ignoreCase = true)
    }?.id?.let { return it }

    // Step 3: Normalised match (strip leading/trailing whitespace + tabs)
    val normalisedRaw = rawName.trim().replace("\\t".toRegex(), " ")
    importedCategories.firstOrNull {
        it.name.trim().replace("\\t".toRegex(), " ").equals(normalisedRaw, ignoreCase = true)
    }?.id?.let { return it }

    // Step 4: Fuzzy match — if exactly one category contains the name as a substring
    val fuzzyMatches = importedCategories.filter {
        it.name.contains(rawName.trim(), ignoreCase = true)
    }
    if (fuzzyMatches.size == 1) return fuzzyMatches[0].id

    // No match: log warning, return null (playlist rule will have no category filter)
    Log.w("LegacyImport", "Could not resolve category name: '$rawName'")
    return null
}
```

**Post-import safety:** Once the import is complete and SmartPlaylistBlock records hold WittrPlayer `Long` category IDs (not names), renaming a category is perfectly safe. The FK is stable. The name-as-ID problem is confined entirely to the import path. Document this to future maintainers: the category name resolver is only ever called by `LegacyBpbakImporter`, never at runtime.

**Legacy Settings.xml.autobak mapping** (Android SharedPreferences XML format):

| Settings.xml key | DataStore key | Notes |
|---|---|---|
| `ScrobbleEnabled` | `scrobble_enabled` | boolean |
| `PauseOnNotification` | `pause_on_notification` | boolean |
| `TurnWiFiDuringUpdate` | `turn_wifi_during_update` | boolean — force WiFi on during feed updates |
| `BackwardSkipInterval` | `skip_back_seconds` | int (seconds) |
| `ForwardSkipInterval` | `skip_forward_seconds` | int (seconds) |
| `BTNextButtonAction` | `bt_next_button_action` | int → `BluetoothButtonAction` enum |
| `primarySmartplayId` | `primary_smartplaylist_id` | long; resolve legacy playlist ID to WittrPlayer playlist PK by name matching |
| `PRIVATE_FEED_DATA:{feedId}` | EncryptedSharedPreferences | Per-feed password; original key includes UUID feedId. During import: read value → store in WittrPlayer EncryptedSharedPreferences under `feed_password_{revivalFeedId}`, set `FeedEntity.hasAuthPassword = true` |
| `userNotificationPreferences` | `notification_preferences` | Pipe-delimited 20-boolean flags string — see Notification Preferences bit-field (§7.14) |

**PlayList.bin.autobak — queue migration:**

The original BeyondPod queue is stored as a sequence of absolute device file paths (ASCII strings). These paths are device-specific and will be invalid on the importing device.

Import procedure:
1. Parse `PlayList.bin.autobak`: extract all ASCII strings that look like file paths (start with `/`, length > 10)
2. For each path, extract the filename component (after last `/`)
3. Match filename against imported `EpisodeEntity.localFilePath` values
4. Build `QueueSnapshotEntity` from matched episodes in original path order
5. Log unmatched paths as "queue item not found on device" — skip silently, do not error
6. Show post-import summary: "Restored N of M queue items — files not present on this device were skipped"

**Legacy import UI flow:**
1. User opens a `.bpbak` file → app detects legacy format
2. Show dialog: "This is a BeyondPod 4.x backup. Import it into WittrPlayer?" with preview (feed count, episode count, backup date)
3. User confirms → `LegacyBpbakImporter` coroutine runs with progress dialog
4. On completion → show import summary: feeds imported, episodes imported, queue items restored, settings applied
5. Trigger background refresh of all imported feeds

### 7.10 Cross-Device Sync (gpodder.net / Nextcloud)

#### Provider Support

1. **gpodder.net** (default) — `https://gpodder.net`
2. **Nextcloud GPodder Sync plugin** — custom server URL

Both use the gPodder Sync API:
- `POST /api/2/auth/{username}/login.json` — authenticate
- `GET /api/2/subscriptions/{username}/{deviceId}.json?since={timestamp}` — get subscription changes
- `POST /api/2/subscriptions/{username}/{deviceId}.json` — upload subscription changes
- `GET /api/2/episodes/{username}.json?since={timestamp}` — get episode actions
- `POST /api/2/episodes/{username}.json` — upload episode actions

#### Sync Settings (CrossDeviceSyncSettingsFragment)

- Provider selector (gpodder.net / Nextcloud)
- Server URL field (for Nextcloud)
- Username + Password
- Device name / Device ID
- Sync subscriptions toggle
- Sync episode state toggle (play position, played status)
- Sync interval: Manual / 1h / 6h / 24h
- "Sync Now" button
- Last sync timestamp display
- "Disconnect" button

#### Sync Logic

**Subscription sync:**
1. Download remote subscription list
2. Compute diff vs local: new_remote (subscribe), removed_remote (unsubscribe)
3. Apply changes to local database
4. Upload local subscription list if changed since last sync

**Episode action sync:**
1. Download episode actions since `lastSyncTimestamp`
2. For each action: `play`, `download`, `delete`, `flattr` — update matching local episode
3. Upload local episode actions (played, position saves) since `lastSyncTimestamp`
4. Update `lastSyncTimestamp`

#### SyncWorker

Runs as a periodic `WorkManager` worker. Interval configurable. Requires `NetworkType.CONNECTED`.

### 7.11 Home Screen Widgets

Seven widget sizes, all built with `AppWidgetProvider` + `RemoteViews`. Widgets do **not** use Compose (not supported in widgets until later API levels — use XML RemoteViews).

| Widget | Layout file | Description |
|---|---|---|
| Mini | `bp_appwidget_mini` | Single play/pause button + artwork (1×1) |
| Small | `bp_appwidget_small` | Episode title + play/pause + skip (2×1) |
| Medium | `bp_appwidget_med` | Artwork + title + transport controls (2×2) |
| XMedium | `bp_appwidget_xmed` | Medium + feed name + progress (3×2) |
| Large | `bp_appwidget_large` | Full controls + seekbar + episode list (4×2) |
| XLarge | `bp_appwidget_xlarge` | All controls + upcoming episodes queue (4×4) |
| Lockscreen | `bp_appwidget_lockscreen` | Legacy lockscreen widget (API < 21) |

**Widget configuration (WidgetPreferences):**
- Widget size (if ambiguous)
- Background: transparent, dark, light, theme color
- Show/hide episode artwork
- Action buttons: configurable (e.g., button 1 = skip back, button 2 = speed)

**Widget actions:**
Each button in widget fires a `PendingIntent` to `WidgetUpdateReceiver` or directly to `PlaybackService`.

Available widget button actions (`WidgetActionPicker`):
- Play/Pause
- Next Episode
- Previous Episode
- Skip Forward (configurable seconds)
- Skip Back (configurable seconds)
- Open WittrPlayer
- Open My Episodes
- Speed Up / Speed Down

**Look:** both widgets have the colour of the mini player, not see-through, with white and light grey text, and buttons of 48dp. They follow the
colour that the user chose (§12): the app keeps the colours for them in `ShownColours`, because a widget cannot read the theme.

**Pictures:** a row or the player widget shows the picture of the episode, or else of its podcast. For a folder of the user that is the cover the
app made (`BookCovers`), read from the phone. A Cast device shows no picture of a folder, because the files of a folder cannot be cast at all.

**Widget update trigger:**
Widgets update when `PlaybackService` broadcasts `ACTION_PLAYBACK_STATE_CHANGED`. Also update on episode download complete, and on a 60-second interval (for seekbar position).

### 7.12 Android Auto

The app is a media app for Android Auto, in both builds: a car shows it with its own screens for browsing and playing. Nothing of Google
comes with it; the manifest only has the name that Android Auto looks for (`com.google.android.gms.car.application`, with
`res/xml/automotive_app_desc.xml`), and the service answers to `MediaLibraryService` and `MediaBrowserService`.

**Who is a car** (`CarAccess`): Android Auto, the media apps of a car that runs Android itself, and Google's assistant, which carries out
"play ..." for both, and only when Android trusts the app (§9, `PlaybackAccess`). A car gets the library, may say what to play, and has the two
skip buttons. Everything else that connects keeps what it had: the buttons, no library, and no way to load something.

**Browsing** (`CarLibrary`). Android Auto shows four tabs at most:

| Tab | What it lists |
|---|---|
| Continue | What plays now, then Up next |
| My Episodes | My Episodes, in the user's order |
| Downloads | The podcasts with downloads, as on the Downloads screen, then the downloaded episodes of one |
| Podcasts | The categories in the user's order, then the podcasts of one, then its episodes |
| Audiobooks | The folders with audio, level by level, then the files. A tab of its own only in a car that shows five, and only for a user with folders; otherwise the first entry under Podcasts |

- Every list is the one the app shows, in the app's order: a podcast in its "Sort by" and with its filter, without the older episodes that
  the screen folds away. At most 100 entries of a list (`MAX_ITEMS`); the first ones are the ones a driver picks from
- An episode shows its title, then the podcast (or the date, in the list of one podcast) and what is left to play, and whether it is played,
  begun or downloaded, in the way cars show that
- Lists have no pictures: a car fetches none from the web. The playing screen has the artwork, as the notification has

**Playing.** A tap on an entry starts it the way a tap in the app does, with the same checks, and its list becomes Up next: My Episodes from
My Episodes, the downloads of the podcast from Downloads, the episode and what follows in the play order of the podcast from a podcast (a
folder plays to its end), and an entry of Continue only moves on in Up next. What an entry plays is worked out when it is tapped
(`CarLibrary.play`), from the library as it is then. `SessionPlayer.handleSetMediaItems` hands the request to the service; nothing a car sends
ever reaches the player itself.

- Play, pause, next and previous, the progress bar and seeking are those of the session, as for a headset
- Two more buttons skip back and forward by the amounts of the app, which their names say ("Skip back 10 seconds"). A car reads its buttons
  from the notification of the player, so that has them while a car is connected, and not otherwise
- The sleep timer, saved positions, speed and Up next are those of the app: a car starts and steers the same service

**Voice** ("play <podcast or episode>", `CarLibrary.find`, `CarSearch`): the podcast or folder whose name fits best plays as "Play" or "Play
All" on its screen does; else the episode whose title fits best, with what follows in its podcast. Only the user's library is searched, never
the web, and nothing is subscribed to. With no match the car is told "Nothing in your podcasts matches ...", and what plays goes on. Without
words ("play something") the last episode goes on. The same search answers "play ... on WittrPlayer" said to the assistant of the phone
without a car: the activity has the filter for `MEDIA_PLAY_FROM_SEARCH` and hands the words to the service.

**What cannot play.** While a car is connected, nothing asks on the phone. An episode that would need the answer about mobile data ("Stream on
Wi-Fi only") is named on the car screen, and the next unfinished one that can play without asking plays: of Up next, or of the list that the
episode was picked from (`moveOnInCar`). Any other failure is told to the car in the words that the app would show. Without a car nothing
changes: the phone asks as before.

**Not tried in a car.** Everything above was tested through the media browser that Android Auto uses, on emulators. `docs/TESTING_ANDROID_AUTO.md`
is the list for testers with a car.

### 7.13 Notifications

#### Playback Notification

`PlaybackNotificationManager` uses Media3's `DefaultMediaNotificationProvider` extended with custom actions.

**Only on the phone** (session 33). Every notification that the app builds itself is marked for this device only (`phoneNotification`,
`setLocalOnly`), so a car, a watch or another device that shows the phone's notifications leaves it out. A car may only show what is meant
for the driver, and none of these is. The notification of the player is Media3's and is how a car and a watch control playback.

| Notification | When | With a car connected |
|---|---|---|
| Player | While an episode is loaded | Shown by the car as the playing screen. Meant for the driver |
| "WittrPlayer", for a moment | A widget button starts the player | Phone only, silent |
| Downloading | While something downloads | Phone only, silent |
| Updating podcasts | During an update that Android runs in the foreground (below Android 12) | Phone only, silent |
| New episodes | An update found some (switch, on) | Phone only, silent |
| Episode downloaded | A download finished (switch, on) | Phone only, silent |
| Download failed | (switch, on) | Phone only, silent |
| Podcast could not be updated | (switch, off) | Phone only, silent |
| Automatic backup failed | (switch, on) | Phone only. The one that makes a sound |
| Not streamed over mobile data | "Stream on Wi-Fi only" held an episode back while the app is not on screen | Never posted while a car is connected: the car says it instead (§7.12) |

Notification channels:
- `CHANNEL_PLAYBACK` — ongoing, foreground service notification
- `CHANNEL_DOWNLOADS` — download progress (low priority)
- `CHANNEL_UPDATE` — feed update complete (default priority, dismissable)

Playback notification buttons:
- Rewind (configurable seconds)
- Play / Pause
- Skip Forward (configurable seconds)
- Next Episode
- Close (stop playback)

#### Download Notification

One silent notification while something downloads, for all downloads together:
- The title of the episode, or "Downloading 3 episodes", with the size and how many are waiting
- Progress bar, "Cancel" or "Cancel all". Tapping it opens Downloads
- It changes every two seconds at most, and goes when nothing downloads. Downloads that only wait show nothing
- Downloads also run when the user refused notifications

#### New Episodes Notification

When feed update completes and new episodes are found:
- Single notification: "X new episodes from Y feeds"
- Expanded: list of feeds with new episode count
- Tap → opens My Episodes
- Per-feed notification override (optional): "3 new episodes from [Feed Name]"

### 7.14 Settings

Settings are implemented as Jetpack Compose screens navigated hierarchically. The root settings screen has the following sections:

#### Settings that a feed can override

Both screens take the title, options and wording from `SharedSetting`, so they always match. `FeedSettings` decides which value applies. A feed
that follows the global setting shows its value, for example "Same as in Settings (5 episodes)".

**The words are the user's** (session 32). The user reads "podcast", never "feed", and "podcast address" where the web address is meant; folders
stay "folder". Names in the code, keys and stored values keep the old words (`DOWNLOAD_STRATEGY`, `STREAM_NEWEST`, `next_episode_in_feed`).
Older parts of this specification still use the earlier labels; the table below and `SharedSetting` have the ones on screen.

| Setting | Options | Default |
|---|---|---|
| What to download (`DOWNLOAD_STRATEGY`) | The newest episodes, From the oldest in order, Don't download I stream, Only what I ask for | The newest episodes |
| How many new episodes to download | Off, 1, 3, 5, 10, 20 | 1 episode |
| Downloads to keep per podcast | 1, 3, 5, 10, 20, 50, No limit | 5 episodes |
| Delete episodes older than | 1 week, 1, 3 or 6 months, 1 year, Never | Never |
| Auto-delete played episodes | On, Off | Off |
| Download on Wi-Fi only | On (Wi-Fi only), Off (Any connection) | On |
| Episodes the app downloads for me (under "What goes into My Episodes") | On, Off | On |
| Playback speed | §7.6 | 1× |
| Volume boost | Off, +1 to +9 dB | Off |
| Skip the start of every episode, Skip the end of every episode | Off, 5 to 120 seconds | Off |
| After an episode, play (`NEXT_EPISODE`) | The next newer one, The next older one, The next in the list | The next newer one |

**A switch explains itself.** Under its title every switch on the settings screen has a sentence that says what it does (`SharedSetting.explanation`,
`NotificationSetting.explanation`), never "On" or "Off": the switch shows that. A podcast chooses between on, off and the global value, so there
the two words are the choices.

Every other setting is global only and is not on the feed screen. A folder feed shows no download settings. A new subscription follows the
global settings for everything.

#### General Settings

- Default sort order for episode list: Newest First / Oldest First
- Default filter: All / New / Downloaded
- Mark episodes as played when: Never / Episode ends / Seekbar passes 90%
- Auto-open player when episode starts (toggle)
- Show episode thumbnails (toggle)
- Keep played episodes: Forever / 1 day / 3 days / 7 days / 14 days / 30 days / Delete immediately
- Screen orientation lock: System / Portrait / Landscape

#### Podcast updates

On screen: "Podcast updates", with "Check for new episodes automatically", "How often" ("Every 4 hours") and "Update on Wi-Fi only".

- Auto-update feeds (toggle)
- Update interval: 15 min / 30 min / 1h / 2h / 4h / 6h / 12h / 24h / Manual
- Update on Wi-Fi only (toggle)
- Update on start (toggle)
- Update only between hours: [from] and [to] (time range picker)
- Background update notification (toggle)
- Maximum concurrent updates: 1 / 2 / 4
- **Enable Wi-Fi during update** (toggle) — `turn_wifi_during_update` DataStore key.
  If enabled: before starting a scheduled feed update, programmatically enable Wi-Fi if it is off.
  After update completes, restore Wi-Fi to its previous state.
  Original BeyondPod key: `TurnWiFiDuringUpdate`. Note: Android 10+ restricts programmatic WiFi
  enable to system apps — on API 29+, show a `WifiManager.ACTION_REQUEST_ENABLE` intent instead
  and document the limitation in the UI. On API 28 and below, `WifiManager.setWifiEnabled()` works.

#### Download Settings

- Auto-download new episodes (toggle, global default)
- Episodes to download per feed: 1–20 (spinner)
- Episodes to keep per feed: 1–50 / Keep All
- Download on Wi-Fi only (toggle, default on). Applies to downloads only, see §7.7
- Download folder (folder picker)
- Delete played episodes (toggle)
- Delete played after: Immediately / 1 day / 3 days / 7 days
- Auto-delete when storage low (toggle)

#### Playback Settings

- Default playback speed: 0.5x – 4.0x (original BeyondPod: 0.3x–3.0x)
- Preset speed buttons 1 / 2 / 3: configurable values (default: 1.0x / 1.5x / 2.0x)
- Skip silence (toggle)
  - Minimum silence duration: 500ms / 1000ms / 1500ms / 2000ms
  - Aggressiveness: Low / Medium / High
- Rewind on pause: 0 / 2 / 5 / 10 / 15 / 20 / 30 sec
- Skip back duration: 10 / 15 / 20 / 30 / 45 / 60 / 90 / 120 sec
- Skip forward duration: same
- Default volume boost: 1 (no boost, 0dB) to 10 (max, ~10dB) — implemented via `LoudnessEnhancer`; do NOT use `player.volume > 1.0f` (clips). See §7.6 Volume Boost.
- Continue after call (toggle)
- Pause on headset disconnect (toggle)
- Resume on headset reconnect delay: Disabled / 1s / 3s / 5s / 10s
- Pause on Bluetooth disconnect (toggle)
- Resume on Bluetooth reconnect delay: Disabled / 3s / 5s / 10s / 30s
- Duck on notifications (toggle — reduce volume instead of pausing)
- Stop playing when I close the app (off by default). Closing means swiping the app away from the recent apps. With the switch on, that
  saves the position, stops the player and takes its notification away. Up next stays as it is, and downloads and feed updates carry on. An
  episode that plays on a Cast device plays on. The switch is in backups
- Say "Tinkety tonk", with the line "A spoken sign-off when your listening ends.": Off / When everything has finished (default; below it
  "After the last episode in Up next, or when the sleep timer stops playback") / After every episode. Below the choices: "Never when you
  pause or stop yourself, and never while casting." (the build without Cast leaves the second half out). The stored names are `OFF`,
  `END_OF_QUEUE` and `EVERY_EPISODE`. The app says it once playback has really finished: the queue ran out, continuous playback stopped after
  an episode, or the sleep timer paused it. With "After every episode" it also comes between episodes, before the next one starts.
- The sound (`RecordedSignOff`): when the app was built with a sound file named `tinkety_tonk` in `app/src/main/res/raw/` (wav, mp3, ogg or
  m4a), that recording plays. It is found by name at run time, so adding the file needs a new build and no change of code. Without the
  file, or when it cannot be played to its end, Android's text-to-speech says the phrase (`SpokenSignOff`). Either way it plays as media, at
  the media volume, and asks for no audio focus, so it never makes another app pause or go quiet. The repository has no such file; the
  owner records it.
- Pause on notification: toggle (pause playback on any notification sound)
- Use hardware volume buttons for seeking (toggle — repurposes vol+/vol- as skip forward/back)
- Enable fade-in on play (toggle)
- Keep 'Paused' notification (toggle — when off, notification disappears on pause)
- After playing: Do Nothing / Delete Episode / Delete and Play Next

#### Headset Button Settings

Long Press action:
  - None / Play-Pause / Next / Skip Forward / Speed Toggle / Sleep Timer

Double Click action:
  - None / Play-Pause / Next / Previous / Skip Forward / Rewind

Triple Click action:
  - None / Play-Pause / Next / Previous

#### Interface Settings
- Theme: System (default) / Light / Dark. "System" says what it means at this moment: "System (light now)"
- Colour: Teal (default) / Plum / Amber / Blue, and on Android 12 and later "My phone's colours". Each is shown as a swatch. See §12
- Mini player: Large (default) / Small, see §7.6
- Floating mini player (switch, off by default): "Shows the player as a card that floats above the list." Off is the bar at the bottom. See §7.6
- Remember which categories are closed (switch, on by default) and Show unplayed counts on podcasts (switch, off by default), see §7.1. Both
  are in backups
- Artwork in My Episodes: Podcast (default) / Episode. Which picture the cards of My Episodes and the rows of Up next show first; the other one
  is used when that is missing. With Podcast one show always looks the same. In backups (`MY_EPISODES_ARTWORK`)

#### Player Integration Settings

- Default player: Internal / External audio player / External video player
- External audio player package name (if selected)
- External video player package name (if selected)
- Episodes visible in Music Player (toggle — writes to MediaStore)

#### Widget Settings

- Widget background style: Transparent / Dark / Light / Theme
- Widget button 1–4 action (per button action picker)

#### Notification Settings (OS settings deep link + BeyondPod overrides)

- New episode notification (toggle)
- Show notification per feed (toggle)
- Download complete notification (toggle)
- Update log notification (toggle)

**Notification preferences bit-field** — stored as `notification_preferences` in DataStore as a pipe-delimited string of 20 boolean flags (0 or 1). Matches the original BeyondPod `userNotificationPreferences` SharedPreferences key format: `"1|0|0|1|1|1|0|0|1|1|1|1|0|1|0|0|0|0|0|0|"`.

| Flag index | Setting | DataStore key |
|---|---|---|
| 0 | New episodes available (heads-up notification) | `notif_new_episodes` |
| 1 | New episodes — show when screen is off only | `notif_new_screen_off_only` |
| 2 | New episodes — vibrate | `notif_new_vibrate` |
| 3 | Download complete notification | `notif_download_complete` |
| 4 | Download complete — vibrate | `notif_download_vibrate` |
| 5 | Update log notification | `notif_update_log` |
| 6 | Update log — show only on errors | `notif_update_errors_only` |
| 7 | Update log — vibrate | `notif_update_vibrate` |
| 8 | Playback notification visible during playback | `notif_playback` |
| 9 | Playback notification — persistent (survives swipe dismiss) | `notif_playback_persistent` |
| 10 | Playback notification — show on lock screen | `notif_playback_lockscreen` |
| 11 | Playback notification — show artwork | `notif_playback_artwork` |
| 12 | Playback notification — compact actions include skip | `notif_playback_skip_action` |
| 13 | New episode notification per-feed (show which feed) | `notif_per_feed` |
| 14 | LED notification light | `notif_led` |
| 15–19 | Reserved for future flags | — |

Store internally as `List<Boolean>` (size 20). Serialise to pipe string for legacy backup/restore compatibility. Provide individual DataStore keys for each flag — do NOT store as a single string in DataStore (the string form is only for backup interchange and legacy import).

#### Synchronization Settings

→ Navigates to CrossDeviceSyncSettingsFragment (see §7.10)

#### Backup & Restore

→ Navigates to the Backup & Restore screen: restore, automatic backup, full backup to a file, OPML and settings (see §7.9). The time of the
last backup and "Back up now" are on the settings screen itself too.

#### Feed Update Settings (additions)

- Update feeds on WiFi only (toggle) — **separate from download WiFi restriction**
  - Allows updating feed metadata on mobile but restricting file downloads to WiFi
- Maximum concurrent feed updates: 1 / 2 / 4

#### Advanced / Debug Settings

- Enable detailed logging (toggle)
- View the app log (log viewer composable)
- View Android log
- Allow streaming on mobile data (toggle)
- Use mobile data for updates (toggle)
- Allow cleanup for manual downloads (global toggle — applies to feeds with MANUAL strategy)
- Mark read on scroll (toggle, default OFF) — auto-marks episodes as read when scrolled past
- Custom HTTP User Agent string (text field; empty = the default agent, `WittrPlayer/<version>`)
- Connection timeout: 10s / 30s / 60s / 120s
- Publish current episode (toggle) — legacy Bluetooth metadata publishing for older car stereos
- Last.FM scrobbling: enable toggle + username/password fields
- Analytics opt-in (toggle) — disabled by default, opt-in only. Not in the app: it collects nothing today (§1)
- Reset all settings to default

#### Storage Settings (new section)

- Download folder (folder picker)
- Storage usage display: list of feeds sorted by disk usage, each showing MB used + episode count
- Per-feed "Clean up" action from this list
- "Free up space" one-tap: delete all PLAYED downloaded episodes (respects isProtected)
- Total downloaded: X GB / Available: Y GB (visual bar)

#### About

A screen of its own, from Settings: "WittrPlayer", "made by a listener", the line "Hello to Jason Isaacs.", and the credit "Inspired by the
now-defunct BeyondPod". That credit is the only place where the app names the original (apart from the import help and the message that refuses
a backup of the original app).

- Version info
- Open source licenses
- GPL text
- GitHub link
- Changelog / What's New

---

## 8. UI Screens & Navigation

### Navigation Graph

```
Splash
  └── FirstRun (if first launch)
       └── → Main
  └── → Main (if returning user)

Main (the frame, on every screen)
  ├── Left panel "Podcasts"
  │   ├── [Category] → [Feed] → FeedEpisodeView(feedId), for a folder with its subfolders: [Folder] → … → [Book]
  │   ├── Add feed → search, by address, a folder
  │   ├── Manage podcasts
  │   └── Settings (the cog, at the bottom; a word when the text of the phone is large)
  ├── Screen, at the start My Episodes
  │   └── its title bar: Podcasts or Back, title, Cast, Up next, menu
  ├── Right panel "Up next"
  │   ├── the episodes
  │   └── Downloads, Playlists, Settings, Help, About (at the bottom, each with an icon and its name)
  └── Mini Player (persistent bottom)

FeedEpisodeView(feedId)
  │   ├── [SmartPlaylist] → PlaylistView(playlistId)
  │   ├── Add Podcast → AddFeedView
  │   └── Settings → SettingsRoot
  │
  └── Content Panel
      ├── FeedEpisodeView (default: last-viewed feed)
      └── Mini Player (persistent bottom)

FeedEpisodeView(feedId)
  └── EpisodeDetail(episodeId) [swipe-through pager]

PlaylistView(playlistId)
  └── Episode context → EpisodeDetail

FullScreenPlayer
  ├── Up next (the right panel)
  ├── Chapters list (bottom sheet)
  └── Show Notes (bottom sheet)

AddFeedView
  ├── FeedPreview(feedUrl) → subscribe
  └── PublisherResultsView(genre)

FeedPropertiesView(feedId)

CategoryPropertiesActivity(categoryId)

SmartPlaylistEditorView(playlistId)

SettingsRoot
  ├── SettingsGeneral
  ├── SettingsFeedUpdate
  ├── SettingsDownload
  ├── SettingsPlayback
  ├── SettingsHeadsetButtons
  ├── SettingsWidgets
  ├── SettingsNotifications
  ├── SettingsSync → CrossDeviceSyncSettings
  ├── SettingsBackupRestore → BackupRestoreView
  ├── SettingsAdvanced
  └── SettingsAbout

ImportFeedsView (OPML import)
DownloadsView
```

**Title bars**: each screen draws its own, always the same one (`AppBar`), and there is only one: the button of the left panel (My Episodes) or
Back (all other screens), the title, Cast (only the build with Cast), Up next with the number of episodes, and a menu with the actions of the screen.
**Back from a screen that a panel opened** leads to that panel, open, over My Episodes: Manage podcasts, Add feed, Settings, Downloads, Playlists,
Help, About, a podcast, and whatever else a panel opens. That holds for the Back of Android and for the arrow. A second Back closes the panel
(`PanelReturn`). What was opened on such a screen leads back to that screen first.

**The animation of Back**: screens fade into each other, for Back as for every other change, also while the finger moves in a Back gesture.
The navigation library would make the screen smaller there; that is switched off (`BackGestureTest`). Only Android's own animation is left, for
the Back that leaves the app from My Episodes.

**The panels** cover 86% of the width, at most 360dp, with the rest of the screen shaded.
- They open with their buttons, or by swiping anywhere on a screen: to the right for Podcasts, to the left for Up next. The panel follows the finger.
  From a quarter of its width it opens by itself, and a fast swipe always counts
- They close by swiping back, tapping outside, Back, or opening something from them. Rotating the phone keeps them open
- A swipe never acts on a row. On the mini player one swipe does: to the left, which closes the player (§7.6); a swipe to the left that
  starts anywhere else opens Up next. Scrolling, sliders and drag handles come first, and a touch at the edge of the screen belongs to
  Android's own Back gesture
- A screen reader hears only the open panel, and can close it

### Key UI Patterns

**Two-pane on tablets (sw600dp+):** not built. Tablets have the same panels as phones.

**Episode list scrolling:**
- Header pinned at top showing feed artwork, title, episode count, Last Updated
- Sticky "filter bar" below header with filter chips and sort dropdown
- Episodes in infinite scroll (lazy column)

**No swipe-to-action:**
Rows do not react to sideways swipes, see §7.2.

**Drag-to-reorder:**
Used in: My Episodes (only after "Reorder", see §7.5), Up next, Manage Categories. Use `LazyColumn` with `reorderable` (ReorderableColumn from `sh.calvin.reorderable` library).

---

## 9. Services & Background Work

### PlaybackService

```kotlin
@AndroidEntryPoint
class PlaybackService : MediaSessionService() {
    // Inject ExoPlayer via Hilt
    // Maintain MediaSession
    // Handle: play, pause, seek, skip, speed, queue management
    // Broadcast state changes to widgets
    // Handle audio focus
    // Handle headset button events (via MediaSession callbacks)
    // Handle sleep timer
    // Save play position to DB every 5 seconds during playback
    // On episode complete: mark played, advance queue, auto-download next
}
```

Foreground notification: must be shown within 5 seconds of `onStartCommand`.

### FeedUpdateWorker

```kotlin
@HiltWorker
class FeedUpdateWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val feedRepository: FeedRepository
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // inputData: FEED_ID (single feed) or ALL_FEEDS flag
        // Steps MUST run in this order — cleanup before download is critical for DOWNLOAD_NEWEST:

        // 1. Fetch + parse feed XML
        // 2. Run episode deduplication (see Episode Identity Strategy §5.1)
        // 3. Upsert new episodes (PlayState.NEW for all truly new episodes)
        // 4. Archive removed episodes (no longer in feed XML, isArchived = true)
        //
        // ── POST-UPDATE CLEANUP (QA finding #9 — AUTOMATIC, NOT OPTIONAL) ──────────────
        // 5. Enforce maxTrackAgeDays: mark episodes older than feed.maxTrackAgeDays as eligible
        //    for cleanup (unless isProtected = true — isProtected is always an absolute veto).
        // 6. Enforce maxEpisodesToKeep: if feed has downloadStrategy == DOWNLOAD_NEWEST,
        //    delete (or mark DELETED) oldest downloaded episodes beyond maxEpisodesToKeep,
        //    respecting isProtected. Cleanup runs BEFORE step 7 (download new episodes).
        //    Rationale: BeyondPod enforced retention limits post-update automatically.
        //    Deferring cleanup to a separate task creates a window where storage fills up.
        // 7. Trigger auto-download if feed downloadStrategy ≠ MANUAL:
        //    - DOWNLOAD_NEWEST: download up to (downloadCount) newest undownloaded episodes
        //    - DOWNLOAD_IN_ORDER: download next (downloadCount) episodes in chronological order
        //    - STREAM_NEWEST: create EpisodeEntity with downloadState = NOT_DOWNLOADED (streamable)
        // ────────────────────────────────────────────────────────────────────────────────
        //
        // 8. Auto-add newly downloaded episodes to My Episodes if per-feed toggle is enabled
        // 9. Send notification if new episodes found (respects notification preferences)
        // 10. Return Result.success(). A feed whose refresh failed gets its own retry (see below)
    }
}
```

**Asking whether a feed changed** (`FeedFetchPolicy`, decided 2026-12-25). An update sends the `ETag` and `Last-Modified` of the version that is stored,
and a server that answers 304 sends nothing more. Because a server can answer wrongly, the whole feed is fetched when the user refreshes that one
podcast, at least once a day, after any trouble, and for a feed that never loaded.

**A permanent redirect** is followed only when the feed there is the same podcast: the title or one episode in common with what is stored. Otherwise
nothing changes, and the podcast shows "May have moved" with "Find this podcast". A host that redirects dead shows to a feed with advertisements can
so not replace a podcast.

**Folders** are looked through once a day by the updates, when the user opens the folder, and on "Rescan folder".

Steps 5 and 6 follow the cleanup rules in §7.7. A refresh updates only the feed columns that come from the RSS. It
never writes categories or other settings the user can change.

**Retries** (`FeedRetryPolicy`): a feed whose refresh fails is tried again after 2, 10, 20 and 40 minutes, in work of its
own, so the other feeds are not fetched again. A feed has at most one retry waiting, and the retry is skipped if the feed
was updated in the meantime. The first retry comes soon because many servers have a problem for just a moment. Only errors that can pass are retried: network trouble, timeouts, HTTP 408, 429 and 5xx. Other
errors, and feeds without a successful refresh for three days, wait for the next scheduled update.

The refresh after subscribing is expedited. Below Android 12 that needs `getForegroundInfo()`, which shows a short
"Updating podcasts" notification.

Scheduled as `PeriodicWorkRequest` with frequency from Settings, through `FeedUpdateScheduler`. Every app start calls
`enqueueUniquePeriodicWork` with `KEEP`, so a fresh install is scheduled on first launch and an existing schedule is
not reset. Changing an update setting uses `UPDATE`. Also enqueued as `OneTimeWorkRequest` when user manually refreshes.

### Downloads

No WorkManager work. `DownloadJobService` and `DownloadService` run `DownloadRunner`, see §7.7.

### BootReceiver

```kotlin
class BootReceiver : BroadcastReceiver() {
    // ACTION_BOOT_COMPLETED
    // Make sure periodic FeedUpdateWorker is scheduled (KEEP; WorkManager already handles this,
    // but belt-and-suspenders for edge cases)
    // Re-apply any alarm-based schedules
}
```

### BackupWorker

Makes the automatic backups that are due (§7.9). `BackupSlot.isDue` decides that. `BackupScheduler` schedules the work on every app start, while the
setting is on: two periodic works every 6 hours with `KEEP`, one for a charging phone and one for an idle phone, because WorkManager cannot wait
for either of two conditions. A one-time work at every start makes only the files that are missing. After three retries a work gives up until its
next run and tells the user why.

### SyncWorker

```kotlin
@HiltWorker
class SyncWorker @AssistedInject constructor(...) : CoroutineWorker(...) {
    override suspend fun doWork(): Result {
        // 1. Check sync is enabled and credentials valid
        // 2. syncRepository.syncNow()
        // 3. Return success or retry on transient error
    }
}
```

---

## 10. Permissions & Intent Filters

### AndroidManifest.xml Permissions

```xml
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK" />
<uses-permission android:name="android.permission.INTERNET" />
<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
<uses-permission android:name="android.permission.ACCESS_WIFI_STATE" />
<uses-permission android:name="android.permission.WAKE_LOCK" />
<uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" />
<uses-permission android:name="android.permission.VIBRATE" />
<uses-permission android:name="android.permission.BLUETOOTH" android:maxSdkVersion="30" />
<uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
<!-- Downloads that the user starts, on Android 14 and later -->
<uses-permission android:name="android.permission.RUN_USER_INITIATED_JOBS" />
<!-- Storage: request at runtime on API < 29 -->
<uses-permission android:name="android.permission.READ_EXTERNAL_STORAGE" android:maxSdkVersion="32" />
<uses-permission android:name="android.permission.WRITE_EXTERNAL_STORAGE" android:maxSdkVersion="28" />
<!-- Android 13+ granular media -->
<uses-permission android:name="android.permission.READ_MEDIA_AUDIO" />
```

### MasterView Intent Filters

Handle the following URI schemes to allow direct subscription from podcast websites and other apps:
- `itpc://`, `pcast://`, `feed://`, `rss://`
- `wittrplayer://` (deep links), and `beyondpod://` links made for the original app
- HTTP/HTTPS URLs with `.xml`, `.rss` paths
- `subscribeonandroid.com` host
- FeedBurner domains (`feeds.feedburner.com`, etc.)
- MIME types: `application/rss+xml`, `application/atom+xml`, `text/xml`
- `android.intent.action.SEND` with `text/plain` (share URL to subscribe)
- `android.media.action.MEDIA_PLAY_FROM_SEARCH` (voice search)

### Backup Intent Filter — NOT IN v1

Backups are opened from Settings > Backup & Restore. A later version could also accept:

- Files with the `.wpbak` extension, and `.bpbak` from before the rename
- MIME `application/x-wpbak`

---

## 11. First-Run Onboarding Flow

**Built now:** the first start subscribes to Kermode & Mayo's Take (`https://feeds.megaphone.fm/kermodeandmayo`) as an ordinary podcast that the
user can remove. It is added once, and not when the library already has podcasts. Without a connection it is tried again at the next start. The
show's artwork appears only as that podcast's own artwork, never in the app's branding. The first start also offers access to hidden automatic
backups, see §7.9. The welcome has the steps welcome, downloads and backups, notifications (Android 13 and later) and add podcasts. When Android
closes the app, the welcome comes back at the same step with the choices made, until the user finishes or skips it. An import goes on by itself, and
the last step then shows its progress or result, so it cannot be started twice. The wizard below is not built.

Triggered if `AppPreferences.isFirstRun == true`. Multi-step wizard:

**Step 1: Welcome**
- WittrPlayer logo animation
- "Welcome to WittrPlayer" headline
- Brief description
- "Get Started" button

**Step 2: Sample Content**
- Grid of suggested podcasts (curated hardcoded list in `assets/sample_feeds.json`)
- User can tap to select (multi-select)
- "None of these" option
- "Next" button

**Step 3: Auto-Update Config**
- Toggle for "Auto-update feeds"
- Update frequency dropdown
- WiFi-only toggle
- "Next" button

**Step 4: Ready**
- "You're all set!"
- Brief feature highlights (smart playlists, offline listening, sync)
- "Start Listening" → marks `isFirstRun = false`, navigates to Main

If user selected sample feeds in Step 2, subscribe in background (non-blocking) and navigate to Main.

---

## 12. Theming & Design System

### Color Palette

The default is teal, drawn by hand in `ui/theme/Color.kt` and `Theme.kt`, for light and dark:

| | Light | Dark |
|---|---|---|
| Title bar | `#0F5C63` | `#123B40` |
| Accent | `#0F6F78` | `#5CC3CB` |
| Background, panel | `#E9ECEB`, `#F5F7F6` | `#101718`, `#172021` |
| Text, secondary text | `#1C2526`, `#526061` | `#E6ECEB`, `#9FADAD` |
| Mini player | `#17292B` | `#0A1213` |

Every text has a contrast of at least 4.5 to 1 on whatever is behind it (WCAG AA); `ThemeContrastTest` checks the pairs. So text is never made
see-through. No colours, icons or artwork of BeyondPod.

**Default theme: the setting of the phone.** Settings also offers light and dark.

**The colour of the app** is a setting of its own (`AppColour`, in backups): Teal, Plum, Amber, Blue and, from Android 12, "My phone's colours",
which takes the accent colour that Android made from the wallpaper. `Brand` is the one place that says what the colours are. It makes every
choice from the colours that are drawn for the default: each colour moves to another hue and stays exactly as light as it was. How light a
colour is decides its contrast, so every choice has the contrast of the default, in light and dark, on every screen. `ThemeContrastTest` checks
each choice, and for the phone's colours every hue, also grey ones. Errors stay red. Amber is darker than its name suggests wherever white
text stands on it. To change the colour of the brand, change the default's hue in `Brand`, or draw the default again; no screen changes.

The widgets and the app's notifications follow the choice (`ShownColours`). The notification of the player gets it too, but Android colours
that one from the artwork of the episode where there is any.

### Typography

Use `Inter` font (Google Fonts, bundled in `assets/fonts/`).

| Style | Size | Weight | Usage |
|---|---|---|---|
| Display | 22sp | SemiBold | Feed title in header |
| Headline | 18sp | Medium | Episode title in cards |
| Body | 14sp | Normal | Episode description |
| Caption | 12sp | Normal | Date, duration, feed name |
| Label | 11sp | Medium | Badges, chips |

### Episode cards

Every list of episodes shows the same card (`EpisodeCard`): My Episodes, a podcast, the files of a folder, a playlist and the groups of Downloads.

- Top: the artwork, then the date and the podcast on one line, and the title over up to three lines
- Two lines of the notes
- A row of buttons, each at least 48dp: play or pause with the length, or with what is left once the episode was begun; one download state
  (an icon; a tap downloads, tries again or opens the details, depending on the state); "Add to Up next"; the menu
- A tap on the upper part opens Episode details. The play button starts the episode from the list it is in and stays on the list; for the
  episode in the player it pauses and continues
- Nothing on a card reacts to a swipe

In My Episodes the card differs (`CardStyle.MY_EPISODES`), because nearly everything there is downloaded and the list mixes podcasts:

- The podcast has a line of its own above the title: capitals of regular weight in the accent colour, one line, shortened in the middle
- The title is of regular weight, where every other list sets it semi-bold. Its size, its colour and its three lines are the same. A
  finished episode differs as elsewhere: a grey title and a faded picture
- No notes
- The date stands in the bottom row, after the length or what is left ("1 h 5 min left · 10 Dec"). At large text this may take two lines
- No tick for a downloaded episode. Only the exception is shown, in words: "Downloading 40%" (without the number when the size is not
  known), "Waiting to download", "Download failed" (a tap tries again), "Not downloaded" (a tap downloads), "Cannot stream", "File removed"
- The picture is the podcast's or the episode's, see "Artwork in My Episodes" in §7.14. Up next follows the same setting

| State | What shows it |
|---|---|
| In progress | A thin bar under the notes, and "38 min left" |
| Played | Title in the colour of secondary text, faded artwork |
| In the player | A speaker icon after the podcast name, and the pause button while it plays |
| No longer in the feed | Said after the podcast name, with the played look |
| Favourite, protected | A heart, a lock, after the podcast name |

Books and subfolders in a folder, podcast search results and the rows of Downloads use the same card shape. The screen of a podcast starts with
a card of its own: the picture, the whole name, the author, what is wrong with it or "Updates stopped", when it was updated, its description
and "Sort by".

**Every other screen** has the same look: what belongs together stands on a card (`SectionCard`) on the background of the screen. Settings has one
card for each group, Manage podcasts and Manage categories one for each row, and Add feed, Add folder, About, Help and the welcome one for their
content. Backup & Restore has a card for each of its parts, the list of playlists one for each playlist, the editor of a playlist one for its
name, its mode, each block or rule and its settings, the settings of a podcast one for each group, and the licences one for each publisher. The
welcome has the title bar of the app. Menus and dialogs have corners that go with the cards (8dp and 18dp), set once in the theme.

**Long names** are shortened in the middle (`MiddleText`), so the ending stays visible: in the title bar, the panels, cards and headers. A screen
reader gets the whole name.

**Large text.** The app follows the text size of the phone up to 200%, also on a phone of 320dp. No label, button or tab breaks a word in the
middle (`LargeTextTest`, at 130%, 150% and 200%):
- The buttons at the bottom of the right panel stand in two columns where every label fits in half the panel, else in one; on a phone on its
  side in one row where that fits (`footerColumns`). A label stays on one line
- A button beside a text goes below it when the text would not keep most of the row (`TextBesideButton`)
- A setting shows its value below its name, not beside it
- Names of packages in the licences may go on at the next line after a dot or a hyphen
- The title in the title bar and the texts of the mini player stand between buttons, so they grow only up to 130% (`BarText`)

---

## 13. Performance & Scalability Requirements

The app must handle large libraries without degrading.

### Scale Targets

| Metric | Minimum Target | Stress Target |
|---|---|---|
| Feeds | 200 | 500+ |
| Episodes per feed | 500 | 5,000+ |
| Total episodes in DB | 10,000 | 50,000+ |
| Downloaded files | 500 | 2,000+ |

### Mandatory Implementation Patterns

**Pagination everywhere**: Every episode list uses `Pager` + `PagingSource` from AndroidX Paging 3. Never load all episodes into memory. Page size: 30.

**Database indices**: All query fields are indexed. The following indices are mandatory (in addition to those on EpisodeEntity):
```
episodes: (feedId, pubDate), (feedId, playState), (feedId, downloadState)
queue_snapshot_items: (snapshotId, position)   ← replaces the removed isInQueue/queuePosition index
feeds: (primaryCategoryId), (downloadStrategy)
```

**Lazy image loading**: Feed artwork and episode artwork are loaded by Coil on-demand. No pre-loading of artwork for off-screen items.

**Batched WorkManager**: Feed updates for multiple feeds are batched into a single WorkManager chain, not N individual workers. Maximum 4 concurrent feed update jobs.

**No synchronous DB on main thread**: Room `@Query` functions must only be called from coroutines. Zero `runBlocking` on the main thread.

**Battery optimisation:**
- Wake locks held only during active download/playback; released immediately on completion
- Use `PowerManager.PARTIAL_WAKE_LOCK` only during active download
- Feed updates coalesced: if multiple feeds are due for update within a 5-minute window, update all in one batch job
- Exponential backoff on all network retries to avoid battery drain from repeated failures

## 14. Testing Strategy

### Unit Tests

- All `UseCase` classes: full unit tests with mock repositories
- `SmartPlaylist` rule engine: parameterised tests covering all rule field/operator combinations
- `FeedParser`: test against fixture RSS/Atom XML files (store in `test/resources/feeds/`)
- `OpmlParser`: test OPML import/export round-trip
- `.wpbak` backup: a round trip on a device (`BackupTest`), with refused, damaged and older files
- Automatic backup: the schedule and labels (`BackupSlotTest`), replacing a file while every step fails in turn (`SafeBackupFilesTest`), and the four
  files, the Download folder and the backup before an update on a device (`AutomaticBackupTest`)
- Folder view: `BookFolderTest`, and on a device `FolderViewTest`, `BookCoversTest`, `FeedMenuTest` and `RemoveSeveralTest`
- `CleanupPolicy`, `AutoDownloadPolicy`, `NetworkPolicy`, `EpisodeMatcher`: plain unit tests of the rules
- `SyncRepository`: mock gpodder API responses

### Integration Tests (Room)

- `FeedDao`, `EpisodeDao`, `CategoryDao`, `SmartPlaylistDao`: test against in-memory Room database
- Queue ordering, episode state transitions, cascade deletes

### Compose UI Tests

- `PlaylistView`: verify episode list renders, swipes change nothing
- `SmartPlaylistEditorView`: add/remove rules, save
- `SettingsScreens`: verify preference toggles persist
- `FirstRunFlow`: step through wizard to completion

### Snapshot Tests (Optional)

- Use `Paparazzi` for composable snapshot tests of episode cards (all 3 types × all states)

---

## Appendix A: Sample Feeds for First Run

Store in `assets/sample_feeds.json`:

```json
[
  {"title": "The Daily", "url": "https://feeds.simplecast.com/54nAGcIl", "imageUrl": "...", "category": "News"},
  {"title": "Radiolab", "url": "https://feeds.wnyc.org/radiolab", "imageUrl": "...", "category": "Science"},
  {"title": "How I Built This", "url": "https://feeds.npr.org/510313/podcast.xml", "imageUrl": "...", "category": "Business"},
  {"title": "Serial", "url": "https://feeds.thisamericanlife.org/serial", "imageUrl": "...", "category": "True Crime"},
  {"title": "Stuff You Should Know", "url": "https://feeds.megaphone.fm/stuffyoushouldknow", "imageUrl": "...", "category": "Education"},
  {"title": "Lex Fridman Podcast", "url": "https://lexfridman.com/feed/podcast/", "imageUrl": "...", "category": "Technology"},
  {"title": "99% Invisible", "url": "https://feeds.simplecast.com/BqbsxVfO", "imageUrl": "...", "category": "Design"},
  {"title": "Conan O'Brien Needs a Friend", "url": "https://feeds.simplecast.com/dHoohVNH", "imageUrl": "...", "category": "Comedy"}
]
```

---

## Appendix B: gPodder API Reference

Base URL: `https://gpodder.net` (or custom Nextcloud URL)

| Endpoint | Method | Purpose |
|---|---|---|
| `/api/2/auth/{username}/login.json` | POST | Authenticate, get session cookie |
| `/api/2/auth/{username}/logout.json` | POST | Logout |
| `/api/2/devices/{username}.json` | GET | List devices |
| `/api/2/devices/{username}/{deviceId}.json` | POST | Update device info |
| `/api/2/subscriptions/{username}/{deviceId}.json` | GET `?since={ts}` | Get subscription changes |
| `/api/2/subscriptions/{username}/{deviceId}.json` | POST | Upload subscription changes |
| `/api/2/episodes/{username}.json` | GET `?since={ts}` | Get episode actions |
| `/api/2/episodes/{username}.json` | POST | Upload episode actions |

Episode action types: `play`, `download`, `delete`, `new`, `flattr`

Episode action payload:
```json
{
  "podcast": "https://feed.url/podcast.xml",
  "episode": "https://episode.url/ep123.mp3",
  "action": "play",
  "timestamp": "2026-01-15T10:30:00",
  "started": 0,
  "position": 1234,
  "total": 3600
}
```

---

## Appendix C: Features NOT in Original BeyondPod — v2.0 Scope

These features did not exist in BeyondPod 4.x. They are **explicitly out of scope for v1.0** but are documented here so the community knows the direction of travel. Do not build these until the core feature set is stable and community-validated.

### C.1 Transcript Support

- Display episode transcripts (from `<podcast:transcript>` namespace or AI-generated)
- Two sources:
  1. **Podcast namespace**: `<podcast:transcript url="..." type="text/vtt"/>` — parse and display VTT/SRT
  2. **AI-generated** `[FUTURE]`: on-device Whisper model for auto-transcription of downloaded episodes
- UI: "Transcript" tab in Show Notes bottom sheet
- Search within transcript
- Tap a transcript line → seek to that position in audio

### C.2 Semantic Search Across Episodes

- Full-text search across episode titles and descriptions (already in SQLite FTS4/5)
- `[FUTURE]` Semantic/embedding search: generate text embeddings for episode descriptions, enable "find episodes about topic X" even when X isn't literally in the title
- Implementation: on-device embedding model or optional cloud API (user opt-in)

### C.3 Intelligent "Continue Listening" Suggestions

- Non-invasive: shown as a dedicated section, never as notifications
- Logic: surface in-progress episodes (playState = IN_PROGRESS) sorted by `lastPlayed` desc
- Already largely covered by the built-in "In Progress" smart playlist
- `[FUTURE]` Enhancement: detect episodes where the user almost finished (playedFraction > 0.8) and surface them separately as "Nearly Done"

### C.4 Sharing & Social

- "Share clip": share a 30-second audio clip of current position via standard Android share sheet
- "Share episode with timestamp": generate `wittrplayer://play?feedUrl=...&episodeGuid=...&t=1234` link
- Both `[FUTURE]`

### C.5 Chapter Images & Enhanced Chapter Support

- `<podcast:chapters>` JSON spec already in v1.0
- `[FUTURE]` ID3v2 CHAP/CTOC frame parsing for older MP3s (BBC, older tech podcasts)
- `[FUTURE]` Chapter artwork display in player as episode progresses

---

## Appendix D: Known Behaviours & Deviations from Original

This table documents deliberate deviations from original BeyondPod 4.x behaviour.

| Feature | Original Behaviour | This Spec | Reason |
|---|---|---|---|
| SmartPlay rules | Sequential blocks (count + source + order) | Both models supported (SEQUENTIAL_BLOCKS + FILTER_RULES) | Filter rules are more powerful; sequential blocks preserved for parity |
| Speed range | 0.3x – 3.0x | 0.5x – 4.0x | 0.3x is barely useful; 4.0x useful for fast readers |
| Volume boost scale | 1–10 | 1–10 | Unchanged |
| Sync backend | Proprietary EpisodeSync (server shut down) | gPodder.net + Nextcloud | EpisodeSync servers are gone; gPodder is open standard |
| Feedly integration | Full read/star sync | Not implemented v1.0 | Feedly free API deprecated |
| Category membership | Up to 2 categories per feed | Up to 2 categories per feed | Preserved |
| Skip silence | Not supported in original | Supported via Media3 | ExoPlayer makes this trivial |
| Chapter support | Not supported in original | Supported via podcast namespace | Media3 makes this straightforward |
| Theme default | Light | The setting of the phone | It follows what the user chose for all apps |
| Min SDK | 21 (Android 5.0) | 26 (Android 8.0) | Simplifies audio focus API, background work, file access |

---

*End of Specification — WittrPlayer*
*Source: Analysis of BeyondPod 4.3.321 APK (build 40333) + official documentation + community research*
*Cross-referenced against RevivePod Extended Functional Specification*
*License: GPL-3.0-or-later*
