package com.wittrplayer.app.data.settings

import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.wittrplayer.app.service.PlaybackNotificationManager

/**
 * All DataStore preference keys for WittrPlayer (spec §7.14).
 *
 * Grouping mirrors the Settings screen hierarchy:
 *  - Playback
 *  - Updates
 *  - Downloads
 *  - Notifications, see [NotificationSetting]
 *  - Interface
 *  - Automatic backup
 *
 * Add every new key to a list in [com.wittrplayer.app.data.backup.SettingsBackup] too.
 * Every setting here must be read by the code that applies it. Leave out what does not work yet.
 */
object AppSettings {

    // ── Defaults ──────────────────────────────────────────────────────────────
    // Used while the setting is unset, by the settings screen and the code that applies it alike.
    const val DEFAULT_DOWNLOAD_ON_WIFI_ONLY = true
    const val DEFAULT_STREAM_ON_WIFI_ONLY = false

    // ── Playback ──────────────────────────────────────────────────────────────
    val SKIP_BACK_SECONDS    = intPreferencesKey("skip_back_seconds")       // default 10
    val SKIP_FORWARD_SECONDS = intPreferencesKey("skip_forward_seconds")    // default 30
    val GLOBAL_PLAYBACK_SPEED = floatPreferencesKey("global_playback_speed") // default 1.0f
    val SKIP_SILENCE         = booleanPreferencesKey("skip_silence")
    val VOLUME_BOOST_GLOBAL  = intPreferencesKey("volume_boost_global")     // 0 = off, 1–10 = gain
    val PAUSE_ON_HEADPHONE_UNPLUG = booleanPreferencesKey("pause_on_headphone_unplug")
    val CONTINUOUS_PLAYBACK  = booleanPreferencesKey("continuous_playback")
    /** "Stop playing when I close the app": swiping the app away from the recent apps stops the player. Off by default. */
    val STOP_WHEN_CLOSED     = booleanPreferencesKey("stop_when_closed")
    // "After an episode, play", the name of a NextEpisode. Read it through Preferences.nextEpisode.
    val NEXT_EPISODE         = stringPreferencesKey("next_episode_in_feed")
    // The same before there was a third choice: true = newer, false = older. Counts until the user chooses again.
    val AUTOPLAY_NEWER_NEXT  = booleanPreferencesKey("autoplay_newer_next")

    val GLOBAL_SKIP_INTRO    = intPreferencesKey("global_skip_intro_seconds") // default 0
    val GLOBAL_SKIP_OUTRO    = intPreferencesKey("global_skip_outro_seconds") // default 0

    val STREAM_ON_WIFI_ONLY  = booleanPreferencesKey("stream_on_wifi_only")  // read with streamOnWifiOnly

    // ── Updates ───────────────────────────────────────────────────────────────
    val AUTO_UPDATE_ENABLED  = booleanPreferencesKey("auto_update_enabled")
    val UPDATE_INTERVAL_HOURS = intPreferencesKey("update_interval_hours")  // default 4
    val UPDATE_ON_WIFI_ONLY  = booleanPreferencesKey("update_on_wifi_only")

    // ── Downloads ─────────────────────────────────────────────────────────────
    val DOWNLOAD_ON_WIFI_ONLY   = booleanPreferencesKey("download_on_wifi_only")  // read with downloadOnWifiOnly
    val GLOBAL_DOWNLOAD_STRATEGY = stringPreferencesKey("global_download_strategy") // the settings of a feed: read them with FeedSettings
    val GLOBAL_DOWNLOAD_COUNT   = intPreferencesKey("global_download_count") // default 1
    val GLOBAL_MAX_KEEP         = intPreferencesKey("global_max_keep")       // default 5; 0 = unlimited
    val GLOBAL_DELETE_OLDER_THAN_DAYS = intPreferencesKey("global_delete_older_than_days") // default 99999 = never
    val AUTO_DELETE_PLAYED      = booleanPreferencesKey("auto_delete_played")
    val ADD_AUTO_DOWNLOADS      = booleanPreferencesKey("add_automatic_downloads_to_my_episodes") // default true
    // Where a manual download goes in My Episodes. Read them with manualDownloadPlace.
    val ADD_MANUAL_DOWNLOADS    = booleanPreferencesKey("add_manual_downloads_to_my_episodes") // default true
    val MANUAL_DOWNLOADS_ON_TOP = booleanPreferencesKey("manual_downloads_on_top")             // default true

    // ── Interface ─────────────────────────────────────────────────────────────
    val THEME                   = stringPreferencesKey("theme")              // "system" | "light" | "dark"
    val MINI_PLAYER_SIZE        = stringPreferencesKey("mini_player_size")   // read it with miniPlayerSize
    val FLOATING_MINI_PLAYER    = booleanPreferencesKey("floating_mini_player") // default false: read it with isMiniPlayerFloating
    val COLOUR                  = stringPreferencesKey("colour")             // read it with appColour
    val MY_EPISODES_ARTWORK     = stringPreferencesKey("my_episodes_artwork") // read it with myEpisodesArtwork
    val REMEMBER_CLOSED_CATEGORIES = booleanPreferencesKey("remember_closed_categories") // default true: read it with remembersClosedCategories
    // The categories that are closed in the lists of podcasts, by ID, "-1" for Uncategorized. About this phone, so never in a backup
    val CLOSED_CATEGORIES       = stringSetPreferencesKey("closed_categories")
    val SHOW_UNPLAYED_COUNTS    = booleanPreferencesKey("show_unplayed_counts") // default false
    val TINKETY_TONK            = stringPreferencesKey("tinkety_tonk")       // read it with tinketyTonk

    // ── Automatic backup ──────────────────────────────────────────────────────
    val AUTO_BACKUP_ENABLED     = booleanPreferencesKey("auto_backup_enabled")   // default true: read it with isAutoBackupOn
    // About this phone, so never in a backup file
    val AUTO_BACKUP_FOLDER      = stringPreferencesKey("auto_backup_folder")     // the folder the user picked. None: the one in Download
    val AUTO_BACKUP_LAST        = longPreferencesKey("auto_backup_last")         // when the last one was made
    val AUTO_BACKUP_ERROR       = stringPreferencesKey("auto_backup_error")      // why the last one failed, for the user
    val AUTO_BACKUP_DAILY       = longPreferencesKey("auto_backup_daily")        // when each was made, see BackupSlot
    val AUTO_BACKUP_WEEKLY      = longPreferencesKey("auto_backup_weekly")
    val AUTO_BACKUP_MONTHLY     = longPreferencesKey("auto_backup_monthly")
    val BACKUP_ACCESS_CHECKED   = booleanPreferencesKey("backup_access_checked") // the first start looked for hidden backups
    val BACKUP_ACCESS_OFFER     = booleanPreferencesKey("backup_access_offer")   // it found some and waits for the user, see HiddenBackups

    val DOWNLOAD_ACCESS_ASKED   = booleanPreferencesKey("download_access_asked") // Android 8 and 9: asked once for access to Download
    val UPDATE_BACKUP_PROBLEM   = stringPreferencesKey("update_backup_problem")  // why there is no backup from before the update, until read

    // ── Import ────────────────────────────────────────────────────────────────
    val IMPORT_NOTICE           = stringPreferencesKey("import_notice")          // what the user did with the result, see ImportNotice

    // ── First start ───────────────────────────────────────────────────────────
    val ONBOARDING_DONE         = booleanPreferencesKey("onboarding_done")       // the welcome was finished or skipped
    val ONBOARDING_STEP         = stringPreferencesKey("onboarding_step")        // where the welcome goes on, see OnboardingStep
    val STARTER_FEED_DONE       = booleanPreferencesKey("starter_feed_done")     // the starter podcast was added, or not needed
}

/** The notifications that the user can switch on and off. [com.wittrplayer.app.service.UserNotifications] shows them. */
enum class NotificationSetting(
    val title: String, val explanation: String, val key: Preferences.Key<Boolean>, val isOnByDefault: Boolean, val channelId: String
) {
    NEW_EPISODES(
        "New episodes", "When an update finds new episodes of your podcasts.",
        booleanPreferencesKey("notif_new_episodes"), true, PlaybackNotificationManager.NEW_EPISODES_CHANNEL_ID
    ),
    DOWNLOAD_COMPLETE(
        "Download complete", "When episodes have finished downloading.",
        booleanPreferencesKey("notif_download_complete"), true, PlaybackNotificationManager.DOWNLOAD_CHANNEL_ID
    ),
    DOWNLOAD_FAILED(
        "Download failed", "When an episode could not be downloaded.",
        booleanPreferencesKey("notif_download_failed"), true, PlaybackNotificationManager.DOWNLOAD_CHANNEL_ID
    ),
    FEED_UPDATE_FAILED(
        "Podcast could not be updated", "When a podcast could not be reached and the app has stopped trying for now.",
        booleanPreferencesKey("notif_feed_update_failed"), false, PlaybackNotificationManager.UPDATE_PROBLEMS_CHANNEL_ID
    ),
    BACKUP_FAILED(
        "Automatic backup failed", "When an automatic backup could not be made.",
        booleanPreferencesKey("notif_backup_failed"), true, PlaybackNotificationManager.BACKUP_CHANNEL_ID
    )
}

fun Preferences.isOn(setting: NotificationSetting): Boolean = this[setting.key] ?: setting.isOnByDefault

val Preferences.isAutoBackupOn: Boolean get() = this[AppSettings.AUTO_BACKUP_ENABLED] ?: true

/** The global "Download on Wi-Fi only" setting. Read it here, never from the key, so the default is the same everywhere. */
val Preferences.downloadOnWifiOnly: Boolean
    get() = this[AppSettings.DOWNLOAD_ON_WIFI_ONLY] ?: AppSettings.DEFAULT_DOWNLOAD_ON_WIFI_ONLY

/**
 * When the app says "Tinkety tonk" after playback has finished. Stored by name, so never rename one.
 *
 * @param line what the choice means, below its title, where the title does not say it all
 */
enum class TinketyTonk(val title: String, val line: String? = null) {
    OFF("Off"),
    END_OF_QUEUE("When everything has finished", "After the last episode in Up next, or when the sleep timer stops playback"),
    EVERY_EPISODE("After every episode");

    companion object {
        const val SETTING = "Say \"Tinkety tonk\""
        const val EXPLANATION = "A spoken sign-off when your listening ends."

        /** Below the choices. A build without Cast says nothing about casting. */
        fun note(hasCast: Boolean): String =
            if (hasCast) "Never when you pause or stop yourself, and never while casting." else "Never when you pause or stop yourself."
    }
}

val Preferences.tinketyTonk: TinketyTonk
    get() = TinketyTonk.entries.firstOrNull { it.name == this[AppSettings.TINKETY_TONK] } ?: TinketyTonk.END_OF_QUEUE

/**
 * The colour of the app, which the user chooses next to the theme. What each one looks like is in [com.wittrplayer.app.ui.theme.Brand].
 *
 * @param minSdk the first Android version that has it
 */
enum class AppColour(val title: String, val minSdk: Int = 0) {
    TEAL("Teal"), PLUM("Plum"), AMBER("Amber"), BLUE("Blue"),

    /** The accent colour that Android takes from the wallpaper, on Android 12 and later. */
    PHONE("My phone's colours", minSdk = 31);

    companion object {
        val DEFAULT = TEAL

        /** The choices that a phone with this version of Android has. */
        fun available(sdk: Int): List<AppColour> = entries.filter { sdk >= it.minSdk }

        /** The choice with this stored name. One that this phone does not have, as after a restore from a newer phone, is the default. */
        fun of(stored: String?, sdk: Int): AppColour = available(sdk).firstOrNull { it.name == stored } ?: DEFAULT
    }
}

val Preferences.appColour: AppColour get() = AppColour.of(this[AppSettings.COLOUR], android.os.Build.VERSION.SDK_INT)

/** How tall the mini player is. */
enum class MiniPlayerSize(val title: String) { SMALL("Small"), LARGE("Large") }

val Preferences.miniPlayerSize: MiniPlayerSize
    get() = MiniPlayerSize.entries.firstOrNull { it.name == this[AppSettings.MINI_PLAYER_SIZE] } ?: MiniPlayerSize.LARGE

/** The look of the mini player: a card that floats above the list, or else the bar at the bottom. */
val Preferences.isMiniPlayerFloating: Boolean get() = this[AppSettings.FLOATING_MINI_PLAYER] ?: false

/** Which picture a row of My Episodes and of Up next shows: the podcast's, so one show always looks the same, or the episode's own. */
enum class ListArtwork(val title: String) { PODCAST("Podcast"), EPISODE("Episode") }

val Preferences.myEpisodesArtwork: ListArtwork
    get() = ListArtwork.entries.firstOrNull { it.name == this[AppSettings.MY_EPISODES_ARTWORK] } ?: ListArtwork.PODCAST

/** "Remember which categories are closed": on unless the user switched it off. Off, every category is open at each start. */
val Preferences.remembersClosedCategories: Boolean get() = this[AppSettings.REMEMBER_CLOSED_CATEGORIES] ?: true

/** The closed categories that are remembered. Empty while the setting is off. */
val Preferences.closedCategories: Set<Long>
    get() = if (remembersClosedCategories) this[AppSettings.CLOSED_CATEGORIES].orEmpty().mapNotNull { it.toLongOrNull() }.toSet() else emptySet()

/** "Show unplayed counts on podcasts": off unless the user switched it on. */
val Preferences.showsUnplayedCounts: Boolean get() = this[AppSettings.SHOW_UNPLAYED_COUNTS] ?: false

/** A place in My Episodes. */
enum class MyEpisodesPlace { TOP, BOTTOM }

/** Where a finished manual download goes in My Episodes (§7.5), or null when it is not added. */
val Preferences.manualDownloadPlace: MyEpisodesPlace?
    get() = when {
        this[AppSettings.ADD_MANUAL_DOWNLOADS] == false    -> null
        this[AppSettings.MANUAL_DOWNLOADS_ON_TOP] == false -> MyEpisodesPlace.BOTTOM
        else                                               -> MyEpisodesPlace.TOP
    }

/** The "Stream on Wi-Fi only" setting. Read it here, never from the key, so the default is the same everywhere. */
val Preferences.streamOnWifiOnly: Boolean
    get() = this[AppSettings.STREAM_ON_WIFI_ONLY] ?: AppSettings.DEFAULT_STREAM_ON_WIFI_ONLY

/** The steps of the welcome, in order. The user goes on at the same one when Android closed the app in between. */
enum class OnboardingStep { WELCOME, DOWNLOADS, NOTIFICATIONS, START }

val Preferences.onboardingStep: OnboardingStep
    get() = OnboardingStep.entries.firstOrNull { it.name == this[AppSettings.ONBOARDING_STEP] } ?: OnboardingStep.WELCOME

/** Only a new installation shows the welcome: one that has settings already is in use. Must run before any other migration. */
object OnboardingMigration : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences) = AppSettings.ONBOARDING_DONE !in currentData

    override suspend fun migrate(currentData: Preferences): Preferences = currentData.toMutablePreferences().apply {
        this[AppSettings.ONBOARDING_DONE] = currentData.asMap().isNotEmpty()
    }.toPreferences()

    override suspend fun cleanUp() = Unit
}

/**
 * "Download on Wi-Fi only" used to block streaming as well. This gives streaming its own setting, with the value
 * the user had chosen for both. Users who never touched the old setting get the default.
 *
 * It always stores a value, so it runs once and a later change to the download setting is never copied.
 */
object SplitWifiOnlyMigration : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences) =
        AppSettings.STREAM_ON_WIFI_ONLY !in currentData

    override suspend fun migrate(currentData: Preferences): Preferences =
        currentData.toMutablePreferences().apply {
            this[AppSettings.STREAM_ON_WIFI_ONLY] =
                currentData[AppSettings.DOWNLOAD_ON_WIFI_ONLY] ?: AppSettings.DEFAULT_STREAM_ON_WIFI_ONLY
        }.toPreferences()

    override suspend fun cleanUp() = Unit
}
