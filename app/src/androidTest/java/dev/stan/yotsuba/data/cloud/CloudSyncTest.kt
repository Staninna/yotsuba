package dev.stan.yotsuba.data.cloud

import dev.stan.yotsuba.FakeWeb
import dev.stan.yotsuba.FakeWeb.Companion.post
import dev.stan.yotsuba.MemoryServer
import dev.stan.yotsuba.Phone
import dev.stan.yotsuba.data.cloud.CloudSync.Outcome
import dev.stan.yotsuba.data.db.MediaEntity
import dev.stan.yotsuba.data.db.RemoteDeleteEntity
import dev.stan.yotsuba.data.net.HttpException
import dev.stan.yotsuba.domain.model.KeepOnPhone
import dev.stan.yotsuba.domain.model.SavedMedia
import dev.stan.yotsuba.domain.model.ThemeMode
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.UnknownHostException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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

    /** [phone] with two saved files, connected and synced, and its code written down. */
    private suspend fun synced() {
        phone.save()
        phone.sync.connect(Phone.ACCOUNT)
        phone.sync.codeSaved()
        assertEquals(Outcome.DONE, phone.sync.run())
    }

    private class Backup(val rows: List<MediaEntity>, val cloud: CloudRecord)

    private suspend fun Phone.backup() = Backup(media(), cloud.now())

    /** What Seedvault gives back: the database and the login as they were, and none of the vault's files. */
    private suspend fun Phone.restore(backup: Backup) {
        media().forEach {
            files.delete(it.id, it.ext)
            db.media().delete(it.id)
        }
        db.cloud().forgetDeletes()
        backup.rows.forEach { db.media().insert(it) }
        cloud.update { backup.cloud }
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
        val kept = other.media().map { it.id }.toSet()
        assertTrue("no preview without its file", (phone.media().map { it.id } - kept).none { other.files.still(it).exists() })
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

    // Files that live on the server alone.

    private suspend fun Phone.keepOnPhone(what: KeepOnPhone) = settings.update { it.copy(keepOnPhone = what) }

    private fun Phone.hasPreview(row: MediaEntity) = files.still(row.id).length() > 0

    /** What is left of a file on this phone. */
    private fun Phone.shape(row: MediaEntity) = if (has(row)) "file" else if (hasPreview(row)) "preview" else "nothing"

    @Test fun whatTheSettingsSendAwayLeavesItsPreview() = runBlocking {
        synced()
        val objects = names("m")
        phone.keepOnPhone(KeepOnPhone.AS_LITTLE)
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals(listOf("preview", "preview"), phone.media().map { phone.shape(it) })
        assertTrue(phone.media().all { !it.onPhone && it.away && it.uploadedAt != null })
        assertEquals("a file away is not work", 0, phone.db.cloud().pending().first().total)

        server.read.clear()
        phone.now += 2 * DAY
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals(listOf("preview", "preview"), phone.media().map { phone.shape(it) })
        assertEquals("nothing comes down again", emptyList<String>(), server.read)

        phone.keepOnPhone(KeepOnPhone.EVERYTHING)
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals(listOf("file", "file"), phone.media().map { phone.shape(it) })
        assertTrue(phone.media().none { it.away })
        assertEquals("the server's copies were left alone", objects, names("m"))
        assertEquals(2, server.written.count { it.startsWith("m/") })
    }

    @Test fun aFileOpenedAgainComesBackForAWhile() = runBlocking {
        synced()
        phone.keepOnPhone(KeepOnPhone.AS_LITTLE)
        phone.sync.run()
        val (row, rest) = phone.media()
        server.read.clear()
        // The viewer asks, and so does whatever fetches ahead.
        listOf(async { phone.sync.bring(row.id) }, async { phone.sync.bring(row.id) }).awaitAll()
        assertEquals("fetched once", listOf("m/${row.id}"), server.read)
        assertArrayEquals(FakeWeb.PICTURE, phone.files.media(row.id, row.ext).readBytes())
        phone.sync.run()
        assertEquals("it may still be on screen", listOf("file", "preview"), listOf(row, rest).map { phone.shape(it) })
        phone.now += 2 * HOUR
        phone.sync.run()
        assertEquals("preview", phone.shape(row))
    }

    @Test fun aFileThatCanNotComeBackSaysSo() = runBlocking {
        synced()
        phone.keepOnPhone(KeepOnPhone.AS_LITTLE)
        phone.sync.run()
        val row = phone.media().first()
        server.refuse = { UnknownHostException() }
        assertThrows(UnknownHostException::class.java) { runBlocking { phone.sync.bring(row.id) } }
        assertEquals("preview", phone.shape(row))
        server.refuse = { null }
        server.objects -= "m/${row.id}"
        assertThrows(HttpException::class.java) { runBlocking { phone.sync.bring(row.id) } }
        assertNull("back in line for its own address", phone.db.media().byId(row.id)?.uploadedAt)
    }

    @Test fun theWordOnOneFileGoesBeforeTheSettings() = runBlocking {
        synced()
        val (pinned, sent) = phone.media()
        phone.vault.setKeep(listOf(sent.id), false)
        assertEquals("work for the sync", 1, phone.db.cloud().pending().first().leaving)
        phone.sync.run()
        assertEquals(listOf("file", "preview"), listOf(pinned, sent).map { phone.shape(it) })

        phone.vault.setKeep(listOf(pinned.id), true)
        phone.vault.setKeep(listOf(sent.id), null)
        phone.keepOnPhone(KeepOnPhone.AS_LITTLE)
        phone.sync.run()
        assertEquals(listOf("file", "preview"), listOf(pinned, sent).map { phone.shape(it) })

        phone.keepOnPhone(KeepOnPhone.EVERYTHING)
        phone.sync.run()
        assertEquals(listOf("file", "file"), listOf(pinned, sent).map { phone.shape(it) })
    }

    @Test fun aFileLeavesOnlyWhenTheServerHasAllOfIt() = runBlocking {
        synced()
        val (lost, half) = phone.media()
        server.objects -= "m/${lost.id}"
        server.objects["m/${half.id}"] = ByteArray(10)
        phone.keepOnPhone(KeepOnPhone.AS_LITTLE)
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals(listOf("file", "file"), phone.media().map { phone.shape(it) })
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals("once they are up again they may go", listOf("preview", "preview"), phone.media().map { phone.shape(it) })
        assertTrue(server.objects.getValue("m/${half.id}").size > FakeWeb.PICTURE.size)
    }

    @Test fun anUploadThatMissesOnlyItsEndIsNoCopy() = runBlocking {
        synced()
        val row = phone.media().first()
        // The preview in front of the file makes even this much larger than the file itself.
        val whole = server.objects.getValue("m/${row.id}")
        server.objects["m/${row.id}"] = whole.copyOf(whole.size - 1)
        assertTrue(whole.size - 1 > FakeWeb.PICTURE.size)
        phone.keepOnPhone(KeepOnPhone.AS_LITTLE)
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals("file", phone.shape(row))
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals("preview", phone.shape(row))
        assertEquals(whole.size, server.objects.getValue("m/${row.id}").size)
    }

    @Test fun nothingLeavesBeforeTheCodeIsWrittenDown() = runBlocking {
        phone.save()
        phone.keepOnPhone(KeepOnPhone.AS_LITTLE)
        phone.vault.setKeep(listOf(phone.media().first().id), false)
        phone.sync.connect(Phone.ACCOUNT)
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals(listOf("file", "file"), phone.media().map { phone.shape(it) })
        phone.sync.codeSaved()
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals(listOf("preview", "preview"), phone.media().map { phone.shape(it) })
    }

    @Test fun aLostPreviewComesBackWithoutTheFile() = runBlocking {
        synced()
        phone.keepOnPhone(KeepOnPhone.AS_LITTLE)
        phone.sync.run()
        val row = phone.media().first()
        // What a backup restores: the rows, and none of the vault's files.
        phone.media().forEach { phone.files.delete(it.id, it.ext) }
        assertEquals("nothing", phone.shape(row))
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals(listOf("preview", "preview"), phone.media().map { phone.shape(it) })
        assertTrue(phone.media().all { it.away })
    }

    @Test fun aNewPhoneThatKeepsLittleFetchesOnlyPreviews() = runBlocking {
        phone.keepOnPhone(KeepOnPhone.AS_LITTLE)
        synced()
        // One that 3.0 uploaded, which put no preview in front of it.
        val old = "0".repeat(32)
        val header = Json.encodeToString(MediaHeader(board = "n", threadNo = 7, filename = "old", ext = ".png", savedAt = 1)).encodeToByteArray()
        val bytes = ByteArrayOutputStream()
        DataOutputStream(VaultCipher(RecoveryCode.parse(code())!!).encrypt("m/$old", bytes)).use {
            it.writeInt(header.size)
            it.write(header)
            it.write(FakeWeb.PICTURE)
        }
        server.objects["m/$old"] = bytes.toByteArray()

        other.sync.connect(Phone.ACCOUNT)
        assertTrue(other.sync.enterCode(code()))
        assertEquals(Outcome.DONE, other.sync.run())
        assertEquals(3, other.media().size)
        assertEquals(List(3) { "preview" }, other.media().map { other.shape(it) })
        other.sync.bring(old)
        assertArrayEquals(FakeWeb.PICTURE, other.files.media(old, ".png").readBytes())
    }

    // The trash, on a phone that has nothing but the code.

    @Test fun whatWasThrownAwayStaysThrownAwayOnANewPhone() = runBlocking {
        synced()
        val (gone, pinned) = phone.media()
        // Well within the hour the rest of the library waits.
        phone.now += 60_000
        phone.vault.moveToTrash(listOf(gone.id))
        phone.vault.setKeep(listOf(pinned.id), true)
        assertTrue(phone.sync.unsentMarks.first())
        assertEquals(Outcome.DONE, phone.sync.run())
        assertFalse(phone.sync.unsentMarks.first())

        other.now = phone.now
        other.sync.connect(Phone.ACCOUNT)
        assertTrue(other.sync.enterCode(code()))
        assertEquals(Outcome.DONE, other.sync.run())
        assertEquals(listOf(gone.id), other.vault.trash.first().map { it.id })
        assertEquals(phone.db.media().byId(gone.id)?.trashedAt, other.db.media().byId(gone.id)?.trashedAt)
        assertEquals(true, other.db.media().byId(pinned.id)?.keep)
        // It gets a week there too.
        other.now += SavedMedia.TRASH_MILLIS + 1
        assertEquals(Outcome.DONE, other.sync.run())
        assertEquals(setOf(pinned.id), names("m"))
    }

    @Test fun whatAFileThatWouldNotOpenWasToldIsNotForgotten() = runBlocking {
        synced()
        val (locked, fine) = phone.media()
        phone.vault.moveToTrash(listOf(locked.id))
        assertEquals(Outcome.DONE, phone.sync.run())

        other.now = phone.now
        other.sync.connect(Phone.ACCOUNT)
        assertTrue(other.sync.enterCode(code()))
        server.refuse = { path -> HttpException(423).takeIf { path == "m/${locked.id}" } }
        assertEquals(Outcome.DONE, other.sync.run())
        assertEquals(CloudError.REFUSED, other.cloud.now().error)
        assertEquals(listOf(fine.id), other.media().map { it.id })
        // The phone writes a library of its own meanwhile, more than once.
        repeat(2) {
            other.now += 2 * HOUR
            other.library.hide("n", it.toLong())
            assertEquals(Outcome.DONE, other.sync.run())
        }
        server.refuse = { null }
        other.now += DAY
        assertEquals(Outcome.DONE, other.sync.run())
        assertEquals(listOf(locked.id), other.vault.trash.first().map { it.id })
        assertEquals("nothing left to remember for it", emptyMap<String, FileMark>(), other.cloud.now().unread)
    }

    // The trash, on a phone that went back to an older backup.

    @Test fun aFileTakenOutOfTheTrashAfterTheBackupIsNotDeleted() = runBlocking {
        synced()
        val row = phone.media().first()
        phone.vault.moveToTrash(listOf(row.id))
        assertEquals(Outcome.DONE, phone.sync.run())
        phone.now += 5 * DAY
        val backup = phone.backup()
        phone.now += DAY
        phone.vault.restore(listOf(row.id))
        assertEquals(Outcome.DONE, phone.sync.run())

        phone.now += 2 * DAY
        phone.restore(backup)
        // More than a week after it was thrown away, as far as this phone knows.
        assertEquals(Outcome.DONE, phone.sync.run())
        assertTrue(row.id in names("m"))
        assertNull(phone.db.media().byId(row.id)?.trashedAt)
        assertEquals("file", phone.shape(row))
    }

    @Test fun afterARestoreTheTrashGetsANewWeek() = runBlocking {
        synced()
        val (rescued, gone) = phone.media()
        phone.vault.moveToTrash(listOf(rescued.id, gone.id))
        assertEquals(Outcome.DONE, phone.sync.run())
        val backup = phone.backup()
        // Something else changes, so the server's library is newer than the backup.
        phone.now += 2 * HOUR
        phone.library.hide("n", 5)
        assertEquals(Outcome.DONE, phone.sync.run())

        phone.now += SavedMedia.TRASH_MILLIS
        phone.restore(backup)
        phone.vault.restore(listOf(rescued.id))
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals(setOf(rescued.id, gone.id), names("m"))
        assertEquals(listOf(phone.now, phone.now), phone.media().map { it.trashedAt })
        phone.vault.restore(listOf(rescued.id))
        phone.now += SavedMedia.TRASH_MILLIS + 1
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals(setOf(rescued.id), names("m"))
    }

    @Test fun whatIsThrownAwayRightAfterARestoreStaysThrownAway() = runBlocking {
        synced()
        val (early, late) = phone.media()
        val backup = phone.backup()
        phone.now += 2 * HOUR
        phone.vault.moveToTrash(listOf(early.id))
        assertEquals(Outcome.DONE, phone.sync.run())

        phone.now += HOUR
        phone.restore(backup)
        phone.vault.moveToTrash(listOf(late.id))
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals(setOf(early.id, late.id), phone.vault.trash.first().map { it.id }.toSet())
    }

    @Test fun aFileDeletedForGoodAfterTheBackupStaysDeleted() = runBlocking {
        synced()
        val (gone, fine) = phone.media()
        val backup = phone.backup()
        phone.now += 2 * HOUR
        phone.vault.purge(listOf(gone.id))
        assertEquals(Outcome.DONE, phone.sync.run())

        phone.now += HOUR
        phone.restore(backup)
        web.asked.clear()
        assertEquals(Outcome.DONE, phone.sync.run())
        phone.vault.fetchPending()
        assertEquals(listOf(fine.id), phone.media().map { it.id })
        assertEquals("nor is it fetched from 4chan again", emptyList<String>(), web.asked)
        assertEquals(0, phone.db.cloud().pending().first().total)
    }

    @Test fun aLibraryFrom30SaysNothingAboutTheTrash() = runBlocking {
        synced()
        val row = phone.media().first()
        phone.vault.moveToTrash(listOf(row.id))
        phone.now += SavedMedia.TRASH_MILLIS + HOUR
        // What 3.0 wrote: a library without a word on files.
        val old = "0".repeat(32)
        val library = Json.encodeToString(LibraryState(savedAt = phone.now, settings = phone.settings.settings.first()))
        assertFalse("marks" in library)
        val bytes = ByteArrayOutputStream()
        VaultCipher(RecoveryCode.parse(code())!!).encrypt("s/$old", bytes).use { it.write(library.encodeToByteArray()) }
        server.objects.keys.filter { it.startsWith("s/") }.forEach { server.objects -= it }
        server.objects["s/$old"] = bytes.toByteArray()
        assertEquals(Outcome.DONE, phone.sync.run())
        assertEquals("it may have been taken out since", listOf(row.id), phone.vault.trash.first().map { it.id })
        assertEquals(phone.now, phone.db.media().byId(row.id)?.trashedAt)
        assertTrue(row.id in names("m"))
    }

    @Test fun aServerWithAnOlderLibraryDeletesNothingHere() = runBlocking {
        synced()
        val right = HashMap(server.objects)
        // The wrong user logs in, and their empty server fills up.
        server.objects.clear()
        phone.sync.connect(Phone.ACCOUNT)
        phone.now += 2 * HOUR
        phone.keepOnPhone(KeepOnPhone.AS_LITTLE)
        web.thread("n", opening, post(102, "later", file = "bird", op = 100))
        phone.save()
        assertEquals(Outcome.DONE, phone.sync.run())
        val later = phone.media().single { it.postNo == 102L }
        assertEquals("preview", phone.shape(later))
        val wrong = HashMap(server.objects)

        server.objects.clear()
        server.objects += right
        phone.sync.connect(Phone.ACCOUNT)
        assertEquals(Outcome.DONE, phone.sync.run())
        assertNotNull("this server never had it", phone.db.media().byId(later.id))
        assertTrue(phone.hasPreview(later))
        assertEquals(emptyList<String>(), phone.db.cloud().pendingDeletes())

        server.objects.clear()
        server.objects += wrong
        phone.sync.connect(Phone.ACCOUNT)
        assertEquals(Outcome.DONE, phone.sync.run())
        assertTrue("and the other one still does", later.id in names("m"))
    }

    @Test fun aRestoreThatWasCutShortStillKnowsTheTrash() = runBlocking {
        synced()
        val ids = phone.media().map { it.id }
        phone.vault.moveToTrash(ids)
        phone.sync.run()

        other.now = phone.now
        other.sync.connect(Phone.ACCOUNT)
        assertTrue(other.sync.enterCode(code()))
        server.refuse = { path -> UnknownHostException().takeIf { path.startsWith("m/") } }
        assertEquals(Outcome.RETRY, other.sync.run())
        assertEquals(0, other.media().size)
        server.refuse = { null }
        assertEquals(Outcome.DONE, other.sync.run())
        assertEquals(ids.toSet(), other.vault.trash.first().map { it.id }.toSet())
    }

    private companion object {
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
    }
}
