package ru.moyasemya.familytracker

import android.content.Context
import android.content.Intent
import android.location.Location
import android.os.BatteryManager
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import android.util.Base64
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.tasks.await

/**
 * Supabase REST/Auth adapter. The publishable key is public by design.
 * Device-scoped operations always send the installation secret; the database
 * validates it against auth.uid() before touching family data.
 */
object SupabaseConfig {
    const val URL = "https://cocldutmmbuqzlnffkjv.supabase.co"
    const val PUBLISHABLE_KEY = "sb_publishable_hfJI-uHTSUdq2pkHFyy0mg_Rag2zVww"
}

class FamilyBackend(context: Context) {
    private val context = context.applicationContext
    private val prefs = context.getSharedPreferences("family_session", Context.MODE_PRIVATE)

    fun hasSession(): Boolean = !accessToken().isNullOrBlank()
    fun accessToken(): String? = readSecret("access_token")

    /** Refresh the session before opening a Realtime socket. */
    fun realtimeAccessToken(): String? = runCatching {
        refreshSessionIfNeeded()
        accessToken()
    }.getOrNull()
    fun userId(): String? = prefs.getString("user_id", null)
    fun familyId(): String? = prefs.getString("family_id", null)
    fun isSharingEnabled(): Boolean = prefs.getBoolean("sharing_enabled", false)

    // Upgrade old plaintext credentials on first read, then keep them encrypted by Android Keystore.
    private fun readSecret(name: String): String? {
        val stored = prefs.getString(name, null) ?: return null
        val plain = runCatching { LocalDataCipher.decrypt(stored) }.getOrElse {
            // A missing or invalid Keystore key must fail closed, not crash the app.
            prefs.edit().remove(name).apply()
            return null
        }
        if (!stored.startsWith("v1:")) writeSecret(name, plain)
        return plain
    }

    private fun writeSecret(name: String, value: String?) {
        val editor = prefs.edit()
        if (value.isNullOrBlank()) editor.remove(name)
        else editor.putString(name, LocalDataCipher.encrypt(value))
        editor.apply()
    }

    fun reconcileSharingConsent(remoteEnabled: Boolean): Boolean {
        val hasLocalDecision = prefs.contains("sharing_enabled")
        val localDecision = if (hasLocalDecision) prefs.getBoolean("sharing_enabled", false) else null
        val effective = SharingConsentPolicy.resolve(localDecision, remoteEnabled)
        if (!hasLocalDecision || !remoteEnabled) {
            prefs.edit().putBoolean("sharing_enabled", effective).apply()
        }
        return effective
    }
    fun deviceProfileId(): String? = prefs.getString("device_profile_id", null)
    fun deviceProfileName(): String? = if (prefs.getString("device_profile_auth_user_id", null) == userId()) prefs.getString("device_profile_name", null) else null
    fun hasDeviceProfile(): Boolean =
        !deviceProfileName().isNullOrBlank() &&
            !prefs.getString("device_profile_id", null).isNullOrBlank() &&
            !readSecret("device_profile_key").isNullOrBlank()

    fun pendingDeviceProfileName(): String =
        prefs.getString("pending_device_profile_name", null).orEmpty()

    suspend fun updateDeviceProfileName(name: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(InputValidation.isDisplayNameValid(name)) { "Имя должно содержать от 1 до 80 символов" }
            rpc("device_update_profile_name", deviceArgs().put("p_display_name", name.trim()))
            prefs.edit().putString("device_profile_name", name.trim()).apply()
        }

    fun deviceProfileAvatar(): String = prefs.getString("device_profile_avatar", "person").orEmpty()

    suspend fun updateDeviceProfileAvatar(avatarKey: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(avatarKey in setOf("person", "woman", "man", "child", "family", "star", "heart", "sun")) {
                "Неизвестный вариант аватара"
            }
            rpc("device_update_profile_avatar", deviceArgs().put("p_avatar_key", avatarKey))
            prefs.edit().putString("device_profile_avatar", avatarKey).apply()
        }

    suspend fun removeFamilyMember(targetProfileId: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(targetProfileId.isNotBlank()) { "Не выбран участник семьи" }
            rpc(
                "device_remove_family_member",
                deviceArgs().put("p_target_profile_id", targetProfileId)
            )
        }

    fun consumePendingInviteCode(): String {
        val code = prefs.getString("pending_invite_code", "").orEmpty()
        prefs.edit().remove("pending_invite_code").apply()
        return code
    }

    fun savePendingInviteCode(code: String) {
        if (code.isNotBlank()) prefs.edit().putString("pending_invite_code", code.trim()).apply()
    }

    private fun deviceArgs(): JSONObject {
        val profileId = prefs.getString("device_profile_id", null)
            ?: error("Сначала укажите имя этого телефона")
        val deviceKey = readSecret("device_profile_key")
            ?: error("Не найден ключ этого телефона. Зарегистрируйте профиль заново.")
        return JSONObject().put("p_profile_id", profileId).put("p_device_key", deviceKey)
    }

    private fun rpc(name: String, args: JSONObject = JSONObject()): JSONObject =
        request("POST", "/rest/v1/rpc/$name", args)

    suspend fun registerDeviceProfile(name: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(InputValidation.isDisplayNameValid(name)) { "Имя должно содержать от 1 до 80 символов" }
            val key = readSecret("device_profile_key")
                ?: (UUID.randomUUID().toString() + UUID.randomUUID().toString().replace("-", ""))
                    .also { writeSecret("device_profile_key", it) }
            val result = rpc("register_device_profile",
                JSONObject().put("p_display_name", name.trim()).put("p_device_key", key))
            val profileId = result.optString("value").ifBlank { result.optString("id") }
            if (profileId.isBlank()) error("Сервер не вернул профиль устройства")
            prefs.edit().putString("device_profile_id", profileId)
                .putString("device_profile_name", name.trim())
                .putString("device_profile_auth_user_id", userId())
                .remove("pending_device_profile_name").apply()
        }

    fun saveFamily(id: String) { prefs.edit().putString("family_id", id).apply() }

    suspend fun signOut() = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        // Revoke local sharing and stop background location before clearing the account session.
        prefs.edit().putBoolean("sharing_enabled", false).apply()
        context.stopService(Intent(context, LocationForegroundService::class.java))
        context.getSharedPreferences("local_geofence_state", Context.MODE_PRIVATE)
            .edit().clear().apply()

        val deviceKey = readSecret("device_profile_key")
        val profileId = prefs.getString("device_profile_id", null)
        val profileName = prefs.getString("device_profile_name", null)
        val profileUserId = prefs.getString("device_profile_auth_user_id", null)

        // Remove this installation from the server before clearing its session.
        runCatching { rpc("device_unregister_push_token", deviceArgs()) }
        // Deleting the FCM token is a second privacy barrier if the network call above fails.
        runCatching { FirebaseMessaging.getInstance().deleteToken().await() }
        context.getSharedPreferences("firebase_push", Context.MODE_PRIVATE).edit()
            .remove("pending_token").apply()

        prefs.edit().clear().apply()
        prefs.edit()
            .putBoolean("sharing_enabled", false)
            .putString("device_profile_id", profileId)
            .putString("device_profile_name", profileName)
            .putString("device_profile_auth_user_id", profileUserId)
            .apply()
        writeSecret("device_profile_key", deviceKey)
    }

    suspend fun authenticate(email: String, password: String, register: Boolean) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(email.trim().matches(Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$")) && email.length <= 254) {
                "Введите действующий адрес электронной почты"
            }
            require(password.length >= 8) { "Пароль должен содержать не менее 8 символов" }
            // The family account is shared by all members. A display name belongs
            // to this device only and is entered on the following device-profile screen.
            val body = JSONObject().put("action", if (register) "register" else "login")
                .put("email", email.trim().lowercase()).put("password", password)
            val result = request("POST", "/functions/v1/customer-auth", body, authenticated = false)
            acceptAuth(result, null)
        }

    suspend fun migrateExistingFamily(
        legacyUsername: String,
        password: String,
        email: String,
        displayName: String
    ) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        require(legacyUsername.matches(Regex("[a-z0-9._-]{3,32}"))) { "Введите прежний логин семьи" }
        require(email.trim().matches(Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$")) && email.length <= 254) {
            "Введите действующий адрес электронной почты"
        }
        require(InputValidation.isDisplayNameValid(displayName)) { "Введите имя от 1 до 80 символов" }
        require(password.length >= 8) { "Пароль должен содержать не менее 8 символов" }
        val body = JSONObject().put("action", "migrate")
            .put("legacy_username", legacyUsername).put("email", email.trim().lowercase())
            .put("password", password).put("display_name", displayName.trim())
        val result = request("POST", "/functions/v1/customer-auth", body, authenticated = false)
        acceptAuth(result, displayName)
        prefs.edit().putString("pending_device_profile_name", displayName.trim()).apply()
    }

    private fun acceptAuth(result: JSONObject, displayName: String?) {
        val token = result.optString("access_token")
        val user = result.optJSONObject("user")
        val id = user?.optString("id").orEmpty()
        if (token.isBlank() || id.isBlank()) {
            error("Сервер не выдал данные для входа. Повторите попытку.")
        }
        prefs.edit()
            .putLong("token_expires_at", System.currentTimeMillis() + result.optLong("expires_in", 3600L) * 1000L)
            .putString("user_id", id)
            .apply()
        writeSecret("access_token", token)
        writeSecret("refresh_token", result.optString("refresh_token"))
        if (!displayName.isNullOrBlank()) {
            val profile = JSONObject().put("id", id).put("display_name", displayName)
            request("POST", "/rest/v1/profiles?on_conflict=id", profile,
                prefer = "resolution=merge-duplicates,return=minimal")
        }
    }

    suspend fun registerPushToken(token: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(token.length in 100..4096 && token.none { it.isWhitespace() }) { "Недействительный токен уведомлений" }
            rpc("device_register_push_token", deviceArgs().put("p_fcm_token", token))
        }

    suspend fun createFamily(name: String): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        require(InputValidation.isFamilyNameValid(name)) { "Название семьи должно содержать от 1 до 80 символов" }
        val args = deviceArgs().put("p_name", name.trim())
        val id = rpc("device_create_family", args).optString("value")
        if (id.isBlank()) error("Сервер не вернул код семьи")
        saveFamily(id)
        id
    }

    suspend fun loadFamily(): JSONArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val rows = rpc("device_load_family", deviceArgs()).optJSONArrayOrSelf() ?: JSONArray()
        val id = rows.optJSONObject(0)?.optString("family_id").orEmpty()
        if (id.isNotBlank()) saveFamily(id) else prefs.edit().remove("family_id").apply()
        rows
    }

    suspend fun setSharing(enabled: Boolean) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        if (!enabled) {
            // Revoke local consent immediately, even if the network request fails.
            prefs.edit().putBoolean("sharing_enabled", false).apply()
            writeSecret("last_latitude", null)
            writeSecret("last_longitude", null)
            runCatching { GeofenceRegistration(context).register(emptyList()) }
            runCatching { LocalFamilyDatabase.get(context).familyDao().cancelPendingEvents() }
            // A route contains sensitive location intent; remove it when sharing is disabled.
            runCatching { rpc("device_delete_family_route", deviceArgs()) }
        }
        rpc("device_set_sharing", deviceArgs().put("p_enabled", enabled))
        prefs.edit().putBoolean("sharing_enabled", enabled).apply()
    }

    suspend fun createInviteCode(): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        rpc("device_create_family_invite", deviceArgs()).optString("value")
    }

    suspend fun joinFamily(code: String): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val id = rpc("device_join_family_by_code",
            deviceArgs().put("p_invite_code", code.trim())).optString("value")
        if (id.isBlank()) error("Не удалось подключиться к семье")
        saveFamily(id)
        id
    }

    suspend fun createDirectConversation(targetProfileId: String): String =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            rpc("device_create_direct_conversation",
                deviceArgs().put("p_target_profile", targetProfileId)).optString("value")
                .also { if (it.isBlank()) error("Не удалось открыть личный чат") }
        }

    suspend fun familyConversationId(): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        rpc("device_family_conversation_id", deviceArgs()).optString("value")
    }

    suspend fun addDoveFlight(
        conversationId: String,
        recipientProfileId: String,
        fromLatitude: Double,
        fromLongitude: Double,
        toLatitude: Double,
        toLongitude: Double
    ): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        require(conversationId.isNotBlank() && recipientProfileId.isNotBlank()) {
            "Не выбран получатель полёта"
        }
        require(InputValidation.areCoordinatesValid(fromLatitude, fromLongitude) &&
            InputValidation.areCoordinatesValid(toLatitude, toLongitude)) {
            "Координаты полёта некорректны"
        }
        val result = rpc(
            "device_add_dove_flight",
            deviceArgs()
                .put("p_conversation_id", conversationId)
                .put("p_recipient_profile_id", recipientProfileId)
                .put("p_from_latitude", fromLatitude)
                .put("p_from_longitude", fromLongitude)
                .put("p_to_latitude", toLatitude)
                .put("p_to_longitude", toLongitude)
        )
        result.optString("value").ifBlank { result.optString("id") }
            .also { if (it.isBlank()) error("Сервер не подтвердил отправку голубя") }
    }

    suspend fun listDoveFlights(): JSONArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        rpc("device_list_dove_flights", deviceArgs()).optJSONArrayOrSelf() ?: JSONArray()
    }

    suspend fun loadConversationMembers(conversationId: String): JSONArray =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(conversationId.isNotBlank()) { "Чат не выбран" }
            rpc(
                "device_list_conversation_members",
                deviceArgs().put("p_conversation_id", conversationId)
            ).optJSONArrayOrSelf() ?: JSONArray()
        }

    suspend fun loadFamilyMembers(): JSONArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        rpc("device_list_members", deviceArgs()).optJSONArrayOrSelf() ?: JSONArray()
    }

    suspend fun loadFamilyLocations(): JSONArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        rpc("device_list_locations", deviceArgs()).optJSONArrayOrSelf() ?: JSONArray()
    }

    suspend fun loadSafeZones(): JSONArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        rpc("device_list_safe_zones", deviceArgs()).optJSONArrayOrSelf() ?: JSONArray()
    }

    suspend fun loadFamilyRoutes(): JSONArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        rpc("device_list_family_routes", deviceArgs()).optJSONArrayOrSelf() ?: JSONArray()
    }

    suspend fun upsertFamilyRoute(
        originLabel: String,
        destinationLabel: String,
        originLatitude: Double,
        originLongitude: Double,
        destinationLatitude: Double,
        destinationLongitude: Double,
        travelMode: String,
        routePoints: JSONArray
    ) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        require(originLabel.trim().length in 1..160 && destinationLabel.trim().length in 1..160) {
            "Укажите начало и конец маршрута"
        }
        require(InputValidation.areCoordinatesValid(originLatitude, originLongitude) &&
            InputValidation.areCoordinatesValid(destinationLatitude, destinationLongitude)) {
            "Координаты маршрута некорректны"
        }
        require(travelMode in setOf("car", "foot", "bike")) { "Неизвестный способ передвижения" }
        require(routePoints.length() in 2..1500) { "Маршрут содержит недопустимое число точек" }
        rpc("device_upsert_family_route", deviceArgs()
            .put("p_origin_label", originLabel.trim())
            .put("p_destination_label", destinationLabel.trim())
            .put("p_origin_latitude", originLatitude)
            .put("p_origin_longitude", originLongitude)
            .put("p_destination_latitude", destinationLatitude)
            .put("p_destination_longitude", destinationLongitude)
            .put("p_travel_mode", travelMode)
            .put("p_route_points", routePoints))
    }

    suspend fun deleteFamilyRoute(): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        rpc("device_delete_family_route", deviceArgs()).optBoolean("value", true)
    }

    suspend fun upsertSafeZone(zone: SafeZoneEntity) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        require(zone.name.trim().length in 1..60) { "Название зоны: от 1 до 60 символов" }
        require(InputValidation.areCoordinatesValid(zone.latitude, zone.longitude)) { "Некорректная точка на карте" }
        require(zone.radiusMeters.isFinite() && zone.radiusMeters in 25f..1000f) {
            "Радиус должен быть от 25 до 1000 метров"
        }
        rpc("device_upsert_safe_zone", deviceArgs()
            .put("p_zone_id", zone.id)
            .put("p_name", zone.name.trim())
            .put("p_latitude", zone.latitude)
            .put("p_longitude", zone.longitude)
            .put("p_radius_meters", zone.radiusMeters.toDouble())
            .put("p_enabled", zone.enabled)
            .put("p_notify_on_enter", zone.notifyOnEnter)
            .put("p_notify_on_exit", zone.notifyOnExit)
            .put("p_target_profile_ids", JSONArray(zone.targetProfileIds.split(",").filter { it.isNotBlank() })))
    }

    suspend fun deleteSafeZone(zoneId: String): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        rpc("device_delete_safe_zone", deviceArgs().put("p_zone_id", zoneId)).optBoolean("value", true)
    }

    suspend fun sendMessage(
        conversationId: String,
        body: String,
        clientMessageId: String = java.util.UUID.randomUUID().toString()
    ) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        require(InputValidation.isMessageValid(body)) { "Сообщение должно содержать от 1 до 5000 символов" }
        require(runCatching { java.util.UUID.fromString(clientMessageId) }.isSuccess) {
            "Некорректный идентификатор сообщения"
        }
        val result = rpc("device_send_message",
            deviceArgs()
                .put("p_conversation_id", conversationId)
                .put("p_body", body)
                .put("p_client_message_id", clientMessageId))
        val messageId = result.optString("value")
        if (messageId.isNotBlank()) {
            // The message is already stored. A push failure must never make the
            // sender see a failed message or retry and create a duplicate.
            runCatching {
                request("POST", "/functions/v1/family-push",
                    deviceArgs()
                        .put("type", "message")
                        .put("conversation_id", conversationId)
                        .put("message_id", messageId))
            }
        }
        result
    }

    suspend fun markMessagesDelivered(conversationId: String): Int =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            rpc("device_mark_messages_delivered", deviceArgs().put("p_conversation_id", conversationId)).optInt("value", 0)
        }

    suspend fun markMessagesRead(conversationId: String): Int =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            rpc("device_mark_messages_read", deviceArgs().put("p_conversation_id", conversationId)).optInt("value", 0)
        }

    suspend fun dismissMessage(messageId: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(messageId.isNotBlank()) { "Не выбрано сообщение" }
            rpc("device_dismiss_message", deviceArgs().put("p_message_id", messageId))
        }

    suspend fun getMessages(conversationId: String): JSONArray =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val rows = rpc("device_get_messages",
                deviceArgs().put("p_conversation_id", conversationId)).optJSONArrayOrSelf() ?: JSONArray()
            val ordered = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
                .sortedBy { it.optString("created_at") }
            JSONArray().apply { ordered.forEach { put(it) } }
        }

    suspend fun clearConversation(conversationId: String): Boolean =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(conversationId.isNotBlank()) { "Чат не выбран" }
            val family = familyId() ?: error("Семья не подключена")
            // The database RPC clears the conversation for every member. Delete shared
            // attachment objects only after that succeeds, so a failed RPC cannot break files.
            rpc("device_clear_conversation", deviceArgs().put("p_conversation_id", conversationId))
            val prefix = "$family/$conversationId/"
            runCatching {
                while (true) {
                    val listing = request(
                        "POST",
                        "/storage/v1/object/list/family-chat-attachments",
                        JSONObject().put("prefix", prefix).put("limit", 1000).put("offset", 0)
                    ).optJSONArrayOrSelf() ?: JSONArray()
                    val paths = (0 until listing.length()).mapNotNull { index ->
                        listing.optJSONObject(index)?.optString("name")?.takeIf { it.isNotBlank() }
                            ?.let { prefix + it }
                    }
                    if (paths.isEmpty()) break
                    paths.chunked(1000).forEach { batch ->
                        refreshSessionIfNeeded()
                        val token = accessToken() ?: error("Нет входа в аккаунт")
                        val deleteBody = RequestBody.create(
                            "application/json".toMediaType(),
                            JSONObject().put("prefixes", JSONArray(batch)).toString()
                        )
                        val deleteRequest = Request.Builder()
                            .url(SupabaseConfig.URL + "/storage/v1/object/family-chat-attachments")
                            .header("apikey", SupabaseConfig.PUBLISHABLE_KEY)
                            .header("Authorization", "Bearer $token")
                            .delete(deleteBody)
                            .build()
                        OkHttpClient.Builder()
                            .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
                            .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
                            .build()
                            .newCall(deleteRequest).execute().use { response ->
                                if (!response.isSuccessful) error("Не удалось удалить вложения: HTTP ${response.code}")
                            }
                    }
                }
            }.onFailure { cleanupError ->
                android.util.Log.w("FamilyBackend", "Chat messages were cleared, but attachment cleanup failed", cleanupError)
            }.isSuccess
        }

    suspend fun uploadChatAttachment(conversationId: String, uri: android.net.Uri): JSONObject =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val resolver = context.contentResolver
            val mime = resolver.getType(uri) ?: "application/octet-stream"
            val name = resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                ?.take(255) ?: "file"
            val uploadDirectory = java.io.File(context.cacheDir, "chat_uploads").apply { mkdirs() }
            val temporaryFile = java.io.File(uploadDirectory, "${UUID.randomUUID()}.upload")
            try {
                val input = resolver.openInputStream(uri) ?: error("Не удалось прочитать выбранный файл")
                input.use { source -> temporaryFile.outputStream().use { target -> source.copyTo(target) } }
                val size = temporaryFile.length()
                require(size in 1..52428800L) { "Размер файла должен быть не более 50 МБ" }
                val family = familyId() ?: error("Сначала подключите семью")
                val objectPath = "$family/$conversationId/${UUID.randomUUID()}"
                refreshSessionIfNeeded()
                val token = accessToken() ?: error("Нет входа в аккаунт")
                val endpoint = "https://cocldutmmbuqzlnffkjv.storage.supabase.co/storage/v1/upload/resumable"
                fun encoded(value: String) = Base64.encodeToString(value.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                val metadata = listOf(
                    "bucketName ${encoded("family-chat-attachments")}",
                    "objectName ${encoded(objectPath)}",
                    "contentType ${encoded(mime)}",
                    "cacheControl ${encoded("3600")}"
                ).joinToString(",")
                val client = OkHttpClient.Builder().connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(180, java.util.concurrent.TimeUnit.SECONDS).writeTimeout(180, java.util.concurrent.TimeUnit.SECONDS).build()
                val createRequest = Request.Builder().url(endpoint)
                    .header("Tus-Resumable", "1.0.0")
                    .header("Upload-Length", size.toString())
                    .header("Upload-Metadata", metadata)
                    .header("x-upsert", "false")
                    .header("apikey", SupabaseConfig.PUBLISHABLE_KEY)
                    .header("Authorization", "Bearer $token")
                    .post(RequestBody.create(null, ByteArray(0)))
                    .build()
                val uploadUrl = client.newCall(createRequest).execute().use { response ->
                    if (response.code != 201) error("Не удалось начать загрузку файла: HTTP ${response.code}")
                    val location = response.header("Location") ?: error("Сервер не вернул адрес загрузки")
                    java.net.URI(endpoint).resolve(location).toString()
                }
                val chunkSize = 6 * 1024 * 1024
                var offset = 0L
                java.io.RandomAccessFile(temporaryFile, "r").use { source ->
                    while (offset < size) {
                        val length = minOf(chunkSize.toLong(), size - offset).toInt()
                        val chunk = ByteArray(length)
                        source.seek(offset)
                        source.readFully(chunk)
                        val patch = Request.Builder().url(uploadUrl)
                            .header("Tus-Resumable", "1.0.0")
                            .header("Upload-Offset", offset.toString())
                            .header("apikey", SupabaseConfig.PUBLISHABLE_KEY)
                            .header("Authorization", "Bearer $token")
                            .patch(RequestBody.create("application/offset+octet-stream".toMediaType(), chunk))
                            .build()
                        client.newCall(patch).execute().use { response ->
                            if (response.code != 204) error("Ошибка передачи файла: HTTP ${response.code}")
                            offset = response.header("Upload-Offset")?.toLongOrNull() ?: (offset + length)
                        }
                    }
                }
                rpc("device_send_attachment", deviceArgs()
                    .put("p_conversation_id", conversationId)
                    .put("p_path", objectPath)
                    .put("p_file_name", name)
                    .put("p_mime", mime)
                    .put("p_size", size))
            } finally {
                temporaryFile.delete()
            }
        }

    suspend fun signedChatAttachmentUrl(path: String): String =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val result = request("POST", "/storage/v1/object/sign/family-chat-attachments/$path",
                JSONObject().put("expiresIn", 3600))
            val signed = result.optString("signedURL").ifBlank { result.optString("signedUrl") }
            require(signed.isNotBlank()) { "Сервер не выдал ссылку на файл" }
            if (signed.startsWith("http")) signed else if (signed.startsWith("/storage/v1/")) SupabaseConfig.URL + signed else SupabaseConfig.URL + "/storage/v1" + signed
        }

    suspend fun downloadChatAttachment(path: String, originalName: String): java.io.File =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val url = signedChatAttachmentUrl(path)
            val directory = java.io.File(context.cacheDir, "chat_attachments").apply { mkdirs() }
            val safeName = originalName.substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("[^A-Za-zА-Яа-яЁё0-9._-]"), "_").take(100).ifBlank { "attachment" }
            val file = java.io.File(directory, "${UUID.randomUUID()}_$safeName")
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 60000
                setRequestProperty("apikey", SupabaseConfig.PUBLISHABLE_KEY)
                setRequestProperty("Authorization", "Bearer " + (accessToken() ?: error("Нет входа в аккаунт")))
            }
            try {
                val code = connection.responseCode
                if (code !in 200..299) error("Не удалось скачать вложение: HTTP $code")
                connection.inputStream.use { input -> file.outputStream().use { output -> input.copyTo(output) } }
                require(file.length() in 1..52428800L) { "Файл превышает допустимый размер" }
                file
            } catch (e: Exception) {
                file.delete()
                throw e
            } finally {
                connection.disconnect()
            }
        }

    fun clearChatCache(): Long {
        val directories = listOf("chat_attachments", "chat_uploads")
            .map { java.io.File(context.cacheDir, it) }
        val bytes = directories.sumOf { directory ->
            directory.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
        directories.forEach { directory ->
            directory.deleteRecursively()
            if (directory.walkTopDown().any { it.isFile }) {
                error("Не удалось полностью очистить кэш чата")
            }
            directory.mkdirs()
        }
        return bytes
    }

    suspend fun isGeminiConfigured(): Boolean =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            request("POST", "/functions/v1/family-gemini", JSONObject().put("action", "status"))
                .optBoolean("configured", false)
        }

    suspend fun configureGeminiKey(apiKey: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val cleanKey = apiKey.trim()
            require(cleanKey.length in 20..512) { "Ключ Gemini должен содержать от 20 до 512 символов." }
            val response = request("POST", "/functions/v1/family-gemini",
                JSONObject().put("action", "configure_key").put("api_key", cleanKey))
            check(response.optBoolean("configured", false)) {
                response.optString("error").ifBlank { "Не удалось сохранить ключ Gemini." }
            }
        }

    suspend fun askGemini(prompt: String, languageCode: String, history: List<Pair<String, String>> = emptyList(), attachment: JSONObject? = null): String =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(prompt.isNotBlank() && prompt.length <= 4000) { "Сообщение должно содержать от 1 до 4000 символов." }
            val historyJson = JSONArray()
            history.takeLast(12).forEach { (role, text) ->
                if (role in setOf("user", "model") && text.isNotBlank()) {
                    historyJson.put(JSONObject().put("role", role).put("text", text.take(4000)))
                }
            }
            val response = request("POST", "/functions/v1/family-gemini",
                JSONObject().put("prompt", prompt.trim()).put("language", languageCode).put("history", historyJson).apply { if (attachment != null) put("attachment", attachment) })
            response.optString("answer").takeIf { it.isNotBlank() }
                ?: error(response.optString("error").ifBlank { "Gemini не вернул ответ." })
        }

    suspend fun translateChatMessages(texts: List<String>, targetLanguage: String): List<String> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(texts.isNotEmpty() && texts.size <= 20) {
                "Пакет перевода должен содержать от 1 до 20 строк."
            }
            require(texts.all { it.isNotBlank() && it.length <= 500 }) {
                "Каждая строка перевода должна содержать от 1 до 500 символов."
            }
            val normalizedLanguage = targetLanguage.lowercase().substringBefore('-')
            val response = request(
                "POST",
                "/functions/v1/family-translate",
                JSONObject()
                    .put("texts", JSONArray(texts))
                    .put("target_language", normalizedLanguage)
            )
            val translations = response.optJSONArray("translations")
                ?: error(response.optString("error").ifBlank { "Gemini не вернул перевод." })
            require(translations.length() == texts.size) {
                "Gemini вернул неполный пакет перевода."
            }
            (0 until translations.length()).map { index ->
                translations.optString(index).takeIf { it.isNotBlank() }
                    ?: error("Gemini вернул пустую строку перевода.")
            }
        }

    suspend fun loadDailyPoem(poemNumber: Int, languageCode: String): JSONObject =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(poemNumber in 1..178) { "Неверный номер стихотворения." }
            request("POST", "/functions/v1/family-daily-poem",
                JSONObject().put("poem_number", poemNumber).put("language", languageCode))
        }

    suspend fun loadDailyNews(languageCode: String): JSONArray =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val feedLanguage = languageCode.takeIf { it.matches(Regex("[a-z]{2}(?:-[A-Z]{2})?")) } ?: "ru"
            val feedUrl = URL("https://news.google.com/rss?hl=$feedLanguage&gl=UA&ceid=UA:$feedLanguage")
            val connection = (feedUrl.openConnection() as HttpURLConnection).apply {
                connectTimeout = 12000
                readTimeout = 15000
                setRequestProperty("User-Agent", "FamilyTracker/0.6")
            }
            try {
                if (connection.responseCode !in 200..299) error("Не удалось получить новости.")
                val parser = android.util.Xml.newPullParser()
                val result = JSONArray()
                connection.inputStream.use { input ->
                    parser.setInput(input, "UTF-8")
                    var current: JSONObject? = null
                    var activeTag = ""
                    var event = parser.eventType
                    while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT && result.length() < 5) {
                        when (event) {
                            org.xmlpull.v1.XmlPullParser.START_TAG -> {
                                if (parser.name == "item") current = JSONObject()
                                else if (current != null && parser.name in setOf("title", "link", "pubDate")) activeTag = parser.name
                            }
                            org.xmlpull.v1.XmlPullParser.TEXT -> if (current != null && activeTag.isNotBlank()) {
                                current.put(activeTag, current.optString(activeTag) + parser.text.trim())
                            }
                            org.xmlpull.v1.XmlPullParser.END_TAG -> {
                                if (parser.name == "item") {
                                    val item = current
                                    val title = item?.optString("title").orEmpty()
                                    val link = item?.optString("link").orEmpty()
                                    if (title.isNotBlank() && link.startsWith("https://")) {
                                        result.put(JSONObject().put("title", title).put("link", link)
                                            .put("published", item?.optString("pubDate").orEmpty()))
                                    }
                                    current = null
                                    activeTag = ""
                                } else if (parser.name == activeTag) activeTag = ""
                            }
                        }
                        event = parser.next()
                    }
                }
                result
            } finally {
                connection.disconnect()
            }
        }

    suspend fun loadSosAlerts(): JSONArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        rpc("device_list_sos", deviceArgs()).optJSONArrayOrSelf() ?: JSONArray()
    }

    suspend fun dismissSosForMe(alertId: String) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        rpc("device_dismiss_sos", deviceArgs().put("p_alert_id", alertId))
    }

    suspend fun loadFamilyNotifications(): JSONArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        rpc("device_list_family_notifications", deviceArgs()).optJSONArrayOrSelf() ?: JSONArray()
    }

    suspend fun dismissFamilyNotification(notificationId: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            rpc("device_dismiss_family_notification", deviceArgs().put("p_notification_id", notificationId))
        }

    suspend fun sendPendingGeofenceEvent(event: PendingFamilyEvent) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            rpc("device_add_family_notification", deviceArgs()
                .put("p_event_id", event.eventId)
                .put("p_event_type", event.type)
                .put("p_zone_name", event.zoneName ?: "")
                .put("p_latitude", event.latitude ?: JSONObject.NULL)
                .put("p_longitude", event.longitude ?: JSONObject.NULL)
                .put("p_occurred_at", java.time.Instant.ofEpochMilli(event.occurredAt).toString()))
        }

    suspend fun checkPushHealth(): JSONObject =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            request("POST", "/functions/v1/family-push", deviceArgs().put("type", "health"))
        }

    suspend fun queueSos(message: String): String =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(InputValidation.isMessageValid(message)) { "Некорректный текст сигнала SOS" }
            val profileId = deviceProfileId()
                ?: error("Сначала настройте профиль этого телефона")
            val accountId = userId()
                ?: error("Сначала войдите в семейный аккаунт")
            val requestId = UUID.randomUUID().toString()
            val latitude = readSecret("last_latitude")?.toDoubleOrNull()
            val longitude = readSecret("last_longitude")?.toDoubleOrNull()
            LocalFamilyDatabase.get(context).familyDao().enqueueSos(
                PendingSosAlertEntity(
                    clientSosId = requestId,
                    authUserId = accountId,
                    profileId = profileId,
                    messageCiphertext = LocalDataCipher.encrypt(message),
                    latitudeCiphertext = latitude?.toString()?.let(LocalDataCipher::encrypt),
                    longitudeCiphertext = longitude?.toString()?.let(LocalDataCipher::encrypt)
                )
            )
            schedulePendingSosDelivery(context)
            requestId
        }

    suspend fun sendSos(
        message: String,
        clientSosId: String = UUID.randomUUID().toString(),
        latitude: Double? = null,
        longitude: Double? = null
    ) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        require(runCatching { UUID.fromString(clientSosId) }.isSuccess) {
            "Некорректный идентификатор сигнала SOS"
        }
        val payload = deviceArgs()
            .put("p_client_event_id", clientSosId)
            .put("p_message", message)
        (latitude ?: readSecret("last_latitude")?.toDoubleOrNull())?.let { payload.put("p_latitude", it) }
            ?: payload.put("p_latitude", JSONObject.NULL)
        (longitude ?: readSecret("last_longitude")?.toDoubleOrNull())?.let { payload.put("p_longitude", it) }
            ?: payload.put("p_longitude", JSONObject.NULL)
        val result = rpc("device_send_sos_idempotent", payload)
        val alertId = result.optString("value")
        if (alertId.isNotBlank()) {
            try {
                val push = request("POST", "/functions/v1/family-push",
                    deviceArgs().put("type", "sos").put("alert_id", alertId))
                val accepted = push.optInt("sent")
                val failed = push.optInt("failed")
                result.put("push_accepted", accepted)
                result.put("push_failed", failed)
                result.put("push_status", when {
                    accepted > 0 && failed > 0 -> "partial"
                    accepted > 0 -> "accepted"
                    failed > 0 -> "failed"
                    else -> "no_recipients"
                })
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                val messageText = failure.message.orEmpty()
                result.put("push_accepted", 0)
                result.put("push_failed", 0)
                result.put(
                    "push_status",
                    if (messageText.contains("Firebase", ignoreCase = true) &&
                        (messageText.contains("not configured", ignoreCase = true) ||
                            messageText.contains("не подключ", ignoreCase = true))
                    ) "not_configured" else "failed"
                )
            }
        } else {
            result.put("push_status", "not_sent")
        }
        result
    }

    fun uploadLocation(location: Location) {
        if (!isSharingEnabled()) return
        if (!InputValidation.areCoordinatesValid(location.latitude, location.longitude)) return
        writeSecret("last_latitude", location.latitude.toString())
        writeSecret("last_longitude", location.longitude.toString())
        if (!hasDeviceProfile()) return
        val battery = applicationBatteryLevel().coerceIn(0, 100)
        val payload = deviceArgs()
            .put("p_latitude", location.latitude)
            .put("p_longitude", location.longitude)
            .put("p_accuracy", location.accuracy.toDouble())
            .put("p_battery", battery)
            .put("p_recorded_at", java.time.Instant.ofEpochMilli(location.time).toString())
        val result = rpc("device_upload_location", payload)
        check(result.optString("value").equals("true", ignoreCase = true)) {
            "Сервер не принял геопозицию. Проверьте, включена ли передача координат для этого телефона."
        }
        runCatching { rpc("device_touch_presence", deviceArgs()) }
    }

    suspend fun touchPresence() = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        rpc("device_touch_presence", deviceArgs())
    }

    private fun applicationBatteryLevel(): Int {
        val manager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it >= 0 } ?: 0
    }

    @Synchronized
    private fun refreshSessionIfNeeded() {
        val expiry = prefs.getLong("token_expires_at", 0L)
        if (expiry > System.currentTimeMillis() + 60000L) return
        val refresh = readSecret("refresh_token") ?: return
        val result = request("POST", "/auth/v1/token?grant_type=refresh_token",
            JSONObject().put("refresh_token", refresh), authenticated = false)
        val token = result.optString("access_token")
        if (token.isNotBlank()) {
            writeSecret("access_token", token)
            writeSecret("refresh_token", result.optString("refresh_token", refresh))
            prefs.edit()
                .putLong("token_expires_at", System.currentTimeMillis() + result.optLong("expires_in", 3600L) * 1000L)
                .apply()
        }
    }

    private fun request(
        method: String,
        path: String,
        body: JSONObject? = null,
        authenticated: Boolean = true,
        prefer: String? = null
    ): JSONObject {
        if (authenticated && !path.contains("grant_type=refresh_token")) refreshSessionIfNeeded()
        val connection = (URL(SupabaseConfig.URL + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("apikey", SupabaseConfig.PUBLISHABLE_KEY)
            if (authenticated) {
                setRequestProperty("Authorization", "Bearer " + (accessToken() ?: SupabaseConfig.PUBLISHABLE_KEY))
            }
            setRequestProperty("Content-Type", "application/json")
            if (prefer != null) setRequestProperty("Prefer", prefer)
            if (body != null) doOutput = true
        }
        try {
            if (body != null) connection.outputStream.use {
                it.write(body.toString().toByteArray(Charsets.UTF_8))
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val message = runCatching {
                    JSONObject(response).optString("message")
                        .ifBlank { JSONObject(response).optString("msg") }
                        .ifBlank { JSONObject(response).optString("error") }
                }.getOrNull()
                throw IllegalStateException(message?.takeIf { it.isNotBlank() } ?: "Ошибка сервера: HTTP $code")
            }
            return if (response.isBlank()) JSONObject() else when {
                response.trimStart().startsWith("[") -> JSONObject().put("data", JSONArray(response))
                response.trimStart().startsWith("\"") ->
                    JSONObject().put("value", JSONArray("[$response]").optString(0))
                response.trimStart().startsWith("{") -> JSONObject(response)
                else -> JSONObject().put("value", response.trim())
            }
        } finally {
            connection.disconnect()
        }
    }
}

private fun JSONObject.optJSONArrayOrSelf(): JSONArray? = optJSONArray("data") ?: optJSONArray("rows")
