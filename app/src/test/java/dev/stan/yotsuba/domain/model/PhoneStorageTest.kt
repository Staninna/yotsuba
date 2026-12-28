package dev.stan.yotsuba.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** Which files stay on the phone once Nextcloud has them. */
class PhoneStorageTest {
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L
    private val megabyte = 1024L * 1024

    private fun file(
        id: String,
        daysOld: Int = 100,
        megabytes: Long = 1,
        opened: Long? = null,
        keep: Boolean? = null,
        ext: String = ".jpg",
        uploaded: Boolean = true,
    ) = StoredFile(id, ext, megabytes * megabyte, now - daysOld * day, opened, keep, uploaded, onPhone = true, away = false)

    private fun PhoneStorage.keeps(vararg files: StoredFile) = staying(files.toList(), now).sorted().joinToString("")

    private fun storage(mode: KeepOnPhone, days: Int = 30, megabytes: Int = 10, pictures: Boolean = false) =
        PhoneStorage(mode, days, megabytes, pictures)

    @Test fun `everything stays by default`() {
        assertEquals("abc", Settings().phoneStorage.keeps(file("a"), file("b", daysOld = 4_000), file("c", megabytes = 100_000)))
    }

    @Test fun `a file sent away by hand goes in every mode, and one kept by hand never does`() {
        KeepOnPhone.entries.forEach { mode ->
            val kept = storage(mode).keeps(file("a", keep = false, daysOld = 0), file("b", keep = true, megabytes = 500))
            assertEquals("$mode", "b", kept)
        }
    }

    @Test fun `a file that is nowhere else stays, whatever was asked`() {
        KeepOnPhone.entries.forEach { mode ->
            assertEquals("$mode", "ab", storage(mode).keeps(file("a", uploaded = false), file("b", uploaded = false, keep = false)))
        }
    }

    @Test fun `what was opened within the hour stays, also when it was sent away`() {
        val minute = 60_000L
        val files = arrayOf(file("a", opened = now - 59 * minute), file("b", opened = now - 61 * minute), file("c", opened = now, keep = false))
        assertEquals("ac", storage(KeepOnPhone.AS_LITTLE).keeps(*files))
    }

    @Test fun `lately counts from saving or opening, whichever was last`() {
        val files = arrayOf(file("a", daysOld = 29), file("b", daysOld = 31), file("c", daysOld = 400, opened = now - 2 * day))
        assertEquals("ac", storage(KeepOnPhone.RECENT, days = 30).keeps(*files))
    }

    @Test fun `a limit is filled with what was used last`() {
        val files = arrayOf(
            file("a", daysOld = 1, megabytes = 4),
            file("b", daysOld = 2, megabytes = 8),
            file("c", daysOld = 3, megabytes = 5),
            file("d", daysOld = 4, megabytes = 5),
            file("e", daysOld = 5, megabytes = 1),
        )
        // b no longer fits beside a, c does, d does not, and e fills what is left.
        assertEquals("ace", storage(KeepOnPhone.UP_TO_SIZE, megabytes = 10).keeps(*files))
    }

    @Test fun `what stays anyway takes its room from the limit`() {
        val files = arrayOf(file("a", keep = true, megabytes = 7), file("b", daysOld = 1, megabytes = 4), file("c", daysOld = 2, megabytes = 3))
        assertEquals("ac", storage(KeepOnPhone.UP_TO_SIZE, megabytes = 10).keeps(*files))
        // Over the limit already: nothing more, and nothing that has to stay goes.
        assertEquals("a", storage(KeepOnPhone.UP_TO_SIZE, megabytes = 5).keeps(*files))
    }

    @Test fun `pictures can stay while videos go`() {
        val files = arrayOf(file("a"), file("b", ext = ".webm"), file("c", ext = ".mp4"), file("d", ext = ".gif"), file("e", keep = false))
        assertEquals("ad", storage(KeepOnPhone.AS_LITTLE, pictures = true).keeps(*files))
    }
}
