package dev.stan.yotsuba.ui.watching

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.BookmarkRemove
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.stan.yotsuba.R
import dev.stan.yotsuba.domain.model.Bookmark
import dev.stan.yotsuba.domain.model.BookmarkSortOrder
import dev.stan.yotsuba.domain.model.BookmarkState
import dev.stan.yotsuba.domain.model.HistoryEntry
import dev.stan.yotsuba.domain.model.threadKey
import dev.stan.yotsuba.domain.text.TimeFormat
import dev.stan.yotsuba.ui.LocalNav
import dev.stan.yotsuba.ui.components.BackButton
import dev.stan.yotsuba.ui.components.ConfirmDialog
import dev.stan.yotsuba.ui.components.LoadingScreen
import dev.stan.yotsuba.ui.components.LocalApp
import dev.stan.yotsuba.ui.components.Message
import dev.stan.yotsuba.ui.components.NoMatches
import dev.stan.yotsuba.ui.components.RefreshBox
import dev.stan.yotsuba.ui.components.SearchField
import dev.stan.yotsuba.ui.components.Sheet
import dev.stan.yotsuba.ui.components.SheetRow
import dev.stan.yotsuba.ui.components.SheetTitle
import dev.stan.yotsuba.ui.components.SwipeToDelete
import dev.stan.yotsuba.ui.components.Thumbnail
import dev.stan.yotsuba.ui.components.offerUndo
import dev.stan.yotsuba.ui.components.rememberHaptics
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

private const val WATCHED = 0
private const val HISTORY = 1

/** The second tab: the threads the user watches, and the ones they have read. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WatchingScreen(padding: PaddingValues, reselected: SharedFlow<Unit>) {
    val app = LocalApp.current
    val model = viewModel { WatchingViewModel(app) }
    val watched by model.watched.collectAsStateWithLifecycle()
    val history by model.history.collectAsStateWithLifecycle()
    val checking by model.checking.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(WATCHED) }
    var searching by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val watchedList = rememberLazyListState()
    val historyList = rememberLazyListState()
    val scroll = TopAppBarDefaults.enterAlwaysScrollBehavior()

    LifecycleResumeEffect(model) {
        model.onVisible()
        onPauseOrDispose {}
    }
    LaunchedEffect(reselected, tab) {
        reselected.collect { (if (tab == WATCHED) watchedList else historyList).animateScrollToItem(0) }
    }
    fun stopSearch() { searching = false; model.searchHistory("") }
    BackHandler(enabled = searching && tab == HISTORY, onBack = ::stopSearch)

    Scaffold(
        modifier = Modifier.padding(bottom = padding.calculateBottomPadding()).nestedScroll(scroll.nestedScrollConnection),
        contentWindowInsets = TopAppBarDefaults.windowInsets,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Column {
                if (searching && tab == HISTORY) {
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { focus.requestFocus() }
                    TopAppBar(
                        navigationIcon = { BackButton(::stopSearch) },
                        title = {
                            SearchField(
                                history?.query.orEmpty(), model::searchHistory, stringResource(R.string.search_history),
                                Modifier.fillMaxWidth().padding(end = 12.dp).focusRequester(focus),
                            )
                        },
                    )
                } else {
                    TopAppBar(
                        scrollBehavior = scroll,
                        colors = TopAppBarDefaults.topAppBarColors(scrolledContainerColor = MaterialTheme.colorScheme.surface),
                        title = { Title(checking) },
                        actions = {
                            if (tab == WATCHED) WatchedActions(watched, model) else HistoryActions(history, model) { searching = true }
                            val nav = LocalNav.current
                            IconButton(onClick = nav::settings) { Icon(Icons.Rounded.Settings, stringResource(R.string.settings)) }
                        },
                    )
                }
                PrimaryTabRow(tab) {
                    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
                    Tab(tab == WATCHED, onClick = { tab = WATCHED }, text = { Text(stringResource(R.string.watched)) }, unselectedContentColor = quiet)
                    Tab(tab == HISTORY, onClick = { tab = HISTORY }, text = { Text(stringResource(R.string.history)) }, unselectedContentColor = quiet)
                }
            }
        },
    ) { inner ->
        if (tab == WATCHED) WatchedList(watched, checking != null, model, watchedList, inner, snackbar)
        else HistoryList(history, model, historyList, inner, snackbar)
    }
}

@Composable
private fun Title(checking: Checking?) = Column {
    Text(stringResource(R.string.tab_watching))
    if (checking != null && checking.total > 0) {
        Text(
            stringResource(R.string.checking, checking.done, checking.total),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun WatchedActions(content: WatchedContent?, model: WatchingViewModel) = Box {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more)) }
    DropdownMenu(open, onDismissRequest = { open = false }) {
        BookmarkSortOrder.entries.forEach { sort ->
            DropdownMenuItem(
                text = { Text(stringResource(sort.label)) },
                trailingIcon = { if (sort == content?.sort) Icon(Icons.Rounded.Check, null) },
                onClick = { open = false; model.setSort(sort) },
            )
        }
        HorizontalDivider()
        DropdownMenuItem(
            text = { Text(stringResource(R.string.remove_gone)) },
            enabled = content?.anyGone == true,
            onClick = { open = false; model.removeGone() },
        )
    }
}

private val BookmarkSortOrder.label: Int
    get() = when (this) {
        BookmarkSortOrder.UNREAD_FIRST -> R.string.sort_unread
        BookmarkSortOrder.LAST_ACTIVITY -> R.string.sort_activity
        BookmarkSortOrder.BOOKMARKED -> R.string.sort_added
    }

@Composable
private fun HistoryActions(content: HistoryContent?, model: WatchingViewModel, onSearch: () -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    val some = content?.isEmpty == false
    IconButton(onClick = onSearch, enabled = some) { Icon(Icons.Rounded.Search, stringResource(R.string.search_history)) }
    IconButton(onClick = { confirming = true }, enabled = some) { Icon(Icons.Rounded.DeleteSweep, stringResource(R.string.clear_history)) }
    if (confirming) {
        ConfirmDialog(
            title = stringResource(R.string.clear_history),
            text = stringResource(R.string.clear_history_text),
            confirm = stringResource(R.string.clear),
            onConfirm = model::clearHistory,
            onDismiss = { confirming = false },
        )
    }
}

@Composable
private fun WatchedList(
    content: WatchedContent?,
    refreshing: Boolean,
    model: WatchingViewModel,
    list: LazyListState,
    padding: PaddingValues,
    snackbar: SnackbarHostState,
) {
    val nav = LocalNav.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val removed = stringResource(R.string.no_longer_watching)
    val undo = stringResource(R.string.undo)
    var sheet by remember { mutableStateOf<Bookmark?>(null) }
    fun unwatch(b: Bookmark) {
        model.unwatch(b)
        scope.launch { snackbar.offerUndo(removed, undo) { model.rewatch(b) } }
    }
    if (content == null) return LoadingScreen(Modifier.padding(padding))
    if (content.threads.isEmpty()) {
        return Message(
            Icons.Rounded.BookmarkBorder, stringResource(R.string.nothing_watched), Modifier.padding(padding),
            stringResource(R.string.nothing_watched_hint),
        )
    }
    RefreshBox(refreshing, model::refresh, padding, Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = padding) {
            items(content.threads, key = { threadKey(it.board, it.threadNo) }) { b ->
                SwipeToDelete(onDelete = { unwatch(b) }, Modifier.animateItem()) {
                    WatchedRow(
                        b,
                        onClick = { nav.thread(b.board, b.threadNo) },
                        onHold = { haptics.longPress(); sheet = b },
                    )
                }
            }
        }
    }
    // Read from the list, so the switches in the sheet follow what they change.
    val open = sheet?.let { s -> content.threads.firstOrNull { it.board == s.board && it.threadNo == s.threadNo } }
    if (open != null) WatchedSheet(open, model, onUnwatch = { unwatch(open) }, onDismiss = { sheet = null })
}

@Composable
private fun WatchedRow(b: Bookmark, onClick: () -> Unit, onHold: () -> Unit) = ThreadLine(
    thumbnail = b.thumbnailUrl,
    title = b.displayTitle,
    details = listOfNotNull(
        "/${b.board}/",
        pluralStringResource(R.plurals.replies, b.replyCount, b.replyCount),
        pluralStringResource(R.plurals.images, b.imageCount, b.imageCount),
        b.lastActivityAt?.let(TimeFormat::relativeMillis),
    ).joinToString(" · "),
    faded = !b.isLive,
    onClick = onClick,
    onHold = onHold,
) {
    if (b.unread > 0) {
        val spoken = pluralStringResource(R.plurals.unread, b.unread, b.unread)
        Badge(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.semantics { contentDescription = spoken },
        ) { Text("${b.unread}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) }
    }
    when (b.state) {
        BookmarkState.ARCHIVED -> StateLabel(stringResource(R.string.badge_archived))
        BookmarkState.DEAD -> StateLabel(stringResource(R.string.badge_gone))
        BookmarkState.ALIVE, BookmarkState.UNKNOWN -> {}
    }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val quiet = MaterialTheme.colorScheme.onSurfaceVariant
        if (b.autoSave) Icon(Icons.Rounded.Download, stringResource(R.string.auto_save), Modifier.size(16.dp), quiet)
        if (b.pinned) Icon(Icons.Rounded.PushPin, stringResource(R.string.pinned), Modifier.size(16.dp), quiet)
    }
}

@Composable
private fun StateLabel(text: String) =
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun WatchedSheet(b: Bookmark, model: WatchingViewModel, onUnwatch: () -> Unit, onDismiss: () -> Unit) = Sheet(onDismiss) { close ->
    SheetTitle(b.displayTitle)
    SheetRow(Icons.Rounded.PushPin, stringResource(if (b.pinned) R.string.unpin else R.string.pin)) {
        close { model.setPinned(b, !b.pinned) }
    }
    if (b.isLive) {
        ListItem(
            headlineContent = { Text(stringResource(R.string.auto_save)) },
            supportingContent = { Text(stringResource(R.string.auto_save_summary)) },
            leadingContent = { Icon(Icons.Rounded.Download, null) },
            trailingContent = { Switch(b.autoSave, onCheckedChange = null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.toggleable(b.autoSave, role = Role.Switch) { model.setAutoSave(b, it) },
        )
    }
    SheetRow(Icons.Rounded.BookmarkRemove, stringResource(R.string.stop_watching)) { close(onUnwatch) }
}

@Composable
private fun HistoryList(
    content: HistoryContent?,
    model: WatchingViewModel,
    list: LazyListState,
    padding: PaddingValues,
    snackbar: SnackbarHostState,
) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val removed = stringResource(R.string.removed_from_history)
    val undo = stringResource(R.string.undo)
    val inside = Modifier.padding(padding)
    when {
        content == null -> LoadingScreen(inside)
        content.groups.isEmpty() && !content.isEmpty -> NoMatches(content.query, inside)
        content.groups.isEmpty() -> Message(
            icon = Icons.Rounded.History,
            title = stringResource(if (content.recording) R.string.no_history else R.string.history_off),
            modifier = inside,
            text = stringResource(if (content.recording) R.string.no_history_hint else R.string.history_off_hint),
        )
        else -> LazyColumn(Modifier.fillMaxSize(), list, contentPadding = padding) {
            if (!content.recording) item(key = "off") { HistoryOff() }
            content.groups.forEach { (bucket, entries) ->
                item(key = bucket.name) {
                    Text(
                        stringResource(bucket.label),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
                    )
                }
                items(entries, key = { threadKey(it.board, it.threadNo) }) { entry ->
                    SwipeToDelete(
                        onDelete = {
                            model.removeVisit(entry)
                            scope.launch { snackbar.offerUndo(removed, undo) { model.restoreVisit(entry) } }
                        },
                        modifier = Modifier.animateItem(),
                    ) { HistoryRow(entry) { nav.thread(entry.board, entry.threadNo, entry.lastScrollPostNo) } }
                }
            }
        }
    }
}

private val HistoryBucket.label: Int
    get() = when (this) {
        HistoryBucket.TODAY -> R.string.today
        HistoryBucket.YESTERDAY -> R.string.yesterday
        HistoryBucket.THIS_WEEK -> R.string.this_week
        HistoryBucket.OLDER -> R.string.older
    }

@Composable
private fun HistoryRow(entry: HistoryEntry, onClick: () -> Unit) = ThreadLine(
    thumbnail = entry.thumbnailUrl,
    title = entry.displayTitle,
    details = "/${entry.board}/ · ${TimeFormat.relativeMillis(entry.viewedAt)}",
    onClick = onClick,
)

/** Why nothing new shows up here. */
@Composable
private fun HistoryOff() = Surface(
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    shape = RoundedCornerShape(24.dp),
    modifier = Modifier.fillMaxWidth().padding(16.dp),
) {
    Row(Modifier.padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Icon(Icons.Rounded.PauseCircle, null)
        Column {
            Text(stringResource(R.string.history_off), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.history_off_hint), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** A thread in a list: its picture, what it is about, and a column of [marks] on the right. */
@Composable
fun ThreadLine(
    thumbnail: Any?,
    title: String,
    details: String,
    onClick: () -> Unit,
    onHold: (() -> Unit)? = null,
    faded: Boolean = false,
    marks: @Composable () -> Unit = {},
) = Surface(color = MaterialTheme.colorScheme.surface) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onHold)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Thumbnail(thumbnail, null, Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)))
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (faded) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(details, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) { marks() }
    }
}
