package dev.stan.yotsuba.ui.thread

import dev.stan.yotsuba.domain.model.Settings
import dev.stan.yotsuba.file
import org.junit.Assert.assertEquals
import org.junit.Test

/** With [Settings.inlineImageExpansion] on, a still picture expands in the post; everything else goes to the viewer. */
class ThumbnailTapTest {
    private val media = file(101)
    private val on = Settings(inlineImageExpansion = true)

    @Test fun `setting off keeps the viewer`() {
        assertEquals(ThumbnailTap.OPEN_VIEWER, thumbnailTap(media, 101, Session(), Settings()))
    }

    @Test fun `setting on expands a still image and collapses it again`() {
        assertEquals(ThumbnailTap.EXPAND, thumbnailTap(media, 101, Session(), on))
        val expanded = Session(expandedImages = setOf(101))
        assertEquals(ThumbnailTap.COLLAPSE, thumbnailTap(media, 101, expanded, on))
        // Turning the setting off mid-thread must not leave a post stuck open.
        assertEquals(ThumbnailTap.COLLAPSE, thumbnailTap(media, 101, expanded, Settings()))
    }

    @Test fun `videos, gifs and sound posts still open the viewer`() {
        val others = listOf(".webm", ".mp4", ".gif").map { file(101, ext = it) } + media.copy(soundUrl = "https://example.com/a.mp3")
        others.forEach { assertEquals(ThumbnailTap.OPEN_VIEWER, thumbnailTap(it, 101, Session(), on)) }
    }

    @Test fun `a spoiler reveals first, then expands`() {
        val spoilered = media.copy(spoiler = true)
        assertEquals(ThumbnailTap.REVEAL_SPOILER, thumbnailTap(spoilered, 101, Session(), on))
        assertEquals(ThumbnailTap.EXPAND, thumbnailTap(spoilered, 101, Session(revealedImages = setOf(101)), on))
        assertEquals(ThumbnailTap.EXPAND, thumbnailTap(spoilered, 101, Session(), on.copy(revealAllSpoilers = true)))
    }
}
