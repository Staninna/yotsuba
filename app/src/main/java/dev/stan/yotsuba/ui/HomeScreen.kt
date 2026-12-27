package dev.stan.yotsuba.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.PermMedia
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.stan.yotsuba.R
import dev.stan.yotsuba.ui.browse.BrowseScreen
import dev.stan.yotsuba.ui.components.LocalApp
import dev.stan.yotsuba.ui.vault.VaultScreen
import dev.stan.yotsuba.ui.watching.WatchingScreen
import kotlinx.coroutines.flow.MutableSharedFlow

enum class HomeTab(@param:StringRes val label: Int, val icon: ImageVector) {
    BROWSE(R.string.tab_browse, Icons.Rounded.Explore),
    WATCHING(R.string.tab_watching, Icons.Rounded.Bookmarks),
    VAULT(R.string.tab_vault, Icons.Rounded.PermMedia),
}

/** The three tabs. Which one is open lives in [handle], where a notification can reach it. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HomeScreen(handle: SavedStateHandle) {
    val app = LocalApp.current
    val settings by app.settings.settings.collectAsStateWithLifecycle(null)
    val watched by app.library.watched.collectAsStateWithLifecycle(emptyList())
    val unread = watched.sumOf { it.unread }
    val tab by handle.getStateFlow(Nav.TAB, HomeTab.BROWSE).collectAsStateWithLifecycle()
    val lastViewed by handle.getStateFlow<String?>(Nav.LAST_VIEWED, null).collectAsStateWithLifecycle()
    // A tap on the tab that is already open: back to its top.
    val reselected = remember { HomeTab.entries.associateWith { MutableSharedFlow<Unit>(extraBufferCapacity = 1) } }
    val states = rememberSaveableStateHolder()
    BackHandler(enabled = tab != HomeTab.BROWSE) { handle[Nav.TAB] = HomeTab.BROWSE }

    Scaffold(
        // Every tab has a bar of its own to keep clear of the status bar.
        contentWindowInsets = WindowInsets(),
        bottomBar = {
            ShortNavigationBar {
                HomeTab.entries.forEach { entry ->
                    ShortNavigationBarItem(
                        selected = entry == tab,
                        onClick = { if (entry == tab) reselected.getValue(entry).tryEmit(Unit) else handle[Nav.TAB] = entry },
                        icon = {
                            BadgedBox(badge = { if (entry == HomeTab.WATCHING && unread > 0) Badge { Text(if (unread > 99) "99+" else "$unread") } }) {
                                Icon(entry.icon, null)
                            }
                        },
                        label = { Text(stringResource(entry.label)) },
                    )
                }
            }
        },
    ) { padding ->
        val effects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
        AnimatedContent(tab, transitionSpec = { fadeIn(effects) togetherWith fadeOut(effects) }, label = "tab") { shown ->
            states.SaveableStateProvider(shown.name) {
                when (shown) {
                    HomeTab.BROWSE -> settings?.let { BrowseScreen(it.favouriteBoards.toList(), padding, reselected.getValue(shown)) }
                    HomeTab.WATCHING -> WatchingScreen(padding, reselected.getValue(shown))
                    HomeTab.VAULT -> VaultScreen(
                        padding, reselected.getValue(shown), lastViewed,
                        onLastViewedUsed = { handle[Nav.LAST_VIEWED] = null },
                    )
                }
            }
        }
    }
}
