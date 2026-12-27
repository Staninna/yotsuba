package dev.stan.yotsuba.data.cloud

import dev.stan.yotsuba.FakeWeb
import dev.stan.yotsuba.FakeWeb.Companion.post
import dev.stan.yotsuba.MemoryServer
import dev.stan.yotsuba.Phone
import dev.stan.yotsuba.data.cloud.CloudSync.Outcome
import dev.stan.yotsuba.data.db.RemoteDeleteEntity
import dev.stan.yotsuba.data.net.HttpException
import dev.stan.yotsuba.domain.model.SavedMedia
import dev.stan.yotsuba.domain.model.ThemeMode
import java.net.UnknownHostException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Two phones and one server that only remembers: what goes up, what goes, and what comes back. */
class CloudSyncTest {
    private val web = FakeWeb()
    private val server = MemoryServer()
    private val phone = Phone(web, server)
    private val other = Phone(web, server)
    private val opening = post(100, "about cogs", subject = "Bicycles", file = "cat")

    @Before fun setUp() = web.thread("n", opening, post(101, "reply", file = "dog", op = 100))
    @After fun tearDown() {
        phone.close()
        other.close()
    }

    private suspend fun Phone.save() {
        val thread = read("n", 100)
        vault.save(thread.posts, thread)
        assertTrue(vault.fetchPending())
    }

    /** [phone] with two saved files, connected and synced. */
    private suspend fun synced() {
        phone.save()
        phone.sync.connect(Phone.ACCOUNT)
        assertEquals(Outcome.DONE, phone.sync.run())
    }

    private suspend fun code() = phone.cloud.now().code!!

    private fun names(folder: String) = server.objects.keys.filter { it.startsWith("$folder/") }.map { it.substringAfter('/') }.toSet()

    @Test fun everythingGoesUpAndNothingOfItCanBeRead() = runBlocking {
        synced()
        assertEquals(phone.media().map { it.id }.toSet(), names("m"))
        assertEquals(1, names("t").size)
        assertEquals(1, names("s").size)
        assertTrue(phone.media().all { it.uploadedAt != null })
        assertTrue(server.objects.keys.all { it.matches(Regex("[mts]/[0-9a-f]{32}")) })
        val everything = server.objects.values.joinToString("") { it.toString(Charsets.ISO_8859_1) }
        listOf("cogs", "Bicycles", "cat", "4cdn", "PNG").forEach { assertFalse("$it is readable", it in everything) }
        assertNull(phone.cloud.now().error)
        assertEquals(0, phone.db.cloud().pending().first().total)
    }

    @Test fun aSecondRunWritesNothingAndNoObjectIsEverWrittenTwice() = runBlocking {
        synced()
        val before = server.written.size
        phone.now += 2 * DAY
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals(before, server.written.size)

        // The thread grows and the settings change: both become new objects, the old ones go.
        web.thread("n", opening, post(101, "reply", file = "dog", op = 100), post(102, "more", op = 100))
        phone.archive.keep(phone.read("n", 100))
        phone.settings.update { it.copy(themeMode = ThemeMode.DARK) }
        val (thread, state) = names("t") to names("s")
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals(listOf(1, 1), listOf(names("t").size, names("s").size))
        assertNotEquals(thread, names("t"))
        assertNotEquals(state, names("s"))
        assertEquals(server.written.size, server.written.toSet().size)
    }

    @Test fun aNewPhoneGetsEverythingBackWithTheCode() = runBlocking {
        phone.library.watch(phone.read("n", 100))
        phone.library.markSeen("n", 100, 101)
        phone.library.recordVisit(phone.read("n", 100))
        phone.library.hide("n", 5)
        phone.library.setClaimed("n", 100, 101, true)
        phone.settings.update { it.copy(themeMode = ThemeMode.DARK, favouriteBoards = linkedSetOf("n", "g")) }
        synced()

        other.sync.connect(Phone.ACCOUNT)
        assertNull("the server's vault wants its own code", other.cloud.now().code)
        assertEquals(Outcome.NEEDS_USER, other.sync.run())
        assertFalse(other.sync.enterCode(RecoveryCode.format(RecoveryCode.newSecret())))
        assertFalse(other.sync.enterCode("nonsense"))
        assertTrue(other.sync.enterCode(code().lowercase()))
        web.asked.clear()
        assertEquals(Outcome.DONE, other.sync.run())

        assertEquals("nothing came from 4chan", emptyList<String>(), web.asked)
        val mine = phone.media().associateBy { it.id }
        val theirs = other.media()
        assertEquals(mine.keys, theirs.map { it.id }.toSet())
        theirs.forEach {
            assertEquals(mine.getValue(it.id).copy(uploadedAt = null), it.copy(uploadedAt = null))
            assertArrayEquals(FakeWeb.PICTURE, other.files.media(it.id, it.ext).readBytes())
        }
        assertEquals(listOf(100L), other.archive.search("cogs").map { it.postNo })
        assertEquals(101L, other.library.watched("n", 100).first()?.readUpTo)
        assertEquals(1, other.library.history.first().size)
        assertEquals(1, other.library.hidden.first().size)
        assertEquals(setOf(101L), other.library.claimed("n", 100).first())
        assertEquals(phone.settings.settings.first(), other.settings.settings.first())
        assertEquals("and nothing had to go up again", 2, names("m").size)
    }

    @Test fun aDeletedFileGoesFromTheServerAfterItsWeek() = runBlocking {
        synced()
        val row = phone.media().first()
        phone.vault.moveToTrash(listOf(row.id))
        phone.now += 2 * DAY
        phone.sync.run()
        assertTrue("still in the trash", row.id in names("m"))
        phone.now += SavedMedia.TRASH_MILLIS
        phone.vault.purgeExpired()
        phone.sync.run()
        assertFalse(row.id in names("m"))
        assertEquals("it does not come back", 1, phone.media().size)
    }

    @Test fun filesTheBackupLeftOutComeBackFromTheServer() = runBlocking {
        synced()
        val row = phone.media().first()
        phone.files.delete(row.id, row.ext)
        web.asked.clear()
        assertEquals(Outcome.DONE, phone.sync.run())
        assertTrue(phone.has(row))
        assertEquals(emptyList<String>(), web.asked)
    }

    @Test fun aFileMissingOnTheServerIsUploadedAgain() = runBlocking {
        synced()
        val row = phone.media().first()
        server.objects -= "m/${row.id}"
        phone.now += 2 * DAY
        assertEquals(Outcome.DONE, phone.sync.run())
        assertTrue(row.id in names("m"))
    }

    @Test fun theSameFileSavedOnBothPhonesEndsUpOnce() = runBlocking {
        synced()
        other.save()
        other.sync.connect(Phone.ACCOUNT)
        assertTrue(other.sync.enterCode(code()))
        assertEquals(Outcome.DONE, other.sync.run())
        assertEquals(2, other.media().size)
        assertTrue(other.media().all { it.onPhone && it.uploadedAt != null })
        assertEquals(2, names("m").size)
    }

    @Test fun oneRefusedFileDoesNotHoldUpTheOthers() = runBlocking {
        phone.save()
        val refused = phone.media().first().id
        phone.sync.connect(Phone.ACCOUNT)
        server.refuse = { path -> HttpException(413).takeIf { path == "m/$refused" } }
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals(CloudError.REFUSED, phone.cloud.now().error)
        assertEquals(1, names("m").size)
        server.refuse = { null }
        assertEquals(Outcome.DONE, phone.sync.run())
        assertNull(phone.cloud.now().error)
        assertEquals(2, names("m").size)
    }

    @Test fun whatWentWrongDecidesWhetherToTryAgain() = runBlocking {
        phone.save()
        phone.sync.connect(Phone.ACCOUNT)
        suspend fun outcome(error: Exception): Pair<Outcome, CloudError?> {
            server.refuse = { error }
            return phone.sync.run() to phone.cloud.now().error
        }
        assertEquals(Outcome.RETRY to CloudError.OFFLINE, outcome(UnknownHostException()))
        assertEquals(Outcome.RETRY to CloudError.SERVER, outcome(HttpException(500)))
        assertEquals(Outcome.NEEDS_USER to CloudError.SIGNED_OUT, outcome(HttpException(401)))
        assertEquals(Outcome.NEEDS_USER to CloudError.SERVER_FULL, outcome(HttpException(507)))
        server.refuse = { null }
        assertEquals(Outcome.DONE, phone.sync.run())
        assertNull(phone.cloud.now().error)
    }

    @Test fun signingInAgainKeepsTheKey() = runBlocking {
        synced()
        val code = code()
        phone.sync.connect(Phone.ACCOUNT.copy(appPassword = "new"))
        assertEquals(code, code())
        assertEquals("new", phone.cloud.now().account?.appPassword)
        val before = names("m")
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals(before, names("m"))
    }

    @Test fun anEmptyServerFillsUpAgainAndTheKeyStays() = runBlocking {
        synced()
        phone.sync.codeSaved()
        val code = code()
        server.objects.clear()
        phone.sync.connect(Phone.ACCOUNT)
        assertEquals("the old files may be behind another login", code, code())
        assertTrue(phone.cloud.now().codeSaved)
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals(listOf(2, 1, 1), listOf("m", "t", "s").map { names(it).size })
    }

    @Test fun afterLoggingOutAnEmptyServerStartsANewVault() = runBlocking {
        synced()
        val code = code()
        phone.sync.disconnect()
        server.objects.clear()
        phone.sync.connect(Phone.ACCOUNT)
        assertNotEquals(code, code())
        assertFalse(phone.cloud.now().codeSaved)
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals(2, names("m").size)
    }

    @Test fun loggingOutAndInBringsNothingOldBack() = runBlocking {
        phone.library.hide("n", 5)
        synced()
        val code = code()
        // All of this happens after the last upload of the library.
        phone.settings.update { it.copy(themeMode = ThemeMode.DARK, appLock = true) }
        phone.library.unhide("n", 5)
        phone.sync.disconnect()
        phone.sync.connect(Phone.ACCOUNT)
        assertTrue(phone.sync.enterCode(code))
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals(ThemeMode.DARK, phone.settings.settings.first().themeMode)
        assertTrue(phone.settings.settings.first().appLock)
        assertEquals(0, phone.library.hidden.first().size)
    }

    @Test fun aBackupOlderThanTheLastSyncTakesOverWhatCameAfterIt() = runBlocking {
        synced()
        val backup = phone.cloud.now()
        // The old phone went on for a while: a board to the favourites, and a sync.
        phone.now += 2 * HOUR
        phone.settings.update { it.copy(favouriteBoards = linkedSetOf("n")) }
        assertEquals(Outcome.DONE, phone.sync.run())
        // The restored one knows nothing of that, and has something new to upload itself.
        phone.settings.update { it.copy(favouriteBoards = linkedSetOf()) }
        phone.library.hide("n", 5)
        phone.cloud.update { backup }
        phone.now += 2 * HOUR
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals(setOf("n"), phone.settings.settings.first().favouriteBoards.toSet())
        assertEquals(1, phone.library.hidden.first().size)
        assertEquals(1, names("s").size)
    }

    @Test fun aRefusedDeleteDoesNotHoldUpTheRest() = runBlocking {
        phone.save()
        phone.sync.connect(Phone.ACCOUNT)
        phone.db.cloud().queueDelete(RemoteDeleteEntity("m/locked"))
        server.refuse = { path -> HttpException(423).takeIf { path == "m/locked" } }
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals(CloudError.REFUSED, phone.cloud.now().error)
        assertEquals(2, names("m").size)
        assertEquals("and it is tried again", listOf("m/locked"), phone.db.cloud().pendingDeletes())
    }

    private companion object {
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
    }
}
