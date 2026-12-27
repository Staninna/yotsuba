package dev.stan.yotsuba.ui.watching

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.stan.yotsuba.AppContainer
import dev.stan.yotsuba.domain.model.Bookmark
import dev.stan.yotsuba.domain.model.BookmarkSortOrder
import dev.stan.yotsuba.domain.model.HistoryEntry
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class WatchedContent(val threads: List<Bookmark>, val sort: BookmarkSortOrder) {
    val anyGone: Boolean get() = threads.any { it.isDead }
}

/** How far a refresh is: boards done out of all of them. The total is 0 until it is known. */
data class Checking(val done: Int = 0, val total: Int = 0)

enum class HistoryBucket { TODAY, YESTERDAY, THIS_WEEK, OLDER }

data class HistoryContent(
    /** After [query] is applied, newest first within each. */
    val groups: List<Pair<HistoryBucket, List<HistoryEntry>>>,
    val query: String,
    val isEmpty: Boolean,
    val recording: Boolean,
)

class WatchingViewModel(private val app: AppContainer) : ViewModel() {
    private val library = app.library
    private var refreshJob: Job? = null
    private var refreshedAt = 0L

    val watched: StateFlow<WatchedContent?> = combine(library.watched, app.settings.settings) { threads, settings ->
        WatchedContent(sortWatched(threads, settings.bookmarkSortOrder), settings.bookmarkSortOrder)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _checking = MutableStateFlow<Checking?>(null)

    /** Null while nothing is being refreshed. */
    val checking: StateFlow<Checking?> = _checking

    private val query = MutableStateFlow("")

    val history: StateFlow<HistoryContent?> = combine(library.history, app.settings.settings, today(), query) { entries, settings, today, query ->
        HistoryContent(
            groups = groupHistory(entries.filter { it.matches(query) }, today),
            query = query,
            isEmpty = entries.isEmpty(),
            recording = settings.recordHistory,
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Refreshes when the tab comes on screen, but not again within a minute. */
    fun onVisible() {
        if (System.currentTimeMillis() - refreshedAt > 60_000) refresh()
    }

    fun refresh() {
        if (refreshJob?.isActive == true) return
        refreshedAt = System.currentTimeMillis()
        refreshJob = viewModelScope.launch {
            _checking.value = Checking()
            try {
                library.refreshAll { done, total -> _checking.value = Checking(done, total) }
            } finally {
                _checking.value = null
            }
        }
    }

    // On the app's own scope: leaving the tab right after a swipe must not undo it.
    private fun run(work: suspend () -> Unit) {
        app.scope.launch { work() }
    }

    fun setSort(sort: BookmarkSortOrder) = run { app.settings.update { it.copy(bookmarkSortOrder = sort) } }
    fun setPinned(b: Bookmark, pinned: Boolean) = run { library.setPinned(b.board, b.threadNo, pinned) }
    fun unwatch(b: Bookmark) = run { library.unwatch(b.board, b.threadNo) }
    fun rewatch(b: Bookmark) = run { library.rewatch(b) }
    fun removeGone() = run { library.unwatchDead() }

    /** The refresh that follows is what fetches the files posted so far. */
    fun setAutoSave(b: Bookmark, on: Boolean) {
        viewModelScope.launch {
            library.setAutoSave(b.board, b.threadNo, on, details = null)
            if (on) refresh()
        }
    }

    fun searchHistory(text: String) { query.value = text }
    fun removeVisit(entry: HistoryEntry) = run { library.removeVisit(entry.board, entry.threadNo) }
    fun restoreVisit(entry: HistoryEntry) = run { library.restoreVisit(entry) }
    fun clearHistory() = run { library.clearHistory() }
}

/** Pinned threads lead; within both halves the chosen order applies. */
internal fun sortWatched(threads: List<Bookmark>, sort: BookmarkSortOrder): List<Bookmark> {
    val activity = { b: Bookmark -> b.lastActivityAt ?: b.bookmarkedAt }
    val chosen: Comparator<Bookmark> = when (sort) {
        BookmarkSortOrder.UNREAD_FIRST -> compareByDescending<Bookmark> { it.unread }.thenByDescending(activity)
        BookmarkSortOrder.LAST_ACTIVITY -> compareByDescending(activity)
        BookmarkSortOrder.BOOKMARKED -> compareByDescending { it.bookmarkedAt }
    }
    return threads.sortedWith(compareByDescending<Bookmark> { it.pinned }.then(chosen))
}

/** The bucket each entry falls in, by calendar day. */
internal fun groupHistory(entries: List<HistoryEntry>, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()) =
    entries.groupBy { bucketOf(Instant.ofEpochMilli(it.viewedAt).atZone(zone).toLocalDate(), today) }
        .toList().sortedBy { it.first }

private fun bucketOf(day: LocalDate, today: LocalDate): HistoryBucket = when {
    day >= today -> HistoryBucket.TODAY
    day == today.minusDays(1) -> HistoryBucket.YESTERDAY
    day > today.minusDays(7) -> HistoryBucket.THIS_WEEK
    else -> HistoryBucket.OLDER
}

internal fun HistoryEntry.matches(query: String): Boolean {
    val text = query.trim()
    val code = text.trim('/')
    return text.isEmpty() || displayTitle.contains(text, ignoreCase = true) ||
        (code.isNotEmpty() && board.contains(code, ignoreCase = true))
}

/** The date, and again each midnight, so yesterday's threads don't stay under "Today". */
private fun today(): Flow<LocalDate> = flow {
    while (true) {
        val now = ZonedDateTime.now()
        emit(now.toLocalDate())
        delay(Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay(now.zone)).toMillis().coerceAtLeast(1_000))
    }
}
