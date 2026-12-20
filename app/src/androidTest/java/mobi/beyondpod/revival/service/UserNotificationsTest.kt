package mobi.beyondpod.revival.service

import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import mobi.beyondpod.revival.data.settings.NotificationSetting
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
}
