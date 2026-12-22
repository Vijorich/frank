package app.frank.connections

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import androidx.core.content.edit

class ObfuscatedKeyVault(context: Context) : KeyVault by ObfuscatedSecureKv(context, "keys")

/** Test-only stand-in for the Keystore vault: plain SharedPreferences behind Base64. */
class ObfuscatedSecureKv(context: Context, fileName: String) : KeyVault {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("${fileName}_insecure_test", Context.MODE_PRIVATE)

    override fun put(providerId: String, key: String) {
        prefs.edit {
            putString(
                providerId,
                Base64.encodeToString(key.toByteArray(), Base64.NO_WRAP)
            )
        }
    }

    override fun get(providerId: String): String? =
        prefs.getString(providerId, null)?.let { String(Base64.decode(it, Base64.NO_WRAP)) }

    override fun delete(providerId: String) {
        prefs.edit { remove(providerId) }
    }

    override fun has(providerId: String): Boolean = prefs.contains(providerId)

    override fun clearAll() {
        prefs.edit { clear() }
    }
}
