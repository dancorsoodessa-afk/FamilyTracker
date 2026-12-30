package ru.moyasemya.familytracker

import android.content.Context
import androidx.room.ColumnInfo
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
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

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
    val createdAt: Long = System.currentTimeMillis(),
    val deletedAt: Long? = null,
    /** Empty means the zone applies to every member of the family. */
    @ColumnInfo(defaultValue = "''") val targetProfileIds: String = ""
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

@Entity(tableName = "pending_chat_messages", indices = [Index("conversationId"), Index("createdAt")])
data class PendingChatMessageEntity(
    @PrimaryKey val clientMessageId: String,
    val conversationId: String,
    val body: String,
    val createdAt: Long = System.currentTimeMillis(),
    val attemptCount: Int = 0,
    val lastError: String? = null
)

@Entity(tableName = "pending_sos_alerts", indices = [Index("createdAt")])
data class PendingSosAlertEntity(
    @PrimaryKey val clientEventId: String,
    val message: String,
    val latitude: Double?,
    val longitude: Double?,
    val createdAt: Long = System.currentTimeMillis(),
    val attemptCount: Int = 0,
    val lastError: String? = null
)

@Entity(tableName = "pending_sos_alerts", indices = [Index("createdAt")])
data class PendingSosAlertEntity(
    @PrimaryKey val clientEventId: String,
    val message: String,
    val latitude: Double?,
    val longitude: Double?,
    val createdAt: Long = System.currentTimeMillis(),
    val attemptCount: Int = 0,
    val lastError: String? = null
)

@Dao
interface LocalFamilyDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putZone(zone: SafeZoneEntity)

    @Query("SELECT * FROM safe_zones WHERE familyId = :familyId AND enabled = 1 AND deletedAt IS NULL ORDER BY name")
    suspend fun zones(familyId: String): List<SafeZoneEntity>

    @Query("SELECT * FROM safe_zones WHERE familyId = :familyId ORDER BY name")
    suspend fun allZones(familyId: String): List<SafeZoneEntity>

    @Query("DELETE FROM safe_zones WHERE familyId = :familyId")
    suspend fun deleteZones(familyId: String): Int

    @Query("SELECT * FROM safe_zones WHERE id = :id LIMIT 1")
    suspend fun zone(id: String): SafeZoneEntity?

    @Query("UPDATE safe_zones SET deletedAt = :deletedAt WHERE id = :id")
    suspend fun markZoneDeleted(id: String, deletedAt: Long): Int

    @Query("DELETE FROM safe_zones WHERE id = :id")
    suspend fun hardDeleteZone(id: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueueChatMessage(message: PendingChatMessageEntity)

    @Query("SELECT * FROM pending_chat_messages WHERE conversationId = :conversationId ORDER BY createdAt")
    suspend fun pendingChatMessages(conversationId: String): List<PendingChatMessageEntity>

    @Query("SELECT * FROM pending_chat_messages ORDER BY createdAt LIMIT 100")
    suspend fun allPendingChatMessages(): List<PendingChatMessageEntity>

    @Query("DELETE FROM pending_chat_messages WHERE clientMessageId = :clientMessageId")
    suspend fun deletePendingChatMessage(clientMessageId: String): Int

    @Query("DELETE FROM pending_chat_messages WHERE conversationId = :conversationId")
    suspend fun clearPendingChatMessages(conversationId: String): Int

    @Query("UPDATE pending_chat_messages SET attemptCount = attemptCount + 1, lastError = :error WHERE clientMessageId = :clientMessageId")
    suspend fun recordChatMessageFailure(clientMessageId: String, error: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueueSos(alert: PendingSosAlertEntity)

    @Query("SELECT * FROM pending_sos_alerts ORDER BY createdAt LIMIT 100")
    suspend fun pendingSosAlerts(): List<PendingSosAlertEntity>

    @Query("SELECT COUNT(*) FROM pending_sos_alerts")
    suspend fun pendingSosCount(): Int

    @Query("DELETE FROM pending_sos_alerts WHERE clientEventId = :clientEventId")
    suspend fun deletePendingSos(clientEventId: String): Int

    @Query("UPDATE pending_sos_alerts SET attemptCount = attemptCount + 1, lastError = :error WHERE clientEventId = :clientEventId")
    suspend fun recordSosFailure(clientEventId: String, error: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueueSos(alert: PendingSosAlertEntity)

    @Query("SELECT * FROM pending_sos_alerts ORDER BY createdAt LIMIT 100")
    suspend fun pendingSosAlerts(): List<PendingSosAlertEntity>

    @Query("SELECT COUNT(*) FROM pending_sos_alerts")
    suspend fun pendingSosCount(): Int

    @Query("DELETE FROM pending_sos_alerts WHERE clientEventId = :clientEventId")
    suspend fun deletePendingSos(clientEventId: String): Int

    @Query("UPDATE pending_sos_alerts SET attemptCount = attemptCount + 1, lastError = :error WHERE clientEventId = :clientEventId")
    suspend fun recordSosFailure(clientEventId: String, error: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueue(event: PendingFamilyEvent)

    @Query("SELECT * FROM pending_events WHERE deliveryState = 'PENDING' ORDER BY occurredAt LIMIT 100")
    suspend fun pendingEvents(): List<PendingFamilyEvent>

    @Update
    suspend fun updateEvent(event: PendingFamilyEvent)

    @Query("SELECT COUNT(*) FROM pending_events WHERE deliveryState = 'PENDING'")
    suspend fun pendingCount(): Int

    @Query("UPDATE pending_events SET deliveryState = 'CANCELLED', lastError = 'Location sharing disabled' WHERE deliveryState = 'PENDING'")
    suspend fun cancelPendingEvents(): Int

    @Query("DELETE FROM pending_events WHERE deliveryState = 'SENT' AND occurredAt < :before")
    suspend fun pruneSent(before: Long)
}

@Database(entities = [SafeZoneEntity::class, PendingFamilyEvent::class, PendingChatMessageEntity::class, PendingSosAlertEntity::class], version = 5, exportSchema = false)
abstract class LocalFamilyDatabase : RoomDatabase() {
    abstract fun familyDao(): LocalFamilyDao

    companion object {
        @Volatile private var instance: LocalFamilyDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Fixed schema migration SQL; no user-controlled input is interpolated.
                database.execSQL("ALTER TABLE safe_zones ADD COLUMN deletedAt INTEGER")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Fixed schema migration SQL; no user-controlled input is interpolated.
                database.execSQL("ALTER TABLE safe_zones ADD COLUMN targetProfileIds TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Fixed schema migration SQL; no user-controlled input is interpolated.
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS pending_chat_messages (" +
                        "clientMessageId TEXT NOT NULL PRIMARY KEY, " +
                        "conversationId TEXT NOT NULL, body TEXT NOT NULL, " +
                        "createdAt INTEGER NOT NULL, attemptCount INTEGER NOT NULL, lastError TEXT)"
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS index_pending_chat_messages_conversationId ON pending_chat_messages(conversationId)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_pending_chat_messages_createdAt ON pending_chat_messages(createdAt)")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS pending_sos_alerts (" +
                        "clientEventId TEXT NOT NULL PRIMARY KEY, message TEXT NOT NULL, " +
                        "latitude REAL, longitude REAL, createdAt INTEGER NOT NULL, " +
                        "attemptCount INTEGER NOT NULL, lastError TEXT)"
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS index_pending_sos_alerts_createdAt ON pending_sos_alerts(createdAt)")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS pending_sos_alerts (" +
                        "clientEventId TEXT NOT NULL PRIMARY KEY, message TEXT NOT NULL, " +
                        "latitude REAL, longitude REAL, createdAt INTEGER NOT NULL, " +
                        "attemptCount INTEGER NOT NULL, lastError TEXT)"
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS index_pending_sos_alerts_createdAt ON pending_sos_alerts(createdAt)")
            }
        }

        fun get(context: Context): LocalFamilyDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    LocalFamilyDatabase::class.java,
                    "my-family-local.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5).build().also { instance = it }
            }
    }
}
