package app.frank.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

class BackupCryptoTest {

    private val plain = "Frank backup payload".toByteArray()

    private fun encrypt(password: String): ByteArray =
        ByteArrayOutputStream().also { out ->
            BackupCrypto.encryptingStream(out, password.toCharArray()).use { it.write(plain) }
        }.toByteArray()

    @Test
    fun `encrypted bytes are not the plaintext and decrypt back`() {
        val encrypted = encrypt("correct horse")
        assertFalse(encrypted.contentEquals(plain))
        assertTrue(BackupCrypto.isEncrypted(ByteArrayInputStream(encrypted).buffered()))
        val decrypted = BackupCrypto.decryptingStream(
            ByteArrayInputStream(encrypted),
            "correct horse".toCharArray(),
        ).readBytes()
        assertArrayEquals(plain, decrypted)
    }

    @Test
    fun `a wrong password fails the GCM tag`() {
        val encrypted = encrypt("correct horse")
        assertThrows(IOException::class.java) {
            BackupCrypto.decryptingStream(
                ByteArrayInputStream(encrypted),
                "wrong password".toCharArray(),
            ).use { it.readBytes() }
        }
    }

    @Test
    fun `plain bytes are not mistaken for an encrypted container`() {
        assertFalse(BackupCrypto.isEncrypted(ByteArrayInputStream(plain).buffered()))
    }

    @Test
    fun `the header records the KDF iteration count the archive decrypts with`() {
        val encrypted = encrypt("correct horse")
        // MAGIC(8) + version(1) + salt(16) + iv(12) + iterations(4, big-endian)
        val iterations = ((encrypted[37].toInt() and 0xFF) shl 24) or
            ((encrypted[38].toInt() and 0xFF) shl 16) or
            ((encrypted[39].toInt() and 0xFF) shl 8) or
            (encrypted[40].toInt() and 0xFF)
        assertEquals(BackupCrypto.iterationCount(), iterations)
        assertEquals(41, BackupCrypto.headerSize())
        // The recorded count is what decrypts: the round-trip through the recorded
        // header is covered by the round-trip test above.
    }

    @Test
    fun `an unsupported container version is rejected`() {
        val encrypted = encrypt("correct horse")
        val future = encrypted.copyOf().also { it[8] = 99 }
        val ex = assertThrows(IOException::class.java) {
            BackupCrypto.decryptingStream(ByteArrayInputStream(future), "correct horse".toCharArray())
        }
        assertTrue(ex.message!!.contains("unsupported backup version"))
    }

    @Test
    fun `an absurd KDF iteration count is rejected before PBKDF2 runs`() {
        val encrypted = encrypt("correct horse")
        val count = BackupCrypto.MAX_ITERATIONS + 1
        val hostile = encrypted.copyOf().also { bytes ->
            // 4 big-endian iteration bytes at offset 37 (after magic + version + salt + iv).
            bytes[37] = (count ushr 24).toByte()
            bytes[38] = (count ushr 16 and 0xFF).toByte()
            bytes[39] = (count ushr 8 and 0xFF).toByte()
            bytes[40] = (count and 0xFF).toByte()
        }
        val ex = assertThrows(IOException::class.java) {
            BackupCrypto.decryptingStream(
                ByteArrayInputStream(hostile),
                "correct horse".toCharArray(),
            )
        }
        assertTrue(ex.message!!.contains("exceeds the maximum"))
    }
}
