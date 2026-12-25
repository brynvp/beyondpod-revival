package com.wittrplayer.app.data.repository

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withTimeout
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.network.Connection
import com.wittrplayer.app.data.network.LinkCheck
import com.wittrplayer.app.data.network.Networks
import com.wittrplayer.app.data.parser.FeedParser
import com.wittrplayer.app.service.DownloadKeeper
import com.wittrplayer.app.service.UserNotifications
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * The real repositories and the real downloads, with an in-memory database and a web server on the device. Nothing downloads
 * until a test calls [finishDownloads] or `runner.run()`, because no job of Android does it here.
 */
class DownloadTestBed {
    val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    val server = TestServer()
    val db = Room.inMemoryDatabaseBuilder(context, WittrPlayerDatabase::class.java).build()
    val episodes = db.episodeDao()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val settingsFile = File(context.cacheDir, "test-${System.nanoTime()}.preferences_pb")
    /** Names that lead nowhere: one without an address, and one with the address that an ad blocker may give. */
    private val http = OkHttpClient.Builder().dns { name ->
        when (name) {
            "nowhere.test" -> throw UnknownHostException(name)
            "blocked.test" -> listOf(InetAddress.getByName("::"), InetAddress.getByName("0.0.0.0"))
            else           -> Dns.SYSTEM.lookup(name)
        }
    }.build()
    val settings = PreferenceDataStoreFactory.create(scope = scope) { settingsFile }
    val finished = FinishedDownloads(db, settings, UserNotifications(context, settings))
    val networks = TestNetworks(context)
    val runner = newRunner()

    val linkCheck = LinkCheck(context, http).apply { hasInternet = { true } }
    /** Counts how often the app would have asked Android to run the downloads. */
    val planned = AtomicInteger()
    val systemDownloads = SystemDownloads(context, episodes, finished)
    val downloads = DownloadRepositoryImpl(
        context, episodes, db.feedDao(), settings, finished, networks, runner, systemDownloads,
        object : DownloadKeeper { override suspend fun update() { planned.incrementAndGet() } },
        db.queueSnapshotDao()
    )
    val episodeRepository = EpisodeRepositoryImpl(
        db, episodes, db.feedDao(), db.smartPlaylistDao(), db.queueSnapshotDao()
    )
    /** What is in the folder of a folder feed. Throw here for a folder that cannot be read. */
    var folderFiles: () -> List<FolderFile> = { error("no folder") }

    /** The same for a folder with subfolders, by address. */
    var folderList: (String) -> List<FolderFile> = { folderFiles() }
    val folderFeeds = FolderFeeds(context, db, object : FolderReader(context) { override fun list(folderUri: String) = folderList(folderUri) })

    val feeds = FeedRepositoryImpl(
        db,
        db.feedDao(), episodes, episodeRepository, db.categoryDao(), http, FeedParser(),
        db.smartPlaylistDao(), db.manualPlaylistDao(), Gson(), runner,
        folderFeeds, context
    )

    /** Another one with the same files and database, as after a restart of the app. */
    fun newRunner() = DownloadRunner(context, episodes, db.feedDao(), settings, finished, networks, http).apply { watchIntervalMs = 500 }

    /** Downloads until nothing can go on any more. What waits for a network or a new attempt still waits then. */
    suspend fun finishDownloads(millis: Long = 60_000) = withTimeout(millis) { runner.runUntil { !it.isBusy } }

    fun part(id: Long) = File(runner.partsFolder, "$id.part")

    /** The requests for the file of test episode [n]. */
    fun requests(path: String) = server.requests.filter { it.substringAfter(' ').substringBefore(' ') == path }

    /** Feed IDs start high, so the files never mix with those of the app itself. */
    suspend fun addFeed(feed: FeedEntity = FeedEntity(url = "https://example.com/feed", title = "Feed")): Long =
        db.feedDao().upsertFeed(feed.copy(id = System.nanoTime()))
            .let { db.feedDao().getFeedByUrl(feed.url)!!.id }

    suspend fun addEpisode(feedId: Long, n: Int, path: String = "/$n.mp3", url: String = server.url(path)): Long =
        episodes.insertEpisodes(listOf(EpisodeEntity(
            feedId = feedId, guid = "g$n", title = "Test episode $n", url = url, pubDate = 1_000_000L * n
        ))).single()

    suspend fun episode(id: Long): EpisodeEntity = episodes.getEpisodeById(id)!!

    fun folder(feedId: Long) = File(context.getExternalFilesDir(null), "podcasts/$feedId")

    fun close() {
        server.close()
        PartFile.all(runner.partsFolder).forEach { it.delete() }
        db.close()
        scope.cancel()
        settingsFile.delete()
    }
}

/** Wi-Fi with internet, until a test says something else. */
class TestNetworks(context: Context) : Networks(context) {
    @Volatile private var connection = Connection.UNMETERED
    @Volatile private var hasInternet = true
    @Volatile private var number = 0
    private val news = MutableSharedFlow<Unit>(extraBufferCapacity = 16)

    /** @param hasInternet false for a router that is there without a line */
    fun become(connection: Connection, hasInternet: Boolean = connection != Connection.NONE) {
        if (connection != this.connection) number++
        this.connection = connection
        this.hasInternet = hasInternet
        news.tryEmit(Unit)
    }

    override fun connection() = connection
    override fun hasInternet() = hasInternet
    override fun current(): Any? = if (connection == Connection.NONE) null else number
    override val changes: Flow<Unit> = news
    override suspend fun isConnectionLost(used: Any?, isStillWorking: () -> Boolean) = !hasInternet || current() != used
}

/**
 * Answers every request with 64 KB of audio, or with the text set in [pages]. Paths with "slow" take 3 seconds, paths
 * with "missing" do not exist (404), "closed" gives 410, "refused" gives 401, and paths with "webpage" give a web page. Paths with "busy" give error 503, paths with
 * "hang" are accepted but never answered, paths with "silent" answer only a HEAD request, and paths with "stall" stop
 * halfway through the file. A path with "flaky" hangs
 * once and then works. Paths with "cut" end the connection halfway through the file, and with "cutonce" only the first time.
 * Paths with "drip" send the file in about 6 seconds, and with "crawl" in a minute. Paths with "huge" say that the file is larger than any phone.
 * A path in [marks] has that ETag, and then
 * the rest of the file can be asked for, and a request that names the mark (If-None-Match) is told that nothing has changed (304). A path with "picky" refuses a client that gives only a name and a version, as NPR's server does.
 */
class TestServer {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val requests = CopyOnWriteArrayList<String>()

    /** What each request said that it came from, by path. */
    val userAgents = java.util.concurrent.ConcurrentHashMap<String, String>()
    val pages = mutableMapOf<String, String>()

    /** As [pages], for text that is not UTF-8. */
    val rawPages = mutableMapOf<String, ByteArray>()

    /** Path to the status and the address of a redirect. */
    val redirects = mutableMapOf<String, Pair<Int, String>>()

    val marks = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Audio that a path gives instead of [AUDIO]: another cut of the episode, with other advertisements. */
    val audio = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    /** Nobody answers any more, and what is under way breaks off. */
    @Volatile var isDown = false

    /** The headers of the last request for a path. */
    val lastHeaders = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    /** The If-Range and Range headers that came in. */
    val ifRanges = CopyOnWriteArrayList<String>()
    val ranges = CopyOnWriteArrayList<String>()

    /** The bytes that were sent, by path. */
    val sent = java.util.concurrent.ConcurrentHashMap<String, Int>()

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { client.use { answer(it) } } }
            }
        }
    }

    fun url(path: String) = "http://127.0.0.1:${socket.localPort}$path"

    private fun answer(client: java.net.Socket) {
        val input = client.getInputStream().buffered()
        // The start of an https connection. A web server without https refuses it at once, instead of waiting for more
        input.mark(1)
        if (input.read() == TLS_HANDSHAKE) return
        input.reset()
        val lines = input.bufferedReader()
        val request = lines.readLine() ?: return
        val headers = generateSequence { lines.readLine()?.ifEmpty { null } }.toList()
        val isFirst = requests.none { it == request }
        requests += request
        val (method, path) = request.split(" ")
        headers.firstOrNull { it.startsWith("User-Agent:", ignoreCase = true) }?.let { userAgents[path] = it.substringAfter(":").trim() }
        if (isDown) return
        if ("slow" in path) Thread.sleep(3_000)
        if ("hang" in path || "silent" in path && method != "HEAD" || "flaky" in path && isFirst) return waitForever()
        redirects[path]?.let { (status, target) ->
            client.getOutputStream().write("HTTP/1.1 $status Moved\r\nLocation: $target\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }
        val page = pages[path] ?: "<!DOCTYPE html><html></html>".takeIf { "webpage" in path }
        val body = rawPages[path] ?: page?.toByteArray() ?: audio[path] ?: AUDIO
        val type = if ("webpage" in path) "text/html" else if (page != null || path in rawPages) "application/rss+xml" else "audio/mpeg"
        val status = when {
            "missing" in path -> "404 Not Found"
            "closed" in path  -> "410 Gone"
            "refused" in path -> "401 Unauthorized"
            "busy" in path    -> "503 Service Unavailable"
            "picky" in path && headers.none { it.startsWith("User-Agent:") && "(" in it } -> "403 Forbidden"
            else              -> "200 OK"
        }
        fun header(name: String) = headers.firstOrNull { it.startsWith("$name:", ignoreCase = true) }?.substringAfter(":")?.trim()
        val mark = marks[path]
        lastHeaders[path] = headers
        if (mark != null && header("If-None-Match") == mark) {
            client.getOutputStream().write("HTTP/1.1 304 Not Modified\r\nETag: $mark\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }
        header("If-Range")?.let { ifRanges += it }
        header("Range")?.let { ranges += it }
        val from = header("Range")?.takeIf { mark != null && header("If-Range") == mark }?.removePrefix("bytes=")?.removeSuffix("-")?.toIntOrNull() ?: 0
        val isCut = "cutonce" in path && isFirst || "cut" in path && "cutonce" !in path
        client.getOutputStream().apply {
            val range = if (from > 0) "Content-Range: bytes $from-${body.size - 1}/${body.size}\r\n" else ""
            val size = if ("huge" in path) 1L shl 45 else (body.size - from).toLong()
            val etag = if (mark != null) "ETag: $mark\r\n" else ""
            write(("HTTP/1.1 ${if (from > 0) "206 Partial Content" else status}\r\nContent-Type: $type\r\n$range$etag" +
                "Content-Length: $size\r\nConnection: close\r\n\r\n").toByteArray())
            if (method != "HEAD") {
                val end = if ("stall" in path || isCut) body.size / 2 else body.size
                val pause = if ("drip" in path) 100L else if ("crawl" in path) 1_000L else 0L
                for (start in from until end step 1_024) {
                    if (isDown) return
                    val count = minOf(1_024, end - start)
                    write(body, start, count)
                    sent.merge(path, count, Int::plus)
                    if (pause > 0) { flush(); Thread.sleep(pause) }
                }
            }
            flush()
        }
        if ("stall" in path && method != "HEAD") waitForever()
    }

    /** Until the server closes. */
    private fun waitForever() { while (!socket.isClosed) Thread.sleep(100) }

    fun close() = socket.close()

    companion object {
        const val TLS_HANDSHAKE = 0x16
        /** No two parts of it are the same, so a file that was put together wrongly shows. */
        val AUDIO = kotlin.random.Random(1).nextBytes(65_536)
        /** An address where nothing listens. */
        fun deadUrl(path: String): String = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { "http://127.0.0.1:${it.localPort}$path" }
    }
}
