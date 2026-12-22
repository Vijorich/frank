package app.frank.backup

import app.frank.connections.KeyVault

/**
 * In-memory [KeyVault]: the union of the copies the backup and reset tests used
 * to declare. It stores values in [values] and counts [get] calls in [reads] so
 * a test can prove a probe path never touches the Keystore-backed read. Tests
 * that need pre-seeded entries put them in themselves, which keeps the default
 * empty for the "constructing does not probe the vault" contract.
 */
internal class FakeVault : KeyVault {
    val values = mutableMapOf<String, String>()
    var reads = 0

    override fun put(providerId: String, key: String) {
        values[providerId] = key
    }

    override fun get(providerId: String): String? {
        reads++
        return values[providerId]
    }

    override fun delete(providerId: String) {
        values.remove(providerId)
    }

    override fun has(providerId: String): Boolean = values.containsKey(providerId)

    override fun clearAll() {
        values.clear()
    }
}
