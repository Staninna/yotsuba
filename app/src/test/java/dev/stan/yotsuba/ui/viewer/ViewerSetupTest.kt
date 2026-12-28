package dev.stan.yotsuba.ui.viewer

import dev.stan.yotsuba.domain.model.MediaAutoplay
import dev.stan.yotsuba.domain.model.NetworkStatus
import dev.stan.yotsuba.domain.model.NetworkStatus.Metered
import dev.stan.yotsuba.domain.model.NetworkStatus.Offline
import dev.stan.yotsuba.domain.model.NetworkStatus.Unmetered
import dev.stan.yotsuba.domain.model.Settings
import dev.stan.yotsuba.domain.model.SwipeLeft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the viewer may fetch by itself on which connection. */
class ViewerSetupTest {

    @Test fun `the pages fetched ahead are the next ones that exist`() {
        assertEquals(listOf(3, 4, 5), precacheWindow(page = 2, count = 3, pageCount = 10).toList())
        assertEquals(listOf(8, 9), precacheWindow(page = 7, count = 3, pageCount = 10).toList())
        assertTrue(precacheWindow(page = 9, count = 3, pageCount = 10).isEmpty())
        assertTrue(precacheWindow(page = 2, count = 0, pageCount = 10).isEmpty())
        assertTrue(precacheWindow(page = 0, count = 3, pageCount = 0).isEmpty())
    }

    @Test fun `fetching ahead follows the connection and data saver`() {
        val settings = Settings(precacheCount = 5)
        fun ahead(settings: Settings) = NetworkStatus.entries.associateWith { viewerSetup(settings, it).precache }
        assertEquals(mapOf(Offline to 0, Metered to 0, Unmetered to 5), ahead(settings))
        assertEquals(mapOf(Offline to 0, Metered to 5, Unmetered to 5), ahead(settings.copy(precacheUnmeteredOnly = false)))
        assertEquals(mapOf(Offline to 0, Metered to 0, Unmetered to 0), ahead(settings.copy(dataSaver = true)))
    }

    @Test fun `videos play by themselves where the setting says so`() {
        fun plays(autoplay: MediaAutoplay) =
            listOf(Unmetered, Metered).map { viewerSetup(Settings(mediaAutoplay = autoplay), it).autoplay }
        assertEquals(listOf(true, true), plays(MediaAutoplay.ALWAYS))
        assertEquals(listOf(true, false), plays(MediaAutoplay.UNMETERED_ONLY))
        assertEquals(listOf(false, false), plays(MediaAutoplay.NEVER))
    }

    @Test fun `a swipe to the left opens the replies unless it is set to go back`() {
        assertEquals(false, viewerSetup(Settings(), Unmetered).behaviour.swipeLeftIsBack)
        assertEquals(true, viewerSetup(Settings(swipeLeft = SwipeLeft.BACK), Unmetered).behaviour.swipeLeftIsBack)
    }

    @Test fun `data saver holds full files back on mobile data only`() {
        val saver = Settings(dataSaver = true)
        assertEquals(listOf(true, false), listOf(Metered, Unmetered).map { viewerSetup(saver, it).holdBack })
        assertEquals(false, viewerSetup(Settings(), Metered).holdBack)
        assertEquals(listOf(false, true), listOf(Metered, Unmetered).map { viewerSetup(Settings(), it).fullPictures })
        assertEquals(false, viewerSetup(saver, Unmetered).fullPictures)
    }
}
