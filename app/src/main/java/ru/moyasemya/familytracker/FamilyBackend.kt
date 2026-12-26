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

    fun hasSession(): Boolean = !prefs.getString("access_token", null).isNullOrBlank()
    fun accessToken(): String? = prefs.getString("access_token", null)
    fun userId(): String? = prefs.getString("user_id", null)
    fun familyId(): String? = prefs.getString("family_id", null)
    fun deviceProfileName(): String? = if (prefs.getString("device_profile_auth_user_id", null) == userId()) prefs.getString("device_profile_name", null) else null
    fun hasDeviceProfile(): Boolean =
        !deviceProfileName().isNullOrBlank() &&
            !prefs.getString("device_profile_id", null).isNullOrBlank() &&
            !prefs.getString("device_profile_key", null).isNullOrBlank()

    private fun deviceArgs(): JSONObject {
        val profileId = prefs.getString("device_profile_id", null)
            ?: error("Сначала укажите имя этого телефона")
        val deviceKey = prefs.getString("device_profile_key", null)
            ?: error("Не найден ключ этого телефона. Зарегистрируйте профиль заново.")
        return JSONObject().put("p_profile_id", profileId).put("p_device_key", deviceKey)
    }

    private fun rpc(name: String, args: JSONObject = JSONObject()): JSONObject =
        request("POST", "/rest/v1/rpc/$name", args)

    suspend fun registerDeviceProfile(name: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(InputValidation.isDisplayNameValid(name)) { "Имя должно содержать от 1 до 80 символов" }
            val key = prefs.getString("device_profile_key", null)
                ?: (UUID.randomUUID().toString() + UUID.randomUUID().toString().replace("-", ""))
                    .also { prefs.edit().putString("device_profile_key", it).apply() }
            val result = rpc("register_device_profile",
                JSONObject().put("p_display_name", name.trim()).put("p_device_key", key))
            val profileId = result.optString("value").ifBlank { result.optString("id") }
            if (profileId.isBlank()) error("Сервер не вернул профиль устройства")
            prefs.edit().putString("device_profile_id", profileId)
                .putString("device_profile_name", name.trim())
                .putString("device_profile_auth_user_id", userId()).apply()
        }

    fun saveFamily(id: String) { prefs.edit().putString("family_id", id).apply() }

    fun signOut() {
        val deviceKey = prefs.getString("device_profile_key", null)
        val profileId = prefs.getString("device_profile_id", null)
        val profileName = prefs.getString("device_profile_name", null)
        val profileUserId = prefs.getString("device_profile_auth_user_id", null)
        prefs.edit().clear().apply()
        prefs.edit()
            .putString("device_profile_key", deviceKey)
            .putString("device_profile_id", profileId)
            .putString("device_profile_name", profileName)
            .putString("device_profile_auth_user_id", profileUserId)
            .apply()
    }

    suspend fun signUp(email: String, password: String, displayName: String): String =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val body = JSONObject().put("email", email).put("password", password)
                .put("data", JSONObject().put("display_name", displayName))
            val result = request("POST", "/auth/v1/signup", body, authenticated = false)
            acceptAuth(result, displayName)
            result.optString("access_token")
        }

    suspend fun signIn(email: String, password: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val body = JSONObject().put("email", email).put("password", password)
            val result = request("POST", "/auth/v1/token?grant_type=password", body, authenticated = false)
            acceptAuth(result, null)
            if (hasSession() && !hasDeviceProfile()) registerDeviceProfileAutomatically()
        }

    /**
     * Creates a stable, anonymous per-installation identity without asking
     * the family member to type a device name. The random installation key
     * is stored locally and never derived from hardware identifiers.
     */
    suspend fun registerDeviceProfileAutomatically() =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val key = prefs.getString("device_profile_key", null)
                ?: (UUID.randomUUID().toString() + UUID.randomUUID().toString().replace("-", ""))
                    .also { prefs.edit().putString("device_profile_key", it).apply() }
            val generatedName = prefs.getString("device_profile_name", null)
                ?.takeIf { prefs.getString("device_profile_auth_user_id", null) == userId() }
                ?: "Участник-\u0024{key.takeLast(4).uppercase()}"
            registerDeviceProfile(generatedName)
        }

    private fun acceptAuth(result: JSONObject, displayName: String?) {
        val token = result.optString("access_token")
        val user = result.optJSONObject("user")
        val id = user?.optString("id").orEmpty()
        if (token.isBlank() || id.isBlank()) {
            error("Аккаунт создан. Подтвердите почту, затем войдите.")
        }
        prefs.edit()
            .putString("access_token", token)
            .putString("refresh_token", result.optString("refresh_token"))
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

    suspend fun loadFamilyMembers(): JSONArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        rpc("device_list_members", deviceArgs()).optJSONArrayOrSelf() ?: JSONArray()
    }

    suspend fun loadFamilyLocations(): JSONArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        rpc("device_list_locations", deviceArgs()).optJSONArrayOrSelf() ?: JSONArray()
    }

    suspend fun sendMessage(conversationId: String, body: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(InputValidation.isMessageValid(body)) { "Сообщение должно содержать от 1 до 5000 символов" }
            rpc("device_send_message",
                deviceArgs().put("p_conversation_id", conversationId).put("p_body", body))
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
            sendMessage(conversation, message)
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
        val battery = applicationBatteryLevel().coerceIn(0, 100)
        val payload = deviceArgs()
            .put("p_latitude", location.latitude)
            .put("p_longitude", location.longitude)
            .put("p_accuracy", location.accuracy.toDouble())
            .put("p_battery", battery)
            .put("p_recorded_at", java.time.Instant.ofEpochMilli(location.time).toString())
        rpc("device_upload_location", payload)
    }

    private fun applicationBatteryLevel(): Int {
        val manager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it >= 0 } ?: 0
    }

    @Synchronized
    private fun refreshSessionIfNeeded() {
        val expiry = prefs.getLong("token_expires_at", 0L)
        if (expiry > System.currentTimeMillis() + 60000L) return
        val refresh = prefs.getString("refresh_token", null) ?: return
        val result = request("POST", "/auth/v1/token?grant_type=refresh_token",
            JSONObject().put("refresh_token", refresh), authenticated = false)
        val token = result.optString("access_token")
        if (token.isNotBlank()) {
            prefs.edit().putString("access_token", token)
                .putString("refresh_token", result.optString("refresh_token", refresh))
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
            setRequestProperty("Authorization", "Bearer " +
                if (authenticated) (accessToken() ?: SupabaseConfig.PUBLISHABLE_KEY) else SupabaseConfig.PUBLISHABLE_KEY)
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
