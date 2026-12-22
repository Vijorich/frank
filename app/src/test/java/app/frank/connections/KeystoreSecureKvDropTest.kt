package app.frank.connections

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeystoreSecureKvDropTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val fileName = "keys_drop_test"

    private fun prefs() = ctx.getSharedPreferences(fileName, Context.MODE_PRIVATE)

    @Before
    fun reset() {
        SecureKvDrops.resetForTest()
        prefs().edit().clear().commit()
    }

    @After
    fun tearDown() {
        prefs().edit().clear().commit()
        SecureKvDrops.resetForTest()
    }

    @Test
    fun `undecryptable value is removed and recorded`() {
        // Robolectric has no AndroidKeyStore, so the ciphertext is seeded directly.
        // Content the Base64 decoder rejects fails inside decrypt before the lazy
        // Keystore key is touched, which is exactly the drop branch under test.
        prefs().edit().putString("broken", "not base64!").commit()
        val vault = KeystoreSecureKv(ctx, fileName)

        assertNull(vault.get("broken"))
        assertFalse(prefs().contains("broken"))
        assertTrue(SecureKvDrops.dropped.value)
    }

    @Test
    fun `absent value does not record a drop`() {
        val vault = KeystoreSecureKv(ctx, fileName)

        assertNull(vault.get("missing"))
        assertFalse(SecureKvDrops.dropped.value)
    }

    @Test
    fun `payload shorter than IV plus tag is definitively corrupt and dropped`() {
        // Valid Base64 but too short for IV + GCM tag: malformed beyond recovery.
        prefs().edit().putString(
            "short",
            Base64.encodeToString(ByteArray(8) { 1 }, Base64.NO_WRAP),
        ).commit()
        val vault = KeystoreSecureKv(ctx, fileName)

        assertNull(vault.get("short"))
        assertFalse(prefs().contains("short"))
        assertTrue(SecureKvDrops.dropped.value)
    }

    @Test
    fun `transient keystore failure keeps the stored value`() {
        // Valid Base64, long enough to reach the lazy Keystore key. Robolectric cannot
        // provide AndroidKeyStore, so the cipher setup fails — a transient failure, not
        // corruption: the blob must survive so a later access (real device) can read it.
        prefs().edit().putString(
            "unavailable",
            Base64.encodeToString(ByteArray(40) { 1 }, Base64.NO_WRAP),
        ).commit()
        val vault = KeystoreSecureKv(ctx, fileName)

        assertNull(vault.get("unavailable"))
        assertTrue(prefs().contains("unavailable"))
        assertFalse(SecureKvDrops.dropped.value)
    }
}
