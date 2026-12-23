package com.wittrplayer.app.data.backup

import java.io.File
import java.io.IOException
import java.io.InputStream

/** A folder that can hold backups. Files are known by [Item.id], because not every place keeps names unique. */
interface BackupFolder {
    class Item(val id: String, val name: String, val modified: Long)

    /** The files that this app may read and replace. */
    @Throws(IOException::class)
    fun list(): List<Item>

    /** Copies [content] to a new file. When that fails, nothing stays behind. */
    @Throws(IOException::class)
    fun store(name: String, content: File): Item

    @Throws(IOException::class)
    fun read(item: Item): InputStream

    @Throws(IOException::class)
    fun rename(item: Item, name: String)

    @Throws(IOException::class)
    fun delete(item: Item)
}

/**
 * Replaces the automatic backups in [folder] without ever losing the last good one. The new backup gets its own file. Only
 * when that has been read back and is right, the old one goes and the new one gets its name. Whatever goes wrong before,
 * the old one stays. When the app ends between those two steps, the new file is complete, and [settle] finds it.
 *
 * @param check throws when a file is not a complete backup
 * @param tempDir for a copy of a file that has to be checked
 */
class SafeBackupFiles(private val folder: BackupFolder, private val tempDir: File, private val check: (File) -> Unit) {

    /** The current backup of [slot], or null. */
    fun find(slot: BackupSlot): BackupFolder.Item? = synchronized(LOCK) {
        best(slot, folder.list())
    }

    fun read(item: BackupFolder.Item): InputStream = folder.read(item)

    fun delete(item: BackupFolder.Item) = synchronized(LOCK) { folder.delete(item) }

    /** Makes [source] the backup of [slot]. Throws when that fails, and then the previous backup is still there. */
    fun replace(slot: BackupSlot, source: File): Unit = synchronized(LOCK) {
        check(source)
        settle(slot)
        val new = folder.store(slot.newFileName, source)
        val old = try {
            if (!isSame(new, source)) throw IOException("The new backup is not complete")
            folder.list().filter { it.name == slot.fileName }
        } catch (e: Exception) {
            discard(new)
            throw e
        }
        try {
            old.forEach(folder::delete)
        } catch (e: Exception) {
            // Keep the new one when the old one is gone after all
            if (runCatching { folder.list().newest(slot.fileName) }.getOrNull() != null) discard(new)
            throw e
        }
        giveName(new, slot, source)
    }

    /** Finishes or removes what an earlier [replace] of [slot] left behind when the app ended halfway. */
    fun settle(slot: BackupSlot): Unit = synchronized(LOCK) {
        val items = folder.list()
        val unfinished = items.filter { it.name == slot.newFileName }
        if (unfinished.isEmpty()) return
        val best = best(slot, items)
        unfinished.filter { it !== best }.forEach { discard(it) }
        if (best != null && best in unfinished) {
            items.filter { it.name == slot.fileName }.forEach(folder::delete)   // an incomplete one
            withCopy(best) { giveName(best, slot, it) }
        }
    }

    /** Normally the file with the right name. With an unfinished one next to it, either of them can be incomplete. */
    private fun best(slot: BackupSlot, items: List<BackupFolder.Item>): BackupFolder.Item? {
        val named = items.filter { it.name == slot.fileName }.sortedByDescending { it.modified }
        val unfinished = items.filter { it.name == slot.newFileName }.sortedByDescending { it.modified }
        return if (unfinished.isEmpty()) named.firstOrNull() else (named + unfinished).firstOrNull { isComplete(it) }
    }

    /** Some places cannot rename a file. Then a second copy gets the name, and [item] stays until that one is right. */
    private fun giveName(item: BackupFolder.Item, slot: BackupSlot, content: File) {
        try {
            folder.rename(item, slot.fileName)
        } catch (e: Exception) {
            if (folder.list().newest(slot.fileName) != null) return   // it did work
            val copy = folder.store(slot.fileName, content)
            if (!isSame(copy, content)) {
                discard(copy)
                throw IOException("The new backup could not get its name", e)
            }
            discard(item)
        }
    }

    private fun List<BackupFolder.Item>.newest(name: String) = filter { it.name == name }.maxByOrNull { it.modified }

    private fun isSame(item: BackupFolder.Item, file: File): Boolean =
        folder.read(item).buffered().use { a -> file.inputStream().buffered().use { b -> sameBytes(a, b) } }

    private fun sameBytes(a: InputStream, b: InputStream): Boolean {
        while (true) {
            val byte = a.read()
            if (byte != b.read()) return false
            if (byte == -1) return true
        }
    }

    /** Throws when the file cannot be read now, because that says nothing about the file. */
    private fun isComplete(item: BackupFolder.Item): Boolean = withCopy(item) { copy -> runCatching { check(copy) }.isSuccess }

    private fun <T> withCopy(item: BackupFolder.Item, block: (File) -> T): T {
        val copy = File.createTempFile("check", ".tmp", tempDir)
        try {
            folder.read(item).use { input -> copy.outputStream().use { input.copyTo(it) } }
            return block(copy)
        } finally {
            copy.delete()
        }
    }

    private fun discard(item: BackupFolder.Item) {
        runCatching { folder.delete(item) }   // the next settle tries again
    }

    private companion object {
        /** Shared: the backup before an update is stored while the database opens, perhaps during another backup. */
        val LOCK = Any()
    }
}
