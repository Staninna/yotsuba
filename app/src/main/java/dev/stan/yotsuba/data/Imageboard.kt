package dev.stan.yotsuba.data

import android.util.LruCache
import dev.stan.yotsuba.data.net.FourChanApi
import dev.stan.yotsuba.data.net.apiResult
import dev.stan.yotsuba.data.net.dto.parseFoolFuukaThread
import dev.stan.yotsuba.data.net.toCatalogThread
import dev.stan.yotsuba.data.net.toDomain
import dev.stan.yotsuba.data.net.toThreadDetails
import dev.stan.yotsuba.domain.model.ArchiveHosts
import dev.stan.yotsuba.domain.model.Board
import dev.stan.yotsuba.domain.model.CatalogThread
import dev.stan.yotsuba.domain.model.DataResult
import dev.stan.yotsuba.domain.model.NetworkError
import dev.stan.yotsuba.domain.model.ThreadDetails
import dev.stan.yotsuba.domain.model.threadKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Everything read from 4chan and the archives, in the app's own shapes. */
class Imageboard(private val api: FourChanApi) {
    private val boardsLock = Mutex()
    private var boards: List<Board>? = null

    /** The last threads read, so the viewer opened from one needs no second request. */
    private val recent = LruCache<String, ThreadDetails>(RECENT_THREADS)

    suspend fun boards(fresh: Boolean = false): DataResult<List<Board>> = boardsLock.withLock {
        if (!fresh) boards?.let { return DataResult.Success(it, fromCache = true) }
        apiResult {
            // The single place /f/ is excluded (D13): nothing can play .swf.
            api.boards(fresh).boards.filter { it.board != "f" }.map { it.toDomain() }.also { boards = it }
        }
    }

    suspend fun board(code: String): Board? =
        (boards() as? DataResult.Success)?.value?.firstOrNull { it.code == code }

    suspend fun catalog(board: String, fresh: Boolean = false): DataResult<List<CatalogThread>> = apiResult {
        val pages = api.catalog(board, fresh)
        // Parsing 150 excerpts is real work; keep it off the main thread.
        withContext(Dispatchers.Default) { pages.flatMap { it.threads }.map { it.toCatalogThread(board) } }
    }

    suspend fun thread(board: String, no: Long, fresh: Boolean = false): DataResult<ThreadDetails> = apiResult {
        val dto = api.thread(board, no, fresh)
        withContext(Dispatchers.Default) { dto.toThreadDetails(board, no) }.also(::remember)
    }

    /**
     * Every archive that carries the board, in [ArchiveHosts] order, until one has the
     * thread. "Not found" and a failed request move on to the next; a rate limit stops the
     * chain, since hammering the next host is how the next host rate-limits too.
     */
    suspend fun archivedThread(board: String, no: Long): DataResult<ThreadDetails> {
        var last: DataResult<ThreadDetails> = DataResult.Failure(NetworkError.NotFound)
        for (source in ArchiveHosts.sourcesFor(board)) {
            val url = ArchiveHosts.apiUrl(source, board, no) ?: continue
            when (val reply = apiResult { parseFoolFuukaThread(api.archivedThread(url)) }) {
                is DataResult.Success -> reply.value?.let { found ->
                    return DataResult.Success(found.toThreadDetails(board, source).also(::remember))
                }
                is DataResult.Failure -> {
                    if (reply.error == NetworkError.RateLimited) return reply
                    last = reply
                }
            }
        }
        return last
    }

    /** A thread read a moment ago, or handed over by whoever read it from the vault. */
    fun recent(board: String, no: Long): ThreadDetails? = recent[threadKey(board, no)]

    fun remember(details: ThreadDetails) {
        recent.put(threadKey(details.board, details.threadNo), details)
    }

    private companion object {
        const val RECENT_THREADS = 6
    }
}
