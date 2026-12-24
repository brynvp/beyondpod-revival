package com.wittrplayer.app.ui

import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import com.wittrplayer.app.ui.components.linkIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkIntentTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun webLinks_goToABrowser_alsoWhenThisAppOpensSuchLinksItself() {
        for (address in listOf("https://example.com/feed.rss", "HTTPS://podcasts.apple.com/podcast/id123", "http://example.com")) {
            val intent = linkIntent(address)!!
            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals(setOf(Intent.CATEGORY_BROWSABLE), intent.categories)
            val handlers = context.packageManager.queryIntentActivities(intent, 0).map { it.activityInfo.packageName }
            assertEquals(address, false, context.packageName in handlers)
        }
        // Without the selector this app would take it
        val plain = Intent(linkIntent("https://example.com/feed.rss")!!).apply { selector = null; `package` = context.packageName }
        assertNotEquals(0, context.packageManager.queryIntentActivities(plain, 0).size)
    }

    @Test
    fun mailLinks_goToAMailApp() {
        val intent = linkIntent("MAILTO:me@example.com?subject=Hi&attach=/sdcard/x")!!
        assertEquals(Intent.ACTION_SENDTO to "mailto:me@example.com?subject=Hi", intent.action to intent.dataString)
    }

    @Test
    fun nothingElseIsOpened() {
        for (address in listOf("javascript:alert(1)", "intent://x#Intent;end", "file:///sdcard/x", "content://x/y", "tel:123", "")) assertNull(address, linkIntent(address))
    }
}
