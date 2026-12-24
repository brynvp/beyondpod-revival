package com.wittrplayer.app.data.repository

import android.app.DownloadManager
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.network.LinkCheck
import com.wittrplayer.app.data.parser.FeedParser
import com.wittrplayer.app.service.UserNotifications
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * The real repositories and Android's real DownloadManager, with an in-memory database and a web server on the device.
 * The app's own receiver does not know these episodes, so the database stays as if the broadcast was missed.
 */
class DownloadTestBed {
    val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    val downloadManager: DownloadManager = context.getSystemService(DownloadManager::class.java)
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
    val finished = FinishedDownloads(db, downloadManager, settings, UserNotifications(context, settings))

    val linkCheck = LinkCheck(context, http).apply { hasInternet = { true } }
    val downloads = DownloadRepositoryImpl(
        context, episodes, db.feedDao(), downloadManager,
        settings, linkCheck, finished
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
        db.smartPlaylistDao(), db.manualPlaylistDao(), Gson(), downloadManager, finished,
        folderFeeds, context
    )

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

    /** System downloads of this app with the title of test episode [n]. */
    fun systemDownloads(n: Int): List<Long> = buildList {
        downloadManager.query(DownloadManager.Query()).use { c ->
            while (c.moveToNext()) {
                val title = c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE))
                if (title == "Test episode $n") add(c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)))
            }
        }
    }

    suspend fun awaitSystemDownload(dmId: Long) = withTimeout(60_000) {
        while (status(dmId) != DownloadManager.STATUS_SUCCESSFUL) delay(100)
    }

    fun status(dmId: Long): Int? = downloadManager.query(DownloadManager.Query().setFilterById(dmId)).use { c ->
        if (c.moveToFirst()) c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) else null
    }

    fun close() {
        downloadManager.query(DownloadManager.Query()).use { c ->
            while (c.moveToNext()) {
                if (c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)).startsWith("Test episode"))
                    downloadManager.remove(c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)))
            }
        }
        server.close()
        db.close()
        scope.cancel()
        settingsFile.delete()
    }
}

/**
 * Answers every request with 64 KB of audio, or with the text set in [pages]. Paths with "slow" take 3 seconds, paths
 * with "missing" do not exist (404), "closed" gives 410, "refused" gives 401, and paths with "webpage" give a web page. Paths with "busy" give error 503, paths with
 * "hang" are accepted but never answered, paths with "silent" answer only a HEAD request, and paths with "stall" stop
 * halfway through the file. A path with "flaky" hangs
 * once and then works. A path with "picky" refuses a client that gives only a name and a version, as NPR's server does.
 */
class TestServer {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val requests = CopyOnWriteArrayList<String>()
    val pages = mutableMapOf<String, String>()

    /** Path to the status and the address of a redirect. */
    val redirects = mutableMapOf<String, Pair<Int, String>>()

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
        if ("slow" in path) Thread.sleep(3_000)
        if ("hang" in path || "silent" in path && method != "HEAD" || "flaky" in path && isFirst) return waitForever()
        redirects[path]?.let { (status, target) ->
            client.getOutputStream().write("HTTP/1.1 $status Moved\r\nLocation: $target\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }
        val page = pages[path] ?: "<!DOCTYPE html><html></html>".takeIf { "webpage" in path }
        val body = page?.toByteArray() ?: ByteArray(65_536)
        val type = if ("webpage" in path) "text/html" else if (page != null) "application/rss+xml" else "audio/mpeg"
        val status = when {
            "missing" in path -> "404 Not Found"
            "closed" in path  -> "410 Gone"
            "refused" in path -> "401 Unauthorized"
            "busy" in path    -> "503 Service Unavailable"
            "picky" in path && headers.none { it.startsWith("User-Agent:") && "(" in it } -> "403 Forbidden"
            else              -> "200 OK"
        }
        client.getOutputStream().apply {
            write("HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
            if (method != "HEAD") write(body, 0, if ("stall" in path) body.size / 2 else body.size)
            flush()
        }
        if ("stall" in path && method != "HEAD") waitForever()
    }

    /** Until the server closes. */
    private fun waitForever() { while (!socket.isClosed) Thread.sleep(100) }

    fun close() = socket.close()

    companion object {
        const val TLS_HANDSHAKE = 0x16
        /** An address where nothing listens. */
        fun deadUrl(path: String): String = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { "http://127.0.0.1:${it.localPort}$path" }
    }
}
