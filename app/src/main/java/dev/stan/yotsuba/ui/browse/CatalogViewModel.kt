package dev.stan.yotsuba.ui.browse

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.stan.yotsuba.AppContainer
import dev.stan.yotsuba.domain.model.Board
import dev.stan.yotsuba.domain.model.CatalogLayout
import dev.stan.yotsuba.domain.model.CatalogSort
import dev.stan.yotsuba.domain.model.CatalogThread
import dev.stan.yotsuba.domain.model.CrossReferences
import dev.stan.yotsuba.domain.model.DataResult
import dev.stan.yotsuba.domain.model.Filter
import dev.stan.yotsuba.domain.model.FilterAction
import dev.stan.yotsuba.domain.model.FilterMatcher
import dev.stan.yotsuba.domain.model.NetworkError
import dev.stan.yotsuba.domain.model.NetworkStatus
import dev.stan.yotsuba.domain.model.NewReplies
import dev.stan.yotsuba.domain.model.Settings
import dev.stan.yotsuba.domain.model.crossReferences
import dev.stan.yotsuba.domain.model.newRepliesSince
import dev.stan.yotsuba.domain.model.readUpTo
import dev.stan.yotsuba.domain.model.removedCount
import dev.stan.yotsuba.domain.model.sortedBy
import dev.stan.yotsuba.ui.components.Load
import dev.stan.yotsuba.ui.components.toLoad
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One thread as the catalog draws it. */
@Immutable
data class CatalogEntry(
    val thread: CatalogThread,
    val newReplies: NewReplies? = null,
    val references: CrossReferences? = null,
    val watched: Boolean = false,
    val blurred: Boolean = false,
    val faded: Boolean = false,
    /** The filter that folded it into one line, until it is tapped open. */
    val stub: Filter? = null,
)

data class CatalogContent(
    val entries: List<CatalogEntry>,
    val layout: CatalogLayout,
    val sort: CatalogSort,
    /** Null while the search is closed. */
    val query: String?,
    val refreshing: Boolean,
    val offline: Boolean,
    /** A refresh failed while there was something to show; said once. */
    val refreshError: NetworkError?,
    val filteredCount: Int,
    /** The board in its own words, the first time it is opened. */
    val about: String?,
)

class CatalogViewModel(
    private val app: AppContainer,
    private val board: String,
    search: String? = null,
    compute: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val library = app.library
    private val result = MutableStateFlow<DataResult<List<CatalogThread>>?>(null)

    /** What the user did here since opening it. */
    private data class Session(
        val query: String? = null,
        val refreshing: Boolean = false,
        val refreshError: NetworkError? = null,
        /** Threads whose blurred picture was tapped clear. */
        val clear: Set<Long> = emptySet(),
        /** Filtered threads tapped open. */
        val opened: Set<Long> = emptySet(),
        val aboutClosed: Boolean = false,
    )

    private val session = MutableStateFlow(Session(query = search?.takeIf { it.isNotBlank() }, aboutClosed = !aboutShown.add(board)))
    private val info = MutableStateFlow<Board?>(null)
    val boardInfo: StateFlow<Board?> = info

    /** First visible item and its offset when the pane was last on screen; a pager drops its own memory of it. */
    var scrollPosition: Pair<Int, Int> = 0 to 0

    private data class View(val layout: CatalogLayout, val sort: CatalogSort, val blur: Boolean, val matcher: FilterMatcher)

    private val view = app.settings.settings.map { SettingsSlice(it, board) }.distinctUntilChanged()
        .map { View(it.layout, it.sort, it.blur, FilterMatcher(it.filters)) }

    private data class SettingsSlice(val layout: CatalogLayout, val sort: CatalogSort, val blur: Boolean, val filters: List<Filter>) {
        constructor(s: Settings, board: String) :
            this(s.catalogLayout, s.catalogSorts[board] ?: CatalogSort.BUMP_ORDER, s.blurThumbnails, s.filters)
    }

    private data class Known(val hidden: Set<Long>, val readMarks: Map<Long, Long>, val watched: Set<Long>, val offline: Boolean)

    private val known = combine(
        library.hidden.map { all -> all.filter { it.board == board }.mapTo(HashSet()) { it.threadNo } },
        library.history.map { all -> all.filter { it.board == board }.associate { it.threadNo to it.readUpTo } }.distinctUntilChanged(),
        library.watched.map { all -> all.filter { it.board == board }.mapTo(HashSet()) { it.threadNo } }.distinctUntilChanged(),
        app.connectivity.status.map { it == NetworkStatus.Offline }.distinctUntilChanged(),
    ) { hidden, marks, watched, offline -> Known(hidden, marks, watched, offline) }

    val state: StateFlow<Load<CatalogContent>> = combine(result, session, view, known, info) { result, session, view, known, info ->
        result.toLoad { content(it, session, view, known, info) }
    }.flowOn(compute).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Load.Loading)

    private fun content(threads: List<CatalogThread>, session: Session, view: View, known: Known, info: Board?): CatalogContent {
        val query = session.query
        val searched = threads.filter { t ->
            t.no !in known.hidden &&
                (query.isNullOrBlank() || t.subject?.contains(query, true) == true || t.excerpt.plainText.contains(query, true))
        }
        val verdicts = view.matcher.verdicts(searched, board)
        val references = crossReferences(threads)
        return CatalogContent(
            entries = searched.filter { verdicts[it.no]?.action != FilterAction.HIDE }.sortedBy(view.sort).map { t ->
                val verdict = verdicts[t.no]
                CatalogEntry(
                    thread = t,
                    newReplies = known.readMarks[t.no]?.let(t::newRepliesSince),
                    references = references[t.no],
                    watched = t.no in known.watched,
                    blurred = view.blur && t.no !in session.clear,
                    faded = verdict?.action == FilterAction.FADE,
                    stub = verdict?.takeIf { it.action == FilterAction.STUB && t.no !in session.opened },
                )
            },
            layout = view.layout,
            sort = view.sort,
            query = query,
            refreshing = session.refreshing,
            offline = known.offline,
            refreshError = session.refreshError,
            filteredCount = verdicts.removedCount,
            about = info?.description?.takeIf { !session.aboutClosed && it.isNotBlank() },
        )
    }

    init {
        viewModelScope.launch { result.value = app.imageboard.catalog(board) }
        viewModelScope.launch { info.value = app.imageboard.board(board) }
    }

    fun refresh() = viewModelScope.launch {
        session.update { it.copy(refreshing = true) }
        val reply = app.imageboard.catalog(board, fresh = true)
        if (reply is DataResult.Failure && result.value is DataResult.Success) {
            session.update { it.copy(refreshError = reply.error) }
        } else {
            result.value = reply
        }
        session.update { it.copy(refreshing = false) }
    }

    /** From the error screen, behind the loading screen. */
    fun retry() = viewModelScope.launch {
        result.value = null
        result.value = app.imageboard.catalog(board, fresh = true)
    }

    fun onRefreshErrorShown() = session.update { it.copy(refreshError = null) }

    /** Null closes the search. */
    fun search(query: String?) = session.update { it.copy(query = query) }

    fun clearPicture(no: Long) = session.update { it.copy(clear = it.clear + no) }

    fun openFiltered(no: Long) = session.update { it.copy(opened = it.opened + no) }

    fun closeAbout() = session.update { it.copy(aboutClosed = true) }

    fun setLayout(layout: CatalogLayout) = change { it.copy(catalogLayout = layout) }

    /** Bump order is what a board has by default, so choosing it drops the entry. */
    fun setSort(sort: CatalogSort) = change {
        it.copy(catalogSorts = if (sort == CatalogSort.BUMP_ORDER) it.catalogSorts - board else it.catalogSorts + (board to sort))
    }

    private fun change(transform: (Settings) -> Settings) {
        app.scope.launch { app.settings.update(transform) }
    }

    fun setHidden(no: Long, hidden: Boolean) {
        app.scope.launch { if (hidden) library.hide(board, no) else library.unhide(board, no) }
    }

    fun setWatched(thread: CatalogThread, watched: Boolean) {
        app.scope.launch { if (watched) library.watch(thread) else library.unwatch(board, thread.no) }
    }

    private companion object {
        /** Boards that introduced themselves already since the app started. */
        val aboutShown: MutableSet<String> = ConcurrentHashMap.newKeySet()
    }
}
