package com.wittrplayer.app.data.repository

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Properties

/**
 * What is known about an unfinished download, next to its data.
 *
 * @param address a hash of the address it came from. Never the address itself, which can hold a private token.
 * @param validator the ETag or Last-Modified of the file on the server, null when the server gave neither
 * @param total the size of the whole file, or -1 when the server did not say
 * @param stored how many bytes are certain to be on the disk. What comes after them does not count.
 * @param lastEnd the size at which the server closed the connection last time, when that was suspiciously early
 * @param finishedAs the path of the finished file, set just before the file moves there
 */
data class PartInfo(
    val address: String, val validator: String? = null, val total: Long = -1, val stored: Long = 0, val lastEnd: Long = -1,
    val finishedAs: String? = null
)

/**
 * The file of a download that is not complete: `unfinished/{episodeId}.part`, with a [PartInfo] in `{episodeId}.info`. It
 * is on the same storage as the podcasts, so the finished file moves there in one step. Plain Java file access, so it can
 * be unit tested.
 */
class PartFile(folder: File, val episodeId: Long) {

    val data = File(folder, "$episodeId.part")
    private val info = File(folder, "$episodeId.info")
    private val nextInfo = File(folder, "$episodeId.info.new")

    fun readInfo(): PartInfo? = try {
        val stored = Properties().apply { info.inputStream().use(::load) }
        PartInfo(
            address = stored.getProperty("address") ?: return null,
            validator = stored.getProperty("validator"),
            total = stored.getProperty("total")?.toLongOrNull() ?: -1,
            stored = stored.getProperty("stored")?.toLongOrNull() ?: 0,
            lastEnd = stored.getProperty("lastEnd")?.toLongOrNull() ?: -1,
            finishedAs = stored.getProperty("finishedAs")
        )
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {   // a damaged file
        null
    }

    /** Replaces the information in one step, so it is never half written. */
    @Throws(IOException::class)
    fun writeInfo(new: PartInfo) {
        val values = Properties().apply {
            put("address", new.address)
            new.validator?.let { put("validator", it) }
            put("total", new.total.toString())
            put("stored", new.stored.toString())
            put("lastEnd", new.lastEnd.toString())
            new.finishedAs?.let { put("finishedAs", it) }
        }
        info.parentFile?.mkdirs()
        FileOutputStream(nextInfo).use {
            values.store(it, null)
            it.fd.sync()
        }
        Files.move(nextInfo.toPath(), info.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    /** Opens the data at [position] for writing, and drops everything after it. */
    @Throws(IOException::class)
    fun openAt(position: Long): RandomAccessFile {
        data.parentFile?.mkdirs()
        return RandomAccessFile(data, "rw").apply { setLength(position); seek(position) }
    }

    /**
     * Moves the complete file to [target]. The information stays until [delete], so the app still knows that the file is
     * complete when it is killed right after this.
     */
    @Throws(IOException::class)
    fun moveTo(target: File) {
        val now = readInfo() ?: throw IOException("Nothing is known about this download")
        target.parentFile?.mkdirs()
        writeInfo(now.copy(finishedAs = target.path))
        Files.move(data.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    /** The complete file, when it moved to its place but the database may not know yet. */
    fun finishedFile(): File? {
        val now = readInfo() ?: return null
        return now.finishedAs?.let(::File)?.takeIf { !data.exists() && it.length() == now.stored && now.stored > 0 }
    }

    fun delete() {
        data.delete()
        info.delete()
        nextInfo.delete()   // left when the app was killed while writing
    }

    val lastChanged: Long get() = maxOf(data.lastModified(), info.lastModified())

    companion object {
        /** Every unfinished download in [folder]. */
        fun all(folder: File): List<PartFile> = folder.list().orEmpty()
            .mapNotNull { it.substringBefore('.').toLongOrNull() }.distinct().map { PartFile(folder, it) }

        fun hash(address: String): String =
            MessageDigest.getInstance("SHA-256").digest(address.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
