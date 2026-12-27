package dev.stan.yotsuba.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.stan.yotsuba.R
import dev.stan.yotsuba.ui.LocalNav
import dev.stan.yotsuba.ui.components.BackButton
import dev.stan.yotsuba.ui.components.LocalApp
import dev.stan.yotsuba.ui.components.Message
import kotlinx.coroutines.launch

/** The threads hidden from a catalog, by number: 4chan has forgotten most of them by now. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HiddenThreadsScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val hidden by app.library.hidden.collectAsStateWithLifecycle(null)
    Scaffold(
        topBar = { TopAppBar({ Text(stringResource(R.string.hidden_threads)) }, navigationIcon = { BackButton(nav::back) }) },
    ) { padding ->
        val threads = hidden ?: return@Scaffold
        if (threads.isEmpty()) {
            return@Scaffold Message(Icons.Rounded.Visibility, stringResource(R.string.no_hidden_threads), Modifier.padding(padding))
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            items(threads, key = { "${it.board}/${it.threadNo}" }) { thread ->
                ListItem(
                    headlineContent = { Text("/${thread.board}/ · ${thread.threadNo}") },
                    trailingContent = {
                        TextButton(onClick = { app.scope.launch { app.library.unhide(thread.board, thread.threadNo) } }) {
                            Text(stringResource(R.string.unhide))
                        }
                    },
                    modifier = Modifier.animateItem().clickable { nav.thread(thread.board, thread.threadNo) },
                )
            }
        }
    }
}
