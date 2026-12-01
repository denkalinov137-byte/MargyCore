package cat.narezany.margycore.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Ключи API живут только здесь: AES-256-GCM поверх Android Keystore.
 * Наружу отдаётся значение по алиасу, в логи и в базу оно не попадает.
 */
class Secrets(context: Context) {

    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        EncryptedSharedPreferences.create(
            context,
            "margycore_secrets",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    fun put(alias: String, value: String) {
        prefs.edit().putString(alias, value).apply()
    }

    fun get(alias: String): String? = prefs.getString(alias, null)

    fun remove(alias: String) {
        prefs.edit().remove(alias).apply()
    }

    fun has(alias: String): Boolean = !get(alias).isNullOrBlank()

    fun newAlias(providerId: String): String = "provider::$providerId"
}
