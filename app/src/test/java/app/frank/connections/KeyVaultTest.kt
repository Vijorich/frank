package app.frank.connections

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeyVaultTest {

    companion object {
        @JvmStatic
        @BeforeClass
        fun installFakeVault() {
            KeyVault.factory = { ObfuscatedKeyVault(it) }
        }
    }

    private val vault = KeyVault(ApplicationProvider.getApplicationContext())

    @Test
    fun `put get round-trip`() {
        vault.put("p1", "sk-secret-123")
        assertEquals("sk-secret-123", vault.get("p1"))
    }

    @Test
    fun `has and delete`() {
        vault.put("p2", "k")
        assertTrue(vault.has("p2"))
        vault.delete("p2")
        assertFalse(vault.has("p2"))
        assertNull(vault.get("p2"))
    }
}