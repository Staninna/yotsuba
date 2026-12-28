package dev.stan.yotsuba.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.toRoute
import dev.stan.yotsuba.domain.model.Draft
import dev.stan.yotsuba.domain.model.MediaKind
import dev.stan.yotsuba.domain.model.PostAnswer
import dev.stan.yotsuba.domain.model.VaultFilter
import dev.stan.yotsuba.domain.text.Urls
import kotlin.random.Random
import kotlinx.serialization.Serializable

// Where the app can go. Everything a screen needs to start again after the process died is
// in its route.

@Serializable data object HomeRoute

@Serializable data object BoardsRoute

@Serializable data class CatalogRoute(val board: String, val search: String? = null)

/** [side] is how it was reached: 1 swiped to from the thread before it, -1 from the one after. */
@Serializable data class ThreadRoute(val board: String, val no: Long, val post: Long? = null, val side: Int = 0)

/** Writing a reply to a thread, or a new one when [no] is 0. */
@Serializable data class PostRoute(val board: String, val no: Long)

@Serializable data class ThreadViewerRoute(val board: String, val no: Long, val post: Long)

/** The vault from [id] on, narrowed the way the grid was; with a [shuffle] seed, in the order that makes. */
@Serializable data class VaultViewerRoute(
    val id: String,
    val kind: MediaKind? = null,
    val board: String? = null,
    val thread: String? = null,
    val onPhone: Boolean = false,
    val query: String? = null,
    val shuffle: Int? = null,
) {
    constructor(id: String, filter: VaultFilter, query: String?, shuffle: Int? = null) :
        this(id, filter.kind, filter.board, filter.thread, filter.onPhone, query, shuffle)

    val filter: VaultFilter get() = VaultFilter(kind, board, thread, onPhone)
}

@Serializable data object TrashRoute

@Serializable data object SettingsRoute

@Serializable data object FiltersRoute

@Serializable data object HiddenThreadsRoute

@Serializable data object NextcloudRoute

val LocalNav = staticCompositionLocalOf<Nav> { error("No Nav in this composition") }

/** The threads beside one in the catalog it was opened from. */
data class Neighbours(val previous: Long?, val next: Long?)

/** The catalog a thread was opened from. Kept by the activity, as the lock screen takes [Nav] away. */
class CatalogOrder : ViewModel() {
    var board: String? = null
    var threads: List<Long> = emptyList()
}

/** Where something outside the app, such as a link or a notification, wants to go. */
sealed interface Arrival {
    data class Link(val link: Urls.InternalLink) : Arrival
    data object Watching : Arrival
}

@Stable
class Nav(private val controller: NavHostController, private val catalog: CatalogOrder) {

    /** A second tap while a screen is already on its way in does nothing. */
    private fun go(route: Any) {
        if (controller.currentBackStackEntry?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == true) {
            controller.navigate(route)
        }
    }

    /** Never pops the last screen: a second tap on a button that is on its way out would. */
    fun back() {
        if (controller.previousBackStackEntry != null) controller.popBackStack()
    }

    fun boards() = go(BoardsRoute)
    fun catalog(board: String, search: String? = null) = go(CatalogRoute(board, search))
    fun thread(board: String, no: Long, post: Long? = null) = go(ThreadRoute(board, no, post))
    fun reply(board: String, no: Long) = go(PostRoute(board, no))
    fun newThread(board: String) = go(PostRoute(board, Draft.NEW_THREAD))

    /** Back to a post that was left for a while. It may still be there, below what came after it. */
    fun resume(board: String, no: Long) {
        if (!controller.popBackStack(PostRoute(board, no), inclusive = false)) go(PostRoute(board, no))
    }

    /** The post is up: back to the thread it is in, or on to it when it was written from elsewhere. */
    fun posted(board: String, answer: PostAnswer.Posted) {
        val before = controller.previousBackStackEntry
        val thread = before?.takeIf { it.destination.hasRoute<ThreadRoute>() }?.toRoute<ThreadRoute>()
        if (thread != null && thread.board == board && thread.no == answer.threadNo) {
            before.savedStateHandle[POSTED] = answer.postNo
            back()
        } else {
            val post = answer.postNo.takeIf { it != answer.threadNo }
            controller.navigate(ThreadRoute(board, answer.threadNo, post)) { popUpTo<PostRoute> { inclusive = true } }
        }
    }

    fun threadViewer(board: String, no: Long, post: Long) = go(ThreadViewerRoute(board, no, post))
    fun vaultViewer(id: String, filter: VaultFilter, query: String?) =
        go(VaultViewerRoute(id, filter, query))

    /** Everything the grid shows, in no order at all. No file goes by the empty ID, so it starts at the first. */
    fun shuffle(filter: VaultFilter, query: String?) =
        go(VaultViewerRoute("", filter, query, shuffle = Random.nextInt()))

    fun trash() = go(TrashRoute)
    fun settings() = go(SettingsRoute)
    fun filters() = go(FiltersRoute)
    fun hiddenThreads() = go(HiddenThreadsRoute)
    fun nextcloud() = go(NextcloudRoute)

    fun link(link: Urls.InternalLink) = when (link) {
        is Urls.InternalLink.Catalog -> catalog(link.board, link.searchQuery)
        is Urls.InternalLink.Thread -> thread(link.board, link.threadNo, link.postNo)
    }

    /** Unlike [go] it does not wait for a screen to be ready: at a cold start there is none yet. */
    fun arrive(at: Arrival) {
        when (at) {
            is Arrival.Link -> when (val link = at.link) {
                is Urls.InternalLink.Catalog -> controller.navigate(CatalogRoute(link.board, link.searchQuery))
                is Urls.InternalLink.Thread -> controller.navigate(ThreadRoute(link.board, link.threadNo, link.postNo))
            }
            Arrival.Watching -> {
                controller.popBackStack<HomeRoute>(inclusive = false)
                controller.getBackStackEntry<HomeRoute>().savedStateHandle[TAB] = HomeTab.WATCHING
            }
        }
    }

    /** Opens a thread from a catalog, whose order a sideways swipe in the thread then follows. */
    fun threadFrom(board: String, order: List<Long>, no: Long) {
        catalog.board = board
        catalog.threads = order
        thread(board, no)
    }

    /** Null when the thread was not opened from a catalog. */
    fun neighbours(board: String, no: Long): Neighbours? {
        val at = if (board == catalog.board) catalog.threads.indexOf(no) else -1
        return if (at < 0) null else Neighbours(catalog.threads.getOrNull(at - 1), catalog.threads.getOrNull(at + 1))
    }

    /** Swaps the thread on screen for the one beside it; back still goes to the catalog. */
    fun sibling(board: String, no: Long, forward: Boolean) {
        val here = controller.currentDestination?.id ?: return
        controller.navigate(ThreadRoute(board, no, side = if (forward) 1 else -1)) {
            popUpTo(here) { inclusive = true }
        }
    }

    /** Tells the screen below a viewer which file is on screen, so it is there on the way back. */
    fun viewing(last: String) {
        controller.previousBackStackEntry?.savedStateHandle?.set(LAST_VIEWED, last)
    }

    companion object {
        /** A post number for a thread, a file's ID for the vault. */
        const val LAST_VIEWED = "last_viewed"

        /** The number of a reply that was just sent. */
        const val POSTED = "posted"

        /** The open [HomeTab]. */
        const val TAB = "tab"
    }
}
