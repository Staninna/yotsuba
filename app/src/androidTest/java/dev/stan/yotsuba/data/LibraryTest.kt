package dev.stan.yotsuba.data

import dev.stan.yotsuba.FakeWeb.Companion.post
import dev.stan.yotsuba.FakeWeb.Companion.threadUrl
import dev.stan.yotsuba.Phone
import dev.stan.yotsuba.domain.model.Bookmark
import dev.stan.yotsuba.domain.model.BookmarkState
import dev.stan.yotsuba.domain.model.HistoryRetention
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Watching, reading marks and history, against a real database. */
class LibraryTest {
    private val phone = Phone()
    private val web = phone.web
    private val library = phone.library

    @After fun tearDown() = phone.close()

    private suspend fun mark(no: Long = 100): Bookmark = library.watched("g", no).first()!!

    /** Thread 100 on /g/ with replies up to [last], in the catalog and by itself. */
    private fun post(last: Long, files: Set<Long> = emptySet()) {
        val replies = (101..last).map { post(it, op = 100, file = "f$it".takeIf { _ -> it in files }) }
        web.thread("g", post(100, subject = "Thread"), *replies.toTypedArray())
        web.catalog("g", post(100, subject = "Thread").copy(replies = replies.size, images = files.size, last_modified = last))
    }

    @Test fun aRefreshCountsWhatCameAfterTheLastPostThatWasRead() = runBlocking {
        post(last = 103)
        library.watch(phone.read("g", 100))
        assertEquals("never opened, so nothing is unread", 0, mark().unread)
        library.markSeen("g", 100, 102)
        assertEquals(1, mark().unread)

        post(last = 106)
        val summary = library.refreshAll()
        assertEquals(4, mark().unread)
        assertEquals(3, summary.newUnread)
        assertEquals(100L, summary.onlyThread?.threadNo)
        assertEquals("nothing new the second time", 0, library.refreshAll().newUnread)
    }

    @Test fun theReadMarkNeverGoesBack() = runBlocking {
        post(last = 103)
        library.watch(phone.read("g", 100))
        library.markSeen("g", 100, 103)
        library.markSeen("g", 100, 101)
        assertEquals(103L, mark().readUpTo)
    }

    @Test fun aThreadWhoseReplyCountStoodStillIsNotFetched() = runBlocking {
        post(last = 103)
        library.watch(phone.read("g", 100))
        web.asked.clear()
        library.refreshAll()
        assertFalse(threadUrl("g", 100) in web.asked)
    }

    @Test fun aThreadThatFellOffTheCatalogIsArchivedAndThenGone() = runBlocking {
        post(last = 103)
        library.watch(phone.read("g", 100))
        web.catalog("g")
        library.refreshAll()
        assertEquals(BookmarkState.ARCHIVED, mark().state)

        library.rewatch(mark().copy(state = BookmarkState.ALIVE))
        web.pruned("g", 100)
        library.refreshAll()
        assertEquals(BookmarkState.DEAD, mark().state)
        // Its text is still there to read.
        assertEquals(4, phone.archive.get("g", 100)?.posts?.size)
        library.unwatchDead()
        assertEquals(emptyList<Bookmark>(), library.watched.first())
    }

    @Test fun aBoardThatDoesNotAnswerChangesNothing() = runBlocking {
        post(last = 103)
        library.watch(phone.read("g", 100))
        val before = mark()
        web.offline = true
        assertEquals(0, library.refreshAll().newUnread)
        assertEquals(before, mark())
    }

    @Test fun whatTheUserDoesDuringARefreshIsNotOverwritten() = runBlocking {
        post(last = 103)
        library.watch(phone.read("g", 100))
        val stale = phone.read("g", 100)
        library.setPinned("g", 100, true)
        library.markSeen("g", 100, 103)
        library.onFresh(stale)
        assertTrue(mark().pinned)
        assertEquals(103L, mark().readUpTo)
    }

    @Test fun autoSaveTakesEveryFileOnceAndLeavesDeletedOnesAlone() = runBlocking {
        post(last = 103, files = setOf(101, 103))
        library.watch(phone.read("g", 100))
        library.setAutoSave("g", 100, true, phone.read("g", 100))
        assertTrue(phone.vault.fetchPending())
        assertEquals(setOf(101L, 103L), phone.media().map { it.postNo }.toSet())

        phone.vault.purge(phone.media().filter { it.postNo == 101L }.map { it.id })
        post(last = 105, files = setOf(101, 103, 105))
        library.refreshAll()
        assertTrue(phone.vault.fetchPending())
        assertEquals("101 was thrown away", setOf(103L, 105L), phone.media().map { it.postNo }.toSet())

        library.setAutoSave("g", 100, false, null)
        post(last = 107, files = setOf(101, 103, 105, 107))
        library.refreshAll()
        assertEquals(2, phone.media().size)
    }

    @Test fun autoSaveSwitchedOnFromTheListStartsWithTheNextRefresh() = runBlocking {
        post(last = 103, files = setOf(102))
        library.watch(phone.read("g", 100))
        library.setAutoSave("g", 100, true, null)
        library.refreshAll()
        assertTrue(phone.vault.fetchPending())
        assertEquals(listOf(102L), phone.media().map { it.postNo })
    }

    @Test fun historyRemembersThePlaceAndForgetsWhatIsTooOld() = runBlocking {
        post(last = 103)
        library.recordVisit(phone.read("g", 100))
        library.updateScroll("g", 100, 102)
        library.markSeen("g", 100, 102)
        library.recordVisit(phone.read("g", 100))
        assertEquals(102L, library.visit("g", 100)?.lastScrollPostNo)
        assertEquals("a thread read before starts at its mark", 102L, run { library.watch(phone.read("g", 100)); mark().readUpTo })

        phone.now += 8 * DAY
        library.trimHistory(HistoryRetention.DAYS_30)
        assertEquals(1, library.history.first().size)
        library.trimHistory(HistoryRetention.DAYS_7)
        assertNull(library.visit("g", 100))
    }

    @Test fun nothingIsNotedWhileHistoryIsOff() = runBlocking {
        post(last = 103)
        phone.settings.update { it.copy(recordHistory = false) }
        library.recordVisit(phone.read("g", 100))
        assertNull(library.visit("g", 100))
    }

    private companion object {
        const val DAY = 86_400_000L
    }
}
