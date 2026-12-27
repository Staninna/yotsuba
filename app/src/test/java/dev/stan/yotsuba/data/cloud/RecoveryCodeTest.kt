package dev.stan.yotsuba.data.cloud

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryCodeTest {
    private val secret = ByteArray(18) { (it * 13).toByte() }
    private val code = RecoveryCode.format(secret)

    @Test fun `a code reads as eight groups of four and gives the secret back`() {
        assertTrue(code, Regex("([0-9A-HJKMNP-TV-Z]{4}-){7}[0-9A-HJKMNP-TV-Z]{4}").matches(code))
        assertArrayEquals(secret, RecoveryCode.parse(code))
        repeat(200) {
            val random = RecoveryCode.newSecret()
            assertArrayEquals(random, RecoveryCode.parse(RecoveryCode.format(random)))
        }
    }

    @Test fun `it does not matter how the code is written down`() {
        assertArrayEquals(secret, RecoveryCode.parse(code.lowercase()))
        assertArrayEquals(secret, RecoveryCode.parse(code.replace("-", "")))
        assertArrayEquals(secret, RecoveryCode.parse(" ${code.replace("-", " ")}\n"))
        assertArrayEquals(secret, RecoveryCode.parse(code.replace('0', 'O').replace('1', 'l')))
    }

    @Test fun `a typo, a missing piece or anything else is not a code`() {
        // The checksum has 16 bits, so a single wrong letter getting past it would be bad luck
        // on a random secret; this secret is fixed and every one of these is caught.
        code.indices.filter { code[it] != '-' }.forEach { at ->
            val other = if (code[at] == '7') '8' else '7'
            assertNull("wrong at $at", RecoveryCode.parse(code.replaceRange(at, at + 1, other.toString())))
        }
        assertNull(RecoveryCode.parse(code.dropLast(1)))
        assertNull(RecoveryCode.parse(code + "0"))
        assertNull(RecoveryCode.parse(""))
        assertNull(RecoveryCode.parse("hunter2"))
    }

    @Test fun `no two secrets are the same`() {
        assertEquals(100, List(100) { RecoveryCode.format(RecoveryCode.newSecret()) }.toSet().size)
    }
}
