package com.wittrplayer.app.service.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Play <podcast or episode>" in a car: which name of the library a request means, and when it means none. */
class CarSearchTest {

    private val podcasts = listOf("Kermode & Mayo's Take", "The Rest Is History", "History Extra", "In Our Time", "Desert Island Discs")

    private fun best(query: String) = CarSearch.best(podcasts, query) { it }

    @Test
    fun `a name is found however it is spoken`() {
        assertEquals("Kermode & Mayo's Take", best("kermode and mayo's take"))
        assertEquals("Kermode & Mayo's Take", best("Kermode and Mayo"))
        assertEquals("In Our Time", best("in our time podcast"))
        assertEquals("Desert Island Discs", best("the desert island discs"))
        assertEquals("The Rest Is History", best("play the rest is history"))
    }

    @Test
    fun `the closest name wins, and of equals the first`() {
        assertEquals("History Extra", best("history extra"))
        assertEquals("The Rest Is History", best("rest is history"))
        // Both have the word; the one that starts with it is closer
        assertEquals("History Extra", best("history"))
    }

    @Test
    fun `a request that names nothing in the library finds nothing`() {
        assertNull(best("the daily"))
        assertNull(best("history of rome"))   // a word is missing in every name
        assertNull(best(""))
        assertNull(best("   "))
    }

    @Test
    fun `words are compared whole, without punctuation or capitals`() {
        assertEquals("kermode and mayo s take", CarSearch.normalise("Kermode & Mayo's Take!"))
        assertEquals(0, CarSearch.score("In Our Time", "tim"))
        assertTrue(CarSearch.score("S14 Ep164: Pogmanay", "pogmanay") > 0)
        assertEquals(4, CarSearch.score("Crying", "crying"))
    }

    @Test
    fun `the database is asked for the longest word that matters`() {
        assertEquals("pogmanay", CarSearch.keyWord("play the episode pogmanay"))
        assertEquals("the", CarSearch.keyWord("the"))   // nothing else to go by
        assertNull(CarSearch.keyWord("?!"))
    }

    @Test
    fun `the ID of an entry that plays says which list it stands in`() {
        val id = CarLibrary.PlayId(CarLibrary.PlayId.FEED, 12, 7)
        assertEquals("play/feed/12/7", id.toString())
        assertEquals(id, CarLibrary.PlayId.parse("play/feed/12/7"))
        assertEquals(CarLibrary.PlayId(CarLibrary.PlayId.MY, 5), CarLibrary.PlayId.parse("play/my/5/0"))
        for (other in listOf("root", "feed/12", "play/feed/x/7", "play/other/1/2", "play/feed/12", "")) assertNull(other, CarLibrary.PlayId.parse(other))
    }
}
