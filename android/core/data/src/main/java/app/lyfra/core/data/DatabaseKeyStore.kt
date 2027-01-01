package app.lyfra.core.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.SecureRandom

/**
 * Keystore-backed secret storage. Holds the SQLCipher passphrase now and the relay
 * device token later (M5).
 */
class DatabaseKeyStore(context: Context) {
    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        @Suppress("DEPRECATION")
        EncryptedSharedPreferences.create(
            context.applicationContext,
            "lyfra_secrets",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    @Synchronized
    fun getOrCreateKey(): ByteArray {
        prefs.getString(KEY_DB, null)?.let { return Base64.decode(it, Base64.NO_WRAP) }
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        prefs.edit().putString(KEY_DB, Base64.encodeToString(bytes, Base64.NO_WRAP)).commit() // must be durable before the DB is created with it
        return bytes
    }

    fun getSecret(name: String): String? = prefs.getString("secret_$name", null)
    // commit, not apply: a restore saves its passphrase and restarts the app right away, and apply() could be lost.
    fun setSecret(name: String, value: String?) { prefs.edit().putString("secret_$name", value).commit() }

    private companion object {
        const val KEY_DB = "db_passphrase_v1"
    }
}
