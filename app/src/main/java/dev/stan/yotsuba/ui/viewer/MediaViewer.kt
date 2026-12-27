package dev.stan.yotsuba.ui.viewer

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Comment
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.stan.yotsuba.R
import dev.stan.yotsuba.domain.model.SaveState
import dev.stan.yotsuba.domain.text.Urls
import dev.stan.yotsuba.ui.LocalNav
import dev.stan.yotsuba.ui.ThreadViewerRoute
import dev.stan.yotsuba.ui.VaultViewerRoute
import dev.stan.yotsuba.ui.components.Load
import dev.stan.yotsuba.ui.components.LoadContent
import dev.stan.yotsuba.ui.components.LocalApp
import dev.stan.yotsuba.ui.components.copy
import dev.stan.yotsuba.ui.components.offerUndo
import dev.stan.yotsuba.ui.components.openUrl
import dev.stan.yotsuba.ui.components.rememberHaptics
import dev.stan.yotsuba.ui.components.say
import dev.stan.yotsuba.ui.thread.BodyTap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val CHROME_HIDE_DELAY_MS = 3_000L

@Composable
fun ThreadViewerScreen(route: ThreadViewerRoute) {
    val app = LocalApp.current
    MediaViewer(viewModel { ViewerViewModel(app, ThreadSource(app, route)) }) { it.postNo?.toString() }
}

@Composable
fun VaultViewerScreen(route: VaultViewerRoute) {
    val app = LocalApp.current
    MediaViewer(viewModel { ViewerViewModel(app, VaultSource(app, route)) }) { it.id }
}

/** [nameOf] is how the screen below knows the page, so it can be scrolled to on the way back. */
@Composable
private fun MediaViewer(model: ViewerViewModel, nameOf: (ViewerPage) -> String?) {
    val nav = LocalNav.current
    val state by model.state.collectAsStateWithLifecycle()
    val ready = state as? Load.Ready
    when {
        ready == null -> Surface(Modifier.fillMaxSize()) { LoadContent(state, onRetry = nav::back) {} }
        // The last file was thrown away.
        ready.value.pages.isEmpty() -> LaunchedEffect(Unit) { nav.back() }
        else -> Feed(ready.value, model, nameOf)
    }
}

/**
 * The files one above the other, and over them the replies. Up and down moves between files,
 * left opens the replies of the post on screen, right goes back one step.
 */
@Composable
private fun Feed(state: ViewerState, model: ViewerViewModel, nameOf: (ViewerPage) -> String?) {
    val nav = LocalNav.current
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val pages by rememberUpdatedState(state.pages)
    val thread by model.thread.collectAsStateWithLifecycle()
    val feed = rememberMediaFeedState(state.start, state.setup.autoplay) { pages.size }
    val stack = rememberViewerStack(state.start, feed::scrollTo)
    val pip = rememberPipController(feed) { pages.lastIndex }
    val current = pages.getOrNull(feed.currentPage)
    val behaviour = state.setup.behaviour
    val chrome = feed.chromeVisible && !pip.inPipMode && stack.onMedia

    ViewerEffects(state, feed, pip, stack, chrome)
    LaunchedEffect(current?.id) {
        if (current == null) return@LaunchedEffect
        stack.syncToPage(feed.currentPage)
        model.onPage(current)
        nameOf(current)?.let(nav::viewing)
    }
    BackHandler(enabled = stack.size > 1) { stack.pop() }

    val removed = stringResource(R.string.moved_to_trash)
    val undo = stringResource(R.string.undo)
    val actions = remember(model) {
        ViewerActions(
            onSave = { if (model.save(it)) haptics.confirm() },
            onRemove = { page ->
                model.remove(page)
                scope.launch { snackbar.offerUndo(removed, undo) { model.undoRemove(page) } }
            },
            onReplies = { page -> page.postNo?.let { stack.push(ViewerEntry.Panel(it)) } },
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                lockPagerOnHorizontalIntent(onLock = { feed.pagerLocked = true }, onRelease = { feed.pagerLocked = false })
            }
            .pointerInput(pip.inPipMode) {
                if (pip.inPipMode) return@pointerInput
                detectViewerSwipe(
                    onSwipeLeft = {
                        val post = (stack.top as? ViewerEntry.Media)?.let { pages.getOrNull(it.index)?.postNo }
                        if (post != null && post in model.thread.value.byNo) stack.push(ViewerEntry.Panel(post))
                    },
                    onSwipeRight = { if (stack.size > 1) stack.pop() else nav.back() },
                )
            },
    ) {
        VerticalPager(
            state = feed.pager,
            key = { pages.getOrNull(it)?.id ?: it },
            userScrollEnabled = stack.onMedia && !pip.inPipMode && !feed.pagerLocked,
            modifier = Modifier.fillMaxSize(),
        ) { index ->
            val page = pages.getOrNull(index) ?: return@VerticalPager
            val selected = feed.currentPage == index
            val onHold = {
                if (behaviour.holdToSave && page.vaultId == null) {
                    haptics.longPress()
                    model.save(page)
                }
            }
            if (page.isVideo) {
                VideoPage(
                    page = page,
                    feed = feed,
                    selected = selected && stack.onMedia,
                    behaviour = behaviour,
                    once = ViewerChoices.autoAdvance,
                    onEnded = { feed.advance(pages.size) },
                    onHold = onHold,
                    chrome = chrome,
                )
            } else {
                ImagePage(
                    page = page,
                    selected = selected && stack.onMedia,
                    playing = feed.playbackOn,
                    muted = ViewerChoices.muted,
                    holdBack = state.setup.holdBack,
                    onTap = feed::toggleChrome,
                    onHold = onHold,
                )
            }
        }
        if (current != null) Chrome(chrome, current, pages.size, thread, feed, pip, model, actions, snackbar)
        Panels(stack, thread, state.setup.fullPictures, onMedia = { postNo ->
            val index = pages.indexOfFirst { it.postNo == postNo && it.threadNo == current?.threadNo }
            if (index >= 0) stack.push(ViewerEntry.Media(index))
        }, onLink = { tap ->
            when (tap) {
                is BodyTap.CrossThread -> nav.thread(tap.board, tap.threadNo, tap.postNo)
                is BodyTap.Link -> Urls.parseInternal(tap.url)?.let(nav::link) ?: context.openUrl(tap.url)
                else -> {}
            }
        })
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = TOOLBAR_SPACE))
    }
}

/** What happens around the pages: hiding controls, fetching ahead, the screen staying on. */
@Composable
private fun ViewerEffects(state: ViewerState, feed: MediaFeedState, pip: PipController, stack: ViewerStack, chrome: Boolean) {
    // Starts over on every touch of a control and waits out a drag of the seek bar or an open menu.
    val held = feed.scrubbing || feed.menuOpen
    LaunchedEffect(feed.chromeVisible, feed.chromeTouches, held) {
        if (feed.chromeVisible && !held) {
            delay(CHROME_HIDE_DELAY_MS)
            feed.chromeVisible = false
        }
    }

    val precacher = rememberPrecacher()
    LaunchedEffect(state.pages, feed.currentPage, state.setup.precache) {
        precacher.retarget(precacheWindow(feed.currentPage, state.setup.precache, state.pages.size).map(state.pages::get))
    }

    val page = state.pages.getOrNull(feed.currentPage)
    LaunchedEffect(pip.inPipMode, page, feed.playbackOn) {
        if (!pip.inPipMode || page == null) return@LaunchedEffect
        if (!stack.onMedia) stack.collapseToMedia(feed.currentPage)
        pip.updateParams(page.pipInfo, feed.playbackOn)
    }

    val view = LocalView.current
    val awake = state.setup.behaviour.keepScreenOn && stack.onMedia && feed.playbackOn && page?.isVideo == true
    DisposableEffect(view, awake) {
        view.keepScreenOn = awake
        onDispose { view.keepScreenOn = false }
    }

    // The status bar's icons go white over the black, and the bars leave with the controls.
    val bars = (view.context as? Activity)?.window?.let { WindowCompat.getInsetsController(it, view) } ?: return
    DisposableEffect(bars) {
        val light = bars.isAppearanceLightStatusBars
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        onDispose {
            bars.isAppearanceLightStatusBars = light
            bars.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    LaunchedEffect(bars, chrome, stack.onMedia) {
        if (stack.onMedia) bars.isAppearanceLightStatusBars = false
        if (chrome || !stack.onMedia) bars.show(WindowInsetsCompat.Type.systemBars()) else bars.hide(WindowInsetsCompat.Type.systemBars())
    }
}

private val ViewerPage.pipInfo get() = PipMediaInfo(width, height, isVideo)

/** The replies, sliding in over the files, which stay alive underneath. */
@Composable
private fun Panels(
    stack: ViewerStack,
    thread: ViewerThread,
    fullPictures: Boolean,
    onMedia: (Long) -> Unit,
    onLink: (BodyTap) -> Unit,
) {
    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    AnimatedContent(
        targetState = stack.top as? ViewerEntry.Panel,
        transitionSpec = {
            if (stack.navForward) slideInHorizontally(spec) { it } togetherWith slideOutHorizontally(spec) { -it / 3 }
            else slideInHorizontally(spec) { -it / 3 } togetherWith slideOutHorizontally(spec) { it }
        },
        label = "replies",
        modifier = Modifier.fillMaxSize(),
    ) { panel ->
        if (panel == null) {
            Box(Modifier.fillMaxSize())
        } else {
            RepliesPanel(
                postNo = panel.rootPostNo,
                thread = thread,
                fullPictures = fullPictures,
                onOpen = { if (it != panel.rootPostNo && it in thread.byNo) stack.push(ViewerEntry.Panel(it)) },
                onMedia = onMedia,
                onLink = onLink,
                onBack = stack::pop,
            )
        }
    }
}

private class ViewerActions(
    val onSave: (ViewerPage) -> Unit,
    val onRemove: (ViewerPage) -> Unit,
    val onReplies: (ViewerPage) -> Unit,
)

/** The name above, the buttons below, within reach of a thumb. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BoxScope.Chrome(
    visible: Boolean,
    page: ViewerPage,
    total: Int,
    thread: ViewerThread,
    feed: MediaFeedState,
    pip: PipController,
    model: ViewerViewModel,
    actions: ViewerActions,
    snackbar: SnackbarHostState,
) {
    val nav = LocalNav.current
    // Up here, where they outlive the buttons: sharing goes on after the controls hide.
    val scope = rememberCoroutineScope()
    var sharing by remember { mutableStateOf(false) }
    val fade = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val move = MaterialTheme.motionScheme.fastSpatialSpec<IntOffset>()
    AnimatedVisibility(visible, enter = fadeIn(fade), exit = fadeOut(fade), modifier = Modifier.align(Alignment.TopCenter)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent)))
                .notifyOnPress(feed::touchChrome)
                .statusBarsPadding()
                .padding(start = 4.dp, end = 16.dp, bottom = 24.dp),
        ) {
            IconButton(onClick = nav::back) { Icon(Icons.Rounded.Close, stringResource(R.string.close), tint = Color.White) }
            Column(Modifier.weight(1f)) {
                Text(
                    page.name + page.ext,
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
                val sound = if (page.soundUrl != null) " · " + stringResource(R.string.sound_post) else ""
                Text(
                    viewerSubtitle(page, feed.currentPage, total) + sound,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.8f),
                    maxLines = 1,
                )
            }
        }
    }
    AnimatedVisibility(
        visible,
        enter = slideInVertically(move) { it } + fadeIn(fade),
        exit = slideOutVertically(move) { it } + fadeOut(fade),
        modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 12.dp),
    ) {
        HorizontalFloatingToolbar(expanded = true, modifier = Modifier.notifyOnPress(feed::touchChrome)) {
            if (page.postNo != null && page.postNo in thread.byNo) {
                val replies = remember(thread, page.postNo) { thread.graph.descendantsOf(page.postNo).size }
                IconButton(onClick = { actions.onReplies(page) }) {
                    BadgedBox(badge = { if (replies > 0) Badge { Text("$replies") } }) {
                        Icon(Icons.AutoMirrored.Rounded.Comment, pluralStringResource(R.plurals.replies, replies, replies))
                    }
                }
            }
            if (page.vaultId != null) {
                IconButton(onClick = { actions.onRemove(page) }) { Icon(Icons.Rounded.Delete, stringResource(R.string.delete)) }
            } else {
                SaveButton(page.save, onSave = { actions.onSave(page) }, onRemove = { actions.onRemove(page) })
            }
            val context = LocalContext.current
            val failed = stringResource(R.string.file_not_available)
            ShareButton(busy = sharing) {
                scope.launch {
                    sharing = true
                    val intent = try {
                        model.share(page)
                    } finally {
                        sharing = false
                    }
                    if (intent != null) context.startActivity(intent) else snackbar.say(failed)
                }
            }
            if (page.vaultId != null && thread.hasPosts) {
                IconButton(onClick = { nav.thread(page.board, page.threadNo, page.postNo) }) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, stringResource(R.string.open_thread))
                }
            }
            MoreMenu(page, feed, pip, model, snackbar, scope)
        }
    }
}

@Composable
private fun SaveButton(state: SaveState?, onSave: () -> Unit, onRemove: () -> Unit) = IconButton(
    onClick = if (state == null || state == SaveState.FAILED) onSave else onRemove,
) {
    when (state) {
        null -> Icon(Icons.Rounded.Download, stringResource(R.string.save_to_vault))
        SaveState.FAILED -> Icon(Icons.Rounded.ErrorOutline, stringResource(R.string.save_failed), tint = MaterialTheme.colorScheme.error)
        SaveState.SAVED -> Icon(Icons.Rounded.DownloadDone, stringResource(R.string.remove_from_vault), tint = MaterialTheme.colorScheme.primary)
        SaveState.QUEUED, SaveState.DOWNLOADING -> Box(contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            Icon(Icons.Rounded.Close, stringResource(R.string.cancel), Modifier.size(12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ShareButton(busy: Boolean, onClick: () -> Unit) = IconButton(onClick, enabled = !busy) {
    if (busy) CircularWavyProgressIndicator(Modifier.size(24.dp)) else Icon(Icons.Rounded.Share, stringResource(R.string.share))
}

@Composable
private fun MoreMenu(
    page: ViewerPage,
    feed: MediaFeedState,
    pip: PipController,
    model: ViewerViewModel,
    snackbar: SnackbarHostState,
    scope: CoroutineScope,
) {
    val clipboard = LocalClipboard.current
    val copied = stringResource(R.string.copied)
    val inGallery = stringResource(R.string.saved_to_gallery)
    val failed = stringResource(R.string.file_not_available)
    fun pick(action: () -> Unit) = { feed.menuOpen = false; action() }
    DisposableEffect(feed) { onDispose { feed.menuOpen = false } }
    Box {
        IconButton(onClick = { feed.menuOpen = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more)) }
        DropdownMenu(feed.menuOpen, onDismissRequest = { feed.menuOpen = false }) {
            val advance = ViewerChoices.autoAdvance
            DropdownMenuItem(
                text = { Text(stringResource(R.string.auto_advance)) },
                trailingIcon = { if (advance) Icon(Icons.Rounded.Check, null) },
                onClick = pick { ViewerChoices.autoAdvance = !advance },
                modifier = Modifier.semantics { toggleableState = ToggleableState(advance) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.picture_in_picture)) },
                onClick = pick { pip.enter(page.pipInfo, feed.playbackOn) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.save_to_gallery)) },
                onClick = pick { scope.launch { snackbar.say(if (model.toGallery(page)) inGallery else failed) } },
            )
            if (page.url != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.copy_file_url)) },
                    onClick = pick { scope.launch { clipboard.copy(page.url); snackbar.say(copied) } },
                )
            }
        }
    }
}
