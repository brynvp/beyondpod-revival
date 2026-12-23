package com.wittrplayer.app.service

import android.app.Application
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wittrplayer.app.widget.FeedListWidgetFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * While Android restores a backup of the app, the app runs with a plain [Application]. A receiver that crashed then, made
 * Android give up on the restore: the user lost the data.
 */
@RunWith(AndroidJUnit4::class)
class BroadcastDuringRestoreTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private val restoring = object : ContextWrapper(context) {
        private val application = Application()
        override fun getApplicationContext(): Context = application
    }

    @Test
    fun receivers_ignoreBroadcastsDuringARestore() {
        assertTrue(context.canUseHilt)
        assertFalse(restoring.canUseHilt)
        val broadcasts: Map<BroadcastReceiver, Intent> = mapOf(
            DownloadCompleteReceiver() to Intent(DownloadManager.ACTION_DOWNLOAD_COMPLETE).putExtra(DownloadManager.EXTRA_DOWNLOAD_ID, 5L),
            DownloadNotificationReceiver() to Intent(DownloadManager.ACTION_NOTIFICATION_CLICKED),
            BootReceiver() to Intent(Intent.ACTION_BOOT_COMPLETED)
        )
        broadcasts.forEach { (receiver, intent) -> receiver.onReceive(restoring, intent) }
    }

    @Test
    fun theListWidget_isEmptyDuringARestore() = assertEquals(0, FeedListWidgetFactory(restoring).count)
}
