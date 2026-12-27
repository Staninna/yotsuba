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
internal class Precacher(private val context: Context, private val scope: CoroutineScope) {
    private val inFlight = mutableMapOf<String, Job>()

    fun retarget(pages: List<ViewerPage>) {
        val wanted = pages.filter { it.file == null }.mapNotNull { p -> p.url?.let { it to p.isVideo } }.toMap()
        inFlight.keys.filter { it !in wanted }.forEach { inFlight.remove(it)?.cancel() }
        // A finished job stays in the map, so a page is fetched once per stay in the window.
        wanted.forEach { (url, video) ->
            inFlight.getOrPut(url) { scope.launch { if (video) fetchVideo(url) else fetchImage(url) } }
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
    return remember(scope) { Precacher(context, scope) }
}
