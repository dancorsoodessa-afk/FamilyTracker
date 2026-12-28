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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Russian is the canonical source language. Supported ML Kit languages use
 * on-device models. Kazakh, Uzbek, and device/model failures use one bounded
 * Gemini batch per 20 strings, then cache translations locally.
 */
object FamilyLocalizer {
    private val translators = ConcurrentHashMap<String, Translator>()
    private val readyModels = ConcurrentHashMap.newKeySet<String>()
    private val modelLocks = ConcurrentHashMap<String, Mutex>()

    private val batchMutex = Mutex()
    private val pendingBatches = mutableMapOf<String, LinkedHashMap<String, CompletableDeferred<String>>>()
    private val scheduledBatches = mutableSetOf<String>()
    private val batchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun cached(context: Context, source: String, target: String): String? {
        if (target == "ru" || source.isBlank()) return source
        return context.getSharedPreferences("family_ui_localization", Context.MODE_PRIVATE)
            .getString(cacheKey(source, target), null)
    }

    suspend fun translate(context: Context, source: String, target: String): String {
        if (target == "ru" || source.isBlank()) return source
        cached(context, source, target)?.let { return it }

        val localTranslation = withContext(Dispatchers.IO) {
            runCatching {
                val translator = translator(target) ?: return@runCatching null
                ensureModel(target, translator)
                translator.translate(source).await()
            }.getOrNull()?.takeIf { it.isNotBlank() }
        }
        val translated = localTranslation ?: translateServerBatch(context, source, target)
        cache(context, source, target, translated)
        return translated
    }

    private suspend fun ensureModel(languageCode: String, translator: Translator) {
        if (readyModels.contains(languageCode)) return
        val lock = modelLocks.computeIfAbsent(languageCode) { Mutex() }
        lock.withLock {
            if (!readyModels.contains(languageCode)) {
                translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
                readyModels.add(languageCode)
            }
        }
    }

    private suspend fun translateServerBatch(context: Context, source: String, target: String): String {
        val deferred = batchMutex.withLock {
            val batch = pendingBatches.getOrPut(target) { LinkedHashMap() }
            batch[source] ?: CompletableDeferred<String>().also { result ->
                batch[source] = result
                if (scheduledBatches.add(target)) {
                    batchScope.launch {
                        delay(180)
                        flushBatch(context, target)
                    }
                }
            }
        }
        return deferred.await()
    }

    private suspend fun flushBatch(context: Context, target: String) {
        val batch = batchMutex.withLock {
            scheduledBatches.remove(target)
            pendingBatches.remove(target)?.entries?.map { it.key to it.value }.orEmpty()
        }
        if (batch.isEmpty()) return

        batch.chunked(20).forEach { chunk ->
            val translated = runCatching {
                FamilyBackend(context).translateUiBatch(chunk.map { it.first }, target)
            }.getOrNull()
            chunk.forEachIndexed { index, entry ->
                val value = translated?.getOrNull(index)?.takeIf { it.isNotBlank() } ?: entry.first
                cache(context, entry.first, target, value)
                entry.second.complete(value)
            }
        }
    }

    private fun cache(context: Context, source: String, target: String, value: String) {
        if (value.isBlank()) return
        context.getSharedPreferences("family_ui_localization", Context.MODE_PRIVATE)
            .edit().putString(cacheKey(source, target), value).apply()
    }

    private fun translator(languageCode: String): Translator? {
        if (languageCode !in FamilyLanguage.onDeviceTranslationCodes) return null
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
