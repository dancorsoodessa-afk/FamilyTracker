package ru.moyasemya.familytracker

import android.content.Context
import android.util.Base64
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores authentication tokens and the per-installation device key encrypted
 * with an AES-GCM key protected by Android Keystore.
 */
class SecurePrefs(context: Context) {
    private val appContext = context.applicationContext
    private val encrypted = appContext.getSharedPreferences("family_secrets", Context.MODE_PRIVATE)

    init {
        migrateLegacySecrets()
    }

    @Synchronized
    fun getString(name: String): String? {
        val value = encrypted.getString(name, null) ?: return null
        return runCatching { decrypt(value) }.getOrElse {
            encrypted.edit().remove(name).apply()
            null
        }
    }

    @Synchronized
    fun putString(name: String, value: String?) {
        if (value == null) remove(name) else encrypted.edit().putString(name, encrypt(value)).apply()
    }

    @Synchronized
    fun remove(name: String) {
        encrypted.edit().remove(name).apply()
    }

    private fun migrateLegacySecrets() {
        val legacy = appContext.getSharedPreferences("family_session", Context.MODE_PRIVATE)
        val names = listOf("access_token", "refresh_token", "device_profile_key")
        for (name in names) {
            val value = legacy.getString(name, null) ?: continue
            if (encrypted.getString(name, null) == null) {
                val migrated = runCatching { encrypted.edit().putString(name, encrypt(value)).commit() }.getOrDefault(false)
                if (migrated) legacy.edit().remove(name).commit()
            } else {
                legacy.edit().remove(name).commit()
            }
        }
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val ciphertext = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + ciphertext, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val combined = Base64.decode(value, Base64.NO_WRAP)
        require(combined.size > 12) { "Invalid encrypted preference" }
        val iv = combined.copyOfRange(0, 12)
        val ciphertext = combined.copyOfRange(12, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

    @Synchronized
    private fun getOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "familytracker.session.aes"
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }
}
