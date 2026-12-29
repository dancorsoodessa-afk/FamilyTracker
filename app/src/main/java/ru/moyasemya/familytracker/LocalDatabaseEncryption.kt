package ru.moyasemya.familytracker

import android.content.Context
import android.util.Base64
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File
import java.io.FileInputStream
import java.security.SecureRandom

internal data class PreparedLocalDatabase(
    val passphrase: String,
    val plaintextBackup: File?
)

/**
 * Encrypts the existing Room database in place on first upgrade.
 * The passphrase is random and wrapped by the Android Keystore-backed LocalSecretCipher.
 */
internal object LocalDatabaseEncryption {
    private const val PREFS_NAME = "family_local_database_security"
    private const val KEY_PREF = "local_database_key"
    private const val SQLITE_HEADER = "SQLite format 3\u0000"

    @Synchronized
    fun prepare(context: Context, databaseName: String): PreparedLocalDatabase {
        System.loadLibrary("sqlcipher")
        val databaseFile = context.getDatabasePath(databaseName)
        databaseFile.parentFile?.mkdirs()
        val backupFile = File(databaseFile.parentFile, databaseFile.name + ".plaintext-backup")

        if (backupFile.exists() && !databaseFile.exists()) {
            check(backupFile.renameTo(databaseFile)) {
                "Не удалось восстановить локальную базу перед шифрованием"
            }
        } else if (backupFile.exists() && isPlaintextDatabase(databaseFile)) {
            SQLiteDatabase.deleteDatabase(backupFile)
        }

        val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val passphrase = resolvePassphrase(preferences, databaseFile, backupFile)
        val migratedBackup = migratePlaintextDatabase(databaseFile, backupFile, passphrase)
        return PreparedLocalDatabase(passphrase, migratedBackup ?: backupFile.takeIf { it.exists() && !isPlaintextDatabase(databaseFile) })
    }

    @Synchronized
    fun complete(prepared: PreparedLocalDatabase) {
        prepared.plaintextBackup?.let { SQLiteDatabase.deleteDatabase(it) }
    }

    @Synchronized
    fun rollback(databaseFile: File, prepared: PreparedLocalDatabase) {
        val backup = prepared.plaintextBackup ?: return
        if (!backup.exists()) return
        SQLiteDatabase.deleteDatabase(databaseFile)
        check(backup.renameTo(databaseFile)) {
            "Не удалось вернуть исходную локальную базу после ошибки открытия"
        }
    }

    private fun resolvePassphrase(
        preferences: android.content.SharedPreferences,
        databaseFile: File,
        backupFile: File
    ): String {
        val stored = preferences.getString(KEY_PREF, null)
        if (stored != null) {
            val recovered = runCatching {
                if (LocalSecretCipher.isEncrypted(stored)) LocalSecretCipher.decrypt(stored) else stored
            }.getOrNull()
            if (!recovered.isNullOrBlank()) {
                if (!LocalSecretCipher.isEncrypted(stored)) {
                    check(preferences.edit().putString(KEY_PREF, LocalSecretCipher.encrypt(recovered)).commit()) {
                        "Не удалось сохранить ключ локальной базы"
                    }
                }
                return recovered
            }

            if (databaseFile.exists() && !isPlaintextDatabase(databaseFile)) {
                check(backupFile.exists()) {
                    "Ключ зашифрованной локальной базы недоступен; исходные данные сохранены без изменений"
                }
                SQLiteDatabase.deleteDatabase(databaseFile)
                check(backupFile.renameTo(databaseFile)) {
                    "Не удалось восстановить резервную копию локальной базы"
                }
            }
            check(preferences.edit().remove(KEY_PREF).commit()) {
                "Не удалось обновить ключ локальной базы"
            }
        }

        if (databaseFile.exists() && !isPlaintextDatabase(databaseFile)) {
            check(backupFile.exists()) {
                "Не найден ключ зашифрованной локальной базы; база не будет удалена"
            }
            SQLiteDatabase.deleteDatabase(databaseFile)
            check(backupFile.renameTo(databaseFile)) {
                "Не удалось восстановить резервную копию локальной базы"
            }
        }

        val random = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val generated = Base64.encodeToString(random, Base64.NO_WRAP)
        check(preferences.edit().putString(KEY_PREF, LocalSecretCipher.encrypt(generated)).commit()) {
            "Не удалось надёжно сохранить ключ локальной базы"
        }
        return generated
    }

    private fun migratePlaintextDatabase(
        databaseFile: File,
        backupFile: File,
        passphrase: String
    ): File? {
        if (!databaseFile.exists() || !isPlaintextDatabase(databaseFile)) return null

        val encryptedTemp = File(databaseFile.parentFile, databaseFile.name + ".encrypted.tmp")
        if (encryptedTemp.exists()) SQLiteDatabase.deleteDatabase(encryptedTemp)

        val source = SQLiteDatabase.openDatabase(
            databaseFile.absolutePath,
            ByteArray(0),
            null,
            SQLiteDatabase.OPEN_READWRITE,
            null,
            null
        )
        try {
            source.rawQuery("PRAGMA wal_checkpoint(FULL)", emptyArray<String>()).use { checkpoint ->
                check(checkpoint.moveToFirst() && checkpoint.getInt(0) == 0) {
                    "Не удалось завершить запись локальной базы перед шифрованием"
                }
            }
            val sourceVersion = source.version
            source.rawExecSQL(
                "ATTACH DATABASE ? AS encrypted KEY ?",
                encryptedTemp.absolutePath,
                passphrase
            )
            try {
                source.rawExecSQL("SELECT sqlcipher_export('encrypted')")
                source.rawExecSQL("PRAGMA encrypted.user_version = $sourceVersion")
            } finally {
                source.rawExecSQL("DETACH DATABASE encrypted")
            }
        } catch (error: Throwable) {
            SQLiteDatabase.deleteDatabase(encryptedTemp)
            throw error
        } finally {
            source.close()
        }

        check(encryptedTemp.exists() && encryptedTemp.length() > 0L) {
            "Не удалось создать зашифрованную копию локальной базы"
        }
        val verification = SQLiteDatabase.openDatabase(
            encryptedTemp.absolutePath,
            passphrase.toByteArray(Charsets.UTF_8),
            null,
            SQLiteDatabase.OPEN_READONLY,
            null,
            null
        )
        try {
            verification.rawQuery("PRAGMA integrity_check", emptyArray<String>()).use { cursor ->
                check(cursor.moveToFirst() && cursor.getString(0).equals("ok", ignoreCase = true)) {
                    "Проверка целостности зашифрованной базы не пройдена"
                }
            }
        } finally {
            verification.close()
        }
        check(!backupFile.exists()) {
            "Найдена резервная копия локальной базы; автоматическая перезапись запрещена"
        }
        check(databaseFile.renameTo(backupFile)) {
            "Не удалось сохранить исходную локальную базу перед шифрованием"
        }
        deleteSidecars(databaseFile)
        if (!encryptedTemp.renameTo(databaseFile)) {
            backupFile.renameTo(databaseFile)
            SQLiteDatabase.deleteDatabase(encryptedTemp)
            error("Не удалось установить зашифрованную локальную базу")
        }
        return backupFile
    }

    private fun isPlaintextDatabase(file: File): Boolean {
        if (!file.exists() || file.length() < SQLITE_HEADER.length) return false
        val header = ByteArray(SQLITE_HEADER.length)
        return runCatching {
            FileInputStream(file).use { input ->
                var offset = 0
                while (offset < header.size) {
                    val count = input.read(header, offset, header.size - offset)
                    if (count < 0) break
                    offset += count
                }
                offset == header.size &&
                    header.contentEquals(SQLITE_HEADER.toByteArray(Charsets.US_ASCII))
            }
        }.getOrDefault(false)
    }

    private fun deleteSidecars(file: File) {
        listOf("-wal", "-shm", "-journal").forEach { suffix ->
            File(file.absolutePath + suffix).delete()
        }
    }
}
