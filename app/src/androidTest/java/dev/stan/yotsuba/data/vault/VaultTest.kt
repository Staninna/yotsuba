package dev.stan.yotsuba.data.vault

import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import dev.stan.yotsuba.FakeWeb
import dev.stan.yotsuba.FakeWeb.Companion.post
import dev.stan.yotsuba.Phone
import dev.stan.yotsuba.data.db.MediaEntity
import dev.stan.yotsuba.domain.model.SavedMedia
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Saving, the trash and the text that comes along, with real files. */
class VaultTest {
    private val phone = Phone()
    private val vault = phone.vault
    private val opening = post(100, "the <b>first</b> post", subject = "Bicycles", file = "cat")
    private val reply = post(101, "a reply about cogs", file = "dog", op = 100)

    @Before fun setUp() = phone.web.thread("n", opening, reply)
    @After fun tearDown() = phone.close()

    private suspend fun save(automatic: Boolean = false) = phone.read("n", 100).let { vault.save(it.posts, it, automatic) }

    private suspend fun row(postNo: Long): MediaEntity = phone.media().single { it.postNo == postNo }

    @Test fun aSavedFileIsOnThePhoneWithEverythingKnownAboutIt() = runBlocking {
        save()
        assertTrue(vault.fetchPending())
        val row = row(101)
        assertEquals("dog", row.filename)
        assertEquals("Bicycles", row.subject)
        assertEquals(listOf(64, 48), listOf(row.width, row.height))
        assertEquals(FakeWeb.PICTURE.size.toLong(), row.sizeBytes)
        assertTrue(row.onPhone)
        assertTrue(FakeWeb.PICTURE.contentEquals(phone.files.media(row.id, row.ext).readBytes()))
        // The name on disk gives nothing away.
        assertTrue(row.id.matches(Regex("[0-9a-f]{32}")))
    }

    @Test fun savingTwiceKeepsOneCopy() = runBlocking {
        save()
        save()
        assertTrue(vault.fetchPending())
        assertEquals(2, phone.media().size)
    }

    @Test fun withoutANetworkTheQueueWaits() = runBlocking {
        val thread = phone.read("n", 100)
        phone.web.offline = true
        vault.save(thread.posts, thread)
        assertFalse(vault.fetchPending())
        assertTrue(phone.media().none { it.onPhone || it.error != null })
        phone.settle()
        phone.web.offline = false
        assertTrue(vault.fetchPending())
        assertTrue(phone.media().all { it.onPhone })
    }

    @Test fun aHostThatCannotBeReachedDoesNotHoldUpTheRest() = runBlocking {
        phone.web.unreachable = FakeWeb.fileUrl("n", opening)
        save()
        assertTrue(vault.fetchPending())
        assertEquals(SaveError.FAILED.name, row(100).error)
        assertTrue(row(101).onPhone)
        phone.web.unreachable = null
        vault.retryFailed()
        assertTrue(row(100).onPhone)
    }

    @Test fun aFile4chanDroppedDoesNotHoldUpTheRest() = runBlocking {
        phone.web.gone(FakeWeb.fileUrl("n", opening))
        save()
        assertTrue(vault.fetchPending())
        assertEquals(SaveError.GONE.name, row(100).error)
        assertTrue(row(101).onPhone)
        // Not worth asking for again by itself.
        phone.web.asked.clear()
        vault.retryFailed()
        assertEquals(emptyList<String>(), phone.web.asked)
        // But the user may.
        phone.web.page(FakeWeb.fileUrl("n", opening), FakeWeb.PICTURE)
        vault.retry(listOf(row(100).id))
        assertTrue(vault.fetchPending())
        assertTrue(row(100).onPhone)
    }

    @Test fun theTrashGivesBackAWeekAndThenDeletes() = runBlocking {
        save()
        vault.fetchPending()
        val row = row(100)
        vault.moveToTrash(listOf(row.id))
        assertEquals(listOf(100L), vault.trash.first().map { it.postNo })
        vault.restore(listOf(row.id))
        assertEquals(emptyList<SavedMedia>(), vault.trash.first())

        vault.moveToTrash(listOf(row.id))
        phone.now += SavedMedia.TRASH_MILLIS
        vault.purgeExpired()
        assertTrue("the week is not over yet", phone.has(row))
        phone.now += 1
        vault.purgeExpired()
        assertFalse(phone.has(row))
        assertNull(phone.db.media().byId(row.id))
        assertEquals(listOf("m/${row.id}"), phone.db.cloud().pendingDeletes())
    }

    @Test fun openingAFileCountsOnceInHalfAnHour() = runBlocking {
        save()
        vault.fetchPending()
        val id = row(100).id
        val first = phone.now
        vault.opened(id)
        phone.now += 60_000
        vault.opened(id)
        assertEquals(first, row(100).usedAt)
        phone.now += 1_800_000
        vault.opened(id)
        assertEquals(phone.now, row(100).usedAt)
        vault.setKeep(listOf(id), false)
        assertNull("sent away, it need not wait for the hour after opening", row(100).usedAt)
    }

    @Test fun aHalfWrittenFileIsGoneAfterADay() = runBlocking {
        val half = phone.files.media("half", ".part")
        half.parentFile!!.mkdirs()
        half.writeText("half")
        half.setLastModified(phone.now)
        vault.purgeExpired()
        assertTrue("it may still be being written", half.exists())
        phone.now += 86_400_001
        vault.purgeExpired()
        assertFalse(half.exists())
    }

    @Test fun savingBringsAFileBackFromTheTrashUnlessItHappensByItself() = runBlocking {
        save()
        vault.fetchPending()
        vault.moveToTrash(listOf(row(100).id))
        save(automatic = true)
        assertNotNull(row(100).trashedAt)
        save()
        assertNull(row(100).trashedAt)
    }

    @Test fun unsavingTakesAWaitingFileOutOfTheQueue() = runBlocking {
        val thread = phone.read("n", 100)
        phone.web.offline = true
        vault.save(thread.posts, thread)
        vault.fetchPending()
        vault.unsave(FakeWeb.fileUrl("n", opening))
        assertNotNull("the server may have it all the same", row(100).trashedAt)
        phone.settle()
        phone.web.offline = false
        vault.save(thread.posts, thread, automatic = true)
        vault.fetchPending()
        assertEquals("nor does a thread that saves by itself ask for it again", listOf(false, true), listOf(100L, 101L).map { row(it).onPhone })
        vault.unsave(FakeWeb.fileUrl("n", reply))
        assertNotNull(row(101).trashedAt)
        // Undo puts it back in line.
        vault.save(thread.posts, thread)
        vault.fetchPending()
        assertTrue(phone.has(row(100)))
    }

    @Test fun aFileFromThePhoneIsAddedByItsName() = runBlocking {
        vault.add("Holiday.photo.PNG") { it.writeBytes(FakeWeb.PICTURE) }
        val row = phone.media().single()
        assertEquals(listOf("Holiday.photo", ".png", SavedMedia.LOCAL_BOARD), listOf(row.filename, row.ext, row.board))
        assertEquals(64, row.width)
        assertTrue(phone.has(row))
    }

    @Test fun aDocumentShowsItsFirstPage() = runBlocking {
        vault.add("Crane.pdf") { file ->
            val document = PdfDocument()
            val page = document.startPage(PdfDocument.PageInfo.Builder(200, 400, 1).create())
            page.canvas.drawRect(0f, 0f, 200f, 200f, Paint().apply { color = Color.RED })
            document.finishPage(page)
            file.outputStream().use(document::writeTo)
            document.close()
        }
        val saved = vault.items.first { !it.isNullOrEmpty() }!!.single()
        val picture = BitmapFactory.decodeFile((vault.picture(saved) as File).path)
        assertEquals(listOf(256, 512), listOf(picture.width, picture.height))
        assertTrue("the drawing", Color.green(picture.getPixel(128, 100)) < 60)
        assertTrue("white where nothing is drawn", Color.green(picture.getPixel(128, 400)) > 240)
    }

    @Test fun aBrokenDocumentIsStillSaved() = runBlocking {
        vault.add("Broken.pdf") { it.writeText("not a document") }
        assertTrue(phone.has(phone.media().single()))
    }

    // The text.

    @Test fun theTextOfASavedThreadIsFoundByAnyOfItsWords() = runBlocking {
        save()
        suspend fun hits(query: String) = phone.archive.search(query).map { it.postNo }
        assertEquals(listOf(101L), hits("cogs"))
        assertEquals("the start of a word is enough", listOf(101L), hits("COG repl"))
        assertEquals("the subject", listOf(100L), hits("bicycles"))
        assertEquals("the file name", listOf(101L), hits("dog"))
        assertEquals("words from two posts are in no post", emptyList<Long>(), hits("first cogs"))
        assertEquals("what looks like a query is just text", emptyList<Long>(), hits("\"cogs OR* -("))
        val hit = phone.archive.search("cogs").single()
        assertEquals("Bicycles", hit.threadTitle)
        assertTrue("cogs is marked in ${hit.snippet}", "\u0001cogs\u0002" in hit.snippet)
    }

    @Test fun aThreadKeptAgainAddsOnlyItsNewPosts() = runBlocking {
        save()
        phone.web.thread("n", opening, post(102, "more cogs", op = 100))
        phone.archive.keep(phone.read("n", 100))
        assertEquals("101 was deleted on 4chan and stays here", 3, phone.archive.get("n", 100)?.posts?.size)
        assertEquals(listOf(102L, 101L), phone.archive.search("cogs").map { it.postNo })
    }

    @Test fun aDeletedTextIsNoLongerFoundAndCanComeBack() = runBlocking {
        save()
        val gone = phone.archive.delete("n", 100)!!
        assertEquals(emptyList<Any>(), phone.archive.search("cogs"))
        assertNull(phone.archive.get("n", 100))
        phone.archive.keep(gone)
        assertEquals(1, phone.archive.search("cogs").size)
    }
}
