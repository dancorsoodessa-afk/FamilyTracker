package ru.moyasemya.familytracker

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase as PlainSQLiteDatabase
import android.util.Base64
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.sqlite.db.SupportSQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.File
import java.security.SecureRandom

@Entity(tableName = "safe_zones", indices = [Index("familyId"), Index("enabled")])
data class SafeZoneEntity(
    @PrimaryKey val id: String,
    val familyId: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Float,
    val enabled: Boolean = true,
    val notifyOnEnter: Boolean = true,
    val notifyOnExit: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "pending_events", indices = [Index("deliveryState"), Index("occurredAt")])
data class PendingFamilyEvent(
    @PrimaryKey val eventId: String,
    val familyId: String,
    val type: String,
    val zoneId: String?,
    val zoneName: String?,
    val latitude: Double?,
    val longitude: Double?,
    val accuracyMeters: Float?,
    val occurredAt: Long,
    val deliveryState: String = "PENDING",
    val attemptCount: Int = 0,
    val lastError: String? = null
)

@Dao
interface LocalFamilyDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putZone(zone: SafeZoneEntity)

    @Query("SELECT * FROM safe_zones WHERE familyId = :familyId AND enabled = 1 ORDER BY name")
    suspend fun zones(familyId: String): List<SafeZoneEntity>

    @Query("SELECT * FROM safe_zones WHERE id = :id LIMIT 1")
    suspend fun zone(id: String): SafeZoneEntity?

    @Query("DELETE FROM safe_zones WHERE id = :id")
    suspend fun deleteZone(id: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueue(event: PendingFamilyEvent)

    @Query("SELECT * FROM pending_events WHERE deliveryState = 'PENDING' ORDER BY occurredAt LIMIT 100")
    suspend fun pendingEvents(): List<PendingFamilyEvent>

    @Update
    suspend fun updateEvent(event: PendingFamilyEvent)

    @Query("SELECT COUNT(*) FROM pending_events WHERE deliveryState = 'PENDING'")
    suspend fun pendingCount(): Int

    @Query("DELETE FROM pending_events WHERE deliveryState = 'SENT' AND occurredAt < :before")
    suspend fun pruneSent(before: Long)
}

@Database(entities = [SafeZoneEntity::class, PendingFamilyEvent::class], version = 1, exportSchema = false)
abstract class LocalFamilyDatabase : RoomDatabase() {
    abstract fun familyDao(): LocalFamilyDao

    companion object {
        private const val DATABASE_NAME = "my-family-local.db"
        private const val KEY_PREF = "local_database_encryption_key"
        @Volatile private var instance: LocalFamilyDatabase? = null

        fun get(context: Context): LocalFamilyDatabase =
            instance ?: synchronized(this) {
                instance ?: openEncrypted(context.applicationContext).also { instance = it }
            }

        private fun openEncrypted(context: Context): LocalFamilyDatabase {
            System.loadLibrary("sqlcipher")
            val securePrefs = SecureSessionPreferences.get(context)
            val passphrase = securePrefs.getString(KEY_PREF, null) ?: run {
                val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
                Base64.encodeToString(bytes, Base64.NO_WRAP).also {
                    check(securePrefs.edit().putString(KEY_PREF, it).commit()) {
                        "Не удалось сохранить ключ локальной базы"
                    }
                }
            }
            val databaseFile = context.getDatabasePath(DATABASE_NAME)
            val legacyBackup = File(databaseFile.parentFile, "$DATABASE_NAME.plaintext-backup")
            prepareLegacyDatabase(databaseFile, legacyBackup, passphrase)

            val factory = SupportOpenHelperFactory(passphrase.toByteArray(Charsets.UTF_8), null, true)
            val callback = object : RoomDatabase.Callback() {
                override fun onOpen(db: SupportSQLiteDatabase) {
                    super.onOpen(db)
                    if (legacyBackup.exists()) importLegacyData(db, legacyBackup)
                }
            }
            return Room.databaseBuilder(context, LocalFamilyDatabase::class.java, DATABASE_NAME)
                .openHelperFactory(factory)
                .addCallback(callback)
                .build()
        }

        private fun prepareLegacyDatabase(databaseFile: File, backup: File, passphrase: String) {
            if (!databaseFile.exists()) return

            val alreadyEncrypted = try {
                val encrypted = SQLiteDatabase.openDatabase(
                    databaseFile.absolutePath,
                    passphrase,
                    null,
                    SQLiteDatabase.OPEN_READONLY,
                    null
                )
                try {
                    encrypted.version >= 0
                } finally {
                    encrypted.close()
                }
            } catch (_: Exception) {
                false
            }
            if (alreadyEncrypted) return
            if (backup.exists()) return

            val plain = try {
                PlainSQLiteDatabase.openDatabase(
                    databaseFile.absolutePath, null, PlainSQLiteDatabase.OPEN_READWRITE
                )
            } catch (error: Exception) {
                throw IllegalStateException(
                    "Локальная база не открывается. Исходный файл сохранён без изменений.", error
                )
            }
            try {
                plain.rawQuery("PRAGMA quick_check", null).use { cursor ->
                    check(cursor.moveToFirst() && cursor.getString(0) == "ok") {
                        "Локальная база повреждена; исходный файл сохранён."
                    }
                }
                val checkpointComplete = plain.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { cursor ->
                    cursor.moveToFirst() &&
                        cursor.getInt(0) == 0 &&
                        (cursor.getInt(1) < 0 || cursor.getInt(1) == cursor.getInt(2))
                }
                check(checkpointComplete) {
                    "Не удалось сохранить все изменения локальной базы перед шифрованием."
                }
            } finally {
                plain.close()
            }
            check(!File(databaseFile.absolutePath + "-wal").exists() ||
                File(databaseFile.absolutePath + "-wal").delete()) {
                "Не удалось безопасно закрыть журнал локальной базы."
            }
            check(!File(databaseFile.absolutePath + "-shm").exists() ||
                File(databaseFile.absolutePath + "-shm").delete()) {
                "Не удалось безопасно закрыть служебный файл локальной базы."
            }
            check(databaseFile.renameTo(backup)) {
                "Не удалось безопасно подготовить шифрование локальной базы."
            }
        }

        private fun importLegacyData(db: SupportSQLiteDatabase, backup: File) {
            val old = PlainSQLiteDatabase.openDatabase(
                backup.absolutePath, null, PlainSQLiteDatabase.OPEN_READONLY
            )
            try {
                db.beginTransaction()
                try {
                    copyTable(old, db, "safe_zones")
                    copyTable(old, db, "pending_events")
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            } finally {
                old.close()
            }
            check(backup.delete()) { "Не удалось удалить незашифрованную копию локальной базы." }
            File(backup.absolutePath + "-wal").delete()
            File(backup.absolutePath + "-shm").delete()
        }

        private fun copyTable(old: PlainSQLiteDatabase, target: SupportSQLiteDatabase, table: String) {
            val exists = old.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
                arrayOf(table)
            ).use { it.moveToFirst() }
            if (!exists) return

            old.query(table, null, null, null, null, null, null).use { cursor ->
                while (cursor.moveToNext()) {
                    val values = ContentValues()
                    for (index in 0 until cursor.columnCount) {
                        val name = cursor.getColumnName(index)
                        when (cursor.getType(index)) {
                            Cursor.FIELD_TYPE_NULL -> values.putNull(name)
                            Cursor.FIELD_TYPE_INTEGER -> values.put(name, cursor.getLong(index))
                            Cursor.FIELD_TYPE_FLOAT -> values.put(name, cursor.getDouble(index))
                            Cursor.FIELD_TYPE_STRING -> values.put(name, cursor.getString(index))
                            Cursor.FIELD_TYPE_BLOB -> values.put(name, cursor.getBlob(index))
                        }
                    }
                    target.insert(table, PlainSQLiteDatabase.CONFLICT_REPLACE, values)
                }
            }
        }
    }
}
