package dev.stan.yotsuba.ui.browse

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.stan.yotsuba.AppContainer
import dev.stan.yotsuba.R
import dev.stan.yotsuba.domain.model.Board
import dev.stan.yotsuba.domain.model.BoardCategory
import dev.stan.yotsuba.domain.model.DataResult
import dev.stan.yotsuba.domain.model.Settings
import dev.stan.yotsuba.ui.LocalNav
import dev.stan.yotsuba.ui.components.BlockTitle
import dev.stan.yotsuba.ui.components.FilledTonalButton
import dev.stan.yotsuba.ui.components.IconButton
import dev.stan.yotsuba.ui.components.LargeBar
import dev.stan.yotsuba.ui.components.Load
import dev.stan.yotsuba.ui.components.LoadContent
import dev.stan.yotsuba.ui.components.LocalApp
import dev.stan.yotsuba.ui.components.NoMatches
import dev.stan.yotsuba.ui.components.RowGap
import dev.stan.yotsuba.ui.components.SearchField
import dev.stan.yotsuba.ui.components.offerUndo
import dev.stan.yotsuba.ui.components.plus
import dev.stan.yotsuba.ui.components.rememberHaptics
import dev.stan.yotsuba.ui.components.rowShape
import dev.stan.yotsuba.ui.components.toLoad
import dev.stan.yotsuba.ui.components.valueOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState

data class BoardRow(val board: Board, val favourite: Boolean, val visible: Boolean)

/** [shown] is null when some of the category's boards are hidden and some are not. */
data class BoardSection(val category: BoardCategory, val rows: List<BoardRow>, val shown: Boolean?)

data class BoardsContent(val favourites: List<Board>, val sections: List<BoardSection>, val query: String, val editing: Boolean)

/**
 * The board list for [query]. Editing shows the hidden boards too. A query ranks code matches
 * over title matches and puts the best category first, so "g" finds /g/ before every title
 * with a g in it.
 */
internal fun boardsContent(all: List<Board>, settings: Settings, query: String, editing: Boolean): BoardsContent {
    val shown = boardsMatching(all, query).filter { editing || it.code !in settings.hiddenBoards }
    val order = if (query.isBlank()) BoardCategory.entries else shown.map { it.category }.distinct()
    val byCode = shown.associateBy { it.code }
    return BoardsContent(
        // Their order is the user's own.
        favourites = settings.favouriteBoards.mapNotNull { byCode[it] },
        sections = order.mapNotNull { category ->
            val boards = shown.filter { it.category == category }.ifEmpty { return@mapNotNull null }
            BoardSection(
                category,
                boards.map { BoardRow(it, it.code in settings.favouriteBoards, it.code !in settings.hiddenBoards) },
                categoryShown(category, all, settings.hiddenBoards),
            )
        },
        query = query,
        editing = editing,
    )
}

private fun boardsMatching(all: List<Board>, rawQuery: String): List<Board> {
    val query = rawQuery.trim().trim('/').trim()
    if (query.isEmpty()) return all
    fun rank(b: Board): Int? = when {
        b.code.equals(query, ignoreCase = true) -> 0
        b.code.startsWith(query, ignoreCase = true) -> 1
        b.code.contains(query, ignoreCase = true) -> 2
        b.title.contains(query, ignoreCase = true) -> 3
        else -> null
    }
    return all.mapNotNull { b -> rank(b)?.let { b to it } }.sortedBy { it.second }.map { it.first }
}

internal fun categoryShown(category: BoardCategory, all: List<Board>, hidden: Set<String>): Boolean? {
    val boards = all.filter { it.category == category }
    return when (boards.count { it.code !in hidden }) {
        boards.size -> true
        0 -> false
        else -> null
    }
}

class BoardsViewModel(private val app: AppContainer) : ViewModel() {
    private val boards = MutableStateFlow<DataResult<List<Board>>?>(null)
    private val query = MutableStateFlow("")
    private val editing = MutableStateFlow(false)

    val state: StateFlow<Load<BoardsContent>> = combine(boards, app.settings.settings, query, editing) { boards, settings, query, editing ->
        boards.toLoad { boardsContent(it, settings, query, editing) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Load.Loading)

    init {
        viewModelScope.launch { boards.value = app.imageboard.boards() }
    }

    fun retry() = viewModelScope.launch {
        boards.value = null
        boards.value = app.imageboard.boards(fresh = true)
    }

    fun search(text: String) { query.value = text }

    fun toggleEditing() { editing.value = !editing.value }

    private fun change(transform: (Settings) -> Settings) {
        app.scope.launch { app.settings.update(transform) }
    }

    fun setFavourites(codes: List<String>) = change { it.copy(favouriteBoards = LinkedHashSet(codes)) }

    fun setFavourite(code: String, on: Boolean) =
        change { it.copy(favouriteBoards = if (on) it.favouriteBoards + code else it.favouriteBoards - code) }

    fun toggleVisible(code: String) =
        change { it.copy(hiddenBoards = if (code in it.hiddenBoards) it.hiddenBoards - code else it.hiddenBoards + code) }

    fun hideNsfw() {
        val nsfw = (boards.value as? DataResult.Success)?.value.orEmpty().filterNot { it.worksafe }.map { it.code }
        change { it.copy(hiddenBoards = it.hiddenBoards + nsfw) }
    }

    /** Shows the category when all of it was hidden, hides it otherwise. */
    fun toggleCategory(category: BoardCategory) {
        val all = (boards.value as? DataResult.Success)?.value ?: return
        val codes = all.filter { it.category == category }.map { it.code }.toSet()
        change {
            val show = categoryShown(category, all, it.hiddenBoards) == false
            it.copy(hiddenBoards = if (show) it.hiddenBoards - codes else it.hiddenBoards + codes)
        }
    }
}

/**
 * Every board. [onBack] is null where this stands in for the Browse tab; [onChosen] then goes
 * to the tabs, once there is a favourite to make one of.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoardsScreen(outer: PaddingValues, onBack: (() -> Unit)?, onChosen: (() -> Unit)? = null) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val model = viewModel { BoardsViewModel(app) }
    val state by model.state.collectAsStateWithLifecycle()
    val editing = state.valueOrNull?.editing == true
    val snackbar = remember { SnackbarHostState() }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.padding(bottom = outer.calculateBottomPadding()).nestedScroll(scroll.nestedScrollConnection),
        contentWindowInsets = if (onBack == null) TopAppBarDefaults.windowInsets else ScaffoldDefaults.contentWindowInsets,
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (onChosen != null) {
                ExtendedFloatingActionButton(
                    text = { Text(stringResource(R.string.done)) },
                    // This button hides its text from screen readers; the icon has to say it.
                    icon = { Icon(Icons.Rounded.Check, stringResource(R.string.done)) },
                    onClick = onChosen,
                )
            }
        },
        topBar = {
            LargeBar(stringResource(R.string.boards), scroll, onBack) {
                IconButton(onClick = model::toggleEditing) {
                    if (editing) Icon(Icons.Rounded.Check, stringResource(R.string.done))
                    else Icon(Icons.Rounded.Edit, stringResource(R.string.choose_boards))
                }
                if (onBack == null) {
                    IconButton(onClick = nav::settings) { Icon(Icons.Rounded.Settings, stringResource(R.string.settings)) }
                }
            }
        },
    ) { padding ->
        LoadContent(state, onRetry = { model.retry() }, Modifier.padding(padding)) { BoardList(it, model, padding, snackbar) }
    }
}

private fun favouriteKey(code: String) = "favourite-$code"

@Composable
private fun BoardList(s: BoardsContent, model: BoardsViewModel, padding: PaddingValues, snackbar: SnackbarHostState) {
    val nav = LocalNav.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val removed = stringResource(R.string.favourite_removed)
    val undo = stringResource(R.string.undo)
    val grid = rememberLazyGridState()
    // The tiles follow the finger at once; the settings hear about it when it lets go.
    var order by remember { mutableStateOf(s.favourites) }
    LaunchedEffect(s.favourites) { order = s.favourites }
    fun move(from: Int, to: Int) { order = order.toMutableList().apply { add(to, removeAt(from)) } }
    val reorder = rememberReorderableLazyGridState(grid) { from, to ->
        val a = order.indexOfFirst { favouriteKey(it.code) == from.key }
        val b = order.indexOfFirst { favouriteKey(it.code) == to.key }
        if (a >= 0 && b >= 0) move(a, b)
    }
    val keepOrder = { model.setFavourites(order.map { it.code }) }
    val earlier = stringResource(R.string.move_forward)
    val later = stringResource(R.string.move_back)
    val toggle = { code: String, on: Boolean ->
        haptics.tick()
        val before = s.favourites.map { it.code }
        model.setFavourite(code, on)
        if (!on) scope.launch { snackbar.offerUndo(removed.format(code), undo) { model.setFavourites(before) } }
    }
    LazyVerticalGrid(
        GridCells.Adaptive(104.dp), Modifier.fillMaxSize(), grid,
        contentPadding = padding.plus(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        line("search") {
            SearchField(
                s.query, model::search, stringResource(R.string.search_boards),
                Modifier.fillMaxWidth().padding(vertical = 8.dp), clearOnBack = true,
            )
        }
        if (s.editing) {
            line("nsfw") {
                Box { FilledTonalButton(onClick = model::hideNsfw) { Text(stringResource(R.string.hide_nsfw_boards)) } }
            }
        }
        if (s.favourites.isEmpty() && s.query.isBlank() && !s.editing) {
            line("hint") {
                Text(
                    stringResource(R.string.favourites_hint),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
        if (s.sections.isEmpty() && s.query.isNotBlank()) {
            line("none") { NoMatches(s.query, Modifier.height(400.dp)) }
        }
        if (order.isNotEmpty() && !s.editing) {
            val movable = s.query.isBlank() && order.size > 1
            line("favourites") {
                Row(verticalAlignment = Alignment.Bottom) {
                    BlockTitle(stringResource(R.string.favourites), Modifier.weight(1f))
                    if (movable) {
                        Text(
                            stringResource(R.string.hold_to_move),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(end = 16.dp, bottom = 8.dp),
                        )
                    }
                }
            }
            itemsIndexed(order, key = { _, it -> favouriteKey(it.code) }) { index, board ->
                ReorderableItem(reorder, favouriteKey(board.code)) { dragged ->
                    val touch = remember { MutableInteractionSource() }
                    BoardTile(
                        board, dragged, touch, onClick = { nav.catalog(board.code) },
                        modifier = Modifier
                            .longPressDraggableHandle(
                                enabled = movable,
                                interactionSource = touch,
                                onDragStarted = { haptics.longPress() },
                                onDragStopped = { keepOrder() },
                            )
                            .semantics {
                                // Dragging is not for a screen reader.
                                if (movable) customActions = listOfNotNull(
                                    CustomAccessibilityAction(earlier) { move(index, index - 1); keepOrder(); true }.takeIf { index > 0 },
                                    CustomAccessibilityAction(later) { move(index, index + 1); keepOrder(); true }.takeIf { index < order.lastIndex },
                                )
                            },
                    )
                }
            }
        }
        s.sections.forEach { section ->
            line(section.category.name) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BlockTitle(section.category.label, Modifier.weight(1f))
                    if (s.editing) {
                        TriStateCheckbox(
                            state = when (section.shown) {
                                true -> ToggleableState.On
                                false -> ToggleableState.Off
                                null -> ToggleableState.Indeterminate
                            },
                            onClick = { model.toggleCategory(section.category) },
                            modifier = Modifier.padding(end = 12.dp),
                        )
                    }
                }
            }
            itemsIndexed(section.rows, key = { _, it -> it.board.code }, span = { _, _ -> GridItemSpan(maxLineSpan) }) { index, (board, favourite, visible) ->
                BoardLine(
                    board, index, section.rows.size,
                    onClick = { if (s.editing) model.toggleVisible(board.code) else nav.catalog(board.code) },
                ) {
                    if (s.editing) {
                        Checkbox(visible, onCheckedChange = { model.toggleVisible(board.code) })
                    } else {
                        IconButton(onClick = { toggle(board.code, !favourite) }) { FavouriteStar(favourite) }
                    }
                }
            }
        }
    }
}

@Composable
private fun FavouriteStar(on: Boolean) = Icon(
    if (on) Icons.Rounded.Star else Icons.Rounded.StarBorder,
    stringResource(if (on) R.string.remove_favourite else R.string.add_favourite),
    tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
)

/** One item over the whole width of the grid. */
private fun LazyGridScope.line(key: String, content: @Composable () -> Unit) =
    item(key, span = { GridItemSpan(maxLineSpan) }) { content() }

/** Shapes with room for a few letters in the middle. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val Faces = listOf(
    MaterialShapes.Cookie4Sided, MaterialShapes.Cookie6Sided, MaterialShapes.Cookie7Sided, MaterialShapes.Cookie9Sided,
    MaterialShapes.Cookie12Sided, MaterialShapes.Clover8Leaf, MaterialShapes.Pentagon, MaterialShapes.Gem,
    MaterialShapes.Sunny, MaterialShapes.Slanted, MaterialShapes.Arch, MaterialShapes.Ghostish,
)

/** A board's letters on a ground of its own. The letters decide the shape and the colour, so both stay the same. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BoardFace(board: Board, style: TextStyle, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val pick = board.code.hashCode()
    val (ground, ink) = when (pick.mod(5)) {
        0, 1 -> colors.primaryContainer to colors.onPrimaryContainer
        2, 3 -> colors.tertiaryContainer to colors.onTertiaryContainer
        else -> colors.secondaryContainer to colors.onSecondaryContainer
    }
    Box(modifier.background(ground, Faces[pick.mod(Faces.size)].toShape()), Alignment.Center) {
        Text(board.code, style = style, color = ink, maxLines = 1, softWrap = false)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BoardTile(board: Board, dragged: Boolean, touch: MutableInteractionSource, onClick: () -> Unit, modifier: Modifier) = Surface(
    onClick = onClick,
    color = MaterialTheme.colorScheme.surfaceContainer,
    shape = rowShape(touch, index = 0, count = 1),
    shadowElevation = if (dragged) 8.dp else 0.dp,
    interactionSource = touch,
    modifier = modifier.padding(bottom = 8.dp).fillMaxWidth(),
) {
    Column(Modifier.padding(horizontal = 8.dp, vertical = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        BoardFace(board, MaterialTheme.typography.titleLargeEmphasized, Modifier.size(72.dp))
        Text(
            board.title,
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BoardLine(board: Board, index: Int, count: Int, onClick: () -> Unit, trailing: @Composable () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier
            .padding(bottom = RowGap)
            .fillMaxWidth()
            .clip(rowShape(touch, index, count))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(touch, LocalIndication.current, onClick = onClick)
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
    ) {
        BoardFace(board, MaterialTheme.typography.labelLargeEmphasized, Modifier.size(48.dp))
        Column(Modifier.weight(1f)) {
            Text(board.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!board.worksafe) {
                Text(stringResource(R.string.nsfw), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
        }
        trailing()
    }
}
