package dev.stan.yotsuba.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import dev.stan.yotsuba.FakeWeb
import dev.stan.yotsuba.domain.model.Draft
import dev.stan.yotsuba.memoryDatabase
import dev.stan.yotsuba.testDir
import java.io.File
import java.io.IOException
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** What was written and not sent, and what happens to a file on its way to 4chan. */
class DraftsTest {
    private val dir = testDir()
    private val db = memoryDatabase()
    private val copies = File(dir, "drafts")
    private val drafts = Drafts(db.drafts(), copies)

    @After fun tearDown() {
        db.close()
        dir.deleteRecursively()
    }

    private suspend fun attach(bytes: ByteArray, ext: String, limit: Long = 0) =
        drafts.attach("holiday", ext, { limit }) { it.writeBytes(bytes) }

    private fun picture(width: Int, height: Int, format: Bitmap.CompressFormat): ByteArray {
        val random = Random(1)
        val noise = IntArray(width * height) { random.nextInt() or Color.BLACK }
        return File(dir, "made").apply {
            outputStream().use { Bitmap.createBitmap(noise, width, height, Bitmap.Config.ARGB_8888).compress(format, 95, it) }
        }.readBytes()
    }

    @Test fun aDraftComesBackWithItsFile() = runBlocking {
        val file = attach(FakeWeb.PICTURE, ".png").copy(name = "renamed", spoiler = true)
        val draft = Draft("g", 100, name = "Me", options = "sage", comment = "text", file = file)
        drafts.keep(draft)
        assertEquals(draft, drafts.get("g", 100))
        assertEquals("another thread has its own", Draft("g", 200), drafts.get("g", 200))
    }

    @Test fun aDraftLosesAFileThatAndroidTookFromTheCache() = runBlocking {
        val file = attach(FakeWeb.PICTURE, ".png")
        drafts.keep(Draft("g", 100, comment = "text", file = file))
        File(file.path).delete()
        assertEquals(Draft("g", 100, comment = "text"), drafts.get("g", 100))
    }

    @Test fun anEmptiedDraftAndASentOneLeaveNothing() = runBlocking {
        drafts.keep(Draft("g", 100, comment = "text"))
        drafts.keep(Draft("g", 100, name = "Me", comment = " "))
        assertNull(db.drafts().get("g", 100))

        val sent = Draft("g", 100, comment = "text", file = attach(FakeWeb.PICTURE, ".png"))
        drafts.keep(sent)
        drafts.remove(sent)
        assertNull(db.drafts().get("g", 100))
        assertTrue(copies.list()!!.isEmpty())
    }

    @Test fun aPictureThatIsFineGoesAsItIs() = runBlocking {
        val file = attach(FakeWeb.PICTURE, ".png", limit = 4_000_000)
        assertEquals(".png", file.ext)
        assertArrayEquals(FakeWeb.PICTURE, File(file.path).readBytes())
    }

    @Test fun aPhotoDoesNotSayWhereItWasTaken() = runBlocking {
        val photo = File(dir, "photo.jpg").apply { writeBytes(picture(320, 240, Bitmap.CompressFormat.JPEG)) }
        ExifInterface(photo.path).apply {
            setAttribute(ExifInterface.TAG_MODEL, "Pixel")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "52/1,5/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            // On its side, as a phone writes a photo that was taken upright.
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val file = attach(photo.readBytes(), ".jpg", limit = 4_000_000)
        val sent = ExifInterface(file.path)
        assertNull(sent.getAttribute(ExifInterface.TAG_MODEL))
        assertNull(sent.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        val size = BitmapFactory.decodeFile(file.path)
        assertEquals("upright without being told", 240 to 320, size.width to size.height)
    }

    @Test fun aPictureThatIsTooLargeOrOfAnotherKindBecomesAJpegThatFits() = runBlocking {
        val large = attach(picture(900, 700, Bitmap.CompressFormat.PNG), ".png", limit = 200_000)
        assertEquals(".jpg", large.ext)
        assertTrue("${large.sizeBytes} bytes", large.sizeBytes in 1..200_000)
        assertEquals(File(large.path).length(), large.sizeBytes)

        val webp = attach(picture(300, 200, Bitmap.CompressFormat.WEBP_LOSSLESS), ".webp", limit = 4_000_000)
        assertEquals(".jpg", webp.ext)
        assertEquals("image/jpeg", BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(webp.path, it) }.outMimeType)
    }

    @Test fun aFileThatIsNotAPictureLeavesNoCopy() {
        assertThrows(IOException::class.java) { runBlocking { attach("not a picture".encodeToByteArray(), ".heic") } }
        assertThrows(IOException::class.java) { runBlocking { attach(ByteArray(0), ".png") } }
        assertThrows(IOException::class.java) { runBlocking { attach(ByteArray(10), ".mkv") } }
        assertFalse(copies.list().orEmpty().any())
    }
}
