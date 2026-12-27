package ru.moyasemya.familytracker

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import java.util.Locale

class FamilyGreeting(context: Context) : TextToSpeech.OnInitListener {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences("family_preferences", Context.MODE_PRIVATE)
    private var engine: TextToSpeech? = TextToSpeech(appContext, this)
    private var pendingText: String? = null
    private var pendingVolume: Float = 0.8f
    private var ready = false

    fun speak(text: String, volume: Float = preferences.getFloat("greeting_volume", 0.8f)) {
        pendingText = text
        pendingVolume = volume.coerceIn(0f, 1f)
        if (ready) speakPending()
    }

    override fun onInit(status: Int) {
        val tts = engine ?: return
        if (status != TextToSpeech.SUCCESS) return
        val locale = Locale("ru", "RU")
        val languageStatus = tts.setLanguage(locale)
        if (languageStatus == TextToSpeech.LANG_MISSING_DATA ||
            languageStatus == TextToSpeech.LANG_NOT_SUPPORTED) return

        val russianVoices = tts.voices.orEmpty().filter { it.locale.language == "ru" }
        val preferredVoice = russianVoices.firstOrNull {
            it.name.contains("female", ignoreCase = true) ||
                it.name.contains("woman", ignoreCase = true)
        } ?: russianVoices.firstOrNull { !it.isNetworkConnectionRequired }
            ?: russianVoices.firstOrNull()
        if (preferredVoice != null) tts.voice = preferredVoice
        tts.setSpeechRate(0.94f)
        ready = true
        speakPending()
    }

    private fun speakPending() {
        val text = pendingText ?: return
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, pendingVolume)
        }
        engine?.speak(text, TextToSpeech.QUEUE_FLUSH, params, "my-family-launch-greeting")
        pendingText = null
    }

    fun shutdown() {
        engine?.stop()
        engine?.shutdown()
        engine = null
        ready = false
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
