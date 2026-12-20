package mobi.beyondpod.revival.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream

/** Replacing a backup goes wrong in every way that this test can think of, and there is always a complete backup left. */
class SafeBackupFilesTest {

    @get:Rule val temp = TemporaryFolder()

    private val slot = BackupSlot.DAILY

    /** Here, a complete backup is a text that ends with a dot. */
    private fun SafeBackupFiles(folder: BackupFolder) = SafeBackupFiles(folder, temp.root) { file ->
        if (!file.readText().endsWith(".")) throw BackupException("This backup is damaged")
    }

    private fun source(text: String) = temp.newFile().apply { writeText(text) }

    private enum class Problem(val goesOn: Boolean, val isDone: Boolean) {
        /** The step gives an error. */
        FAILS(goesOn = true, isDone = false),
        /** The step gives an error, but it did work. */
        SAYS_IT_FAILS(goesOn = true, isDone = true),
        /** The app ends during the step: everything after it fails too. */
        APP_ENDS_DURING(goesOn = false, isDone = false),
        APP_ENDS_AFTER(goesOn = false, isDone = true)
    }

    /** Like a cloud folder, it can hold two files with the same name. Step number [problemAt] gives [problem]. */
    private class FakeFolder(private val canRename: Boolean = true) : BackupFolder {
        class Entry(var name: String, var text: String, val time: Long)

        val files = linkedMapOf<String, Entry>()
        var storesOnlyHalf = false
        var problem: Problem? = null
        var problemAt = -1
        var steps = 0
        private var clock = 0L

        private fun <T> step(half: () -> Unit = {}, work: () -> T): T {
            val problem = problem
            val now = steps++
            if (problem == null || now < problemAt || (now > problemAt && problem.goesOn)) return work()
            if (now == problemAt) if (problem.isDone) work() else if (!problem.goesOn) half()
            throw IOException("step $now")
        }

        fun add(name: String, text: String) = BackupFolder.Item("${clock++}", name, clock).also { files[it.id] = Entry(name, text, it.modified) }

        override fun list() = step { files.map { (id, file) -> BackupFolder.Item(id, file.name, file.time) } }

        override fun store(name: String, content: File): BackupFolder.Item {
            val text = content.readText()
            val half = text.take(text.length / 2)
            return step(half = { add(name, half) }) { add(name, if (storesOnlyHalf) half else text) }
        }

        override fun read(item: BackupFolder.Item): InputStream = step { files.getValue(item.id).text.byteInputStream() }

        override fun rename(item: BackupFolder.Item, name: String) {
            if (!canRename) throw UnsupportedOperationException()
            step { files.getValue(item.id).name = name }
        }

        override fun delete(item: BackupFolder.Item) = step { files.remove(item.id); Unit }

        fun works() {
            problem = null
            storesOnlyHalf = false
        }
    }

    private fun FakeFolder.current(): String? = SafeBackupFiles(this).let { safe -> safe.find(slot)?.let { safe.read(it).reader().readText() } }

    private fun FakeFolder.contents() = files.values.map { it.name to it.text }

    @Test
    fun `a new backup replaces the old one`() {
        val folder = FakeFolder()
        SafeBackupFiles(folder).replace(slot, source("one."))
        SafeBackupFiles(folder).replace(BackupSlot.WEEKLY, source("week."))
        SafeBackupFiles(folder).replace(slot, source("two."))
        assertEquals(setOf(slot.fileName to "two.", BackupSlot.WEEKLY.fileName to "week."), folder.contents().toSet())
    }

    @Test
    fun `whatever step goes wrong, a complete backup is left and the next one works`() {
        var tried = 0
        for (canRename in listOf(true, false)) for (problem in Problem.entries) {
            var step = 0
            while (true) {
                val folder = FakeFolder(canRename)
                folder.add(slot.fileName, "old.")
                folder.problem = problem
                folder.problemAt = step
                val result = runCatching { SafeBackupFiles(folder).replace(slot, source("new.")) }
                if (folder.steps <= step) break   // the whole replacement went by without reaching this step
                val case = "$problem at step $step, rename: $canRename, files: ${folder.contents()}"
                tried++

                folder.works()
                val left = folder.current()
                assertTrue(case, left == "old." || left == "new.")
                if (result.isSuccess) assertEquals(case, "new.", left)

                SafeBackupFiles(folder).settle(slot)
                assertEquals(case, left, folder.current())
                assertEquals(case, listOf(slot.fileName to left), folder.contents())

                SafeBackupFiles(folder).replace(slot, source("next."))
                assertEquals(case, listOf(slot.fileName to "next."), folder.contents())
                step++
            }
        }
        assertTrue("only $tried", tried > 50)
    }

    @Test
    fun `a first backup that fails leaves nothing that looks like a backup`() {
        val folder = FakeFolder()
        folder.problem = Problem.APP_ENDS_DURING
        folder.problemAt = 1   // while it stores the file
        assertThrows(IOException::class.java) { SafeBackupFiles(folder).replace(slot, source("new.")) }
        folder.works()
        assertEquals(1, folder.files.size)
        assertNull(folder.current())
        SafeBackupFiles(folder).settle(slot)
        assertEquals(0, folder.files.size)
    }

    @Test
    fun `a file that arrives incomplete without an error does not replace the old one`() {
        val folder = FakeFolder()
        folder.add(slot.fileName, "old.")
        folder.storesOnlyHalf = true
        assertThrows(IOException::class.java) { SafeBackupFiles(folder).replace(slot, source("new.")) }
        assertEquals(listOf(slot.fileName to "old."), folder.contents())
    }

    @Test
    fun `a damaged source is refused before the folder is touched`() {
        val folder = FakeFolder()
        folder.add(slot.fileName, "old.")
        assertThrows(BackupException::class.java) { SafeBackupFiles(folder).replace(slot, source("damaged")) }
        assertEquals(0, folder.steps)
        assertEquals("old.", folder.current())
    }

    @Test
    fun `a file that cannot be read right now is not thrown away`() {
        val folder = FakeFolder()
        folder.add(slot.newFileName, "complete.")
        folder.problem = Problem.FAILS
        folder.problemAt = 1   // listing works, reading does not
        runCatching { SafeBackupFiles(folder).settle(slot) }
        folder.works()
        assertEquals("complete.", folder.current())
    }

    @Test
    fun `an ordinary folder works the same way`() {
        val place = File(temp.root, "backups")
        val safe = SafeBackupFiles(FileFolder(place))
        assertNull(safe.find(slot))
        safe.replace(slot, source("one."))
        safe.replace(slot, source("two."))
        assertNotNull(safe.find(slot))
        assertEquals(listOf(slot.fileName), place.list()!!.toList())
        assertEquals("two.", File(place, slot.fileName).readText())
        assertEquals(emptyList<String>(), temp.root.list()!!.filter { it.startsWith("check") })
    }
}
