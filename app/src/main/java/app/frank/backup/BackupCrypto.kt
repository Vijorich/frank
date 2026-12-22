package app.frank.backup

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-based envelope for the full export. The file is not a ZIP on disk: it
 * starts with [MAGIC], a version byte, a random salt, a random GCM IV and the
 * recorded KDF iteration count, followed by the AES-256-GCM ciphertext of the
 * regular ZIP bytes.
 *
 * The password is never stored. A wrong password fails the GCM tag at the end of
 * the stream and surfaces as an unreadable archive, which is exactly the same
 * outcome as a damaged file.
 *
 * v2 records the PBKDF2 iteration count in the header instead of baking it into
 * the code, so a future tune (OWASP guidance moves) stays decryptable by the
 * same version. Archives written by v1 are NOT readable (pre-release policy:
 * no read-compat shims).
 */
internal object BackupCrypto {

    private val MAGIC = "FRANKBK1".toByteArray(Charsets.US_ASCII)
    private const val VERSION = 2
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val ITERATION_BYTES = 4
    private const val ITERATIONS = 600_000

    /** Ceiling for the iteration count read from an untrusted header. The current
     *  policy plus room for a future tune, but low enough that a hostile archive
     *  cannot pin a device in PBKDF2 for minutes or hours. */
    internal const val MAX_ITERATIONS = ITERATIONS * 4

    private const val KEY_BITS = 256

    fun headerSize(): Int = MAGIC.size + 1 + SALT_BYTES + IV_BYTES + ITERATION_BYTES

    fun iterationCount(): Int = ITERATIONS

    /** True when [input] starts with the encrypted-container magic. The stream is
     *  left positioned at the start (mark/reset), so the caller can read it again. */
    fun isEncrypted(input: BufferedInputStream): Boolean {
        input.mark(headerSize())
        val head = ByteArray(MAGIC.size)
        val read = readFully(input, head)
        input.reset()
        return read == head.size && head.contentEquals(MAGIC)
    }

    /** Writes the header and returns a stream that encrypts everything written to it. */
    fun encryptingStream(output: OutputStream, password: CharArray): OutputStream {
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        output.write(MAGIC)
        output.write(VERSION)
        output.write(salt)
        output.write(iv)
        output.write(ITERATIONS ushr 24)
        output.write(ITERATIONS ushr 16 and 0xFF)
        output.write(ITERATIONS ushr 8 and 0xFF)
        output.write(ITERATIONS and 0xFF)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt, ITERATIONS), GCMParameterSpec(TAG_BITS, iv))
        return CipherOutputStream(output, cipher)
    }

    /** Reads the header and returns a stream that decrypts the rest. The iteration
     *  count comes from the header (v2 upward); anything else is rejected. */
    fun decryptingStream(input: InputStream, password: CharArray): InputStream {
        val magic = ByteArray(MAGIC.size)
        if (readFully(input, magic) != magic.size || !magic.contentEquals(MAGIC)) {
            throw IOException("not an encrypted backup")
        }
        val version = input.read()
        if (version != VERSION) throw IOException("unsupported backup version $version")
        val salt = readExactly(input, SALT_BYTES)
        val iv = readExactly(input, IV_BYTES)
        val iterations = readExactly(input, ITERATION_BYTES).fold(0) { acc, b ->
            (acc shl 8) or (b.toInt() and 0xFF)
        }
        if (iterations <= 0) throw IOException("invalid KDF iteration count $iterations")
        if (iterations > MAX_ITERATIONS) {
            throw IOException(
                "KDF iteration count $iterations exceeds the maximum $MAX_ITERATIONS",
            )
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(password, salt, iterations), GCMParameterSpec(TAG_BITS, iv))
        return CipherInputStream(input, cipher)
    }

    private fun key(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        return try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec)
                .encoded
            SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun readExactly(input: InputStream, size: Int): ByteArray {
        val out = ByteArray(size)
        if (readFully(input, out) != size) throw IOException("truncated backup header")
        return out
    }

    private fun readFully(input: InputStream, target: ByteArray): Int {
        var total = 0
        while (total < target.size) {
            val n = input.read(target, total, target.size - total)
            if (n < 0) break
            total += n
        }
        return total
    }
}
