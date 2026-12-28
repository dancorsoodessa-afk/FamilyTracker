package ru.moyasemya.familytracker

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Plays the SOS voice warning through the phone's installed speech engine.
 * The phrase is intentionally short and in Russian.
 */
internal object SosVoiceAlert {
    @Volatile private var activeEngine: TextToSpeech? = null

    @Synchronized
    fun speakAttention(context: Context, ignorePreference: Boolean = false) {
        val preferences = context.applicationContext
            .getSharedPreferences("family_preferences", Context.MODE_PRIVATE)
        if (!ignorePreference && !preferences.getBoolean("sos_voice_enabled", true)) return

        activeEngine?.let { previous -> runCatching { previous.stop(); previous.shutdown() } }
        activeEngine = null

        lateinit var engine: TextToSpeech
        engine = TextToSpeech(context.applicationContext, TextToSpeech.OnInitListener { status ->
            if (status != TextToSpeech.SUCCESS) {
                engine.shutdown()
                if (activeEngine === engine) activeEngine = null
                return@OnInitListener
            }

            runCatching {
                engine.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                engine.setLanguage(Locale("ru", "RU"))
                engine.setSpeechRate(0.92f)
                engine.setPitch(1.0f)
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    private fun release() {
                        Handler(Looper.getMainLooper()).post {
                            engine.shutdown()
                            if (activeEngine === engine) activeEngine = null
                        }
                    }
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) = release()
                    override fun onError(utteranceId: String?) = release()
                })
                engine.speak(
                    "Внимание! Внимание!",
                    TextToSpeech.QUEUE_FLUSH,
                    null,
                    "family-sos-${System.currentTimeMillis()}"
                )
            }.onFailure {
                engine.shutdown()
                if (activeEngine === engine) activeEngine = null
            }
        })
        activeEngine = engine
    }
}
