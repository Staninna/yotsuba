package dev.stan.yotsuba.data.media

import android.content.Context
import coil3.SingletonImageLoader
import dev.stan.yotsuba.data.net.HttpException
import dev.stan.yotsuba.domain.model.isVideoExt
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Where a file's bytes come from when the user keeps it: the picture or video cache when it
 * has just been on screen, the network otherwise.
 */
class MediaSource(private val context: Context, private val client: OkHttpClient) {

    suspend fun copy(url: String, target: File) = runInterruptible(Dispatchers.IO) {
        if (!copyFromCache(url, target)) download(url, target)
    }

    private fun copyFromCache(url: String, target: File): Boolean {
        if (isVideoExt("." + url.substringAfterLast('.'))) return VideoCache.copyIfComplete(context, url, target)
        val snapshot = SingletonImageLoader.get(context).diskCache?.openSnapshot(url) ?: return false
        snapshot.use { it.data.toFile().copyTo(target, overwrite = true) }
        return true
    }

    private fun download(url: String, target: File) {
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw HttpException(response.code)
            val length = response.body.contentLength()
            target.outputStream().use { out -> response.body.byteStream().use { it.copyTo(out) } }
            if (length >= 0 && target.length() != length) throw IOException("cut short: ${target.length()} of $length bytes")
        }
    }
}
