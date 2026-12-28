package dev.stan.yotsuba.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dev.stan.yotsuba.ui.browse.BoardsScreen
import dev.stan.yotsuba.ui.browse.CatalogScreen
import dev.stan.yotsuba.ui.components.LocalAnimatedVisibilityScope
import dev.stan.yotsuba.ui.components.LocalApp
import dev.stan.yotsuba.ui.components.LocalSharedTransitionScope
import dev.stan.yotsuba.ui.post.PostScreen
import dev.stan.yotsuba.ui.settings.FiltersScreen
import dev.stan.yotsuba.ui.settings.HiddenThreadsScreen
import dev.stan.yotsuba.ui.settings.NextcloudScreen
import dev.stan.yotsuba.ui.settings.SettingsScreen
import dev.stan.yotsuba.ui.thread.ThreadScreen
import dev.stan.yotsuba.ui.vault.TrashScreen
import dev.stan.yotsuba.ui.viewer.ThreadViewerScreen
import dev.stan.yotsuba.ui.viewer.VaultViewerScreen
import androidx.compose.foundation.layout.PaddingValues
import kotlinx.coroutines.channels.ReceiveChannel

private typealias Transition = AnimatedContentTransitionScope<NavBackStackEntry>

/** Every screen. [arrivals] wait here until there is something to show them in, past the lock too. */
@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppNavHost(arrivals: ReceiveChannel<Arrival>) {
    val controller = rememberNavController()
    val catalog = viewModel { CatalogOrder() }
    val captchas = LocalApp.current.captchas
    val nav = remember(controller, catalog) { Nav(controller, catalog) }
    val here by controller.currentBackStackEntryAsState()
    LaunchedEffect(nav, arrivals) { for (arrival in arrivals) nav.arrive(arrival) }

    val slide = MaterialTheme.motionScheme.fastEffectsSpec<IntOffset>()
    val fade = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    // Screens come in from the right and leave the way they came. A short way: the fade does
    // most of it, and a list that slides across the whole screen has to draw all of it.
    fun forward(side: Int): EnterTransition = slideInHorizontally(slide) { side * it / 8 } + fadeIn(fade)
    fun away(side: Int): ExitTransition = slideOutHorizontally(slide) { -side * it / 8 } + fadeOut(fade)

    /** A picture that grows out of its thumbnail needs the screen around it to stand still. */
    fun Transition.withViewer() = initialState.isViewer || targetState.isViewer

    Surface(color = MaterialTheme.colorScheme.background) {
        WithCaptchaBar(captchas, here.barPlace, onOpen = { nav.resume(it.board, it.threadNo) }) {
            SharedTransitionLayout {
                CompositionLocalProvider(LocalNav provides nav, LocalSharedTransitionScope provides this) {
                    NavHost(
                        controller, startDestination = HomeRoute,
                        enterTransition = { if (withViewer()) fadeIn(fade) else forward(targetState.side) },
                        exitTransition = { if (withViewer()) fadeOut(fade) else away(targetState.side) },
                        popEnterTransition = { if (withViewer()) fadeIn(fade) else forward(-1) },
                        popExitTransition = { if (withViewer()) fadeOut(fade) else away(-1) },
                    ) {
                        screen<HomeRoute> { HomeScreen(it.savedStateHandle) }
                        screen<BoardsRoute> { BoardsScreen(PaddingValues(), onBack = nav::back) }
                        screen<CatalogRoute> { entry ->
                            val route = entry.toRoute<CatalogRoute>()
                            CatalogScreen(route.board, route.search)
                        }
                        screen<ThreadRoute> { entry ->
                            val route = entry.toRoute<ThreadRoute>()
                            val last by entry.savedStateHandle.getStateFlow<String?>(Nav.LAST_VIEWED, null).collectAsStateWithLifecycle()
                            val posted by entry.savedStateHandle.getStateFlow<Long?>(Nav.POSTED, null).collectAsStateWithLifecycle()
                            ThreadScreen(
                                route.board, route.no, route.post, last?.toLongOrNull(), posted,
                                onLastViewedUsed = { entry.savedStateHandle[Nav.LAST_VIEWED] = null },
                                onPostedUsed = { entry.savedStateHandle[Nav.POSTED] = null },
                            )
                        }
                        fullScreen<PostRoute> { entry ->
                            val route = entry.toRoute<PostRoute>()
                            PostScreen(route.board, route.no, captchas)
                        }
                        fullScreen<ThreadViewerRoute> { ThreadViewerScreen(it.toRoute()) }
                        fullScreen<VaultViewerRoute> { VaultViewerScreen(it.toRoute()) }
                        screen<TrashRoute> { TrashScreen() }
                        screen<SettingsRoute> { SettingsScreen() }
                        screen<FiltersRoute> { FiltersScreen() }
                        screen<HiddenThreadsRoute> { HiddenThreadsScreen() }
                        screen<NextcloudRoute> { NextcloudScreen() }
                    }
                }
            }
        }
    }
}

private inline fun <reified T : Any> NavGraphBuilder.screen(crossinline content: @Composable (NavBackStackEntry) -> Unit) =
    fullScreen<T> { entry -> BelowCaptchaBar { content(entry) } }

/** A screen that the captcha bar leaves alone, or lies on top of. */
private inline fun <reified T : Any> NavGraphBuilder.fullScreen(crossinline content: @Composable (NavBackStackEntry) -> Unit) =
    composable<T> { entry -> CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) { content(entry) } }

private val NavBackStackEntry?.barPlace: BarPlace
    get() = when {
        this == null || isViewer -> BarPlace.VIEWER
        destination.hasRoute<PostRoute>() -> BarPlace.POST
        else -> BarPlace.SCREEN
    }

private val NavBackStackEntry.isViewer: Boolean
    get() = destination.hasRoute<ThreadViewerRoute>() || destination.hasRoute<VaultViewerRoute>()

/** The side a screen comes in from: 1 is the right, -1 the left. */
private val NavBackStackEntry.side: Int
    get() = if (destination.hasRoute<ThreadRoute>() && toRoute<ThreadRoute>().side < 0) -1 else 1
