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
        for (isPlay in listOf(true, false)) assertTrue(BuildNotes.google(isPlay).startsWith(BuildNotes.DATA))
    }

    /** One text about data, in the app and in the README, which promises nothing for ever except for the F-Droid build. */
    @Test
    fun `the app and the README say the same about data, in the owner's words`() {
        assertEquals(
            "WittrPlayer collects no data about you or what you listen to. It has no tracking, no analytics and no advertising. If that ever " +
                "changes, it will be something you switch on yourself, off by default, announced in the release notes and visible in the source " +
                "code. The F-Droid build will always stay free of it.",
            BuildNotes.DATA
        )
        fun words(text: String) = text.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        assertTrue(BuildNotes.DATA in words(File("../README.md").readText()))
        val rule = "The app has no telemetry, analytics or tracking today. Never add any without the owner's explicit decision, and never to the foss build."
        assertTrue(rule in words(File("../CLAUDE.md").readText()))
        for (file in listOf("README.md", "CLAUDE.md", "CONTRIBUTING.md", "PARITY.md", "WITTRPLAYER_SPEC.md", "MARKETING_RELEASE.md", "TRADEMARKS.md")) {
            val text = words(File("../$file").readText()).lowercase()
            assertFalse("$file still says zero telemetry", "zero telemetry" in text)
            assertFalse("$file still says that the project collects nothing as a rule for ever", "analytics (never" in text)
        }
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
