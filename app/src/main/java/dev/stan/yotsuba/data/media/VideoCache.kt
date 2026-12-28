package dev.stan.yotsuba.data.media

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import dev.stan.yotsuba.data.net.USER_AGENT
import java.io.File

/**
 * The one disk cache every video and every sound post plays through, so a clip fetched ahead,
 * or watched once, comes off disk. media3 allows one [SimpleCache] per directory per process, hence the
 * process-wide object rather than a per-player instance.
 */
@OptIn(UnstableApi::class)
object VideoCache {
    private const val MAX_BYTES = 256L * 1024 * 1024
    private var instance: SimpleCache? = null

    @Synchronized
    private fun cache(context: Context): SimpleCache = instance ?: SimpleCache(
        File(context.cacheDir, "video_cache"),
        LeastRecentlyUsedCacheEvictor(MAX_BYTES),
        StandaloneDatabaseProvider(context.applicationContext),
    ).also { instance = it }

    private fun cacheFactory(context: Context) = CacheDataSource.Factory()
        .setCache(cache(context))
        // Under Android's own name catbox, where most sound posts keep their sound, hangs up without a word.
        .setUpstreamDataSourceFactory(DefaultHttpDataSource.Factory().setUserAgent(USER_AGENT))
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    /** What a player reads through: a `file://` URI straight, http through the cache. */
    fun playbackFactory(context: Context): DataSource.Factory =
        DefaultDataSource.Factory(context, cacheFactory(context))

    /** Pulls the whole of [url] into the cache; blocks until done, failed or interrupted. */
    fun fetch(context: Context, url: String) {
        CacheWriter(cacheFactory(context).createDataSource(), DataSpec(Uri.parse(url)), null, null).cache()
    }

    /** Copies [url] into [target] when all of it is cached; false leaves [target] untouched. */
    fun copyIfComplete(context: Context, url: String, target: File): Boolean {
        val cache = cache(context)
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(url))
        if (length <= 0 || !cache.isCached(url, 0, length)) return false
        val source = cacheFactory(context).createDataSource()
        try {
            source.open(DataSpec(Uri.parse(url)))
            target.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = source.read(buffer, 0, buffer.size)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                }
            }
        } finally {
            source.close()
        }
        return target.length() == length
    }

    /**
     * Drops everything cached, through the cache itself rather than off the directory: media3
     * keeps an index beside the files, and deleting one without the other leaves a cache that
     * lies about what it holds.
     */
    @Synchronized
    fun clear(context: Context) {
        val cache = cache(context)
        cache.keys.toList().forEach(cache::removeResource)
    }
}
