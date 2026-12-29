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
    private val prefs = SecureSessionPreferences.get(context)

    fun hasSession(): Boolean = !prefs.getString("access_token", null).isNullOrBlank()
    fun accessToken(): String? = prefs.getString("access_token", null)
    fun userId(): String? = prefs.getString("user_id", null)
    fun familyId(): String? = prefs.getString("family_id", null)
    fun deviceProfileId(): String? = prefs.getString("device_profile_id", null)
    fun deviceProfileName(): String? = if (prefs.getString("device_profile_auth_user_id", null) == userId()) prefs.getString("device_profile_name", null) else null
    fun hasDeviceProfile(): Boolean =
        !deviceProfileName().isNullOrBlank() &&
            !prefs.getString("device_profile_id", null).isNullOrBlank() &&
            !prefs.getString("device_profile_key", null).isNullOrBlank()

    fun pendingDeviceProfileName(): String =
        prefs.getString("pending_device_profile_name", null).orEmpty()

    suspend fun updateDeviceProfileName(name: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(InputValidation.isDisplayNameValid(name)) { "Имя должно содержать от 1 до 80 символов" }
            rpc("device_update_profile_name", deviceArgs().put("p_display_name", name.trim()))
            prefs.edit().putString("device_profile_name", name.trim()).apply()
        }

    suspend fun registerPushToken(token: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(token.length in 80..4096 && !token.any(Char::isWhitespace)) { "Токен уведомлений имеет неверный формат" }
            val device = deviceArgs()
            request(
                "POST",
                "/functions/v1/family-push-register",
                JSONObject()
                    .put("profile_id", device.optString("p_profile_id"))
                    .put("device_key", device.optString("p_device_key"))
                    .put("token", token)
                    .put("action", "register")
            )
        }

    suspend fun unregisterPushToken() =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val device = deviceArgs()
            request(
                "POST",
                "/functions/v1/family-push-register",
                JSONObject()
                    .put("profile_id", device.optString("p_profile_id"))
                    .put("device_key", device.optString("p_device_key"))
                    .put("action", "unregister")
            )
        }

    suspend fun familyPushStatus(): JSONObject =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val device = deviceArgs()
            request(
                "POST",
                "/functions/v1/family-push",
                JSONObject()
                    .put("type", "health")
                    .put("p_profile_id", device.optString("p_profile_id"))
                    .put("p_device_key", device.optString("p_device_key"))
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
                .putString("device_profile_auth_user_id", userId())
                .remove("pending_device_profile_name").apply()
        }

    fun saveFamily(id: String) { prefs.edit().putString("family_id", id).apply() }

    fun signOut() {
        val deviceKey = prefs.getString("device_profile_key", null)
        val profileId = prefs.getString("device_profile_id", null)
        val profileName = prefs.getString("device_profile_name", null)
        val profileUserId = prefs.getString("device_profile_auth_user_id", null)
        val databaseKey = prefs.getString("local_database_encryption_key", null)
        prefs.edit().clear().apply()
        prefs.edit()
            .putString("device_profile_key", deviceKey)
            .putString("device_profile_id", profileId)
            .putString("device_profile_name", profileName)
            .putString("device_profile_auth_user_id", profileUserId)
            .putString("local_database_encryption_key", databaseKey)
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

    suspend fun askGemini(prompt: String, language: String = "ru"): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        require(prompt.isNotBlank() && prompt.length <= 4000) { "Сообщение должно содержать от 1 до 4000 символов" }
        require(language in FamilyLanguage.supportedCodes) { "Язык Gemini не поддерживается" }
        val result = request(
            "POST",
            "/functions/v1/family-gemini",
            JSONObject().put("prompt", prompt.trim()).put("language", language)
        )
        result.optString("answer").takeIf { it.isNotBlank() }
            ?: error("Gemini не вернул ответ")
    }

    suspend fun familyGeminiKeyStatus(): JSONObject = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val device = deviceArgs()
        request(
            "POST",
            "/functions/v1/family-gemini-key",
            JSONObject()
                .put("action", "status")
                .put("profile_id", device.optString("p_profile_id"))
                .put("device_key", device.optString("p_device_key"))
        )
    }

    suspend fun saveFamilyGeminiKey(apiKey: String): JSONObject = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        require(apiKey.trim().length in 20..512 && !apiKey.any(Char::isWhitespace)) {
            "Проверьте ключ Gemini: он должен быть одной строкой."
        }
        val device = deviceArgs()
        request(
            "POST",
            "/functions/v1/family-gemini-key",
            JSONObject()
                .put("action", "set")
                .put("profile_id", device.optString("p_profile_id"))
                .put("device_key", device.optString("p_device_key"))
                .put("api_key", apiKey.trim())
        )
    }

    suspend fun testFamilyGeminiKey(): JSONObject = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val device = deviceArgs()
        request(
            "POST",
            "/functions/v1/family-gemini-key",
            JSONObject()
                .put("action", "test")
                .put("profile_id", device.optString("p_profile_id"))
                .put("device_key", device.optString("p_device_key"))
        )
    }

    suspend fun translateUiBatch(texts: List<String>, targetLanguage: String): List<String> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(texts.isNotEmpty() && texts.size <= 20) { "Пакет перевода должен содержать от 1 до 20 строк" }
            require(texts.all { it.isNotBlank() && it.length <= 500 }) { "Одна из строк интерфейса слишком длинная" }
            require(targetLanguage in FamilyLanguage.supportedCodes) { "Выбран неподдерживаемый язык" }
            val result = request(
                "POST",
                "/functions/v1/family-translate",
                JSONObject()
                    .put("texts", JSONArray(texts))
                    .put("target_language", targetLanguage)
            )
            val translations = result.optJSONArray("translations") ?: error("Пакетный перевод не получен")
            if (translations.length() != texts.size) error("Получено неполное число переводов")
            (0 until translations.length()).map { index ->
                translations.optString(index).takeIf { it.isNotBlank() } ?: texts[index]
            }
        }

    suspend fun dailyKhayyamPoem(poemNumber: Int, language: String = "ru"): JSONObject =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(poemNumber in 1..178) { "Номер рубаи должен быть от 1 до 178" }
            require(language in FamilyLanguage.supportedCodes) { "Язык стихотворения не поддерживается" }
            request(
                "POST",
                "/functions/v1/family-daily-poem",
                JSONObject().put("poem_number", poemNumber).put("language", language)
            )
        }

    suspend fun buildFamilyRoute(
        originLatitude: Double,
        originLongitude: Double,
        destinationLatitude: Double,
        destinationLongitude: Double,
        mode: String = "auto"
    ): JSONObject = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        require(originLatitude in -90.0..90.0 && destinationLatitude in -90.0..90.0 &&
            originLongitude in -180.0..180.0 && destinationLongitude in -180.0..180.0) {
            "Координаты маршрута указаны неверно"
        }
        require(mode in setOf("auto", "pedestrian", "bicycle")) {
            "Неподдерживаемый способ передвижения"
        }
        request(
            "POST",
            "/functions/v1/family-route",
            JSONObject()
                .put("origin_lat", originLatitude)
                .put("origin_lon", originLongitude)
                .put("destination_lat", destinationLatitude)
                .put("destination_lon", destinationLongitude)
                .put("mode", mode)
        )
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
            val result = rpc("device_send_message",
                deviceArgs().put("p_conversation_id", conversationId).put("p_body", body))
            val messageId = result.optString("value").ifBlank { result.optString("id") }
            var sent = 0
            var failed = 0
            var warning: String? = null
            var shouldRetry = false
            if (messageId.isBlank()) {
                warning = "Сообщение сохранено, но сервер не вернул его номер. Уведомление не подтверждено."
            } else {
                try {
                    val device = deviceArgs()
                    val delivery = request(
                        "POST",
                        "/functions/v1/family-push",
                        JSONObject()
                            .put("type", "message")
                            .put("p_profile_id", device.optString("p_profile_id"))
                            .put("p_device_key", device.optString("p_device_key"))
                            .put("conversation_id", conversationId)
                            .put("message_id", messageId)
                    )
                    sent = delivery.optInt("sent", 0)
                    failed = delivery.optInt("failed", 0)
                    when {
                        delivery.optBoolean("no_recipients", false) -> Unit
                        delivery.optBoolean("no_tokens", false) -> {
                            warning = "Сообщение сохранено. На устройствах семьи пока нет push-токенов; приложение повторит отправку."
                            shouldRetry = true
                        }
                        sent == 0 || failed > 0 -> {
                            warning = "Сообщение сохранено, но уведомления доставлены не всем: отправлено $sent, ошибок $failed. Приложение повторит попытку."
                            shouldRetry = true
                        }
                        delivery.optBoolean("truncated", false) -> {
                            warning = "Уведомление отправлено не всем устройствам: список получателей превышает предел одной отправки."
                        }
                    }
                } catch (_: Exception) {
                    warning = "Сообщение сохранено, но отправку уведомления подтвердить не удалось. Приложение повторит попытку."
                    shouldRetry = true
                }
                if (shouldRetry) enqueuePushRetry("message", messageId, conversationId)
            }
            result.put("push_sent", sent).put("push_failed", failed)
            warning?.let { result.put("push_warning", it) }
            result
        }

    private fun enqueuePushRetry(type: String, referenceId: String, conversationId: String? = null) {
        val request = androidx.work.OneTimeWorkRequestBuilder<FamilyPushRetryWorker>()
            .setInputData(
                androidx.work.workDataOf(
                    FamilyPushRetryWorker.KEY_TYPE to type,
                    FamilyPushRetryWorker.KEY_REFERENCE_ID to referenceId,
                    FamilyPushRetryWorker.KEY_CONVERSATION_ID to (conversationId ?: "")
                )
            )
            .setConstraints(
                androidx.work.Constraints.Builder()
                    .setRequiredNetworkType(androidx.work.NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(
                androidx.work.BackoffPolicy.EXPONENTIAL,
                30,
                java.util.concurrent.TimeUnit.SECONDS
            )
            .build()
        androidx.work.WorkManager.getInstance(context).enqueueUniqueWork(
            "family-push-retry-$type-$referenceId",
            androidx.work.ExistingWorkPolicy.KEEP,
            request
        )
    }

    suspend fun retryPush(type: String, referenceId: String, conversationId: String? = null): JSONObject =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val device = deviceArgs()
            val payload = JSONObject()
                .put("type", type)
                .put("p_profile_id", device.optString("p_profile_id"))
                .put("p_device_key", device.optString("p_device_key"))
            when (type) {
                "message" -> payload.put("conversation_id", conversationId).put("message_id", referenceId)
                "sos" -> payload.put("alert_id", referenceId)
                else -> error("Неизвестный тип уведомления")
            }
            request("POST", "/functions/v1/family-push", payload)
        }

    suspend fun markMessageDelivered(messageId: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            rpc(
                "device_mark_message_delivered",
                deviceArgs().put("p_message_id", messageId)
            )
        }

    suspend fun markMessagesRead(conversationId: String) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            rpc("device_mark_messages_read",
                deviceArgs().put("p_conversation_id", conversationId))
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
        val result = rpc("device_send_sos", payload)
        val alertId = result.optString("value").ifBlank { result.optString("id") }
        if (alertId.isBlank()) error("Сигнал SOS не подтверждён сервером. Повторите попытку.")
        var sent = 0
        var failed = 0
        var warning: String? = null
        var shouldRetry = false
        try {
            val device = deviceArgs()
            val delivery = request(
                "POST",
                "/functions/v1/family-push",
                JSONObject()
                    .put("type", "sos")
                    .put("p_profile_id", device.optString("p_profile_id"))
                    .put("p_device_key", device.optString("p_device_key"))
                    .put("alert_id", alertId)
            )
            sent = delivery.optInt("sent", 0)
            failed = delivery.optInt("failed", 0)
            when {
                delivery.optBoolean("no_recipients", false) -> Unit
                delivery.optBoolean("no_tokens", false) -> {
                    warning = "Сигнал SOS сохранён. На устройствах семьи пока нет push-токенов; приложение повторит отправку."
                    shouldRetry = true
                }
                sent == 0 || failed > 0 -> {
                    warning = "Сигнал SOS сохранён, но уведомление доставлено не всем: отправлено $sent, ошибок $failed. Приложение повторит попытку."
                    shouldRetry = true
                }
                delivery.optBoolean("truncated", false) -> {
                    warning = "Сигнал SOS отправлен не всем устройствам: список получателей превышает предел одной отправки."
                }
            }
        } catch (_: Exception) {
            warning = "Сигнал SOS сохранён в базе, но отправку уведомления подтвердить не удалось. Приложение повторит попытку."
            shouldRetry = true
        }
        if (shouldRetry) enqueuePushRetry("sos", alertId)
        result.put("push_sent", sent).put("push_failed", failed)
        warning?.let { result.put("push_warning", it) }
        result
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
