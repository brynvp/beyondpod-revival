package com.wittrplayer.app.data.network

import com.wittrplayer.app.data.repository.PartFile
import com.wittrplayer.app.data.repository.PartInfo
import com.wittrplayer.app.service.AppLog
import com.wittrplayer.app.service.FailureReasons
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.RandomAccessFile
import java.net.ProtocolException
import java.util.concurrent.TimeUnit

/** How a download ended. */
sealed interface DownloadResult {
    /** The part file is complete and on the disk. */
    data class Complete(val bytes: Long) : DownloadResult

    /** Trying again now would not help. [reason] is for the user. */
    data class Failed(val reason: String) : DownloadResult

    /** There was no answer, or the connection broke. [host] is the server it was with last. */
    data class NoConnection(val error: IOException, val host: String?, val lookup: Lookup, val hadAnswer: Boolean) : DownloadResult

    /** [Transfer.stop] was called. */
    data object Stopped : DownloadResult
}

/** One download that runs. Another thread can follow it, and stop it. */
class Transfer {
    @Volatile var bytes = 0L
        internal set

    /** 0 while unknown. */
    @Volatile var totalBytes = 0L
        internal set

    /** The server it is with now. */
    val host: String? get() = lastHost?.name

    @Volatile internal var lastHost: LastHost? = null

    /** True once the server sent data that can be continued later. */
    @Volatile var canContinue = false
        internal set

    @Volatile var isStopped = false
        private set

    @Volatile private var call: Call? = null

    fun stop() {
        isStopped = true
        call?.cancel()
    }

    internal fun started(new: Call) {
        call = new
        if (isStopped) new.cancel()
    }
}

/**
 * Downloads one file over HTTP to a [PartFile], and goes on with an earlier attempt where that is safe.
 *
 * **Continuing.** Many podcasts put other advertisements in each download, so two attempts can give two different files. The
 * rest of a file is only added when the server confirms that the file is still the same: it gave a strong ETag or a
 * Last-Modified, it is asked with `If-Range`, and its answer (206) repeats that mark, the size and the right position. In all
 * other cases the download starts again from the beginning.
 *
 * **Complete.** With a size from the server, exactly that many bytes. Without one, HTTP/2 and chunked answers have an end of
 * their own, and a connection that breaks before it is an error. Only an old-fashioned answer without either ends when the
 * server closes the connection, which looks the same as a broken one. That counts as complete, unless the file is clearly
 * smaller than the feed said. Then a second attempt has to end at the same size.
 */
class FileDownloader(client: OkHttpClient) {

    /** No time limit for reading: the one who runs this notices when nothing arrives, and calls [Transfer.stop]. */
    private val client = client.newBuilder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build()

    /**
     * Blocks until the download ends. Never throws.
     *
     * @param expectedSize the size according to the feed, or 0. Feeds are often wrong, so it only raises a doubt.
     */
    fun download(url: String, part: PartFile, expectedSize: Long, transfer: Transfer): DownloadResult {
        val host = LastHost().also { transfer.lastHost = it }
        var hadAnswer = false
        return try {
            val address = PartFile.hash(url)
            val before = part.readInfo()?.takeIf { it.address == address && it.stored in 1..part.data.length() }
            if (before != null && before.total == before.stored) return DownloadResult.Complete(before.stored)

            before?.takeIf { it.validator != null }?.let { earlier ->
                transfer.canContinue = true
                transfer.bytes = earlier.stored
                transfer.totalBytes = earlier.total.coerceAtLeast(0)
                val rest = request(url) { header("Range", "bytes=${earlier.stored}-").header("If-Range", earlier.validator!!) }
                execute(rest, host, transfer).use { response ->
                    hadAnswer = true
                    when {
                        response.code == 206 && isRestOf(earlier, response) -> return store(response, part, earlier, expectedSize, transfer)
                        // The server says that the file is another one now, or does not support continuing
                        response.code == 200 -> return startOver(response, address, part, before, expectedSize, transfer)
                        response.code != 206 && response.code != 416 -> return refused(response)
                    }
                }
                AppLog.i(TAG, "episode=${part.episodeId} cannot go on with the part it has, starting again")
            }
            transfer.canContinue = false
            transfer.bytes = 0
            execute(request(url) {}, host, transfer).use { response ->
                hadAnswer = true
                if (response.code == 200) startOver(response, address, part, before, expectedSize, transfer) else refused(response)
            }
        } catch (e: StorageException) {
            AppLog.w(TAG, "episode=${part.episodeId} could not be stored", e.cause)
            if (transfer.isStopped) DownloadResult.Stopped else DownloadResult.Failed(FailureReasons.forStorage(e.cause))
        } catch (e: IOException) {
            when {
                transfer.isStopped -> DownloadResult.Stopped
                e is ProtocolException && e.message.orEmpty().startsWith("Too many follow-up") -> DownloadResult.Failed(FailureReasons.TOO_MANY_REDIRECTS)
                else -> {
                    AppLog.w(TAG, "episode=${part.episodeId} stopped after ${transfer.bytes} bytes", e)
                    DownloadResult.NoConnection(e, host.name, host.lookup, hadAnswer)
                }
            }
        } catch (e: IllegalArgumentException) {
            AppLog.w(TAG, "not a valid address", e)
            DownloadResult.Failed(FailureReasons.BAD_ADDRESS)
        }
    }

    private fun request(url: String, more: Request.Builder.() -> Unit): Request =
        // identity: the size and the position are about the file itself, not about a compressed copy
        Request.Builder().url(url).header("User-Agent", USER_AGENT).header("Accept-Encoding", "identity").apply(more).build()

    private fun execute(request: Request, host: LastHost, transfer: Transfer): Response {
        val call = client.newBuilder().eventListener(host).build().newCall(request)
        transfer.started(call)
        return call.execute()
    }

    private fun refused(response: Response) = DownloadResult.Failed(
        if (response.code >= 400) FailureReasons.forHttpStatus(response.code) else FailureReasons.UNEXPECTED_ANSWER
    )

    private fun isRestOf(earlier: PartInfo, response: Response): Boolean {
        val (start, end, total) = CONTENT_RANGE.matchEntire(response.header("Content-Range").orEmpty().trim())?.destructured ?: return false
        return start.toLongOrNull() == earlier.stored && total.toLongOrNull() != null && end.toLongOrNull() == total.toLong() - 1 &&
            (earlier.total < 0 || earlier.total == total.toLong()) &&
            earlier.validator in listOfNotNull(response.header("ETag"), response.header("Last-Modified")) &&
            !isEncoded(response)
    }

    private fun startOver(
        response: Response, address: String, part: PartFile, before: PartInfo?, expectedSize: Long, transfer: Transfer
    ): DownloadResult {
        if (isEncoded(response)) return DownloadResult.Failed(FailureReasons.UNEXPECTED_ANSWER)
        val info = PartInfo(address, validatorOf(response), response.body.contentLength(), stored = 0, lastEnd = before?.lastEnd ?: -1)
        val start = response.peekBody(SNIFF_BYTES).bytes()
        if (isPage(start, response.header("Content-Type").orEmpty())) return DownloadResult.Failed(FailureReasons.WEB_PAGE)
        return store(response, part, info, expectedSize, transfer)
    }

    /** Adds the answer to what [info] says is there already. */
    private fun store(response: Response, part: PartFile, info: PartInfo, expectedSize: Long, transfer: Transfer): DownloadResult {
        val length = response.body.contentLength()
        // The rest of a file says how large the whole is, also when it does not say how long it is itself
        val wholeSize = if (response.code == 206) CONTENT_RANGE.matchEntire(response.header("Content-Range").orEmpty().trim())?.groupValues?.get(3)?.toLongOrNull() else null
        val total = wholeSize ?: if (info.stored > 0) info.stored + length.coerceAtLeast(0) else info.total
        val isTotalKnown = length >= 0 || wholeSize != null
        transfer.bytes = info.stored
        transfer.totalBytes = if (isTotalKnown) total else 0
        transfer.canContinue = info.validator != null
        val folder = part.data.parentFile?.also { it.mkdirs() }
        val free = folder?.usableSpace ?: Long.MAX_VALUE
        if (isTotalKnown && free in 1 until total - info.stored + MIN_FREE_BYTES) return DownloadResult.Failed(FailureReasons.NO_SPACE)
        var checkedAt = info.stored

        var stored = info.stored
        var synced = info.stored
        var syncedAt = System.nanoTime()
        storing { part.writeInfo(info.copy(total = if (isTotalKnown) total else -1)) }
        storing { part.openAt(info.stored) }.use { file ->
            fun sync() = storing {
                file.fd.sync()
                part.writeInfo(info.copy(total = if (isTotalKnown) total else -1, stored = stored))
                synced = stored
                syncedAt = System.nanoTime()
            }
            val source = response.body.byteStream()
            val buffer = ByteArray(64 * 1024)
            try {
                while (!transfer.isStopped) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    storing { file.write(buffer, 0, count) }
                    stored += count
                    transfer.bytes = stored
                    if (stored - synced >= SYNC_EVERY_BYTES || System.nanoTime() - syncedAt >= SYNC_EVERY_NANOS) sync()
                    // Nobody knows how much is coming: a live broadcast has no end and would fill the phone
                    if (!isTotalKnown && stored - checkedAt >= SYNC_EVERY_BYTES) {
                        checkedAt = stored
                        if ((folder?.usableSpace ?: Long.MAX_VALUE) in 1 until MIN_FREE_BYTES) return DownloadResult.Failed(FailureReasons.NO_SPACE)
                        if (stored > MAX_BYTES_WITHOUT_SIZE) return DownloadResult.Failed(FailureReasons.UNEXPECTED_ANSWER)
                    }
                }
            } finally {
                if (stored > synced) sync()
            }
        }
        if (transfer.isStopped) return DownloadResult.Stopped
        return when {
            stored == 0L -> DownloadResult.Failed(FailureReasons.UNEXPECTED_ANSWER)
            isTotalKnown -> if (stored == total) DownloadResult.Complete(stored) else throw ProtocolException("unexpected end of the file")
            hasOwnEnd(response) || expectedSize <= 0 || stored >= expectedSize * 9 / 10 || stored == info.lastEnd -> {
                storing { part.writeInfo(info.copy(total = stored, stored = stored)) }
                DownloadResult.Complete(stored)
            }
            else -> {
                storing { part.writeInfo(info.copy(total = -1, stored = stored, lastEnd = stored)) }
                throw ProtocolException("the file ends earlier than the feed says")
            }
        }
    }

    /** The answer says itself where it ends, so an end before that is noticed as an error. */
    private fun hasOwnEnd(response: Response): Boolean =
        response.protocol == Protocol.HTTP_2 || response.protocol == Protocol.H2_PRIOR_KNOWLEDGE ||
            response.header("Transfer-Encoding").orEmpty().contains("chunked", ignoreCase = true)

    private fun isEncoded(response: Response) = response.header("Content-Encoding").let { it != null && !it.equals("identity", ignoreCase = true) }

    /** What the server can compare later. A weak ETag also stays the same for files that are only similar. */
    private fun validatorOf(response: Response): String? =
        (response.header("ETag")?.takeIf { it.startsWith("\"") } ?: response.header("Last-Modified"))
            ?.takeIf { it.all { c -> c.code in 0x20..0x7E } }   // anything else cannot be sent back in a header

    private class StorageException(override val cause: IOException) : IOException(cause)

    private inline fun <T> storing(block: () -> T): T = try {
        block()
    } catch (e: IOException) {
        throw StorageException(e)
    }

    companion object {
        private const val TAG = "WP.Download"
        /** Always left free on the phone (50 MB). */
        const val MIN_FREE_BYTES = 50L * 1024L * 1024L
        /** What came since the last time is fetched again after the app was killed. */
        private const val SYNC_EVERY_BYTES = 8L * 1024L * 1024L
        private const val SYNC_EVERY_NANOS = 10_000_000_000L
        /** No episode without a size from its server is this large (4 GB). */
        private const val MAX_BYTES_WITHOUT_SIZE = 4L * 1024 * 1024 * 1024
        private val CONTENT_RANGE = Regex("""bytes (\d+)-(\d+)/(\d+)""")

        /**
         * A page or an error message instead of audio. The content type alone is no proof, because some servers send audio as
         * text/html, but with such a type plain text is no audio either.
         */
        internal fun isPage(start: ByteArray, contentType: String): Boolean {
            if (startsAsWebPage(start)) return true
            val type = contentType.lowercase()
            val saysText = type.startsWith("text/") || "json" in type || "xml" in type
            return saysText && start.isNotEmpty() && start.none { it in 0..8 || it in 14..31 }
        }
    }
}
