package dev.stan.yotsuba.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import dev.stan.yotsuba.data.cloud.FileMark
import dev.stan.yotsuba.data.cloud.LocalObject
import dev.stan.yotsuba.domain.model.KeptThread
import dev.stan.yotsuba.domain.model.StoredFile
import kotlinx.coroutines.flow.Flow

/** Watched threads, history and hidden threads: what the user built up by reading. */
@Dao
interface LibraryDao {
    @Query("SELECT * FROM bookmarks ORDER BY bookmarkedAt DESC")
    fun bookmarks(): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks")
    suspend fun allBookmarks(): List<BookmarkEntity>

    @Query("SELECT * FROM bookmarks WHERE board = :board AND threadNo = :threadNo")
    fun bookmark(board: String, threadNo: Long): Flow<BookmarkEntity?>

    @Upsert
    suspend fun upsertBookmark(entity: BookmarkEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addMissingBookmarks(entities: List<BookmarkEntity>)

    @Query("DELETE FROM bookmarks WHERE board = :board AND threadNo = :threadNo")
    suspend fun deleteBookmark(board: String, threadNo: Long)

    /**
     * The one write to the read mark; it only ever rises, so a stale caller can't push it
     * back. A call that would not raise it writes no row, so it fires no invalidation either.
     */
    @Query(
        "UPDATE bookmarks SET readUpTo = MAX(COALESCE(readUpTo, 0), :postNo) " +
            "WHERE board = :board AND threadNo = :threadNo AND (readUpTo IS NULL OR readUpTo < :postNo)",
    )
    suspend fun markSeen(board: String, threadNo: Long, postNo: Long)

    /**
     * A refresh writes only the columns it owns. readUpTo, pinned and autoSave are never in
     * this statement, so what the user does meanwhile survives. A null [postNos] keeps the
     * stored list: the catalog moved the counts but the thread itself was not fetched.
     */
    @Query(
        "UPDATE bookmarks SET replyCount = :replyCount, imageCount = :imageCount, state = :state, " +
            "lastCheckedAt = :lastCheckedAt, lastActivityAt = :lastActivityAt, " +
            "postNos = COALESCE(:postNos, postNos) WHERE board = :board AND threadNo = :threadNo",
    )
    suspend fun updateRefresh(
        board: String, threadNo: Long, replyCount: Int, imageCount: Int, state: String,
        lastCheckedAt: Long?, lastActivityAt: Long?, postNos: String?,
    )

    @Query("UPDATE bookmarks SET state = :state, lastCheckedAt = :lastCheckedAt WHERE board = :board AND threadNo = :threadNo")
    suspend fun updateState(board: String, threadNo: Long, state: String, lastCheckedAt: Long?)

    @Query("UPDATE bookmarks SET pinned = :pinned WHERE board = :board AND threadNo = :threadNo")
    suspend fun setPinned(board: String, threadNo: Long, pinned: Boolean)

    @Query("UPDATE bookmarks SET autoSavedUpTo = :upTo WHERE board = :board AND threadNo = :threadNo")
    suspend fun setAutoSavedUpTo(board: String, threadNo: Long, upTo: Long?)

    @Query("SELECT * FROM bookmarks WHERE board = :board AND threadNo = :threadNo")
    suspend fun bookmarkNow(board: String, threadNo: Long): BookmarkEntity?

    @Query("DELETE FROM bookmarks WHERE state = 'DEAD'")
    suspend fun deleteDeadBookmarks()

    @Query("SELECT * FROM history ORDER BY viewedAt DESC")
    fun history(): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM history")
    suspend fun allHistory(): List<HistoryEntity>

    @Query("SELECT * FROM history WHERE board = :board AND threadNo = :threadNo")
    suspend fun historyOf(board: String, threadNo: Long): HistoryEntity?

    @Query(
        "UPDATE history SET subject = :subject, opExcerpt = :opExcerpt, thumbnailUrl = :thumbnailUrl, " +
            "viewedAt = :viewedAt WHERE board = :board AND threadNo = :threadNo",
    )
    suspend fun updateVisit(
        board: String, threadNo: Long, subject: String?, opExcerpt: String, thumbnailUrl: String?, viewedAt: Long,
    ): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addMissingHistory(entities: List<HistoryEntity>)

    /** Writes the visit columns only; scroll and read marks survive a revisit. */
    @Transaction
    suspend fun recordVisit(e: HistoryEntity) {
        if (updateVisit(e.board, e.threadNo, e.subject, e.opExcerpt, e.thumbnailUrl, e.viewedAt) == 0) {
            addMissingHistory(listOf(e))
        }
    }

    @Query("UPDATE history SET lastScrollPostNo = :postNo WHERE board = :board AND threadNo = :threadNo")
    suspend fun updateScroll(board: String, threadNo: Long, postNo: Long)

    @Query(
        "UPDATE history SET maxReadPostNo = :postNo WHERE board = :board AND threadNo = :threadNo " +
            "AND (maxReadPostNo IS NULL OR maxReadPostNo < :postNo)",
    )
    suspend fun updateMaxRead(board: String, threadNo: Long, postNo: Long)

    @Query("DELETE FROM history WHERE board = :board AND threadNo = :threadNo")
    suspend fun deleteHistory(board: String, threadNo: Long)

    @Query("DELETE FROM history")
    suspend fun clearHistory()

    @Query("DELETE FROM history WHERE viewedAt < :cutoff")
    suspend fun trimHistory(cutoff: Long)

    @Query("SELECT * FROM hidden_threads")
    fun hidden(): Flow<List<HiddenThreadEntity>>

    @Query("SELECT * FROM hidden_threads")
    suspend fun allHidden(): List<HiddenThreadEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun hide(entities: List<HiddenThreadEntity>)

    @Query("DELETE FROM hidden_threads WHERE board = :board AND threadNo = :threadNo")
    suspend fun unhide(board: String, threadNo: Long)

    @Query("SELECT postNo FROM claimed_posts WHERE board = :board AND threadNo = :threadNo")
    fun claimed(board: String, threadNo: Long): Flow<List<Long>>

    @Query("SELECT * FROM claimed_posts")
    suspend fun allClaimed(): List<ClaimedPostEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun claim(entities: List<ClaimedPostEntity>)

    @Query("DELETE FROM claimed_posts WHERE board = :board AND threadNo = :threadNo AND postNo = :postNo")
    suspend fun unclaim(board: String, threadNo: Long, postNo: Long)
}

@Dao
interface MediaDao {
    @Query("SELECT * FROM media WHERE trashedAt IS NULL ORDER BY savedAt DESC, postNo DESC")
    fun all(): Flow<List<MediaEntity>>

    @Query("SELECT * FROM media WHERE trashedAt IS NOT NULL ORDER BY trashedAt DESC")
    fun trash(): Flow<List<MediaEntity>>

    @Query("SELECT * FROM media WHERE id IN (:ids)")
    suspend fun byIds(ids: List<String>): List<MediaEntity>

    @Query("SELECT * FROM media WHERE id = :id")
    suspend fun byId(id: String): MediaEntity?

    @Query("SELECT * FROM media WHERE sourceUrl = :url")
    suspend fun byUrl(url: String): MediaEntity?

    @Query("SELECT id FROM media")
    suspend fun ids(): List<String>

    /** Ignores a file whose URL is already there; the caller learns which by the -1. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: MediaEntity): Long

    @Update
    suspend fun update(entity: MediaEntity)

    @Query("DELETE FROM media WHERE id = :id")
    suspend fun delete(id: String)

    /** The next file to fetch from its source, oldest wish first. */
    @Query(
        "SELECT * FROM media WHERE onPhone = 0 AND uploadedAt IS NULL AND trashedAt IS NULL AND error IS NULL " +
            "AND sourceUrl IS NOT NULL ORDER BY savedAt LIMIT 1",
    )
    suspend fun nextToFetch(): MediaEntity?

    @Query(
        "UPDATE media SET onPhone = 1, away = 0, error = NULL, sizeBytes = :sizeBytes, width = :width, height = :height, " +
            "durationMs = :durationMs, hasAudio = :hasAudio WHERE id = :id",
    )
    suspend fun markOnPhone(id: String, sizeBytes: Long, width: Int, height: Int, durationMs: Long?, hasAudio: Boolean?)

    @Query("UPDATE media SET error = :error WHERE id = :id")
    suspend fun setError(id: String, error: String?)

    @Query("UPDATE media SET error = NULL WHERE error = :error")
    suspend fun clearErrors(error: String)

    @Query("UPDATE media SET trashedAt = :at WHERE id IN (:ids)")
    suspend fun setTrashed(ids: List<String>, at: Long?)

    @Query("SELECT * FROM media WHERE trashedAt IS NOT NULL AND trashedAt < :cutoff")
    suspend fun trashedBefore(cutoff: Long): List<MediaEntity>

    /** Leaves the row alone when it was opened after [since], so leafing back and forth writes nothing. */
    @Query("UPDATE media SET usedAt = :at WHERE id = :id AND (usedAt IS NULL OR usedAt < :since)")
    suspend fun markUsed(id: String, at: Long, since: Long)

    @Query("UPDATE media SET keep = :keep WHERE id IN (:ids)")
    suspend fun setKeep(ids: List<String>, keep: Boolean?)

    /** Lets the sync take the files away at once, however lately they were opened. */
    @Query("UPDATE media SET usedAt = NULL WHERE id IN (:ids)")
    suspend fun forgetUse(ids: List<String>)
}

@Dao
interface ThreadDao {
    @Query("SELECT * FROM threads WHERE board = :board AND threadNo = :threadNo")
    suspend fun get(board: String, threadNo: Long): ThreadEntity?

    @Upsert
    suspend fun put(entity: ThreadEntity)

    @Query("DELETE FROM threads WHERE board = :board AND threadNo = :threadNo")
    suspend fun delete(board: String, threadNo: Long)

    @Insert
    suspend fun index(posts: List<PostSearchEntity>)

    @Query("DELETE FROM post_search WHERE board = :board AND threadNo = :threadNo")
    suspend fun unindex(board: String, threadNo: Long)

    /** Newest posts first: the vault reads that way everywhere else too. */
    @Query(
        "SELECT p.board, p.threadNo, p.postNo, p.name, t.title AS threadTitle, " +
            "snippet(post_search, char(1), char(2), '…', -1, 24) AS snippet " +
            "FROM post_search p JOIN threads t ON t.board = p.board AND t.threadNo = p.threadNo " +
            "WHERE post_search MATCH :match ORDER BY t.takenAt DESC, p.postNo DESC LIMIT :limit",
    )
    suspend fun search(match: String, limit: Int): List<PostHitRow>

    @Query("SELECT board, threadNo, title, postCount, takenAt FROM threads ORDER BY takenAt DESC")
    fun all(): Flow<List<KeptThread>>

    @Query("SELECT EXISTS (SELECT 1 FROM threads WHERE board = :board AND threadNo = :threadNo)")
    suspend fun exists(board: String, threadNo: Long): Boolean

    data class ThreadRef(val board: String, val threadNo: Long, val remoteId: String?)

    data class PostHitRow(
        val board: String,
        val threadNo: Long,
        val postNo: Long,
        val name: String?,
        val threadTitle: String,
        val snippet: String,
    )
}

@Dao
interface DraftDao {
    @Query("SELECT * FROM drafts WHERE board = :board AND threadNo = :threadNo")
    suspend fun get(board: String, threadNo: Long): DraftEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entity: DraftEntity)

    @Query("DELETE FROM drafts WHERE board = :board AND threadNo = :threadNo")
    suspend fun delete(board: String, threadNo: Long)
}

/** The sync's view: what still has to go to, or come from, the server. */
@Dao
interface CloudDao {
    @Query("SELECT id FROM media WHERE onPhone = 1 AND uploadedAt IS NULL AND trashedAt IS NULL ORDER BY savedAt DESC")
    suspend fun toUpload(): List<String>

    /** Every file outside the trash, newest first. */
    @Query(
        "SELECT id, ext, sizeBytes, savedAt, usedAt, keep, uploadedAt IS NOT NULL AS uploaded, onPhone, away " +
            "FROM media WHERE trashedAt IS NULL ORDER BY savedAt DESC",
    )
    suspend fun storedFiles(): List<StoredFile>

    /** The file has left this phone and its preview is there. */
    @Query("UPDATE media SET onPhone = 0, away = 1 WHERE id = :id")
    suspend fun markAway(id: String)

    /** The file has to come back; this puts it in line. */
    @Query("UPDATE media SET away = 0 WHERE id = :id")
    suspend fun markExpected(id: String)

    /** On the server for certain, it no longer matters that its own source once failed. */
    @Query("UPDATE media SET uploadedAt = :at, error = CASE WHEN :at IS NULL THEN error ELSE NULL END WHERE id = :id")
    suspend fun markUploaded(id: String, at: Long?)

    /** What the user said about files the server has. The objects there do not say it themselves. */
    @Query("SELECT id, trashedAt, keep FROM media WHERE uploadedAt IS NOT NULL AND (trashedAt IS NOT NULL OR keep IS NOT NULL) ORDER BY id")
    fun marks(): Flow<List<MarkedFile>>

    /**
     * Takes over what the server heard about its files up to [savedAt]. It heard of a file
     * that was taken out of the trash again as well: that one has no mark. What was thrown
     * away on this phone after that stays thrown away.
     */
    @Transaction
    suspend fun takeOverMarks(marks: Map<String, FileMark>, savedAt: Long) {
        emptyMarks(before = savedAt)
        marks.forEach { (id, mark) -> addMark(id, mark.trashedAt, mark.keep) }
    }

    /** Gives everything in the trash a new week. */
    @Query("UPDATE media SET trashedAt = :now WHERE trashedAt IS NOT NULL")
    suspend fun restartTrash(now: Long)

    @Query("UPDATE media SET trashedAt = NULL WHERE uploadedAt IS NOT NULL AND trashedAt < :before")
    suspend fun emptyMarks(before: Long)

    @Query("UPDATE media SET trashedAt = COALESCE(trashedAt, :trashedAt), keep = COALESCE(keep, :keep) WHERE id = :id")
    suspend fun addMark(id: String, trashedAt: Long?, keep: Boolean?)

    /** Files the database expects on this phone, to compare with what is really there. */
    @Query("SELECT id, ext FROM media WHERE onPhone = 1")
    suspend fun expectedFiles(): List<ExpectedFile>

    /** Files that left a preview behind. */
    @Query("SELECT id FROM media WHERE away = 1")
    suspend fun expectedPreviews(): List<String>

    @Query("UPDATE media SET onPhone = 0 WHERE id = :id")
    suspend fun markMissing(id: String)

    @Query("UPDATE media SET uploadedAt = NULL")
    suspend fun forgetUploads()

    @Query("UPDATE threads SET remoteId = NULL, uploadedAt = NULL, dirty = 1")
    suspend fun forgetThreadUploads()

    @Query("SELECT id, uploadedAt IS NOT NULL AS uploaded, sizeBytes, onPhone FROM media")
    suspend fun mediaIndex(): List<LocalObject>

    @Query("SELECT remoteId FROM threads WHERE remoteId IS NOT NULL")
    suspend fun threadIds(): List<String>

    /**
     * Threads whose text the server should get. One that is still being posted in changes all
     * day, so after its first upload it waits until [before], or until it is over.
     */
    @Query(
        "SELECT t.board, t.threadNo, t.remoteId FROM threads t " +
            "LEFT JOIN bookmarks b ON b.board = t.board AND b.threadNo = t.threadNo " +
            "WHERE t.dirty = 1 AND (t.uploadedAt IS NULL OR t.uploadedAt < :before " +
            "OR b.state IS NULL OR b.state IN ('ARCHIVED', 'DEAD'))",
    )
    suspend fun threadsToUpload(before: Long): List<ThreadDao.ThreadRef>

    /** Only clears the flag when nothing was added while the upload ran. */
    @Query(
        "UPDATE threads SET remoteId = :remoteId, uploadedAt = :at, " +
            "dirty = CASE WHEN takenAt = :takenAt THEN 0 ELSE 1 END WHERE board = :board AND threadNo = :threadNo",
    )
    suspend fun markThreadUploaded(board: String, threadNo: Long, remoteId: String, takenAt: Long, at: Long): Int

    @Query("UPDATE threads SET dirty = 1, uploadedAt = NULL, remoteId = NULL WHERE remoteId = :remoteId")
    suspend fun forgetThreadUpload(remoteId: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun queueDelete(entity: RemoteDeleteEntity)

    @Query("SELECT path FROM remote_deletes")
    suspend fun pendingDeletes(): List<String>

    @Query("DELETE FROM remote_deletes WHERE path = :path")
    suspend fun deleteDone(path: String)

    @Query("DELETE FROM remote_deletes")
    suspend fun forgetDeletes()

    /** Everything the sync still has to do, for the status line and to know when to run. */
    @Query(
        "SELECT (SELECT COUNT(*) FROM media WHERE onPhone = 1 AND uploadedAt IS NULL AND trashedAt IS NULL) AS uploads, " +
            "(SELECT COUNT(*) FROM media WHERE onPhone = 0 AND away = 0 AND uploadedAt IS NOT NULL AND trashedAt IS NULL) AS downloads, " +
            "(SELECT COUNT(*) FROM media WHERE onPhone = 1 AND keep = 0 AND uploadedAt IS NOT NULL AND trashedAt IS NULL) AS leaving, " +
            "(SELECT COUNT(*) FROM threads WHERE uploadedAt IS NULL) AS threads, " +
            "(SELECT COUNT(*) FROM remote_deletes) AS deletes",
    )
    fun pending(): Flow<PendingSync>

    @Query("SELECT * FROM legacy_vault LIMIT 1")
    fun legacyVault(): Flow<LegacyVaultEntity?>

    @Query("DELETE FROM legacy_vault")
    suspend fun legacyVaultDone()

    data class ExpectedFile(val id: String, val ext: String)

    data class MarkedFile(val id: String, val trashedAt: Long?, val keep: Boolean?)

    data class PendingSync(val uploads: Int, val downloads: Int, val leaving: Int, val threads: Int, val deletes: Int) {
        val total: Int get() = uploads + downloads + leaving + threads + deletes
    }
}
