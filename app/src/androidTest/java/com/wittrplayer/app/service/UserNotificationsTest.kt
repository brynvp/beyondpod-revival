package com.wittrplayer.app.service

import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import com.wittrplayer.app.data.settings.NotificationSetting
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** Posts real notifications and reads them back from Android. */
class UserNotificationsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val settings = PreferenceDataStoreFactory.create {
        File(context.cacheDir, "test-${System.nanoTime()}.preferences_pb")
    }
    private val notifications = UserNotifications(context, settings)

    @Before
    fun setUp() {
        if (Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation
            .grantRuntimePermission(context.packageName, "android.permission.POST_NOTIFICATIONS")
        PlaybackNotificationManager(context).createNotificationChannels()
        manager.cancelAll()
    }

    @After
    fun tearDown() = manager.cancelAll()

    /** Title and text of every notification. The app itself may add some while the test runs. */
    private suspend fun shown(): List<Pair<String, String>> {
        delay(1_000)   // Android posts them in the background
        return manager.activeNotifications.map { it.notification.extras }
            .map { "${it.getCharSequence(Notification.EXTRA_TITLE)}" to "${it.getCharSequence(Notification.EXTRA_TEXT)}" }
    }

    private suspend fun assertShown(expected: Pair<String, String>) {
        val shown = shown()
        assertTrue("$expected is not in $shown", expected in shown)
    }

    @Test
    fun downloadsCollectInOneNotification() = runBlocking {
        notifications.downloadComplete("One")
        notifications.downloadComplete("Two")
        assertShown("2 episodes downloaded" to "Two")

        manager.cancelAll()
        delay(2_500)
        notifications.downloadComplete("Three")
        assertShown("Episode downloaded" to "Three")
    }

    @Test
    fun eachSwitchTurnsItsOwnNotificationOff() = runBlocking {
        settings.edit { it[NotificationSetting.DOWNLOAD_FAILED.key] = false }
        notifications.downloadFailed("One", "no space")
        notifications.feedUpdateFailed("Feed", "off by default")
        val shown = shown()
        assertTrue("$shown", shown.none { (_, text) -> text.startsWith("One") || text.startsWith("Feed") })

        notifications.newEpisodes(listOf(NewEpisodes("Feed", 1, "Title"), NewEpisodes("Other", 3, null)))
        assertShown("New episodes" to "Feed: Title")
    }

    /**
     * A car may only show notifications that are meant for the driver, and none of these is: new episodes, downloads, problems with an
     * update or a backup, the question about mobile data. Each says that it is for this phone only, so a car or a watch leaves it out.
     */
    @Test
    fun everyNotificationOfTheApp_staysOnThePhone() = runBlocking {
        settings.edit { prefs -> NotificationSetting.entries.forEach { prefs[it.key] = true } }
        notifications.newEpisodes(listOf(NewEpisodes("Podcast", 1, "Title")))
        notifications.downloadComplete("One")
        notifications.downloadFailed("Two", "no space")
        notifications.feedUpdateFailed("Podcast", "it could not be reached")
        notifications.backupFailed("the folder is gone")
        val manager2 = PlaybackNotificationManager(context)
        manager2.showStreamBlocked(BlockedStream(1, "Three", queueIndex = null))
        delay(1_500)
        val posted = manager.activeNotifications.map { it.notification }
        val titles = posted.map { "${it.extras.getCharSequence(Notification.EXTRA_TITLE)}" }
        for (title in listOf(
            "New episodes", "Episode downloaded", "Download failed", "Podcast could not be updated", "Automatic backup failed", "Not streamed over mobile data"
        )) assertTrue("$title is not in $titles", title in titles)
        for (notification in posted) assertTrue(
            "${notification.extras.getCharSequence(Notification.EXTRA_TITLE)} could be shown on another device",
            notification.flags and Notification.FLAG_LOCAL_ONLY != 0
        )
        // The one while a widget starts the player, and the ones while the app downloads or updates, are built the same way
        assertTrue(manager2.startingNotification().flags and Notification.FLAG_LOCAL_ONLY != 0)
        assertTrue(phoneNotification(context, PlaybackNotificationManager.DOWNLOAD_CHANNEL_ID).build().flags and Notification.FLAG_LOCAL_ONLY != 0)
    }
}
