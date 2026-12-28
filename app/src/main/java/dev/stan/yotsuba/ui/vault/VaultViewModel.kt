package dev.stan.yotsuba.ui.vault

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.stan.yotsuba.AppContainer
import dev.stan.yotsuba.data.media.Outgoing
import dev.stan.yotsuba.domain.model.KeptThread
import dev.stan.yotsuba.domain.model.PostHit
import dev.stan.yotsuba.domain.model.SavedMedia
import dev.stan.yotsuba.domain.model.VaultFilter
import dev.stan.yotsuba.domain.model.narrowed
import dev.stan.yotsuba.domain.model.threadKey
import java.io.IOException
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One item of the grid. */
sealed interface VaultCell {
    data class Month(val name: String) : VaultCell
    data class Tile(val media: SavedMedia) : VaultCell
}

/** A thread whose text is kept, and how many of its files are. */
data class KeptRow(val thread: KeptThread, val files: Int)

data class VaultContent(
    val cells: List<VaultCell>,
    /** The files in [cells], in the same order. */
    val shown: List<SavedMedia>,
    val filter: VaultFilter,
    val query: String,
    /** Posts in kept threads that hold the words of [query]. */
    val hits: List<PostHit>,
    val boards: List<String>,
    /** The kept threads, when the list is open instead of the grid. */
    val threads: List<KeptRow>?,
    /** The title of the thread [filter] is set to. */
    val threadTitle: String?,
    /** Some files are only on Nextcloud, so there is a difference to filter on. */
    val someAway: Boolean,
    /** Nothing was ever kept: no files and no threads. */
    val isEmpty: Boolean,
)

/** What the user asked to see. */
private data class Ask(val filter: VaultFilter = VaultFilter(), val query: String = "", val threads: Boolean = false)

class VaultViewModel(private val app: AppContainer) : ViewModel() {
    private val vault = app.vault
    private val ask = MutableStateFlow(Ask())

    /** Post hits with the query they answer, so an older answer never shows under newer words. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val hits = ask.map { it.query }.distinctUntilChanged().transformLatest { query ->
        emit(query to emptyList())
        if (query.isNotBlank()) {
            delay(TYPING_PAUSE)
            emit(query to app.archive.search(query))
        }
    }

    val content: StateFlow<VaultContent?> = combine(vault.items, app.archive.threads, ask, hits) { items, threads, ask, (asked, hits) ->
        items?.let { vaultContent(it, threads, ask.filter, ask.query, ask.threads, hits.takeIf { asked == ask.query }.orEmpty()) }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** There is a Nextcloud, so files can leave this phone. */
    val cloud: StateFlow<Boolean> = app.cloud.record.map { it.filesMayLeave }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun search(text: String) { ask.value = ask.value.copy(query = text) }
    fun setFilter(filter: VaultFilter) { ask.value = ask.value.copy(filter = filter, threads = false) }
    fun showThreads(on: Boolean) { ask.value = ask.value.copy(threads = on) }

    fun picture(media: SavedMedia): Any? = vault.picture(media)

    fun retry(media: SavedMedia) { app.scope.launch { vault.retry(listOf(media.id)) } }
    fun moveToTrash(ids: List<String>) { app.scope.launch { vault.moveToTrash(ids) } }
    fun restore(ids: List<String>) { app.scope.launch { vault.restore(ids) } }

    /** Forgets the thread's text; [undone] gets what brings it back. */
    fun deleteThread(thread: KeptThread, undone: (undo: () -> Unit) -> Unit) {
        viewModelScope.launch {
            val kept = app.archive.delete(thread.board, thread.threadNo) ?: return@launch
            undone { app.scope.launch { app.archive.keep(kept) } }
        }
    }

    /** Keeps [media] on this phone whatever the settings say, or with false on Nextcloud only. */
    fun setKeep(media: List<SavedMedia>, keep: Boolean) {
        app.scope.launch { vault.setKeep(media.map { it.id }, keep) }
    }

    /** Puts back what [media] said before [setKeep]. */
    fun undoKeep(media: List<SavedMedia>) {
        app.scope.launch { media.groupBy { it.keep }.forEach { (keep, files) -> vault.setKeep(files.map { it.id }, keep) } }
    }

    /** A share sheet for the files, or null when they can't all be had. */
    suspend fun share(media: List<SavedMedia>): Intent? = attempt { outgoing(media)?.let { app.export.shareIntent(it) } }

    suspend fun toGallery(media: List<SavedMedia>): Boolean = attempt { outgoing(media)?.let { app.export.toGallery(it) } } != null

    /** Fetches what only Nextcloud has. Files that never arrived anywhere are left out. */
    private suspend fun outgoing(media: List<SavedMedia>): List<Outgoing>? {
        media.filter { it.onlyInCloud }.forEach { app.sync.bring(it.id) }
        return media.filter { it.onPhone || it.onlyInCloud }.map { Outgoing(vault.file(it), it.filename, it.ext) }.ifEmpty { null }
    }

    private suspend fun <T> attempt(work: suspend () -> T): T? = try {
        work()
    } catch (e: IOException) {
        Log.w("Vault", "Could not hand out the files", e)
        null
    }

    /** Copies picked files into the vault; returns how many made it. */
    suspend fun add(uris: List<Uri>): Int = withContext(Dispatchers.IO) {
        val resolver = app.context.contentResolver
        uris.count { uri ->
            attempt {
                val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: uri.lastPathSegment.orEmpty()
                vault.add(name) { to ->
                    val from = resolver.openInputStream(uri) ?: throw IOException("cannot open the picked file")
                    from.use { input -> to.outputStream().use { input.copyTo(it) } }
                }
            } != null
        }
    }

    private companion object {
        const val TYPING_PAUSE = 200L
    }
}

private val monthName = DateTimeFormatter.ofPattern("LLLL yyyy")

/** The grid under a heading for each month, or without headings while searching. */
internal fun vaultContent(
    items: List<SavedMedia>,
    threads: List<KeptThread>,
    filter: VaultFilter,
    query: String,
    threadsOpen: Boolean,
    hits: List<PostHit>,
    zone: ZoneId = ZoneId.systemDefault(),
): VaultContent {
    val shown = items.narrowed(filter, query)
    var month: YearMonth? = null
    val cells = buildList {
        shown.forEach { media ->
            if (query.isBlank()) {
                val of = YearMonth.from(Instant.ofEpochMilli(media.savedAt).atZone(zone))
                if (of != month) add(VaultCell.Month(of.format(monthName)))
                month = of
            }
            add(VaultCell.Tile(media))
        }
    }
    val perThread = items.groupingBy { threadKey(it.board, it.threadNo) }.eachCount()
    return VaultContent(
        cells = cells,
        shown = shown,
        filter = filter,
        query = query,
        hits = hits,
        boards = items.map { it.board }.distinct().sorted(),
        threads = if (!threadsOpen) null else {
            threads.filter { it.title.contains(query.trim(), ignoreCase = true) || "/${it.board}/${it.threadNo}".contains(query.trim()) }
                .map { KeptRow(it, perThread[threadKey(it.board, it.threadNo)] ?: 0) }
        },
        threadTitle = filter.thread?.let { key ->
            threads.firstOrNull { threadKey(it.board, it.threadNo) == key }?.title ?: shown.firstOrNull()?.subject ?: key
        },
        someAway = items.any { it.onlyInCloud },
        isEmpty = items.isEmpty() && threads.isEmpty(),
    )
}
