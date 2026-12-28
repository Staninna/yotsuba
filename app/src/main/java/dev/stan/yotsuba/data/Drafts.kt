package dev.stan.yotsuba.data

import dev.stan.yotsuba.data.db.DraftDao
import dev.stan.yotsuba.data.db.DraftEntity
import dev.stan.yotsuba.data.media.makePostable
import dev.stan.yotsuba.data.vault.VaultFiles
import dev.stan.yotsuba.domain.model.Draft
import dev.stan.yotsuba.domain.model.DraftFile
import dev.stan.yotsuba.domain.model.quoting
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What the user has written and not sent, one draft for each thread and one new thread for each
 * board. The words are kept like anything else the user made. The file is a copy in [dir], in the
 * cache: Android may take it, and the draft then has no file.
 */
class Drafts(private val dao: DraftDao, private val dir: File, private val clock: () -> Long = System::currentTimeMillis) {

    suspend fun get(board: String, threadNo: Long): Draft = withContext(Dispatchers.IO) {
        dao.get(board, threadNo)?.toDomain() ?: Draft(board, threadNo)
    }

    suspend fun keep(draft: Draft) {
        if (draft.isEmpty) dao.delete(draft.board, draft.threadNo) else dao.put(draft.toEntity())
    }

    /** Puts a quote of [postNo] at the end of what was already written. */
    suspend fun quote(board: String, threadNo: Long, postNo: Long, text: String? = null) {
        val draft = get(board, threadNo)
        keep(draft.copy(comment = draft.comment.quoting(postNo, text)))
    }

    suspend fun remove(draft: Draft) {
        dao.delete(draft.board, draft.threadNo)
        discard(draft.file)
    }

    /**
     * Copies a file in with [write] and makes it something 4chan takes, within the bytes that
     * [limit] gives for its extension.
     */
    suspend fun attach(name: String, ext: String, limit: (ext: String) -> Long, write: suspend (File) -> Unit): DraftFile =
        withContext(Dispatchers.IO) {
            dir.mkdirs()
            val copy = File(dir, VaultFiles.newId() + ext.lowercase())
            try {
                write(copy)
                if (copy.length() == 0L) throw IOException("empty file")
                val sent = makePostable(copy, ext.lowercase(), limit)
                DraftFile(copy.path, name, sent, copy.length())
            } catch (e: Exception) {
                copy.delete()
                throw e
            }
        }

    suspend fun discard(file: DraftFile?) {
        if (file != null) withContext(Dispatchers.IO) { File(file.path).delete() }
    }

    private fun DraftEntity.toDomain() = Draft(
        board = board,
        threadNo = threadNo,
        name = name,
        options = options,
        subject = subject,
        comment = comment,
        file = file?.let { File(dir, it) }?.takeIf { it.isFile }?.let {
            DraftFile(it.path, fileName.orEmpty(), fileExt.orEmpty(), it.length(), spoiler)
        },
    )

    private fun Draft.toEntity() = DraftEntity(
        board = board,
        threadNo = threadNo,
        name = name,
        options = options,
        subject = subject,
        comment = comment,
        file = file?.let { File(it.path).name },
        fileName = file?.name,
        fileExt = file?.ext,
        spoiler = file?.spoiler == true,
        changedAt = clock(),
    )
}
