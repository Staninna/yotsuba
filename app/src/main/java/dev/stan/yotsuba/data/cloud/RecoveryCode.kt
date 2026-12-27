package dev.stan.yotsuba.data.cloud

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The vault's key as something a person can keep in a password manager: 18 random bytes and
 * a two-byte checksum, written as eight groups of four. The alphabet leaves out I, L, O and U,
 * so nothing in it can be misread, and [parse] takes those letters for what they look like.
 */
object RecoveryCode {
    private const val SECRET_BYTES = 18
    private const val CHECK_BYTES = 2
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    fun newSecret(): ByteArray = ByteArray(SECRET_BYTES).also { SecureRandom().nextBytes(it) }

    fun format(secret: ByteArray): String {
        require(secret.size == SECRET_BYTES)
        val bytes = secret + check(secret)
        val text = buildString {
            var buffer = 0
            var bits = 0
            for (b in bytes) {
                buffer = (buffer shl 8) or (b.toInt() and 0xFF)
                bits += 8
                while (bits >= 5) {
                    bits -= 5
                    append(ALPHABET[(buffer shr bits) and 31])
                }
                buffer = buffer and ((1 shl bits) - 1)
            }
        }
        return text.chunked(4).joinToString("-")
    }

    /** The secret behind a typed code, or null when it is not one: wrong length or a typo. */
    fun parse(code: String): ByteArray? {
        val digits = code.uppercase().filter { it.isLetterOrDigit() }.map {
            when (it) {
                'O' -> 0
                'I', 'L' -> 1
                else -> ALPHABET.indexOf(it)
            }
        }
        if (digits.size != (SECRET_BYTES + CHECK_BYTES) * 8 / 5 || digits.any { it < 0 }) return null
        val bytes = ByteArray(SECRET_BYTES + CHECK_BYTES)
        var buffer = 0
        var bits = 0
        var at = 0
        for (d in digits) {
            buffer = (buffer shl 5) or d
            bits += 5
            if (bits >= 8) {
                bits -= 8
                bytes[at++] = (buffer shr bits).toByte()
                buffer = buffer and ((1 shl bits) - 1)
            }
        }
        val secret = bytes.copyOf(SECRET_BYTES)
        return secret.takeIf { check(it).contentEquals(bytes.copyOfRange(SECRET_BYTES, bytes.size)) }
    }

    private fun check(secret: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(secret).copyOf(CHECK_BYTES)
}
