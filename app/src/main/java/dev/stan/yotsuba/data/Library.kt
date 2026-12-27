package dev.stan.yotsuba.data

import dev.stan.yotsuba.data.db.BookmarkEntity
import dev.stan.yotsuba.data.db.ClaimedPostEntity
import dev.stan.yotsuba.data.db.HiddenThreadEntity
import dev.stan.yotsuba.data.db.HistoryEntity
import dev.stan.yotsuba.data.db.LibraryDao
import dev.stan.yotsuba.data.vault.ThreadArchive
import dev.stan.yotsuba.data.vault.Vault
import dev.stan.yotsuba.domain.model.Bookmark
import dev.stan.yotsuba.domain.model.BookmarkState
import dev.stan.yotsuba.domain.model.CatalogThread
import dev.stan.yotsuba.domain.model.DataResult
import dev.stan.yotsuba.domain.model.HiddenThread
import dev.stan.yotsuba.domain.model.HistoryEntry
import dev.stan.yotsuba.domain.model.HistoryRetention
import dev.stan.yotsuba.domain.model.NetworkError
import dev.stan.yotsuba.domain.model.Settings
import dev.stan.yotsuba.domain.model.ThreadDetails
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What one refresh of the watched threads brought. */
data class RefreshSummary(
    /** Unread that appeared during this pass, summed over threads. */
    val newUnread: Int = 0,
    /** Threads whose unread count grew. */
    val threadsWithNew: Int = 0,
    /** The one thread behind it all, when there is only one. */
    val onlyThread: Bookmark? = null,
)

/** What the user built up by reading: watched threads, history and hidden threads. */
class Library(
    private val dao: LibraryDao,
    private val imageboard: Imageboard,
    private val archive: ThreadArchive,
    private val vault: Vault,
    private val settings: Flow<Settings>,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val refreshing = Mutex()

    val watched: Flow<List<Bookmark>> = dao.bookmarks().map { rows -> rows.map { it.toDomain() } }

    fun watched(board: String, threadNo: Long): Flow<Bookmark?> =
        dao.bookmark(board, threadNo).map { it?.toDomain() }.distinctUntilChanged()

    /** Starts watching a thread that is on screen, which also keeps its text. */
    suspend fun watch(details: ThreadDetails) {
        val op = details.posts.firstOrNull()
        val now = clock()
        dao.upsertBookmark(
            Bookmark(
                board = details.board,
                threadNo = details.threadNo,
                subject = op?.subject,
                opExcerpt = op?.body?.plainText?.take(EXCERPT).orEmpty(),
                thumbnailUrl = op?.presentMedia?.thumbnailUrl,
                replyCount = (details.posts.size - 1).coerceAtLeast(0),
                imageCount = details.replyImages(),
                bookmarkedAt = now,
                lastCheckedAt = now,
                state = if (details.archived) BookmarkState.ARCHIVED else BookmarkState.ALIVE,
                readUpTo = dao.historyOf(details.board, details.threadNo)?.maxReadPostNo,
                postNos = details.posts.drop(1).map { it.no },
                lastActivityAt = details.lastPostAt(),
            ).toEntity(),
        )
        archive.keep(details)
    }

    /** Watches a thread straight from the catalog; the next refresh fetches the rest. */
    suspend fun watch(thread: CatalogThread) = dao.upsertBookmark(
        Bookmark(
            board = thread.board,
            threadNo = thread.no,
            subject = thread.subject,
            opExcerpt = thread.excerpt.plainText.take(EXCERPT),
            thumbnailUrl = thread.thumbnailUrl,
            replyCount = thread.replyCount,
            imageCount = thread.imageCount,
            bookmarkedAt = clock(),
            lastCheckedAt = null,
            state = BookmarkState.ALIVE,
            lastActivityAt = thread.lastModified * 1000,
        ).toEntity(),
    )

    suspend fun rewatch(bookmark: Bookmark) = dao.upsertBookmark(bookmark.toEntity())

    /** The thread's text and files stay in the vault; only the watching stops. */
    suspend fun unwatch(board: String, threadNo: Long) = dao.deleteBookmark(board, threadNo)

    suspend fun unwatchDead() = dao.deleteDeadBookmarks()

    suspend fun setPinned(board: String, threadNo: Long, pinned: Boolean) = dao.setPinned(board, threadNo, pinned)

    suspend fun markSeen(board: String, threadNo: Long, postNo: Long) {
        dao.markSeen(board, threadNo, postNo)
        dao.updateMaxRead(board, threadNo, postNo)
    }

    /** Turning auto-save on takes everything already posted, then whatever follows. */
    suspend fun setAutoSave(board: String, threadNo: Long, on: Boolean, details: ThreadDetails?) {
        dao.setAutoSavedUpTo(board, threadNo, if (on) 0L else null)
        if (on && details != null) autoSave(details)
    }

    /**
     * Every fresh reading of a thread passes through here, whoever asked for it: a watched
     * thread gets its counts, a kept one its text, and auto-save its files.
     */
    suspend fun onFresh(details: ThreadDetails) {
        val mark = dao.bookmarkNow(details.board, details.threadNo)?.toDomain()
        if (mark != null) {
            // A third-party archive's copy adds text and files, but says nothing about 4chan's.
            if (details.archive == null) persist(mark.updatedFrom(details))
            autoSave(details)
        }
        if (mark != null || archive.isKept(details.board, details.threadNo)) archive.keep(details)
    }

    private suspend fun autoSave(details: ThreadDetails) {
        val upTo = dao.bookmarkNow(details.board, details.threadNo)?.autoSavedUpTo ?: return
        val new = details.posts.filter { it.no > upTo && it.presentMedia != null }
        if (new.isEmpty()) return
        vault.save(new, details, automatic = true)
        dao.setAutoSavedUpTo(details.board, details.threadNo, new.maxOf { it.no })
    }

    /** The thread answered 404: whatever is kept of it is all there will ever be. */
    suspend fun onGone(board: String, threadNo: Long) =
        dao.updateState(board, threadNo, BookmarkState.DEAD.name, clock())

    /**
     * One catalog call per board, thread JSON only where the reply count moved; archived and
     * pruned rows are skipped. [onProgress] reports boards done out of the total.
     */
    suspend fun refreshAll(onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): RefreshSummary =
        refreshing.withLock {
            val byBoard = watched.first().filter { it.isLive }.groupBy { it.board }
            onProgress(0, byBoard.size)
            var newUnread = 0
            val grown = mutableListOf<Bookmark>()
            byBoard.entries.forEachIndexed { index, (board, marks) ->
                val catalog = imageboard.catalog(board, fresh = true)
                if (catalog is DataResult.Success) {
                    val entries = catalog.value.associateBy { it.no }
                    for (mark in marks) {
                        val after = refresh(mark, entries[mark.threadNo])
                        if (after.unread > mark.unread) {
                            newUnread += after.unread - mark.unread
                            grown += after
                        }
                    }
                }
                onProgress(index + 1, byBoard.size)
            }
            RefreshSummary(newUnread, grown.size, grown.singleOrNull())
        }

    /** Decides per thread whether its catalog entry is enough or the thread itself is needed. */
    private suspend fun refresh(mark: Bookmark, entry: CatalogThread?): Bookmark {
        val now = clock()
        val activity = entry?.lastModified?.times(1000)
        // Auto-save switched on from the list has not seen the thread yet, so it needs one read.
        val firstAutoSave = mark.autoSavedUpTo == 0L
        if (entry != null && entry.replyCount == mark.replyCount && mark.postNos.isNotEmpty() && !firstAutoSave) {
            return persistCounts(mark, entry, now, activity)
        }
        return when (val reply = imageboard.thread(mark.board, mark.threadNo, fresh = true)) {
            is DataResult.Success -> {
                onFresh(reply.value)
                // Out of the catalog but still served: archived, whatever the thread itself says.
                val state = if (entry == null) BookmarkState.ARCHIVED else BookmarkState.ALIVE
                val fresh = mark.updatedFrom(reply.value).copy(
                    state = state,
                    replyCount = entry?.replyCount ?: (reply.value.posts.size - 1),
                    lastActivityAt = activity ?: mark.lastActivityAt,
                )
                persist(fresh)
                fresh
            }
            is DataResult.Failure -> when {
                reply.error == NetworkError.NotFound -> {
                    onGone(mark.board, mark.threadNo)
                    mark.copy(state = BookmarkState.DEAD)
                }
                // Keep what the catalog said; the post list catches up next pass.
                entry != null -> persistCounts(mark, entry, now, activity)
                else -> mark
            }
        }
    }

    private suspend fun persistCounts(mark: Bookmark, entry: CatalogThread, now: Long, activity: Long?): Bookmark {
        val fresh = mark.copy(
            replyCount = entry.replyCount, imageCount = entry.imageCount, state = BookmarkState.ALIVE,
            lastCheckedAt = now, lastActivityAt = activity,
        )
        persist(fresh)
        return fresh
    }

    private suspend fun persist(b: Bookmark) = dao.updateRefresh(
        b.board, b.threadNo, b.replyCount, b.imageCount, b.state.name,
        b.lastCheckedAt, b.lastActivityAt, encodePostNos(b.postNos).ifEmpty { null },
    )

    private fun Bookmark.updatedFrom(details: ThreadDetails) = copy(
        replyCount = (details.posts.size - 1).coerceAtLeast(0),
        imageCount = details.replyImages(),
        state = if (details.archived) BookmarkState.ARCHIVED else BookmarkState.ALIVE,
        lastCheckedAt = clock(),
        postNos = details.posts.drop(1).map { it.no },
        lastActivityAt = details.lastPostAt() ?: lastActivityAt,
    )

    val history: Flow<List<HistoryEntry>> = dao.history().map { rows -> rows.map { it.toDomain() } }

    /** Notes a visit, unless history is off, and trims to what the user wants kept. */
    suspend fun recordVisit(details: ThreadDetails) {
        val now = settings.first()
        if (!now.recordHistory) return
        val op = details.posts.firstOrNull()
        dao.recordVisit(
            HistoryEntity(
                board = details.board,
                threadNo = details.threadNo,
                subject = op?.subject,
                opExcerpt = op?.body?.plainText?.take(EXCERPT).orEmpty(),
                thumbnailUrl = op?.presentMedia?.thumbnailUrl,
                viewedAt = clock(),
                lastScrollPostNo = null,
            ),
        )
        trimHistory(now.historyRetention)
    }

    suspend fun trimHistory(retention: HistoryRetention) {
        val days = when (retention) {
            HistoryRetention.FOREVER -> return
            HistoryRetention.DAYS_30 -> 30
            HistoryRetention.DAYS_7 -> 7
        }
        dao.trimHistory(clock() - days * 86_400_000L)
    }

    suspend fun visit(board: String, threadNo: Long): HistoryEntry? = dao.historyOf(board, threadNo)?.toDomain()

    suspend fun updateScroll(board: String, threadNo: Long, postNo: Long) = dao.updateScroll(board, threadNo, postNo)

    suspend fun removeVisit(board: String, threadNo: Long) = dao.deleteHistory(board, threadNo)

    /** Undo. A visit made in the meantime wins over the stale one. */
    suspend fun restoreVisit(entry: HistoryEntry) = dao.addMissingHistory(listOf(entry.toEntity()))

    suspend fun clearHistory() = dao.clearHistory()

    val hidden: Flow<List<HiddenThread>> = dao.hidden().map { rows -> rows.map { HiddenThread(it.board, it.threadNo) } }

    suspend fun hide(board: String, threadNo: Long) =
        dao.hide(listOf(HiddenThreadEntity(board, threadNo, clock())))

    suspend fun unhide(board: String, threadNo: Long) = dao.unhide(board, threadNo)

    /** Posts the user marked as their own. */
    fun claimed(board: String, threadNo: Long): Flow<Set<Long>> =
        dao.claimed(board, threadNo).map { it.toSet() }.distinctUntilChanged()

    suspend fun setClaimed(board: String, threadNo: Long, postNo: Long, mine: Boolean) =
        if (mine) dao.claim(listOf(ClaimedPostEntity(board, threadNo, postNo, clock())))
        else dao.unclaim(board, threadNo, postNo)

    private companion object {
        const val EXCERPT = 200
    }
}

private fun ThreadDetails.replyImages(): Int = posts.drop(1).count { it.media != null }

private fun ThreadDetails.lastPostAt(): Long? = posts.lastOrNull()?.timeSeconds?.takeIf { it > 0 }?.times(1000)

fun encodePostNos(nos: List<Long>): String = nos.joinToString(",")

fun decodePostNos(raw: String): List<Long> =
    if (raw.isEmpty()) emptyList() else raw.split(',').mapNotNull { it.toLongOrNull() }

fun BookmarkEntity.toDomain() = Bookmark(
    board = board,
    threadNo = threadNo,
    subject = subject,
    opExcerpt = opExcerpt,
    thumbnailUrl = thumbnailUrl,
    replyCount = replyCount,
    imageCount = imageCount,
    bookmarkedAt = bookmarkedAt,
    lastCheckedAt = lastCheckedAt,
    state = runCatching { BookmarkState.valueOf(state) }.getOrDefault(BookmarkState.UNKNOWN),
    readUpTo = readUpTo,
    postNos = decodePostNos(postNos),
    pinned = pinned,
    lastActivityAt = lastActivityAt,
    autoSavedUpTo = autoSavedUpTo,
)

fun Bookmark.toEntity() = BookmarkEntity(
    board = board,
    threadNo = threadNo,
    subject = subject,
    opExcerpt = opExcerpt,
    thumbnailUrl = thumbnailUrl,
    replyCount = replyCount,
    imageCount = imageCount,
    bookmarkedAt = bookmarkedAt,
    lastCheckedAt = lastCheckedAt,
    state = state.name,
    readUpTo = readUpTo,
    postNos = encodePostNos(postNos),
    pinned = pinned,
    lastActivityAt = lastActivityAt,
    autoSavedUpTo = autoSavedUpTo,
)

fun HistoryEntity.toDomain() = HistoryEntry(
    board = board,
    threadNo = threadNo,
    subject = subject,
    opExcerpt = opExcerpt,
    thumbnailUrl = thumbnailUrl,
    viewedAt = viewedAt,
    lastScrollPostNo = lastScrollPostNo,
    maxReadPostNo = maxReadPostNo,
)

fun HistoryEntry.toEntity() = HistoryEntity(
    board = board,
    threadNo = threadNo,
    subject = subject,
    opExcerpt = opExcerpt,
    thumbnailUrl = thumbnailUrl,
    viewedAt = viewedAt,
    lastScrollPostNo = lastScrollPostNo,
    maxReadPostNo = maxReadPostNo,
)
