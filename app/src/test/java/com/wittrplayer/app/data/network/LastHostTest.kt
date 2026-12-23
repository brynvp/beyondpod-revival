package com.wittrplayer.app.data.network

import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.UnknownHostException
import kotlin.concurrent.thread

class LastHostTest {

    private fun lastHost(url: String, client: OkHttpClient.Builder): Pair<String?, Boolean> {
        val host = LastHost()
        try { client.eventListener(host).build().newCall(Request.Builder().url(url).build()).execute().close() } catch (_: IOException) {}
        return host.name to host.isUnknown
    }

    /** The first server redirects to one that the proxy cannot reach. */
    @Test
    fun `behind a proxy it names the server that failed, not the one before it`() = ServerSocket(0, 5, InetAddress.getLoopbackAddress()).use { server ->
        thread(isDaemon = true) {
            while (!server.isClosed) try {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader()
                    val request = reader.readLine().orEmpty()
                    while (!reader.readLine().isNullOrEmpty()) Unit
                    val answer = if (request.startsWith("GET http://first.test/")) "302 Found\r\nLocation: https://second.test/x" else "502 Bad Gateway"
                    socket.getOutputStream().write("HTTP/1.1 $answer\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                }
            } catch (_: IOException) {}
        }
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress(server.inetAddress, server.localPort))
        assertEquals("second.test" to false, lastHost("http://first.test/", OkHttpClient.Builder().proxy(proxy)))
    }

    @Test
    fun `a name without a usable address is unknown`() {
        assertEquals("a.test" to true, lastHost("http://a.test/", OkHttpClient.Builder().dns { throw UnknownHostException(it) }))
        assertEquals("a.test" to true, lastHost("http://a.test:9/", OkHttpClient.Builder().dns { listOf(InetAddress.getByName("::")) }))
        assertEquals("localhost" to false, lastHost("http://localhost:9/", OkHttpClient.Builder()))
    }
}
