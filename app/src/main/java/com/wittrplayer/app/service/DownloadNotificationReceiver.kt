package com.wittrplayer.app.service

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.wittrplayer.app.MainActivity
import com.wittrplayer.app.ui.navigation.Screen

/**
 * Android's DownloadManager shows the progress of downloads in a notification of its own. When the user taps that, it
 * sends this broadcast, and the app opens the list of downloads.
 *
 * Not an `@AndroidEntryPoint`: see [canUseHilt].
 */
class DownloadNotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DownloadManager.ACTION_NOTIFICATION_CLICKED || !context.canUseHilt) return
        context.startActivity(MainActivity.intent(context, Screen.Downloads))
    }
}
