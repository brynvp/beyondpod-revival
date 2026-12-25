package com.wittrplayer.app.ui.screens.addfeed

import com.wittrplayer.app.data.repository.CategoryRepository
import com.wittrplayer.app.data.repository.SubscribeLinkOpener
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * A link that another app or a web page hands over is shown first and fetched only after a tap. Otherwise any app or page
 * could make the phone ask an address, also one on the home network.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OutsideLinkTest {

    private val opener = mockk<SubscribeLinkOpener> { coEvery { preview(any()) } returns Result.failure(IllegalStateException("not in this test")) }
    private val categories = mockk<CategoryRepository>(relaxed = true) { every { getAllCategories() } returns flowOf(emptyList()) }

    @Before
    fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun reset() = Dispatchers.resetMain()

    private fun screen() = AddFeedViewModel(mockk(relaxed = true), opener, categories, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true))

    @Test
    fun `a link from outside is shown with its server, and nothing is fetched`() {
        val screen = screen()
        screen.openLink(" feed://192.168.1.1/admin/feed.xml?key=SECRET ")
        assertEquals("feed://192.168.1.1/admin/feed.xml?key=SECRET", screen.urlInput)
        assertEquals("192.168.1.1", screen.outsideLinkTarget)
        assertEquals(AddFeedUiState.Idle, screen.uiState.value)
        coVerify(exactly = 0) { opener.preview(any()) }
    }

    @Test
    fun `the tap on Fetch Preview loads it`() {
        val screen = screen()
        screen.openLink("https://example.com/feed.xml")
        screen.fetchPreview()
        coVerify(exactly = 1) { opener.preview("https://example.com/feed.xml") }
        assertNull(screen.outsideLinkTarget)
    }

    @Test
    fun `what the user types is their own`() {
        val screen = screen()
        screen.openLink("https://example.com/feed.xml")
        screen.onUrlChange("https://example.org/other.xml")
        assertNull(screen.outsideLinkTarget)
    }

    @Test
    fun `only the name of the server is shown, never the address`() {
        assertEquals("example.com", targetOf("https://user:pw@example.com/private/feed?token=abc"))
        assertEquals("Apple Podcasts", targetOf("https://podcasts.apple.com/us/podcast/a-show/id123456"))
        assertEquals("an address the app cannot read", targetOf("no link here"))
    }
}
