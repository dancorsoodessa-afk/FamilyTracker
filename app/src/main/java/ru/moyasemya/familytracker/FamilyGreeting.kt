package ru.moyasemya.familytracker

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import java.util.Locale
import java.util.concurrent.Executors

class FamilyGreeting(context: Context) : TextToSpeech.OnInitListener {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences("family_preferences", Context.MODE_PRIVATE)
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "FamilyGreetingTts").apply { isDaemon = true }
    }

    @Volatile private var engine: TextToSpeech? = null
    @Volatile private var ready = false
    private val stateLock = Any()
    private var pendingText: String? = null
    private var pendingVolume: Float = 0.8f

    init {
        // Binding to Android's TTS service can stall on some emulator/API combinations.
        // Create and configure the engine away from the Activity's main thread.
        worker.execute {
            runCatching { TextToSpeech(appContext, this) }
                .onSuccess { engine = it }
        }
    }

    fun speak(text: String, volume: Float = preferences.getFloat("greeting_volume", 0.8f)) {
        synchronized(stateLock) {
            pendingText = text
            pendingVolume = volume.coerceIn(0f, 1f)
        }
        if (ready) runCatching { worker.execute { speakPending() } }
    }

    override fun onInit(status: Int) {
        // TextToSpeech may deliver this callback on the main looper. Keep it tiny.
        runCatching {
            worker.execute {
                val tts = engine ?: return@execute
                if (status != TextToSpeech.SUCCESS) return@execute

            var locale = Locale.forLanguageTag(
                preferences.getString("app_language", "ru") ?: "ru"
            )
            var languageStatus = runCatching { tts.setLanguage(locale) }
                .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
            if (languageStatus == TextToSpeech.LANG_MISSING_DATA ||
                languageStatus == TextToSpeech.LANG_NOT_SUPPORTED
            ) {
                locale = Locale.getDefault()
                languageStatus = runCatching { tts.setLanguage(locale) }
                    .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
            }
            if (languageStatus == TextToSpeech.LANG_MISSING_DATA ||
                languageStatus == TextToSpeech.LANG_NOT_SUPPORTED
            ) {
                locale = Locale.US
                languageStatus = runCatching { tts.setLanguage(locale) }
                    .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
            }
            if (languageStatus == TextToSpeech.LANG_MISSING_DATA ||
                languageStatus == TextToSpeech.LANG_NOT_SUPPORTED
            ) return@execute

            val availableVoices = runCatching { tts.voices.orEmpty() }
                .getOrDefault(emptySet())
                .filter { it.locale.language == locale.language }
            val preferredVoice = availableVoices.firstOrNull {
                it.name.contains("female", ignoreCase = true) ||
                    it.name.contains("woman", ignoreCase = true)
            } ?: availableVoices.firstOrNull { !it.isNetworkConnectionRequired }
                ?: availableVoices.firstOrNull()
            if (preferredVoice != null) runCatching { tts.voice = preferredVoice }
            // Prefer a softer voice; use the selected language's locally installed voice when available.
            runCatching { tts.setPitch(1.08f) }
            runCatching { tts.setSpeechRate(0.90f) }
                ready = true
                speakPending()
            }
        }
    }

    private fun speakPending() {
        val pending = synchronized(stateLock) {
            val text = pendingText ?: return
            val volume = pendingVolume
            pendingText = null
            text to volume
        }
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, pending.second)
        }
        runCatching {
            engine?.speak(pending.first, TextToSpeech.QUEUE_FLUSH, params, "my-family-launch-greeting")
        }
    }

    fun shutdown() {
        ready = false
        runCatching {
            worker.execute {
                engine?.stop()
                engine?.shutdown()
                engine = null
                worker.shutdown()
            }
        }.onFailure {
            engine = null
        }
    }

    companion object {
        fun textForCurrentTime(): String {
            val hour = java.time.LocalTime.now().hour
            return when (hour) {
                in 5..11 -> "Доброе утро, наша семья! Желаю тебе доброго, светлого и тёплого дня!"
                in 12..17 -> "Доброго тебе дня, моя семья! Желаю тебе прекрасного настроения и светлого дня!"
                in 18..22 -> "Доброго тебе вечера, моя семья! Желаю тебе тепла, уюта и прекрасного настроения!"
                else -> "Доброй ночи, моя семья! Желаю тебе спокойного отдыха и самых добрых снов!"
            }
        }
    }
}
