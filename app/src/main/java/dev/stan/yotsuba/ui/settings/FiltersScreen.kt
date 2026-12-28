package dev.stan.yotsuba.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.stan.yotsuba.R
import dev.stan.yotsuba.data.SettingsStore
import dev.stan.yotsuba.domain.model.Filter
import dev.stan.yotsuba.domain.model.FilterAction
import dev.stan.yotsuba.domain.model.FilterField
import dev.stan.yotsuba.domain.model.FilterMatcher
import dev.stan.yotsuba.domain.model.insertFilter
import dev.stan.yotsuba.domain.model.removeFilter
import dev.stan.yotsuba.domain.model.setFilterEnabled
import dev.stan.yotsuba.domain.model.upsertFilter
import dev.stan.yotsuba.ui.LocalNav
import dev.stan.yotsuba.ui.components.Button
import dev.stan.yotsuba.ui.components.LargeBar
import dev.stan.yotsuba.ui.components.LocalApp
import dev.stan.yotsuba.ui.components.Message
import dev.stan.yotsuba.ui.components.RowGap
import dev.stan.yotsuba.ui.components.Sheet
import dev.stan.yotsuba.ui.components.SheetTitle
import dev.stan.yotsuba.ui.components.SwipeToDelete
import dev.stan.yotsuba.ui.components.SwitchRow
import dev.stan.yotsuba.ui.components.Toggle
import dev.stan.yotsuba.ui.components.offerUndo
import dev.stan.yotsuba.ui.components.plus
import dev.stan.yotsuba.ui.components.rowShape
import java.util.UUID
import kotlinx.coroutines.launch

/** The draft survives a trip to another app to copy an expression from. */
private val FilterSaver = Saver<Filter?, String>(
    save = { filter -> filter?.let { SettingsStore.json.encodeToString(it) } },
    restore = { SettingsStore.json.decodeFromString<Filter>(it) },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FiltersScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val settings by app.settings.settings.collectAsStateWithLifecycle(null)
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val deleted = stringResource(R.string.filter_deleted)
    val undo = stringResource(R.string.undo)
    var draft by rememberSaveable(stateSaver = FilterSaver) { mutableStateOf(null) }

    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        Modifier.nestedScroll(scroll.nestedScrollConnection),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { LargeBar(stringResource(R.string.filters), scroll, nav::back) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                text = { Text(stringResource(R.string.add_filter)) },
                icon = { Icon(Icons.Rounded.Add, stringResource(R.string.add_filter)) },
                onClick = { draft = Filter(id = UUID.randomUUID().toString(), pattern = "") },
            )
        },
    ) { padding ->
        val filters = settings?.filters ?: return@Scaffold
        if (filters.isEmpty()) {
            return@Scaffold Message(
                Icons.Rounded.FilterAlt, stringResource(R.string.no_filters), Modifier.padding(padding), stringResource(R.string.no_filters_hint),
            )
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            // Clear of the button.
            contentPadding = padding.plus(horizontal = 16.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(RowGap),
        ) {
            itemsIndexed(filters, key = { _, it -> it.id }) { index, filter ->
                val touch = remember { MutableInteractionSource() }
                SwipeToDelete(
                    onDelete = {
                        val at = filters.indexOf(filter)
                        app.change { it.removeFilter(filter.id) }
                        scope.launch { snackbar.offerUndo(deleted, undo) { app.change { it.insertFilter(at, filter) } } }
                    },
                    modifier = Modifier.animateItem().clip(rowShape(touch, index, filters.size)),
                ) {
                    FilterRow(filter, touch, onClick = { draft = filter }, onEnable = { on -> app.change { it.setFilterEnabled(filter.id, on) } })
                }
            }
        }
    }

    draft?.let { filter ->
        Sheet(onDismiss = { draft = null }, tall = true) { close ->
            FilterEditor(filter, isNew = settings?.filters?.none { it.id == filter.id } == true, onChange = { draft = it }) {
                app.change { it.upsertFilter(filter) }
                close {}
            }
        }
    }
}

@Composable
private fun FilterRow(filter: Filter, touch: MutableInteractionSource, onClick: () -> Unit, onEnable: (Boolean) -> Unit) = ListItem(
    headlineContent = { Text(filter.pattern, fontFamily = if (filter.isRegex) FontFamily.Monospace else null) },
    supportingContent = {
        val where = filter.boards.joinToString(" ") { "/$it/" }
        Text(listOf(stringResource(filter.field.label), stringResource(filter.action.label), where).filter { it.isNotEmpty() }.joinToString(" · "))
    },
    trailingContent = { Switch(filter.enabled, onCheckedChange = onEnable) },
    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    modifier = Modifier.clickable(touch, LocalIndication.current, onClick = onClick),
)

@Composable
private fun ColumnScope.FilterEditor(filter: Filter, isNew: Boolean, onChange: (Filter) -> Unit, onSave: () -> Unit) {
    val invalid = remember(filter.pattern, filter.isRegex) { filter.error() != null }
    var boards by rememberSaveable { mutableStateOf(filter.boards.joinToString()) }
    var sample by rememberSaveable { mutableStateOf("") }
    SheetTitle(stringResource(if (isNew) R.string.add_filter else R.string.edit_filter))
    Column(
        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        OutlinedTextField(
            value = filter.pattern,
            onValueChange = { onChange(filter.copy(pattern = it)) },
            label = { Text(stringResource(R.string.filter_pattern)) },
            isError = invalid,
            supportingText = if (invalid) ({ Text(stringResource(R.string.filter_regex_invalid)) }) else null,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        SwitchRow(stringResource(R.string.filter_regex), filter.isRegex, { onChange(filter.copy(isRegex = it)) })
        Choice(R.string.filter_field, FilterField.entries, filter.field, { it.label }) { onChange(filter.copy(field = it)) }
        Choice(R.string.filter_action, FilterAction.entries, filter.action, { it.label }) { onChange(filter.copy(action = it)) }
        OutlinedTextField(
            value = boards,
            onValueChange = { boards = it; onChange(filter.copy(boards = boardCodes(it))) },
            label = { Text(stringResource(R.string.filter_boards)) },
            supportingText = { Text(stringResource(R.string.filter_boards_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = sample,
            onValueChange = { sample = it },
            label = { Text(stringResource(R.string.filter_try)) },
            supportingText = if (sample.isEmpty() || filter.pattern.isEmpty()) null else {
                {
                    val hit = remember(filter.pattern, filter.isRegex, sample) { FilterMatcher.test(filter.pattern, filter.isRegex, sample) }
                    Text(stringResource(if (hit) R.string.filter_matches else R.string.filter_no_match))
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = onSave, enabled = filter.pattern.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.save))
        }
    }
}

@Composable
private fun <T> Choice(@StringRes title: Int, options: List<T>, selected: T, label: (T) -> Int, onSelect: (T) -> Unit) = Column {
    Text(stringResource(title), style = MaterialTheme.typography.labelLarge)
    FlowRow(Modifier.selectableGroup(), Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            Toggle(stringResource(label(option)), option == selected, { onSelect(option) }, Modifier.semantics { role = Role.RadioButton })
        }
    }
}

/** The boards in "g, /v/ a": any way of writing a list will do. */
internal fun boardCodes(text: String): Set<String> =
    text.lowercase().split(',', ' ', '/').filterTo(LinkedHashSet()) { it.isNotEmpty() }

private val FilterField.label: Int
    get() = when (this) {
        FilterField.SUBJECT -> R.string.field_subject
        FilterField.COMMENT -> R.string.field_comment
        FilterField.NAME -> R.string.field_name
        FilterField.TRIPCODE -> R.string.field_tripcode
        FilterField.FLAG -> R.string.field_flag
        FilterField.POSTER_ID -> R.string.field_poster_id
        FilterField.FILENAME -> R.string.field_filename
    }

private val FilterAction.label: Int
    get() = when (this) {
        FilterAction.HIDE -> R.string.action_hide
        FilterAction.STUB -> R.string.action_stub
        FilterAction.FADE -> R.string.action_fade
    }
