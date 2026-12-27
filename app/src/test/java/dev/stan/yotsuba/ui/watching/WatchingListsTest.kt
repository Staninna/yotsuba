package dev.stan.yotsuba.ui.watching

import dev.stan.yotsuba.domain.model.Bookmark
import dev.stan.yotsuba.domain.model.BookmarkSortOrder
import dev.stan.yotsuba.domain.model.BookmarkState
import dev.stan.yotsuba.domain.model.HistoryEntry
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchingListsTest {
    private fun watched(no: Long, unread: Int = 0, activity: Long? = null, pinned: Boolean = false) = Bookmark(
        board = "g", threadNo = no, subject = null, opExcerpt = "e", thumbnailUrl = null,
        replyCount = 0, imageCount = 0, bookmarkedAt = no, lastCheckedAt = null, state = BookmarkState.ALIVE,
        readUpTo = 0, postNos = List(unread) { it + 1L }, pinned = pinned, lastActivityAt = activity,
    )

    @Test fun `pinned threads lead, then the chosen order applies`() {
        val threads = listOf(watched(1, unread = 1, activity = 30), watched(2, unread = 5, activity = 10), watched(3, activity = 40), watched(4, pinned = true))
        fun order(sort: BookmarkSortOrder) = sortWatched(threads, sort).map { it.threadNo }
        assertEquals(listOf(4L, 2L, 1L, 3L), order(BookmarkSortOrder.UNREAD_FIRST))
        assertEquals(listOf(4L, 3L, 1L, 2L), order(BookmarkSortOrder.LAST_ACTIVITY))
        assertEquals(listOf(4L, 3L, 2L, 1L), order(BookmarkSortOrder.BOOKMARKED))
    }

    @Test fun `unread counts the posts past the read mark, once there is one`() {
        val thread = watched(1).copy(postNos = listOf(10, 20, 30))
        assertEquals(2, thread.copy(readUpTo = 10).unread)
        assertEquals(0, thread.copy(readUpTo = 30).unread)
        assertEquals(0, thread.copy(readUpTo = null).unread)
    }

    private val amsterdam = ZoneId.of("Europe/Amsterdam")
    private val today = LocalDate.of(2026, 3, 30)

    private fun visit(day: LocalDate, hour: Int = 0) = HistoryEntry(
        board = "g", threadNo = day.toEpochDay(), subject = "Rust thread", opExcerpt = "", thumbnailUrl = null,
        viewedAt = day.atTime(hour, 0).atZone(amsterdam).toInstant().toEpochMilli(), lastScrollPostNo = null,
    )

    @Test fun `history groups by calendar day, also across a clock change`() {
        // The clocks went forward on the 29th, so yesterday had 23 hours.
        val expected = mapOf(
            today to HistoryBucket.TODAY,
            today.minusDays(1) to HistoryBucket.YESTERDAY,
            today.minusDays(2) to HistoryBucket.THIS_WEEK,
            today.minusDays(6) to HistoryBucket.THIS_WEEK,
            today.minusDays(7) to HistoryBucket.OLDER,
        )
        expected.forEach { (day, bucket) ->
            for (hour in listOf(0, 23)) {
                assertEquals("$day at $hour", bucket, groupHistory(listOf(visit(day, hour)), today, amsterdam).single().first)
            }
        }
        val all = groupHistory(expected.keys.map { visit(it) }, today, amsterdam)
        assertEquals(HistoryBucket.entries.toList(), all.map { it.first })
        assertEquals(2, all[2].second.size)
    }

    @Test fun `a history search looks at titles and boards`() {
        val visit = visit(today)
        assertTrue(listOf("", " ", "rust", "g", "/g/").all { visit.matches(it) })
        assertFalse(listOf("anime", "/a/", "/").any { visit.matches(it) })
    }
}
