package dev.stan.yotsuba.data.vault

import android.util.Log
import dev.stan.yotsuba.data.db.CloudDao
import dev.stan.yotsuba.data.db.MediaDao
import dev.stan.yotsuba.data.db.MediaEntity
import dev.stan.yotsuba.data.db.RemoteDeleteEntity
import dev.stan.yotsuba.data.net.HttpException
import dev.stan.yotsuba.data.net.toNetworkError
import dev.stan.yotsuba.domain.model.MediaItem
import dev.stan.yotsuba.domain.model.NetworkError
import dev.stan.yotsuba.domain.model.SaveState
import dev.stan.yotsuba.domain.model.SavedMedia
import dev.stan.yotsuba.domain.model.ThreadDetails
import dev.stan.yotsuba.domain.model.ThreadPost
import dev.stan.yotsuba.domain.model.isPdf
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Why a file could not be fetched; stored by name. */
enum class SaveError { GONE, NO_SPACE, FAILED }

/** A kept file as a thread sees it. */
data class SavedCopy(
    val id: String,
    /** Null when only Nextcloud has it. */
    val path: String?,
    /** A small picture of a file that is not here. */
    val preview: String?,
)

/**
 * The files the user kept. Saving only writes a row and returns; [fetchPending] works through
 * those rows one file at a time, here or in a background job after the process died.
 */
class Vault(
    private val dao: MediaDao,
    private val cloud: CloudDao,
    val files: VaultFiles,
    private val archive: ThreadArchive,
    /** Copies a URL's bytes into a file; throws when it can't. */
    private val fetch: suspend (url: String, to: File) -> Unit,
    private val isOffline: () -> Boolean,
    private val scope: CoroutineScope,
    /** Asks the system to finish the queue should this process not get to it. */
    private val scheduleFetch: () -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val fetching = Mutex()
    private val downloading = MutableStateFlow<String?>(null)

    /** Everything kept, newest first; null until the first read. */
    val items: StateFlow<List<SavedMedia>?> = dao.all().conflate().map { rows -> rows.map { it.toDomain() } }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    val trash = dao.trash().map { rows -> rows.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    /** The save state of every file that has one, by the URL it came from. */
    val states: StateFlow<Map<String, SaveState>> = combine(items, downloading) { items, current ->
        buildMap {
            items.orEmpty().forEach { m ->
                val url = m.sourceUrl ?: return@forEach
                put(url, m.saveState(current))
            }
        }
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** What there is of the kept files, by the URL they came from. */
    val copies: StateFlow<Map<String, SavedCopy>> = items.map { items ->
        buildMap {
            items.orEmpty().forEach { m ->
                val url = m.sourceUrl ?: return@forEach
                if (m.onPhone) put(url, SavedCopy(m.id, file(m).path, preview = null))
                else if (m.onlyInCloud) put(url, SavedCopy(m.id, path = null, preview = preview(m)?.path))
            }
        }
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private fun SavedMedia.saveState(current: String?): SaveState = when {
        onPhone || uploadedAt != null -> SaveState.SAVED
        id == current -> SaveState.DOWNLOADING
        error != null -> SaveState.FAILED
        else -> SaveState.QUEUED
    }

    fun file(media: SavedMedia): File = files.media(media.id, media.ext)

    /** What a tile shows: the picture itself, a video's first frame, a preview, or a thumbnail from the web. */
    fun picture(media: SavedMedia): Any? = when {
        // A PDF saved before 3.2 has no preview.
        !media.onPhone || isPdf(media.ext) -> preview(media) ?: media.thumbnailUrl
        media.isVideo -> files.still(media.id)
        else -> file(media)
    }

    private fun preview(media: SavedMedia): File? = files.still(media.id).takeIf { it.length() > 0 }

    /** Remembers that a file was looked at, which decides how long it stays on the phone. */
    suspend fun opened(id: String) = dao.markUsed(id, clock(), since = clock() - USE_COUNTS_AGAIN)

    /** Keeps the files on this phone, or with false on Nextcloud only. Null leaves them to the settings again. */
    suspend fun setKeep(ids: List<String>, keep: Boolean?) = ids.chunked(SQL_ARGS).forEach {
        if (keep == false) dao.forgetUse(it)
        dao.setKeep(it, keep)
    }

    /** Takes a file that was already on the phone, whose bytes [write] provides. */
    suspend fun add(name: String, write: suspend (File) -> Unit) = withContext(Dispatchers.IO) {
        val id = VaultFiles.newId()
        val ext = LegacyImport.extensionOf(name)
        val row = MediaEntity(
            id = id,
            sourceUrl = null,
            board = SavedMedia.LOCAL_BOARD,
            threadNo = 0,
            postNo = null,
            subject = null,
            filename = name.dropLast(ext.length),
            ext = ext,
            width = 0,
            height = 0,
            sizeBytes = 0,
            thumbnailUrl = null,
            savedAt = clock(),
        )
        // The file first: a row without one would wait forever for something to fetch.
        val probe = files.store(id, ext, write)
        dao.insert(row.copy(onPhone = true))
        dao.markOnPhone(id, files.media(id, ext).length(), row, probe)
    }

    /**
     * Queues [posts]' files and keeps the text of the thread around them. A file that is
     * already here is left alone. One in the trash comes back when the user asks for it, but
     * not when [automatic]: they threw it away.
     */
    suspend fun save(posts: List<ThreadPost>, thread: ThreadDetails, automatic: Boolean = false) {
        val now = clock()
        val subject = thread.posts.firstOrNull()?.let { StoredThread.of(thread.copy(posts = listOf(it)), now).title }
        posts.forEach { post ->
            val item = post.presentMedia ?: return@forEach
            val added = dao.insert(item.toEntity(thread, subject, now)) != -1L
            if (!added && !automatic) dao.byUrl(item.fullUrl)?.let { old ->
                if (old.trashedAt != null) dao.setTrashed(listOf(old.id), null)
                if (old.error != null) dao.setError(old.id, null)
            }
        }
        archive.keep(thread)
        fetchSoon()
    }

    /**
     * Moves a file to the trash. One that is still waiting goes there too: the server may have
     * it all the same, and a thread that saves by itself would put it in line again.
     */
    suspend fun unsave(url: String) {
        dao.byUrl(url)?.let { moveToTrash(listOf(it.id)) }
    }

    suspend fun retry(ids: List<String>) {
        ids.forEach { dao.setError(it, null) }
        fetchSoon()
    }

    suspend fun moveToTrash(ids: List<String>) = ids.chunked(SQL_ARGS).forEach { dao.setTrashed(it, clock()) }

    suspend fun restore(ids: List<String>) {
        ids.chunked(SQL_ARGS).forEach { dao.setTrashed(it, null) }
        fetchSoon()
    }

    /** Deletes for good, here and, once the server is reached, there. */
    suspend fun purge(ids: List<String>) = withContext(Dispatchers.IO) {
        ids.chunked(SQL_ARGS).flatMap { dao.byIds(it) }.forEach { purge(it) }
    }

    /** Empties the trash of everything older than a week, and drops files that were never finished. */
    suspend fun purgeExpired() = withContext(Dispatchers.IO) {
        dao.trashedBefore(clock() - SavedMedia.TRASH_MILLIS).forEach { purge(it) }
        files.deleteUnfinished(clock() - DAY_MILLIS)
    }

    private suspend fun purge(row: MediaEntity) {
        // Queued whether or not the upload is known to have finished: a file sent the moment
        // before the process died would come back otherwise. Deleting nothing is no error.
        cloud.queueDelete(RemoteDeleteEntity("m/${row.id}"))
        dao.delete(row.id)
        files.delete(row.id, row.ext)
    }

    private fun fetchSoon() {
        scheduleFetch()
        scope.launch { fetchPending() }
    }

    /**
     * Fetches everything queued, one file at a time. False when it stopped early because the
     * network is gone; the queue is intact and the caller should come back.
     */
    suspend fun fetchPending(): Boolean = fetching.withLock {
        var online = true
        while (online) {
            val row = dao.nextToFetch() ?: break
            downloading.value = row.id
            try {
                online = fetchOne(row)
            } finally {
                downloading.value = null
            }
        }
        online
    }

    /** False when the network is gone. Any other failure is written on the row and the queue moves on. */
    private suspend fun fetchOne(row: MediaEntity): Boolean {
        try {
            val probe = files.store(row.id, row.ext) { fetch(row.sourceUrl.orEmpty(), it) }
            dao.markOnPhone(row.id, files.media(row.id, row.ext).length(), row, probe)
            // Cancelled while it was coming in: the row is gone, so the file goes too.
            if (dao.byId(row.id) == null) files.delete(row.id, row.ext)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Vault", "Fetch failed", e)
            // One host that can't be reached is that file's trouble; the others may be fine.
            if (e.toNetworkError() == NetworkError.Offline && isOffline()) return false
            dao.setError(row.id, saveErrorOf(e).name)
        }
        return true
    }

    /** Gives files that failed for a passing reason another go; the ones 4chan dropped stay failed. */
    suspend fun retryFailed() {
        dao.clearErrors(SaveError.FAILED.name)
        fetchPending()
    }

    private fun saveErrorOf(e: Exception): SaveError = when {
        e is HttpException && e.code in setOf(403, 404, 410) -> SaveError.GONE
        e.message.orEmpty().contains("ENOSPC") -> SaveError.NO_SPACE
        else -> SaveError.FAILED
    }

    private fun MediaItem.toEntity(thread: ThreadDetails, subject: String?, now: Long) = MediaEntity(
        id = VaultFiles.newId(),
        sourceUrl = fullUrl,
        board = thread.board,
        threadNo = thread.threadNo,
        postNo = postNo,
        subject = subject,
        filename = filename,
        ext = ext.lowercase(),
        width = width,
        height = height,
        sizeBytes = sizeBytes,
        thumbnailUrl = thumbnailUrl,
        savedAt = now,
        soundUrl = soundUrl,
        spoiler = spoiler,
    )

    private companion object {
        /** SQLite takes at most 999 bound values in one statement on some builds. */
        const val SQL_ARGS = 500
        const val DAY_MILLIS = 86_400_000L
        const val USE_COUNTS_AGAIN = 1_800_000L
    }
}

/** Records a file that just arrived. What the file says about itself beats what the row guessed. */
internal suspend fun MediaDao.markOnPhone(id: String, sizeBytes: Long, row: MediaEntity, probe: Probe) = markOnPhone(
    id = id,
    sizeBytes = sizeBytes,
    width = probe.width ?: row.width,
    height = probe.height ?: row.height,
    durationMs = probe.durationMs ?: row.durationMs,
    hasAudio = probe.hasAudio ?: row.hasAudio,
)

fun MediaEntity.toDomain() = SavedMedia(
    id = id,
    sourceUrl = sourceUrl,
    board = board,
    threadNo = threadNo,
    postNo = postNo,
    subject = subject,
    filename = filename,
    ext = ext,
    width = width,
    height = height,
    sizeBytes = sizeBytes,
    thumbnailUrl = thumbnailUrl,
    savedAt = savedAt,
    durationMs = durationMs,
    hasAudio = hasAudio,
    soundUrl = soundUrl,
    spoiler = spoiler,
    onPhone = onPhone,
    uploadedAt = uploadedAt,
    trashedAt = trashedAt,
    error = error,
    keep = keep,
    away = away,
)
