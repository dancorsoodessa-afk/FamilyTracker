package ru.moyasemya.familytracker

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import java.util.Calendar
import java.util.Locale

private data class DailyGreeting(val title: String, val message: String)

private fun currentFamilyGreeting(): DailyGreeting {
    return when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
        in 5..11 -> DailyGreeting(
            "Утреннее приветствие",
            "Доброе утро, наша семья! Желаю тебе доброго, светлого и тёплого дня!"
        )
        in 12..17 -> DailyGreeting(
            "Дневное приветствие",
            "Добрый день, наша семья! Желаю тебе спокойного, светлого и доброго дня!"
        )
        else -> DailyGreeting(
            "Вечернее приветствие",
            "Доброго тебе вечера, моя семья! Желаю тебе тепла, уюта и прекрасного настроения!"
        )
    }
}

/**
 * Daily welcome screen based on Stitch screen _16.
 * It speaks once when shown; the volume button repeats the same greeting.
 */
@Composable
fun FamilyGreetingScreen(
    backend: FamilyBackend,
    onContinue: () -> Unit,
    onAskGemini: () -> Unit
) {
    val context = LocalContext.current
    val greeting = remember { currentFamilyGreeting() }
    val preferences = remember {
        context.getSharedPreferences("family_preferences", android.content.Context.MODE_PRIVATE)
    }
    val autoVoiceEnabled = remember {
        preferences.getBoolean("family_greeting_voice", true)
    }
    val languageCode = remember {
        FamilyLanguage.codeFor(preferences.getString("interface_language", "Русский (основной)") ?: "Русский (основной)")
    }
    val poemNumber = remember {
        val history = preferences.getString("daily_poem_history", "").orEmpty()
            .split(',').mapNotNull { it.toIntOrNull() }.toSet()
        val cached = (1..DailyPoemHistory.CORPUS_SIZE).filter {
            !preferences.getString("daily_poem_cache_${languageCode}_$it", null).isNullOrBlank()
        }.toSet()
        DailyPoemHistory.next(history, cached)
    }
    var localizedGreetingTitle by remember { mutableStateOf(greeting.title) }
    var localizedGreetingMessage by remember { mutableStateOf(greeting.message) }
    var poemText by remember { mutableStateOf<String?>(null) }
    var poemSource by remember { mutableStateOf<String?>(null) }
    var poemLoading by remember { mutableStateOf(true) }
    var poemError by remember { mutableStateOf<String?>(null) }
    var poemRetry by remember { mutableIntStateOf(0) }
    var hasSpokenGreeting by remember { mutableStateOf(false) }
    var hasSpokenPoem by remember { mutableStateOf(false) }
    var engine by remember { mutableStateOf<TextToSpeech?>(null) }
    var ready by remember { mutableStateOf(false) }
    var voiceLabel by remember { mutableStateOf("Русский голос устройства") }

    DisposableEffect(context) {
        val created = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val tts = engine
                if (tts != null) {
                    val selectedLocale = Locale.forLanguageTag(languageCode)
                    val languageResult = tts.setLanguage(selectedLocale)
                    val result = if (languageResult == TextToSpeech.LANG_MISSING_DATA ||
                        languageResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                        tts.setLanguage(Locale("ru", "RU"))
                    } else languageResult
                    val femaleVoice = tts.voices?.firstOrNull {
                        it.locale.language == languageCode && it.name.contains("female", ignoreCase = true)
                    }
                    if (femaleVoice != null) {
                        tts.voice = femaleVoice
                        voiceLabel = "Женский голос · " + Locale.forLanguageTag(languageCode).displayLanguage
                    } else {
                        voiceLabel = Locale.forLanguageTag(languageCode).displayLanguage + " · голос устройства"
                    }
                    ready = result != TextToSpeech.LANG_MISSING_DATA &&
                        result != TextToSpeech.LANG_NOT_SUPPORTED
                }
            }
        }
        engine = created
        onDispose {
            created.stop()
            created.shutdown()
            engine = null
            ready = false
        }
    }

    LaunchedEffect(languageCode, greeting) {
        runCatching { FamilyLocalizer.translate(context, greeting.title, languageCode) }
            .onSuccess { localizedGreetingTitle = it }
        runCatching { FamilyLocalizer.translate(context, greeting.message, languageCode) }
            .onSuccess { localizedGreetingMessage = it }
    }

    LaunchedEffect(localizedGreetingTitle, localizedGreetingMessage, poemText, languageCode) {
        preferences.edit()
            .putString("daily_greeting_title_$languageCode", localizedGreetingTitle)
            .putString("daily_greeting_message_$languageCode", localizedGreetingMessage)
            .putString("daily_greeting_title_ru", greeting.title)
            .putString("daily_greeting_message_ru", greeting.message)
            .putString("daily_poem_text_$languageCode", poemText)
            .putString("daily_poem_source", poemSource)
            .putInt("daily_poem_number", poemNumber)
            .putString("daily_greeting_language", languageCode)
            .apply()
    }

    LaunchedEffect(poemNumber, poemRetry, languageCode) {
        poemLoading = true
        poemError = null
        val cacheKey = "daily_poem_cache_${languageCode}_$poemNumber"
        val cached = preferences.getString(cacheKey, null)
        if (!cached.isNullOrBlank()) {
            poemText = cached
            poemSource = preferences.getString("daily_poem_source", null)
            preferences.edit()
                .putString("daily_poem_history", DailyPoemHistory.append(
                    preferences.getString("daily_poem_history", "").orEmpty()
                        .split(',').mapNotNull { it.toIntOrNull() },
                    poemNumber
                ).joinToString(","))
                .apply()
            poemLoading = false
        } else {
            runCatching { backend.dailyKhayyamPoem(poemNumber, languageCode) }
                .onSuccess { result ->
                    poemSource = result.optString("persian_text").takeIf { it.isNotBlank() }
                    val translated = result.optString("translation").ifBlank { result.optString("russian_translation") }.trim()
                    if (translated.isNotBlank()) {
                        poemText = translated
                        preferences.edit()
                            .putString(cacheKey, translated)
                            .putString("daily_poem_source", poemSource)
                            .putInt("daily_poem_number", poemNumber)
                            .putString("daily_poem_history", DailyPoemHistory.append(
                                preferences.getString("daily_poem_history", "").orEmpty()
                                    .split(',').mapNotNull { it.toIntOrNull() },
                                poemNumber
                            ).joinToString(","))
                            .apply()
                    } else {
                        poemError = "Не удалось получить текст стихотворения."
                    }
                }
                .onFailure { failure ->
                    poemError = failure.message ?: "Не удалось загрузить рубаи."
                }
            poemLoading = false
        }
    }

    LaunchedEffect(ready, autoVoiceEnabled, poemText) {
        if (ready && autoVoiceEnabled) {
            if (!hasSpokenGreeting) {
                hasSpokenGreeting = true
                engine?.speak(localizedGreetingMessage, TextToSpeech.QUEUE_FLUSH, null, "family-daily-greeting")
            }
            if (!hasSpokenPoem && !poemText.isNullOrBlank()) {
                hasSpokenPoem = true
                engine?.speak(poemText, TextToSpeech.QUEUE_ADD, null, "family-daily-khayyam")
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            "Моя семья",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(28.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.padding(bottom = 18.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.VolumeUp,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(24.dp)
                    )
                }
                Text(
                    voiceLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(20.dp))
                Text(
                    localizedGreetingTitle,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    localizedGreetingMessage,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    "Ежедневное рубаи Омара Хайяма",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                when {
                    poemLoading -> Text(tr("Загружаем новое стихотворение…"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center)
                    poemText != null -> Text(poemText!!,
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center)
                    else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(tr(poemError ?: "Стихотворение появится после подключения к интернету."),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center)
                        TextButton(onClick = { poemRetry++ }) { Text(tr("Повторить загрузку")) }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    "Источник: персидская подборка Форуги и Гани. Русский текст — перевод для приложения.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "Пусть каждый из вас будет в безопасности. Хорошего дня!",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(18.dp))
                OutlinedButton(
                    onClick = {
                        if (ready) {
                            engine?.speak(localizedGreetingMessage, TextToSpeech.QUEUE_FLUSH, null, "family-greeting-repeat")
                            poemText?.let { engine?.speak(it, TextToSpeech.QUEUE_ADD, null, "family-poem-repeat") }
                        }
                    },
                    enabled = ready
                ) {
                    Icon(Icons.Default.VolumeUp, contentDescription = null)
                    Text(tr("  Прослушать ещё раз"))
                }
            }
        }
        Spacer(Modifier.height(22.dp))
        Button(
            onClick = onContinue,
            modifier = Modifier.fillMaxWidth(),
            shape = CircleShape
        ) {
            Icon(Icons.Default.Map, contentDescription = null)
            Text(tr("  Перейти на карту семьи"))
        }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = onAskGemini,
            modifier = Modifier.fillMaxWidth(),
            shape = CircleShape
        ) {
            Icon(Icons.Default.AutoAwesome, contentDescription = null)
            Text(tr("  Спросить Gemini"))
        }
    }
}


/** Speak a localized greeting from the map without keeping a TTS engine alive. */
fun speakFamilyText(context: Context, text: String, languageCode: String) {
    if (text.isBlank()) return
    var speech: TextToSpeech? = null
    speech = TextToSpeech(context.applicationContext) { status ->
        val engine = speech ?: return@TextToSpeech
        if (status == TextToSpeech.SUCCESS) {
            val selectedLocale = Locale.forLanguageTag(languageCode)
            val languageResult = engine.setLanguage(selectedLocale)
            if (languageResult == TextToSpeech.LANG_MISSING_DATA ||
                languageResult == TextToSpeech.LANG_NOT_SUPPORTED
            ) {
                engine.setLanguage(Locale("ru", "RU"))
            }
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) = engine.shutdown()
                override fun onError(utteranceId: String?) = engine.shutdown()
            })
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "family-map-greeting")
        } else {
            engine.shutdown()
        }
    }
}

/** Speak the SOS phrase with the best available Russian voice on this device. */
fun speakFamilySosAlert(context: Context) {
    val preferences = context.applicationContext.getSharedPreferences("family_preferences", Context.MODE_PRIVATE)
    if (!preferences.getBoolean("sos_voice_alert", true)) return

    var speech: TextToSpeech? = null
    speech = TextToSpeech(context.applicationContext) { status ->
        val engine = speech ?: return@TextToSpeech
        if (status == TextToSpeech.SUCCESS) {
            val languageResult = engine.setLanguage(Locale("ru", "RU"))
            val femaleVoice = engine.voices?.firstOrNull {
                it.locale.language == "ru" && it.name.contains("female", ignoreCase = true)
            }
            if (femaleVoice != null) engine.voice = femaleVoice
            if (languageResult != TextToSpeech.LANG_MISSING_DATA &&
                languageResult != TextToSpeech.LANG_NOT_SUPPORTED
            ) {
                engine.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) = engine.shutdown()
                    override fun onError(utteranceId: String?) = engine.shutdown()
                })
                engine.speak("Внимание! Внимание!", TextToSpeech.QUEUE_FLUSH, null, "family-sos-warning")
            } else {
                engine.shutdown()
            }
        } else {
            engine.shutdown()
        }
    }
}
