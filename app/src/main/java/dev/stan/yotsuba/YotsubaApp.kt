package dev.stan.yotsuba

import android.app.Application
import androidx.lifecycle.ProcessLifecycleOwner
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.gif.AnimatedImageDecoder
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import okio.Path.Companion.toOkioPath

class YotsubaApp : Application(), SingletonImageLoader.Factory {

    /** Set by tests before the first activity; made on first use otherwise. */
    @Volatile var container: AppContainer? = null

    @Synchronized
    fun container(): AppContainer = container ?: AppContainer(this).also {
        container = it
        it.start()
    }

    override fun onCreate() {
        super.onCreate()
        val lock = container().lock
        ProcessLifecycleOwner.get().lifecycle.addObserver(lock)
    }

    /** Coil shares the app's connections but keeps its own disk cache, apart from the small JSON one. */
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(OkHttpNetworkFetcherFactory(callFactory = { container().fileHttp }))
            add(AnimatedImageDecoder.Factory())
        }
        .crossfade(true)
        .diskCache {
            DiskCache.Builder().directory(cacheDir.resolve("image_cache").toOkioPath()).maxSizeBytes(IMAGE_CACHE).build()
        }
        .build()

    private companion object {
        const val IMAGE_CACHE = 200L * 1024 * 1024
    }
}
