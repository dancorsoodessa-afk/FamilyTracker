package ru.moyasemya.familytracker

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64 as JavaBase64

object GeminiSosAudioClient {
    suspend fun generate(context: Context): ByteArray = withContext(Dispatchers.IO) {
        val backend = FamilyBackend(context.applicationContext)
        val accessToken = backend.realtimeAccessToken()
            ?: error("Войдите в семейный аккаунт, чтобы получить голос Gemini для SOS.")

        val connection = (URL(SupabaseConfig.URL + "/functions/v1/family-gemini")
            .openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 60_000
            doOutput = true
            setRequestProperty("apikey", SupabaseConfig.PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
        }

        try {
            val requestBody = JSONObject()
                .put("action", "sos")
                .put("language", "ru")
            connection.outputStream.use { output ->
                output.write(requestBody.toString().toByteArray(Charsets.UTF_8))
            }

            val status = connection.responseCode
            val responseText = (if (status in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader(Charsets.UTF_8)
                ?.use { it.readText() }
                .orEmpty()

            if (status !in 200..299) {
                val message = runCatching { JSONObject(responseText).optString("error") }
                    .getOrDefault("")
                error(message.ifBlank { "Gemini не смог создать голосовое предупреждение (HTTP $status)." })
            }

            decodeWaveResponse(responseText)
        } finally {
            connection.disconnect()
        }
    }

    internal fun decodeWaveResponse(responseText: String): ByteArray {
        require(responseText.isNotBlank() && responseText.length <= MAX_RESPONSE_CHARS) {
            "Ответ Gemini пустой или слишком большой."
        }
        val encoded = JSONObject(responseText).optString("audio_base64")
        require(encoded.length in MIN_BASE64_CHARS..MAX_BASE64_CHARS) {
            "Gemini не вернул аудиозапись SOS."
        }
        val audio = try {
            JavaBase64.getDecoder().decode(encoded)
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("Gemini вернул повреждённые аудиоданные.")
        }
        require(isWaveAudio(audio)) { "Gemini вернул файл не в формате WAV." }
        require(audio.size <= MAX_AUDIO_BYTES) { "Аудиозапись Gemini превышает допустимый размер." }
        return audio
    }

    internal fun isWaveAudio(audio: ByteArray): Boolean {
        if (audio.size < WAV_HEADER_BYTES) return false
        return audio.copyOfRange(0, 4).contentEquals(RIFF) &&
            audio.copyOfRange(8, 12).contentEquals(WAVE)
    }

    private const val WAV_HEADER_BYTES = 44
    private const val MIN_BASE64_CHARS = 60
    private const val MAX_BASE64_CHARS = 6_000_000
    private const val MAX_RESPONSE_CHARS = 6_100_000
    private const val MAX_AUDIO_BYTES = 4_500_000
    private val RIFF = byteArrayOf(0x52, 0x49, 0x46, 0x46)
    private val WAVE = byteArrayOf(0x57, 0x41, 0x56, 0x45)
}
