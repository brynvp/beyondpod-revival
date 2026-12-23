package com.wittrplayer.app.data.network

import android.content.Context
import android.util.Log
import com.wittrplayer.app.service.AppLog
import com.wittrplayer.app.service.FailureReasons
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** An episode of a private feed whose link leads through a server that has no usable address. */
class LinkCheckTest {

    private val logged = CopyOnWriteArrayList<String>()
    private val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
    private val start = "http://listener:SECRET@127.0.0.1:${server.localPort}/SECRET/1.mp3?token=SECRET"
    private lateinit var target: String

    private val client = OkHttpClient.Builder().dns { name ->
        when (name) {
            "blocked.test" -> listOf(InetAddress.getByName("0.0.0.0"), InetAddress.getByName("::"))
            "nowhere.test" -> throw UnknownHostException(name)
            else           -> Dns.SYSTEM.lookup(name)
        }
    }.build()
    private val check = LinkCheck(mockk(), client).apply { hasInternet = { true } }

    @Before
    fun setUp() {
        AppLog.isDebug = true
        mockkStatic(Log::class)
        mockkStatic("com.wittrplayer.app.data.network.NetworkPolicyKt")
        every { any<Context>().currentConnection() } returns Connection.UNMETERED
        fun keep(args: List<Any?>): Int { logged += args.joinToString(" ") { (it as? Throwable)?.stackTraceToString() ?: "$it" }; return 0 }
        every { Log.d(any(), any()) } answers { keep(args) }
        every { Log.i(any(), any()) } answers { keep(args) }
        every { Log.w(any(), any<String>()) } answers { keep(args) }
        every { Log.w(any(), any<String>(), any()) } answers { keep(args) }
        thread(isDaemon = true) {
            while (!server.isClosed) runCatching {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader()
                    while (!reader.readLine().isNullOrEmpty()) Unit
                    socket.getOutputStream().write("HTTP/1.1 302 Found\r\nLocation: $target\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                }
            }
        }
    }

    @After
    fun tearDown() {
        unmockkAll()
        server.close()
    }

    private fun problem(host: String): String = runBlocking {
        target = "http://$host:9/SECRET/episode.mp3?token=SECRET"
        check.follow(start).problem!!
    }

    @Test
    fun `names the server behind the redirect, and never shows, copies or logs an address`() {
        val problems = listOf("blocked.test", "nowhere.test").associateWith(::problem)
        assertTrue(FailureReasons.isBlocked(problems.getValue("blocked.test")))
        assertFalse(FailureReasons.isBlocked(problems.getValue("nowhere.test")))
        for ((host, problem) in problems) {
            assertEquals(host, FailureReasons.hostIn(problem))
            assertFalse(problem, "SECRET" in problem || "://" in problem)
        }
        assertTrue("something was logged", logged.isNotEmpty())
        assertEquals(emptyList<String>(), logged.filter { "SECRET" in it })
    }

    @Test
    fun `without internet it is the connection`() {
        check.hasInternet = { false }
        for (host in listOf("blocked.test", "nowhere.test")) assertEquals(FailureReasons.NO_CONNECTION, problem(host))
    }
}
