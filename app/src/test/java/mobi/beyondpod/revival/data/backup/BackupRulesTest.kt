package mobi.beyondpod.revival.data.backup

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.preferencesOf
import mobi.beyondpod.revival.data.settings.AppSettings
import mobi.beyondpod.revival.data.settings.NotificationSetting
import mobi.beyondpod.revival.data.settings.autoBackupCopies
import mobi.beyondpod.revival.data.settings.autoBackupDays
import mobi.beyondpod.revival.data.settings.isAutoBackupOn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime

/** The parts of a backup that need no device: file names, the list of settings, and undoing a restore. */
class BackupRulesTest {

    @get:Rule val temp = TemporaryFolder()

    private val day = 86_400_000L
    private var now = 100 * day

    @Test
    fun `only automatic backups are removed, the oldest first`() {
        fun auto(dayOfMonth: Int) = BackupFile.automaticName(LocalDateTime.of(2026, 12, dayOfMonth, 8, 5, 0))
        val byHand = BackupFile.name(LocalDateTime.of(2026, 1, 1, 0, 0))
        val names = listOf(auto(3), byHand, "holiday.jpg", auto(1), auto(2), "copy of ${auto(1)}", auto(10))
        assertEquals(listOf(auto(2), auto(1)), BackupFile.tooMany(names, keep = 2))
        assertEquals(emptyList<String>(), BackupFile.tooMany(names, keep = 5))
        assertEquals("the newest one always stays", listOf(auto(3), auto(2), auto(1)), BackupFile.tooMany(names, keep = 0))
        assertEquals("${BackupFile.APP_NAME}_auto_20261203_080500.${BackupFile.EXTENSION}", auto(3))
    }

    @Test
    fun `every setting is in a backup or belongs to this phone`() {
        val all = AppSettings::class.java.methods
            .filter { it.returnType == Preferences.Key::class.java && it.parameterCount == 0 }
            .map { (it.invoke(AppSettings) as Preferences.Key<*>).name } + NotificationSetting.entries.map { it.key.name }
        val known = with(SettingsBackup) { INTS + FLOATS + STRINGS + BOOLEANS + THIS_DEVICE_ONLY }.map { it.name }
        assertTrue(all.size > 20)
        assertEquals(all.sorted(), known.sorted())
    }

    @Test
    fun `automatic backups are weekly, keep five copies and need a folder`() {
        val switchedOn = preferencesOf(AppSettings.AUTO_BACKUP_ENABLED to true)
        assertFalse(switchedOn.isAutoBackupOn)
        assertTrue(preferencesOf(AppSettings.AUTO_BACKUP_ENABLED to true, AppSettings.AUTO_BACKUP_FOLDER to "content://x").isAutoBackupOn)
        assertFalse(preferencesOf(AppSettings.AUTO_BACKUP_FOLDER to "content://x").isAutoBackupOn)
        assertEquals(7 to 5, switchedOn.autoBackupDays to switchedOn.autoBackupCopies)
    }

    private fun undo() = RestoreUndo(File(temp.root, "undo")) { now }

    @Test
    fun `a restore that fails keeps the safety backup of the one before`() {
        undo().prepare().writeText("first")
        undo().accept(emptyList())
        undo().prepare().writeText("second")
        undo().discardPrepared()
        assertEquals("first", undo().backup.readText())
        undo().prepare().writeText("third")
        undo().accept(emptyList())
        assertEquals("third", undo().backup.readText())
    }

    @Test
    fun `after a week the safety backup and the unused files go, and nothing else`() {
        val files = listOf("unused", "in use", "elsewhere").map { temp.newFile(it) }
        val (unused, inUse, elsewhere) = files
        undo().prepare().writeText("backup")
        undo().accept(files.map { it.path })
        fun expire() = undo().expire(setOf(inUse.path), mayDelete = { it != elsewhere.path })

        now += 6 * day
        expire()
        assertTrue(undo().isPossible)
        assertTrue(files.all { it.exists() })

        now += 2 * day
        expire()
        assertFalse(undo().isPossible)
        assertEquals(listOf(false, true, true), listOf(unused, inUse, elsewhere).map { it.exists() })
        assertEquals(emptyList<String>(), undo().leftBehind())
    }
}
