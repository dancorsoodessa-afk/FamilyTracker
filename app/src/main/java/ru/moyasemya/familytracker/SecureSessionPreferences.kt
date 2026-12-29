package ru.moyasemya.familytracker

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Encrypted session storage backed by Android Keystore.
 * Existing plaintext preferences are copied once, committed, then cleared.
 */
object SecureSessionPreferences {
    private const val SECURE_FILE = "family_session_secure"
    private const val LEGACY_FILE = "family_session"
    private const val MIGRATION_MARKER = "_secure_migration_v1"

    @Volatile private var cached: SharedPreferences? = null

    fun get(context: Context): SharedPreferences = cached ?: synchronized(this) {
        cached ?: run {
            val appContext = context.applicationContext
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            val secure = EncryptedSharedPreferences.create(
                appContext,
                SECURE_FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
            if (!secure.getBoolean(MIGRATION_MARKER, false)) {
                val legacy = appContext.getSharedPreferences(LEGACY_FILE, Context.MODE_PRIVATE)
                val editor = secure.edit()
                legacy.all.forEach { (key, value) ->
                    if (key == MIGRATION_MARKER) return@forEach
                    when (value) {
                        is String -> editor.putString(key, value)
                        is Boolean -> editor.putBoolean(key, value)
                        is Int -> editor.putInt(key, value)
                        is Long -> editor.putLong(key, value)
                        is Float -> editor.putFloat(key, value)
                        is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                    }
                }
                editor.putBoolean(MIGRATION_MARKER, true)
                check(editor.commit()) { "Не удалось защитить сохранённые данные сессии" }
                check(legacy.edit().clear().commit()) { "Не удалось удалить незашифрованную копию сессии" }
            }
            secure.also { cached = it }
        }
    }
}
