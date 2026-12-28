package dev.stan.yotsuba.ui.thread

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.stan.yotsuba.AppContainer
import dev.stan.yotsuba.data.vault.SavedCopy
import dev.stan.yotsuba.domain.model.ArchiveHosts
import dev.stan.yotsuba.domain.model.Board
import dev.stan.yotsuba.domain.model.DataResult
import dev.stan.yotsuba.domain.model.FilterMatcher
import dev.stan.yotsuba.domain.model.NetworkError
import dev.stan.yotsuba.domain.model.NetworkStatus
import dev.stan.yotsuba.domain.model.QuoteTapAction
import dev.stan.yotsuba.domain.model.SaveState
import dev.stan.yotsuba.domain.model.Settings
import dev.stan.yotsuba.domain.model.ThreadDetails
import dev.stan.yotsuba.domain.model.ThreadPost
import dev.stan.yotsuba.domain.model.removedCount
import dev.stan.yotsuba.domain.text.Urls
import dev.stan.yotsuba.ui.components.Load
import dev.stan.yotsuba.ui.components.toLoad
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ThreadViewModel(
    private val app: AppContainer,
    private val board: String,
    private val threadNo: Long,
    private val initialPostNo: Long?,
    /** Where rows are worked out; tests pass their scheduler's dispatcher. */
    compute: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val library = app.library
    private val own = ThreadKey(board, threadNo)

    private val result = MutableStateFlow<DataResult<ThreadDetails>?>(null)
    private val settings = app.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val boardInfo = MutableStateFlow<Board?>(null)

    /** Compiled once per change to the filter list, never per post. */
    private val matcher = app.settings.settings.map { it.filters }.distinctUntilChanged().map { FilterMatcher(it) }
    private val session = MutableStateFlow(Session())

    private val scrollRequest = MutableStateFlow<ScrollTarget?>(null)
    private val mediaRequest = MutableStateFlow<Long?>(null)
    private val topVisible = MutableStateFlow<Long?>(null)
    private val bottomVisible = MutableStateFlow<Long?>(null)
    private var restoredScroll = false

    /** The rows last put on screen: what the visible-range reports index into. */
    @Volatile private var lastRows: List<ThreadRow>? = null

    private val poller = ThreadPoller(
        // A closed, archived or offline copy never gains posts; asking again is pure waste.
        isEnabled = {
            val details = loaded()
            !session.value.archived && details != null && !details.closed && !details.archived &&
                !details.offlineCopy && autoRefreshOn(session.value, currentSettings())
        },
        poll = { load(quiet = true) },
    )

    private val ghosts = GhostResolver(
        saved = app.archive::get,
        live = { b, no -> app.imageboard.thread(b, no) },
        archived = app.imageboard::archivedThread,
    )

    private data class Reading(val settings: Settings, val fullPictures: Boolean, val matcher: FilterMatcher)

    private val reading = combine(app.settings.settings, app.connectivity.status, matcher) { settings, network, matcher ->
        Reading(settings, network == NetworkStatus.Unmetered && !settings.dataSaver, matcher)
    }.distinctUntilChanged()

    private data class Kept(
        val watch: WatchState?,
        val saves: Map<String, SaveState>,
        val copies: Map<String, SavedCopy>,
        val claimed: Set<Long>,
    )

    private val watch = library.watched(board, threadNo).map { mark -> mark?.let { WatchState(it.autoSave) } }.distinctUntilChanged()
    private val kept = combine(watch, app.vault.states, app.vault.copies, library.claimed(board, threadNo), ::Kept)

    val state: StateFlow<Load<ThreadContent>> = combine(result, reading, kept, session, boardInfo) { result, reading, kept, session, board ->
        result.toLoad { content(it, reading, kept, session, board) }
    }
        // Rows, filters and search matches over every post are real work: not on the main thread.
        .flowOn(compute)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Load.Loading)

    private fun content(details: ThreadDetails, reading: Reading, kept: Kept, session: Session, info: Board?): ThreadContent {
        val settings = reading.settings
        val matches = searchMatches(details.posts, session.searchQuery)
        val verdicts = filterVerdicts(details.posts, reading.matcher)
        return ThreadContent(
            details = details,
            board = info,
            watch = kept.watch,
            revealAllSpoilers = settings.revealAllSpoilers,
            fullPictures = reading.fullPictures,
            postStates = postStates(details, session, kept.saves, kept.copies, verdicts),
            rows = threadRows(details, session, verdicts).also { lastRows = it },
            autoRefreshEnabled = autoRefreshOn(session, settings),
            archivedNotice = session.archived || details.archived,
            archiveUrl = details.archive?.let { ArchiveHosts.threadUrl(it, board, threadNo) },
            offlineCopyAt = session.offlineCopyAt.takeIf { details.offlineCopy },
            refreshError = session.refreshError,
            refreshing = session.refreshing,
            searchQuery = session.searchQuery,
            searchMatches = matches,
            searchIndex = if (matches.isEmpty()) 0 else session.searchIndex.coerceIn(0, matches.size - 1),
            preview = previewSheet(own, details, session),
            pendingExternalUrl = session.pendingExternalUrl,
            quoteLabels = quoteLabels(details, kept.claimed),
            claimed = kept.claimed,
            repliesToMe = repliesToMe(details.posts, kept.claimed),
            highlightGets = settings.highlightGets,
            filterPosterId = session.filterPosterId,
            galleryOpen = session.galleryOpen,
            postSheet = session.postSheetFor?.let { no -> details.posts.firstOrNull { it.no == no } },
            treeView = session.treeView,
            unreadOnly = if (session.readMark == null) null else session.readPosts == ReadPosts.HIDDEN,
            filteredCount = verdicts.removedCount,
            mediaPosts = details.posts.filter { it.presentMedia != null },
            canReply = !session.archived && !details.closed && !details.archived && !details.offlineCopy && details.archive == null,
            newAfter = session.newPostsAfter?.first,
        )
    }

    /** One-shot: the screen scrolls there, then calls [onScrolled]. */
    val scrollTarget: StateFlow<ScrollTarget?> = scrollRequest

    /** One-shot: the post whose file the viewer should open; the screen calls [onMediaOpened]. */
    val mediaToOpen: StateFlow<Long?> = mediaRequest

    init {
        viewModelScope.launch { load(fresh = false) }
        viewModelScope.launch { boardInfo.value = app.imageboard.board(board) }
        // Both positions settle before they are written: a fling reports every row it passes,
        // and each write is a database round trip.
        viewModelScope.launch {
            topVisible.filterNotNull().distinctUntilChanged().collectLatest { no ->
                delay(SETTLE_MS)
                library.updateScroll(board, threadNo, no)
            }
        }
        viewModelScope.launch {
            bottomVisible.filterNotNull().distinctUntilChanged().collectLatest { no ->
                delay(SETTLE_MS)
                // Two writes that belong together; a row arriving halfway must not split them.
                withContext(NonCancellable) { library.markSeen(board, threadNo, no) }
            }
        }
    }

    private fun loaded(): ThreadDetails? = (result.value as? DataResult.Success)?.value

    private suspend fun currentSettings(): Settings = settings.value ?: settings.filterNotNull().first()

    fun refresh() = viewModelScope.launch { load() }

    /** From the error screen: ask 4chan again rather than the cache, behind the loading screen. */
    fun retry() {
        result.value = null
        viewModelScope.launch { load(quiet = true) }
    }

    /** [quiet] leaves the spinner out: a poll nobody asked for should not flicker. */
    private suspend fun load(fresh: Boolean = true, quiet: Boolean = !fresh) {
        if (!quiet) session.update { it.copy(refreshing = true) }
        var reply = app.imageboard.thread(board, threadNo, fresh)
        val gone = reply is DataResult.Failure && reply.error == NetworkError.NotFound
        if (gone) app.scope.launch { library.onGone(board, threadNo) }
        if (reply is DataResult.Failure && loaded() == null) reply = fallback(reply, gone)
        session.update { it.copy(refreshing = false) }
        when (reply) {
            is DataResult.Success -> {
                session.update { it.copy(refreshError = null) }
                onLoaded(reply.value)
                result.value = reply
            }
            is DataResult.Failure -> {
                if (gone) session.update { it.copy(archived = true) }
                if (loaded() == null) {
                    result.value = reply
                } else if (!gone) {
                    // The thread stays on screen; the failure is said once.
                    session.update { it.copy(refreshError = reply.error) }
                }
            }
        }
    }

    /**
     * When 4chan did not answer: the kept copy first, since it works offline and is what the
     * user chose to keep, then an archive's once 4chan says the thread is gone.
     */
    private suspend fun fallback(failure: DataResult.Failure, gone: Boolean): DataResult<ThreadDetails> {
        app.archive.get(board, threadNo)?.let { saved ->
            session.update { it.copy(offlineCopyAt = app.archive.takenAt(board, threadNo)) }
            app.imageboard.remember(saved)
            return DataResult.Success(saved)
        }
        if (!gone) return failure
        return app.imageboard.archivedThread(board, threadNo).takeIf { it is DataResult.Success } ?: failure
    }

    private suspend fun onLoaded(details: ThreadDetails) {
        // Runs before [result] is replaced, so this is still the previous load's newest post.
        val previous = loaded()?.posts?.maxOfOrNull { it.no }
        if (previous == null) {
            applyReadMark(details)
            library.recordVisit(details)
        } else if (details.posts.any { it.no > previous }) {
            session.update { it.copy(newPostsAfter = previous to details.posts.count { p -> p.no > previous }) }
            poller.resetBackoff()
        }
        resolveScroll(details)
        // Outlives the screen: auto-save must not depend on how long the thread stays open.
        if (!details.offlineCopy) app.scope.launch { library.onFresh(details) }
    }

    /**
     * First load: keep the read mark for the session, and on a watched thread fold what was
     * read last time so it opens at the new replies. Only when there are some: a fully read
     * thread was opened to be read again.
     */
    private suspend fun applyReadMark(details: ThreadDetails) {
        val watched = library.watched(board, threadNo).first()
        val mark = watched?.readUpTo ?: library.visit(board, threadNo)?.maxReadPostNo ?: return
        session.update { it.copy(readMark = mark) }
        if (watched == null || !currentSettings().collapseReadPosts) return
        val replies = details.posts.drop(1)
        if (replies.none { it.no <= mark } || replies.none { it.no > mark }) return
        session.update { it.copy(readPosts = ReadPosts.COLLAPSED) }
    }

    /** A jump or search hit inside the folded or hidden run brings it back: the target has to be on screen. */
    private fun unfoldFor(postNo: Long) = session.update {
        if (it.readMark == null || postNo > it.readMark) it else it.copy(readPosts = ReadPosts.SHOWN)
    }

    fun showEarlier() = session.update { it.copy(readPosts = ReadPosts.SHOWN) }

    fun toggleUnreadOnly() = session.update {
        it.copy(readPosts = if (it.readPosts == ReadPosts.HIDDEN) ReadPosts.SHOWN else ReadPosts.HIDDEN)
    }

    fun onRefreshErrorShown() = session.update { it.copy(refreshError = null) }

    /** Where to open: the post asked for, else where the reader left off. */
    private suspend fun resolveScroll(details: ThreadDetails) {
        if (restoredScroll) return
        restoredScroll = true
        val target = initialPostNo ?: library.visit(board, threadNo)?.lastScrollPostNo ?: return
        if (details.posts.none { it.no == target }) return
        unfoldFor(target)
        scrollRequest.value = ScrollTarget(target, animate = false)
    }

    /** Back from the viewer: the list goes to the file that was on screen last. */
    fun onViewerClosed(lastPostNo: Long) {
        restoredScroll = true
        unfoldFor(lastPostNo)
        scrollRequest.value = ScrollTarget(lastPostNo, animate = false)
    }

    fun onScrolled() {
        scrollRequest.value = null
    }

    /** Polls only while the thread is on screen. */
    fun onVisible(visible: Boolean) = if (visible) poller.start(viewModelScope) else poller.stop()

    fun toggleAutoRefresh() {
        val on = autoRefreshOn(session.value, settings.value ?: return)
        session.update { it.copy(autoRefreshOverride = !on) }
        poller.resetBackoff()
    }

    fun toggleWatch() {
        val details = loaded() ?: return
        app.scope.launch {
            if (library.watched(board, threadNo).first() != null) library.unwatch(board, threadNo) else library.watch(details)
        }
    }

    /** Auto-save is for watched threads, so switching it on starts watching as well. */
    fun setAutoSave(on: Boolean) {
        val details = loaded() ?: return
        app.scope.launch {
            if (on && library.watched(board, threadNo).first() == null) library.watch(details)
            library.setAutoSave(board, threadNo, on, details)
        }
    }

    fun revealSpoiler(postNo: Long, id: Int) = session.update { it.copy(revealedText = it.revealedText + (postNo to id)) }

    fun onMediaTap(post: ThreadPost) {
        val media = post.presentMedia ?: return
        when (thumbnailTap(media, post.no, session.value, settings.value ?: return)) {
            ThumbnailTap.REVEAL_SPOILER -> session.update { it.copy(revealedImages = it.revealedImages + post.no) }
            ThumbnailTap.COLLAPSE -> session.update { it.copy(expandedImages = it.expandedImages - post.no) }
            ThumbnailTap.EXPAND -> session.update { it.copy(expandedImages = it.expandedImages + post.no) }
            ThumbnailTap.OPEN_VIEWER -> mediaRequest.value = post.no
        }
    }

    /** True when the hold saved something, or took it back out of the queue. */
    fun onMediaHold(post: ThreadPost): Boolean {
        if (settings.value?.holdToSave != true || post.presentMedia == null) return false
        save(listOf(post))
        return true
    }

    fun openMedia(postNo: Long) {
        session.update { it.copy(galleryOpen = false) }
        mediaRequest.value = postNo
    }

    fun onMediaOpened() {
        mediaRequest.value = null
    }

    /**
     * Focuses [postNo] in the preview sheet, on top of what it showed before. It is read in
     * the thread of the post on top of the sheet, so a quote inside a ghost post stays in the
     * ghost's thread. A post this thread does not have opens nothing.
     */
    fun openPreview(postNo: Long) {
        val context = session.value.previewPath.lastOrNull()?.key ?: own
        if (context != own) return openGhost(context.board, context.threadNo, postNo)
        if (loaded()?.posts?.any { it.no == postNo } == true) push(PreviewRef(board, threadNo, postNo))
    }

    /** Focuses a post of another thread; a quote of a whole thread previews its OP. */
    fun openGhost(board: String, threadNo: Long, postNo: Long?) {
        push(PreviewRef(board, threadNo, postNo ?: threadNo))
        resolveGhost(ThreadKey(board, threadNo), postNo ?: threadNo, skipLive = false)
    }

    /**
     * A tapped cross-thread quote. False means the setting asks for a jump, and the only jump
     * to another thread is to open it.
     */
    fun onCrossThreadTap(tap: BodyTap.CrossThread): Boolean {
        if (settings.value?.quoteTap == QuoteTapAction.JUMP) return false
        openGhost(tap.board, tap.threadNo, tap.postNo)
        return true
    }

    /** 4chan pruned the post, so only the kept and archived copies are asked. */
    fun onDeadlinkTap(postNo: Long) {
        val context = session.value.previewPath.lastOrNull()?.key ?: own
        push(PreviewRef(context.board, context.threadNo, postNo))
        resolveGhost(context, postNo, skipLive = true)
    }

    private fun push(ref: PreviewRef) = session.update {
        if (it.previewPath.lastOrNull() == ref) it else it.copy(previewPath = it.previewPath + ref)
    }

    /**
     * Fills the ghost cache for [postNo]'s thread, unless a copy holding the post is there. A
     * copy without it is looked up again, since a fuller source may have it.
     */
    private fun resolveGhost(key: ThreadKey, postNo: Long, skipLive: Boolean) {
        val held = if (key == own) loaded() else (session.value.ghosts[key] as? GhostState.Loaded)?.details
        fun put(state: GhostState) = session.update { it.copy(ghosts = it.ghosts + (key to state)) }
        if (held?.posts?.any { it.no == postNo } == true) {
            if (key != own) put(GhostState.Loaded(held))
            return
        }
        if (session.value.ghosts[key] == GhostState.Loading) return
        put(GhostState.Loading)
        viewModelScope.launch {
            put(
                when (val found = ghosts.resolve(key.board, key.threadNo, postNo, held, skipLive)) {
                    is DataResult.Success -> GhostState.Loaded(found.value)
                    // A copy already on hand stays useful for the posts it does have.
                    is DataResult.Failure -> if (held != null) GhostState.Loaded(held) else GhostState.Failed(found.error)
                },
            )
        }
    }

    fun onQuoteTap(postNo: Long) = quote(settings.value?.quoteTap, postNo)

    /** The action the tap does not do. */
    fun onQuoteHold(postNo: Long) = quote(settings.value?.quoteTap?.other(), postNo)

    private fun quote(action: QuoteTapAction?, postNo: Long) = when (action) {
        QuoteTapAction.POPOVER -> openPreview(postNo)
        QuoteTapAction.JUMP -> jumpTo(postNo)
        null -> {}
    }

    /** Back to the post focused before this one. */
    fun previewBack() = session.update { it.copy(previewPath = it.previewPath.dropLast(1)) }

    fun closePreview() = session.update { it.copy(previewPath = emptyList()) }

    fun toggleReplyFold(postNo: Long) = session.update {
        it.copy(foldedReplies = if (postNo in it.foldedReplies) it.foldedReplies - postNo else it.foldedReplies + postNo)
    }

    /** Quotes [post] in the reply the user is writing here, with its words too when [withText]. */
    suspend fun quoteInReply(post: ThreadPost, withText: Boolean = false) =
        app.drafts.quote(board, threadNo, post.no, post.body.plainText.takeIf { withText })

    /** A reply of the user's own was just sent, so the thread has it by now. */
    fun onPosted(postNo: Long) {
        restoredScroll = true
        viewModelScope.launch {
            load()
            jumpTo(postNo)
        }
    }

    fun setMine(postNo: Long, mine: Boolean) {
        app.scope.launch { library.setClaimed(board, threadNo, postNo, mine) }
    }

    /** Shows only one poster; the same ID again shows everyone. */
    fun filterById(posterId: String?) =
        session.update { it.copy(filterPosterId = posterId.takeIf { id -> id != it.filterPosterId }) }

    private var highlightJob: Job? = null
    private var searchJob: Job? = null

    /** Scrolls to a post and lights it up for a moment. Closes the sheet: the jump is what was asked for. */
    fun jumpTo(postNo: Long) {
        if (loaded()?.posts?.any { it.no == postNo } != true) return
        session.update { it.copy(previewPath = emptyList(), highlightedPostNo = postNo) }
        unfoldFor(postNo)
        scrollRequest.value = ScrollTarget(postNo, animate = true)
        highlightJob?.cancel()
        highlightJob = viewModelScope.launch {
            delay(HIGHLIGHT_MS)
            session.update { if (it.highlightedPostNo == postNo) it.copy(highlightedPostNo = null) else it }
        }
    }

    /**
     * Query and index change together: a stale index must never meet a new query. When the
     * typing pauses, the first match comes into view.
     */
    fun search(query: String?) {
        session.update { it.copy(searchQuery = query, searchIndex = 0) }
        searchJob?.cancel()
        if (query.isNullOrBlank()) return
        searchJob = viewModelScope.launch {
            delay(SEARCH_PAUSE_MS)
            searchStep(0)
        }
    }

    fun searchStep(delta: Int) {
        val matches = searchMatches(loaded()?.posts ?: return, session.value.searchQuery)
        if (matches.isEmpty()) return
        val next = (session.value.searchIndex + delta).mod(matches.size)
        session.update { it.copy(searchIndex = next) }
        unfoldFor(matches[next])
        scrollRequest.value = ScrollTarget(matches[next], animate = true)
    }

    /** 4chan links stay in the app; others ask first, unless the domain is trusted. */
    fun onLink(url: String): LinkAction {
        Urls.parseInternal(url)?.let { return LinkAction.Internal(it) }
        val now = settings.value
        if (now != null && (!now.confirmBeforeOpeningLinks || Urls.domainOf(url) in now.trustedDomains)) return LinkAction.External(url)
        session.update { it.copy(pendingExternalUrl = url) }
        return LinkAction.Confirm
    }

    fun closeLinkDialog() = session.update { it.copy(pendingExternalUrl = null) }

    fun trustDomain(url: String) {
        val domain = Urls.domainOf(url) ?: return
        app.scope.launch { app.settings.update { it.copy(trustedDomains = it.trustedDomains + domain) } }
    }

    /** Keeps the files of [posts], or of the whole thread. What is already kept is left alone. */
    fun save(posts: List<ThreadPost>? = null) {
        val details = loaded() ?: return
        app.scope.launch { app.vault.save(posts ?: details.posts, details) }
    }

    fun openPostSheet(postNo: Long?) = session.update { it.copy(postSheetFor = postNo) }

    fun toggleTreeView() = session.update { it.copy(treeView = !it.treeView) }

    fun showDeeper(parentNo: Long) = session.update { it.copy(expandedTails = it.expandedTails + parentNo) }

    /** Opens a stubbed post in place for the rest of the visit. */
    fun showFiltered(postNo: Long) = session.update { it.copy(expandedFiltered = it.expandedFiltered + postNo) }

    fun openGallery(open: Boolean) = session.update { it.copy(galleryOpen = open) }

    fun dismissNewPosts() = session.update { it.copy(newPostsAfter = null) }

    fun onVisibleRange(first: Int, last: Int?) {
        // Nothing is on screen before the first rows; the next report after them is the one that counts.
        val rows = lastRows ?: return
        rows.postAt(first)?.let { topVisible.value = it.no }
        // Filtered or as a tree the list is not the thread in reading order, so its bottom row
        // says nothing about how far the user has read.
        val now = session.value
        if (last == null || now.filterPosterId != null || now.treeView) return
        rows.postAt(last)?.let { bottomVisible.value = it.no }
    }

    private companion object {
        const val HIGHLIGHT_MS = 1_500L
        const val SEARCH_PAUSE_MS = 400L

        /** How long the list has to sit still before its position is written down. */
        const val SETTLE_MS = 500L

        /** The switch in the thread's own menu wins over the setting. */
        fun autoRefreshOn(session: Session, settings: Settings): Boolean =
            session.autoRefreshOverride ?: settings.autoRefreshEnabled
    }
}
