package com.wittrplayer.app.data.backup

import java.nio.file.StandardCopyOption
import java.nio.file.Files
import android.content.Context
import java.io.File
import java.io.IOException

/**
 * The safety backup from before the last restore, and the downloads that restore left without an episode. For a week the
 * user can go back to it, with those downloads. After that, both are deleted.
 */
class RestoreUndo(private val folder: File, private val now: () -> Long = System::currentTimeMillis) {

    constructor(context: Context) : this(File(context.filesDir, "restore_undo"))

    val backup = File(folder, "before_restore.${BackupFile.EXTENSION}")
    private val next = File(folder, "next.tmp")
    private val leftBehindList = File(folder, "left_behind.txt")

    val isPossible: Boolean get() = backup.isFile && now() - backup.lastModified() < DAYS * 86_400_000L

    /** Where to write the safety backup of a restore that starts now. The current one stays until [accept]. */
    @Throws(IOException::class)
    fun prepare(): File {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cannot create the folder for the safety backup")
        return next
    }

    fun leftBehind(): List<String> =
        if (leftBehindList.isFile) leftBehindList.readLines().filter { it.isNotBlank() } else emptyList()

    /** The restore worked: from now on it can be undone. [leftBehind] are the downloads that no episode has any more. */
    @Throws(IOException::class)
    fun accept(leftBehind: List<String>) {
        // The safety backup first, in one step: when the phone is full, the list below fails, and then the copy of what the
        // restore replaced must be there all the same
        try {
            Files.move(next.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: IOException) {
            if (backup.exists() && !backup.delete() || !next.renameTo(backup)) throw IOException("Cannot store the safety backup", e)
        }
        backup.setLastModified(now())
        // Added to the files that an earlier restore left behind, so a list that cannot be written loses none of them
        val tmp = File(folder, "left_behind.tmp")
        tmp.writeText(leftBehind.joinToString("\n"))
        Files.move(tmp.toPath(), leftBehindList.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    /** Forgets what was written since [prepare]. Does nothing after [accept]. */
    fun discardPrepared() {
        next.delete()
    }

    /** After a week, deletes the safety backup, and the files left behind that are not [inUse] and that [mayDelete] allows. */
    fun expire(inUse: Set<String>, mayDelete: (String) -> Boolean) {
        if (isPossible) return
        leftBehind().filter { it !in inUse && mayDelete(it) }.forEach { File(it).delete() }
        leftBehindList.delete()
        backup.delete()
    }

    companion object {
        const val DAYS = 7
    }
}
