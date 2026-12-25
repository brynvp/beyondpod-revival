package com.wittrplayer.app.ui.frame

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Closing a screen that was opened from a panel leads back to that panel, open. */
class PanelReturnTest {

    private val home = "my-episodes"

    private fun started() = PanelReturn().also { assertNull(it.onScreen(home, null, null)) }

    @Test
    fun aScreenFromAPanel_closesThePanel_andBackOpensItAgain() {
        for (panel in Panel.entries) {
            val back = started()
            assertNull("the panel closes for the screen", back.onScreen("a", home, panel))
            assertEquals(panel, back.onScreen(home, null, null))
        }
    }

    @Test
    fun aScreenThatNoPanelOpened_leadsBackWithoutAPanel() {
        val back = started()
        assertNull(back.onScreen("a", home, null))
        assertNull(back.onScreen(home, null, null))
    }

    @Test
    fun whatWasOpenedOnTheScreenOfAPanel_leadsBackToThatScreenFirst() {
        val back = started()
        back.onScreen("manage", home, Panel.PODCASTS)
        assertNull(back.onScreen("podcast", "manage", null))
        assertNull("Manage feeds itself has no panel open", back.onScreen("manage", home, null))
        assertEquals(Panel.PODCASTS, back.onScreen(home, null, null))
    }

    @Test
    fun aSecondScreenFromAPanel_takesThePlaceOfTheFirst() {
        val back = started()
        back.onScreen("settings", home, Panel.PODCASTS)
        // The panel was opened on Settings, and Downloads chosen in the other one
        assertNull(back.onScreen("downloads", home, Panel.UP_NEXT))
        assertEquals(Panel.UP_NEXT, back.onScreen(home, null, null))
    }

    @Test
    fun theSameScreenAgain_keepsWhatIsOpen() {
        val back = started()
        assertEquals("after rotating the phone", Panel.UP_NEXT, back.onScreen(home, null, Panel.UP_NEXT))
    }

    @Test
    fun aPanelIsShownOnce_notAtEveryReturn() {
        val back = started()
        back.onScreen("a", home, Panel.PODCASTS)
        assertEquals(Panel.PODCASTS, back.onScreen(home, null, null))
        assertNull(back.onScreen("b", home, null))
        assertNull(back.onScreen(home, null, null))
    }

    @Test
    fun itSurvivesBeingSaved() {
        val back = started()
        back.onScreen("a", home, Panel.UP_NEXT)
        val saved = with(PanelReturn.Saver) { androidx.compose.runtime.saveable.SaverScope { true }.save(back) }!!
        val restored = PanelReturn.Saver.restore(saved)!!
        assertEquals(Panel.UP_NEXT, restored.onScreen(home, null, null))
    }
}
