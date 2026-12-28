package dev.stan.yotsuba.data.net

import android.util.Log
import dev.stan.yotsuba.data.net.dto.BoardsDto
import dev.stan.yotsuba.data.net.dto.CatalogPageDto
import dev.stan.yotsuba.data.net.dto.ThreadDto
import dev.stan.yotsuba.domain.model.DataResult
import dev.stan.yotsuba.domain.model.NetworkError
import dev.stan.yotsuba.domain.text.Urls
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.Cache
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request

/** A reply that was not a success; [code] decides what the user is told. */
class HttpException(val code: Int) : IOException("HTTP $code")

/** 4chan's read-only JSON API, and the archives' one endpoint. */
class FourChanApi(private val client: OkHttpClient, private val baseUrl: String = Urls.API_BASE) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun boards(fresh: Boolean = false): BoardsDto = get("${baseUrl}boards.json", fresh)

    suspend fun catalog(board: String, fresh: Boolean = false): List<CatalogPageDto> =
        get("$baseUrl$board/catalog.json", fresh)

    suspend fun thread(board: String, no: Long, fresh: Boolean = false): ThreadDto =
        get("$baseUrl$board/thread/$no.json", fresh)

    /** Raw, because an archive's error reply is `{"error": "..."}` with a 200. */
    suspend fun archivedThread(url: String): JsonObject = get(url, fresh = false)

    private suspend inline fun <reified T> get(url: String, fresh: Boolean): T {
        val request = Request.Builder().url(url).apply { if (fresh) header("Cache-Control", "no-cache") }.build()
        val body = runInterruptible(Dispatchers.IO) {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw HttpException(response.code)
                response.body.string()
            }
        }
        return json.decodeFromString(body)
    }

    companion object {
        /**
         * The one client for 4chan and the archives. Its cache is 10 MB and holds API JSON
         * only; pictures go through a copy of this client without it, videos through media3.
         */
        fun client(cacheDir: File, userAgent: String, isOffline: () -> Boolean, cookies: CookieJar = InMemoryCookieJar()): OkHttpClient =
            OkHttpClient.Builder()
                .cache(Cache(File(cacheDir, "api_json_cache"), 10L * 1024 * 1024))
                .cookieJar(cookies)
                .addInterceptor(UserAgentInterceptor(userAgent))
                .addInterceptor(StaleIfOfflineInterceptor(isOffline))
                // Network interceptors, so cache hits are never throttled.
                .addNetworkInterceptor(RateLimitInterceptor())
                .addNetworkInterceptor(CachePolicyInterceptor())
                .build()
    }
}

/** Runs an API call, mapping failures to [NetworkError]; cancellation always propagates. */
suspend fun <T> apiResult(block: suspend () -> T): DataResult<T> = try {
    DataResult.Success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    val error = e.toNetworkError()
    // 404 is an answer (pruned thread, dead board), not a failure worth a log line.
    if (error !is NetworkError.NotFound) Log.w("FourChanApi", "API call failed: $error", e)
    DataResult.Failure(error)
}

fun Throwable.toNetworkError(): NetworkError = when (this) {
    is SocketTimeoutException -> NetworkError.Timeout
    is UnknownHostException, is ConnectException -> NetworkError.Offline
    is HttpException -> when (code) {
        404 -> NetworkError.NotFound
        429 -> NetworkError.RateLimited
        // What OkHttp answers when only the cache was allowed and it had nothing: offline.
        504 -> NetworkError.Offline
        in 500..599 -> NetworkError.Server(code)
        else -> NetworkError.Unknown(this)
    }
    else -> NetworkError.Unknown(this)
}
