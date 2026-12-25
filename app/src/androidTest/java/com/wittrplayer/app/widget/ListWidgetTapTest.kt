package com.wittrplayer.app.widget

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wittrplayer.app.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** A tap on a row of the list widget opens that episode, not just the app. */
@RunWith(AndroidJUnit4::class)
class ListWidgetTapTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** As Android does it: the intent of the list, with what the tapped row adds. */
    private fun tapped(episodeId: Long) = Intent(FeedListWidgetProvider.rowIntent(context)).apply { fillIn(MainActivity.episodeFillIn(episodeId), 0) }

    @Test
    fun theRowsEpisode_reachesTheApp() {
        val intent = tapped(42)
        assertEquals(MainActivity::class.java.name, intent.component?.className)
        assertEquals(42L, MainActivity.episodeToOpen(intent))
    }

    @Test
    fun withoutARow_orFromTheRecentApps_nothingIsOpened() {
        assertNull(MainActivity.episodeToOpen(FeedListWidgetProvider.rowIntent(context)))
        assertNull(MainActivity.episodeToOpen(tapped(42).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
        assertNull(MainActivity.episodeToOpen(tapped(0)))
    }
}
