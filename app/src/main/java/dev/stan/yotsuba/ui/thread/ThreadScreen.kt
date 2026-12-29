package dev.stan.yotsuba.ui.thread

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.VerticalAlignBottom
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.FloatingToolbarExitDirection
import androidx.compose.material3.FloatingToolbarScrollBehavior
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.stan.yotsuba.R
import dev.stan.yotsuba.domain.model.ThreadPost
import dev.stan.yotsuba.domain.model.threadDisplayTitle
import dev.stan.yotsuba.domain.text.TimeFormat
import dev.stan.yotsuba.domain.text.Urls
import dev.stan.yotsuba.ui.LocalNav
import dev.stan.yotsuba.ui.Nav
import dev.stan.yotsuba.ui.components.BackButton
import dev.stan.yotsuba.ui.components.Button
import dev.stan.yotsuba.ui.components.Haptics
import dev.stan.yotsuba.ui.components.IconButton
import dev.stan.yotsuba.ui.components.LoadContent
import dev.stan.yotsuba.ui.components.LocalApp
import dev.stan.yotsuba.ui.components.Menu
import dev.stan.yotsuba.ui.components.MenuLine
import dev.stan.yotsuba.ui.components.RefreshBox
import dev.stan.yotsuba.ui.components.SearchField
import dev.stan.yotsuba.ui.components.plus
import dev.stan.yotsuba.ui.components.copy
import dev.stan.yotsuba.ui.components.errorText
import dev.stan.yotsuba.ui.components.openInLibreTube
import dev.stan.yotsuba.ui.components.openUrl
import dev.stan.yotsuba.ui.components.rememberHaptics
import dev.stan.yotsuba.ui.components.say
import dev.stan.yotsuba.ui.components.shareText
import dev.stan.yotsuba.ui.components.valueOrNull
import dev.stan.yotsuba.ui.viewer.detectViewerSwipe
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** How long a scroll waits for the rows that carry its post before it gives up. */
private const val SCROLL_TIMEOUT_MS = 5_000L

/**
 * [lastViewed] is the post whose file the viewer showed last, once it has closed, and [posted] a
 * reply the user has just sent.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThreadScreen(
    board: String,
    threadNo: Long,
    postNo: Long?,
    lastViewed: Long?,
    posted: Long?,
    onLastViewedUsed: () -> Unit,
    onPostedUsed: () -> Unit,
) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val model = viewModel { ThreadViewModel(app, board, threadNo, postNo) }
    val state by model.state.collectAsStateWithLifecycle()
    val content = state.valueOrNull
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val haptics = rememberHaptics()
    var searching by rememberSaveable { mutableStateOf(false) }
    val noAppMessage = stringResource(R.string.no_app_for_link)
    val copiedMessage = stringResource(R.string.copied)
    val savingMessage = stringResource(R.string.saving_files)

    fun openExternal(url: String) {
        if (!context.openUrl(url)) scope.launch { snackbar.say(noAppMessage) }
    }

    fun copy(text: String) {
        scope.launch { clipboard.copy(text); snackbar.say(copiedMessage) }
    }

    fun stopSearch() {
        searching = false
        model.search(null)
    }

    /**
     * The quote is in the draft before the screen that reads it opens. On the main thread by
     * name: a Compose test goes on wherever the database finished, and navigating there crashes.
     */
    fun reply(to: ThreadPost?, withText: Boolean = false) {
        scope.launch(Dispatchers.Main.immediate) {
            if (to != null) model.quoteInReply(to, withText)
            nav.reply(board, threadNo)
        }
    }

    val canReply = content?.canReply == true
    val listActions = remember(model, nav, haptics, canReply) {
        val onNumber: (ThreadPost) -> Unit = if (canReply) { post -> reply(post) } else { post -> copy(post.no.toString()) }
        postActions(model, nav, haptics, context::openInLibreTube, ::openExternal, ::copy, onNumber, inPreview = false)
    }
    val previewActions = remember(model, nav, haptics) {
        postActions(model, nav, haptics, context::openInLibreTube, ::openExternal, ::copy, onNumber = { copy(it.no.toString()) }, inPreview = true)
    }

    ThreadEffects(model, content, list, snackbar, haptics)
    LaunchedEffect(posted) {
        if (posted != null) {
            model.onPosted(posted)
            onPostedUsed()
        }
    }
    LaunchedEffect(lastViewed) {
        if (lastViewed != null) {
            model.onViewerClosed(lastViewed)
            onLastViewedUsed()
        }
    }

    val topBar = TopAppBarDefaults.enterAlwaysScrollBehavior()
    val toolbar = FloatingToolbarDefaults.exitAlwaysScrollBehavior(exitDirection = FloatingToolbarExitDirection.Bottom)
    Scaffold(
        modifier = Modifier.nestedScroll(topBar.nestedScrollConnection).nestedScroll(toolbar),
        snackbarHost = { SnackbarHost(snackbar, Modifier.padding(bottom = 72.dp)) },
        topBar = {
            Column {
                ThreadTopBar(
                    board = board,
                    threadNo = threadNo,
                    content = content,
                    model = model,
                    scrollBehavior = topBar,
                    onBack = nav::back,
                    onSaveAll = { model.save(); scope.launch { snackbar.say(savingMessage) } },
                    onOpenExternal = ::openExternal,
                    onCopy = ::copy,
                )
                if (searching && content != null) {
                    SearchRow(content, model::search, model::searchStep, ::stopSearch)
                }
                if (content != null) StatusRow(content, model, haptics)
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().siblingSwipe(board, threadNo, nav, haptics, snackbar)) {
            LoadContent(state, model::retry) { s ->
                RefreshBox(s.refreshing, model::refresh, padding, Modifier.fillMaxSize()) {
                    ThreadList(s, list, listActions, model, padding.plus(bottom = 88.dp))
                }
                Column(
                    Modifier.align(Alignment.BottomCenter),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    NewBelow(s.rows, list, onJump = { scope.launch { list.jumpTo(it) } })
                    ThreadToolbar(
                        scrollBehavior = toolbar,
                        onReply = if (s.canReply) ({ reply(null) }) else null,
                        onTop = { scope.launch { list.jumpTo(0) } },
                        onBottom = { scope.launch { list.jumpTo(s.rows.lastIndex.coerceAtLeast(0)) } },
                        onRefresh = { model.refresh() },
                        onSearch = { searching = true },
                        onGallery = if (s.mediaPosts.isEmpty()) null else ({ model.openGallery(true) }),
                    )
                }
                BackHandler(enabled = searching && s.preview == null, onBack = ::stopSearch)
                Overlays(s, board, threadNo, model, nav, previewActions, ::reply, ::copy, ::openExternal, context::shareText) {
                    scope.launch { snackbar.say(savingMessage) }
                }
            }
        }
    }
}

/** Ways through the thread, and the one thing to do in it as the button beside them. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ThreadToolbar(
    scrollBehavior: FloatingToolbarScrollBehavior,
    onReply: (() -> Unit)?,
    onTop: () -> Unit,
    onBottom: () -> Unit,
    onRefresh: () -> Unit,
    onSearch: () -> Unit,
    onGallery: (() -> Unit)?,
) {
    val buttons: @Composable RowScope.() -> Unit = {
        IconButton(onClick = onTop) { Icon(Icons.Rounded.VerticalAlignTop, stringResource(R.string.jump_top)) }
        IconButton(onClick = onBottom) { Icon(Icons.Rounded.VerticalAlignBottom, stringResource(R.string.jump_bottom)) }
        IconButton(onClick = onRefresh) { Icon(Icons.Rounded.Refresh, stringResource(R.string.refresh)) }
        IconButton(onClick = onSearch) { Icon(Icons.Rounded.Search, stringResource(R.string.search_thread)) }
        if (onGallery != null) IconButton(onClick = onGallery) { Icon(Icons.Rounded.PhotoLibrary, stringResource(R.string.gallery)) }
    }
    // On the toolbar and not around it: how far it slides away is measured from the edge of what it is in.
    val place = Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 12.dp)
    if (onReply == null) {
        HorizontalFloatingToolbar(expanded = true, modifier = place, scrollBehavior = scrollBehavior, content = buttons)
    } else {
        HorizontalFloatingToolbar(
            expanded = true,
            modifier = place,
            scrollBehavior = scrollBehavior,
            floatingActionButton = {
                FloatingToolbarDefaults.VibrantFloatingActionButton(onClick = onReply) {
                    Icon(Icons.AutoMirrored.Rounded.Reply, stringResource(R.string.reply))
                }
            },
            content = buttons,
        )
    }
}

/** Grows out of the bottom when posts came in below what is on screen, and takes the reader there. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NewBelow(rows: List<ThreadRow>, list: LazyListState, onJump: (Int) -> Unit) {
    val at = rows.indexOfFirst { it is ThreadRow.NewPostsDivider }
    val count = (rows.getOrNull(at) as? ThreadRow.NewPostsDivider)?.count ?: 0
    val below by remember(at, list) {
        derivedStateOf { at >= 0 && (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: Int.MAX_VALUE) < at }
    }
    // Keeps its number while it shrinks away.
    var shown by remember { mutableIntStateOf(count) }
    if (count > 0) shown = count
    val spring = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val fade = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    AnimatedVisibility(
        below,
        enter = scaleIn(spring, transformOrigin = TransformOrigin(0.5f, 1f)) + fadeIn(fade),
        exit = scaleOut(fade, transformOrigin = TransformOrigin(0.5f, 1f)) + fadeOut(fade),
    ) {
        Button(onClick = { onJump(at) }) {
            Icon(Icons.Rounded.ArrowDownward, null, Modifier.size(18.dp))
            Text(stringResource(R.string.new_below, shown), Modifier.padding(start = 8.dp))
        }
    }
}

/** Everything the view model asks of the list and the list tells the view model. */
@Composable
private fun ThreadEffects(model: ThreadViewModel, content: ThreadContent?, list: LazyListState, snackbar: SnackbarHostState, haptics: Haptics) {
    val nav = LocalNav.current
    LifecycleResumeEffect(model) {
        model.onVisible(true)
        onPauseOrDispose { model.onVisible(false) }
    }

    val target by model.scrollTarget.collectAsStateWithLifecycle()
    val rows by rememberUpdatedState(content?.rows)
    // Keyed on the target alone: a poll, a keystroke or a highlight going out must not cancel
    // a scroll on its way. The first rows to arrive need not hold the post yet (a folded run
    // hides it until it unfolds), so this waits for the ones that do, and gives up in the end.
    LaunchedEffect(target) {
        val to = target ?: return@LaunchedEffect
        val index = withTimeoutOrNull(SCROLL_TIMEOUT_MS) {
            snapshotFlow { rows }
                .map { now -> now.orEmpty().indexOfFirst { (it as? ThreadRow.Post)?.post?.no == to.postNo } }
                .first { it >= 0 }
        }
        if (index != null) {
            if (to.animate) {
                list.jumpTo(index)
                haptics.tick()
            } else if (list.layoutInfo.visibleItemsInfo.none { it.index == index }) {
                // Coming back from the viewer the post is usually still there; leave it be.
                list.scrollToItem(index)
            }
        }
        model.onScrolled()
    }

    val media by model.mediaToOpen.collectAsStateWithLifecycle()
    LaunchedEffect(media) {
        val post = media ?: return@LaunchedEffect
        model.onMediaOpened()
        content?.details?.let { nav.threadViewer(it.board, it.threadNo, post) }
    }

    val error = content?.refreshError
    val message = error?.let { stringResource(R.string.refresh_failed, errorText(it)) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(error) {
        if (message == null) return@LaunchedEffect
        // Clearing the error restarts this effect, so the snackbar runs on the screen's scope.
        scope.launch { snackbar.say(message) }
        model.onRefreshErrorShown()
    }

    LaunchedEffect(model, list) {
        snapshotFlow { list.firstVisibleItemIndex to list.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
            .collect { (first, last) -> model.onVisibleRange(first, last) }
    }
}

/**
 * In the list a quote follows the quote-tap setting. In the sheet a tap moves the sheet and a
 * hold jumps the list.
 */
private fun postActions(
    model: ThreadViewModel,
    nav: Nav,
    haptics: Haptics,
    openInLibreTube: (String) -> Boolean,
    openExternal: (String) -> Unit,
    copy: (String) -> Unit,
    onNumber: (ThreadPost) -> Unit,
    inPreview: Boolean,
): PostActions {
    fun openThread(tap: BodyTap.CrossThread) = nav.thread(tap.board, tap.threadNo, tap.postNo)
    fun onHold(post: ThreadPost) {
        haptics.longPress()
        model.openPostSheet(post.no)
    }
    return PostActions(
        onBodyTap = { post, tap ->
            when (tap) {
                is BodyTap.Spoiler -> { haptics.tick(); model.revealSpoiler(post.no, tap.id) }
                is BodyTap.Quote -> if (inPreview) model.openPreview(tap.postNo) else model.onQuoteTap(tap.postNo)
                is BodyTap.CrossThread ->
                    if (inPreview) model.openGhost(tap.board, tap.threadNo, tap.postNo)
                    else if (!model.onCrossThreadTap(tap)) openThread(tap)
                is BodyTap.Deadlink -> model.onDeadlinkTap(tap.postNo)
                // LibreTube takes a video without the question: no browser and no strange site are involved.
                is BodyTap.Link -> if (!openInLibreTube(tap.url)) when (val action = model.onLink(tap.url)) {
                    is LinkAction.Internal -> nav.link(action.link)
                    is LinkAction.External -> openExternal(action.url)
                    LinkAction.Confirm -> {}
                }
            }
        },
        onBodyHold = { post, tap ->
            when (tap) {
                is BodyTap.Quote -> {
                    haptics.longPress()
                    if (inPreview) model.jumpTo(tap.postNo) else model.onQuoteHold(tap.postNo)
                }
                is BodyTap.CrossThread -> { haptics.longPress(); openThread(tap) }
                is BodyTap.Link -> { haptics.longPress(); copy(tap.url) }
                else -> if (!inPreview) onHold(post)
            }
        },
        onMediaTap = model::onMediaTap,
        onMediaHold = { if (model.onMediaHold(it)) haptics.longPress() },
        onReplyTap = if (inPreview) model::openPreview else model::onQuoteTap,
        onReplyHold = {
            haptics.longPress()
            if (inPreview) model.jumpTo(it) else model.onQuoteHold(it)
        },
        onNumberTap = onNumber,
        onPosterIdTap = if (inPreview) null else { post -> model.filterById(post.posterId) },
        onHold = if (inPreview) null else ::onHold,
    )
}

@Composable
private fun rememberDisplay(s: ThreadContent, shared: Boolean): PostDisplay {
    val op = stringResource(R.string.label_op)
    val you = stringResource(R.string.label_you)
    return remember(s.board, s.revealAllSpoilers, s.fullPictures, s.highlightGets, s.quoteLabels, shared) {
        PostDisplay(
            board = s.board,
            revealAll = s.revealAllSpoilers,
            fullPictures = s.fullPictures,
            highlightGets = s.highlightGets,
            quoteLabels = s.quoteLabels.mapValues { (_, label) -> if (label == QuoteLabel.OP) op else you },
            shared = shared,
        )
    }
}

@Composable
private fun ThreadList(s: ThreadContent, state: LazyListState, actions: PostActions, model: ThreadViewModel, padding: PaddingValues) {
    val display = rememberDisplay(s, shared = true)
    // Every post that has come in with a bounce. Scrolling past it again is not an arrival.
    val arrived = remember { mutableSetOf<Long>() }
    LazyColumn(state = state, contentPadding = padding, modifier = Modifier.fillMaxSize()) {
        items(s.rows, key = ::rowKey, contentType = { if (it is ThreadRow.Post && it.post.isOp) "op" else it::class }) { row ->
            when (row) {
                is ThreadRow.Post -> {
                    val ui = s.postStates[row.post.no] ?: PostUiState.Default
                    if (row.post.isOp) {
                        OpeningPost(row.post, ui, display, actions, highlight = s.searchQuery)
                    } else {
                        val new = s.newAfter != null && row.post.no > s.newAfter
                        PostItem(
                            row.post, ui, display, actions,
                            Modifier.threadDepth(row.depth).then(if (new) Modifier.arriving(row.post.no, arrived) else Modifier),
                            highlight = s.searchQuery,
                            card = true,
                        )
                    }
                }
                is ThreadRow.NewPostsDivider ->
                    LineRow(pluralStringResource(R.plurals.new_posts, row.count, row.count), model::dismissNewPosts, strong = true)
                is ThreadRow.EarlierPosts ->
                    LineRow(pluralStringResource(R.plurals.earlier_posts, row.count, row.count), model::showEarlier)
                is ThreadRow.MoreReplies -> Text(
                    pluralStringResource(R.plurals.more_replies, row.count, row.count),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .threadDepth(MAX_TREE_DEPTH)
                        .fillMaxWidth()
                        .clickable { model.showDeeper(row.parentNo) }
                        .padding(12.dp),
                )
                is ThreadRow.Filtered -> Text(
                    stringResource(R.string.filtered_by, row.pattern),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .threadDepth(row.depth)
                        .fillMaxWidth()
                        .clickable { model.showFiltered(row.postNo) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/** Springs up from below the first time a new post is on screen. It only moves the drawing, so the list stays put. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Modifier.arriving(no: Long, arrived: MutableSet<Long>): Modifier {
    val spring = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    val left = remember(no) { Animatable(if (no in arrived) 0f else 1f) }
    LaunchedEffect(no) {
        if (arrived.add(no)) left.animateTo(0f, spring)
    }
    return graphicsLayer {
        translationY = left.value * 64.dp.toPx()
        alpha = (1f - left.value).coerceIn(0f, 1f)
    }
}

private fun rowKey(row: ThreadRow): Any = when (row) {
    is ThreadRow.Post -> row.post.no
    is ThreadRow.NewPostsDivider -> "new"
    is ThreadRow.EarlierPosts -> "earlier"
    is ThreadRow.MoreReplies -> "more-${row.parentNo}"
    is ThreadRow.Filtered -> "filtered-${row.postNo}"
}

private val INDENT = 12.dp

/** Indents a nested reply, with a line for every level it is under. */
@Composable
internal fun Modifier.threadDepth(depth: Int): Modifier {
    if (depth == 0) return this
    val line = MaterialTheme.colorScheme.outlineVariant
    return drawBehind {
        repeat(depth) { level ->
            val x = INDENT.toPx() * (level + 0.5f)
            drawLine(line, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
        }
    }.padding(start = INDENT * depth)
}

/** A line across the list with words in it; tapping makes it go away. */
@Composable
private fun LineRow(label: String, onClick: () -> Unit, strong: Boolean = false) {
    val color = if (strong) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(12.dp),
    ) {
        HorizontalDivider(Modifier.weight(1f), color = color)
        Text(label, style = MaterialTheme.typography.labelLarge, color = color)
        HorizontalDivider(Modifier.weight(1f), color = color)
    }
}

/** A long way goes in one leap to just short of the target; only the last stretch is animated. */
private suspend fun LazyListState.jumpTo(target: Int) {
    if (abs(target - firstVisibleItemIndex) > 25) {
        scrollToItem(if (target > firstVisibleItemIndex) (target - 5).coerceAtLeast(0) else target + 5)
    }
    animateScrollToItem(target)
}

/**
 * A sideways swipe goes to the thread beside this one in the catalog. It takes what no child
 * wanted, so the list keeps its scroll and pull to refresh.
 */
@Composable
private fun Modifier.siblingSwipe(board: String, threadNo: Long, nav: Nav, haptics: Haptics, snackbar: SnackbarHostState): Modifier {
    val scope = rememberCoroutineScope()
    val noNext = stringResource(R.string.no_next_thread)
    val noPrevious = stringResource(R.string.no_previous_thread)
    val gestures = WindowInsets.systemGestures
    // As Android's own gesture does it, so an open search or preview closes first.
    val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    return pointerInput(board, threadNo, nav) {
        fun swipe(forward: Boolean) {
            val beside = nav.neighbours(board, threadNo) ?: return
            val to = if (forward) beside.next else beside.previous
            if (to != null) {
                nav.sibling(board, to, forward)
            } else {
                haptics.reject()
                scope.launch { snackbar.say(if (forward) noNext else noPrevious) }
            }
        }
        detectViewerSwipe(gestures, onBack = { back?.onBackPressed() }, onSwipeLeft = { swipe(true) }, onSwipeRight = { swipe(false) })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThreadTopBar(
    board: String,
    threadNo: Long,
    content: ThreadContent?,
    model: ThreadViewModel,
    scrollBehavior: TopAppBarScrollBehavior,
    onBack: () -> Unit,
    onSaveAll: () -> Unit,
    onOpenExternal: (String) -> Unit,
    onCopy: (String) -> Unit,
) {
    val context = LocalContext.current
    val webUrl = Urls.threadWebUrl(board, threadNo)
    var menu by remember { mutableStateOf(false) }
    val op = content?.details?.posts?.firstOrNull()
    TopAppBar(
        scrollBehavior = scrollBehavior,
        navigationIcon = { BackButton(onBack) },
        title = {
            Column {
                Text(
                    threadDisplayTitle(op?.subject, op?.body?.plainText.orEmpty(), "/$board/$threadNo"),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (content != null) {
                    val replies = (content.details.posts.size - 1).coerceAtLeast(0)
                    val parts = listOfNotNull(
                        "/$board/",
                        pluralStringResource(R.plurals.replies, replies, replies),
                        content.filteredCount.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.filtered, it, it) },
                    )
                    Text(
                        parts.joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        },
        actions = {
            if (content != null) {
                IconButton(onClick = model::toggleWatch) {
                    if (content.watch != null) {
                        Icon(Icons.Rounded.Bookmark, stringResource(R.string.stop_watching), tint = MaterialTheme.colorScheme.primary)
                    } else {
                        Icon(Icons.Rounded.BookmarkBorder, stringResource(R.string.watch))
                    }
                }
            }
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more)) }
            Menu(
                menu, onDismiss = { menu = false },
                content?.run {
                    listOfNotNull(
                        MenuLine.Switch(stringResource(R.string.auto_save), watch?.autoSave == true, model::setAutoSave),
                        if (mediaPosts.isEmpty()) null else MenuLine.Act(stringResource(R.string.save_all_files), onClick = onSaveAll),
                    )
                }.orEmpty(),
                content?.run {
                    listOfNotNull(
                        MenuLine.Switch(stringResource(R.string.tree_view), treeView) { model.toggleTreeView() },
                        unreadOnly?.let { MenuLine.Switch(stringResource(R.string.unread_only), it) { model.toggleUnreadOnly() } },
                        MenuLine.Switch(stringResource(R.string.auto_refresh), autoRefreshEnabled) { model.toggleAutoRefresh() },
                    )
                }.orEmpty(),
                listOf(
                    MenuLine.Act(stringResource(R.string.share)) { context.shareText(webUrl) },
                    MenuLine.Act(stringResource(R.string.copy_link)) { onCopy(webUrl) },
                    MenuLine.Act(stringResource(R.string.open_in_browser)) { onOpenExternal(content?.archiveUrl ?: webUrl) },
                ),
            )
        },
    )
}

/** What is out of the ordinary about the list below: a copy, a filter, answers to the user. */
@Composable
private fun StatusRow(s: ThreadContent, model: ThreadViewModel, haptics: Haptics) {
    val notice = when {
        s.details.offlineCopy -> s.offlineCopyAt?.let { stringResource(R.string.saved_copy_from, TimeFormat.date(it)) }
            ?: stringResource(R.string.saved_copy)
        s.details.archive != null -> stringResource(R.string.archived_from, s.details.archive.label)
        s.archivedNotice -> stringResource(R.string.thread_archived)
        s.details.closed -> stringResource(R.string.closed)
        else -> null
    }
    val answer = s.repliesToMe.lastOrNull()
    if (notice == null && s.filterPosterId == null && answer == null) return
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (notice != null) {
                Text(notice, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f, fill = false).padding(vertical = 6.dp))
            }
            if (s.filterPosterId != null) {
                InputChip(
                    selected = true,
                    onClick = { model.filterById(null) },
                    label = { Text(stringResource(R.string.filter_id, s.filterPosterId)) },
                    trailingIcon = { Icon(Icons.Rounded.Close, stringResource(R.string.clear)) },
                )
            }
            if (answer != null) {
                Text(
                    pluralStringResource(R.plurals.replies_to_you, s.repliesToMe.size, s.repliesToMe.size),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.tertiaryContainer)
                        .combinedClickable(
                            onClick = { model.onQuoteTap(answer) },
                            onLongClick = { haptics.longPress(); model.onQuoteHold(answer) },
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun SearchRow(s: ThreadContent, onQuery: (String) -> Unit, onStep: (Int) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Surface {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchField(s.searchQuery.orEmpty(), onQuery, stringResource(R.string.search_thread), Modifier.weight(1f).focusRequester(focus))
            Text(
                if (s.searchMatches.isEmpty()) "0/0" else "${s.searchIndex + 1}/${s.searchMatches.size}",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 8.dp),
            )
            IconButton(onClick = { onStep(-1) }) { Icon(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.previous_match)) }
            IconButton(onClick = { onStep(1) }) { Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.next_match)) }
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) }
        }
    }
}

/** The sheets and the link dialog, each shown from [s]. */
@Composable
private fun Overlays(
    s: ThreadContent,
    board: String,
    threadNo: Long,
    model: ThreadViewModel,
    nav: Nav,
    previewActions: PostActions,
    reply: (ThreadPost, withText: Boolean) -> Unit,
    copy: (String) -> Unit,
    openExternal: (String) -> Unit,
    share: (String) -> Unit,
    onSaving: () -> Unit,
) {
    // Back steps the sheet back one post before it leaves the thread.
    BackHandler(enabled = s.preview != null, onBack = model::previewBack)
    s.preview?.let { preview ->
        val display = rememberDisplay(s, shared = false)
        QuotePreview(
            preview = preview,
            onDismiss = model::closePreview,
            onBack = model::previewBack,
            onGoTo = model::jumpTo,
            onOpenThread = nav::thread,
            onFocus = model::openPreview,
            onToggleFold = model::toggleReplyFold,
        ) { post ->
            // A ghost's number can belong to a post here as well, whose state is not the ghost's.
            val ui = if (preview.ghost == null) s.postStates[post.no] else null
            PostItem(post, ui ?: PostUiState.Default, display, previewActions)
        }
    }

    s.postSheet?.let { post ->
        PostSheet(
            post = post,
            mine = post.no in s.claimed,
            canFilterById = s.board?.userIds == true,
            onReply = if (s.canReply) ({ withText -> reply(post, withText) }) else null,
            onCopy = copy,
            onShare = { share("${Urls.threadWebUrl(board, threadNo)}#p${post.no}") },
            onSave = { model.save(listOf(post)) },
            onMine = { model.setMine(post.no, it) },
            onFilterById = { model.filterById(post.posterId) },
            onDismiss = { model.openPostSheet(null) },
        )
    }

    if (s.galleryOpen) {
        GallerySheet(
            posts = s.mediaPosts,
            revealAll = s.revealAllSpoilers,
            boardAllowsAudio = s.board?.webmAudio == true,
            onOpen = { model.openMedia(it.no) },
            onSave = { model.save(it); onSaving() },
            onDismiss = { model.openGallery(false) },
        )
    }

    s.pendingExternalUrl?.let { url ->
        LinkDialog(url, onOpen = { openExternal(url) }, onTrust = { model.trustDomain(url) }, onDismiss = model::closeLinkDialog)
    }
}
