package ru.moyasemya.familytracker

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
    onContinue: () -> Unit,
    onAskGemini: () -> Unit
) {
    val context = LocalContext.current
    val greeting = remember { currentFamilyGreeting() }
    val autoVoiceEnabled = remember {
        context.getSharedPreferences("family_preferences", android.content.Context.MODE_PRIVATE)
            .getBoolean("family_greeting_voice", true)
    }
    var engine by remember { mutableStateOf<TextToSpeech?>(null) }
    var ready by remember { mutableStateOf(false) }
    var voiceLabel by remember { mutableStateOf("Русский голос устройства") }

    DisposableEffect(context) {
        val created = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val tts = engine
                if (tts != null) {
                    val result = tts.setLanguage(Locale("ru", "RU"))
                    val femaleVoice = tts.voices?.firstOrNull {
                        it.locale.language == "ru" && it.name.contains("female", ignoreCase = true)
                    }
                    if (femaleVoice != null) {
                        tts.voice = femaleVoice
                        voiceLabel = "Женский голос · Русский"
                    } else {
                        voiceLabel = "Русский голос устройства"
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

    LaunchedEffect(ready, greeting.message) {
        if (ready && autoVoiceEnabled) engine?.speak(greeting.message, TextToSpeech.QUEUE_FLUSH, null, "family-daily-greeting")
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
                    greeting.title,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    greeting.message,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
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
                        if (ready) engine?.speak(greeting.message, TextToSpeech.QUEUE_FLUSH, null, "family-greeting-repeat")
                    },
                    enabled = ready
                ) {
                    Icon(Icons.Default.VolumeUp, contentDescription = null)
                    Text("  Прослушать ещё раз")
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
            Text("  Перейти на карту семьи")
        }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = onAskGemini,
            modifier = Modifier.fillMaxWidth(),
            shape = CircleShape
        ) {
            Icon(Icons.Default.AutoAwesome, contentDescription = null)
            Text("  Спросить Gemini")
        }
    }
}


/** Speak the SOS phrase with the best available Russian voice on this device. */
fun speakFamilySosAlert(context: Context) {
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
