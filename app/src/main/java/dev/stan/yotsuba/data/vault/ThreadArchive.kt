package dev.stan.yotsuba.data.vault

import dev.stan.yotsuba.data.db.CloudDao
import dev.stan.yotsuba.data.db.PostSearchEntity
import dev.stan.yotsuba.data.db.RemoteDeleteEntity
import dev.stan.yotsuba.data.db.ThreadDao
import dev.stan.yotsuba.data.db.ThreadEntity
import dev.stan.yotsuba.domain.model.PostHit
import dev.stan.yotsuba.domain.model.ThreadDetails
import dev.stan.yotsuba.domain.text.searchExpression
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The text of every thread the user watches or saved something from. Readable after 4chan
 * drops the thread, searchable offline, and uploaded with the rest of the vault.
 */
class ThreadArchive(
    private val dao: ThreadDao,
    private val cloud: CloudDao,
    private val work: CoroutineDispatcher = Dispatchers.Default,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()

    suspend fun keep(details: ThreadDetails) {
        // A copy read back from here has nothing to add.
        if (!details.offlineCopy) keep(withContext(work) { StoredThread.of(details, clock()) })
    }

    /**
     * Merges [incoming] into the kept copy; writes nothing when it brings nothing new. With a
     * [remoteId] it came from the server. Should there be a copy here already, that one takes
     * over what the object adds, and its next upload replaces the object.
     */
    suspend fun keep(incoming: StoredThread, remoteId: String? = null) = lock.withLock {
        if (incoming.posts.isEmpty()) return@withLock
        val row = dao.get(incoming.board, incoming.threadNo)
        val old = row?.let { withContext(work) { StoredThread.decode(it.posts) } }
        val merged = old?.mergedWith(incoming) ?: incoming
        // The object goes only once what it adds is written down here.
        suspend fun replaceObject() {
            if (row != null && remoteId != null) cloud.queueDelete(RemoteDeleteEntity("t/$remoteId"))
        }
        if (old != null && merged.copy(takenAt = old.takenAt) == old) return@withLock replaceObject()
        val known = old?.posts?.mapTo(HashSet()) { it.no }.orEmpty()
        dao.put(
            ThreadEntity(
                board = merged.board,
                threadNo = merged.threadNo,
                title = merged.title,
                postCount = merged.posts.size,
                takenAt = merged.takenAt,
                posts = withContext(work) { merged.encode() },
                remoteId = if (row != null) row.remoteId else remoteId,
                uploadedAt = if (row != null) row.uploadedAt else remoteId?.let { clock() },
                // Straight from the server and nothing here to add to it: already uploaded.
                dirty = row != null || remoteId == null,
            ),
        )
        replaceObject()
        dao.index(merged.posts.filter { it.no !in known }.map { it.toSearchRow(merged) })
    }

    suspend fun get(board: String, threadNo: Long): ThreadDetails? =
        dao.get(board, threadNo)?.let { withContext(work) { StoredThread.decode(it.posts).toDetails() } }

    /** When the kept copy was last brought up to date, epoch millis. */
    suspend fun takenAt(board: String, threadNo: Long): Long? =
        dao.get(board, threadNo)?.takenAt?.takeIf { it > 0 }

    /** Every word must match somewhere in the post: its text, subject, name, ID or file name. */
    suspend fun search(query: String, limit: Int = 200): List<PostHit> {
        val match = searchExpression(query) ?: return emptyList()
        return dao.search(match, limit).map {
            PostHit(it.board, it.threadNo, it.postNo, it.threadTitle, it.name, it.snippet)
        }
    }

    /** Forgets a thread's text, here and on the server; hands it back so [keep] can undo it. */
    suspend fun delete(board: String, threadNo: Long): StoredThread? = lock.withLock {
        val row = dao.get(board, threadNo) ?: return@withLock null
        dao.unindex(board, threadNo)
        dao.delete(board, threadNo)
        row.remoteId?.let { cloud.queueDelete(RemoteDeleteEntity("t/$it")) }
        withContext(work) { StoredThread.decode(row.posts) }
    }

    suspend fun isKept(board: String, threadNo: Long): Boolean = dao.exists(board, threadNo)

    val threads = dao.all()

    private fun StoredPost.toSearchRow(thread: StoredThread) = PostSearchEntity(
        board = thread.board,
        threadNo = thread.threadNo,
        postNo = no,
        subject = subject,
        name = listOfNotNull(name?.takeIf { it != "Anonymous" }, tripcode).joinToString(" ").ifEmpty { null },
        posterId = posterId,
        filename = file?.let { it.filename + it.ext },
        body = body.plainText,
    )
}
