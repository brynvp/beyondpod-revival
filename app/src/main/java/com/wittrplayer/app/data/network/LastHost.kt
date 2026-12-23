package com.wittrplayer.app.data.network

import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import java.net.InetAddress

/**
 * Remembers which server a request was with last. The link of an episode often leads through several servers that count
 * listeners, and the error itself does not say which of them failed.
 */
class LastHost : EventListener() {

    @Volatile var name: String? = null
        private set

    /** The name leads nowhere: there is no address for it, or one that means "here", such as `::` or 0.0.0.0. */
    @Volatile var isUnknown = false
        private set

    override fun dnsStart(call: Call, domainName: String) {
        name = domainName
        isUnknown = true
    }

    override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) {
        isUnknown = inetAddressList.all { it.isAnyLocalAddress || (it.isLoopbackAddress && domainName != "localhost" && domainName != it.hostAddress) }
    }

    override fun connectionAcquired(call: Call, connection: Connection) {
        name = connection.route().address.url.host
        isUnknown = false
    }
}
