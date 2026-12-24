package com.wittrplayer.app.data.network

import com.wittrplayer.app.service.AppLog
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import javax.inject.Inject
import javax.inject.Singleton

/** The phone's connection, as the downloads see it. Tests replace it. */
@Singleton
open class Networks @Inject constructor(@ApplicationContext private val context: Context) {

    private val manager get() = context.getSystemService(ConnectivityManager::class.java)

    open fun connection(): Connection = context.currentConnection()

    /** Android has reached the internet over the active network. */
    open fun hasInternet(): Boolean = context.hasWorkingInternet()

    /** Changes when the phone goes to another network. */
    open fun current(): Any? = manager?.activeNetwork

    /** Something about the connection changed. */
    open val changes: Flow<Unit> = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { trySend(Unit) }
            override fun onLost(network: Network) { trySend(Unit) }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { trySend(Unit) }
        }
        // Android refuses this now and then: some versions of Android 11 by mistake, and any when an app has too many of
        // these. The downloads then find out about the network at their regular check.
        val isRegistered = try {
            manager?.registerDefaultNetworkCallback(callback) != null
        } catch (e: RuntimeException) {
            AppLog.w("WP.Network", "Android does not tell about changes of the network", e)
            false
        }
        awaitClose { if (isRegistered) runCatching { manager?.unregisterNetworkCallback(callback) } }
    }.conflate()

    /**
     * A download broke off on network [used]. Finds out whether that was the phone's connection and not the server. Android may
     * not know yet that the internet is gone while the Wi-Fi is still there, so it is asked to look, and gets [VERDICT_MS].
     *
     * @param isStillWorking true when other data arrives in the meantime. Then the connection is fine.
     */
    open suspend fun isConnectionLost(used: Any?, isStillWorking: () -> Boolean): Boolean {
        fun isLost() = manager?.activeNetwork.let { it == null || it != used } || !hasInternet()
        if (isLost()) return true
        manager?.reportNetworkConnectivity(used as? Network, false)
        repeat((VERDICT_MS / POLL_MS).toInt()) {
            if (isStillWorking()) return false
            delay(POLL_MS)
            if (isLost()) return true
        }
        return false
    }

    private companion object {
        const val VERDICT_MS = 20_000L
        const val POLL_MS = 500L
    }
}
