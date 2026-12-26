package com.wittrplayer.app.data.backup

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.NotificationSetting
import org.json.JSONException
import org.json.JSONObject

/**
 * The settings as JSON, in a full backup and in a file with only settings. Add every new setting to one of these lists:
 * `BackupRulesTest` fails when one is missing.
 */
object SettingsBackup {

    val INTS = listOf(
        AppSettings.SKIP_BACK_SECONDS, AppSettings.SKIP_FORWARD_SECONDS, AppSettings.VOLUME_BOOST_GLOBAL,
        AppSettings.UPDATE_INTERVAL_HOURS, AppSettings.GLOBAL_DOWNLOAD_COUNT, AppSettings.GLOBAL_MAX_KEEP,
        AppSettings.GLOBAL_DELETE_OLDER_THAN_DAYS, AppSettings.GLOBAL_SKIP_INTRO, AppSettings.GLOBAL_SKIP_OUTRO
    )
    val FLOATS = listOf(AppSettings.GLOBAL_PLAYBACK_SPEED)
    val STRINGS = listOf(
        AppSettings.THEME, AppSettings.COLOUR, AppSettings.MINI_PLAYER_SIZE, AppSettings.MY_EPISODES_ARTWORK, AppSettings.TINKETY_TONK, AppSettings.GLOBAL_DOWNLOAD_STRATEGY, AppSettings.NEXT_EPISODE
    )
    val BOOLEANS = listOf(
        AppSettings.SKIP_SILENCE, AppSettings.PAUSE_ON_HEADPHONE_UNPLUG, AppSettings.CONTINUOUS_PLAYBACK, AppSettings.STOP_WHEN_CLOSED,
        AppSettings.AUTOPLAY_NEWER_NEXT, AppSettings.STREAM_ON_WIFI_ONLY, AppSettings.AUTO_UPDATE_ENABLED,
        AppSettings.UPDATE_ON_WIFI_ONLY, AppSettings.DOWNLOAD_ON_WIFI_ONLY, AppSettings.AUTO_DELETE_PLAYED,
        AppSettings.ADD_AUTO_DOWNLOADS, AppSettings.ADD_MANUAL_DOWNLOADS, AppSettings.MANUAL_DOWNLOADS_ON_TOP, AppSettings.AUTO_BACKUP_ENABLED,
        AppSettings.REMEMBER_CLOSED_CATEGORIES, AppSettings.SHOW_UNPLAYED_COUNTS, AppSettings.FLOATING_MINI_PLAYER
    ) + NotificationSetting.entries.map { it.key }

    /**
     * Never in a backup, and a restore leaves them alone. They are about this phone: only it has access to the folder for
     * automatic backups, so the folder of another phone would not work here, and its first start has already happened.
     */
    val THIS_DEVICE_ONLY = listOf(
        AppSettings.AUTO_BACKUP_FOLDER, AppSettings.AUTO_BACKUP_LAST, AppSettings.AUTO_BACKUP_ERROR,
        AppSettings.AUTO_BACKUP_DAILY, AppSettings.AUTO_BACKUP_WEEKLY, AppSettings.AUTO_BACKUP_MONTHLY,
        AppSettings.BACKUP_ACCESS_CHECKED, AppSettings.BACKUP_ACCESS_OFFER, AppSettings.STARTER_FEED_DONE,
        AppSettings.ONBOARDING_DONE, AppSettings.ONBOARDING_STEP, AppSettings.DOWNLOAD_ACCESS_ASKED, AppSettings.UPDATE_BACKUP_PROBLEM,
        AppSettings.IMPORT_NOTICE, AppSettings.CLOSED_CATEGORIES
    )

    /**
     * What stops being true when Android puts the settings of another phone here. Not what the user went through already: the
     * check for that runs on every first start, so forgetting it ended a welcome that was interrupted, and repeated a finished one.
     */
    val FORGOTTEN_ON_ANOTHER_PHONE = THIS_DEVICE_ONLY -
        setOf(AppSettings.ONBOARDING_DONE, AppSettings.ONBOARDING_STEP, AppSettings.STARTER_FEED_DONE, AppSettings.IMPORT_NOTICE)

    private const val MAX_NUMBER = 100_000

    /** Only settings that the user changed are included. The others follow the default of the app. */
    fun toJson(prefs: Preferences): String {
        val json = JSONObject()
        (INTS + STRINGS + BOOLEANS).forEach { key -> prefs[key]?.let { json.put(key.name, it) } }
        FLOATS.forEach { key -> prefs[key]?.let { json.put(key.name, it.toDouble()) } }
        return json.toString(2)
    }

    /**
     * Reads a file made by [toJson] and returns what writes it to the settings. Throws before anything is changed when
     * the text is something else. Unknown settings are ignored.
     *
     * @param replace also puts settings that are not in the file back to their default
     */
    @Throws(JSONException::class)
    fun parse(text: String, replace: Boolean): (MutablePreferences) -> Unit {
        val json = JSONObject(text)
        val changes = mutableListOf<(MutablePreferences) -> Unit>()
        fun <T> read(keys: List<Preferences.Key<T>>, valueOf: (String) -> T) = keys.forEach { key ->
            if (json.has(key.name)) {
                val value = valueOf(key.name)
                changes += { it[key] = value }
            } else if (replace) {
                changes += { it.remove(key) }
            }
        }
        // Every number is a count, a time or a level. One that is not, from a file that was changed by hand, could delete
        // every download ("older than -1 days"), so it is left out and the default of the app applies.
        INTS.filter { json.has(it.name) && json.optInt(it.name, -1) !in 0..MAX_NUMBER }.forEach { json.remove(it.name) }
        read(INTS, json::getInt)
        read(FLOATS) { json.getDouble(it).toFloat() }
        read(STRINGS, json::getString)
        read(BOOLEANS, json::getBoolean)
        // "Download on Wi-Fi only" used to block streaming too. Settings files from that time have one value for both. A
        // full backup is newer, so there a missing value means the default.
        val downloadKey = AppSettings.DOWNLOAD_ON_WIFI_ONLY.name
        if (!replace && !json.has(AppSettings.STREAM_ON_WIFI_ONLY.name) && json.has(downloadKey)) {
            val both = json.getBoolean(downloadKey)
            changes += { it[AppSettings.STREAM_ON_WIFI_ONLY] = both }
        }
        // A settings file from before "The next in the list" has only the old key, which the new one would hide
        if (json.has(AppSettings.AUTOPLAY_NEWER_NEXT.name) && !json.has(AppSettings.NEXT_EPISODE.name)) {
            changes += { it.remove(AppSettings.NEXT_EPISODE) }
        }
        return { prefs -> changes.forEach { change -> change(prefs) } }
    }
}
