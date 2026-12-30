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
import androidx.room.Transaction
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

@Entity(
    tableName = "pending_sos_alerts",
    indices = [Index("occurredAt"), Index("authUserId"), Index("profileId")]
)
data class PendingSosAlertEntity(
    @PrimaryKey val clientSosId: String,
    val authUserId: String,
    val profileId: String,
    val messageCiphertext: String,
    val latitudeCiphertext: String?,
    val longitudeCiphertext: String?,
    val occurredAt: Long = System.currentTimeMillis(),
    val attemptCount: Int = 0,
    val lastError: String? = null
)

@Entity(
    tableName = "chat_messages",
    indices = [Index(value = ["conversationId", "createdAt", "messageId"])]
)
data class ChatMessageEntity(
    @PrimaryKey val messageId: String,
    val conversationId: String,
    val senderProfileId: String?,
    val senderName: String,
    val body: String,
    val attachmentPath: String?,
    val attachmentName: String?,
    val attachmentMime: String?,
    val createdAt: String,
    val deliveredAt: String?,
    val readAt: String?,
    val clientMessageId: String?,
    val isSystem: Boolean = false,
    val deliveryStatus: String? = null,
    val recipientCount: Int = 0,
    val deliveredCount: Int = 0,
    val readCount: Int = 0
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

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChatMessages(messages: List<ChatMessageEntity>)

    @Query("SELECT * FROM chat_messages WHERE conversationId = :conversationId ORDER BY createdAt, messageId")
    suspend fun chatMessages(conversationId: String): List<ChatMessageEntity>

    @Query("DELETE FROM chat_messages WHERE conversationId = :conversationId")
    suspend fun clearChatMessages(conversationId: String): Int

    @Query("DELETE FROM chat_messages WHERE messageId = :messageId")
    suspend fun deleteChatMessage(messageId: String): Int

    @Transaction
    suspend fun replaceChatMessages(conversationId: String, messages: List<ChatMessageEntity>) {
        clearChatMessages(conversationId)
        if (messages.isNotEmpty()) upsertChatMessages(messages)
    }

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

    @Query("SELECT * FROM pending_sos_alerts ORDER BY occurredAt LIMIT 100")
    suspend fun pendingSosAlerts(): List<PendingSosAlertEntity>

    @Query("DELETE FROM pending_sos_alerts WHERE clientSosId = :clientSosId")
    suspend fun deletePendingSos(clientSosId: String): Int

    @Query("UPDATE pending_sos_alerts SET attemptCount = attemptCount + 1, lastError = :error WHERE clientSosId = :clientSosId")
    suspend fun recordSosFailure(clientSosId: String, error: String): Int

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

@Database(entities = [SafeZoneEntity::class, PendingFamilyEvent::class, PendingChatMessageEntity::class, PendingSosAlertEntity::class, ChatMessageEntity::class], version = 6, exportSchema = false)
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
                        "clientSosId TEXT NOT NULL PRIMARY KEY, " +
                        "authUserId TEXT NOT NULL, profileId TEXT NOT NULL, " +
                        "messageCiphertext TEXT NOT NULL, latitudeCiphertext TEXT, " +
                        "longitudeCiphertext TEXT, occurredAt INTEGER NOT NULL, " +
                        "attemptCount INTEGER NOT NULL, lastError TEXT)"
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS index_pending_sos_alerts_occurredAt ON pending_sos_alerts(occurredAt)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_pending_sos_alerts_authUserId ON pending_sos_alerts(authUserId)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_pending_sos_alerts_profileId ON pending_sos_alerts(profileId)")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS chat_messages (" +
                        "messageId TEXT NOT NULL PRIMARY KEY, " +
                        "conversationId TEXT NOT NULL, " +
                        "senderProfileId TEXT, senderName TEXT NOT NULL, " +
                        "body TEXT NOT NULL, attachmentPath TEXT, " +
                        "attachmentName TEXT, attachmentMime TEXT, " +
                        "createdAt TEXT NOT NULL, deliveredAt TEXT, readAt TEXT, " +
                        "clientMessageId TEXT, isSystem INTEGER NOT NULL, " +
                        "deliveryStatus TEXT, recipientCount INTEGER NOT NULL, " +
                        "deliveredCount INTEGER NOT NULL, readCount INTEGER NOT NULL)"
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_chat_messages_conversationId_createdAt_messageId " +
                        "ON chat_messages(conversationId, createdAt, messageId)"
                )
            }
        }

        fun get(context: Context): LocalFamilyDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    LocalFamilyDatabase::class.java,
                    "my-family-local.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6).build().also { instance = it }
            }
    }
}
