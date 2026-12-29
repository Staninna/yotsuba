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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.areStatusBarsVisible
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Comment
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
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
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import dev.stan.yotsuba.ui.components.IconButton
import dev.stan.yotsuba.ui.components.Load
import dev.stan.yotsuba.ui.components.LoadContent
import dev.stan.yotsuba.ui.components.LocalApp
import dev.stan.yotsuba.ui.components.Menu
import dev.stan.yotsuba.ui.components.MenuLine
import dev.stan.yotsuba.ui.components.copy
import dev.stan.yotsuba.ui.components.offerUndo
import dev.stan.yotsuba.ui.components.openInLibreTube
import dev.stan.yotsuba.ui.components.openUrl
import dev.stan.yotsuba.ui.components.rememberHaptics
import dev.stan.yotsuba.ui.components.say
import dev.stan.yotsuba.ui.thread.BodyTap
import dev.stan.yotsuba.ui.thread.LinkDialog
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
 * left opens the replies of the post on screen, right goes back one step. From the side of
 * the screen it is always back.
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
    val gestures = WindowInsets.systemGestures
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
    val leaving = pluralStringResource(R.plurals.leaving_phone, 1, 1)
    // Sent off this phone while they were on screen: the page must not fetch them right back.
    val sentAway = remember { mutableStateSetOf<String>() }
    // A link in a reply that waits for a yes.
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    val actions = remember(model) {
        ViewerActions(
            onSave = { if (model.save(it)) haptics.confirm() },
            onRemove = { page ->
                model.remove(page)
                scope.launch { snackbar.offerUndo(removed, undo) { model.undoRemove(page) } }
            },
            onReplies = { page -> page.postNo?.let { stack.push(ViewerEntry.Panel(it)) } },
            onKeep = { page ->
                sentAway -= page.id
                model.setKeep(page, if (page.keep == true) null else true)
            },
            onSendAway = { page ->
                sentAway += page.id
                model.setKeep(page, false)
                scope.launch { snackbar.offerUndo(leaving, undo) { sentAway -= page.id; model.setKeep(page, page.keep) } }
            },
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                lockPagerOnHorizontalIntent(onLock = { feed.pagerLocked = true }, onRelease = { feed.pagerLocked = false })
            }
            .pointerInput(pip.inPipMode, behaviour.swipeLeftIsBack) {
                if (pip.inPipMode) return@pointerInput
                val back = { if (stack.size > 1) stack.pop() else nav.back() }
                detectViewerSwipe(
                    gestures,
                    onBack = back,
                    onSwipeLeft = if (behaviour.swipeLeftIsBack) back else ({
                        val post = (stack.top as? ViewerEntry.Media)?.let { pages.getOrNull(it.index)?.postNo }
                        if (post != null && post in model.thread.value.byNo) stack.push(ViewerEntry.Panel(post))
                    }),
                    onSwipeRight = back,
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
            val holdBack = state.setup.holdBack || page.id in sentAway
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
                    holdBack = holdBack,
                    bring = model::bring,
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
                    holdBack = holdBack,
                    bring = model::bring,
                    onTap = feed::toggleChrome,
                    onHold = onHold,
                )
            }
        }
        if (current != null) Chrome(chrome, current, pages.size, thread, feed, pip, model, actions, state.cloud, snackbar)
        Panels(stack, thread, state.setup.fullPictures, onMedia = { postNo ->
            val index = pages.indexOfFirst { it.postNo == postNo && it.threadNo == current?.threadNo }
            if (index >= 0) stack.push(ViewerEntry.Media(index))
        }, onLink = { tap ->
            when (tap) {
                is BodyTap.CrossThread -> nav.thread(tap.board, tap.threadNo, tap.postNo)
                is BodyTap.Link -> Urls.parseInternal(tap.url)?.let(nav::link) ?: scope.launch {
                    when {
                        context.openInLibreTube(tap.url) -> {}
                        model.trusts(tap.url) -> context.openUrl(tap.url)
                        else -> asking = tap.url
                    }
                }
                else -> {}
            }
        })
        asking?.let { url ->
            LinkDialog(url, onOpen = { context.openUrl(url) }, onTrust = { model.trustDomain(url) }, onDismiss = { asking = null })
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = TOOLBAR_SPACE))
    }
}

/** What happens around the pages: hiding controls, fetching ahead, the screen staying on. */
@OptIn(ExperimentalLayoutApi::class)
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
    // Remembered, because every call makes a new one, and a new key below shows the bars again.
    val bars = remember(view) { (view.context as? Activity)?.window?.let { WindowCompat.getInsetsController(it, view) } } ?: return
    DisposableEffect(bars) {
        val light = bars.isAppearanceLightStatusBars
        // The other behaviour, bars that only peek in, switches Android's back gesture off while they are hidden.
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
        onDispose {
            bars.isAppearanceLightStatusBars = light
            bars.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    LaunchedEffect(bars, chrome, stack.onMedia) {
        if (stack.onMedia) bars.isAppearanceLightStatusBars = false
        if (chrome || !stack.onMedia) bars.show(WindowInsetsCompat.Type.systemBars()) else bars.hide(WindowInsetsCompat.Type.systemBars())
    }
    // Swiped in by hand they would stay over the picture. The controls come along, and take them away again.
    val swipedIn = WindowInsets.areStatusBarsVisible
    LaunchedEffect(swipedIn) { if (swipedIn && stack.onMedia) feed.chromeVisible = true }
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
    /** Keeps the file on this phone whatever the settings say, or stops doing so. */
    val onKeep: (ViewerPage) -> Unit,
    /** Leaves the file to Nextcloud. */
    val onSendAway: (ViewerPage) -> Unit,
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
    cloud: Boolean,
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
                // Around the button, which would cut the badge off at its round edge, and moved back onto the icon.
                BadgedBox(badge = { if (replies > 0) Badge(Modifier.offset((-12).dp, 12.dp).clearAndSetSemantics {}) { Text("$replies") } }) {
                    IconButton(onClick = { actions.onReplies(page) }) {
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
            MoreMenu(page, feed, pip, model, actions.takeIf { cloud && page.vaultId != null }, snackbar, scope)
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
    /** Null for a file that has no other place to be. */
    space: ViewerActions?,
    snackbar: SnackbarHostState,
    scope: CoroutineScope,
) {
    val clipboard = LocalClipboard.current
    val copied = stringResource(R.string.copied)
    val inGallery = stringResource(R.string.saved_to_gallery)
    val failed = stringResource(R.string.file_not_available)
    DisposableEffect(feed) { onDispose { feed.menuOpen = false } }
    Box {
        IconButton(onClick = { feed.menuOpen = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more)) }
        Menu(
            feed.menuOpen, onDismiss = { feed.menuOpen = false },
            listOf(
                MenuLine.Switch(stringResource(R.string.auto_advance), ViewerChoices.autoAdvance) { ViewerChoices.autoAdvance = it },
                MenuLine.Act(stringResource(R.string.picture_in_picture)) { pip.enter(page.pipInfo, feed.playbackOn) },
            ),
            listOfNotNull(
                space?.let { MenuLine.Switch(stringResource(R.string.keep_here), page.keep == true) { _ -> it.onKeep(page) } },
                space?.takeIf { page.file != null }?.let { MenuLine.Act(stringResource(R.string.remove_from_phone)) { it.onSendAway(page) } },
            ),
            listOfNotNull(
                MenuLine.Act(stringResource(R.string.save_to_gallery)) { scope.launch { snackbar.say(if (model.toGallery(page)) inGallery else failed) } },
                page.url?.let { MenuLine.Act(stringResource(R.string.copy_file_url)) { scope.launch { clipboard.copy(it); snackbar.say(copied) } } },
            ),
        )
    }
}
