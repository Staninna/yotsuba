package dev.stan.yotsuba.ui.viewer

import android.content.Intent
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.stan.yotsuba.AppContainer
import dev.stan.yotsuba.data.cloud.CloudError
import dev.stan.yotsuba.data.cloud.toCloudError
import dev.stan.yotsuba.data.media.Outgoing
import dev.stan.yotsuba.domain.model.DataResult
import dev.stan.yotsuba.domain.model.FilterAction
import dev.stan.yotsuba.domain.model.FilterMatcher
import dev.stan.yotsuba.domain.model.MediaAutoplay
import dev.stan.yotsuba.domain.model.NetworkError
import dev.stan.yotsuba.domain.model.NetworkStatus
import dev.stan.yotsuba.domain.model.SaveState
import dev.stan.yotsuba.domain.model.SavedMedia
import dev.stan.yotsuba.domain.model.Settings
import dev.stan.yotsuba.domain.model.SwipeLeft
import dev.stan.yotsuba.domain.model.ThreadDetails
import dev.stan.yotsuba.domain.model.ThreadPost
import dev.stan.yotsuba.domain.model.narrowed
import dev.stan.yotsuba.domain.model.threadKey
import dev.stan.yotsuba.ui.ThreadViewerRoute
import dev.stan.yotsuba.ui.VaultViewerRoute
import dev.stan.yotsuba.ui.components.Load
import dev.stan.yotsuba.ui.thread.filterVerdicts
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where a viewer's pages come from. The thread and the vault differ in this and nothing else. */
interface ViewerSource {
    val pages: Flow<Load<List<ViewerPage>>>

    /** Which page to open on; the closest one when the file asked for is gone. */
    fun startIn(pages: List<ViewerPage>): Int

    /** The conversation around [page]; empty when nothing of it was kept. */
    suspend fun threadOf(page: ViewerPage): ViewerThread

    /** Keeps the file, or takes the trouble to fetch it again after it failed. */
    suspend fun save(page: ViewerPage)
}

/** Every file of one thread. */
class ThreadSource(private val app: AppContainer, private val route: ThreadViewerRoute) : ViewerSource {
    private var details: ThreadDetails? = null

    override val pages: Flow<Load<List<ViewerPage>>> = flow {
        when (val found = find()) {
            is DataResult.Failure -> emit(Load.Failed(found.error))
            is DataResult.Success -> {
                details = found.value
                val posts = shown(found.value.posts)
                combine(app.vault.states, app.vault.copies) { states, copies ->
                    Load.Ready(posts.mapNotNull { post ->
                        val url = post.presentMedia?.fullUrl
                        post.toPage(route.no, states[url], copies[url], urlsGone = found.value.offlineCopy)
                    })
                }.collect { emit(it) }
            }
        }
    }

    /** The thread screen read it a moment ago; after the process died it has to be found again. */
    private suspend fun find(): DataResult<ThreadDetails> {
        app.imageboard.recent(route.board, route.no)?.let { return DataResult.Success(it) }
        val live = app.imageboard.thread(route.board, route.no)
        if (live is DataResult.Success) return live
        app.archive.get(route.board, route.no)?.let { return DataResult.Success(it) }
        val gone = (live as? DataResult.Failure)?.error == NetworkError.NotFound
        return if (gone) app.imageboard.archivedThread(route.board, route.no) else live
    }

    /** What a filter took out of the thread stays out of the viewer, unless it is what was tapped. */
    private suspend fun shown(posts: List<ThreadPost>): List<ThreadPost> {
        val verdicts = filterVerdicts(posts, FilterMatcher(app.settings.settings.first().filters))
        return posts.filter { post ->
            val action = verdicts[post.no]?.action
            post.no == route.post || action == null || action == FilterAction.FADE
        }
    }

    override fun startIn(pages: List<ViewerPage>) = pages.indexOfFirst { it.postNo == route.post }.coerceAtLeast(0)

    override suspend fun threadOf(page: ViewerPage) = ViewerThread.of(details, app.imageboard.board(route.board))

    override suspend fun save(page: ViewerPage) {
        val thread = details ?: return
        app.vault.save(thread.posts.filter { it.no == page.postNo }, thread)
    }
}

/** The vault's grid, narrowed the way it was when a tile was tapped. */
class VaultSource(private val app: AppContainer, private val route: VaultViewerRoute) : ViewerSource {
    private val threads = HashMap<String, ViewerThread>()

    override val pages: Flow<Load<List<ViewerPage>>> = app.vault.items.map { items ->
        if (items == null) Load.Loading
        else Load.Ready(items.narrowed(route.filter, route.query).shuffled(route.shuffle).map { it.toPage(app.vault.file(it), app.vault.picture(it)) })
    }

    /** Sorted by a hash with [seed] in it, so the order holds while files come and go. */
    private fun List<SavedMedia>.shuffled(seed: Int?) = if (seed == null) this else sortedBy { (it.id + seed).hashCode() }

    override fun startIn(pages: List<ViewerPage>) = pages.indexOfFirst { it.id == route.id }.coerceAtLeast(0)

    override suspend fun threadOf(page: ViewerPage): ViewerThread = threads.getOrPut(threadKey(page.board, page.threadNo)) {
        ViewerThread.of(app.archive.get(page.board, page.threadNo))
    }

    override suspend fun save(page: ViewerPage) = app.vault.retry(listOf(page.id))
}

/** What the settings and the connection make of the viewer. */
data class ViewerSetup(
    val behaviour: ViewerBehaviour = ViewerBehaviour(),
    val autoplay: Boolean = false,
    /** Full pictures wait for a tap. */
    val holdBack: Boolean = false,
    /** The replies show pictures whole, as the thread does. */
    val fullPictures: Boolean = false,
    val precache: Int = 0,
)

internal fun viewerSetup(settings: Settings, network: NetworkStatus) = ViewerSetup(
    behaviour = ViewerBehaviour(
        keepScreenOn = settings.keepScreenOnWhileWatching,
        doubleTapSeek = settings.doubleTapSeekEnabled,
        seekStepSeconds = settings.seekStep.seconds,
        holdToSave = settings.holdToSave,
        swipeLeftIsBack = settings.swipeLeft == SwipeLeft.BACK,
    ),
    autoplay = when (settings.mediaAutoplay) {
        MediaAutoplay.ALWAYS -> true
        MediaAutoplay.UNMETERED_ONLY -> !network.isMetered
        MediaAutoplay.NEVER -> false
    },
    holdBack = settings.dataSaver && network.isMetered,
    fullPictures = network == NetworkStatus.Unmetered && !settings.dataSaver,
    precache = precacheAllowance(settings, network),
)

data class ViewerState(
    val pages: List<ViewerPage>,
    val start: Int,
    val setup: ViewerSetup,
    /** There is a Nextcloud, so a file can leave this phone. */
    val cloud: Boolean,
)

class ViewerViewModel(private val app: AppContainer, private val source: ViewerSource) : ViewModel() {
    private val currentThread = MutableStateFlow(ViewerThread())

    /** The conversation around the page on screen. */
    val thread: StateFlow<ViewerThread> = currentThread

    val state: StateFlow<Load<ViewerState>> = combine(
        source.pages, app.settings.settings, app.connectivity.status, app.cloud.record.map { it.filesMayLeave },
    ) { pages, settings, network, cloud ->
        when (pages) {
            is Load.Ready -> Load.Ready(ViewerState(pages.value, source.startIn(pages.value), viewerSetup(settings, network), cloud))
            is Load.Failed -> pages
            Load.Loading -> Load.Loading
        }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Load.Loading)

    fun onPage(page: ViewerPage) {
        viewModelScope.launch { currentThread.value = source.threadOf(page) }
        page.savedId?.let { app.scope.launch { app.vault.opened(it) } }
    }

    suspend fun trusts(url: String): Boolean = app.settings.settings.first().trusts(url)

    fun trustDomain(url: String) {
        app.scope.launch { app.settings.trust(url) }
    }

    /** Fetches a file from Nextcloud into the vault, which puts it on the page. Null when that worked. */
    suspend fun bring(page: ViewerPage): CloudError? = try {
        page.savedId?.let { app.sync.bring(it) }
        null
    } catch (e: IOException) {
        Log.w("Viewer", "Could not fetch the file from Nextcloud", e)
        e.toCloudError()
    }

    /** Whether the file stays on this phone or leaves it; null follows the settings. */
    fun setKeep(page: ViewerPage, keep: Boolean?) {
        app.scope.launch { page.vaultId?.let { app.vault.setKeep(listOf(it), keep) } }
    }

    /** Saves the file, or tries again after it failed. False when it is already kept or on its way. */
    fun save(page: ViewerPage): Boolean {
        if (page.save != null && page.save != SaveState.FAILED) return false
        app.scope.launch { source.save(page) }
        return true
    }

    /** Takes a file back out of the vault, or a waiting one out of the queue. */
    fun remove(page: ViewerPage) {
        app.scope.launch {
            if (page.vaultId != null) app.vault.moveToTrash(listOf(page.vaultId)) else page.url?.let { app.vault.unsave(it) }
        }
    }

    fun undoRemove(page: ViewerPage) {
        app.scope.launch { if (page.vaultId != null) app.vault.restore(listOf(page.vaultId)) else source.save(page) }
    }

    /** A share sheet for the file, or null when it could not be had. */
    suspend fun share(page: ViewerPage): Intent? = withFile(page) { app.export.shareIntent(listOf(it)) }

    suspend fun toGallery(page: ViewerPage): Boolean = withFile(page) { app.export.toGallery(listOf(it)) } != null

    /** The vault's copy when there is one, from Nextcloud if need be, else one fetched for the occasion. */
    private suspend fun <T> withFile(page: ViewerPage, use: suspend (Outgoing) -> T): T? = withContext(Dispatchers.IO) {
        val saved = page.savedId?.takeIf { page.inCloud }
        val fetched = if (page.file == null && saved == null) File.createTempFile("out", null, app.context.cacheDir) else null
        try {
            if (saved != null) app.sync.bring(saved)
            if (fetched != null) app.media.copy(page.url ?: return@withContext null, fetched)
            val file = page.file ?: fetched ?: app.vault.files.media(saved.orEmpty(), page.ext)
            use(Outgoing(file, page.name, page.ext))
        } catch (e: IOException) {
            Log.w("Viewer", "Could not hand out the file", e)
            null
        } finally {
            fetched?.delete()
        }
    }
}
