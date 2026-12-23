package com.wittrplayer.app.data.network

import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.HttpUrl
import java.net.InetAddress

/** What the DNS of the phone said about a server. */
enum class Lookup {
    FOUND,
    /** Every address means "here": 0.0.0.0, `::` or a loopback address. No public server has one, but ad blockers answer it. */
    BLOCKED,
    /** There is no address. */
    NOT_FOUND
}

/**
 * Remembers which server a request was with last. The link of an episode often leads through several servers that count
 * listeners, and the error itself does not say which of them failed.
 */
class LastHost : EventListener() {

    @Volatile var name: String? = null
        private set

    /** The result for [name]. It stays [Lookup.NOT_FOUND] when the lookup never finished. */
    @Volatile var lookup = Lookup.FOUND
        private set

    /** Comes first for every new server. Behind a proxy it is the only sign of the server: the name is not looked up here. */
    override fun proxySelectStart(call: Call, url: HttpUrl) {
        name = url.host
        lookup = Lookup.FOUND
    }

    override fun dnsStart(call: Call, domainName: String) {
        if (domainName == name) lookup = Lookup.NOT_FOUND   // else it is the proxy that is looked up
    }

    override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) {
        if (domainName != name) return
        val isLocalName = domainName == "localhost" || domainName.endsWith(".localhost")
        val meansHere = inetAddressList.all { it.isAnyLocalAddress || it.isLoopbackAddress }
        lookup = if (meansHere && !isLocalName) Lookup.BLOCKED else Lookup.FOUND
    }

    override fun connectionAcquired(call: Call, connection: Connection) {
        name = connection.route().address.url.host
        lookup = Lookup.FOUND
    }
}
