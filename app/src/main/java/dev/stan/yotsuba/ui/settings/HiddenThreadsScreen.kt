package dev.stan.yotsuba.ui.settings

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.stan.yotsuba.R
import dev.stan.yotsuba.ui.LocalNav
import dev.stan.yotsuba.ui.components.GroupRow
import dev.stan.yotsuba.ui.components.LargeBar
import dev.stan.yotsuba.ui.components.LocalApp
import dev.stan.yotsuba.ui.components.Message
import dev.stan.yotsuba.ui.components.RowGap
import dev.stan.yotsuba.ui.components.plus
import dev.stan.yotsuba.ui.components.rowShape
import kotlinx.coroutines.launch

/** The threads hidden from a catalog, by number: 4chan has forgotten most of them by now. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HiddenThreadsScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val hidden by app.library.hidden.collectAsStateWithLifecycle(null)
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = { LargeBar(stringResource(R.string.hidden_threads), scroll, nav::back) },
    ) { padding ->
        val threads = hidden ?: return@Scaffold
        if (threads.isEmpty()) {
            return@Scaffold Message(Icons.Rounded.Visibility, stringResource(R.string.no_hidden_threads), Modifier.padding(padding))
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = padding.plus(horizontal = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(RowGap),
        ) {
            itemsIndexed(threads, key = { _, it -> "${it.board}/${it.threadNo}" }) { index, thread ->
                val touch = remember { MutableInteractionSource() }
                Box(Modifier.animateItem()) {
                    GroupRow(
                        "/${thread.board}/ · ${thread.threadNo}",
                        trailing = {
                            TextButton(onClick = { app.scope.launch { app.library.unhide(thread.board, thread.threadNo) } }) {
                                Text(stringResource(R.string.unhide))
                            }
                        },
                        touch = touch,
                        shape = rowShape(touch, index, threads.size),
                    ) { nav.thread(thread.board, thread.threadNo) }
                }
            }
        }
    }
}
