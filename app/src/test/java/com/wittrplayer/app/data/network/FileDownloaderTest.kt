package com.wittrplayer.app.data.network

import android.util.Log
import com.wittrplayer.app.data.repository.PartFile
import com.wittrplayer.app.service.FailureReasons
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.random.Random

/** When a partial file is continued, and when a file counts as complete. */
class FileDownloaderTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val audio = Random(1).nextBytes(200_000)
    private val otherAds = Random(2).nextBytes(210_000)

    private class Request(val headers: Map<String, String>) {
        val from = headers["range"]?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
    }

    private val requests = CopyOnWriteArrayList<Request>()
    private var answer: (Request, OutputStream) -> Unit = { _, _ -> }
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val server = thread(isDaemon = true) {
        while (!socket.isClosed) {
            val client = runCatching { socket.accept() }.getOrNull() ?: break
            thread(isDaemon = true) {
                runCatching {
                    client.use {
                        val lines = it.getInputStream().bufferedReader()
                        lines.readLine() ?: return@use
                        val headers = generateSequence { lines.readLine()?.ifEmpty { null } }
                            .associate { line -> line.substringBefore(":").lowercase() to line.substringAfter(":").trim() }
                        val request = Request(headers).also(requests::add)
                        answer(request, it.getOutputStream())
                        it.getOutputStream().flush()
                    }
                }
            }
        }
    }

    @Before
    fun noLog() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>(), any()) } returns 0
        every { Log.i(any(), any()) } returns 0
    }

    @After
    fun close() {
        socket.close()
        unmockkStatic(Log::class)
    }

    private val part by lazy { PartFile(folder.root, 7) }
    private val url get() = "http://127.0.0.1:${socket.localPort}/a.mp3?token=secret"
    private val downloader = FileDownloader(OkHttpClient())
    private fun download(expectedSize: Long = 0, transfer: Transfer = Transfer()) = downloader.download(url, part, expectedSize, transfer)

    private fun OutputStream.send(status: String, headers: List<String>, body: ByteArray, from: Int = 0, to: Int = body.size) {
        write(("HTTP/1.1 $status\r\n" + (headers + "Connection: close").joinToString("") { "$it\r\n" } + "\r\n").toByteArray())
        write(body, from, to - from)
    }

    private fun full(body: ByteArray = audio, vararg more: String, until: Int = body.size): (OutputStream) -> Unit =
        { it.send("200 OK", listOf("Content-Type: audio/mpeg", "Content-Length: ${body.size}") + more, body, to = until) }

    private fun rest(body: ByteArray, from: Int, mark: String, total: Int = body.size): (OutputStream) -> Unit = {
        it.send("206 Partial Content", listOf("ETag: $mark", "Content-Range: bytes $from-${total - 1}/$total", "Content-Length: ${body.size - from}"), body, from)
    }

    private fun assertComplete(expected: ByteArray, result: DownloadResult) {
        assertEquals(DownloadResult.Complete(expected.size.toLong()), result)
        assertArrayEquals(expected, part.data.readBytes())
    }

    private fun breakHalfway(vararg marks: String): Int {
        answer = { _, out -> full(audio, *marks, until = 120_000)(out) }
        assertTrue(download() is DownloadResult.NoConnection)
        return part.data.length().toInt().also { assertTrue("$it", it in 1..120_000) }
    }

    @Test
    fun aWholeFile() {
        answer = { _, out -> full()(out) }
        assertComplete(audio, download())
        assertEquals("identity", requests.single().headers["accept-encoding"])
        assertEquals(USER_AGENT, requests.single().headers["user-agent"])
        assertFalse("no address on the disk", folder.root.listFiles()!!.any { "secret" in it.readText(Charsets.ISO_8859_1) })
    }

    @Test
    fun aFileThatTheServerCutsShort_isNotComplete_andGoesOnWhenTheServerConfirmsIt() {
        for ((header, mark) in listOf("ETag" to "\"v1\"", "Last-Modified" to "Wed, 21 Oct 2026 07:28:00 GMT")) {
            part.delete()
            val stored = breakHalfway("$header: $mark")
            requests.clear()
            answer = { request, out ->
                assertEquals(mark, request.headers["if-range"])
                out.send("206 Partial Content", listOf("$header: $mark", "Content-Range: bytes ${request.from}-199999/200000", "Content-Length: ${200_000 - request.from}"), audio, request.from)
            }
            assertComplete(audio, download())
            assertEquals(stored, requests.single().from)
        }
    }

    /** The rest says how large the whole file is, so an end before that is noticed without a Content-Length too. */
    @Test
    fun aRestWithoutALength_thatIsCutShort_isNotComplete() {
        val stored = breakHalfway("ETag: \"v1\"")
        var until = 150_000
        answer = { request, out ->
            out.send("206 Partial Content", listOf("ETag: \"v1\"", "Content-Range: bytes ${request.from}-199999/200000"), audio, request.from, until)
        }
        assertTrue(download() is DownloadResult.NoConnection)
        assertTrue("${part.data.length()}", part.data.length() in stored + 1L..150_000L)
        until = 200_000
        assertComplete(audio, download())
    }

    @Test
    fun aMarkThatCannotBeSentBack_isNotUsed() {
        answer = { _, out -> full(audio, "ETag: \"caf\u00e9\"", until = 120_000)(out) }
        assertTrue(download() is DownloadResult.NoConnection)
        requests.clear()
        answer = { _, out -> full()(out) }
        assertComplete(audio, download())
        assertEquals(null, requests.single().headers["if-range"])
    }

    @Test
    fun otherAds_giveOneWholeNewFile_neverAMixture() {
        breakHalfway("ETag: \"v1\"")
        answer = { _, out -> full(otherAds, "ETag: \"v2\"")(out) }   // what If-Range asks for
        assertComplete(otherAds, download())
        assertEquals(2, requests.size)
    }

    /** Servers that send a rest without confirming that it belongs to the same file. */
    @Test
    fun aRestThatIsNotConfirmed_isThrownAway() {
        val wrong: List<(Int) -> (OutputStream) -> Unit> = listOf(
            { from -> rest(otherAds, from, "\"v2\"") },
            { from -> rest(otherAds, from, "\"v1\"") },                              // another size
            { from -> rest(audio, from + 1, "\"v1\"") },                             // another position
            { from -> { it.send("206 Partial Content", listOf("Content-Range: bytes $from-199999/200000", "Content-Length: ${200_000 - from}"), audio, from) } },
            { _ -> { it.send("416 Range Not Satisfiable", listOf("Content-Length: 0"), ByteArray(0)) } }
        )
        for ((i, answerTo) in wrong.withIndex()) {
            part.delete()
            breakHalfway("ETag: \"v1\"")
            answer = { request, out -> if (request.from > 0) answerTo(request.from)(out) else full(otherAds, "ETag: \"v2\"")(out) }
            val result = download()
            assertEquals("case $i", DownloadResult.Complete(otherAds.size.toLong()), result)
            assertArrayEquals("case $i", otherAds, part.data.readBytes())
        }
    }

    @Test
    fun withoutAStrongMark_itStartsAgain() {
        for (marks in listOf(arrayOf(), arrayOf("ETag: W/\"v1\""))) {
            part.delete()
            requests.clear()
            breakHalfway(*marks)
            answer = { _, out -> full()(out) }
            assertComplete(audio, download())
            assertEquals(null, requests.last().headers["range"])
        }
    }

    @Test
    fun anotherAddress_startsAgain() {
        breakHalfway("ETag: \"v1\"")
        answer = { _, out -> full()(out) }
        requests.clear()
        assertEquals(DownloadResult.Complete(200_000), downloader.download("$url&x=1", part, 0, Transfer()))
        assertEquals(null, requests.single().headers["range"])
    }

    /** After a crash of the phone only what was written for certain counts. */
    @Test
    fun whatIsNotCertainlyOnTheDisk_isFetchedAgain() {
        val stored = breakHalfway("ETag: \"v1\"")
        part.data.appendBytes(ByteArray(5_000))   // damaged
        answer = { request, out -> rest(audio, request.from, "\"v1\"")(out) }
        assertComplete(audio, download())
        assertEquals(stored, requests.last().from)
    }

    @Test
    fun withoutASize_chunksHaveTheirOwnEnd() {
        fun chunks(hasEnd: Boolean): (Request, OutputStream) -> Unit = { _, out ->
            out.send("200 OK", listOf("Content-Type: audio/mpeg", "Transfer-Encoding: chunked"), ByteArray(0))
            out.write("${audio.size.toString(16)}\r\n".toByteArray() + audio + "\r\n".toByteArray())
            if (hasEnd) out.write("0\r\n\r\n".toByteArray())
        }
        answer = chunks(hasEnd = false)
        assertTrue(download() is DownloadResult.NoConnection)
        answer = chunks(hasEnd = true)
        assertComplete(audio, download(expectedSize = 900_000))
    }

    @Test
    fun withoutAnySignOfTheEnd_theFeedRaisesADoubt() {
        answer = { _, out -> out.send("200 OK", listOf("Content-Type: audio/mpeg"), audio) }
        assertComplete(audio, download(expectedSize = 0))
        part.delete()
        assertComplete(audio, download(expectedSize = 210_000))
        part.delete()
        assertTrue("much smaller than the feed says", download(expectedSize = 400_000) is DownloadResult.NoConnection)
        assertComplete(audio, download(expectedSize = 400_000))   // the same size again, so the feed is wrong
    }

    @Test
    fun pagesAndErrors_areNoEpisodes() {
        fun result(status: String, type: String, body: String): DownloadResult {
            answer = { _, out -> out.send(status, listOf("Content-Type: $type", "Content-Length: ${body.length}"), body.toByteArray()) }
            return download()
        }
        val page = DownloadResult.Failed(FailureReasons.WEB_PAGE)
        assertEquals(page, result("200 OK", "audio/mpeg", "<!DOCTYPE html><html>Sign in</html>"))
        assertEquals(page, result("200 OK", "text/plain", "Episode not available"))
        assertEquals(page, result("200 OK", "application/json", "{\"error\": 1}"))
        assertEquals(DownloadResult.Failed(FailureReasons.UNEXPECTED_ANSWER), result("200 OK", "audio/mpeg", ""))
        assertEquals(DownloadResult.Failed(FailureReasons.forHttpStatus(404)), result("404 Not Found", "audio/mpeg", "x"))
        assertFalse("nothing is stored", part.data.exists() && part.data.length() > 0)
        answer = { _, out -> out.send("200 OK", listOf("Content-Type: text/html", "Content-Length: ${audio.size}"), audio) }
        assertComplete(audio, download())   // some servers say this about audio
    }

    @Test
    fun stopping_endsAtOnce_alsoWhileTheServerSaysNothing() {
        answer = { _, _ -> Thread.sleep(20_000) }
        val transfer = Transfer()
        var result: DownloadResult? = null
        val download = thread { result = download(transfer = transfer) }
        while (requests.isEmpty()) Thread.sleep(10)
        transfer.stop()
        download.join(2_000)
        assertEquals(DownloadResult.Stopped, result)
        assertEquals("before it began", DownloadResult.Stopped, download(transfer = transfer))
    }

    @Test
    fun aServerThatIsNotThere() {
        socket.close()
        val result = download() as DownloadResult.NoConnection
        assertFalse(result.hadAnswer)
        assertEquals("127.0.0.1", result.host)
    }
}
