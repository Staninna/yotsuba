package dev.stan.yotsuba.ui.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.BookmarkRemove
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.stan.yotsuba.R
import dev.stan.yotsuba.domain.model.CatalogLayout
import dev.stan.yotsuba.domain.model.CatalogThread
import dev.stan.yotsuba.domain.text.TimeFormat
import dev.stan.yotsuba.domain.text.Urls
import dev.stan.yotsuba.ui.LocalNav
import dev.stan.yotsuba.ui.components.LoadContent
import dev.stan.yotsuba.ui.components.Message
import dev.stan.yotsuba.ui.components.NoMatches
import dev.stan.yotsuba.ui.components.RefreshBox
import dev.stan.yotsuba.ui.components.Sheet
import dev.stan.yotsuba.ui.components.SheetRow
import dev.stan.yotsuba.ui.components.SheetTitle
import dev.stan.yotsuba.ui.components.Thumbnail
import dev.stan.yotsuba.ui.components.copy
import dev.stan.yotsuba.ui.components.errorText
import dev.stan.yotsuba.ui.components.offerUndo
import dev.stan.yotsuba.ui.components.openUrl
import dev.stan.yotsuba.ui.components.rememberHaptics
import dev.stan.yotsuba.ui.components.say
import dev.stan.yotsuba.ui.components.sharedMedia
import dev.stan.yotsuba.ui.theme.postTypography
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** One board's threads. No bar of its own, so it sits in a pager as well as on a screen. */
@Composable
fun CatalogPane(
    board: String,
    model: CatalogViewModel,
    padding: PaddingValues,
    snackbar: SnackbarHostState,
    grid: LazyGridState = rememberCatalogGrid(model),
) {
    val nav = LocalNav.current
    val haptics = rememberHaptics()
    val state by model.state.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf<CatalogEntry?>(null) }
    LoadContent(state, onRetry = { model.retry() }, Modifier.padding(padding)) { s ->
        val order by rememberUpdatedState(s.entries)
        val actions = remember(model, nav) {
            EntryActions(
                onOpen = { t -> nav.threadFrom(board, order.map { it.thread.no }, t.no) },
                onHold = { haptics.longPress(); sheet = it },
                onClear = { model.clearPicture(it.no) },
                onOpenFiltered = { model.openFiltered(it.no) },
            )
        }
        RefreshErrors(s, model, snackbar)
        RefreshBox(s.refreshing, { model.refresh() }, Modifier.fillMaxSize(), top = padding.calculateTopPadding()) {
            when {
                s.entries.isNotEmpty() -> Entries(s, grid, padding, actions, model::closeAbout, board)
                !s.query.isNullOrBlank() -> NoMatches(s.query, Modifier.padding(padding))
                else -> Message(Icons.Rounded.Forum, stringResource(R.string.no_threads), Modifier.padding(padding))
            }
        }
    }
    val scope = rememberCoroutineScope()
    sheet?.let { EntrySheet(it, model, snackbar, scope, onDismiss = { sheet = null }) }
}

@Composable
fun rememberCatalogGrid(model: CatalogViewModel): LazyGridState {
    val (index, offset) = model.scrollPosition
    val grid = rememberLazyGridState(index, offset)
    DisposableEffect(grid) {
        onDispose { model.scrollPosition = grid.firstVisibleItemIndex to grid.firstVisibleItemScrollOffset }
    }
    return grid
}

@Composable
private fun RefreshErrors(s: CatalogContent, model: CatalogViewModel, snackbar: SnackbarHostState) {
    val scope = rememberCoroutineScope()
    val message = s.refreshError?.let { stringResource(R.string.refresh_failed, errorText(it)) }
    LaunchedEffect(s.refreshError) {
        if (message == null) return@LaunchedEffect
        scope.launch { snackbar.say(message) }
        model.onRefreshErrorShown()
    }
}

/** One instance for the whole grid, so an unchanged card skips recomposition. */
private data class EntryActions(
    val onOpen: (CatalogThread) -> Unit,
    val onHold: (CatalogEntry) -> Unit,
    val onClear: (CatalogThread) -> Unit,
    val onOpenFiltered: (CatalogThread) -> Unit,
)

@Composable
private fun Entries(
    s: CatalogContent,
    grid: LazyGridState,
    padding: PaddingValues,
    actions: EntryActions,
    onCloseAbout: () -> Unit,
    board: String,
) {
    val direction = LocalLayoutDirection.current
    val gap = if (s.layout == CatalogLayout.LIST) 2.dp else 8.dp
    LazyVerticalGrid(
        state = grid,
        columns = when (s.layout) {
            CatalogLayout.COMPACT -> GridCells.Adaptive(150.dp)
            CatalogLayout.COMFORTABLE -> GridCells.Adaptive(340.dp)
            CatalogLayout.LIST -> GridCells.Fixed(1)
        },
        contentPadding = PaddingValues(
            start = padding.calculateStartPadding(direction) + 8.dp,
            end = padding.calculateEndPadding(direction) + 8.dp,
            top = padding.calculateTopPadding() + 8.dp,
            bottom = padding.calculateBottomPadding() + 16.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalArrangement = Arrangement.spacedBy(gap),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (s.offline) {
            item(key = "offline", span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    Modifier.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.CloudOff, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.offline_banner), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (s.about != null) {
            item(key = "about", span = { GridItemSpan(maxLineSpan) }) { AboutBoard(board, s.about, onCloseAbout) }
        }
        items(s.entries, key = { it.thread.no }, contentType = { if (it.stub != null) "stub" else s.layout }) { entry ->
            if (entry.stub != null) {
                Text(
                    stringResource(R.string.filtered_by, entry.stub.pattern),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .clickable { actions.onOpenFiltered(entry.thread) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            } else {
                EntryCard(entry, s.layout, actions)
            }
        }
    }
}

@Composable
private fun AboutBoard(board: String, text: String, onClose: () -> Unit) = Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
) {
    Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
            Text("/$board/", style = MaterialTheme.typography.titleSmall)
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
        IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) }
    }
}

@Composable
private fun EntryCard(entry: CatalogEntry, layout: CatalogLayout, actions: EntryActions) {
    val thread = entry.thread
    val shape = RoundedCornerShape(if (layout == CatalogLayout.LIST) 8.dp else 16.dp)
    val card = Modifier
        .fillMaxWidth()
        .then(if (entry.faded) Modifier.alpha(0.4f) else Modifier)
        .clip(shape)
        .background(MaterialTheme.colorScheme.surfaceContainerLow)
        .combinedClickable(onClick = { actions.onOpen(thread) }, onLongClick = { actions.onHold(entry) })
    when (layout) {
        CatalogLayout.COMPACT -> Column(card) {
            Picture(entry, actions, Modifier.fillMaxWidth().aspectRatio(1f))
            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Title(entry, maxLines = 2)
                Excerpt(thread, maxLines = 2)
                Details(entry, short = true)
            }
        }
        CatalogLayout.COMFORTABLE -> Row(card.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Picture(entry, actions, Modifier.size(128.dp).clip(RoundedCornerShape(12.dp)))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Title(entry, maxLines = 2)
                Excerpt(thread, maxLines = 4)
                Details(entry)
            }
        }
        CatalogLayout.LIST -> Row(card.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Picture(entry, actions, Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)))
            Column(Modifier.weight(1f)) {
                Title(entry, maxLines = 1)
                Excerpt(thread, maxLines = 1)
                Details(entry)
            }
        }
    }
}

/** The thread's own opening post carries the same key, so opening the thread carries the picture along. */
@Composable
private fun Picture(entry: CatalogEntry, actions: EntryActions, modifier: Modifier) {
    val url = entry.thread.thumbnailUrl ?: return
    if (!entry.blurred) return Thumbnail(url, null, modifier.sharedMedia(url))
    // The first tap clears the picture; the card gets the next one.
    val label = stringResource(R.string.blurred_picture)
    Box(
        modifier
            .semantics { contentDescription = label }
            .combinedClickable(onClick = { actions.onClear(entry.thread) }, onLongClick = { actions.onHold(entry) }),
    ) { Thumbnail(url, null, Modifier.fillMaxSize().blur(24.dp, BlurredEdgeTreatment.Rectangle)) }
}

@Composable
private fun Title(entry: CatalogEntry, maxLines: Int) {
    val thread = entry.thread
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        val mark = Modifier.size(14.dp)
        if (thread.sticky) Icon(Icons.Rounded.PushPin, stringResource(R.string.sticky), mark, MaterialTheme.colorScheme.primary)
        if (thread.closed) Icon(Icons.Rounded.Lock, stringResource(R.string.closed), mark, MaterialTheme.colorScheme.error)
        if (entry.watched) Icon(Icons.Rounded.Bookmark, stringResource(R.string.watched), mark, MaterialTheme.colorScheme.primary)
        // Without a subject the excerpt would be there twice.
        if (thread.subject != null || thread.excerpt.plainText.isBlank()) {
            Text(
                thread.displayTitle,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

@Composable
private fun Excerpt(thread: CatalogThread, maxLines: Int) {
    val text = thread.excerpt.plainText
    if (text.isBlank()) return
    Text(
        text,
        style = postTypography.bodyMedium,
        color = if (thread.subject == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = if (thread.subject == null) maxLines + 1 else maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Replies and pictures, how fresh it is, and what is new since the last visit. */
@Composable
private fun Details(entry: CatalogEntry, short: Boolean = false) {
    val thread = entry.thread
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        entry.newReplies?.let { new ->
            Text(
                stringResource(if (new.atLeast) R.string.new_at_least else R.string.new_count, new.count),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimary,
                maxLines = 1,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            )
        }
        val counts = if (short) {
            listOf("${thread.replyCount} / ${thread.imageCount}", TimeFormat.relative(thread.lastModified))
        } else {
            listOfNotNull(
                pluralStringResource(R.plurals.replies, thread.replyCount, thread.replyCount),
                pluralStringResource(R.plurals.images, thread.imageCount, thread.imageCount),
                TimeFormat.relative(thread.lastModified),
                entry.references?.linksTo?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.links_to_threads, it, it) },
                entry.references?.referencedBy?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.linked_by_threads, it, it) },
            )
        }
        Text(
            counts.joinToString(" · "),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (short) 1 else 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun EntrySheet(
    entry: CatalogEntry,
    model: CatalogViewModel,
    snackbar: SnackbarHostState,
    /** The pane's own: a snackbar has to outlive the sheet it came from. */
    scope: CoroutineScope,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val thread = entry.thread
    val url = Urls.threadWebUrl(thread.board, thread.no)
    val hidden = stringResource(R.string.thread_hidden)
    val undo = stringResource(R.string.undo)
    val copied = stringResource(R.string.copied)
    Sheet(onDismiss) { close ->
        SheetTitle(thread.displayTitle)
        if (entry.watched) {
            SheetRow(Icons.Rounded.BookmarkRemove, stringResource(R.string.stop_watching)) { close { model.setWatched(thread, false) } }
        } else {
            SheetRow(Icons.Rounded.BookmarkBorder, stringResource(R.string.watch)) { close { model.setWatched(thread, true) } }
        }
        SheetRow(Icons.Rounded.VisibilityOff, stringResource(R.string.hide_thread)) {
            close {
                model.setHidden(thread.no, true)
                scope.launch { snackbar.offerUndo(hidden, undo) { model.setHidden(thread.no, false) } }
            }
        }
        SheetRow(Icons.Rounded.Link, stringResource(R.string.copy_link)) {
            close { scope.launch { clipboard.copy(url); snackbar.say(copied) } }
        }
        SheetRow(Icons.AutoMirrored.Rounded.OpenInNew, stringResource(R.string.open_in_browser)) { close { context.openUrl(url) } }
    }
}
