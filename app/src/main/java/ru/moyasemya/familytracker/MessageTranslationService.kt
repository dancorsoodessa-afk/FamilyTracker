package ru.moyasemya.familytracker

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.tasks.await
import java.util.concurrent.ConcurrentHashMap

/**
 * Free on-device translation for chat messages.
 * Original message text remains unchanged on the server; translations are a local display layer.
 */
internal interface MessageTranslationProvider : AutoCloseable {
    suspend fun translate(text: String, targetLanguageTag: String): String?
}

internal class MessageTranslationService : MessageTranslationProvider {
    private val languageIdentifier = LanguageIdentification.getClient()
    private val translators = ConcurrentHashMap<String, Translator>()

    override suspend fun translate(text: String, targetLanguageTag: String): String? {
        val normalized = text.trim()
        if (normalized.isEmpty()) return null
        val sourceTag = languageIdentifier.identifyLanguage(normalized).await()
        if (sourceTag == "und") return null
        val sourceLanguage = TranslateLanguage.fromLanguageTag(sourceTag) ?: return null
        val targetLanguage = TranslateLanguage.fromLanguageTag(targetLanguageTag) ?: return null
        if (sourceLanguage == targetLanguage) return null

        val key = "$sourceLanguage-$targetLanguage"
        val translator = translators.getOrPut(key) {
            val options = TranslatorOptions.Builder()
                .setSourceLanguage(sourceLanguage)
                .setTargetLanguage(targetLanguage)
                .build()
            Translation.getClient(options)
        }
        translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
        return translator.translate(normalized).await()
    }

    override fun close() {
        languageIdentifier.close()
        translators.values.forEach { it.close() }
        translators.clear()
    }
}
