package app.frank.connections

import android.content.Context

interface KeyVault {
    fun put(providerId: String, key: String)
    fun get(providerId: String): String?
    fun delete(providerId: String)
    fun has(providerId: String): Boolean

    /** Drops every stored secret. The app's data reset uses this: the rows that named
     *  the entries are gone with it, and no screen can reach an orphaned entry. */
    fun clearAll()

    companion object {
        @Volatile
        var factory: (Context) -> KeyVault = { KeystoreSecureKv(it, "keys") }
    }
}

fun KeyVault(context: Context): KeyVault = KeyVault.factory(context)