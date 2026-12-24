package com.wittrplayer.app.service

import android.util.Log
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import com.wittrplayer.app.BuildConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

class AppLogTest {

    @After
    fun tearDown() {
        AppLog.isDebug = BuildConfig.DEBUG
        unmockkStatic(Log::class)
    }

    @Test
    fun `an address is reduced to its host`() {
        for ((text, expected) in listOf(
            "get https://host.com/feed/SECRET.xml?key=SECRET#SECRET failed" to "get https://host.com/… failed",
            "https://me:SECRET@host.com:8080/a" to "https://host.com:8080/…",
            "\"https://host.com?key=SECRET\"" to "\"https://host.com/…\"",
            "https://host.com/a(SECRET)'SECRET,SECRET" to "https://host.com/…",
            "https://a.com/?to=https://b.com/SECRET" to "https://a.com/…",
            "https://a.com/SECRET → HTTPS://b.com/SECRET" to "https://a.com/… → HTTPS://b.com/…",
            "no protocol: feed?token=SECRET" to "no protocol: feed?…",
            "no protocol: me:SECRET@host.com" to "no protocol: …@host.com",
            "content://media/SECRET" to "content://media/…"
        )) assertEquals(expected, AppLog.redact(text))
    }

    @Test
    fun `a place in the storage of the phone is left out, with spaces in its name`() {
        for ((text, expected) in listOf(
            "Missing file for primary:Books/My Dune at /storage/emulated/0/Books/My Dune" to "Missing file for (a place in storage)",
            "open failed: /storage/1A2B-3C4D/Audio Books/x.mp3 (No such file)\nnext line" to "open failed: (a place in storage)\nnext line",
            "No root for 1A2B-3C4D:Audio Books" to "No root for (a place in storage)",
            "/sdcard/Download/My list.opml" to "(a place in storage)"
        )) assertEquals(expected, AppLog.redact(text))
    }

    @Test
    fun `ordinary text stays as it is`() {
        for (text in listOf("episode=12 'What now? Part 1: the end' dmId=5 FAILED: error 404", "HTTP 500", "a/b", ""))
            assertEquals(text, AppLog.redact(text))
    }

    @Test
    fun `an exception keeps its type, causes and stack trace but not the address`() {
        val error = IllegalStateException("https://a.com/SECRET", IOException("from https://b.com/?k=SECRET"))
        val redacted = AppLog.redact(error)
        val trace = redacted.stackTraceToString()
        assertFalse(trace, trace.contains("SECRET"))
        assertTrue(trace, trace.startsWith("java.lang.IllegalStateException: https://a.com/…"))
        assertTrue(trace, trace.contains("Caused by: java.io.IOException: from https://b.com/…"))
        assertEquals(error.stackTrace.toList(), redacted.stackTrace.toList())
    }

    @Test
    fun `an exception that causes itself does not hang`() {
        val first = IOException("first")
        first.initCause(IOException("second", first))
        AppLog.redact(first)
    }

    @Test
    fun `a release build logs warnings and errors only`() {
        mockkStatic(Log::class)
        val logged = slot<String>()
        every { Log.w(any(), capture(logged)) } returns 0
        every { Log.e(any(), any()) } returns 0
        AppLog.isDebug = false
        AppLog.d("T", "debug")
        AppLog.i("T", "info")
        AppLog.w("T", "https://a.com/SECRET")
        AppLog.e("T", "error")
        assertEquals("https://a.com/…", logged.captured)
        verify(exactly = 0) { Log.d(any(), any()) }
        verify(exactly = 0) { Log.i(any(), any()) }
        verify(exactly = 1) { Log.e("T", "error") }
    }

    @Test
    fun `nothing else writes to the log`() {
        val direct = Regex("""(?<!\w)Log\.(v|d|i|w|e|wtf|println)\(|printStackTrace\(|(?<![\w.])println\(|HttpLoggingInterceptor""")
        // LastHost only remembers the name of a server
        fun mayLogRequests(file: File) = file.name != "LastHost.kt" && "EventListener" in file.readText()
        val sources = listOf("main", "play", "foss").flatMap { File("src/$it/java").walk() }.filter { it.extension == "kt" }
        assertTrue(sources.size > 50)
        assertEquals(emptyList<String>(), sources.filter { it.name != "AppLog.kt" && (direct.containsMatchIn(it.readText()) || mayLogRequests(it)) }.map { it.name })
    }
}
