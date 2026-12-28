package dev.stan.yotsuba.data.db

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** The update from 2.4.0: what the user built up stays, and the old folder is remembered. */
class MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), YotsubaDatabase::class.java)

    private fun migrate(fill: (SupportSQLiteDatabase) -> Unit): SupportSQLiteDatabase {
        helper.createDatabase(NAME, 13).use(fill)
        return helper.runMigrationsAndValidate(NAME, 16, true, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16)
    }

    private fun SupportSQLiteDatabase.rows(sql: String): List<List<String?>> = query(sql).use { c ->
        generateSequence { if (c.moveToNext()) List(c.columnCount) { c.getString(it) } else null }.toList()
    }

    @Test fun watchedThreadsHistoryHiddenThreadsAndClaimedPostsStay() {
        val db = migrate {
            it.execSQL(
                "INSERT INTO bookmarks (board, threadNo, subject, opExcerpt, replyCount, imageCount, bookmarkedAt, state, " +
                    "readUpTo, postNos, pinned, lastActivityAt) VALUES ('g', 1, 's', 'e', 3, 1, 10, 'ALIVE', 7, '8,9', 1, 20)",
            )
            it.execSQL("INSERT INTO history (board, threadNo, opExcerpt, viewedAt, lastScrollPostNo, maxReadPostNo) VALUES ('g', 1, 'e', 5, 6, 7)")
            it.execSQL("INSERT INTO hidden_threads (board, threadNo, hiddenAt) VALUES ('g', 2, 3)")
            it.execSQL("INSERT INTO claimed_posts (board, threadNo, postNo, claimedAt) VALUES ('g', 1, 8, 4)")
            it.execSQL("INSERT INTO usage_events (kind, at) VALUES ('open', 1)")
        }
        assertEquals(
            listOf(listOf("g", "1", "s", "7", "8,9", "1", "20", null)),
            db.rows("SELECT board, threadNo, subject, readUpTo, postNos, pinned, lastActivityAt, autoSavedUpTo FROM bookmarks"),
        )
        assertEquals(listOf(listOf("6", "7")), db.rows("SELECT lastScrollPostNo, maxReadPostNo FROM history"))
        assertEquals(listOf(listOf("g", "2")), db.rows("SELECT board, threadNo FROM hidden_threads"))
        assertEquals(listOf(listOf("8")), db.rows("SELECT postNo FROM claimed_posts"))
        assertEquals("nothing to bring in", emptyList<Any>(), db.rows("SELECT * FROM legacy_vault"))
        db.close()
    }

    @Test fun aVaultOnSharedStorageIsRemembered() {
        val db = migrate {
            listOf("a" to "/sdcard/Yotsuba/g/1/a.jpg", "b" to "/sdcard/Yotsuba/g/1/b.jpg", "lost" to "").forEach { (url, path) ->
                it.execSQL("INSERT INTO saved_media (url, displayName, absolutePath, savedAt) VALUES ('$url', '$url', '$path', 1)")
            }
        }
        assertEquals(listOf(listOf("1", "2")), db.rows("SELECT id, files FROM legacy_vault"))
        assertEquals("the import reads the folder, not the old index", emptyList<Any>(), db.rows("SELECT * FROM media"))
        db.close()
    }

    @Test fun theVaultOf30StaysAsItIsAndNothingCountsAsSentAway() {
        helper.createDatabase(NAME, 14).use {
            fun row(id: String, onPhone: Int, uploadedAt: String, trashedAt: String) = it.execSQL(
                "INSERT INTO media (id, sourceUrl, board, threadNo, filename, ext, width, height, sizeBytes, savedAt, spoiler, onPhone, uploadedAt, trashedAt) " +
                    "VALUES ('$id', 'u/$id', 'g', 1, 'cat', '.jpg', 1, 2, 3, 4, 0, $onPhone, $uploadedAt, $trashedAt)",
            )
            row("both", 1, "5", "NULL")
            row("server", 0, "5", "NULL")
            row("trash", 1, "NULL", "6")
        }
        val db = helper.runMigrationsAndValidate(NAME, 15, true, MIGRATION_14_15)
        assertEquals(
            listOf(
                listOf("both", "1", "5", null, null, null, "0"),
                listOf("server", "0", "5", null, null, null, "0"),
                listOf("trash", "1", null, "6", null, null, "0"),
            ),
            db.rows("SELECT id, onPhone, uploadedAt, trashedAt, usedAt, keep, away FROM media ORDER BY id"),
        )
        db.close()
    }

    @Test fun version32AddsDraftsAndKeepsWhatIsMine() {
        helper.createDatabase(NAME, 15).use {
            it.execSQL("INSERT INTO claimed_posts (board, threadNo, postNo, claimedAt) VALUES ('g', 1, 2, 3)")
        }
        val db = helper.runMigrationsAndValidate(NAME, 16, true, MIGRATION_15_16)
        assertEquals(listOf(listOf("g", "1", "2", "3")), db.rows("SELECT board, threadNo, postNo, claimedAt FROM claimed_posts"))
        assertEquals(listOf(listOf("0")), db.rows("SELECT COUNT(*) FROM drafts"))
        db.close()
    }

    private companion object {
        const val NAME = "migration-test"
    }
}
