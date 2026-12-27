package dev.stan.yotsuba.ui.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.stan.yotsuba.R
import dev.stan.yotsuba.domain.model.CatalogLayout
import dev.stan.yotsuba.domain.model.CatalogSort
import dev.stan.yotsuba.ui.LocalNav
import dev.stan.yotsuba.ui.components.BackButton
import dev.stan.yotsuba.ui.components.LocalApp
import dev.stan.yotsuba.ui.components.SearchField
import dev.stan.yotsuba.ui.components.Sheet
import dev.stan.yotsuba.ui.components.valueOrNull
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

/**
 * The first tab: the favourite boards side by side, a swipe apart. Without any favourites it
 * is the list of all boards. [reselected] fires when the tab is tapped while it is open.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseScreen(favourites: List<String>, padding: PaddingValues, reselected: SharedFlow<Unit>) {
    val nav = LocalNav.current
    // The first star must not take the list away: there may be more to come.
    var choosing by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(favourites.isEmpty()) { if (favourites.isEmpty()) choosing = true }
    if (choosing || favourites.isEmpty()) {
        return BoardsScreen(padding, onBack = null, onChosen = { choosing = false }.takeIf { favourites.isNotEmpty() })
    }
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val pager = rememberPagerState { favourites.size }
    val at = pager.currentPage.coerceAtMost(favourites.lastIndex)
    val board = favourites[at]
    val model = viewModel(key = board) { CatalogViewModel(app, board) }
    val bar = TopAppBarDefaults.enterAlwaysScrollBehavior()
    val grids = remember { mutableMapOf<String, LazyGridState>() }
    LaunchedEffect(reselected, board) { reselected.collect { grids[board]?.animateScrollToItem(0) } }
    Scaffold(
        modifier = Modifier.padding(bottom = padding.calculateBottomPadding()).nestedScroll(bar.nestedScrollConnection),
        contentWindowInsets = TopAppBarDefaults.windowInsets,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Column {
                CatalogBar(board, model, bar, navigation = {}) {
                    IconButton(onClick = nav::settings) { Icon(Icons.Rounded.Settings, stringResource(R.string.settings)) }
                }
                Row(Modifier.background(MaterialTheme.colorScheme.surface), verticalAlignment = Alignment.CenterVertically) {
                    PrimaryScrollableTabRow(at, Modifier.weight(1f), edgePadding = 8.dp, divider = {}) {
                        favourites.forEachIndexed { index, code ->
                            Tab(
                                selected = index == at,
                                onClick = { scope.launch { pager.animateScrollToPage(index) } },
                                text = { Text("/$code/") },
                                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    IconButton(onClick = nav::boards) { Icon(Icons.Rounded.Apps, stringResource(R.string.all_boards)) }
                }
            }
        },
    ) { inner ->
        HorizontalPager(pager, key = { favourites.getOrElse(it) { _ -> "" } }) { page ->
            val code = favourites.getOrNull(page) ?: return@HorizontalPager
            val pane = viewModel(key = code) { CatalogViewModel(app, code) }
            val grid = rememberCatalogGrid(pane)
            grids[code] = grid
            CatalogPane(code, pane, inner, snackbar, grid)
        }
    }
}

/** One board by itself: from the board list, a link or a search. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatalogScreen(board: String, search: String?) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val model = viewModel { CatalogViewModel(app, board, search) }
    val snackbar = remember { SnackbarHostState() }
    val bar = TopAppBarDefaults.enterAlwaysScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(bar.nestedScrollConnection),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { CatalogBar(board, model, bar, navigation = { BackButton(nav::back) }) },
    ) { inner -> CatalogPane(board, model, inner, snackbar) }
}

/** The board's name, or the search once it is open, and how the threads are laid out and sorted. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CatalogBar(
    board: String,
    model: CatalogViewModel,
    scroll: TopAppBarScrollBehavior,
    navigation: @Composable () -> Unit,
    actions: @Composable () -> Unit = {},
) {
    val state by model.state.collectAsStateWithLifecycle()
    val info by model.boardInfo.collectAsStateWithLifecycle()
    val content = state.valueOrNull
    var options by remember { mutableStateOf(false) }
    val query = content?.query
    if (query != null) {
        val focus = remember { FocusRequester() }
        // A search that came with a link is there to be read, not typed over.
        LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }
        BackHandler { model.search(null) }
        TopAppBar(
            scrollBehavior = scroll,
            navigationIcon = { BackButton { model.search(null) } },
            title = {
                SearchField(
                    query, model::search, stringResource(R.string.search_board, board),
                    Modifier.fillMaxWidth().padding(end = 12.dp).focusRequester(focus),
                )
            },
        )
        return
    }
    TopAppBar(
        scrollBehavior = scroll,
        // The tabs below it stay this colour too.
        colors = TopAppBarDefaults.topAppBarColors(scrolledContainerColor = MaterialTheme.colorScheme.surface),
        navigationIcon = navigation,
        title = {
            Column {
                Text(info?.title ?: "/$board/", style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val filtered = content?.filteredCount ?: 0
                if (filtered > 0) {
                    Text(
                        pluralStringResource(R.plurals.filtered, filtered, filtered),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        actions = {
            IconButton(onClick = { model.search("") }, enabled = content != null) {
                Icon(Icons.Rounded.Search, stringResource(R.string.search))
            }
            IconButton(onClick = { options = true }, enabled = content != null) {
                Icon(Icons.Rounded.Tune, stringResource(R.string.view_options))
            }
            actions()
        },
    )
    if (options && content != null) ViewOptions(content, model, onDismiss = { options = false })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ViewOptions(content: CatalogContent, model: CatalogViewModel, onDismiss: () -> Unit) = Sheet(onDismiss) {
    Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.layout), style = MaterialTheme.typography.titleMedium)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            CatalogLayout.entries.forEachIndexed { index, layout ->
                SegmentedButton(
                    selected = layout == content.layout,
                    onClick = { model.setLayout(layout) },
                    shape = SegmentedButtonDefaults.itemShape(index, CatalogLayout.entries.size),
                ) { Text(stringResource(layout.label), maxLines = 1) }
            }
        }
        Text(stringResource(R.string.sort_by), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        CatalogSort.entries.forEach { sort ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .selectable(sort == content.sort, role = Role.RadioButton) { model.setSort(sort) },
            ) {
                RadioButton(sort == content.sort, onClick = null)
                Text(stringResource(sort.label))
            }
        }
    }
}

val CatalogLayout.label: Int
    get() = when (this) {
        CatalogLayout.COMFORTABLE -> R.string.layout_comfortable
        CatalogLayout.COMPACT -> R.string.layout_grid
        CatalogLayout.LIST -> R.string.layout_list
    }

private val CatalogSort.label: Int
    get() = when (this) {
        CatalogSort.BUMP_ORDER -> R.string.sort_bump
        CatalogSort.CREATION_TIME -> R.string.sort_created
        CatalogSort.REPLY_COUNT -> R.string.sort_replies
        CatalogSort.IMAGE_COUNT -> R.string.sort_images
        CatalogSort.REPLIES_PER_HOUR -> R.string.sort_speed
    }
