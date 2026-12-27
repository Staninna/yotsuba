package dev.stan.yotsuba.data.cloud

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultCipherTest {
    private val cipher = VaultCipher(ByteArray(18) { it.toByte() })

    private fun VaultCipher.seal(path: String, plain: ByteArray): ByteArray =
        ByteArrayOutputStream().also { out -> encrypt(path, out).use { it.write(plain) } }.toByteArray()

    private fun VaultCipher.open(path: String, sealed: ByteArray): ByteArray =
        decrypt(path, ByteArrayInputStream(sealed)).use { it.readBytes() }

    @Test fun `a file of any size comes back as it was, and its sealed size is known up front`() {
        // Around the 64 KiB segments, which is where a mistake would show.
        for (size in listOf(0, 1, 1_000, (1 shl 16) - 60, 1 shl 16, (1 shl 16) + 1, 300_000)) {
            val plain = Random(size).nextBytes(size)
            val sealed = cipher.seal("m/a", plain)
            assertArrayEquals("$size bytes", plain, cipher.open("m/a", sealed))
            assertEquals("$size bytes", cipher.encryptedSize(size.toLong()), sealed.size.toLong())
        }
    }

    @Test fun `the server sees neither the content nor that two files are the same`() {
        val plain = "a very recognisable sentence".encodeToByteArray()
        val sealed = cipher.seal("m/a", plain)
        assertFalse(String(sealed, Charsets.ISO_8859_1).contains("recognisable"))
        assertFalse(sealed.contentEquals(cipher.seal("m/a", plain)))
    }

    @Test fun `another key, another place, a changed byte or a missing end does not open`() {
        val sealed = cipher.seal("m/a", Random(1).nextBytes(200_000))
        fun fails(open: () -> Unit) = assertThrows(DamagedObject::class.java) { open() }
        fails { VaultCipher(ByteArray(18)).open("m/a", sealed) }
        fails { cipher.open("m/b", sealed) }
        fails { cipher.open("m/a", sealed.clone().also { it[150_000] = (it[150_000] + 1).toByte() }) }
        fails { cipher.open("m/a", sealed.copyOf(100_000)) }
        // Cut exactly between two segments, so every segment left is whole.
        fails { cipher.open("m/a", sealed.copyOf(1 shl 16)) }
    }

    @Test fun `a broken connection is not mistaken for a damaged file`() {
        val sealed = cipher.seal("m/a", Random(1).nextBytes(200_000))
        val cutOff = object : InputStream() {
            private val start = ByteArrayInputStream(sealed, 0, 90_000)
            override fun read(): Int = start.read().also { if (it < 0) throw IOException("reset") }
        }
        val thrown = assertThrows(IOException::class.java) {
            cipher.decrypt("m/a", TaggedInput(cutOff, ::ConnectionLost)).use { it.readBytes() }
        }
        assertTrue("$thrown", thrown is ConnectionLost)
        assertEquals(CloudError.OFFLINE, thrown.toCloudError())
    }
}
