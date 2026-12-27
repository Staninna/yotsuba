package dev.stan.yotsuba.data.cloud

import com.google.crypto.tink.subtle.AesGcmHkdfStreaming
import com.google.crypto.tink.subtle.Hkdf
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** An object that does not open: another key made it, or it was changed or cut short. */
class DamagedObject(path: String, cause: IOException) : IOException("$path does not open", cause)

/** The connection broke while an object was coming in. */
class ConnectionLost(cause: IOException) : IOException(cause)

/** [input] with every read failure turned into what it means at this layer. */
internal class TaggedInput(input: InputStream, private val tag: (IOException) -> IOException) : FilterInputStream(input) {
    override fun read(): Int = tagged { super.read() }
    override fun read(b: ByteArray, off: Int, len: Int): Int = tagged { `in`.read(b, off, len) }

    private inline fun tagged(read: () -> Int): Int = try {
        read()
    } catch (e: IOException) {
        throw tag(e)
    }
}

/**
 * Encrypts what leaves the phone: AES-256-GCM in 64 KiB segments, from Google's Tink. Each
 * object is bound to its own path, so the server can neither read a file, change it, cut
 * it short, nor pass one off as another.
 */
class VaultCipher(secret: ByteArray) {
    private val streaming = AesGcmHkdfStreaming(
        Hkdf.computeHkdf(MAC, secret, ByteArray(0), "yotsuba vault v1".encodeToByteArray(), KEY_BYTES),
        MAC,
        KEY_BYTES,
        SEGMENT,
        0,
    )

    fun encrypt(path: String, out: OutputStream): OutputStream = streaming.newEncryptingStream(out, path.encodeToByteArray())

    /** Reading throws [DamagedObject] as soon as a segment does not check out. */
    fun decrypt(path: String, input: InputStream): InputStream =
        TaggedInput(streaming.newDecryptingStream(input, path.encodeToByteArray())) {
            it as? ConnectionLost ?: DamagedObject(path, it)
        }

    /** How long [plain] bytes become, so an upload can say its length up front. */
    fun encryptedSize(plain: Long): Long = streaming.expectedCiphertextSize(plain)

    private companion object {
        const val MAC = "HmacSha256"
        const val KEY_BYTES = 32

        /** Small, so a restore can read what a file is without fetching all of it. */
        const val SEGMENT = 1 shl 16
    }
}
