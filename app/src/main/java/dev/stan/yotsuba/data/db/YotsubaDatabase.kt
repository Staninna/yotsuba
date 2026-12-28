package dev.stan.yotsuba.data.db

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.serialization.Serializable

// The library's tables are serializable because the sync sends them along as they are.

@Serializable
@Entity(tableName = "bookmarks", primaryKeys = ["board", "threadNo"])
data class BookmarkEntity(
    val board: String,
    val threadNo: Long,
    val subject: String?,
    val opExcerpt: String,
    val thumbnailUrl: String?,
    val replyCount: Int,
    val imageCount: Int,
    val bookmarkedAt: Long,
    val lastCheckedAt: Long?,
    /** A `BookmarkState` name. */
    val state: String,
    /** The one read mark: the newest post the user has had on screen. Only markSeen writes it. */
    val readUpTo: Long? = null,
    /** Comma-separated post numbers as of the last refresh; unread = those past readUpTo. */
    val postNos: String = "",
    val pinned: Boolean = false,
    /** Catalog last_modified (epoch ms) as of the last refresh. */
    val lastActivityAt: Long? = null,
    /** The last post whose file auto-save took; null when auto-save is off. */
    val autoSavedUpTo: Long? = null,
)

@Serializable
@Entity(tableName = "history", primaryKeys = ["board", "threadNo"])
data class HistoryEntity(
    val board: String,
    val threadNo: Long,
    val subject: String?,
    val opExcerpt: String,
    val thumbnailUrl: String?,
    val viewedAt: Long,
    val lastScrollPostNo: Long?,
    /** Highest post number that has been on screen, the true "read up to" mark. */
    val maxReadPostNo: Long? = null,
)

@Serializable
@Entity(tableName = "hidden_threads", primaryKeys = ["board", "threadNo"])
data class HiddenThreadEntity(
    val board: String,
    val threadNo: Long,
    val hiddenAt: Long,
)

/** A post of the user's own: written in the app, or marked as theirs by hand. */
@Serializable
@Entity(tableName = "claimed_posts", primaryKeys = ["board", "threadNo", "postNo"])
data class ClaimedPostEntity(
    val board: String,
    val threadNo: Long,
    val postNo: Long,
    val claimedAt: Long,
)

/** Written and not sent yet. It stays on this phone and in its backup; the sync leaves it alone. */
@Entity(tableName = "drafts", primaryKeys = ["board", "threadNo"])
data class DraftEntity(
    val board: String,
    /** 0 for a new thread. */
    val threadNo: Long,
    val name: String,
    val options: String,
    val subject: String,
    val comment: String,
    /** The copy's name in the cache, where Android may delete it. */
    val file: String?,
    val fileName: String?,
    val fileExt: String?,
    val spoiler: Boolean,
    val changedAt: Long,
)

/**
 * One file in the vault. The row is also its place in every queue, so nothing in flight is
 * lost when the process dies:
 *
 * - `onPhone = 0, uploadedAt = null`: asked for, still to be fetched from [sourceUrl].
 * - `onPhone = 1, uploadedAt = null`: here, still to be uploaded.
 * - `onPhone = 0, uploadedAt` set: only on the server; the sync brings it back, unless [away]
 *   says that is where it belongs.
 */
@Entity(
    tableName = "media",
    indices = [
        Index("sourceUrl", unique = true),
        Index("savedAt"),
        Index("board", "threadNo"),
    ],
)
data class MediaEntity(
    /** 32 random hex digits; the file's name on the phone and on the server. */
    @PrimaryKey val id: String,
    val sourceUrl: String?,
    val board: String,
    val threadNo: Long,
    val postNo: Long?,
    val subject: String?,
    val filename: String,
    val ext: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val thumbnailUrl: String?,
    val savedAt: Long,
    val durationMs: Long? = null,
    val hasAudio: Boolean? = null,
    val soundUrl: String? = null,
    val spoiler: Boolean = false,
    val onPhone: Boolean = false,
    val uploadedAt: Long? = null,
    val trashedAt: Long? = null,
    val error: String? = null,
    /** When it was last opened, give or take half an hour. */
    val usedAt: Long? = null,
    /** The user's word on this one file: always on this phone, or not here. Null follows the settings. */
    val keep: Boolean? = null,
    /** Gone from this phone on purpose, with its preview left behind. */
    @ColumnInfo(defaultValue = "0") val away: Boolean = false,
)

/** A whole thread as text, kept because the user watches it or saved something from it. */
@Entity(tableName = "threads", primaryKeys = ["board", "threadNo"])
data class ThreadEntity(
    val board: String,
    val threadNo: Long,
    val title: String,
    val postCount: Int,
    val takenAt: Long,
    /** Gzipped JSON of the posts. */
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val posts: ByteArray,
    /** The server object holding the last uploaded version; null before the first upload. */
    val remoteId: String? = null,
    val uploadedAt: Long? = null,
    /** Changed since that upload. */
    val dirty: Boolean = true,
) {
    override fun equals(other: Any?): Boolean =
        other is ThreadEntity && board == other.board && threadNo == other.threadNo && takenAt == other.takenAt &&
            postCount == other.postCount && remoteId == other.remoteId && dirty == other.dirty &&
            posts.contentEquals(other.posts)

    override fun hashCode(): Int = 31 * board.hashCode() + threadNo.hashCode()
}

/** The words of every kept thread. The three numbers only say where a hit lives. */
@Fts4(tokenizer = FtsOptions.TOKENIZER_UNICODE61, notIndexed = ["board", "threadNo", "postNo"])
@Entity(tableName = "post_search")
data class PostSearchEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "rowid") val rowId: Int = 0,
    val board: String,
    val threadNo: Long,
    val postNo: Long,
    val subject: String?,
    val name: String?,
    val posterId: String?,
    val filename: String?,
    val body: String,
)

/** A server object that must go; kept until the server has confirmed. */
@Entity(tableName = "remote_deletes")
data class RemoteDeleteEntity(@PrimaryKey val path: String)

/** Present while 2.x's folder on shared storage still has to be brought in; one row at most. */
@Entity(tableName = "legacy_vault")
data class LegacyVaultEntity(@PrimaryKey val id: Int = 1, val files: Int)

@Database(
    entities = [
        BookmarkEntity::class, HistoryEntity::class, HiddenThreadEntity::class, ClaimedPostEntity::class,
        MediaEntity::class, ThreadEntity::class, PostSearchEntity::class, RemoteDeleteEntity::class, LegacyVaultEntity::class,
        DraftEntity::class,
    ],
    version = 16,
    exportSchema = true,
)
abstract class YotsubaDatabase : RoomDatabase() {
    abstract fun library(): LibraryDao
    abstract fun media(): MediaDao
    abstract fun threads(): ThreadDao
    abstract fun cloud(): CloudDao
    abstract fun drafts(): DraftDao

    companion object {
        fun open(context: Context): YotsubaDatabase =
            Room.databaseBuilder(context, YotsubaDatabase::class.java, "yotsuba.db")
                .addMigrations(MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16)
                .build()
    }
}

/**
 * 2.4.0 to 3.0. Bookmarks, history, hidden threads and claimed posts stay as they are. What was only an
 * index of the folder on shared storage goes: the import reads that folder itself, and
 * `legacy_vault` remembers that there is one.
 */
val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `bookmarks` ADD COLUMN `autoSavedUpTo` INTEGER")

        db.execSQL("CREATE TABLE IF NOT EXISTS `legacy_vault` (`id` INTEGER NOT NULL, `files` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL(
            "INSERT INTO `legacy_vault` (`id`, `files`) " +
                "SELECT 1, COUNT(*) FROM `saved_media` WHERE `absolutePath` != '' HAVING COUNT(*) > 0",
        )
        db.execSQL("DROP TABLE `saved_media`")
        db.execSQL("DROP TABLE `downloaded_media`")
        db.execSQL("DROP TABLE `usage_events`")

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `media` (`id` TEXT NOT NULL, `sourceUrl` TEXT, `board` TEXT NOT NULL, " +
                "`threadNo` INTEGER NOT NULL, `postNo` INTEGER, `subject` TEXT, `filename` TEXT NOT NULL, " +
                "`ext` TEXT NOT NULL, `width` INTEGER NOT NULL, `height` INTEGER NOT NULL, " +
                "`sizeBytes` INTEGER NOT NULL, `thumbnailUrl` TEXT, `savedAt` INTEGER NOT NULL, " +
                "`durationMs` INTEGER, `hasAudio` INTEGER, `soundUrl` TEXT, `spoiler` INTEGER NOT NULL, " +
                "`onPhone` INTEGER NOT NULL, `uploadedAt` INTEGER, `trashedAt` INTEGER, `error` TEXT, " +
                "PRIMARY KEY(`id`))",
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_media_sourceUrl` ON `media` (`sourceUrl`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_media_savedAt` ON `media` (`savedAt`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_media_board_threadNo` ON `media` (`board`, `threadNo`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `threads` (`board` TEXT NOT NULL, `threadNo` INTEGER NOT NULL, " +
                "`title` TEXT NOT NULL, `postCount` INTEGER NOT NULL, `takenAt` INTEGER NOT NULL, " +
                "`posts` BLOB NOT NULL, `remoteId` TEXT, `uploadedAt` INTEGER, `dirty` INTEGER NOT NULL, " +
                "PRIMARY KEY(`board`, `threadNo`))",
        )
        db.execSQL(
            "CREATE VIRTUAL TABLE IF NOT EXISTS `post_search` USING FTS4(`board` TEXT NOT NULL, " +
                "`threadNo` INTEGER NOT NULL, `postNo` INTEGER NOT NULL, `subject` TEXT, `name` TEXT, " +
                "`posterId` TEXT, `filename` TEXT, `body` TEXT NOT NULL, tokenize=unicode61, " +
                "notindexed=`board`, notindexed=`threadNo`, notindexed=`postNo`)",
        )
        db.execSQL("CREATE TABLE IF NOT EXISTS `remote_deletes` (`path` TEXT NOT NULL, PRIMARY KEY(`path`))")
    }
}

/** 3.0 to 3.1: files can live on Nextcloud alone. */
val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `media` ADD COLUMN `usedAt` INTEGER")
        db.execSQL("ALTER TABLE `media` ADD COLUMN `keep` INTEGER")
        db.execSQL("ALTER TABLE `media` ADD COLUMN `away` INTEGER NOT NULL DEFAULT 0")
    }
}

/** 3.1 to 3.2: posts are written in the app. */
val MIGRATION_15_16 = object : Migration(15, 16) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `drafts` (`board` TEXT NOT NULL, `threadNo` INTEGER NOT NULL, " +
                "`name` TEXT NOT NULL, `options` TEXT NOT NULL, `subject` TEXT NOT NULL, `comment` TEXT NOT NULL, " +
                "`file` TEXT, `fileName` TEXT, `fileExt` TEXT, `spoiler` INTEGER NOT NULL, " +
                "`changedAt` INTEGER NOT NULL, PRIMARY KEY(`board`, `threadNo`))",
        )
    }
}
