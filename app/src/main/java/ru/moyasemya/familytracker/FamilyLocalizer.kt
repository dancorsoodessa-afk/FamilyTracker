package ru.moyasemya.familytracker

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.google.mlkit.nl.translate.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Russian is the canonical source language. Supported ML Kit languages are
 * translated and cached on-device; remaining app languages use the protected
 * family Gemini endpoint and are cached locally after the first translation.
 */
object FamilyLocalizer {
    private val translators = ConcurrentHashMap<String, Translator>()

    fun cached(context: Context, source: String, target: String): String? {
        if (target == "ru" || source.isBlank()) return source
        return context.getSharedPreferences("family_ui_localization", Context.MODE_PRIVATE)
            .getString(cacheKey(source, target), null)
    }

    suspend fun translate(context: Context, source: String, target: String): String {
        if (target == "ru" || source.isBlank()) return source
        cached(context, source, target)?.let { return it }
        val translated = withContext(Dispatchers.IO) {
            val local = runCatching {
                val translator = translator(target) ?: return@runCatching null
                translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
                translator.translate(source).await()
            }.getOrNull()
            local?.takeIf { it.isNotBlank() }
                ?: FamilyBackend(context).translateMessage(source, target)
        }
        if (translated.isBlank()) return source
        context.getSharedPreferences("family_ui_localization", Context.MODE_PRIVATE)
            .edit().putString(cacheKey(source, target), translated).apply()
        return translated
    }

    private fun translator(languageCode: String): Translator? {
        val target = TranslateLanguage.fromLanguageTag(languageCode) ?: return null
        if (target == TranslateLanguage.RUSSIAN) return null
        return translators.computeIfAbsent(languageCode) {
            Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(TranslateLanguage.RUSSIAN)
                    .setTargetLanguage(target)
                    .build()
            )
        }
    }

    private fun cacheKey(source: String, target: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(source.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
        return "ui_${target}_${digest}"
    }
}

@Composable
fun tr(source: String): String {
    val context = LocalContext.current
    val preferences = remember { context.getSharedPreferences("family_preferences", Context.MODE_PRIVATE) }
    val language = FamilyLanguage.codeFor(
        preferences.getString("interface_language", "Русский (основной)") ?: "Русский (основной)"
    )
    var translated by remember(source, language) { mutableStateOf(source) }

    LaunchedEffect(source, language) {
        if (language == "ru" || source.isBlank()) {
            translated = source
        } else {
            translated = FamilyLocalizer.cached(context, source, language) ?: source
            runCatching { FamilyLocalizer.translate(context, source, language) }
                .onSuccess { translated = it }
        }
    }
    return translated
}
