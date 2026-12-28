package dev.stan.yotsuba.ui.vault

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import dev.stan.yotsuba.domain.model.KeptThread
import dev.stan.yotsuba.domain.model.MediaKind
import dev.stan.yotsuba.domain.model.PostHit.Companion.MARK_END
import dev.stan.yotsuba.domain.model.PostHit.Companion.MARK_START
import dev.stan.yotsuba.domain.model.SavedMedia
import dev.stan.yotsuba.domain.model.VaultFilter
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultContentTest {
    private fun saved(id: String, day: String = "2026-03-10", name: String = id, ext: String = ".jpg", board: String = "g", thread: Long = 100, sound: Boolean = false) =
        SavedMedia(
            id = id, sourceUrl = null, board = board, threadNo = thread, postNo = 4567, subject = "Desk thread",
            filename = name, ext = ext, width = 1, height = 1, sizeBytes = 1, thumbnailUrl = null,
            savedAt = LocalDate.parse(day).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
            durationMs = null, hasAudio = sound, soundUrl = null, spoiler = false, onPhone = true,
            uploadedAt = null, trashedAt = null, error = null,
        )

    private fun content(
        items: List<SavedMedia>,
        query: String = "",
        filter: VaultFilter = VaultFilter(),
        threads: List<KeptThread> = emptyList(),
        threadsOpen: Boolean = false,
    ) = vaultContent(items, threads, filter, query, threadsOpen, hits = emptyList(), zone = ZoneOffset.UTC)

    private fun VaultContent.shape() = cells.map {
        when (it) {
            is VaultCell.Month -> it.name
            is VaultCell.Tile -> it.media.id
        }
    }

    @Test fun `files sit under the month they were saved in`() {
        val items = listOf(saved("c", "2026-04-01"), saved("b", "2026-03-31"), saved("a", "2026-03-01"), saved("z", "2025-03-01"))
        assertEquals(listOf("April 2026", "c", "March 2026", "b", "a", "March 2025", "z"), content(items).shape())
        assertEquals(listOf("c", "b"), content(items, query = "desk", filter = VaultFilter()).shape().take(2))
    }

    @Test fun `every word of a search must be in the name, the thread or the numbers`() {
        val items = listOf(saved("a", name = "Cat photo"), saved("b", name = "dog", board = "an", thread = 200))
        fun find(query: String) = content(items, query).shown.map { it.id }
        assertEquals(listOf("a"), find("cat"))
        assertEquals(listOf("a"), find("PHOTO cat"))
        assertEquals(emptyList<String>(), find("cat dog"))
        assertEquals(listOf("a", "b"), find("desk"))
        assertEquals(listOf("b"), find("/an/"))
        assertEquals(listOf("b"), find("200"))
        assertEquals(listOf("a", "b"), find("4567"))
        assertEquals(listOf("b"), find("dog.jpg"))
    }

    @Test fun `filters narrow by kind, board and thread`() {
        val items = listOf(saved("a"), saved("b", ext = ".webm"), saved("c", ext = ".mp4", sound = true, board = "wsg", thread = 5))
        fun ids(filter: VaultFilter) = content(items, filter = filter).shown.map { it.id }
        assertEquals(listOf("a"), ids(VaultFilter(kind = MediaKind.IMAGES)))
        assertEquals(listOf("b", "c"), ids(VaultFilter(kind = MediaKind.VIDEOS)))
        assertEquals(listOf("c"), ids(VaultFilter(kind = MediaKind.SOUND)))
        assertEquals(listOf("c"), ids(VaultFilter(board = "wsg")))
        assertEquals(listOf("a", "b"), ids(VaultFilter(thread = "g/100")))
        assertEquals(listOf("g", "wsg"), content(items).boards)
    }

    @Test fun `files that only Nextcloud has can be left out`() {
        val here = saved("a")
        val there = saved("b").copy(onPhone = false, uploadedAt = 1)
        assertFalse("with everything here there is nothing to choose", content(listOf(here)).someAway)
        assertTrue(content(listOf(here, there)).someAway)
        assertEquals(listOf("a", "b"), content(listOf(here, there)).shown.map { it.id })
        assertEquals(listOf("a"), content(listOf(here, there), filter = VaultFilter(onPhone = true)).shown.map { it.id })
    }

    @Test fun `the thread list counts its files and searches titles and numbers`() {
        val kept = listOf(KeptThread("g", 100, "Desk thread", 40, 0), KeptThread("a", 7, "Anime", 3, 0))
        fun rows(query: String) = content(listOf(saved("a"), saved("b")), query, threads = kept, threadsOpen = true).threads
        assertEquals(listOf(2, 0), rows("")?.map { it.files })
        assertEquals(listOf("Anime"), rows("anime")?.map { it.thread.title })
        assertEquals(listOf("Desk thread"), rows("/g/100")?.map { it.thread.title })
        assertNull(content(emptyList(), threads = kept).threads)
    }

    @Test fun `the vault is empty only without files and without threads`() {
        assertTrue(content(emptyList()).isEmpty)
        assertFalse(content(listOf(saved("a")), query = "nothing").isEmpty)
        assertFalse(content(emptyList(), threads = listOf(KeptThread("g", 1, "t", 1, 0))).isEmpty)
    }

    @Test fun `the words that matched stand out in a snippet`() {
        val text = marked("a ${MARK_START}think${MARK_END}pad and ${MARK_START}think${MARK_END}", SpanStyle(fontWeight = FontWeight.Bold))
        assertEquals("a thinkpad and think", text.text)
        assertEquals(listOf(2 to 7, 15 to 20), text.spanStyles.filter { it.start < it.end }.map { it.start to it.end })
        assertEquals("plain", marked("plain", SpanStyle()).text)
    }
}
