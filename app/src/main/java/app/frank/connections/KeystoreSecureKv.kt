package app.frank.connections

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import timber.log.Timber
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM over plain [SharedPreferences] with the key held in the Android
 * Keystore. This is the replacement the deprecated security-crypto library points
 * at (`KeyGenerator` against `AndroidKeyStore`); the wire format is the GCM IV
 * followed by the ciphertext, Base64-encoded.
 *
 * Only definitively corrupt ciphertext (rejected Base64, a payload shorter than
 * IV + GCM tag, a failing GCM tag) is treated as absent and dropped, never
 * surfaced as a crash. A transient Keystore/Cipher failure keeps the stored blob:
 * the secret may be readable again on a later access, and deleting it would
 * destroy a recoverable value.
 */
internal class KeystoreSecureKv(context: Context, fileName: String) : KeyVault {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(fileName, Context.MODE_PRIVATE)

    private val keyAlias = "$KEY_ALIAS_PREFIX$fileName"

    private val key: SecretKey by lazy { loadOrCreateKey() }

    override fun put(providerId: String, key: String) {
        prefs.edit { putString(providerId, encrypt(key)) }
    }

    override fun get(providerId: String): String? {
        val stored = prefs.getString(providerId, null) ?: return null
        return when (val decrypted = decrypt(stored)) {
            is Decrypted.Value -> decrypted.value
            Decrypted.Corrupt -> {
                prefs.edit { remove(providerId) }
                SecureKvDrops.record(providerId)
                null
            }
            // Transient Keystore/Cipher failure: keep the blob so a later access can
            // still read it (e.g. the Keystore was momentarily unavailable).
            Decrypted.Unavailable -> null
        }
    }

    override fun delete(providerId: String) {
        prefs.edit { remove(providerId) }
    }

    override fun clearAll() {
        // commit = true: the reset kills the process immediately afterwards, and an
        // apply() left on QueuedWork would never reach disk — the old ciphertext would
        // be back on the next launch.
        prefs.edit(commit = true) { clear() }
    }

    /** Reports absent when the stored ciphertext is unreadable: definitively corrupt
     *  values are dropped by [get], transiently unreadable ones are kept. Callers
     *  gating on [has] must not see a key that [get] would drop. */
    override fun has(providerId: String): Boolean = get(providerId) != null

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val ciphertext = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + ciphertext, Base64.NO_WRAP)
    }

    private sealed interface Decrypted {
        class Value(val value: String) : Decrypted
        data object Corrupt : Decrypted
        data object Unavailable : Decrypted
    }

    /** Classifies a failed decryption: only definite corruption may be dropped, every
     *  other Keystore/Cipher error is transient and keeps the stored blob. */
    private fun decrypt(stored: String): Decrypted {
        val payload = try {
            Base64.decode(stored, Base64.NO_WRAP)
        } catch (e: IllegalArgumentException) {
            Timber.w(e, "Dropping corrupt secure value: not valid Base64")
            return Decrypted.Corrupt
        }
        if (payload.size < IV_BYTES + TAG_BYTES) {
            Timber.w("Dropping corrupt secure value: payload is shorter than IV + GCM tag")
            return Decrypted.Corrupt
        }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                key,
                GCMParameterSpec(GCM_TAG_BITS, payload, 0, IV_BYTES),
            )
            Decrypted.Value(
                String(
                    cipher.doFinal(payload, IV_BYTES, payload.size - IV_BYTES),
                    Charsets.UTF_8,
                ),
            )
        } catch (e: AEADBadTagException) {
            Timber.w(e, "Dropping corrupt secure value: GCM tag mismatch")
            Decrypted.Corrupt
        } catch (e: BadPaddingException) {
            Timber.w(e, "Dropping corrupt secure value: bad padding")
            Decrypted.Corrupt
        } catch (e: GeneralSecurityException) {
            Timber.w(e, "Secure value temporarily unreadable; keeping it")
            Decrypted.Unavailable
        } catch (e: ProviderException) {
            Timber.w(e, "Secure value temporarily unreadable; keeping it")
            Decrypted.Unavailable
        }
    }

    private fun loadOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_SIZE_BITS)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS_PREFIX = "frank_secure_kv_"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val GCM_TAG_BITS = 128
        const val TAG_BYTES = GCM_TAG_BITS / 8
        const val KEY_SIZE_BITS = 256
    }
}
