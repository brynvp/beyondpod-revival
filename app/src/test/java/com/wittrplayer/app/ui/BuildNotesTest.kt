package com.wittrplayer.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What the two builds say and do about backups and about Google (the owner's decisions of 2026-12-25). */
class BuildNotesTest {

    @Test
    fun `the Backup screen says plainly that backups hold the keys of private podcasts, in both builds`() {
        for (isPlay in listOf(true, false)) {
            assertTrue(BuildNotes.backups(isPlay).startsWith("Backups contain the addresses of your private podcasts, including their keys."))
        }
        assertTrue("Android's own backup" in BuildNotes.backups(isPlay = true) && "contains them too" in BuildNotes.backups(isPlay = true))
        assertTrue("takes no part in Android's own backup" in BuildNotes.backups(isPlay = false))
    }

    @Test
    fun `About says that Cast logs on its own in play, and that foss has no code of Google`() {
        assertTrue("Google's Cast library, which does its own logging" in BuildNotes.google(isPlay = true))
        assertTrue("contains no code of Google" in BuildNotes.google(isPlay = false))
        assertFalse("Cast library" in BuildNotes.google(isPlay = false))
        for (isPlay in listOf(true, false)) assertTrue(BuildNotes.google(isPlay).startsWith("WittrPlayer collects nothing"))
    }

    private fun included(file: String, section: String?): List<String> {
        val text = File(file).readText()
        val part = if (section == null) text else text.substringAfter("<$section>").substringBefore("</$section>")
        return Regex("<include[^>]*path=\"([^\"]+)\"").findAll(part.replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")).map { it.groupValues[1] }.toList()
    }

    /** Only what is listed is included, so one name that no file has means that nothing goes. */
    @Test
    fun `the foss build sends nothing to Android's cloud backup, and still moves to a new phone`() {
        val nothing = listOf("nothing-goes-to-the-cloud")
        assertEquals(nothing, included("src/foss/res/xml/data_extraction_rules.xml", "cloud-backup"))
        assertEquals(listOf("wittrplayer.db", "wittrplayer.db-wal", "datastore/"), included("src/foss/res/xml/data_extraction_rules.xml", "device-transfer"))
        assertEquals(nothing, included("src/foss/res/xml/backup_rules.xml", null))
    }

    @Test
    fun `the play build keeps Android's backup of the database and the settings`() {
        val all = listOf("wittrplayer.db", "wittrplayer.db-wal", "datastore/")
        assertEquals(all, included("src/main/res/xml/data_extraction_rules.xml", "cloud-backup"))
        assertEquals(all, included("src/main/res/xml/backup_rules.xml", null))
        assertFalse(File("src/play/res/xml/backup_rules.xml").exists())
    }
}
