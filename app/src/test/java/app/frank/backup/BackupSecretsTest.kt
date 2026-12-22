package app.frank.backup

import app.frank.connections.KeyVault
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [BackupSecrets.passwordSet] is the screen's only probe of the Keystore vault: reading
 * it must never touch [KeyVault.get] (a SharedPreferences read plus a possible Keystore
 * key generation), and the probe must resolve on IO through [BackupSecrets.refreshPasswordSet].
 */
class BackupSecretsTest {

    @Test
    fun `constructing does not probe the vault`() {
        val vault = FakeVault().apply { put("backup-auto", "hunter2") }

        val secrets = BackupSecrets(vault)

        // The stored password is there, but the mirror starts unprobed: the screen's
        // composition never pays for a vault read on the main thread.
        assertFalse(secrets.passwordSet.value)
        assertTrue(vault.reads == 0)
    }

    @Test
    fun `refresh resolves the flag off the constructor`() = runBlocking {
        val vault = FakeVault()
        val secrets = BackupSecrets(vault)

        secrets.refreshPasswordSet()
        assertFalse(secrets.passwordSet.value)

        vault.put("backup-auto", "hunter2")
        secrets.refreshPasswordSet()
        assertTrue(secrets.passwordSet.value)
    }

    @Test
    fun `set and clear keep the mirror in sync`() {
        val vault = FakeVault()
        val secrets = BackupSecrets(vault)

        secrets.setPassword("hunter2")
        assertTrue(secrets.passwordSet.value)
        assertTrue(vault.has("backup-auto"))

        secrets.clear()
        assertFalse(secrets.passwordSet.value)
        assertFalse(vault.has("backup-auto"))
    }
}
