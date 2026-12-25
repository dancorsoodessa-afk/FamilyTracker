package ru.moyasemya.familytracker

import android.content.Context
import android.location.Location
import android.os.BatteryManager
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Supabase REST/Auth adapter. The publishable key is intentionally public;
 * never put a service_role/secret key in this Android application.
 */
object SupabaseConfig {
    const val URL = "https://cocldutmmbuqzlnffkjv.supabase.co"
    const val PUBLISHABLE_KEY = "sb_publishable_hfJI-uHTSUdq2pkHFyy0mg_Rag2zVww"
}

class FamilyBackend(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("family_session", Context.MODE_PRIVATE)

    fun hasSession(): Boolean = !prefs.getString("access_token", null).isNullOrBlank()
    fun accessToken(): String? = prefs.getString("access_token", null)
    fun userId(): String? = prefs.getString("user_id", null)
    fun familyId(): String? = prefs.getString("family_id", null)
    fun deviceProfileName(): String? = prefs.getString("device_profile_name", null)
    fun hasDeviceProfile(): Boolean = !deviceProfileName().isNullOrBlank() && !prefs.getString("device_profile_id", null).isNullOrBlank()

    suspend fun registerDeviceProfile(name: String) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val key = prefs.getString("device_profile_key", null) ?: (java.util.UUID.randomUUID().toString() +
            java.util.UUID.randomUUID().toString().replace("-", "")).also { prefs.edit().putString("device_profile_key", it).apply() }
        val result = request("POST", "/rest/v1/rpc/register_device_profile",
            JSONObject().put("p_display_name", name.trim()).put("p_device_key", key))
        val profileId = result.optString("value").ifBlank { result.optString("id") }
        if (profileId.isBlank()) error("Сервер не вернул профиль устройства")
        prefs.edit().putString("device_profile_id", profileId).putString("device_profile_name", name.trim()).apply()
    }
    fun saveFamily(id: String) { prefs.edit().putString("family_id", id).apply() }
    fun signOut() { prefs.edit().clear().apply() }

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
        }

    private fun acceptAuth(result: JSONObject, displayName: String?) {
        val token = result.optString("access_token")
        val user = result.optJSONObject("user")
        val id = user?.optString("id").orEmpty()
        if (token.isBlank() || id.isBlank()) {
            throw IllegalStateException("Аккаунт создан. Подтвердите почту, затем войдите.")
        }
        prefs.edit()
            .putString("access_token", token)
            .putString("refresh_token", result.optString("refresh_token"))
            .putLong("token_expires_at", System.currentTimeMillis() + result.optLong("expires_in", 3600L) * 1000L)
            .putString("user_id", id)
            .apply()
        if (!displayName.isNullOrBlank()) {
            val profile = JSONObject().put("id", id).put("display_name", displayName)
            request("POST", "/rest/v1/profiles?on_conflict=id", profile, prefer = "resolution=merge-duplicates,return=minimal")
        }
    }

    suspend fun createFamily(name: String): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val id = userId() ?: error("Сначала войдите")
        val rows = request("POST", "/rest/v1/families", JSONObject().put("name", name).put("created_by", id), prefer = "return=representation")
        val familyId = rows.optJSONArrayOrSelf()?.optJSONObject(0)?.optString("id").orEmpty()
        if (familyId.isBlank()) error("Сервер не вернул код семьи")
        saveFamily(familyId)
        familyId
    }

    suspend fun loadFamily(): JSONArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val id = userId() ?: error("Сначала войдите")
        val rows = request("GET", "/rest/v1/family_members?select=family_id,sharing_enabled&user_id=eq.$id&limit=1")
        val familyId = rows.optJSONArrayOrSelf()?.optJSONObject(0)?.optString("family_id").orEmpty()
        if (familyId.isNotBlank()) saveFamily(familyId)
        rows.optJSONArrayOrSelf() ?: JSONArray()
    }

    suspend fun setSharing(enabled: Boolean) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val uid = userId() ?: error("Сначала войдите")
        val fid = familyId() ?: error("Сначала создайте или подключите семью")
        request("PATCH", "/rest/v1/family_members?family_id=eq.$fid&user_id=eq.$uid",
            JSONObject().put("sharing_enabled", enabled), prefer = "return=minimal")
        if (!enabled) {
            request("DELETE", "/rest/v1/location_updates?family_id=eq.$fid&user_id=eq.$uid")
            prefs.edit().remove("last_latitude").remove("last_longitude").apply()
        }
    }


    suspend fun createInviteCode(): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        request("POST", "/rest/v1/rpc/create_family_invite", JSONObject()).optString("value")
    }

    suspend fun joinFamily(code: String): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val result = request("POST", "/rest/v1/rpc/join_family_by_code", JSONObject().put("invite_code", code))
        val id = result.optString("value")
        if (id.isBlank()) error("Не удалось подключиться к семье")
        saveFamily(id)
        id
    }

    suspend fun createDirectConversation(targetUserId: String): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val result = request("POST", "/rest/v1/rpc/create_direct_conversation", JSONObject().put("target_user", targetUserId))
        result.optString("value").also { if (it.isBlank()) error("Не удалось открыть личный чат") }
    }

    suspend fun familyConversationId(): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val fid = familyId() ?: error("Сначала подключите семью")
        val rows = request("GET", "/rest/v1/conversations?select=id&family_id=eq.$fid&kind=eq.family&limit=1").optJSONArrayOrSelf()
        rows?.optJSONObject(0)?.optString("id").orEmpty()
    }

    suspend fun loadFamilyMembers(): JSONArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val fid = familyId() ?: error("Сначала подключите семью")
        request("GET", "/rest/v1/family_members?select=user_id,role,sharing_enabled&family_id=eq.$fid")
            .optJSONArrayOrSelf() ?: JSONArray()
    }

    suspend fun loadFamilyLocations(): JSONArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val fid = familyId() ?: error("Сначала подключите семью")
        request("GET", "/rest/v1/location_updates?select=user_id,latitude,longitude,accuracy_m,battery_percent,recorded_at&family_id=eq.$fid")
            .optJSONArrayOrSelf() ?: JSONArray()
    }

    suspend fun sendMessage(conversationId: String, body: String) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val uid = userId() ?: error("Сначала войдите")
        request("POST", "/rest/v1/messages",
            JSONObject().put("conversation_id", conversationId).put("sender_id", uid).put("body", body),
            prefer = "return=minimal")
    }

    suspend fun getMessages(conversationId: String): JSONArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        request("GET", "/rest/v1/messages?select=id,sender_id,body,created_at&conversation_id=eq.$conversationId&order=created_at.asc&limit=100")
            .optJSONArrayOrSelf() ?: JSONArray()
    }

    suspend fun loadSosAlerts(): JSONArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val fid = familyId() ?: error("Сначала подключите семью")
        request("GET", "/rest/v1/sos_alerts?select=id,user_id,message,created_at,latitude,longitude&family_id=eq.$fid&resolved_at=is.null&order=created_at.desc&limit=10")
            .optJSONArrayOrSelf() ?: JSONArray()
    }

    suspend fun sendSos(message: String) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val uid = userId() ?: error("Сначала войдите")
        val fid = familyId() ?: error("Сначала подключите семью")
        val payload = JSONObject().put("family_id", fid).put("user_id", uid).put("message", message)
        prefs.getString("last_latitude", null)?.toDoubleOrNull()?.let { payload.put("latitude", it) }
        prefs.getString("last_longitude", null)?.toDoubleOrNull()?.let { payload.put("longitude", it) }
        request("POST", "/rest/v1/sos_alerts", payload, prefer = "return=minimal")
    }

    fun uploadLocation(location: Location) {
        prefs.edit()
            .putString("last_latitude", location.latitude.toString())
            .putString("last_longitude", location.longitude.toString())
            .apply()
        val uid = userId() ?: return
        val fid = familyId() ?: return
        val battery = (applicationBatteryLevel()).coerceIn(0, 100)
        val payload = JSONObject()
            .put("family_id", fid).put("user_id", uid)
            .put("latitude", location.latitude).put("longitude", location.longitude)
            .put("accuracy_m", location.accuracy.toDouble()).put("battery_percent", battery)
            .put("recorded_at", java.time.Instant.ofEpochMilli(location.time).toString())
        request("POST", "/rest/v1/location_updates?on_conflict=family_id,user_id", payload,
            prefer = "resolution=merge-duplicates,return=minimal")
    }

    private fun applicationBatteryLevel(): Int {
        val manager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it >= 0 } ?: 0
    }

    private val context = context.applicationContext

    @Synchronized
    private fun refreshSessionIfNeeded() {
        val expiry = prefs.getLong("token_expires_at", 0L)
        if (expiry > System.currentTimeMillis() + 60000L) return
        val refresh = prefs.getString("refresh_token", null) ?: return
        val result = request(
            "POST",
            "/auth/v1/token?grant_type=refresh_token",
            JSONObject().put("refresh_token", refresh),
            authenticated = false
        )
        val token = result.optString("access_token")
        if (token.isNotBlank()) {
            prefs.edit()
                .putString("access_token", token)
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
            setRequestProperty("Authorization", "Bearer " + if (authenticated) (accessToken() ?: SupabaseConfig.PUBLISHABLE_KEY) else SupabaseConfig.PUBLISHABLE_KEY)
            setRequestProperty("Content-Type", "application/json")
            if (prefer != null) setRequestProperty("Prefer", prefer)
            if (body != null) doOutput = true
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val message = runCatching { JSONObject(text).optString("message").ifBlank { JSONObject(text).optString("msg") } }.getOrNull()
                throw IllegalStateException(message?.takeIf { it.isNotBlank() } ?: "Ошибка сервера: HTTP $code")
            }
            return if (text.isBlank()) JSONObject() else when {
                text.trimStart().startsWith("[") -> JSONObject().put("data", JSONArray(text))
                text.trimStart().startsWith("\"") -> JSONObject().put("value", JSONArray("[$text]").optString(0))
                text.trimStart().startsWith("{") -> JSONObject(text)
                else -> JSONObject().put("value", text.trim())
            }
        } finally {
            connection.disconnect()
        }
    }
}

private fun JSONObject.optJSONArrayOrSelf(): JSONArray? = optJSONArray("data") ?: optJSONArray("rows")
