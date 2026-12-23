package com.wittrplayer.app.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** The active connection as the two Wi-Fi-only settings see it. */
enum class Connection {
    NONE,
    /** Mobile data, or Wi-Fi marked as metered (for example a phone hotspot). */
    METERED,
    /** What "Wi-Fi only" allows, the same as WorkManager's NetworkType.UNMETERED. */
    UNMETERED
}

fun Context.currentConnection(): Connection {
    val cm = getSystemService(ConnectivityManager::class.java) ?: return Connection.NONE
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return Connection.NONE
    return if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) Connection.UNMETERED
           else Connection.METERED
}

/** Android has reached the internet over the active network. Wi-Fi without internet is a [Connection], but not this. */
fun Context.hasWorkingInternet(): Boolean {
    val cm = getSystemService(ConnectivityManager::class.java) ?: return false
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

object NetworkPolicy {

    /**
     * True when the user has to agree before [source] is played, because "Stream on Wi-Fi only" is on and the
     * connection is metered. Files on the device, including content:// files of folder feeds, use no network.
     */
    fun mustAskToStream(source: String, streamOnWifiOnly: Boolean, connection: Connection): Boolean =
        streamOnWifiOnly && connection == Connection.METERED && isHttpUrl(source)

    /** The only URLs Android's DownloadManager accepts. It throws for anything else, such as ftp:// or content://. */
    fun isHttpUrl(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
}
