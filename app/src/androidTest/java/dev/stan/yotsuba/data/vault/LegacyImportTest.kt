package dev.stan.yotsuba.data.vault

import dev.stan.yotsuba.FakeWeb
import dev.stan.yotsuba.Phone
import dev.stan.yotsuba.data.db.LegacyVaultEntity
import dev.stan.yotsuba.testDir
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The move out of 2.x's folder on shared storage. The originals go, so this has to be right. */
class LegacyImportTest {
    private val phone = Phone()
    private val root = testDir()
    private val folder = FolderOnDisk(root)

    @Before fun setUp() {
        phone.db.openHelper.writableDatabase.execSQL("INSERT INTO legacy_vault (id, files) VALUES (1, 3)")
        write(
            "g/100 - Thinkpads/meta.json",
            """{"board":"g","threadNo":100,"subject":"Thinkpads","threadUrl":"x","snapshotAt":77,"files":[
                {"fileName":"100_cat.png","postNo":100,"tim":1,"originalFilename":"cat: the original","ext":".png",
                 "url":"https://i.4cdn.org/g/1.png","thumbnailUrl":"https://i.4cdn.org/g/1s.jpg","spoiler":true,"savedAtMillis":55}]}""",
        )
        write(
            "g/100 - Thinkpads/posts.json",
            """{"board":"g","threadNo":100,"posts":[{"no":100,"isOp":true,"subject":"Thinkpads","body":{"segments":[{"text":"trackpoints"}]}}]}""",
        )
        write("g/100 - Thinkpads/100_cat.png", FakeWeb.PICTURE)
        write("g/100 - Thinkpads/101_undescribed.PNG", FakeWeb.PICTURE + 1)
        write("g/100 - Thinkpads/.thumbs/100_cat.jpg", FakeWeb.PICTURE)
        write("_unsorted/loose.png", FakeWeb.PICTURE + 2)
        write(".trash/index.json", "{}")
    }

    @After fun tearDown() {
        phone.close()
        root.deleteRecursively()
    }

    private fun write(path: String, text: String) = write(path, text.encodeToByteArray())
    private fun write(path: String, bytes: ByteArray) = File(root, path).run {
        parentFile!!.mkdirs()
        writeBytes(bytes)
    }

    private fun left() = root.walkTopDown().filter { it.isFile }.map { it.relativeTo(root).path }.toSet()

    @Test fun everyFileMovesInWithWhatWasKnownAboutIt() = runBlocking {
        assertEquals(LegacyImport.Result(moved = 3, failed = 0), phone.import.run(folder))
        val rows = phone.media().associateBy { it.filename }
        assertEquals(setOf("cat: the original", "undescribed", "loose"), rows.keys)
        rows.getValue("cat: the original").run {
            assertEquals(listOf("g", 100L, 100L, "Thinkpads"), listOf(board, threadNo, postNo, subject))
            assertEquals("https://i.4cdn.org/g/1.png", sourceUrl)
            assertEquals(55, savedAt)
            assertTrue(spoiler)
            assertTrue(FakeWeb.PICTURE.contentEquals(phone.files.media(id, ext).readBytes()))
        }
        // Its name still says which post it came from.
        rows.getValue("undescribed").run { assertEquals(listOf(101L, ".png"), listOf(postNo, ext)) }
        assertEquals("_unsorted", rows.getValue("loose").board)

        val text = phone.archive.get("g", 100)!!
        assertEquals("trackpoints", text.posts.single().body.plainText)
        assertEquals(77L, phone.archive.takenAt("g", 100))
        assertEquals(1, phone.archive.search("trackpoint").size)

        assertEquals("nothing is left", emptySet<String>(), left())
        assertFalse(File(root, "g").exists())
        assertNull(phone.db.cloud().legacyVault().first())
    }

    @Test fun conflictCopiesOfTheDescriptionsAreReadAndNotTakenForFiles() = runBlocking {
        write(
            "g/100 - Thinkpads/meta (conflicted copy 2026-12-01 101010).json",
            """{"board":"g","threadNo":100,"files":[{"fileName":"101_undescribed.PNG","postNo":101,"originalFilename":"dog"}]}""",
        )
        write(
            "g/100 - Thinkpads/posts (2).json",
            """{"board":"g","threadNo":100,"posts":[{"no":100,"body":{"segments":[{"text":"older"}]}},{"no":101,"body":{"segments":[{"text":"only here"}]}}]}""",
        )
        assertEquals(LegacyImport.Result(moved = 3, failed = 0), phone.import.run(folder))
        assertEquals(setOf("cat: the original", "dog", "loose"), phone.media().map { it.filename }.toSet())
        assertEquals(listOf("trackpoints", "only here"), phone.archive.get("g", 100)!!.posts.map { it.body.plainText })
        assertEquals(emptySet<String>(), left())
    }

    @Test fun whatWasDeletedIn2xStaysDeletedAndCanStillComeBack() = runBlocking {
        write(
            ".trash/index.json",
            """{"items":[{"entity":{"url":"https://i.4cdn.org/g/2.png","board":"g","threadNo":100,"subject":"Thinkpads","displayName":"102_dog.png",
                "absolutePath":"x","savedAt":1},"fileMeta":{"fileName":"102_dog.png","postNo":102,"originalFilename":"dog","ext":".png",
                "url":"https://i.4cdn.org/g/2.png"},"dir":"x","trashFile":"/storage/emulated/0/Yotsuba/.trash/987_102_dog.png","trashedAt":66}]}""",
        )
        write(".trash/987_102_dog.png", FakeWeb.PICTURE + 3)
        write(".trash/988_unknown.png", FakeWeb.PICTURE + 4)
        assertEquals("the trash does not count", LegacyImport.Result(moved = 3, failed = 0), phone.import.run(folder))
        val trash = phone.media().filter { it.trashedAt != null }.associateBy { it.filename }
        assertEquals(setOf("dog", "unknown"), trash.keys)
        trash.getValue("dog").run { assertEquals(listOf("g", 100L, 102L, 66L), listOf(board, threadNo, postNo, trashedAt)) }
        assertTrue(trash.values.all { phone.has(it) })
        assertEquals(emptySet<String>(), left())
    }

    @Test fun aFolderThatCannotBeReadDoesNotStopTheOthers() = runBlocking {
        folder.broken = "meta.json"
        assertEquals(LegacyImport.Result(moved = 1, failed = 1), phone.import.run(folder))
        assertEquals(listOf("loose"), phone.media().map { it.filename })
        folder.broken = null
        assertEquals(LegacyImport.Result(moved = 2, failed = 0), phone.import.run(folder))
        assertEquals(emptySet<String>(), left())
    }

    @Test fun anEmptyFileIsNoReasonToStopHalfway() = runBlocking {
        write("g/100 - Thinkpads/103_never finished.webm", ByteArray(0))
        assertEquals(0, phone.import.run(folder).failed)
        assertEquals(3, phone.media().size)
        assertEquals(emptySet<String>(), left())
    }

    @Test fun aFileThatCannotBeCopiedStaysAndTheNextRunFinishes() = runBlocking {
        folder.broken = "100_cat.png"
        assertEquals(LegacyImport.Result(moved = 2, failed = 1), phone.import.run(folder))
        assertTrue("its description is still needed", left().containsAll(setOf("g/100 - Thinkpads/100_cat.png", "g/100 - Thinkpads/meta.json")))
        assertEquals(LegacyVaultEntity(files = 3), phone.db.cloud().legacyVault().first())

        folder.broken = null
        assertEquals(LegacyImport.Result(moved = 1, failed = 0), phone.import.run(folder))
        assertEquals(3, phone.media().size)
        assertEquals("cat: the original", phone.media().single { it.sourceUrl != null }.filename)
    }

    @Test fun aCopyThatDiffersFromItsOriginalIsNotTrusted() = runBlocking {
        folder.shortened = "100_cat.png"
        assertEquals(1, phone.import.run(folder).failed)
        assertTrue("g/100 - Thinkpads/100_cat.png" in left())
        assertEquals(2, phone.media().size)
    }

    @Test fun aRunThatDiedBeforeDeletingTheOriginalMakesNoSecondCopy() = runBlocking {
        folder.undeletable = true
        phone.import.run(folder)
        folder.undeletable = false
        phone.import.run(folder)
        assertEquals(1, phone.media().count { it.sourceUrl == "https://i.4cdn.org/g/1.png" })
        assertEquals(emptySet<String>(), left())
    }

    @Test fun anUnreadableDescriptionCostsOnlyTheDetails() = runBlocking {
        write("g/100 - Thinkpads/meta.json", "{ not json")
        assertEquals(LegacyImport.Result(moved = 3, failed = 0), phone.import.run(folder))
        phone.media().single { it.filename == "cat" }.run { assertEquals(listOf("g", 100L, 100L), listOf(board, threadNo, postNo)) }
    }
}

/** [OldFolder] over plain files, with the ways it can go wrong. */
private class FolderOnDisk(private val directory: File) : OldFolder {
    var broken: String? = null
    var shortened: String? = null
    var undeletable = false

    override val root = directory.toEntry()
    override fun list(directory: OldFolder.Entry) = File(directory.id).listFiles().orEmpty().map { it.toEntry() }

    override fun open(file: OldFolder.Entry): InputStream {
        if (file.name == broken) throw IOException("cannot read ${file.name}")
        val bytes = File(file.id).readBytes()
        return bytes.copyOf(if (file.name == shortened) bytes.size - 1 else bytes.size).inputStream()
    }

    override fun delete(entry: OldFolder.Entry) {
        if (undeletable) throw IOException("cannot delete ${entry.name}")
        File(entry.id).deleteRecursively()
    }

    private fun File.toEntry() = OldFolder.Entry(path, name, isDirectory, length(), lastModified())
}
