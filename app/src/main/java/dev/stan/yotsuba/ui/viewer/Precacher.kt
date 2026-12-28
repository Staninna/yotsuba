package dev.stan.yotsuba.ui.viewer

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import dev.stan.yotsuba.data.media.VideoCache
import dev.stan.yotsuba.domain.model.NetworkStatus
import dev.stan.yotsuba.domain.model.Settings
import dev.stan.yotsuba.ui.components.LocalApp
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

/** The pages to fetch ahead of [page]: the next [count] that exist. */
internal fun precacheWindow(page: Int, count: Int, pageCount: Int): IntRange =
    (page + 1)..minOf(page + count, pageCount - 1)

/** How many pages ahead [settings] allow on [status]; 0 holds everything back. */
internal fun precacheAllowance(settings: Settings, status: NetworkStatus): Int = when {
    settings.dataSaver || status == NetworkStatus.Offline -> 0
    settings.precacheUnmeteredOnly && status != NetworkStatus.Unmetered -> 0
    else -> settings.precacheCount
}

/**
 * Fetches the next pages before they are swiped to, into the caches the pages read from.
 * Moving on drops whatever fell out of the window.
 */
internal class Precacher(
    private val context: Context,
    private val scope: CoroutineScope,
    /** Fetches a file from Nextcloud by its ID. */
    private val bring: suspend (String) -> Unit,
) {
    private val inFlight = mutableMapOf<String, Job>()

    fun retarget(pages: List<ViewerPage>) {
        // One the user sent off this phone comes back when it is asked for, not in passing.
        val wanted = pages.filter { it.file == null && it.keep != false }
            .mapNotNull { p -> (if (p.inCloud) p.savedId else p.url)?.let { it to p } }.toMap()
        inFlight.keys.filter { it !in wanted }.forEach { inFlight.remove(it)?.cancel() }
        // A finished job stays in the map, so a page is fetched once per stay in the window.
        wanted.forEach { (address, page) ->
            inFlight.getOrPut(address) {
                scope.launch {
                    when {
                        page.inCloud -> fetchSaved(address)
                        page.isVideo -> fetchVideo(address)
                        else -> fetchImage(address)
                    }
                }
            }
        }
    }

    private suspend fun fetchSaved(id: String) {
        try {
            bring(id)
        } catch (_: IOException) {
            // The page asks again when it gets there, and says what is wrong.
        }
    }

    private suspend fun fetchImage(url: String) {
        // Decoding to one pixel is the cheapest way through Coil that still writes the bytes to disk.
        val request = ImageRequest.Builder(context).data(url).size(1).memoryCachePolicy(CachePolicy.DISABLED).build()
        SingletonImageLoader.get(context).execute(request)
    }

    private suspend fun fetchVideo(url: String) {
        try {
            runInterruptible(Dispatchers.IO) { VideoCache.fetch(context, url) }
        } catch (_: IOException) {
            // The page fetches it again when it gets there.
        }
    }
}

@Composable
internal fun rememberPrecacher(): Precacher {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val app = LocalApp.current
    return remember(scope, app) { Precacher(context, scope, app.sync::bring) }
}
