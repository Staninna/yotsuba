package dev.stan.yotsuba.data.vault

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.Log
import dev.stan.yotsuba.data.db.CloudDao
import dev.stan.yotsuba.data.db.MediaDao
import dev.stan.yotsuba.data.db.MediaEntity
import dev.stan.yotsuba.domain.model.SavedMedia
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** 2.x's `meta.json`: one per thread folder, describing the files next to it. */
@Serializable
data class LegacyThreadMeta(
    val board: String,
    val threadNo: Long? = null,
    val subject: String? = null,
    val files: List<LegacyFileMeta> = emptyList(),
    val snapshotAt: Long? = null,
)

@Serializable
data class LegacyFileMeta(
    val fileName: String,
    val postNo: Long? = null,
    val originalFilename: String? = null,
    val ext: String? = null,
    val url: String? = null,
    val thumbnailUrl: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val spoiler: Boolean = false,
    val savedAtMillis: Long? = null,
    val durationMs: Long? = null,
    val hasAudio: Boolean? = null,
    val soundUrl: String? = null,
)

/** `.trash/index.json`: where 2.x's deleted files came from. */
@Serializable
data class LegacyTrash(val items: List<Item> = emptyList()) {
    @Serializable
    data class Item(val entity: Row, val fileMeta: LegacyFileMeta? = null, val trashFile: String = "", val trashedAt: Long = 0)

    @Serializable
    data class Row(val board: String? = null, val threadNo: Long? = null, val subject: String? = null)
}

/** The old folder, as little of a file system as the import needs. */
interface OldFolder {
    data class Entry(val id: String, val name: String, val isDirectory: Boolean, val size: Long, val modifiedAt: Long)

    val root: Entry
    fun list(directory: Entry): List<Entry>
    fun open(file: Entry): InputStream
    fun delete(entry: Entry)
}

/** [OldFolder] behind the folder picker: the app has no other way in. */
class PickedFolder(private val resolver: ContentResolver, private val tree: Uri) : OldFolder {
    override val root: OldFolder.Entry =
        OldFolder.Entry(DocumentsContract.getTreeDocumentId(tree), "", isDirectory = true, size = 0, modifiedAt = 0)

    /** The picked folder's own name, to tell the user when it is not the old vault. */
    val name: String get() = root.id.substringAfterLast('/').substringAfterLast(':')

    override fun list(directory: OldFolder.Entry): List<OldFolder.Entry> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, directory.id)
        return resolver.query(children, COLUMNS, null, null, null)?.use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(
                        OldFolder.Entry(
                            id = c.getString(0),
                            name = c.getString(1),
                            isDirectory = c.getString(2) == Document.MIME_TYPE_DIR,
                            size = c.getLong(3),
                            modifiedAt = c.getLong(4),
                        ),
                    )
                }
            }
        } ?: throw IOException("cannot read ${directory.name}")
    }

    override fun open(file: OldFolder.Entry): InputStream =
        resolver.openInputStream(uri(file)) ?: throw IOException("cannot open ${file.name}")

    override fun delete(entry: OldFolder.Entry) {
        if (!DocumentsContract.deleteDocument(resolver, uri(entry))) throw IOException("cannot delete ${entry.name}")
    }

    private fun uri(entry: OldFolder.Entry): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, entry.id)

    private companion object {
        val COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
        )
    }
}

/**
 * Moves 2.x's folder on shared storage into the vault. File by file: copy, check the copy
 * against the original, write the row, and only then delete the original. Stopping halfway
 * loses nothing, and running it again carries on with what is left.
 */
class LegacyImport(
    private val media: MediaDao,
    private val cloud: CloudDao,
    private val files: VaultFiles,
    private val archive: ThreadArchive,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** [failed] files stay where they are. */
    data class Result(val moved: Int, val failed: Int)

    suspend fun run(folder: OldFolder, onProgress: suspend (moved: Int) -> Unit = {}): Result = withContext(io) {
        val run = Run(folder, onProgress)
        val directories = folder.list(folder.root).filter { it.isDirectory }
        for (board in directories.filter { !it.name.startsWith(".") }) run.attempt(board) {
            // Unsorted files lie directly in their bucket; everything else in a folder per thread.
            if (board.name == SavedMedia.UNSORTED_BOARD) {
                run.thread(board, board.name)
            } else {
                folder.list(board).filter { it.isDirectory && !it.name.startsWith(".") }.forEach { thread ->
                    run.attempt(thread) { run.thread(thread, board.name) }
                }
                run.deleteIfEmpty(board)
            }
        }
        // Last, so a file that was deleted once and saved again is known by then.
        directories.filter { it.name == TRASH }.forEach { run.attempt(it) { run.trash(it) } }
        if (run.failed == 0) cloud.legacyVaultDone()
        Result(run.moved, run.failed)
    }

    private inner class Run(private val folder: OldFolder, private val onProgress: suspend (Int) -> Unit) {
        var moved = 0
        var failed = 0

        /** What goes wrong with one file or folder is counted, and the rest goes on. */
        suspend fun attempt(entry: OldFolder.Entry, work: suspend () -> Unit) {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("LegacyImport", "Left ${entry.name} behind", e)
                failed++
            }
        }

        /** Files deleted in 2.x stay deleted: they move to the trash here, with what is left of their week. */
        suspend fun trash(directory: OldFolder.Entry) {
            val (index, trashed) = folder.list(directory).filter { !it.isDirectory }.partition { it.name == TRASH_INDEX }
            val items = index.firstNotNullOfOrNull { read<LegacyTrash>(it) }?.items.orEmpty()
                .associateBy { it.trashFile.substringAfterLast('/') }
            val failedBefore = failed
            trashed.forEach { file ->
                val item = items[file.name]
                val origin = Origin(
                    board = item?.entity?.board ?: SavedMedia.UNSORTED_BOARD,
                    threadNo = item?.entity?.threadNo ?: 0,
                    subject = item?.entity?.subject,
                    file = item?.fileMeta,
                    trashedAt = item?.trashedAt ?: System.currentTimeMillis(),
                )
                // 2.x put a number in front of the name, so that no two collide.
                attempt(file) { move(file, file.name.substringAfter('_'), origin) }
            }
            if (failed == failedBefore) folder.delete(directory)
        }

        suspend fun thread(directory: OldFolder.Entry, boardName: String) {
            val entries = folder.list(directory)
            // Nextcloud's own folder sync left conflict copies beside these, such as
            // "meta (conflicted copy).json". Each may know something the others don't.
            val metaFiles = entries.filter { it.isSidecar(META) }.sortedByDescending { it.name == "$META.json" }
            val postsFiles = entries.filter { it.isSidecar(POSTS) }.sortedByDescending { it.name == "$POSTS.json" }
            val metas = metaFiles.mapNotNull { read<LegacyThreadMeta>(it) }
            val meta = metas.firstOrNull()
            val threadNo = metas.firstNotNullOfOrNull { it.threadNo } ?: directory.name.takeWhile { it.isDigit() }.toLongOrNull() ?: 0L
            val board = meta?.board ?: boardName

            // The main copy last, so its reading of a post is the one that stays.
            postsFiles.reversed().forEach { file ->
                read<StoredThread>(file)?.let { archive.keep(it.copy(takenAt = meta?.snapshotAt ?: file.modifiedAt)) }
            }
            val failedBefore = failed
            val sidecars = metaFiles + postsFiles
            entries.filter { !it.isDirectory && !it.name.startsWith(".") && it !in sidecars }.forEach { file ->
                val described = metas.firstNotNullOfOrNull { m -> m.files.firstOrNull { it.fileName == file.name } }
                attempt(file) {
                    move(file, file.name, Origin(board, threadNo, meta?.subject, described))
                    moved++
                    onProgress(moved)
                }
            }
            if (failed > failedBefore) return
            // Everything that mattered is in the vault: the descriptions and the stills can go.
            entries.filter { it in sidecars || it.name == THUMBS }.forEach { folder.delete(it) }
            deleteIfEmpty(directory)
        }

        private fun OldFolder.Entry.isSidecar(kind: String) = !isDirectory && name.startsWith(kind) && name.endsWith(".json")

        fun deleteIfEmpty(directory: OldFolder.Entry) {
            if (folder.list(directory).isEmpty()) folder.delete(directory)
        }

        private suspend fun move(file: OldFolder.Entry, name: String, origin: Origin) {
            // A download 2.x never finished: there is nothing in it to keep.
            if (file.size == 0L && folder.open(file).use { it.read() } == -1) return folder.delete(file)
            // Moved before, but the process died before the original was gone; or saved again in 3.0.
            val known = origin.file?.url?.let { media.byUrl(it) }
            if (known == null || !known.onPhone && known.uploadedAt == null) {
                if (known != null) media.delete(known.id)
                val id = VaultFiles.newId()
                val ext = extensionOf(name)
                val probe = files.store(id, ext) { target -> copyChecked(file, target) }
                val row = rowFor(id, name.dropLast(ext.length), ext, file, origin, probe)
                // Deleted in 2.x and asked for again since: then it is wanted.
                if (media.insert(if (known == null) row else row.copy(trashedAt = known.trashedAt)) == -1L) {
                    files.delete(id, ext)
                    throw IOException("no row for ${file.name}")
                }
            }
            folder.delete(file)
        }

        /** Copies, then reads the copy back: the original is about to be deleted on its word. */
        private fun copyChecked(file: OldFolder.Entry, target: File) {
            val source = MessageDigest.getInstance("SHA-256")
            DigestInputStream(folder.open(file), source).use { input ->
                target.outputStream().use { out ->
                    input.copyTo(out)
                    out.fd.sync()
                }
            }
            val copy = MessageDigest.getInstance("SHA-256")
            DigestInputStream(target.inputStream(), copy).use { it.copyTo(java.io.OutputStream.nullOutputStream()) }
            if (target.length() != file.size || !source.digest().contentEquals(copy.digest())) {
                throw IOException("the copy of ${file.name} differs from the original")
            }
        }

        private fun rowFor(id: String, name: String, ext: String, file: OldFolder.Entry, origin: Origin, probe: Probe): MediaEntity {
            val meta = origin.file
            val named = NUMBERED.matchEntire(name)
            return MediaEntity(
                id = id,
                sourceUrl = meta?.url,
                board = origin.board,
                threadNo = origin.threadNo,
                postNo = meta?.postNo ?: named?.groupValues?.get(1)?.toLongOrNull(),
                subject = origin.subject,
                filename = meta?.originalFilename ?: named?.groupValues?.get(2) ?: name,
                ext = ext,
                width = probe.width ?: meta?.width ?: 0,
                height = probe.height ?: meta?.height ?: 0,
                sizeBytes = file.size,
                thumbnailUrl = meta?.thumbnailUrl,
                savedAt = meta?.savedAtMillis ?: file.modifiedAt,
                durationMs = probe.durationMs ?: meta?.durationMs,
                hasAudio = probe.hasAudio ?: meta?.hasAudio,
                soundUrl = meta?.soundUrl,
                spoiler = meta?.spoiler ?: false,
                onPhone = true,
                trashedAt = origin.trashedAt,
            )
        }

        private inline fun <reified T> read(file: OldFolder.Entry): T? = try {
            StoredThread.json.decodeFromString<T>(folder.open(file).use { it.readBytes().decodeToString() })
        } catch (e: IllegalArgumentException) {
            // A description that does not parse costs the file its details, not its place in the vault.
            Log.w("LegacyImport", "Unreadable ${file.name}", e)
            null
        }
    }

    /** What 2.x knew about a file and the thread around it. */
    private class Origin(
        val board: String,
        val threadNo: Long,
        val subject: String?,
        val file: LegacyFileMeta?,
        val trashedAt: Long? = null,
    )

    companion object {
        const val FOLDER_NAME = "Yotsuba"
        private const val TRASH = ".trash"
        private const val TRASH_INDEX = "index.json"
        private const val META = "meta"
        private const val POSTS = "posts"
        private const val THUMBS = ".thumbs"

        /** `<postNo>_<original name>`, how 2.x named its files. */
        private val NUMBERED = Regex("""(\d+)_(.+)""")

        fun extensionOf(name: String): String {
            val dot = name.lastIndexOf('.')
            return if (dot <= 0 || dot == name.lastIndex) "" else name.substring(dot).lowercase()
        }
    }
}
