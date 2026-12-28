package ru.moyasemya.familytracker

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

object SosVoiceAlert {
    fun speak(context: Context, phrase: String, languageTag: String = "ru") {
        val holder = AtomicReference<TextToSpeech?>()
        val mainHandler = Handler(Looper.getMainLooper())
        val engine = runCatching {
            TextToSpeech(context.applicationContext) { status ->
                // Post once so the TextToSpeech instance is stored before it is read.
                mainHandler.post {
                    val tts = holder.get() ?: return@post
                    if (status != TextToSpeech.SUCCESS) {
                        tts.shutdown()
                        return@post
                    }

                    val requestedLocale = Locale.forLanguageTag(languageTag)
                    val language = runCatching { tts.setLanguage(requestedLocale) }
                        .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
                    if (language == TextToSpeech.LANG_MISSING_DATA ||
                        language == TextToSpeech.LANG_NOT_SUPPORTED
                    ) {
                        tts.shutdown()
                        return@post
                    }

                    val russianVoices = runCatching { tts.voices.orEmpty() }
                        .getOrDefault(emptySet())
                        .filter { it.locale.language == requestedLocale.language }
                    val femaleVoice = russianVoices.firstOrNull {
                        it.name.contains("female", ignoreCase = true) ||
                            it.name.contains("woman", ignoreCase = true)
                    } ?: russianVoices.firstOrNull { !it.isNetworkConnectionRequired }
                        ?: russianVoices.firstOrNull()
                    if (femaleVoice != null) runCatching { tts.voice = femaleVoice }
                    runCatching { tts.setPitch(1.08f) }
                    runCatching { tts.setSpeechRate(0.90f) }

                    tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) = Unit
                        override fun onDone(utteranceId: String?) {
                            runCatching { tts.shutdown() }
                        }
                        override fun onError(utteranceId: String?) {
                            runCatching { tts.shutdown() }
                        }
                    })
                    val params = Bundle().apply {
                        putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
                    }
                    val result = tts.speak(
                        phrase,
                        TextToSpeech.QUEUE_FLUSH,
                        params,
                        "family-sos-background"
                    )
                    if (result == TextToSpeech.ERROR) runCatching { tts.shutdown() }
                }
            }
        }.getOrNull() ?: return
        holder.set(engine)
    }
}
