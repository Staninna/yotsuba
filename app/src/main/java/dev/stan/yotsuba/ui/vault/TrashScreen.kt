package dev.stan.yotsuba.ui.vault

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.stan.yotsuba.R
import dev.stan.yotsuba.ui.LocalNav
import dev.stan.yotsuba.ui.components.ConfirmDialog
import dev.stan.yotsuba.ui.components.IconButton
import dev.stan.yotsuba.ui.components.LargeBar
import dev.stan.yotsuba.ui.components.LoadingScreen
import dev.stan.yotsuba.ui.components.LocalApp
import dev.stan.yotsuba.ui.components.Message
import dev.stan.yotsuba.ui.components.rememberHaptics
import kotlinx.coroutines.launch

/** What was thrown away in the last week. A tap picks files; the buttons act on those, or on all of them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val haptics = rememberHaptics()
    val trash by app.vault.trash.collectAsStateWithLifecycle(null)
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var deleting by remember { mutableStateOf<List<String>?>(null) }
    val all = trash.orEmpty()
    val picked = all.map { it.id }.filter { it in selected }
    val target = picked.ifEmpty { all.map { it.id } }
    BackHandler(enabled = picked.isNotEmpty()) { selected = emptySet() }

    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeBar(
                if (picked.isEmpty()) stringResource(R.string.trash) else pluralStringResource(R.plurals.selected, picked.size, picked.size),
                scroll, nav::back,
            ) {
                if (target.isNotEmpty()) {
                    IconButton(onClick = {
                        haptics.confirm()
                        app.scope.launch { app.vault.restore(target) }
                        selected = emptySet()
                    }) { Icon(Icons.Rounded.RestoreFromTrash, stringResource(R.string.restore)) }
                    IconButton(onClick = { deleting = target }) {
                        Icon(Icons.Rounded.DeleteForever, stringResource(if (picked.isEmpty()) R.string.empty_trash else R.string.delete))
                    }
                }
            }
        },
    ) { padding ->
        when {
            trash == null -> LoadingScreen(Modifier.padding(padding))
            all.isEmpty() -> Message(
                Icons.Rounded.DeleteOutline, stringResource(R.string.trash_empty), Modifier.padding(padding), stringResource(R.string.trash_hint),
            )
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(110.dp),
                contentPadding = padding,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(stringResource(R.string.trash_hint), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
                }
                items(all, key = { it.id }) { media ->
                    MediaTile(
                        media, app.vault.picture(media), selected = media.id in selected,
                        onClick = {
                            haptics.tick()
                            selected = if (media.id in selected) selected - media.id else selected + media.id
                        },
                    )
                }
            }
        }
    }
    deleting?.let { ids ->
        ConfirmDialog(
            title = stringResource(if (picked.isEmpty()) R.string.empty_trash else R.string.delete),
            text = pluralStringResource(R.plurals.delete_for_good, ids.size, ids.size),
            confirm = stringResource(R.string.delete),
            onConfirm = { app.scope.launch { app.vault.purge(ids) } },
            onDismiss = { deleting = null; selected = emptySet() },
        )
    }
}
