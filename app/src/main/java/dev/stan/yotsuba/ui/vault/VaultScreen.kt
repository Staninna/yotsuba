package dev.stan.yotsuba.ui.vault

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.stan.yotsuba.R
import dev.stan.yotsuba.domain.model.MediaKind
import dev.stan.yotsuba.domain.model.PostHit
import dev.stan.yotsuba.domain.model.SavedMedia
import dev.stan.yotsuba.domain.model.VaultFilter
import dev.stan.yotsuba.domain.model.threadKey
import dev.stan.yotsuba.domain.text.TimeFormat
import dev.stan.yotsuba.ui.LocalNav
import dev.stan.yotsuba.ui.components.LoadingScreen
import dev.stan.yotsuba.ui.components.LocalApp
import dev.stan.yotsuba.ui.components.Message
import dev.stan.yotsuba.ui.components.NoMatches
import dev.stan.yotsuba.ui.components.SearchField
import dev.stan.yotsuba.ui.components.SwipeToDelete
import dev.stan.yotsuba.ui.components.cloudStatus
import dev.stan.yotsuba.ui.components.offerUndo
import dev.stan.yotsuba.ui.components.rememberHaptics
import dev.stan.yotsuba.ui.components.say
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

/** How many matching posts show above the files before "all of them" is asked for. */
private const val FEW_HITS = 3

/**
 * The third tab: everything kept, newest first, in one grid. [lastViewed] is the file the
 * viewer showed last, once it has closed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultScreen(padding: PaddingValues, reselected: SharedFlow<Unit>, lastViewed: String?, onLastViewedUsed: () -> Unit) {
    val app = LocalApp.current
    val model = viewModel { VaultViewModel(app) }
    val content by model.content.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val grid = rememberLazyGridState()
    val scroll = TopAppBarDefaults.enterAlwaysScrollBehavior()
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(reselected) { reselected.collect { grid.animateScrollToItem(0) } }
    // The last one that is on goes first: the selection, then the search, then the filters.
    BackHandler(enabled = content?.run { !filter.isEmpty || threads != null } == true) { model.setFilter(VaultFilter()) }
    BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }

    Scaffold(
        modifier = Modifier.padding(bottom = padding.calculateBottomPadding()).nestedScroll(scroll.nestedScrollConnection),
        contentWindowInsets = TopAppBarDefaults.windowInsets,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Column {
                val picked = content?.shown.orEmpty().filter { it.id in selected }
                if (picked.isNotEmpty()) {
                    SelectionBar(picked, content?.shown.orEmpty(), model, snackbar, scope) { selected = it }
                } else {
                    TopAppBar(
                        scrollBehavior = scroll,
                        colors = TopAppBarDefaults.topAppBarColors(scrolledContainerColor = MaterialTheme.colorScheme.surface),
                        title = {
                            SearchField(
                                content?.query.orEmpty(), model::search, stringResource(R.string.search_vault),
                                Modifier.fillMaxWidth().padding(end = 4.dp), clearOnBack = true,
                            )
                        },
                        actions = {
                            VaultMenu(content, model, snackbar)
                            val nav = LocalNav.current
                            IconButton(onClick = nav::settings) { Icon(Icons.Rounded.Settings, stringResource(R.string.settings)) }
                        },
                    )
                }
                content?.takeIf { !it.isEmpty }?.let { FilterChips(it, model) }
            }
        },
    ) { inner ->
        val now = content
        when {
            now == null -> LoadingScreen(Modifier.padding(inner))
            now.threads != null -> ThreadList(now.threads, now.query, model, inner, snackbar)
            else -> VaultGrid(now, model, grid, inner, selected, lastViewed, onLastViewedUsed) { selected = it }
        }
    }
}

@Composable
private fun VaultMenu(content: VaultContent?, model: VaultViewModel, snackbar: SnackbarHostState) = Box {
    val app = LocalApp.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    var open by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            // On the app's scope: leaving this screen must not stop it halfway.
            val added = app.scope.async { model.add(uris) }.await()
            snackbar.say(resources.getQuantityString(R.plurals.added_files, added, added))
        }
    }
    IconButton(onClick = { open = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more)) }
    DropdownMenu(open, onDismissRequest = { open = false }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.shuffle)) },
            enabled = content?.shown?.isNotEmpty() == true,
            onClick = { open = false; content?.let { nav.shuffle(it.filter, it.query) } },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.add_files)) },
            onClick = { open = false; picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageAndVideo)) },
        )
        DropdownMenuItem(text = { Text(stringResource(R.string.trash)) }, onClick = { open = false; nav.trash() })
    }
}

/** Takes the search bar's place while files are selected. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionBar(
    picked: List<SavedMedia>,
    all: List<SavedMedia>,
    model: VaultViewModel,
    snackbar: SnackbarHostState,
    /** The screen's own: this bar is gone the moment the selection is. */
    scope: CoroutineScope,
    onSelect: (Set<String>) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val haptics = rememberHaptics()
    val undo = stringResource(R.string.undo)
    val inGallery = stringResource(R.string.saved_to_gallery)
    val failed = stringResource(R.string.file_not_available)
    TopAppBar(
        navigationIcon = { IconButton(onClick = { onSelect(emptySet()) }) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) } },
        title = { Text(pluralStringResource(R.plurals.selected, picked.size, picked.size)) },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        actions = {
            IconButton(onClick = { onSelect(all.mapTo(HashSet()) { it.id }) }) { Icon(Icons.Rounded.SelectAll, stringResource(R.string.select_all)) }
            IconButton(onClick = {
                scope.launch {
                    val intent = model.share(picked)
                    if (intent != null) context.startActivity(intent) else snackbar.say(failed)
                }
            }) { Icon(Icons.Rounded.Share, stringResource(R.string.share)) }
            IconButton(onClick = {
                scope.launch {
                    val done = model.toGallery(picked)
                    snackbar.say(if (done) inGallery else failed)
                }
            }) { Icon(Icons.Rounded.PhotoLibrary, stringResource(R.string.save_to_gallery)) }
            IconButton(onClick = {
                val ids = picked.map { it.id }
                haptics.confirm()
                model.moveToTrash(ids)
                onSelect(emptySet())
                val message = resources.getQuantityString(R.plurals.trashed, ids.size, ids.size)
                scope.launch { snackbar.offerUndo(message, undo) { model.restore(ids) } }
            }) { Icon(Icons.Rounded.Delete, stringResource(R.string.delete)) }
        },
    )
}

@Composable
private fun FilterChips(content: VaultContent, model: VaultViewModel) = Row(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    // Its own ground: the pictures scroll by underneath.
    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
        .horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
) {
    val filter = content.filter
    val threadsOpen = content.threads != null
    if (filter.thread != null) {
        InputChip(
            selected = true,
            onClick = { model.setFilter(filter.copy(thread = null)) },
            label = { Text(content.threadTitle.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            trailingIcon = { Icon(Icons.Rounded.Close, stringResource(R.string.clear)) },
            modifier = Modifier.widthIn(max = 220.dp),
        )
    }
    MediaKind.entries.forEach { kind ->
        val on = filter.kind == kind && !threadsOpen
        FilterChip(
            selected = on,
            onClick = { model.setFilter(filter.copy(kind = if (on) null else kind)) },
            label = { Text(stringResource(kind.label)) },
            leadingIcon = if (on) ({ Icon(Icons.Rounded.Check, null) }) else null,
        )
    }
    if (content.boards.size > 1 && filter.thread == null) BoardChip(content.boards, filter, threadsOpen, model)
    FilterChip(
        selected = threadsOpen,
        onClick = { model.showThreads(!threadsOpen) },
        label = { Text(stringResource(R.string.threads)) },
        leadingIcon = { Icon(Icons.Rounded.Forum, null) },
    )
}

private val MediaKind.label: Int
    get() = when (this) {
        MediaKind.IMAGES -> R.string.images
        MediaKind.VIDEOS -> R.string.videos
        MediaKind.SOUND -> R.string.with_sound
    }

@Composable
private fun BoardChip(boards: List<String>, filter: VaultFilter, threadsOpen: Boolean, model: VaultViewModel) = Box {
    var open by remember { mutableStateOf(false) }
    FilterChip(
        selected = filter.board != null && !threadsOpen,
        onClick = { open = true },
        label = { Text(filter.board?.let { boardName(it) } ?: stringResource(R.string.boards)) },
    )
    DropdownMenu(open, onDismissRequest = { open = false }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.all_boards)) },
            onClick = { open = false; model.setFilter(filter.copy(board = null)) },
        )
        boards.forEach { board ->
            DropdownMenuItem(
                text = { Text(boardName(board)) },
                onClick = { open = false; model.setFilter(filter.copy(board = board)) },
            )
        }
    }
}

@Composable
private fun boardName(board: String): String = when (board) {
    SavedMedia.LOCAL_BOARD -> stringResource(R.string.imported)
    SavedMedia.UNSORTED_BOARD -> stringResource(R.string.unsorted)
    else -> "/$board/"
}

@Composable
private fun VaultGrid(
    content: VaultContent,
    model: VaultViewModel,
    grid: LazyGridState,
    padding: PaddingValues,
    selected: Set<String>,
    lastViewed: String?,
    onLastViewedUsed: () -> Unit,
    onSelect: (Set<String>) -> Unit,
) {
    val nav = LocalNav.current
    val haptics = rememberHaptics()
    val old = oldVault()?.takeIf { content.query.isEmpty() }
    val status = cloudStatus()?.takeIf { !it.upToDate }
    var allHits by remember(content.query) { mutableStateOf(false) }
    val hits = if (allHits) content.hits else content.hits.take(FEW_HITS)

    LaunchedEffect(lastViewed) {
        if (lastViewed == null) return@LaunchedEffect
        val cell = content.cells.indexOfFirst { it is VaultCell.Tile && it.media.id == lastViewed }
        if (cell >= 0 && grid.layoutInfo.visibleItemsInfo.none { it.key == lastViewed }) {
            // What sits above the files counts as well, or the grid stops a few items short.
            grid.scrollToItem(cell + grid.layoutInfo.totalItemsCount - content.cells.size)
        }
        onLastViewedUsed()
    }

    // The grid holds on to its first item, so a card that appears above it would stay out of sight.
    LaunchedEffect(status != null, old != null) {
        if (grid.firstVisibleItemIndex <= 2 && grid.firstVisibleItemScrollOffset == 0) grid.scrollToItem(0)
    }

    fun toggle(id: String) {
        haptics.tick()
        onSelect(if (id in selected) selected - id else selected + id)
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(110.dp),
        state = grid,
        contentPadding = padding,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (status != null) wide("cloud") {
            StatusLine(status.text, if (status.needsUser) Icons.Rounded.CloudOff else Icons.Rounded.CloudSync, status.needsUser, nav::nextcloud)
        }
        if (old != null) wide("import") { ImportCard(old) }
        if (hits.isNotEmpty()) {
            wide("posts") { Heading(stringResource(R.string.found_posts)) }
            items(hits, key = { "post/${it.board}/${it.threadNo}/${it.postNo}" }, span = { GridItemSpan(maxLineSpan) }, contentType = { "hit" }) { hit ->
                HitRow(hit) { nav.thread(hit.board, hit.threadNo, hit.postNo) }
            }
            if (!allHits && content.hits.size > FEW_HITS) wide("more") {
                TextButton(onClick = { allHits = true }) {
                    Text(pluralStringResource(R.plurals.posts, content.hits.size, content.hits.size))
                }
            }
            if (content.shown.isNotEmpty()) wide("files") { Heading(stringResource(R.string.found_files)) }
        }
        items(
            content.cells,
            key = { if (it is VaultCell.Tile) it.media.id else (it as VaultCell.Month).name },
            span = { if (it is VaultCell.Month) GridItemSpan(maxLineSpan) else GridItemSpan(1) },
            contentType = { it::class },
        ) { cell ->
            when (cell) {
                is VaultCell.Month -> Heading(cell.name)
                is VaultCell.Tile -> MediaTile(
                    cell.media,
                    model.picture(cell.media),
                    selected = if (selected.isEmpty()) null else cell.media.id in selected,
                    onClick = {
                        when {
                            selected.isNotEmpty() -> toggle(cell.media.id)
                            cell.media.error != null -> model.retry(cell.media)
                            else -> nav.vaultViewer(cell.media.id, content.filter, content.query)
                        }
                    },
                    onHold = { haptics.longPress(); onSelect(selected + cell.media.id) },
                )
            }
        }
        // The import card above already says where the files are.
        if (content.shown.isEmpty() && hits.isEmpty() && (old == null || !content.filter.isEmpty)) wide("nothing") {
            val room = Modifier.height(360.dp)
            if (content.query.isNotBlank()) {
                NoMatches(content.query, room)
            } else if (content.filter.isEmpty) {
                Message(Icons.Rounded.PhotoLibrary, stringResource(R.string.vault_empty), room, stringResource(R.string.vault_empty_hint))
            } else {
                Message(Icons.Rounded.PhotoLibrary, stringResource(R.string.no_files), room)
            }
        }
    }
}

/** One item as wide as the grid. */
private fun LazyGridScope.wide(key: String, content: @Composable () -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }, contentType = key) { content() }

@Composable
private fun Heading(text: String) = Text(
    text,
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
)

@Composable
private fun HitRow(hit: PostHit, onClick: () -> Unit) = Column(
    verticalArrangement = Arrangement.spacedBy(2.dp),
    modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
) {
    Text(
        listOfNotNull("/${hit.board}/", hit.threadTitle, hit.name).joinToString(" · "),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Text(marked(hit.snippet, SpanStyle(MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)), maxLines = 3, overflow = TextOverflow.Ellipsis)
}

/** The words that matched, in [style]. */
internal fun marked(snippet: String, style: SpanStyle): AnnotatedString = buildAnnotatedString {
    snippet.split(PostHit.MARK_START).forEachIndexed { index, part ->
        val match = if (index == 0) "" else part.substringBefore(PostHit.MARK_END)
        withStyle(style) { append(match) }
        append(if (index == 0) part else part.substringAfter(PostHit.MARK_END, ""))
    }
}

/** Every thread whose text is kept. */
@Composable
private fun ThreadList(threads: List<KeptRow>, query: String, model: VaultViewModel, padding: PaddingValues, snackbar: SnackbarHostState) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val deleted = stringResource(R.string.kept_thread_deleted)
    val undo = stringResource(R.string.undo)
    if (threads.isEmpty()) {
        val inside = Modifier.padding(padding)
        return if (query.isNotBlank()) NoMatches(query, inside)
        else Message(Icons.Rounded.Forum, stringResource(R.string.no_kept_threads), inside, stringResource(R.string.no_kept_threads_hint))
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        items(threads, key = { threadKey(it.thread.board, it.thread.threadNo) }) { (thread, files) ->
            SwipeToDelete(
                onDelete = {
                    model.deleteThread(thread) { undone -> scope.launch { snackbar.offerUndo(deleted, undo, undone) } }
                },
                modifier = Modifier.animateItem(),
            ) {
                KeptThreadRow(
                    title = thread.title,
                    details = listOf(
                        "/${thread.board}/",
                        pluralStringResource(R.plurals.posts, thread.postCount, thread.postCount),
                        TimeFormat.date(thread.takenAt),
                    ).joinToString(" · "),
                    files = files,
                    onClick = { nav.thread(thread.board, thread.threadNo) },
                    onFiles = { model.setFilter(VaultFilter(thread = threadKey(thread.board, thread.threadNo))) },
                )
            }
        }
    }
}
