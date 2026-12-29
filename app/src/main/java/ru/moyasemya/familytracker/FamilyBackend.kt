package ru.moyasemya.familytracker

import android.content.Context
import android.location.Location
import android.os.BatteryManager
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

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
    private val securePrefs = SecurePrefs(context)

    fun hasSession(): Boolean = !securePrefs.getString("access_token").isNullOrBlank()
    fun accessToken(): String? = securePrefs.getString("access_token")

    /** Refresh the JWT before opening a Realtime socket; the socket outlives short-lived access tokens. */
    fun realtimeAccessToken(): String? = runCatching {
        refreshSessionIfNeeded()
        accessToken()
    }.getOrNull()
    fun userId(): String? = prefs.getString("user_id", null)
    fun familyId(): String? = prefs.getString("family_id", null)
    fun deviceProfileId(): String? = prefs.getString("device_profile_id", null)
    fun deviceProfileName(): String? = if (prefs.getString("device_profile_auth_user_id", null) == userId()) prefs.getString("device_profile_name", null) else null
    fun hasDeviceProfile(): Boolean =
        !deviceProfileName().isNullOrBlank() &&
            !prefs.getString("device_profile_id", null).isNullOrBlank() &&
            !securePrefs.getString("device_profile_key").isNullOrBlank()

    fun pendingDeviceProfileName(): String =
        prefs.getString("pending_device_profile_name", null).orEmpty()

    suspend fun updateDeviceProfileName(name: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(InputValidation.isDisplayNameValid(name)) { "Имя должно содержать от 1 до 80 символов" }
            rpc("device_update_profile_name", deviceArgs().put("p_display_name", name.trim()))
            prefs.edit().putString("device_profile_name", name.trim()).apply()
        }

    suspend fun updateDeviceProfileAvatar(avatarKey: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(avatarKey in setOf("person", "woman", "man", "child", "family", "star", "heart", "sun")) {
                "Неизвестный вариант аватара"
            }
            rpc("device_update_profile_avatar", deviceArgs().put("p_avatar_key", avatarKey))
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
        val deviceKey = securePrefs.getString("device_profile_key")
            ?: error("Не найден ключ этого телефона. Зарегистрируйте профиль заново.")
        return JSONObject().put("p_profile_id", profileId).put("p_device_key", deviceKey)
    }

    private fun rpc(name: String, args: JSONObject = JSONObject()): JSONObject =
        request("POST", "/rest/v1/rpc/$name", args)

    suspend fun registerDeviceProfile(name: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(InputValidation.isDisplayNameValid(name)) { "Имя должно содержать от 1 до 80 символов" }
            val key = securePrefs.getString("device_profile_key")
                ?: (UUID.randomUUID().toString() + UUID.randomUUID().toString().replace("-", ""))
                    .also { securePrefs.putString("device_profile_key", it) }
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

    fun signOut() {
        val deviceKey = securePrefs.getString("device_profile_key")
        val profileId = prefs.getString("device_profile_id", null)
        val profileName = prefs.getString("device_profile_name", null)
        val profileUserId = prefs.getString("device_profile_auth_user_id", null)
        prefs.edit().clear().apply()
        securePrefs.remove("access_token")
        securePrefs.remove("refresh_token")
        securePrefs.putString("device_profile_key", deviceKey)
        prefs.edit()
            .putString("device_profile_id", profileId)
            .putString("device_profile_name", profileName)
            .putString("device_profile_auth_user_id", profileUserId)
            .apply()
    }

    suspend fun authenticate(username: String, password: String, register: Boolean, displayName: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(username.matches(Regex("[a-z0-9._-]{3,32}"))) {
                "Логин: 3–32 символа, латинские буквы, цифры, точка, дефис или подчёркивание"
            }
            require(password.length >= 8) { "Пароль должен содержать не менее 8 символов" }
            val body = JSONObject().put("action", if (register) "register" else "login")
                .put("username", username).put("password", password)
                .put("display_name", displayName)
            val result = request("POST", "/functions/v1/customer-auth", body, authenticated = false)
            acceptAuth(result, if (register) displayName else null)
            if (register) prefs.edit().putString("pending_device_profile_name", displayName.trim()).apply()
        }

    private fun acceptAuth(result: JSONObject, displayName: String?) {
        val token = result.optString("access_token")
        val user = result.optJSONObject("user")
        val id = user?.optString("id").orEmpty()
        if (token.isBlank() || id.isBlank()) {
            error("Сервер не выдал данные для входа. Повторите попытку.")
        }
        securePrefs.putString("access_token", token)
        securePrefs.putString("refresh_token", result.optString("refresh_token"))
        prefs.edit()
            .putLong("token_expires_at", System.currentTimeMillis() + result.optLong("expires_in", 3600L) * 1000L)
            .putString("user_id", id)
            .apply()
        if (!displayName.isNullOrBlank()) {
            val profile = JSONObject().put("id", id).put("display_name", displayName)
            request("POST", "/rest/v1/profiles?on_conflict=id", profile,
                prefer = "resolution=merge-duplicates,return=minimal")
        }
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
        rpc("device_set_sharing", deviceArgs().put("p_enabled", enabled))
        if (!enabled) prefs.edit().remove("last_latitude").remove("last_longitude").apply()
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

    suspend fun loadFamilyMembers(): JSONArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        rpc("device_list_members", deviceArgs()).optJSONArrayOrSelf() ?: JSONArray()
    }

    suspend fun loadFamilyLocations(): JSONArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        rpc("device_list_locations", deviceArgs()).optJSONArrayOrSelf() ?: JSONArray()
    }

    suspend fun sendMessage(
        conversationId: String,
        body: String,
        clientMessageId: String? = null
    ) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        require(InputValidation.isMessageValid(body)) { "Сообщение должно содержать от 1 до 5000 символов" }
        val args = deviceArgs()
            .put("p_conversation_id", conversationId)
            .put("p_body", body)
        if (!clientMessageId.isNullOrBlank()) {
            args.put("p_client_message_id", clientMessageId)
        }
        rpc("device_send_message", args)
    }

    suspend fun getMessages(conversationId: String): JSONArray =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            rpc("device_get_messages",
                deviceArgs().put("p_conversation_id", conversationId)).optJSONArrayOrSelf() ?: JSONArray()
        }

    suspend fun loadSosAlerts(): JSONArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        rpc("device_list_sos", deviceArgs()).optJSONArrayOrSelf() ?: JSONArray()
    }

    suspend fun sendPendingGeofenceEvent(event: PendingFamilyEvent) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val conversation = familyConversationId()
            val label = event.zoneName?.takeIf { it.isNotBlank() } ?: "Безопасная зона"
            val action = if (event.type == "ZONE_EXIT") "покинул(а)" else "прибыл(а) в"
            val time = java.time.Instant.ofEpochMilli(event.occurredAt).toString()
            val message = "⚠️ Геозона: участник $action «$label». Время события: $time"
            sendMessage(conversation, message, event.eventId)
        }

    suspend fun sendSos(message: String) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val payload = deviceArgs().put("p_message", message)
        prefs.getString("last_latitude", null)?.toDoubleOrNull()?.let { payload.put("p_latitude", it) }
            ?: payload.put("p_latitude", JSONObject.NULL)
        prefs.getString("last_longitude", null)?.toDoubleOrNull()?.let { payload.put("p_longitude", it) }
            ?: payload.put("p_longitude", JSONObject.NULL)
        rpc("device_send_sos", payload)
    }

    fun uploadLocation(location: Location) {
        if (!InputValidation.areCoordinatesValid(location.latitude, location.longitude)) return
        prefs.edit().putString("last_latitude", location.latitude.toString())
            .putString("last_longitude", location.longitude.toString()).apply()
        if (!hasDeviceProfile()) return
        val battery = applicationBatteryLevel()
        val payload = deviceArgs()
            .put("p_latitude", location.latitude)
            .put("p_longitude", location.longitude)
            .put("p_accuracy", location.accuracy.toDouble())
            .put("p_battery", battery ?: JSONObject.NULL)
            .put("p_recorded_at", java.time.Instant.ofEpochMilli(location.time).toString())
        rpc("device_upload_location", payload)
    }

    private fun applicationBatteryLevel(): Int? {
        val manager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 }
    }

    @Synchronized
    private fun refreshSessionIfNeeded() {
        val expiry = prefs.getLong("token_expires_at", 0L)
        if (expiry > System.currentTimeMillis() + 60000L) return
        val refresh = securePrefs.getString("refresh_token") ?: return
        val result = request("POST", "/auth/v1/token?grant_type=refresh_token",
            JSONObject().put("refresh_token", refresh), authenticated = false)
        val token = result.optString("access_token")
        if (token.isNotBlank()) {
            securePrefs.putString("access_token", token)
            securePrefs.putString("refresh_token", result.optString("refresh_token", refresh))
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
