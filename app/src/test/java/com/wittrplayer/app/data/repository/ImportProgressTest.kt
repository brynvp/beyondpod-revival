package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.FeedEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImportProgressTest {

    private fun feed(url: String) = FeedEntity(id = 7, url = url, title = "Show")
    private val old = feed("http://example.com/old")

    @Test
    fun `the summary counts what loaded, moved, was there twice and failed`() {
        val status = ImportStatus().apply {
            start(total = 5)
            add(old, now = feed("https://example.com/old/"), problem = null)   // the same address, written differently
            add(old, now = feed("https://example.com/new"), problem = null)
            add(old, now = null, problem = null)
        }
        assertEquals(false, status.progress.value!!.isFinished)
        status.add(old, now = old, problem = "its address no longer works (error 410)")
        status.add(old, now = old, problem = "there is no internet connection")

        val progress = status.progress.value!!
        assertEquals(true, progress.isFinished)
        assertEquals(listOf(3, 1, 1, 2), listOf(progress.loaded, progress.moved, progress.merged, progress.problems.size))
        assertEquals(
            listOf(
                "Loaded: 3 podcasts.", "Moved: 1 podcast. The new address was saved.",
                "Already in your list under another address: 1 podcast. Each is there once.", "Needs attention: 2 podcasts."
            ), progress.summary
        )
        status.close()
        status.add(old, old, null)
        assertNull(status.progress.value)
    }

    @Test
    fun `an import without trouble says only that`() =
        assertEquals(listOf("Loaded: 1 podcast."), ImportProgress(1).with(old, old, null).summary)
}
